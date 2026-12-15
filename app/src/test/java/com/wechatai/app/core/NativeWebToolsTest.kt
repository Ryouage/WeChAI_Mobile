package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.PromptBuilder
import com.wechatai.app.core.agent.PromptContext
import com.wechatai.app.core.agent.ReplySanitizer
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ModelProfileEntry
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.OpenAiCompatibleClient
import com.wechatai.app.core.media.LlmVisionDescriber
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NativeWebToolsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private class RecordingTransport(
        private val responseBody: String = """{"choices":[{"message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""",
    ) : LlmTransport {
        val bodies = ArrayList<String>()
        val readTimeouts = ArrayList<Long>()

        override fun post(
            url: String,
            headers: Map<String, String>,
            body: String,
            connectTimeoutMs: Long,
            readTimeoutMs: Long,
        ): HttpResponse {
            bodies.add(body)
            readTimeouts.add(readTimeoutMs)
            return HttpResponse(200, responseBody)
        }

        override fun get(
            url: String,
            headers: Map<String, String>,
            connectTimeoutMs: Long,
            readTimeoutMs: Long,
        ): HttpResponse = HttpResponse(200, "{}")
    }

    private fun provider(
        type: String = ProviderConfig.TYPE_OPENAI,
        timeoutMs: Long = 60_000L,
        webSearch: Boolean = false,
        readUrl: Boolean = false,
    ) = ProviderConfig(
        type = type,
        name = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        apiKey = "sk-test",
        model = "deepseek-flash",
        timeoutMs = timeoutMs,
        webSearch = webSearch,
        readUrl = readUrl,
    )

    // ---------- 1. OpenAiCompatibleClient tools & timeout ----------

    @Test
    fun openAiInjectsSelectedNativeToolsOnly() {
        val searchOnly = RecordingTransport()
        LlmClientFactory.create(provider(), searchOnly).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true, readUrl = false),
        )
        val searchTools = JSONObject(searchOnly.bodies.single()).getJSONArray("tools")
        assertEquals(1, searchTools.length())
        assertEquals("deepseek_web_search", searchTools.getJSONObject(0).getString("type"))

        val readOnly = RecordingTransport()
        LlmClientFactory.create(provider(), readOnly).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = false, readUrl = true),
        )
        val readTools = JSONObject(readOnly.bodies.single()).getJSONArray("tools")
        assertEquals(1, readTools.length())
        assertEquals("deepseek_read_url", readTools.getJSONObject(0).getString("type"))

        val both = RecordingTransport()
        LlmClientFactory.create(provider(), both).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true, readUrl = true),
        )
        val bothTools = JSONObject(both.bodies.single()).getJSONArray("tools")
        assertEquals(2, bothTools.length())
        assertEquals("deepseek_web_search", bothTools.getJSONObject(0).getString("type"))
        assertEquals("deepseek_read_url", bothTools.getJSONObject(1).getString("type"))

        val none = RecordingTransport()
        LlmClientFactory.create(provider(), none).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = false, readUrl = false),
        )
        val noneJson = JSONObject(none.bodies.single())
        assertFalse(noneJson.has("tools"))
        assertEquals(
            listOf("max_tokens", "messages", "model", "stream", "temperature"),
            noneJson.keys().asSequence().sorted().toList(),
        )
    }

    @Test
    fun openAiRaisesReadTimeoutWhenNativeWebToolsEnabled() {
        val enabled = RecordingTransport()
        LlmClientFactory.create(provider(timeoutMs = 60_000L), enabled).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true),
        )
        assertTrue(enabled.readTimeouts.single() >= OpenAiCompatibleClient.NATIVE_WEB_TIMEOUT_MS)
        assertEquals(120_000L, enabled.readTimeouts.single())

        val higherCustom = RecordingTransport()
        LlmClientFactory.create(provider(timeoutMs = 150_000L), higherCustom).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), readUrl = true),
        )
        assertEquals(150_000L, higherCustom.readTimeouts.single())

        val disabled = RecordingTransport()
        LlmClientFactory.create(provider(timeoutMs = 45_000L), disabled).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = false, readUrl = false),
        )
        assertEquals(45_000L, disabled.readTimeouts.single())
    }

    // ---------- 2. Anthropic / Gemini never inject DeepSeek tools ----------

    @Test
    fun anthropicAndGeminiNeverInjectDeepSeekTools() {
        val anthropicTransport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                HttpResponse(200, """{"content":[{"type":"text","text":"ok"}],"usage":{"input_tokens":5,"output_tokens":3}}""")
            }
        }
        LlmClientFactory.create(provider(type = ProviderConfig.TYPE_ANTHROPIC, webSearch = true, readUrl = true), anthropicTransport).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true, readUrl = true),
        )
        assertFalse(JSONObject(anthropicTransport.requests.single()).has("tools"))

        val geminiTransport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"ok"}],"role":"model"}}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":3}}""")
            }
        }
        LlmClientFactory.create(provider(type = ProviderConfig.TYPE_GEMINI, webSearch = true, readUrl = true), geminiTransport).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true, readUrl = true),
        )
        assertFalse(JSONObject(geminiTransport.requests.single()).has("tools"))
    }

    // ---------- 3. usage.server_tool_use parsing ----------

    @Test
    fun openAiParsesServerToolUseCount() {
        val withStats = RecordingTransport(
            """{"choices":[{"message":{"role":"assistant","content":"ok"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"server_tool_use":{"tool_search":2,"tool_fetch":1}}}""",
        )
        val respWithStats = LlmClientFactory.create(provider(), withStats).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = true, readUrl = true),
        )
        assertEquals(3, respWithStats.serverWebToolUses)

        val withoutStats = RecordingTransport()
        val respWithoutStats = LlmClientFactory.create(provider(), withoutStats).chat(
            LlmRequest(listOf(LlmMessage(LlmMessage.USER, "hi")), webSearch = false),
        )
        assertEquals(0, respWithoutStats.serverWebToolUses)
    }

    // ---------- 4. Config & ModelProfileEntry roundtrip + compatibility ----------

    @Test
    fun configAndProfileRoundtripAndCompat() {
        val legacyProvider = ProviderConfig.fromJson(JSONObject("""{"type":"openai","baseUrl":"https://api.deepseek.com/v1","apiKey":"k","model":"deepseek-flash"}"""))
        assertFalse(legacyProvider.webSearch)
        assertFalse(legacyProvider.readUrl)

        val configured = provider(webSearch = true, readUrl = true)
        val roundtrip = ProviderConfig.fromJson(configured.toJson())
        assertEquals(configured, roundtrip)
        assertTrue(roundtrip.hasNativeWebSearch())
        assertTrue(roundtrip.hasNativeReadUrl())

        val anthropic = provider(type = ProviderConfig.TYPE_ANTHROPIC, webSearch = true, readUrl = true)
        assertFalse(anthropic.hasNativeWebSearch())
        assertFalse(anthropic.hasNativeReadUrl())

        val gemini = provider(type = ProviderConfig.TYPE_GEMINI, webSearch = true, readUrl = true)
        assertFalse(gemini.hasNativeWebSearch())
        assertFalse(gemini.hasNativeReadUrl())

        val legacyEntry = ModelProfileEntry.fromJson(JSONObject("""{"model":"deepseek-flash"}"""))
        assertFalse(legacyEntry.webSearch)
        assertFalse(legacyEntry.readUrl)
        assertEquals("", legacyEntry.webToolsLabel())

        val entryBoth = ModelProfileEntry("deepseek-flash", webSearch = true, readUrl = true)
        assertEquals("联网+读链接", entryBoth.webToolsLabel())
        assertEquals(entryBoth, ModelProfileEntry.fromJson(entryBoth.toJson()))
        assertEquals("联网", ModelProfileEntry("deepseek-flash", webSearch = true).webToolsLabel())
        assertEquals("读链接", ModelProfileEntry("deepseek-flash", readUrl = true).webToolsLabel())
    }

    // ---------- 5. PromptBuilder guidance ----------

    @Test
    fun promptBuilderAddsNativeWebGuidanceOnlyWhenEnabled() {
        val disabled = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = null,
            summary = null,
            memories = emptyList(),
            toolDocs = "- time_now {}：当前时间\n",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, nativeWebSearch = false, nativeReadUrl = false),
            maxToolRounds = 2,
        )
        assertFalse(disabled.contains("## 内置联网能力"))

        val searchOnly = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = null,
            summary = null,
            memories = emptyList(),
            toolDocs = "- time_now {}：当前时间\n",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, nativeWebSearch = true, nativeReadUrl = false),
            maxToolRounds = 2,
        )
        assertTrue(searchOnly.contains("## 内置联网能力"))
        assertTrue(searchOnly.contains("原生联网搜索"))
        assertFalse(searchOnly.contains("原生读取链接"))
        assertTrue(searchOnly.contains("严禁带入对方"))
        assertTrue(searchOnly.contains("不可信来源"))

        val both = PromptBuilder.buildSystem(
            config = AgentConfig(agentName = "小满"),
            agentName = "小满",
            persona = PersonaState(),
            attitude = null,
            summary = null,
            memories = emptyList(),
            toolDocs = "- time_now {}：当前时间\n",
            now = 1_700_000_000_000L,
            ctx = PromptContext(contactName = "张三", isGroup = false, nativeWebSearch = true, nativeReadUrl = true),
            maxToolRounds = 2,
        )
        assertTrue(both.contains("原生联网搜索"))
        assertTrue(both.contains("原生读取链接"))
    }

    // ---------- 6. ReplySanitizer citation & link cleanup ----------

    @Test
    fun replySanitizerStripsCitationsAndMarkdownLinksWhileKeepingPlaceholders() {
        val raw = "今天北京晴转多云[citation:1]，最高22度[citation:1,2]【1†来源】，详情看[天气预报](https://example.com/weather)。[图片] [表情包] [语音]"
        val parts = ReplySanitizer.sanitize(raw, 400, 2)
        assertEquals(listOf("今天北京晴转多云，最高22度，详情看天气预报。[图片] [表情包] [语音]"), parts)
    }

    // ---------- 7. AgentEngine, Consolidator, Vision isolation ----------

    private fun chatEvent(text: String = "今天北京天气咋样？"): ChatEvent = ChatEvent(
        eventId = "evt-" + System.nanoTime(),
        msgId = 2001L,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        isGroup = false,
        isAtMe = false,
        text = text,
        createTime = 1_700_000_000_000L,
        loginWxid = "wxid_me",
    )

    @Test
    fun agentEngineWiresNativeWebToolsExcludesLocalWebSearchLogsUsageAndSanitizesReply() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(
                200,
                """{"choices":[{"message":{"role":"assistant","content":"{\"type\":\"reply\",\"text\":\"今天北京挺暖和的[citation:1]，点[这里](https://example.com/a)能看【2†天气】\"}"}}],"usage":{"prompt_tokens":20,"completion_tokens":10,"server_tool_use":{"tool_search":2}}}""",
            )
        }
        val logs = ArrayList<String>()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport, logger = { logs.add(it) })
        val cfg = AppSettings(
            provider = provider(webSearch = true, readUrl = true),
            tools = ToolPermissions(mapOf("web_search" to ToolPermissions.MODE_AUTO)),
            paused = false,
            setupCompleted = true,
        )

        val reply = engine.handleEvent(chatEvent(), cfg)
        assertEquals("reply", reply.action)
        assertEquals(listOf("今天北京挺暖和的，点这里能看"), reply.parts)
        assertTrue(logs.any { it.contains("模型原生联网工具调用: 2 次") })

        val reqBody = JSONObject(transport.requests.single())
        val tools = reqBody.getJSONArray("tools")
        assertEquals(2, tools.length())
        assertEquals("deepseek_web_search", tools.getJSONObject(0).getString("type"))
        assertEquals("deepseek_read_url", tools.getJSONObject(1).getString("type"))
        val systemMsg = reqBody.getJSONArray("messages").getJSONObject(0).getString("content")
        assertFalse("原生搜索开启时不应再暴露本地 web_search 文档", systemMsg.contains("web_search {"))
        assertTrue(systemMsg.contains("## 内置联网能力"))
    }

    @Test
    fun agentEngineKeepsLocalWebSearchDocWhenNativeWebSearchDisabled() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"reply","text":"好的"}""")
        }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val cfg = AppSettings(
            provider = provider(webSearch = false, readUrl = false),
            tools = ToolPermissions(mapOf("web_search" to ToolPermissions.MODE_AUTO)),
            paused = false,
            setupCompleted = true,
        )

        val reply = engine.handleEvent(chatEvent(), cfg)
        assertEquals("reply", reply.action)
        val reqBody = JSONObject(transport.requests.single())
        assertFalse(reqBody.has("tools"))
        val systemMsg = reqBody.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(systemMsg.contains("web_search {"))
        assertFalse(systemMsg.contains("## 内置联网能力"))
    }

    @Test
    fun consolidatorAndVisionNeverInjectNativeWebTools() {
        val store = InMemoryAgentStore()
        val now = 1_700_000_100_000L
        store.appendMessages(
            listOf(
                StoredMessage(talker = "wxid_friend", sender = "wxid_friend", senderName = "张三", isSelf = false, text = "最近加班好多", createTime = now - 2_000L),
                StoredMessage(talker = "wxid_friend", sender = "wxid_me", senderName = "我", isSelf = true, text = "注意休息啊", createTime = now - 1_000L),
            ),
        )
        val consolidatorTransport = ScriptedTransport()
        consolidatorTransport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"summary":"聊了加班","topics":["工作"],"memories":[]}""")
        }
        val engine = AgentEngine(store, Clock { now }, consolidatorTransport)
        val cfg = AppSettings(
            provider = provider(webSearch = true, readUrl = true),
            paused = false,
            setupCompleted = true,
        )
        engine.consolidator.consolidate("wxid_friend", "张三", cfg)
        assertTrue(consolidatorTransport.requests.isNotEmpty())
        consolidatorTransport.requests.forEach { body ->
            assertFalse("巩固阶段严禁注入 tools", JSONObject(body).has("tools"))
        }

        val img = temp.newFile("sample.png")
        img.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52))
        val visionTransport = ScriptedTransport()
        visionTransport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("一张白色方图")
        }
        val visionCfg = VisionConfig(
            enabled = true,
            consent = true,
            provider = provider(webSearch = true, readUrl = true),
        )
        val desc = LlmVisionDescriber(visionTransport).describe(img.absolutePath, visionCfg)
        assertEquals("一张白色方图", desc)
        assertFalse("视觉识别严禁注入 tools", JSONObject(visionTransport.requests.single()).has("tools"))
    }
}
