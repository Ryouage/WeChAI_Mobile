package com.wechatai.app.core.memory

import com.wechatai.app.core.model.StoredMessage

/**
 * L1 情景记忆的主语解析与归一化工具：
 * 将模糊的「对方 / 用户 / TA」等指代替换为确定的联系人或群成员名称。
 */
object MemorySubject {

    private const val MAX_NAME_CHARS = 48

    private val PLACEHOLDER_NAMES = setOf(
        "对方", "用户", "群成员", "未知", "未知成员", "null",
    )

    private val WHITESPACE = Regex("\\s+")

    private val LEADING_VAGUE_PRONOUN = Regex(
        "^(?:(?:该|本|此|这位|某)?(?:对方|联系人|群成员|群友|成员)|(?:该|本|此|这位)用户|此人|用户(?![端体增画群数量反需界协手指配管权名组池]|ID|id)|(?:TA|Ta|ta)(?![A-Za-z0-9_])(?: (?=[\\u4e00-\\u9fff]))?)"
    )

    private val INLINE_VAGUE_PRONOUN = Regex(
        "(?:(?:该|本|此|这位)?对方|(?:该|本|此|这位)(?:用户|联系人|群成员|群友|成员)|(?<![A-Za-z0-9_])(?:TA|Ta|ta)(?![A-Za-z0-9_])(?: (?=[\\u4e00-\\u9fff]))?)"
    )

    fun cleanName(raw: String?): String {
        val normalized = raw?.replace(WHITESPACE, " ")?.trim()?.take(MAX_NAME_CHARS).orEmpty()
        if (normalized.isEmpty() || normalized in PLACEHOLDER_NAMES) return ""
        return normalized
    }

    fun resolvePrivateSubject(
        talker: String,
        displayName: String,
        attitudeName: String,
        directoryName: String?,
        peerMsgs: List<StoredMessage>,
    ): String {
        val candidates = sequenceOf(
            displayName,
            directoryName,
            attitudeName,
        )
        for (raw in candidates) {
            val cleaned = cleanName(raw)
            if (cleaned.isNotEmpty() && cleaned != talker) return cleaned
        }
        for (i in peerMsgs.indices.reversed()) {
            val cleaned = cleanName(peerMsgs[i].senderName)
            if (cleaned.isNotEmpty() && cleaned != talker) return cleaned
        }
        return cleanName(talker)
    }

    fun resolveGroupSpeakerName(msg: StoredMessage): String {
        val name = cleanName(msg.senderName)
        if (name.isNotEmpty() && name != msg.sender) return name
        return cleanName(msg.sender)
    }

    fun groupSpeakerNames(peerMsgs: List<StoredMessage>): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (msg in peerMsgs) {
            val name = resolveGroupSpeakerName(msg)
            if (name.isNotEmpty() && seen.add(name)) {
                out.add(name)
            }
        }
        return out
    }

    fun hasVagueSubject(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return LEADING_VAGUE_PRONOUN.containsMatchIn(trimmed) ||
            INLINE_VAGUE_PRONOUN.containsMatchIn(trimmed)
    }

    fun normalize(
        text: String,
        subjectName: String,
        ensureSubjectPrefix: Boolean,
    ): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val subject = cleanName(subjectName)
        if (subject.isEmpty()) return trimmed
        if (trimmed.contains(subject)) return trimmed
        val escaped = Regex.escapeReplacement(subject)
        val afterLeading = LEADING_VAGUE_PRONOUN.replace(trimmed, escaped)
        val replaced = INLINE_VAGUE_PRONOUN.replace(afterLeading, escaped)
        return if (!replaced.contains(subject) && ensureSubjectPrefix) {
            "$subject：$replaced"
        } else {
            replaced
        }
    }

    fun normalizeGroupMemory(
        text: String,
        rawSpeaker: String?,
        knownSpeakers: List<String>,
    ): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val speaker = cleanName(rawSpeaker)
        val matched = if (speaker.isNotEmpty()) {
            knownSpeakers.firstOrNull { it == speaker }
                ?: knownSpeakers.firstOrNull { it.equals(speaker, ignoreCase = true) }
        } else {
            null
        }
        return when {
            matched != null -> normalize(trimmed, matched, ensureSubjectPrefix = true)
            knownSpeakers.size == 1 -> normalize(trimmed, knownSpeakers.single(), ensureSubjectPrefix = true)
            knownSpeakers.any { trimmed.contains(it) } -> trimmed
            hasVagueSubject(trimmed) -> null
            else -> trimmed
        }
    }
}
