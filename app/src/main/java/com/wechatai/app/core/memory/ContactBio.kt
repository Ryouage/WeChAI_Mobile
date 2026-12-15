package com.wechatai.app.core.memory

/**
 * 用户独立维护的联系人/群简介（存于 kv 表，键名 contact_bio_<contactId>）。
 * 与 AI 自行演化形成的印象（attitudes.stance/narrative、summaries）并行存在，
 * 不会被记忆巩固、人格重置、通讯录同步或单联系人数据清空覆盖。
 */
object ContactBio {
    const val KEY_PREFIX = "contact_bio_"
    const val MAX_CHARS = 800

    fun keyFor(contactId: String): String = KEY_PREFIX + contactId

    fun normalize(raw: String?): String = raw?.trim()?.take(MAX_CHARS).orEmpty()

    fun read(store: AgentStore, contactId: String): String {
        if (contactId.isBlank()) return ""
        return normalize(store.meta(keyFor(contactId)))
    }

    fun save(store: AgentStore, contactId: String, raw: String): String {
        if (contactId.isBlank()) return ""
        val normalized = normalize(raw)
        val key = keyFor(contactId)
        if (normalized.isEmpty()) store.deleteMeta(key) else store.setMeta(key, normalized)
        return normalized
    }
}
