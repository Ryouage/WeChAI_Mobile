package com.wechatai.app.core.memory

import com.wechatai.app.core.media.MediaOwner

/**
 * P1-4：DB kv 表的清理契约（键名/阈值/节流窗口）。
 *
 * 纯 JVM 常量与键名拼装集中在这里，SQLite 实现（com.wechatai.app.data.WeChatAiDb）与
 * 内存实现（InMemoryAgentStore）都按同一口径清理，单测可直接对照断言。
 */
object KvRetention {

    /** 事件去重键前缀（写入 = 13 位毫秒时间戳字符串） */
    const val SEEN_EVENT_PREFIX = "seen_event_"
    const val SCOPED_EVENT_PREFIX = "seen_scoped_event_"

    /** 视觉描述缓存键前缀 */
    const val VISION_DESC_PREFIX = "vision_desc_"

    /** 联系人级指针键前缀（清空联系人数据时必须一并删除，否则重发/巩固/沉默开关残留） */
    const val MEDIA_LAST_PREFIX = "media_last_"
    const val LAST_CONSOLIDATED_PREFIX = "last_consolidated_"
    const val LAST_CONSOLIDATED_ID_PREFIX = "last_consolidated_id_"
    const val LAST_SUMMARY_ID_PREFIX = "last_consolidated_summary_id_"
    const val LAST_EXTRACT_ID_PREFIX = "last_consolidated_extract_id_"
    const val LAST_ATTITUDE_ID_PREFIX = "last_consolidated_attitude_id_"
    const val MUTE_PREFIX = "mute_"

    /** 成员清除代次与时间戳（保留跨 clearContactData，仅 clearAll() 删除） */
    const val MEMBER_CLEAR_GEN_PREFIX = "member_clear_gen_"
    const val MEMBER_CLEARED_AT_PREFIX = "member_cleared_at_"

    /** seen_event_* 保留 7 天（决策点 4 默认值） */
    const val SEEN_EVENT_TTL_MS = 7L * 24 * 60 * 60 * 1000

    /** seen_event_* 清理节流窗口：引擎内存字段控制，避免每个事件都全表扫 */
    const val SEEN_EVENT_PRUNE_INTERVAL_MS = 24L * 60 * 60 * 1000

    /** 日计数仅用于近期统计，历史日键与事件去重标记采用同一保留期。 */
    val DAILY_REPLY_KEY = Regex("replies_[0-9]{8}")

    /** vision_desc_* 条数上限（决策点 4 默认值） */
    const val VISION_DESC_MAX = 500

    /**
     * 该联系人拥有、且清空数据时必须删除的精确 kv 键（顺序稳定，便于断言）。
     * `ContactBio.KEY_PREFIX` 有意不纳入此列表：单联系人清空时保留用户手写简介，仅在手动清空简介或全局 `clearAll()` 时删除。
     */
    fun contactKeys(contactId: String): List<String> = listOf(
        MEDIA_LAST_PREFIX + contactId,
        LAST_CONSOLIDATED_PREFIX + contactId,
        LAST_CONSOLIDATED_ID_PREFIX + contactId,
        LAST_SUMMARY_ID_PREFIX + contactId,
        LAST_EXTRACT_ID_PREFIX + contactId,
        LAST_ATTITUDE_ID_PREFIX + contactId,
        MUTE_PREFIX + contactId,
        // P2-4：清空联系人数据时一并清掉该会话的记忆开关，避免残留配置影响后续使用
        MemoryPolicy.KEY_PREFIX + contactId,
    )

    fun visionDescOwnerPrefix(contactId: String?): String? =
        MediaOwner.key(contactId)?.let { VISION_DESC_PREFIX + it + "_" }

    fun isContactKey(key: String, contactId: String): Boolean =
        contactKeys(contactId).contains(key) ||
            (isVisionDescKey(key) && visionDescOwnerPrefix(contactId) == key.substringBeforeLast('_') + "_")

    /** 是否为事件去重键 */
    fun isSeenEventKey(key: String): Boolean =
        key.startsWith(SEEN_EVENT_PREFIX) || key.startsWith(SCOPED_EVENT_PREFIX)

    /** 是否为视觉描述缓存键 */
    fun isVisionDescKey(key: String): Boolean = key.startsWith(VISION_DESC_PREFIX)

    /** 给定「现在」，返回 seen_event_* 的过期截止时间（value < cutoff 的条目可删） */
    fun seenEventCutoff(now: Long): Long = now - SEEN_EVENT_TTL_MS
}
