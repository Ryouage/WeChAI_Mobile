package com.wechatai.app.core.model

/**
 * 把消息时间戳统一归一到**毫秒**。
 *
 * 背景：App 内部（回复、记忆、统计）一律用毫秒，但插件上报的 `create_time` 来自微信，
 * 其单位并非协议保证（实测 8.0.65 为毫秒，但也存在秒级的可能：合成事件、其它版本、其它宿主）。
 * 一旦同一会话里混入两种单位，会造成两个真实问题：
 *  1. `recentMessages`/`sortedBy { createTime }` 排序错乱（秒级数字恒小于毫秒级，旧消息会排到新消息之后）；
 *  2. `mergeHistory` 的 `abs(t1 - t2) < 2000` 去重判断失效 → 当前消息同时出现在 history 与末尾，
 *     模型会看到重复的一轮对话（表现为「我只说了一句，它却说我发了两声」）。
 *
 * 判据：13 位毫秒时间戳约 1e12（2001-09）起，10 位秒级约 1e9（至今 1.7e9）。
 * 以 1e11 为界：小于该值视为秒级并 ×1000；0 或负数原样返回（表示"未知"）。
 */
fun normalizeTimestampMs(raw: Long): Long {
    if (raw <= 0L) return raw
    return if (raw < MESSAGE_SECONDS_THRESHOLD) raw * 1000L else raw
}

const val MESSAGE_SECONDS_THRESHOLD = 100_000_000_000L
const val MESSAGE_FUTURE_SKEW_MS = 24L * 60 * 60 * 1000

fun validMessageTimestamp(raw: Long, now: Long): Long =
    normalizeTimestampMs(raw).takeIf { it in MESSAGE_SECONDS_THRESHOLD..(now + MESSAGE_FUTURE_SKEW_MS) } ?: 0L

/** 插件上报的一条历史消息 */
data class HistoryItem(
    val sender: String = "",
    val senderName: String = "",
    val isSelf: Boolean = false,
    val text: String = "",
    val createTime: Long = 0L,
    val msgId: Long = 0L,
)

/** 插件上报的入站消息事件 */
data class ChatEvent(
    val eventId: String,
    val msgId: Long = 0L,
    val talker: String,
    val sender: String = "",
    val senderName: String = "",
    val isGroup: Boolean = false,
    val isAtMe: Boolean = false,
    val text: String,
    val createTime: Long = 0L,
    val history: List<HistoryItem> = emptyList(),
    val groupName: String? = null,
    val memberCount: Int? = null,
    val loginWxid: String? = null,
    val loginGeneration: Long? = null,
    /** 消息类型：text | image | emoji（协议 v1 可选字段，旧插件缺省为 text） */
    val msgType: String = MSG_TYPE_TEXT,
    /** 图片本地绝对路径：Phase B1 App 侧接收/缓存成功后写入（Phase A 为插件侧路径；不落库） */
    val mediaPath: String? = null,
    /** 图片 MD5（32 hex，插件可选上报；B1 仅解析不落库） */
    val imageMd5: String? = null,
    /** 插件上报的图片 CDN 地址/key（本阶段 App 不使用，仅解析保存） */
    val imageUrl: String? = null,
    /** 插件上报的 AES key 字符串（本阶段 App 不使用，仅解析保存） */
    val imageKey: String? = null,
    /** 图片 base64（JPEG 缩略图；App 侧解码校验后写入私有缓存） */
    val imageB64: String? = null,
    /** 图片 MIME 类型，如 image/jpeg */
    val imageMime: String? = null,
    /** 语音 mp3 base64（插件 silkToMp3 转码后上报；App 侧解码校验后写入私有缓存） */
    val voiceB64: String? = null,
    /** 语音时长 ms（插件从 voicemsg XML 的 voicelength 解析） */
    val voiceMs: Long = 0L,
) {
    /** 参与对话的对象（私聊=对方，群聊=群） */
    val conversationId: String get() = talker
    val isPrivate: Boolean get() = !isGroup

    /** 会话键只用于聊天内容。个人分数只认本条消息实际发言者。 */
    val personId: String? get() = when {
        !isGroup && !talker.endsWith("@chatroom") -> talker
        !talker.endsWith("@chatroom") -> null
        else -> sender.takeIf { validMember(it, loginWxid) }
    }
    /** 是否为非文本消息（图片/表情包等只看得到占位标记） */
    val isMediaMessage: Boolean get() = msgType != MSG_TYPE_TEXT

    companion object {
        fun validMember(id: String, login: String?): Boolean =
            id.isNotBlank() && id == id.trim() && id != "null" && id != login &&
                !id.endsWith("@chatroom") && id.length <= 128

        const val MSG_TYPE_TEXT = "text"
        const val MSG_TYPE_IMAGE = "image"
        const val MSG_TYPE_EMOJI = "emoji"
        const val MSG_TYPE_VOICE = "voice"
    }
}

