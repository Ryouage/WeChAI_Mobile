package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.MemoryItem
import org.junit.Assert.assertEquals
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
