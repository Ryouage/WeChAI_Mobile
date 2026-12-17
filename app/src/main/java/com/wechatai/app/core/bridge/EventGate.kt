package com.wechatai.app.core.bridge

import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.ChatEvent

/**
 * P2-1：插件事件入口闸门（纯 JVM，便于单测）。
 *
 * 顺序固定为 **muted → 去重预检 → 限频 → 媒体解析**：
 * 同一个 `event_id` 二次投递时，在扣限频额度、下载/识别媒体、后移 `media_last_<talker>` 指针之前就直接短路。
 *
 * 去重键的**权威写入**仍在 [com.wechatai.app.core.agent.AgentEngine]（`handleEvent` 内，幂等），
 * 本闸门只做只读预检，不改变「成功处理后写入」的既有语义。
 */
object EventGate {

    const val SKIP_CONTACT_MUTED = "contact_muted"
    const val SKIP_DUPLICATE = "duplicate"
    const val SKIP_RATE_LIMITED = "rate_limited"

    /** 事件去重键（与引擎内写入的键完全一致，共用 KvRetention.SEEN_EVENT_PREFIX 口径） */
    fun dedupeKey(eventId: String): String = KvRetention.SEEN_EVENT_PREFIX + eventId

    /** 新键按规范账号与会话身份分区，旧键继续在其保留期内生效。 */
    fun dedupeKey(event: ChatEvent): String {
        val owner = event.loginWxid?.trim().orEmpty()
        return if (owner.isEmpty()) {
            "${KvRetention.SCOPED_EVENT_PREFIX}${event.talker.length}:${event.talker}:${event.eventId}"
        } else {
            "${KvRetention.SCOPED_EVENT_PREFIX}${owner.length}:$owner:${event.talker.length}:${event.talker}:${event.eventId}"
        }
    }

    fun isDuplicate(store: AgentStore, event: ChatEvent): Boolean {
        if (event.eventId.isBlank()) return false
        if (store.meta(dedupeKey(event)) != null) return true
        val owner = event.loginWxid?.trim().orEmpty()
        val paired = AccountPairing.pairedAccount(store)
        if (owner.isNotEmpty() && paired.isNotEmpty() && owner != paired) return false
        val talkerScoped = "${KvRetention.SCOPED_EVENT_PREFIX}${event.talker.length}:${event.talker}:${event.eventId}"
        return store.meta(talkerScoped) != null || isDuplicate(store, event.eventId)
    }

    /** 旧版持久化标记。 */
    fun isDuplicate(store: AgentStore, eventId: String): Boolean {
        if (eventId.isBlank()) return false
        return store.meta(dedupeKey(eventId)) != null
    }

    sealed class Admission {
        /** 跳过本次事件（对应协议 `{ok:true,action:skip,reason:...}`） */
        data class Skip(val reason: String) : Admission()
        /** 放行；[event] 已带上 App 解析出的本地媒体路径（解析失败时为空） */
        data class Proceed(val event: ChatEvent) : Admission()
    }

    /**
     * 依次判定并放行事件。
     *
     * @param muted 联系人是否被静默（`mute_<talker>` = 1）
     * @param isDuplicate 去重预检结果（见 [isDuplicate]）
     * @param allowRate 限频判定（**只在非重复时才调用**，重复事件不消耗额度）
     * @param resolveMedia 媒体解析（**只在非重复且限频通过时才调用**）
     */
    fun admit(
        event: ChatEvent,
        muted: Boolean,
        isDuplicate: Boolean,
        allowRate: () -> Boolean,
        resolveMedia: (ChatEvent) -> String?,
        resolveVoice: ((ChatEvent) -> String?)? = null,
    ): Admission {
        if (muted) return Admission.Skip(SKIP_CONTACT_MUTED)
        if (isDuplicate) return Admission.Skip(SKIP_DUPLICATE)
        if (!allowRate()) return Admission.Skip(SKIP_RATE_LIMITED)
        val inbound = event.copy(mediaPath = null)
        val path = if (inbound.msgType == ChatEvent.MSG_TYPE_VOICE) {
            resolveVoice?.invoke(inbound)
        } else {
            resolveMedia(inbound)
        }
        return Admission.Proceed(inbound.copy(mediaPath = path))
    }
}
