package com.wechatai.app.core

import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolAudit
import com.wechatai.app.core.memory.StoreStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1-4：DB kv 保留策略（清空联系人指针 / seen_event 过期清理 / vision_desc 条数上限）纯 JVM 单测 */
class KVRetentionTest {

    private val talker = "wxid_friend"

    @Test
    fun clearContactDataRemovesContactKvPointers() {
        val store = InMemoryAgentStore()
        store.setMeta(KvRetention.MEDIA_LAST_PREFIX + talker, "{}")
        store.setMeta(KvRetention.LAST_CONSOLIDATED_PREFIX + talker, "1700000000000")
        store.setMeta(KvRetention.MUTE_PREFIX + talker, "1")
        // 其它联系人/全局键不得被误删
        store.setMeta(KvRetention.MEDIA_LAST_PREFIX + "wxid_other", "{}")
        store.setMeta("replies_total", "7")
        store.setMeta(KvRetention.SEEN_EVENT_PREFIX + "evt-1", "1700000000000")

        store.clearContactData(talker)

        assertNull("media_last_ 指针必须删除（否则重发命中已清空的媒体）", store.meta(KvRetention.MEDIA_LAST_PREFIX + talker))
        assertNull("last_consolidated_ 必须删除", store.meta(KvRetention.LAST_CONSOLIDATED_PREFIX + talker))
        assertNull("mute_ 必须删除", store.meta(KvRetention.MUTE_PREFIX + talker))
        assertNotNull("其它联系人的指针不受影响", store.meta(KvRetention.MEDIA_LAST_PREFIX + "wxid_other"))
        assertEquals("全局计数键不受影响", "7", store.meta("replies_total"))
        assertNotNull("seen_event_ 无联系人维度，不清空", store.meta(KvRetention.SEEN_EVENT_PREFIX + "evt-1"))
    }

    @Test
    fun contactKeysAreExactAndParameterFriendly() {
        val keys = KvRetention.contactKeys(talker)
        assertEquals("包含 4 个基础联系人键 + 4 个分阶段巩固游标键", 8, keys.size)
        assertEquals(KvRetention.MEDIA_LAST_PREFIX + talker, keys[0])
        assertEquals(KvRetention.LAST_CONSOLIDATED_PREFIX + talker, keys[1])
        assertEquals(KvRetention.LAST_CONSOLIDATED_ID_PREFIX + talker, keys[2])
        assertEquals(KvRetention.LAST_SUMMARY_ID_PREFIX + talker, keys[3])
        assertEquals(KvRetention.LAST_EXTRACT_ID_PREFIX + talker, keys[4])
        assertEquals(KvRetention.LAST_ATTITUDE_ID_PREFIX + talker, keys[5])
        assertEquals(KvRetention.MUTE_PREFIX + talker, keys[6])
        assertEquals("P2-4：记忆开关键也必须随联系人清空", com.wechatai.app.core.memory.MemoryPolicy.keyFor(talker), keys[7])
        assertFalse("member_clear_gen_ 用于竞态拦截，不得随清空删除", (KvRetention.MEMBER_CLEAR_GEN_PREFIX + talker) in keys)
        assertFalse("member_cleared_at_ 用于过滤清理前消息，不得随清空删除", (KvRetention.MEMBER_CLEARED_AT_PREFIX + talker) in keys)
        assertTrue(KvRetention.isContactKey(KvRetention.MEDIA_LAST_PREFIX + talker, talker))
        assertFalse("前缀相同但不是同一联系人", KvRetention.isContactKey(KvRetention.MEDIA_LAST_PREFIX + talker + "x", talker))
        // 键名里带引号/分号也只作为绑定参数值，不影响 SQL 结构
        val injected = "wxid_x' OR '1'='1"
        assertTrue(KvRetention.contactKeys(injected).all { it.contains(injected) })
    }

    @Test
    fun seenEventCutoffIsSevenDaysAndPruneDropsOnlyExpired() {
        val now = 1_700_000_000_000L
        assertEquals(KvRetention.SEEN_EVENT_TTL_MS, now - KvRetention.seenEventCutoff(now))
        assertEquals(7L * 24 * 60 * 60 * 1000, KvRetention.SEEN_EVENT_TTL_MS)

        val store = InMemoryAgentStore()
        store.setMeta(KvRetention.SEEN_EVENT_PREFIX + "old", (now - 8L * 24 * 60 * 60 * 1000).toString())
        store.setMeta(KvRetention.SEEN_EVENT_PREFIX + "new", (now - 60_000L).toString())
        store.setMeta("last_event_at", (now - 8L * 24 * 60 * 60 * 1000).toString())

        val removed = store.pruneSeenEvents(KvRetention.seenEventCutoff(now))

        assertEquals("只删过期的 seen_event_*", 1, removed)
        assertNull(store.meta(KvRetention.SEEN_EVENT_PREFIX + "old"))
        assertNotNull("未过期的去重键必须保留", store.meta(KvRetention.SEEN_EVENT_PREFIX + "new"))
        assertNotNull("非 seen_event_ 前缀的键不得被删", store.meta("last_event_at"))
    }

    @Test
    fun interfaceDefaultImplsAreNoOps() {
        // 接口默认实现：未实现该能力的旧/测试 store 不报错、不删任何东西
        val defaulted = minimalStore()
        assertEquals("pruneSeenEvents 默认返回 0", 0, defaulted.pruneSeenEvents(1L))
        assertEquals("trimVisionDescs 默认返回 0", 0, defaulted.trimVisionDescs(1))
    }

