package com.wechatai.app.core.media

import com.wechatai.app.core.model.ChatEvent

/** 把入站事件里的图片载荷解析并落地到本地缓存（Phase B1） */
class ImageMediaResolver(private val cache: MediaCache) {

    /**
     * 仅处理 image 消息且带 image_b64 的事件；其余情况（或任何异常）返回 null，
     * 由调用方保持 mediaPath 为空并回落 Phase A 占位。
     */
    fun resolve(event: ChatEvent): MediaCache.Stored? {
        if (event.msgType != ChatEvent.MSG_TYPE_IMAGE) return null
        val b64 = event.imageB64
        if (b64.isNullOrBlank()) return null
        return try {
            cache.storeBase64(b64, event.imageMime, event.imageMd5 ?: event.eventId)
        } catch (e: Exception) {
            null
        }
    }
}
