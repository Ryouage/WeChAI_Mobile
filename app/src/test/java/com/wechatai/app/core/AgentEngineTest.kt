package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.media.ImageDescriber
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.MemoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentEngineTest {

    private fun settings(
        provider: ProviderConfig = ProviderConfig(
            type = ProviderConfig.TYPE_OPENAI,
            name = "Test",
            baseUrl = "http://test.local/v1",
            apiKey = "test-key",
            model = "test-model",
        ),
        agent: AgentConfig = AgentConfig(agentName = "小满", evolutionEnabled = true),
        tools: ToolPermissions = ToolPermissions(),
    ): AppSettings = AppSettings(provider = provider, agent = agent, tools = tools, paused = false, setupCompleted = true)

    private fun event(text: String = "在吗？"): ChatEvent = ChatEvent(
        eventId = "evt-" + System.nanoTime(),
        msgId = 1001,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        isGroup = false,
        isAtMe = false,
        text = text,
        createTime = 1_700_000_000_000L,
        history = listOf(
            HistoryItem(sender = "wxid_friend", senderName = "张三", isSelf = false, text = "周末有空吗", createTime = 1_699_999_000_000L),
            HistoryItem(sender = "wxid_me", senderName = "我", isSelf = true, text = "应该有", createTime = 1_699_999_500_000L),
        ),
        loginWxid = "wxid_me",
    )

    @Test
    fun repliesAndStoresMessages() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"在的，怎么了？\"}") }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val reply = engine.handleEvent(event(), settings())
        assertEquals("reply", reply.action)
        assertEquals("在的，怎么了？", reply.parts.joinToString(""))
        val msgs = store.recentMessages("wxid_friend", 10)
        assertEquals(2, msgs.size)
        assertTrue(msgs[0].isSelf.not())
        assertTrue(msgs[1].isSelf)
    }

    @Test
    fun fallsBackToPlainTextReply() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("好的呀，没问题") }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val reply = engine.handleEvent(event(), settings())
        assertEquals("reply", reply.action)
        assertEquals("好的呀，没问题", reply.parts.joinToString(""))
    }

    @Test
    fun toolCallIsExecutedWhenAllowed() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        var step = 0
        transport.responder = ScriptedTransport.Responder { _, _ ->
            step++
            if (step == 1) {
                ScriptedTransport.openAiText("{\"type\":\"tool\",\"tool\":\"time_now\",\"args\":{}}")
            } else {
                ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"现在是下午\"}")
            }
        }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val reply = engine.handleEvent(event(), settings())
        assertEquals("reply", reply.action)
        assertEquals(1, reply.toolCalls.size)
        assertTrue(reply.toolCalls[0].ok)
        val audits = store.listToolAudit(10)
        assertEquals(1, audits.size)
        assertEquals("time_now", audits[0].tool)
    }

    @Test
    fun deniedToolIsReportedAndStillReplies() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        var step = 0
        transport.responder = ScriptedTransport.Responder { _, _ ->
            step++
            if (step == 1) {
                ScriptedTransport.openAiText("{\"type\":\"tool\",\"tool\":\"memory_search\",\"args\":{\"query\":\"猫\"}}")
            } else {
                ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"我记性不太好，你再说说？\"}")
            }
        }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val tools = ToolPermissions(mapOf("memory_search" to ToolPermissions.MODE_OFF))
        val reply = engine.handleEvent(event(), settings(tools = tools))
        assertEquals("reply", reply.action)
        assertEquals(1, reply.toolCalls.size)
        assertTrue(!reply.toolCalls[0].ok)
        assertEquals(1, store.listToolAudit(10).size)
        assertEquals(false, store.listToolAudit(10)[0].ok)
    }

    @Test
    fun llmHttpErrorReturnsErrorAction() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(500, "{\"error\":{\"message\":\"boom\"}}")
        }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val reply = engine.handleEvent(event(), settings())
        assertEquals("error", reply.action)
        assertEquals("llm_error", reply.code)
    }

    @Test
    fun pausedReturnsSkip() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val paused = settings().copy(paused = true)
        val reply = engine.handleEvent(event(), paused)
        assertEquals("skip", reply.action)
        assertEquals("paused", reply.reason)
    }

    @Test
    fun duplicateEventSkipped() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"嗯\"}") }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val ev = event()
        engine.handleEvent(ev, settings())
        val second = engine.handleEvent(ev, settings())
        assertEquals("skip", second.action)
        assertEquals("duplicate", second.reason)
    }

    private fun imageEvent(): ChatEvent = ChatEvent(
        eventId = "evt-img-" + System.nanoTime(),
        msgId = 2002,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        isGroup = false,
        isAtMe = false,
        text = "[图片]",
        createTime = 1_700_000_000_000L,
        msgType = ChatEvent.MSG_TYPE_IMAGE,
        mediaPath = "/data/local/tmp/wcai_img_test.jpg",
        loginWxid = "wxid_me",
    )

    @Test
    fun imageEventUsesPlaceholderAndAntiFabricationPrompt() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"图片收到啦\"}")
        }
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val reply = engine.handleEvent(imageEvent(), settings())
        assertEquals("reply", reply.action)
        assertEquals("图片收到啦", reply.parts.joinToString(""))
        val msgs = store.recentMessages("wxid_friend", 10)
        assertEquals(2, msgs.size)
        assertEquals("[图片]", msgs[0].text)
        val prompt = engine.buildDebugPrompt(imageEvent(), settings())
        assertTrue("prompt 应包含占位标记", prompt.contains("[图片]"))
        assertTrue("prompt 应禁止编造图片细节", prompt.contains("不要编造"))
        val lastRequest = transport.requests.last()
        assertTrue(lastRequest.contains("[图片]"))
        assertTrue(lastRequest.contains("不要编造"))
    }

    private fun visionSettings(): AppSettings = settings().copy(
        vision = VisionConfig(
            enabled = true,
            consent = true,
            provider = ProviderConfig(
                type = ProviderConfig.TYPE_OPENAI,
                name = "Vision",
                baseUrl = "http://vision.local/v1",
                apiKey = "vk",
                model = "vl",
            ),
        )
    )

    @Test
    fun imageEventWithVisionInjectsDescriptionIntoPrompt() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"这只猫好可爱\"}")
        }
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { _, _ -> "一只橘猫趴在窗台上" },
        )
        val reply = engine.handleEvent(imageEvent(), visionSettings())
        assertEquals("reply", reply.action)
        val request = transport.requests.last()
        assertTrue("视觉识别结果应进入提示词", request.contains("一只橘猫趴在窗台上"))
        assertTrue("提示词应说明视觉模型", request.contains("视觉模型"))
        assertTrue("视觉识别结果应附带在当前消息文本里", request.contains("（图片内容：一只橘猫趴在窗台上）"))
    }

    @Test
    fun imageEventWithoutVisionKeepsPlaceholderAndSkipsDescriber() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"图片收到\"}")
        }
        var called = false
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { _, _ ->
                called = true
                "不应调用"
            },
        )
        val reply = engine.handleEvent(imageEvent(), settings())
        assertEquals("reply", reply.action)
        assertFalse("视觉未配置时不应调用描述器", called)
        val request = transport.requests.last()
        assertTrue("未配置视觉时仍用占位提示", request.contains("看不到"))
        assertFalse(request.contains("不应调用"))
    }

    @Test
    fun imageEventVisionFailureFallsBackToPlaceholder() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("{\"type\":\"reply\",\"text\":\"图片收到\"}")
        }
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { _, _ -> null },
        )
        val reply = engine.handleEvent(imageEvent(), visionSettings())
        assertEquals("reply", reply.action)
        assertTrue("视觉失败时回落占位提示", transport.requests.last().contains("看不到"))
    }

    private fun emojiEvent(): ChatEvent = ChatEvent(
        eventId = "evt-emoji-" + System.nanoTime(),
        msgId = 3003,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "张三",
        isGroup = false,
        isAtMe = false,
        text = "[表情包]",
        createTime = 1_700_000_000_000L,
        msgType = ChatEvent.MSG_TYPE_EMOJI,
        mediaPath = "/data/local/tmp/wcai_emoji_test.png",
        loginWxid = "wxid_me",
    )

    @Test
    fun emojiEventWithVisionInjectsDescriptionIntoPrompt() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"reply","text":"哈哈这个狗子好可爱"}""")
        }
        var describedPath: String? = null
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { path, _ ->
                describedPath = path
                "一只柴犬咧着嘴笑"
            },
        )
        val reply = engine.handleEvent(emojiEvent(), visionSettings())
        assertEquals("reply", reply.action)
        assertEquals("表情包也应走本地媒体路径做视觉识别", "/data/local/tmp/wcai_emoji_test.png", describedPath)
        val request = transport.requests.last()
        assertTrue("表情包识别结果应进入提示词", request.contains("一只柴犬咧着嘴笑"))
        assertTrue("提示词应包含表情包说明", request.contains("表情包"))
        assertTrue("提示词应说明视觉模型", request.contains("视觉模型"))
        assertTrue("当前消息文本应附带识别结果", request.contains("（图片内容：一只柴犬咧着嘴笑）"))
    }

    @Test
    fun emojiEventWithoutVisionKeepsPlaceholderAndSkipsDescriber() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"reply","text":"表情包收到"}""")
        }
        var called = false
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { _, _ ->
                called = true
                "不应调用"
            },
        )
        val reply = engine.handleEvent(emojiEvent(), settings())
        assertEquals("reply", reply.action)
        assertFalse("视觉未配置时表情包也不应调用描述器", called)
        val request = transport.requests.last()
        assertTrue("未配置视觉时仍用 Phase A 占位提示", request.contains("[表情包]"))
        assertTrue("应说明无法读取表情包", request.contains("无法读取"))
        assertFalse(request.contains("不应调用"))
        assertFalse("无描述时不应注入图片内容", request.contains("（图片内容："))
    }

    @Test
    fun emojiEventVisionFailureFallsBackToPlaceholder() {
        val store = InMemoryAgentStore()
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"reply","text":"表情包收到"}""")
        }
        val engine = AgentEngine(
            store, Clock { 1_700_000_100_000L }, transport,
            ImageDescriber { _, _ -> null },
        )
        val reply = engine.handleEvent(emojiEvent(), visionSettings())
        assertEquals("reply", reply.action)
        val request = transport.requests.last()
        assertTrue("视觉失败时回落表情包占位", request.contains("无法读取"))
        assertFalse("视觉失败时不应注入识别结果", request.contains("（图片内容："))
    }

    @Test
    fun debugPromptContainsMemoryAndPersona() {
        val store = InMemoryAgentStore()
        store.insertMemory(MemoryItem(contactId = "wxid_friend", text = "对方养了一只叫豆豆的猫", importance = 8, createdAt = 1_700_000_000_000L))
        val transport = ScriptedTransport()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, transport)
        val prompt = engine.buildDebugPrompt(event("豆豆最近怎么样"), settings())
        assertTrue(prompt.contains("豆豆"))
        assertTrue(prompt.contains("小满"))
        assertTrue(prompt.contains("你的自我认知"))
        assertTrue(prompt.contains("output") || prompt.contains("输出格式"))
    }
}
