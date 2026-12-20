package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.NaturalToolRequest
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.model.ChatEvent
import org.junit.Assert.*
import org.junit.Test

class NaturalToolRequestTest {
    private val store = InMemoryAgentStore()
    private val transport = ScriptedTransport()
    private var now = 1_700_000_000_000L
    private val engine = AgentEngine(store, Clock { now }, transport)
    private val settings = AppSettings(
        agent = AgentConfig(maxPromptChars = 600, evolutionEnabled = false),
        provider = ProviderConfig(type = "openai", baseUrl = "https://test.local/v1", apiKey = "k", model = "m"),
        tools = ToolPermissions(mapOf("note_add" to "auto", "note_list" to "auto")),
    )

    private fun send(text: String, tool: String, who: String = "alice", cfg: AppSettings = settings): List<String> {
        now += 1000
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("""{"type":"tool","tool":"$tool","args":{"text":"模型改写"}}""")
        }
        return engine.handleEvent(ChatEvent("e$now", talker = who, sender = who, loginWxid = "self",
            text = text, createTime = now), cfg).parts
    }

    @Test fun onlyOriginalNoteIsPersistedAndFollowUpsStayInConversation() {
        send("帮我记一条笔记：带伞", "note_add")
        assertEquals("带伞", send("列出我的笔记", "note_list").single())
        send("再记一条：买书", "note_add")
        val notes = send("刚才记了什么？", "note_list").single()
        assertTrue("带伞" in notes && "买书" in notes && "模型改写" !in notes)
        assertTrue(send("看看我的笔记", "note_list", "bob").single().contains("暂无"))
        assertEquals(2, store.notesFor("alice", 10).size)
        assertEquals(5, store.listToolAudit(10).size)
    }

    @Test fun disabledLockedAndWrongToolCannotWriteOrClaimSuccess() {
        val off = settings.copy(tools = ToolPermissions(mapOf("note_add" to "off")))
        val text = "记笔记：测试"
        assertTrue(send(text, "note_add", cfg = off).single().contains("没有保存"))
        store.setMeta(MemoryPolicy.keyFor("alice"), "1")
        assertTrue(send(text, "note_add").single().contains("没有保存"))
        assertTrue(transport.requests.isEmpty())
        assertTrue(send("现在几点？", "note_add", "bob").single().contains("没能查到"))
        assertTrue(store.listToolAudit(10).isEmpty())
        assertTrue(store.allMemories(10).isEmpty())
    }

    @Test fun paraphrasesAndRecentNoteLimit() {
        assertEquals("time_now", NaturalToolRequest.detect("今天周几？", null)?.tool)
        send("请把周三取快递记在笔记里", "note_add")
        send("再加一条：买菜", "note_add")
        send("再记一条：跑步", "note_add")
        val recent = send("把最近的两条发给我", "note_list").single()
        assertTrue("买菜" in recent && "跑步" in recent && "取快递" !in recent)
    }

    @Test fun noImplicitWritesFromNegationsQuotesOrUnrelatedFollowUps() {
        for (text in listOf("别帮我记笔记：测试", "不用记笔记", "他说：记笔记：一句话", "再记一条：牛奶", "几点开会？", "把这句话不要记在笔记里")) {
            assertNull(text, NaturalToolRequest.detect(text, "聊聊电影"))
        }
    }
}