/** 本地存储的对话消息（L0） */
data class StoredMessage(
    val id: Long = 0L,
    val msgId: Long = 0L,
    val talker: String,
    val sender: String,
    val senderName: String,
    val isSelf: Boolean,
    val text: String,
    val createTime: Long,
    val eventId: String = "",
    /** DB v2（C4.2）：消息类型 text/image/emoji；v1 旧数据迁移后默认为 text */
    val msgType: String = "text",
    /** DB v2（C4.2）：本地媒体缓存路径（仅 image/emoji 且缓存成功；历史媒体重识别用） */
    val mediaPath: String? = null,
    /** DB v2（C4.2）：媒体内容标识（图片 image_md5 / 表情资源 md5；视觉描述缓存与去重键） */
    val mediaMd5: String? = null,
)

/** L1 情景记忆 */
data class MemoryItem(
    val id: Long = 0L,
    val contactId: String? = null,
    val kind: String = MemoryKind.FACT,
    val text: String,
    val importance: Int = 5,
    val emotion: Double = 0.0,
    val tags: List<String> = emptyList(),
    val source: String = "extract",
    val confidence: Double = 0.8,
    val createdAt: Long = 0L,
    val lastAccessAt: Long = 0L,
    val accessCount: Int = 0,
    val expiresAt: Long = 0L,
)

object MemoryKind {
    const val FACT = "fact"
    const val PREFERENCE = "preference"
    const val EVENT = "event"
    const val PROMISE = "promise"
    const val RELATION = "relation"
    const val OTHER = "other"
    val ALL = listOf(FACT, PREFERENCE, EVENT, PROMISE, RELATION, OTHER)
}

/** L2 每联系人摘要 */
data class ContactSummary(
    val contactId: String,
    val displayName: String = "",
    val summary: String = "",
    val topics: List<String> = emptyList(),
    val messageCount: Int = 0,
    val updatedAt: Long = 0L,
)

/** L3 性格向量（0..1） */
data class TraitVector(val values: Map<String, Double>) {
    fun get(name: String, def: Double = 0.5): Double = values[name] ?: def
    fun withDelta(deltas: Map<String, Double>, maxAbs: Double): TraitVector {
        val next = LinkedHashMap(values)
        for ((k, d) in deltas) {
            val cur = next[k] ?: 0.5
            val clamped = d.coerceIn(-maxAbs, maxAbs)
            next[k] = (cur + clamped).coerceIn(0.02, 0.98)
        }
        return TraitVector(next)
    }
    fun toText(): String = TRAIT_LABELS.entries.filter { values.containsKey(it.key) }
        .joinToString("，") { (k, label) -> label + kvText(values[k] ?: 0.5) }
    fun toJson() = org.json.JSONObject().also { o -> values.forEach { (k, v) -> o.put(k, v) } }

    companion object {
        val DEFAULT = TraitVector(
            mapOf(
                "warmth" to 0.55, "curiosity" to 0.55, "humor" to 0.45, "empathy" to 0.6,
                "assertiveness" to 0.45, "honesty" to 0.7, "playfulness" to 0.45, "energy" to 0.5
            )
        )
        val TRAIT_LABELS = linkedMapOf(
            "warmth" to "温暖", "curiosity" to "好奇", "humor" to "幽默", "empathy" to "共情",
            "assertiveness" to "主见", "honesty" to "坦诚", "playfulness" to "活泼", "energy" to "精力"
        )
        private fun kvText(v: Double): String = when {
            v >= 0.75 -> "很高"; v >= 0.6 -> "偏高"; v >= 0.4 -> "适中"; v >= 0.25 -> "偏低"; else -> "很低"
        }
    }
}

