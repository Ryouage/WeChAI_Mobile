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

    @Test fun cancellationCannotSeedFollowUpOrEraseContentNegation() {
        assertTrue(send("帮我记一条笔记：周三取票，算了，别记了", "note_add").single().contains("没有保存"))
        assertTrue(send("再记一条：草稿", "note_add").single().contains("吗"))
        send("帮我记一下吧", "note_add")
        send("把那条记一下", "note_add")
        assertTrue(transport.requests.isEmpty())
        assertTrue(store.allMemories(10).isEmpty())
        send("记笔记：不要忘了带伞", "note_add")
        assertEquals("不要忘了带伞", store.notesFor("alice", 10).single().text)
    }

    @Test fun casualFollowUpsUseRealOrderAndStopAfterTopicChange() {
        send("麻烦帮我记个笔记，明早带伞", "note_add")
        send("再来一条，周末买茶", "note_add")
        assertEquals("周末买茶", send("刚刚那条是啥来着？", "note_list").single())
        assertEquals("明早带伞", send("那前一条呢？", "note_list").single())
        assertTrue(send("全都给我瞅瞅", "note_list").single().contains("周末买茶"))
        assertTrue(send("这会儿几点啦？", "time_now").single().contains("星期"))
        send("再来一条，草稿", "note_add")
        assertEquals(2, store.notesFor("alice", 10).size)
        assertEquals(6, transport.requests.size)
    }

    @Test fun vagueContentAndUnrelatedHistoryDoNotAuthorizeWrites() {
        for (text in listOf("笔记里有啥？", "笔记里都有啥？", "我的笔记里有什么？")) {
            assertEquals("note_list", NaturalToolRequest.detect(text, null)?.tool)
        }
        assertEquals("取消周会", NaturalToolRequest.detect("记个笔记，取消周会", null)?.note)
        for (text in listOf("帮我记个笔记，那个吧", "记笔记：……", "记笔记：周五出门，取消")) {
            assertNull(NaturalToolRequest.detect(text, null))
            assertNotNull(NaturalToolRequest.clarification(text) { true })
        }
        val previous = com.wechatai.app.core.model.StoredMessage(talker = "room", sender = "bob",
            senderName = "Bob", isSelf = false, text = "那前一条呢？", createTime = 1, eventId = "p")
        val reply = previous.copy(isSelf = true, text = "一则笑话")
        assertNull(NaturalToolRequest.priorNote(listOf(previous, reply), "bob", "new"))
        val saved = listOf(previous.copy(text = "记笔记：雨伞"), reply.copy(text = "笔记已保存。"))
        assertNull(NaturalToolRequest.priorNote(saved, "alice", "new"))
        assertNotNull(NaturalToolRequest.priorNote(saved, "bob", "new"))
    }

    @Test fun explicitRefusalsAndCapabilityQuestionsNeverAskTheModelToWrite() {
        for (text in listOf("别把这句话记到笔记里", "请不要保存这条笔记", "不用帮我记笔记了")) {
            assertTrue(send(text, "note_add").single().contains("没有保存"))
        }
        assertTrue(send("你能记笔记吗？", "note_add").single().startsWith("可以"))
        store.setMeta(MemoryPolicy.keyFor("alice"), "1")
        assertTrue(send("你能记笔记吗？", "note_add").single().contains("不能"))
        assertTrue(transport.requests.isEmpty())
        assertTrue(store.allMemories(10).isEmpty())
    }

    @Test fun meetingTimeIsNotTheCurrentClock() {
        val question = "不用查时间，我问的是明天几点开会？"
        assertTrue(send(question, "time_now").single().contains("会议通知"))
        assertTrue(transport.requests.isEmpty())
        assertFalse(NaturalToolRequest.missingMeetingTime(question, sequenceOf("明天上午十点开会")))
        assertFalse(NaturalToolRequest.missingMeetingTime("你觉得几点开会合适？", emptySequence()))
    }

    @Test fun quotedRequestIsNotAWriteOrASaveConfirmation() {
        val text = "他说“帮我记个笔记：买糖”，这句话怎么翻译？"
        assertTrue(NaturalToolRequest.quotedRequest(text))
        assertNull(NaturalToolRequest.detect(text, null))
        assertFalse(NaturalToolRequest.checkQuotedReply(text, "记下来了：买糖").contains("记下来了"))
        assertFalse(NaturalToolRequest.checkQuotedReply("她说「再记一条笔记：寄信」，是什么意思？", "好的，记下来：寄信。").contains("记下来"))
        assertEquals("Take a note", NaturalToolRequest.checkQuotedReply(text, "Take a note"))
    }

    @Test fun noImplicitWritesFromNegationsQuotesOrUnrelatedFollowUps() {
        for (text in listOf("别帮我记笔记：测试", "不用记笔记", "他说：记笔记：一句话", "再记一条：牛奶", "几点开会？", "把这句话不要记在笔记里")) {
            assertNull(text, NaturalToolRequest.detect(text, "聊聊电影"))
        }
    }
}
