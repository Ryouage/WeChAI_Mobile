package com.wechatai.app.core.memory

import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.StoredMessage
import java.security.MessageDigest

/**
 * L1 情景记忆的主语解析与归一化工具：
 * - 单遍句首指代替换（不误改第三方、引语或「用户体验」等复合词）
 * - 按 Unicode 码点安全截断名称
 * - 群成员安全展示名与隐私备注剥离
 */
object MemorySubject {

    private const val MAX_NAME_CODE_POINTS = 48

    private val PLACEHOLDER_NAMES = setOf(
        "对方", "用户", "群成员", "未知", "未知成员", "null",
    )

    private val WHITESPACE = Regex("\\s+")

    private val LEADING_VAGUE_PRONOUN = Regex(
        "^(?:(?:该|本|此|这位|某)?(?:对方|联系人|群成员|群友|成员)|(?:该|本|此|这位)用户|此人|用户(?![端体增画群数量反需界协手指配管权名组池]|ID|id)|(?i:ta)(?![A-Za-z0-9_])(?: (?=[\\u4e00-\\u9fff]))?)"
    )

    private val INLINE_VAGUE_PRONOUN = Regex(
        "(?:(?:该|本|此|这位)?对方|(?:该|本|此|这位)(?:用户|联系人|群成员|群友|成员)|(?<![A-Za-z0-9_])(?i:ta)(?![A-Za-z0-9_])(?: (?=[\\u4e00-\\u9fff]))?)"
    )

    private val QUOTE_OPENERS = setOf('"', '“', '「', '『', '\'')

    fun clipCodePoints(raw: String, maxCodePoints: Int = MAX_NAME_CODE_POINTS): String {
        if (maxCodePoints <= 0 || raw.isEmpty()) return ""
        var count = 0
        var idx = 0
        while (idx < raw.length && count < maxCodePoints) {
            val cp = raw.codePointAt(idx)
            idx += Character.charCount(cp)
            count++
        }
        return raw.substring(0, idx)
    }

    fun cleanName(raw: String?): String {
        val collapsed = raw?.replace(WHITESPACE, " ")?.trim().orEmpty()
        val normalized = clipCodePoints(collapsed, MAX_NAME_CODE_POINTS)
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

    fun safeGroupMemberLabel(
        roomId: String,
        senderWxid: String,
        rawSenderName: String?,
        privateRemark: String? = null,
        publicNickname: String? = null,
    ): String {
        val cleaned = cleanName(rawSenderName)
        val remark = cleanName(privateRemark)
        val nick = cleanName(publicNickname)
        val leaksPrivateRemark = remark.isNotEmpty() && remark != nick && cleaned == remark
        if (cleaned.isNotEmpty() && cleaned != senderWxid && !leaksPrivateRemark) {
            return cleaned
        }
        return stableGroupAlias(roomId, senderWxid)
    }

    fun stableGroupAlias(roomId: String, senderWxid: String): String {
        if (senderWxid.isBlank()) return "成员"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$roomId\u0000$senderWxid".toByteArray(Charsets.UTF_8))
        val hex = buildString(6) {
            for (i in 0 until 3) {
                val b = digest[i].toInt() and 0xFF
                append(((b ushr 4) and 0xF).toString(16))
                append((b and 0xF).toString(16))
            }
        }
        return "成员$hex"
    }

    fun resolveGroupSpeakerName(msg: StoredMessage): String {
        val name = cleanName(msg.senderName)
        if (name.isNotEmpty() && name != msg.sender) return name
        return stableGroupAlias(msg.talker, msg.sender)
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

    /**
     * 仅改写句首明确指代当前主语的模糊代词（单遍拼接原串残余部分，不二次扫描刚插入的姓名），
     * 保留句中第三方、引语与「用户体验」等固定词组。
     */
    fun normalize(
        text: String,
        subjectName: String,
        ensureSubjectPrefix: Boolean,
    ): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val subject = cleanName(subjectName)
        if (subject.isEmpty()) return trimmed
        if (trimmed[0] in QUOTE_OPENERS) {
            return if (ensureSubjectPrefix) "$subject：$trimmed" else trimmed
        }
        if (startsWithSubject(trimmed, subject)) return trimmed
        val leadMatch = LEADING_VAGUE_PRONOUN.find(trimmed)
        if (leadMatch != null) {
            val rest = trimmed.substring(leadMatch.range.last + 1)
            return if (rest.startsWith(subject)) rest else subject + rest
        }
        return if (ensureSubjectPrefix) "$subject：$trimmed" else trimmed
    }

    private fun startsWithSubject(text: String, subject: String): Boolean {
        if (!text.startsWith(subject)) return false
        if (text.length == subject.length) return true
        val last = subject.last()
        val next = text[subject.length]
        val subjectEndsAscii = last in 'A'..'Z' || last in 'a'..'z' || last in '0'..'9' || last == '_'
        if (subjectEndsAscii) {
            return next !in 'A'..'Z' && next !in 'a'..'z' && next !in '0'..'9' && next != '_'
        }
        return true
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
            val exact = knownSpeakers.filter { it == speaker }
            when {
                exact.size == 1 -> exact.single()
                exact.size > 1 -> return null
                else -> {
                    val ci = knownSpeakers.filter { it.equals(speaker, ignoreCase = true) }
                    if (ci.size == 1) ci.single() else null
                }
            }
        } else {
            null
        }
        return when {
            matched != null -> normalize(trimmed, matched, ensureSubjectPrefix = true)
            knownSpeakers.size == 1 && !hasForeignMention(trimmed, knownSpeakers.single()) ->
                normalize(trimmed, knownSpeakers.single(), ensureSubjectPrefix = true)
            hasVagueSubject(trimmed) -> null
            else -> trimmed
        }
    }

    private fun hasForeignMention(text: String, selfName: String): Boolean {
        val m = LEADING_VAGUE_PRONOUN.find(text)
        if (m == null) {
            return false
        }
        val rest = text.substring(m.range.last + 1)
        return rest.contains("让") && !rest.startsWith("让$selfName")
    }

    fun subjectKey(item: MemoryItem): String? {
        val tagged = item.tags.firstOrNull { it.startsWith("subject:") }
            ?.removePrefix("subject:")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (tagged != null) return tagged
        return extractLeadingSubject(item.text)
    }

    fun extractLeadingSubject(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || LEADING_VAGUE_PRONOUN.containsMatchIn(trimmed)) return null
        val colon = trimmed.indexOf('：').takeIf { it in 1..MAX_NAME_CODE_POINTS }
            ?: trimmed.indexOf(':').takeIf { it in 1..MAX_NAME_CODE_POINTS }
        if (colon != null) {
            return cleanName(trimmed.substring(0, colon)).takeIf { it.isNotEmpty() }
        }
        val verbIdx = ACTION_VERBS.mapNotNull { v ->
            val i = trimmed.indexOf(v)
            if (i in 1..20) i else null
        }.minOrNull() ?: return null
        return cleanName(trimmed.substring(0, verbIdx)).takeIf { it.isNotEmpty() }
    }

    private val ACTION_VERBS = listOf(
        "喜欢", "讨厌", "爱吃", "不吃", "每周", "每天", "经常", "打算", "计划",
        "要去", "去过", "住", "养了", "从事", "学过", "擅长", "害怕", "习惯",
    )
}
