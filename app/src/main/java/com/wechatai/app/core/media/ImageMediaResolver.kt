package com.wechatai.app.core.media

import com.wechatai.app.core.model.ChatEvent

/**
 * 把入站事件里的媒体载荷解析并落地到本地缓存。
 *
 * Phase B1：图片消息用插件上报的 image_b64。
 * Phase C1：表情包消息优先 image_b64，没有则用清洗过的 http image_url 下载（仅 emoji 允许联网；
 * 图片消息的 image_url 是 CDN key，绝不下载）。
 *
 * 任何失败（含异常）都返回 null，由调用方保持 mediaPath 为空并回落占位。
 */
class ImageMediaResolver(
    private val cache: MediaCache,
    private val fetcher: MediaFetcher = HttpMediaFetcher(),
) {

    fun resolve(event: ChatEvent): MediaCache.Stored? = try {
        when (event.msgType) {
            ChatEvent.MSG_TYPE_IMAGE -> resolveImage(event)
            ChatEvent.MSG_TYPE_EMOJI -> resolveEmoji(event)
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** 图片消息：只接受 image_b64；image_url 是 CDN key（非直链），绝不下载 */
    private fun resolveImage(event: ChatEvent): MediaCache.Stored? {
        val b64 = event.imageB64
        if (b64.isNullOrBlank()) return null
        return cache.storeBase64(b64, owner = MediaOwner.scoped(event.loginWxid, event.talker))
    }

    /** 表情包：优先 image_b64，不可用时回落到 image_url 下载（需通过 SSRF 白名单） */
    private fun resolveEmoji(event: ChatEvent): MediaCache.Stored? {
        val scopedOwner = MediaOwner.scoped(event.loginWxid, event.talker)
        val b64 = event.imageB64
        if (!b64.isNullOrBlank()) {
            val stored = cache.storeBase64(b64, owner = scopedOwner)
            if (stored != null) return stored
        }
        val url = event.imageUrl
        if (url.isNullOrBlank() || !MediaFetcher.isAllowedUrl(url)) return null
        val bytes = fetcher.fetch(url, MediaCache.MAX_BYTES.toLong())
        return cache.storeBytes(bytes, owner = scopedOwner)
    }
}
