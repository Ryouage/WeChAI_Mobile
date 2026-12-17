package com.wechatai.app.core

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.AsrConfig
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.config.ModelProviderProfile
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.SearchConfig
import com.wechatai.app.core.config.SettingsRedaction
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.AsrClient
import com.wechatai.app.core.llm.AsrTransport
import com.wechatai.app.core.llm.EndpointPolicy
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmException
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.ModelListClient
import com.wechatai.app.core.llm.errorFromHttp
import com.wechatai.app.core.media.LlmVisionDescriber
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.tools.ToolContext
import com.wechatai.app.core.tools.WebSearchTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EndpointAndRedactionTest {

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun errorFromHttpNeverEchoesUnknownOrSecretTokens() {
        val secret = "private_user_42"
        val bodies = listOf(
            """{"error":{"type":"$secret","code":"$secret","status":"$secret","message":"bad $secret"}}""",
            """{"type":"$secret","code":"$secret","message":"error: $secret"}""",
        )
        for (code in listOf(400, 401, 403, 429, 500)) {
            for (body in bodies) {
                val err = errorFromHttp(HttpResponse(code, body))
                assertFalse("status=$code 绝不能回显任意令牌", err.upstreamDetail.contains(secret))
                assertFalse("status=$code message 不得回显任意令牌", err.message.orEmpty().contains(secret))
            }
        }
    }

    @Test
    fun settingsRedactionMasksSecretsAndStripsUrlQueryUserInfoAndSecretPath() {
        val cfg = AppSettings(
            provider = ProviderConfig(
                type = ProviderConfig.TYPE_OPENAI,
                baseUrl = "https://user:pass123@api.example.com:8443/v1/sk-secretkey12345?api_key=abc#frag",
                apiKey = "sk-main-secret-9999",
                model = "gpt-4o",
            ),
            vision = VisionConfig(
                enabled = true,
                provider = ProviderConfig(
                    type = ProviderConfig.TYPE_GEMINI,
                    baseUrl = "https://v.example.com/v1beta?key=geminiSecret",
                    apiKey = "AIzaSySecretKey1234",
                    model = "gemini-2.0-flash",
                ),
            ),
            asr = AsrConfig(
                enabled = true,
                provider = ProviderConfig(
                    type = ProviderConfig.TYPE_OPENAI,
                    baseUrl = "https://asr.example.com/v1/tok-abcdef123456",
                    apiKey = "asr-secret-token-77",
                    model = "whisper-1",
                ),
            ),
            search = SearchConfig(
                provider = "tavily",
                endpoint = "https://user2:pwd@search.example.com/search?token=tvly-1234",
                apiKey = "tvly-secret-12345678",
            ),
            bridge = BridgeConfig(port = 18765, token = "bridge-secret-token-1234", authEnabled = true),
            modelProfiles = listOf(
                ModelProviderProfile(
                    id = "p1",
                    apiFormat = ProviderConfig.TYPE_OPENAI,
                    note = "custom",
                    baseUrl = "https://prof.example.com/abcdefghijklmnopqrstuvwxyz1234/v1?x=1",
                    apiKey = "sk-profile-8888",
                )
            ),
        )
        val json = SettingsRedaction.maskedSettings(cfg).toString()
        val forbidden = listOf(
            "pass123", "api_key=abc", "#frag", "sk-secretkey12345", "sk-main-secret-9999",
            "geminiSecret", "AIzaSySecretKey1234", "tok-abcdef123456", "asr-secret-token-77",
            "user2:pwd", "tvly-1234", "tvly-secret-12345678", "bridge-secret-token-1234",
            "abcdefghijklmnopqrstuvwxyz1234", "sk-profile-8888",
        )
        for (secret in forbidden) {
            assertFalse("脱敏调试状态不得包含敏感片段: $secret", json.contains(secret))
        }
        assertTrue(json.contains("https://api.example.com:8443/v1/***"))
        assertTrue(json.contains("https://v.example.com/v1beta"))
        assertTrue(json.contains("https://asr.example.com/v1/***"))
        assertTrue(json.contains("https://search.example.com/search"))
        assertTrue(json.contains("https://prof.example.com/***/v1"))
    }

    @Test
    fun remotePlainHttpIsRejectedBeforeTransportAcrossAllClientsWhileHttpsAndLoopbackPass() {
        var transportCalls = 0
        val spyTransport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                transportCalls++
                ScriptedTransport.openAiText("""{"type":"reply","text":"ok"}""")
            }
        }
        var asrCalls = 0
        val spyAsr = object : AsrTransport {
            override fun postMultipart(
                url: String,
                headers: Map<String, String>,
                fields: Map<String, String>,
                fileField: String,
                fileName: String,
                fileBytes: ByteArray,
                fileMime: String,
            ): Pair<Int, String> {
                asrCalls++
                return 200 to """{"text":"你好"}"""
            }
        }

        // 1. OpenAI / Anthropic / Gemini LlmClient
        val formats = listOf(ProviderConfig.TYPE_OPENAI, ProviderConfig.TYPE_ANTHROPIC, ProviderConfig.TYPE_GEMINI)
        for (fmt in formats) {
            val badProvider = ProviderConfig(type = fmt, baseUrl = "http://remote.example.com/v1", apiKey = "k", model = "m")
            val err = runCatching {
                LlmClientFactory.create(badProvider, spyTransport)
                    .chat(LlmRequest(messages = listOf(LlmMessage(LlmMessage.USER, "hi")), system = "sys"))
            }.exceptionOrNull()
            assertTrue("fmt=$fmt remote http 必须抛出 LlmException", err is LlmException)
            assertEquals("insecure_endpoint", (err as LlmException).code)
        }

        // 2. VisionDescriber
        val imgFile = temp.newFile("pic.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        }
        val visionAttempt = LlmVisionDescriber(spyTransport).describeAttempt(
            imgFile.absolutePath,
            VisionConfig(
                enabled = true,
                consent = true,
                provider = ProviderConfig(type = ProviderConfig.TYPE_OPENAI, baseUrl = "http://vision.remote.org/v1", apiKey = "k", model = "m"),
            ),
        )
        assertFalse(visionAttempt.apiAttempted)
        assertEquals(null, visionAttempt.result)

        // 3. AsrClient
        val asrRes = AsrClient(
            ProviderConfig(type = ProviderConfig.TYPE_OPENAI, baseUrl = "http://asr.remote.org/v1", apiKey = "k", model = "m"),
            spyAsr,
        ).transcribe(byteArrayOf(1, 2, 3))
        assertEquals(null, asrRes)

        // 4. ModelListClient
        val listRes = ModelListClient(spyTransport).fetch(ProviderConfig.TYPE_OPENAI, "http://models.remote.org/v1", "k")
        assertTrue(listRes.models.isEmpty())
        assertTrue(listRes.error.orEmpty().contains("HTTPS"))

        // 5. WebSearchTool
        val wsRes = WebSearchTool().run(
            ToolContext(
                requestId = "ws",
                talker = "wxid_f",
                contactId = "wxid_f",
                isGroup = false,
                now = 1L,
                search = SearchConfig(provider = "tavily", endpoint = "http://tavily.remote.org/search", apiKey = "tvly-k"),
                transport = spyTransport,
                store = InMemoryAgentStore(),
            ),
            JSONObject().put("query", "今天天气"),
        )
        assertFalse(wsRes.ok)

        assertEquals("远程 HTTP 请求必须在连接前被拦截，transportCalls 必须为 0", 0, transportCalls)
        assertEquals("远程 HTTP ASR 请求必须被拦截，asrCalls 必须为 0", 0, asrCalls)

        // HTTPS 与本地回环允许放行
        assertTrue(EndpointPolicy.isAllowedEndpointUrl("https://api.example.com/v1"))
        assertTrue(EndpointPolicy.isAllowedEndpointUrl("http://127.0.0.1:8080/v1"))
        assertTrue(EndpointPolicy.isAllowedEndpointUrl("http://localhost:8080/v1"))
        assertTrue(EndpointPolicy.isAllowedEndpointUrl("http://[::1]:8080/v1"))
        assertFalse(EndpointPolicy.isAllowedEndpointUrl("http://127.0.0.2:8080/v1"))
    }
}
