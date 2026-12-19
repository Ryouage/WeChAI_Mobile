package com.wechatai.app.core.memory

/**
 * 用户独立维护的联系人/群简介（存于 kv 表，键名 contact_bio_<contactId>）。
 * 与 AI 自行演化形成的印象（attitudes.stance/narrative、summaries）并行存在，
 * 不会被记忆巩固、人格重置、通讯录同步或单联系人数据清空覆盖。
 *
 * #08：个人简介默认仅在私聊可见（[VIS_PRIVATE]），可按需设置为仅指定群（[VIS_SELECTED_GROUPS]）
 * 或所有群公开（[VIS_ALL_GROUPS]）。可见性键名故意不以 contact_bio_ 开头，避免干扰 DbSchema.CONTACT_BIOS 查询。
 */
object ContactBio {
    const val KEY_PREFIX = "contact_bio_"
    const val VIS_KEY_PREFIX = "bio_vis_"
    const val GROUPS_KEY_PREFIX = "bio_groups_"
    const val MAX_CHARS = 800

    const val VIS_PRIVATE = "private"
    const val VIS_SELECTED_GROUPS = "selected_groups"
    const val VIS_ALL_GROUPS = "all_groups"

    private val CONTROL_CHARS = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")

    fun keyFor(contactId: String): String = KEY_PREFIX + contactId
    fun visibilityKeyFor(contactId: String): String = VIS_KEY_PREFIX + contactId
    fun groupsKeyFor(contactId: String): String = GROUPS_KEY_PREFIX + contactId

    fun normalize(raw: String?): String =
        raw?.replace(CONTROL_CHARS, "")?.trim()?.take(MAX_CHARS).orEmpty()

    fun normalizeVisibility(raw: String?): String = when (raw?.trim()) {
        VIS_SELECTED_GROUPS -> VIS_SELECTED_GROUPS
        VIS_ALL_GROUPS -> VIS_ALL_GROUPS
        else -> VIS_PRIVATE
    }

    fun read(store: AgentStore, contactId: String): String {
        if (contactId.isBlank()) return ""
        return normalize(store.meta(keyFor(contactId)))
    }

    fun readVisibility(store: AgentStore, contactId: String): String {
        if (contactId.isBlank() || contactId.endsWith("@chatroom")) return VIS_PRIVATE
        return normalizeVisibility(store.meta(visibilityKeyFor(contactId)))
    }

    fun readAllowedGroups(store: AgentStore, contactId: String): Set<String> {
        if (contactId.isBlank() || contactId.endsWith("@chatroom")) return emptySet()
        val raw = store.meta(groupsKeyFor(contactId)).orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split('\n', ',')
            .asSequence()
            .map { it.trim() }
            .filter { it.endsWith("@chatroom") }
            .toSet()
    }

    fun saveVisibility(
        store: AgentStore,
        contactId: String,
        visibility: String,
        allowedGroups: Collection<String> = emptySet(),
    ): String {
        if (contactId.isBlank() || contactId.endsWith("@chatroom")) return VIS_PRIVATE
        val normalized = if (read(store, contactId).isEmpty()) VIS_PRIVATE else normalizeVisibility(visibility)
        val visKey = visibilityKeyFor(contactId)
        val groupsKey = groupsKeyFor(contactId)
        if (normalized == VIS_PRIVATE) {
            store.deleteMeta(visKey)
            store.deleteMeta(groupsKey)
        } else {
            store.setMeta(visKey, normalized)
            if (normalized == VIS_SELECTED_GROUPS) {
                val cleaned = allowedGroups.map { it.trim() }.filter { it.endsWith("@chatroom") }.distinct().sorted()
                if (cleaned.isEmpty()) store.deleteMeta(groupsKey) else store.setMeta(groupsKey, cleaned.joinToString("\n"))
            } else {
                store.deleteMeta(groupsKey)
            }
        }
        return normalized
    }

    fun readForContext(
        store: AgentStore,
        personId: String?,
        talker: String,
        isGroup: Boolean,
    ): String {
        if (personId.isNullOrBlank()) return ""
        val bio = read(store, personId)
        if (bio.isEmpty() || !isGroup) return bio
        return when (readVisibility(store, personId)) {
            VIS_ALL_GROUPS -> bio
            VIS_SELECTED_GROUPS -> if (talker in readAllowedGroups(store, personId)) bio else ""
            else -> ""
        }
    }

    fun save(store: AgentStore, contactId: String, raw: String): String {
        if (contactId.isBlank()) return ""
        val normalized = normalize(raw)
        val key = keyFor(contactId)
        // 清空时撤销授权；首次填写时也清理旧版本遗留的授权。
        if (!contactId.endsWith("@chatroom") && (normalized.isEmpty() || read(store, contactId).isEmpty())) {
            saveVisibility(store, contactId, VIS_PRIVATE)
        }
        if (normalized.isEmpty()) store.deleteMeta(key) else store.setMeta(key, normalized)
        return normalized
    }
}
