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
import com.wechatai.app.core.model.validMessageTimestamp

/** 纯内存实现：用于 JVM 单元测试与"无数据库"降级 */
class InMemoryAgentStore : AgentStore {
    private val messages = ArrayList<StoredMessage>()
    private val memories = ArrayList<MemoryItem>()
    private val summaries = LinkedHashMap<String, ContactSummary>()
    private val attitudes = LinkedHashMap<String, ContactAttitude>()
    private val contacts = LinkedHashMap<String, DirectoryContact>()
    private var contactsOwner = ""
    private val evolutions = ArrayList<EvolutionRecord>()
    private val audits = ArrayList<ToolAudit>()
    private val metas = LinkedHashMap<String, String>()
    private var persona = PersonaState()
    private var memSeq = 1L
    private var msgSeq = 1L

    override fun appendMessages(items: List<StoredMessage>) {
        synchronized(messages) {
            val now = System.currentTimeMillis()
            for (m in items) {
                messages.add(
                    m.copy(
                        id = msgSeq++,
                        createTime = validMessageTimestamp(m.createTime, now).takeIf { it > 0 } ?: now
                    )
                )
            }
        }
    }

    override fun recentMessages(talker: String, limit: Int): List<StoredMessage> = synchronized(messages) {
        messages.filter { it.talker == talker }.sortedBy { it.createTime }.takeLast(limit)
    }

    override fun messagesAfterId(talker: String, afterId: Long, limit: Int): List<StoredMessage> = synchronized(messages) {
        messages.filter { it.talker == talker && it.id > afterId }
            .sortedBy { it.id }
            .take(limit.coerceAtLeast(1))
    }

    override fun countMessagesAfterId(talker: String, afterId: Long): Int = synchronized(messages) {
        messages.count { it.talker == talker && it.id > afterId }
    }

    override fun lastMessageTime(talker: String): Long = synchronized(messages) {
        messages.filter { it.talker == talker }.maxOfOrNull { it.createTime } ?: 0L
    }

    override fun clearMessages(talker: String) {
        synchronized(messages) { messages.removeAll { it.talker == talker } }
    }

    /** C4.2：带媒体的历史消息（内存实现，供 C4.4 单测） */
    override fun messagesWithMedia(talker: String?, limit: Int): List<StoredMessage> = synchronized(messages) {
        messages.filter {
            it.msgType != "text" && !it.mediaPath.isNullOrBlank() && (talker.isNullOrBlank() || it.talker == talker)
        }.sortedByDescending { it.createTime }.take(limit.coerceIn(1, 200))
    }

    override fun insertMemory(m: MemoryItem): Long {
        val id = memSeq++
        memories.add(m.copy(id = id, createdAt = if (m.createdAt > 0) m.createdAt else System.currentTimeMillis()))
        return id
    }

    override fun updateMemory(m: MemoryItem) {
        val idx = memories.indexOfFirst { it.id == m.id }
        if (idx >= 0) memories[idx] = m
    }

    override fun memoriesFor(contactId: String?, limit: Int): List<MemoryItem> = synchronized(memories) {
        memories.filter {
            contactId == null || it.contactId == contactId
        }
            .sortedByDescending { it.createdAt }
            .take(limit)
    }

    override fun notesFor(contactId: String, limit: Int): List<MemoryItem> = synchronized(memories) {
        memories.filter { it.contactId == contactId && it.source == "note" }
            .sortedByDescending { it.createdAt }
            .take(limit)
    }

    override fun allMemories(limit: Int): List<MemoryItem> = synchronized(memories) {
        memories.sortedByDescending { it.createdAt }.take(limit)
    }

    override fun sharedMemories(limit: Int): List<MemoryItem> = synchronized(memories) {
        memories.filter { it.contactId == null && it.source != "note" }
            .sortedByDescending { it.createdAt }
            .take(limit)
    }

    override fun deleteMemory(id: Long) {
        synchronized(memories) { memories.removeAll { it.id == id } }
    }

    override fun touchMemories(ids: List<Long>, at: Long) {
        for (id in ids) {
            val idx = memories.indexOfFirst { it.id == id }
            if (idx >= 0) memories[idx] = memories[idx].copy(lastAccessAt = at, accessCount = memories[idx].accessCount + 1)
        }
    }

    override fun getSummary(contactId: String): ContactSummary? = summaries[contactId]

    override fun upsertSummary(s: ContactSummary) {
        summaries[s.contactId] = s
    }

    override fun listSummaries(): List<ContactSummary> = summaries.values.toList()

    override fun getPersona(): PersonaState = persona

    override fun savePersona(p: PersonaState) {
        persona = p
    }

    override fun listEvolutions(target: String, limit: Int): List<EvolutionRecord> =
        evolutions.filter { it.target == target }.sortedByDescending { it.createdAt }.take(limit)

    override fun addEvolution(r: EvolutionRecord) {
        evolutions.add(r.copy(id = (evolutions.size + 1).toLong()))
    }

    override fun getAttitude(contactId: String): ContactAttitude? = attitudes[contactId]

    override fun saveAttitude(a: ContactAttitude) {
        attitudes[a.contactId] = a
    }

    override fun listAttitudes(): List<ContactAttitude> = attitudes.values.toList()

    override fun listContacts(): List<DirectoryContact> = synchronized(contacts) {
        contacts.values.sortedBy { it.wxid }.map { it.copy(ownerWxid = "") }
    }

