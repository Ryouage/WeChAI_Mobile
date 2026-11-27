package com.wechatai.app.core

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmClient
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmImage
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase B2：LLM 多模态序列化（纯 JVM 单测） */
class LlmMultimodalTest {

    private val imgB64 = "QUJD"

    private fun provider(type: String): ProviderConfig = ProviderConfig(
        type = type,
        name = "t",
        baseUrl = "https://example.invalid/v1",
        apiKey = "k",
        model = "m",
    )

    private fun client(type: String, transport: ScriptedTransport): LlmClient =
        LlmClientFactory.create(provider(type), transport)

    private fun scripted(raw: String): ScriptedTransport {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ -> HttpResponse(200, raw) }
        return t
    }

    private fun lastBody(t: ScriptedTransport): JSONObject = JSONObject(t.requests.last())

    private val anthropicOk = """{"content":[{"type":"text","text":"ok"}],"usage":{}}"""
    private val geminiOk = """{"candidates":[{"content":{"parts":[{"text":"ok"}]}}],"usageMetadata":{}}"""

    @Test
    fun openAiPlainTextContentStaysString() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("ok") }
        val resp = client(ProviderConfig.TYPE_OPENAI, t).chat(
            LlmRequest(messages = listOf(LlmMessage(LlmMessage.USER, "你好")), system = "系统提示")
        )
        assertEquals("ok", resp.text)
        val messages = lastBody(t).getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        val content = messages.getJSONObject(1).get("content")
        assertTrue("纯文本 content 应为字符串", content is String)
        assertEquals("你好", content)
    }

    @Test
    fun openAiMultimodalEncodesImageDataUrl() {
        val t = scripted(ScriptedTransport.openAiText("ok").body)
        val resp = client(ProviderConfig.TYPE_OPENAI, t).chat(
            LlmRequest(messages = listOf(LlmMessage(LlmMessage.USER, "这是什么", listOf(LlmImage(imgB64)))))
        )
        assertEquals("ok", resp.text)
        val messages = lastBody(t).getJSONArray("messages")
        val content = messages.getJSONObject(0).getJSONArray("content")
        assertEquals(2, content.length())
        assertEquals("text", content.getJSONObject(0).getString("type"))
        assertEquals("这是什么", content.getJSONObject(0).getString("text"))
        assertEquals("image_url", content.getJSONObject(1).getString("type"))
        val url = content.getJSONObject(1).getJSONObject("image_url").getString("url")
        assertTrue(url.startsWith("data:image/jpeg;base64,"))
        assertEquals("data:image/jpeg;base64,$imgB64", url)
    }

    @Test
    fun anthropicMultimodalUsesImageBlockAndSystemField() {
        val t = scripted(anthropicOk)
        val resp = client(ProviderConfig.TYPE_ANTHROPIC, t).chat(
            LlmRequest(
                messages = listOf(LlmMessage(LlmMessage.USER, "看图", listOf(LlmImage(imgB64)))),
                system = "系统提示",
            )
        )
        assertEquals("ok", resp.text)
        val body = lastBody(t)
        assertEquals("系统提示", body.getString("system"))
        val messages = body.getJSONArray("messages")
        assertEquals(1, messages.length())
        val blocks = messages.getJSONObject(0).getJSONArray("content")
        assertEquals(2, blocks.length())
        val img = blocks.getJSONObject(0)
        assertEquals("image", img.getString("type"))
        val source = img.getJSONObject("source")
        assertEquals("base64", source.getString("type"))
        assertEquals("image/jpeg", source.getString("media_type"))
        assertEquals(imgB64, source.getString("data"))
        assertEquals("text", blocks.getJSONObject(1).getString("type"))
        assertEquals("看图", blocks.getJSONObject(1).getString("text"))
    }

    @Test
    fun anthropicMergeKeepsImagesAndConcatenatesText() {
        val t = scripted(anthropicOk)
        client(ProviderConfig.TYPE_ANTHROPIC, t).chat(
            LlmRequest(
                messages = listOf(
                    LlmMessage(LlmMessage.USER, "第一句"),
                    LlmMessage(LlmMessage.USER, "第二句", listOf(LlmImage(imgB64))),
                )
            )
        )
        val messages = lastBody(t).getJSONArray("messages")
        assertEquals(1, messages.length())
        assertEquals("user", messages.getJSONObject(0).getString("role"))
        val blocks = messages.getJSONObject(0).getJSONArray("content")
        assertEquals(2, blocks.length())
        assertEquals("image", blocks.getJSONObject(0).getString("type"))
        assertEquals(imgB64, blocks.getJSONObject(0).getJSONObject("source").getString("data"))
        assertEquals("第一句\n第二句", blocks.getJSONObject(1).getString("text"))
    }

    @Test
    fun geminiMultimodalUsesInlineDataParts() {
        val t = scripted(geminiOk)
        val resp = client(ProviderConfig.TYPE_GEMINI, t).chat(
            LlmRequest(messages = listOf(LlmMessage(LlmMessage.USER, "看图", listOf(LlmImage(imgB64)))))
        )
        assertEquals("ok", resp.text)
        val contents = lastBody(t).getJSONArray("contents")
        assertEquals(1, contents.length())
        assertEquals("user", contents.getJSONObject(0).getString("role"))
        val parts = contents.getJSONObject(0).getJSONArray("parts")
        assertEquals(2, parts.length())
        val inline = parts.getJSONObject(0).getJSONObject("inline_data")
        assertEquals("image/jpeg", inline.getString("mime_type"))
        assertEquals(imgB64, inline.getString("data"))
        assertEquals("看图", parts.getJSONObject(1).getString("text"))
    }

    @Test
    fun geminiMergeKeepsImageParts() {
        val t = scripted(geminiOk)
        client(ProviderConfig.TYPE_GEMINI, t).chat(
            LlmRequest(
                messages = listOf(
                    LlmMessage(LlmMessage.USER, "第一句"),
                    LlmMessage(LlmMessage.USER, "第二句", listOf(LlmImage(imgB64))),
                )
            )
        )
        val contents = lastBody(t).getJSONArray("contents")
        assertEquals(1, contents.length())
        val parts = contents.getJSONObject(0).getJSONArray("parts")
        val inline = parts.getJSONObject(0).getJSONObject("inline_data")
        assertEquals("image/jpeg", inline.getString("mime_type"))
        assertEquals(imgB64, inline.getString("data"))
        assertEquals("第一句\n第二句", parts.getJSONObject(1).getString("text"))
    }

    @Test
    fun visionConfigJsonRoundTripAndLegacySettingsFallback() {
        val vision = VisionConfig(
            enabled = true,
            consent = true,
            provider = ProviderConfig(
                type = ProviderConfig.TYPE_OPENAI,
                name = "DeepSeek Vision",
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "sk-test",
                model = "deepseek-flash",
            ),
            maxTokens = 1200,
        )
        val decoded = VisionConfig.fromJson(vision.toJson())
        assertEquals(vision, decoded)
        assertTrue(decoded.isConfigured())
        // P3-9：已删除死字段 timeoutMs；旧 settings 里残留的 timeoutMs 键必须被自然忽略
        val legacyWithTimeout = JSONObject(vision.toJson().toString()).apply { put("timeoutMs", 30_000L) }
        assertEquals(vision, VisionConfig.fromJson(legacyWithTimeout))

        val legacy = JSONObject(
            """{"provider":{"type":"openai","name":"DeepSeek","baseUrl":"https://api.deepseek.com/v1","apiKey":"sk-old","model":"deepseek-chat"},"paused":false}"""
        )
        val settings = AppSettings.fromJson(legacy)
        assertFalse(settings.vision.enabled)
        assertFalse(settings.vision.consent)
        assertFalse(settings.vision.isConfigured())
        assertEquals(VisionConfig(), settings.vision)
        assertEquals(settings.vision, AppSettings.fromJson(settings.toJson()).vision)
    }
}
