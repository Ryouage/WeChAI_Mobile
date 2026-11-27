package com.wechatai.app.core.memory

import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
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
    fun memoriesFor(contactId: String?, limit: Int): List<MemoryItem>
    fun allMemories(limit: Int): List<MemoryItem>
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
    fun getAttitude(contactId: String): ContactAttitude?
    fun saveAttitude(a: ContactAttitude)
    fun listAttitudes(): List<ContactAttitude>

    // 工具审计
    fun auditTool(t: ToolAudit)
    fun listToolAudit(limit: Int): List<ToolAudit>

    // 元数据
    fun meta(key: String): String?
    fun setMeta(key: String, value: String)

    fun stats(): StoreStats
    fun clearContactData(contactId: String)
}