    override fun listContactsWithOwner(): List<DirectoryContact> = synchronized(contacts) {
        contacts.values.sortedBy { it.wxid }.map {
            if (it.ownerWxid.isNotBlank() || contactsOwner.isBlank()) it else it.copy(ownerWxid = contactsOwner)
        }
    }

    override fun listContactsForOwner(ownerWxid: String): List<DirectoryContact> = synchronized(contacts) {
        if (ownerWxid.isBlank()) return@synchronized emptyList()
        contacts.values.filter { it.ownerWxid == ownerWxid }.sortedBy { it.wxid }
    }

    override fun findContact(ownerWxid: String, wxid: String): DirectoryContact? = synchronized(contacts) {
        if (ownerWxid.isBlank() || wxid.isBlank()) return@synchronized null
        contacts[wxid]?.takeIf { it.ownerWxid == ownerWxid }
    }

    override fun upsertContacts(batch: ContactsBatch, syncedAt: Long): Int = synchronized(contacts) {
        for (contact in batch.contacts) {
            require(contact.ownerWxid.isBlank() || contact.ownerWxid == batch.ownerWxid) {
                "conflicting contact owner: ${contact.ownerWxid} != ${batch.ownerWxid}"
            }
        }
        if (contactsOwner != batch.ownerWxid || batch.startsSnapshot) contacts.clear()
        contactsOwner = batch.ownerWxid
        for (contact in batch.contacts) contacts[contact.wxid] = contact.copy(ownerWxid = batch.ownerWxid)
        contacts.size
    }

    override fun auditTool(t: ToolAudit) {
        audits.add(t)
    }

    override fun listToolAudit(limit: Int): List<ToolAudit> = audits.sortedByDescending { it.createdAt }.take(limit)

    override fun meta(key: String): String? = metas[key]

    override fun metaKeysWithPrefix(prefix: String): List<String> =
        metas.keys.filter { it.startsWith(prefix) }

    override fun setMeta(key: String, value: String) {
        metas[key] = value
    }

    override fun deleteMeta(key: String) {
        metas.remove(key)
    }

    override fun stats(): StoreStats = StoreStats(
        messages = messages.size,
        memories = memories.size,
        contacts = synchronized(contacts) { (attitudes.keys + contacts.keys).size },
        personaVersion = persona.version,
        lastEventAt = messages.maxOfOrNull { it.createTime } ?: 0L,
    )

    override fun hasExistingUserData(): Boolean = synchronized(messages) {
        messages.isNotEmpty() ||
            synchronized(memories) { memories.isNotEmpty() } ||
            summaries.isNotEmpty() ||
            attitudes.isNotEmpty() ||
            synchronized(contacts) { contacts.isNotEmpty() } ||
            metas.keys.any { it.startsWith(KvRetention.MEDIA_LAST_PREFIX) }
    }

    override fun clearContactData(contactId: String) {
        synchronized(messages) { messages.removeAll { it.talker == contactId } }
        synchronized(memories) { memories.removeAll { it.contactId == contactId } }
        summaries.remove(contactId)
        attitudes.remove(contactId)
        synchronized(contacts) { contacts.remove(contactId) }
        evolutions.removeAll { it.target == "attitude:$contactId" }
        metas.keys.removeAll { KvRetention.isContactKey(it, contactId) }
        val genKey = KvRetention.MEMBER_CLEAR_GEN_PREFIX + contactId
        val nextGen = (metas[genKey]?.toLongOrNull() ?: 0L) + 1L
        metas[genKey] = nextGen.toString()
        metas[KvRetention.MEMBER_CLEARED_AT_PREFIX + contactId] = System.currentTimeMillis().toString()
    }

    fun clearAll() {
        synchronized(messages) { messages.clear() }
        synchronized(memories) { memories.clear() }
        summaries.clear()
        attitudes.clear()
        synchronized(contacts) {
            contacts.clear()
            contactsOwner = ""
        }
        evolutions.clear()
        audits.clear()
        metas.clear()
        persona = PersonaState()
    }

    /** P1-4b：内存实现同样按「value < cutoff 的 seen_event_* 可删」语义清理 */
    override fun pruneSeenEvents(cutoff: Long): Int {
        val expired = metas.entries.filter { KvRetention.isSeenEventKey(it.key) && (it.value.toLongOrNull() ?: 0L) < cutoff }
        expired.forEach { metas.remove(it.key) }
        return expired.size
    }

    /** P1-4c：内存实现按插入顺序（LinkedHashMap）保留最近 keep 条 vision_desc_* */
    override fun pruneDailyReplies(cutoffDay: String): Int = synchronized(metas) {
        val before = metas.size
        metas.keys.removeAll { KvRetention.DAILY_REPLY_KEY.matches(it) && it < "replies_" + cutoffDay }
        before - metas.size
    }

    override fun trimVisionDescs(keep: Int): Int {
        if (keep <= 0) return 0
        val keys = metas.keys.filter { KvRetention.isVisionDescKey(it) }
        if (keys.size <= keep) return 0
        val drop = keys.take(keys.size - keep)
        drop.forEach { metas.remove(it) }
        return drop.size
    }

    internal fun recentVisionDescs(): List<Pair<String, String>> = metas.entries.toList().asReversed()
        .asSequence()
        .filter { KvRetention.isVisionDescKey(it.key) }
        .take(KvRetention.VISION_DESC_MAX)
        .map { it.key to it.value }
        .toList()
}
