package com.wechatai.app.core.media

import com.wechatai.app.core.model.ChatEvent
import org.json.JSONObject

/**
 * Phase C3：某会话最近一次成功缓存的媒体（持久化到 DB kv，key = "media_last_<talker>"）。
 *
 * 只记录本地缓存路径与元信息，不含字节；需要重发时由 AgentEngine 重新读取文件并编码。
 */
data class CachedMedia(
    val path: String,
    val kind: String, // image | emoji
    val mime: String,
    val md5: String = "",
    val at: Long = 0L,
    val ownerWxid: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("path", path)
        .put("kind", kind)
        .put("mime", mime)
        .put("md5", md5)
        .put("at", at)
        .put("owner_wxid", ownerWxid)

    companion object {
        /** 容错解析：空白 / 非法 JSON / 缺 path 均返回 null（不抛出） */
        fun fromJson(json: String?): CachedMedia? {
            if (json.isNullOrBlank()) return null
            return try {
                val o = JSONObject(json)
                val path = o.optString("path", "").trim()
                if (path.isEmpty()) {
                    null
                } else {
                    CachedMedia(
                        path = path,
                        kind = o.optString("kind", "").trim().ifEmpty { ChatEvent.MSG_TYPE_IMAGE },
                        mime = o.optString("mime", "").trim().ifEmpty { "image/jpeg" },
                        md5 = o.optString("md5", ""),
                        at = o.optLong("at", 0L),
                        ownerWxid = o.optString("owner_wxid", "").trim(),
                    )
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}