    @Test
    fun trimVisionDescsKeepsMostRecentEntriesUpToCap() {
        val store = InMemoryAgentStore()
        val total = KvRetention.VISION_DESC_MAX + 5
        for (i in 1..total) {
            store.setMeta(KvRetention.VISION_DESC_PREFIX + i, "d" + i)
        }
        store.setMeta(KvRetention.MEDIA_LAST_PREFIX + talker, "{}")

        val removed = store.trimVisionDescs(KvRetention.VISION_DESC_MAX)

        assertEquals("超出上限的 5 条应被删除", 5, removed)
        assertNull("最早写入的条目被裁剪", store.meta(KvRetention.VISION_DESC_PREFIX + 1))
        assertNotNull("最新的条目保留", store.meta(KvRetention.VISION_DESC_PREFIX + total))
        assertNotNull("非 vision_desc_ 的键不受影响", store.meta(KvRetention.MEDIA_LAST_PREFIX + talker))
        var kept = 0
        for (i in 1..total) {
            if (store.meta(KvRetention.VISION_DESC_PREFIX + i) != null) kept++
        }
        assertEquals("保留条数等于上限", KvRetention.VISION_DESC_MAX, kept)
    }

    @Test
    fun trimVisionDescsIsNoOpBelowCap() {
        val store = InMemoryAgentStore()
        store.setMeta(KvRetention.VISION_DESC_PREFIX + "a", "x")
        assertEquals(0, store.trimVisionDescs(KvRetention.VISION_DESC_MAX))
        assertNotNull(store.meta(KvRetention.VISION_DESC_PREFIX + "a"))
        assertEquals("keep<=0 时不删除任何条目", 0, store.trimVisionDescs(0))
    }

    @Test
    fun capAndTtlMatchDecisionPoint() {
        assertEquals("vision_desc_* 上限 500 条（决策点 4）", 500, KvRetention.VISION_DESC_MAX)
        assertEquals("seen_event_* 保留 7 天（决策点 4）", 7L * 24 * 60 * 60 * 1000, KvRetention.SEEN_EVENT_TTL_MS)
        assertEquals("清理节流 24h", 24L * 60 * 60 * 1000, KvRetention.SEEN_EVENT_PRUNE_INTERVAL_MS)
        assertTrue(KvRetention.isVisionDescKey("vision_desc_abc"))
        assertTrue(KvRetention.isSeenEventKey("seen_event_evt-1"))
        assertFalse(KvRetention.isSeenEventKey("vision_desc_evt-1"))
    }

    /** 只实现必需成员的最小 store，用来验证接口默认实现 */
    private fun minimalStore(): AgentStore = object : AgentStore {
        override fun appendMessages(messages: List<StoredMessage>) {}
        override fun recentMessages(talker: String, limit: Int): List<StoredMessage> = emptyList()
        override fun messagesAfterId(talker: String, afterId: Long, limit: Int): List<StoredMessage> = emptyList()
        override fun countMessagesAfterId(talker: String, afterId: Long): Int = 0
        override fun lastMessageTime(talker: String): Long = 0L
        override fun clearMessages(talker: String) {}
        override fun insertMemory(m: MemoryItem): Long = 0L
        override fun updateMemory(m: MemoryItem) {}
        override fun memoriesFor(contactId: String?, limit: Int): List<MemoryItem> = emptyList()
        override fun allMemories(limit: Int): List<MemoryItem> = emptyList()
        override fun sharedMemories(limit: Int): List<MemoryItem> = emptyList()
        override fun deleteMemory(id: Long) {}
        override fun touchMemories(ids: List<Long>, at: Long) {}
        override fun getSummary(contactId: String): ContactSummary? = null
        override fun upsertSummary(s: ContactSummary) {}
        override fun listSummaries(): List<ContactSummary> = emptyList()
        override fun getPersona(): PersonaState = PersonaState()
        override fun savePersona(p: PersonaState) {}
        override fun listEvolutions(target: String, limit: Int): List<EvolutionRecord> = emptyList()
        override fun addEvolution(r: EvolutionRecord) {}
        override fun getAttitude(contactId: String): ContactAttitude? = null
        override fun saveAttitude(a: ContactAttitude) {}
        override fun listAttitudes(): List<ContactAttitude> = emptyList()
        override fun listContacts(): List<com.wechatai.app.core.model.DirectoryContact> = emptyList()
        override fun listContactsWithOwner(): List<com.wechatai.app.core.model.DirectoryContact> = emptyList()
        override fun listContactsForOwner(ownerWxid: String): List<com.wechatai.app.core.model.DirectoryContact> = emptyList()
        override fun findContact(ownerWxid: String, wxid: String): com.wechatai.app.core.model.DirectoryContact? = null
        override fun upsertContacts(batch: com.wechatai.app.core.model.ContactsBatch, syncedAt: Long): Int = 0
        override fun auditTool(t: ToolAudit) {}
        override fun listToolAudit(limit: Int): List<ToolAudit> = emptyList()
        override fun meta(key: String): String? = null
        override fun setMeta(key: String, value: String) {}
        override fun stats(): StoreStats = StoreStats()
        override fun hasExistingUserData(): Boolean = false
        override fun clearContactData(contactId: String) {}
    }
}