/** L3 人格状态 */
data class PersonaState(
    val name: String = "小满",
    val selfNarrative: String = "",
    val traits: TraitVector = TraitVector.DEFAULT,
    val style: String = "",
    val values: List<String> = DEFAULT_VALUES,
    val boundaries: List<String> = DEFAULT_BOUNDARIES,
    val version: Int = 1,
    val updatedAt: Long = 0L,
    // null 表示旧版数据，提示词仍从设置读取。
    val initialPrompt: String? = null,
    val editing: Boolean = false,
) {
    fun locked(legacy: String): Boolean =
        !editing && (initialPrompt != null || version > 1 || legacy.isNotBlank() || traits != TraitVector.DEFAULT)

    fun activePrompt(legacy: String) = if (editing) "" else initialPrompt ?: legacy

    fun initialize(legacy: String, prompt: String, scores: TraitVector, now: Long): PersonaState {
        check(!locked(legacy))
        require(scores.values.keys == TraitVector.TRAIT_LABELS.keys && scores.values.values.all { it in 0.0..1.0 })
        return copy(initialPrompt = prompt.trim(), editing = false, traits = scores, updatedAt = now)
    }

    fun reset(legacy: String, now: Long): PersonaState = copy(
        initialPrompt = initialPrompt ?: legacy, editing = true, traits = TraitVector.DEFAULT,
        version = 1, updatedAt = now, selfNarrative = "", style = "",
    )

    companion object {
        val DEFAULT_VALUES = listOf("真诚", "尊重他人", "不伤害他人", "保护隐私", "承认不确定")
        val DEFAULT_BOUNDARIES = listOf(
            "不冒充真实人类身份欺骗他人",
            "不协助违法、欺诈、伤害性请求",
            "不泄露用户或他人的隐私信息",
            "不进行情感操控或索取",
        )
    }
}

/** L3 对单个联系人的态度 */
data class ContactAttitude(
    val contactId: String,
    val displayName: String = "",
    val affinity: Double = 0.5,
    val trust: Double = 0.5,
    val familiarity: Double = 0.2,
    val patience: Double = 0.6,
    val stance: String = "",
    val narrative: String = "",
    val interactionCount: Int = 0,
    val loyalty: Double = 0.0,
    val specialState: String = "",
    val specialLabel: String = "",
    val lastPrivateOwner: String = "",
    val updatedAt: Long = 0L,
) {
    /** 群聊只共享个人数值和特殊身份，剥离私聊的自由文本及绑定快照。 */
    fun forGroup(): ContactAttitude = copy(
        displayName = "", stance = "", narrative = "", specialState = "", lastPrivateOwner = "",
        specialLabel = if (specialLabel.isBlank()) "" else "重要的人",
    )
}

data class AttitudeDelta(
    val loyalty: Double = 0.0,
    val affinity: Double = 0.0,
    val trust: Double = 0.0,
    val familiarity: Double = 0.0,
    val patience: Double = 0.0,
    val stance: String = "",
    val narrative: String = "",
    val reason: String = "",
)

data class PersonaEvolution(
    val traitDeltas: Map<String, Double> = emptyMap(),
)

/** 演化历史 */
data class EvolutionRecord(
    val id: Long = 0L,
    val target: String, // persona | attitude:<contactId>
    val version: Int = 0,
    val beforeText: String = "",
    val afterText: String = "",
    val reason: String = "",
    val createdAt: Long = 0L,
)

/** 工具调用审计 */
data class ToolAudit(
    val id: Long = 0L,
    val requestId: String = "",
    val tool: String,
    val args: String = "",
    val resultSummary: String = "",
    val ok: Boolean = true,
    val durationMs: Long = 0L,
    val createdAt: Long = 0L,
)

/** Phase C3：随回复一起下发给插件的重发媒体（单条回复最多 1 项） */
data class ReplyMedia(
    val kind: String, // image | emoji
    val mime: String,
    val md5: String = "",
    val b64: String,
)

/** Agent 返回结果 */
data class AgentReply(
    val requestId: String,
    val action: String, // reply | skip | error
    val parts: List<String> = emptyList(),
    val delayMs: Long = 0L,
    val reason: String? = null,
    val code: String? = null,
    val message: String? = null,
    val provider: String = "",
    val model: String = "",
    val latencyMs: Long = 0L,
    val media: List<ReplyMedia> = emptyList(),
    val toolCalls: List<ToolTrace> = emptyList(),
) {
    fun text(): String = parts.joinToString("")
}

data class ToolTrace(val tool: String, val ok: Boolean, val args: String = "", val summary: String = "")
