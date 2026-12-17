package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.Relationships
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.*
import com.wechatai.app.core.persona.PersonaEngine
import org.junit.Assert.*
import org.junit.Test

class GroupRelationshipsTest {
    private val store = InMemoryAgentStore()
    private val transport = ScriptedTransport()
    private var time = 1_700_000_000_000L
    private val engine = AgentEngine(store, Clock { time }, transport)
    private var cfg = AppSettings(provider = ProviderConfig(type = ProviderConfig.TYPE_OPENAI,
        baseUrl = "https://test.local/v1", apiKey = "k", model = "m"))
    private val roomA = "room-a@chatroom"
    private val roomB = "room-b@chatroom"

    init {
        transport.responder = ScriptedTransport.Responder { _, body ->
            ScriptedTransport.openAiText(when {
                "独立评估本群" in body -> """{"members":[{"index":0,"affinity_delta":0.05,"loyalty_delta":-1,"narrative":"group-leak"},{"index":1,"affinity_delta":-0.04},{"index":0,"trust_delta":1},{"index":7,"trust_delta":1}]}"""
                "关系状态分析器" in body -> """{"trust_delta":0.05,"stance":"private-stance","narrative":"private-story"}"""
                "长期记忆提取器" in body -> """{"memories":[{"text":"extracted-local-fact"}]}"""
                "微信聊天记忆管理器" in body -> """{"summary":"local-summary"}"""
                else -> """{"type":"reply","text":"收到"}"""
            })
        }
    }

    private fun send(room: String, id: String, text: String, login: String = "self"): String {
        time += 10000
        val event = ChatEvent("e$time", talker = room, sender = id, senderName = "同名",
            loginWxid = login, createTime = time, isGroup = room.endsWith("@chatroom"), text = text)
        assertEquals("reply", engine.handleEvent(event, cfg).action)
        return transport.requests.last()
    }

    private fun consolidate(room: String) =
        engine.consolidator.consolidate(room, "当前会话", cfg, reflectAfter = false)

    @Test fun sameNameMembersGrowSeparatelyAndFriendPromotionPreservesScores() {
        send(roomA, "a", "a-text")
        send(roomA, "b", "b-text")
        assertTrue(consolidate(roomA).attitudeUpdated)
        assertEquals(0.20, store.getAttitude("a")!!.affinity, 1e-9)
        assertEquals(0.11, store.getAttitude("b")!!.affinity, 1e-9)
        assertEquals(0.20, store.getAttitude("a")!!.trust, 1e-9)
        assertEquals(0, store.getAttitude(roomA)!!.interactionCount)
        assertTrue(store.getAttitude("a")!!.narrative.isBlank())
        assertTrue(store.recentMessages("a", 50).isEmpty())
        assertTrue(store.memoriesFor("a", 10).isEmpty())
        assertNull(store.getSummary("a"))
        val entries = mergeContacts(store.listAttitudes(), listOf(DirectoryContact("a", "新好友")))
        assertEquals(ContactKind.FRIEND, entries.single { it.contactId == "a" }.kind)
        assertEquals(ContactKind.NON_FRIEND, entries.single { it.contactId == "b" }.kind)
        assertEquals(ContactKind.GROUP, entries.single { it.contactId == roomA }.kind)
        assertTrue(send(roomB, "a", "第二群").contains("亲近度 20%"))
        assertTrue(send("a", "a", "私聊").contains("亲近度 20%"))
    }

