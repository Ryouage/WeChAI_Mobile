package com.wechatai.app.core.memory

import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolAudit

data class StoreStats(
    val messages: Int = 0,
    val memories: Int = 0,
    val contacts: Int = 0,
    val personaVersion: Int = 1,
    val repliesToday: Int = 0,
    val lastEventAt: Long = 0L,
)

/** 记忆/人格持久化接口：Android 侧由 SQLite 实现，单元测试用内存实现 */
interface AgentStore {
    // L0 工作记忆
    fun appendMessages(messages: List<StoredMessage>)
    fun recentMessages(talker: String, limit: Int): List<StoredMessage>
    fun messagesAfterId(talker: String, afterId: Long, limit: Int): List<StoredMessage>
    fun countMessagesAfterId(talker: String, afterId: Long): Int
    fun lastMessageTime(talker: String): Long
    fun clearMessages(talker: String)

    /**
     * C4.2（DB v2）：带本地媒体的历史消息（msg_type=image|emoji 且 media_path 非空），按时间倒序。
     * 供 C4.4 历史媒体重识别使用；默认实现返回空列表（旧/测试实现无需强制修改）。
     */
    fun messagesWithMedia(talker: String?, limit: Int): List<StoredMessage> = emptyList()

    // L1 情景记忆
    fun insertMemory(m: MemoryItem): Long
    fun updateMemory(m: MemoryItem)
    /** 非空会话只返回该会话的记忆；null 仅供本机管理界面查询。 */
    fun memoriesFor(contactId: String?, limit: Int): List<MemoryItem>
    /** 本会话的笔记，按创建时间倒序。 */
    fun notesFor(contactId: String, limit: Int): List<MemoryItem> = emptyList()
    fun allMemories(limit: Int): List<MemoryItem>
    /** Shared L1 memories, excluding legacy notes with no owner, ordered newest first. */
    fun sharedMemories(limit: Int): List<MemoryItem>
    fun deleteMemory(id: Long)
    fun touchMemories(ids: List<Long>, at: Long)

    // L2 摘要
    fun getSummary(contactId: String): ContactSummary?
    fun upsertSummary(s: ContactSummary)
    fun listSummaries(): List<ContactSummary>

    // L3 人格
    fun getPersona(): PersonaState
    fun savePersona(p: PersonaState)
    fun listEvolutions(target: String, limit: Int): List<EvolutionRecord>
    fun addEvolution(r: EvolutionRecord)

    // L3 态度
    /** 跨群与私聊更新同一人的分数时，读取和写入必须原子化。 */
    fun <T> withAttitudes(block: () -> T): T = synchronized(this, block)
    fun getAttitude(contactId: String): ContactAttitude?
    fun saveAttitude(a: ContactAttitude)
    fun listAttitudes(): List<ContactAttitude>

    fun listContacts(): List<DirectoryContact>
    fun listContactsWithOwner(): List<DirectoryContact>
    fun listContactsForOwner(ownerWxid: String): List<DirectoryContact>
    fun findContact(ownerWxid: String, wxid: String): DirectoryContact?
    /** Applies one directory batch and returns the resulting directory size. */
    fun upsertContacts(batch: ContactsBatch, syncedAt: Long): Int

    // 工具审计
    fun auditTool(t: ToolAudit)
    fun listToolAudit(limit: Int): List<ToolAudit>

    // 元数据
    fun meta(key: String): String?
    fun metaKeysWithPrefix(prefix: String): List<String> = emptyList()
    fun setMeta(key: String, value: String)

    fun setMetaIfAbsent(key: String, value: String): Boolean = synchronized(this) {
        if (meta(key) != null) return@synchronized false
        setMeta(key, value)
        true
    }

    /** 删除单个 kv 键（nullable 语义：不存在时静默）；默认空实现供旧/测试实现兼容。 */
    fun deleteMeta(key: String) {
        // 默认实现：用空值近似删除（真实实现见 WeChatAiDb/InMemoryAgentStore）
        setMeta(key, "")
    }

    /**
     * P1-4b：清理过期的事件去重键（`seen_event_*`）。
     *
     * 按数值清理能解析为时间戳且早于截止时间的条目。
     * 默认空实现（旧/测试实现无需强制修改）；由引擎按内存节流（24h 一次）调用。
     *
     * @return 实际删除的条数（≥0）
     */
    fun pruneSeenEvents(cutoff: Long): Int = 0
    fun pruneDailyReplies(cutoffDay: String): Int = 0

    /**
     * P1-4c：把 `vision_desc_*` 缓存裁剪到最多 [keep] 条（按写入先后近似，保留最近的）。
     * 默认空实现；由 AppContainer 在缓存写入成功后调用。
     *
     * @return 实际删除的条数（≥0）
     */
    fun trimVisionDescs(keep: Int): Int = 0

    fun stats(): StoreStats
    fun hasExistingUserData(): Boolean
    fun clearContactData(contactId: String)
}