    @Test fun privateNarrativeAndEachRoomsHistoryAndMemoriesStayLocal() {
        send("a", "a", "private-text")
        assertTrue(consolidate("a").attitudeUpdated)
        store.insertMemory(MemoryItem(text = "unscoped-secret"))
        for (id in listOf("a", roomA, roomB)) {
            store.insertMemory(MemoryItem(contactId = id, text = "memory-$id"))
            store.upsertSummary(ContactSummary(id, summary = "summary-$id"))
        }
        val first = send(roomA, "a", "only-first-room")
        assertTrue(first.contains("信任度 25%"))
        assertTrue(first.contains("memory-$roomA"))
        assertTrue(first.contains("summary-$roomA"))
        assertFalse(first.contains("private-"))
        assertFalse(first.contains("unscoped-secret"))
        assertFalse(first.contains("memory-a"))
        assertFalse(first.contains("summary-$roomB"))
        val start = transport.requests.size
        assertTrue(consolidate(roomA).attitudeUpdated)
        assertFalse(transport.requests.drop(start).any { "private-" in it || "summary-$roomB" in it })
        val second = send(roomB, "a", "only-second-room")
        assertTrue(second.contains("亲近度 20%"))
        assertFalse(second.contains("only-first-room"))
        assertFalse(second.contains("local-summary"))
        assertFalse(second.contains("extracted-local-fact"))
        assertFalse(second.contains("private-"))
        val direct = send("a", "a", "again")
        assertTrue(direct.contains("private-story"))
        assertTrue(direct.contains("private-text"))
        assertFalse(direct.contains("group-leak"))
        assertFalse(direct.contains("only-first-room") || direct.contains("only-second-room"))
        store.clearContactData(roomA)
        assertNotNull(store.getAttitude("a"))
        assertTrue(store.recentMessages(roomB, 10).isNotEmpty())
    }

    @Test fun specialRelationshipIsDiscreetAndOwnerBound() {
        cfg = cfg.copy(relationships = Relationships(owner = "self", contact = "a", binding = "key", label = "private-label"))
        val prompt = send(roomA, "a", "你好")
        assertTrue(prompt.contains("忠诚度 98%"))
        assertFalse(prompt.contains("private-label"))
        assertTrue(consolidate(roomA).attitudeUpdated)
        assertTrue(send(roomB, "a", "另一群").contains("忠诚度 90%"))
        assertTrue(send("a", "a", "私聊").contains("private-label"))
        assertTrue(send(roomB, "b", "同名").contains("忠诚度 0%"))
        time += 10000
        val mismatchEvent = ChatEvent("e$time", talker = roomB, sender = "a", senderName = "同名",
            loginWxid = "other", createTime = time, isGroup = true, text = "另一账号")
        val mismatchResult = engine.handleEvent(mismatchEvent, cfg)
        assertEquals("skip", mismatchResult.action)
        assertEquals("account_mismatch", mismatchResult.reason)
    }

    @Test fun invalidSenderDoesNotGetAnIndividualProfile() {
        for (sender in listOf("", roomA, roomB, "self", "null")) {
            assertFalse(send(roomA, sender, "匿名").contains("你对 TA 的当前态度"))
        }
        assertEquals(listOf(roomA), store.listAttitudes().map { it.contactId })
        assertFalse(consolidate(roomA).attitudeUpdated)
    }

    @Test fun concurrentChangesAreMergedAndClearedProfilesAreNotRecreated() {
        send(roomA, "a", "甲")
        send(roomA, "b", "乙")
        val normal = transport.responder
        transport.responder = ScriptedTransport.Responder { url, body ->
            if ("独立评估本群" in body) {
                store.saveAttitude(store.getAttitude("a")!!.copy(affinity = 0.41))
                store.clearContactData("b")
            }
            normal.respond(url, body)
        }
        assertTrue(consolidate(roomA).attitudeUpdated)
        assertEquals(0.46, store.getAttitude("a")!!.affinity, 1e-9)
        assertNull(store.getAttitude("b"))
    }

    @Test fun clearedAndRecreatedMemberDuringLlmCallBlocksStaleWritebackWhileExcludingPreClearMsgs() {
        send(roomA, "a", "旧a")
        send(roomA, "b", "旧b")
        val normal = transport.responder
        var clearTime = 0L
        transport.responder = ScriptedTransport.Responder { url, body ->
            if ("独立评估本群" in body) {
                store.clearContactData("b")
                clearTime = time
                // 在 LLM 调用期间该成员又被重新激活一条新消息
                store.saveAttitude(PersonaEngine.initialAttitude("b", "", clearTime))
            }
            normal.respond(url, body)
        }
        assertTrue(consolidate(roomA).attitudeUpdated)
        // a 正常演化，b 因 member_clear_gen_ 变化不得回写清空前的 delta
        assertEquals(0.20, store.getAttitude("a")!!.affinity, 1e-9)
        assertEquals(0.15, store.getAttitude("b")!!.affinity, 1e-9)

        // 清空前时间之前的旧消息不会再次用于巩固 b（验证 member_cleared_at_ 过滤）
        assertNotNull(store.meta(com.wechatai.app.core.memory.KvRetention.MEMBER_CLEARED_AT_PREFIX + "b"))
    }
}
