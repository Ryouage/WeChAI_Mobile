package com.wechatai.app.core.bridge

import com.wechatai.app.core.config.PluginTriggerConfig
import com.wechatai.app.core.model.AgentReply
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.normalizeTimestampMs
import com.wechatai.app.core.util.Json
import org.json.JSONArray
import org.json.JSONObject

/** 桥接协议的 JSON 编解码（协议见 docs/02-bridge-protocol.md） */
object BridgeJson {

    class BadRequest(message: String) : Exception(message)

    /** 允许未登录的插件上报版本，不接受空对象或字段类型错误的心跳。 */
    internal fun parseHeartbeat(body: String): JSONObject? {
        val root = Json.obj(body) ?: return null
        if (root.has("protocol") && root.opt("protocol") != 1) return null
        val identity = listOf("login_wxid", "plugin_version", "host_ver")
        if (identity.any { root.has(it) && root.opt(it) !is String }) return null
        if (identity.none { root.optString(it, "").isNotBlank() }) return null
        for (key in listOf("last_event_at", "muted_count")) {
            if (root.has(key) && root.opt(key) !is Number) return null
        }
        return root
    }

    private val KNOWN_MSG_TYPES = setOf(
        ChatEvent.MSG_TYPE_TEXT,
        ChatEvent.MSG_TYPE_IMAGE,
        ChatEvent.MSG_TYPE_EMOJI,
        ChatEvent.MSG_TYPE_VOICE,
    )

    /** Phase A 兼容：未知/缺失 msg_type 一律按 text 处理 */
    private fun normalizeMsgType(raw: String?): String {
        val t = raw?.trim()?.lowercase() ?: ""
        return if (t in KNOWN_MSG_TYPES) t else ChatEvent.MSG_TYPE_TEXT
    }

    fun parseEvent(body: String): ChatEvent =
        parseEvent(Json.obj(body) ?: throw BadRequest("invalid json"))

    fun parseEvent(root: JSONObject): ChatEvent {
        val protocol = root.optInt("protocol", 1)
        if (protocol != 1) throw BadRequest("unsupported protocol: " + protocol)
        val eventId = root.optString("event_id", "").trim()
        if (eventId.isEmpty()) throw BadRequest("event_id required")
        val message = root.optJSONObject("message") ?: throw BadRequest("message required")
        val talker = message.optString("talker", "").trim()
        if (talker.isEmpty()) throw BadRequest("talker required")
        val msgType = normalizeMsgType(message.optString("msg_type", ChatEvent.MSG_TYPE_TEXT))
        var text = message.optString("text", "")
        if (text.isBlank() && msgType != ChatEvent.MSG_TYPE_TEXT) {
            // 新插件总带占位文本；这里兜底旧/异常插件只带类型不带文本的情况
            text = when (msgType) {
                ChatEvent.MSG_TYPE_EMOJI -> "[表情包]"
                ChatEvent.MSG_TYPE_VOICE -> "[语音]"
                else -> "[图片]"
            }
        }
        if (text.isBlank()) throw BadRequest("text required")
        // Phase B1：插件可选上报的图片载荷（缺失/空白视为 null；超长按协议上限丢弃）
        val imageMd5 = message.optString("image_md5", "").trim().ifEmpty { null }?.takeIf { it.length <= 128 }
        val imageUrl = message.optString("image_url", "").trim().ifEmpty { null }?.takeIf { it.length <= 4096 }
        val imageKey = message.optString("image_key", "").trim().ifEmpty { null }?.takeIf { it.length <= 128 }
        val imageB64 = message.optString("image_b64", "").trim().ifEmpty { null }?.takeIf { it.length <= MediaCache.MAX_BASE64_CHARS }
        val imageMime = message.optString("image_mime", "").trim().ifEmpty { null }
        // 语音 MP3 上限与 MediaCache 对齐（1,200,000 字节 → 1,600,000 Base64 字符）。
        val voiceB64 = message.optString("voice_b64", "").trim().ifEmpty { null }?.takeIf { it.length <= MediaCache.MAX_BASE64_CHARS }
        val voiceMs = message.optLong("voice_ms", 0L).takeIf { it in 1..600_000 } ?: 0L
        val historyArr = root.optJSONArray("history")
        val history = ArrayList<HistoryItem>()
        if (historyArr != null) {
            for (i in 0 until minOf(historyArr.length(), 60)) {
                val h = historyArr.optJSONObject(i) ?: continue
                val ht = h.optString("text", "")
                if (ht.isBlank()) continue
                history.add(
                    HistoryItem(
                        sender = h.optString("sender", ""),
                        senderName = h.optString("sender_name", ""),
                        isSelf = h.optBoolean("is_self", false),
                        text = ht,
                        // 归一化到毫秒：微信侧单位不保证（见 normalizeTimestampMs 注释）
                        createTime = normalizeTimestampMs(h.optLong("create_time", 0L)),
                        msgId = h.optLong("msg_id", 0L),
                    )
                )
            }
        }
        val extra = root.optJSONObject("extra")
        val host = root.optJSONObject("host")
        return ChatEvent(
            eventId = eventId,
            msgId = message.optLong("msg_id", 0L),
            talker = talker,
            sender = message.optString("sender", talker),
            senderName = message.optString("sender_name", ""),
            isGroup = talker.endsWith("@chatroom") || message.optBoolean("is_group", false),
            isAtMe = message.optBoolean("is_at_me", false),
            text = text,
            createTime = normalizeTimestampMs(message.optLong("create_time", 0L)),
            history = history,
            groupName = if (extra != null && extra.has("group_name")) extra.optString("group_name") else null,
            memberCount = extra?.optInt("member_count", 0) ?: 0,
            loginWxid = if (host != null && host.has("login_wxid")) host.optString("login_wxid") else null,
            loginGeneration = host?.optLong("login_generation", 0L)?.takeIf { it > 0L },
            msgType = msgType,
            imageMd5 = imageMd5,
            imageUrl = imageUrl,
            imageKey = imageKey,
            imageB64 = imageB64,
            imageMime = imageMime,
            voiceB64 = voiceB64,
            voiceMs = voiceMs,
        )
    }

    fun replyResponse(reply: AgentReply): JSONObject {
        val root = JSONObject()
        root.put("ok", reply.action != "error")
        root.put("request_id", reply.requestId)
        root.put("action", reply.action)
        when (reply.action) {
            "reply" -> {
                val arr = JSONArray()
                reply.parts.forEach { arr.put(it) }
                val replyObj = JSONObject()
                    .put("text", reply.parts.joinToString(""))
                    .put("parts", arr)
                    .put("delay_ms", reply.delayMs)
                // Phase C3：重发媒体（最多 1 项；无媒体时不输出该字段，兼容旧插件）
                if (reply.media.isNotEmpty()) {
                    val mediaArr = JSONArray()
                    reply.media.forEach { m ->
                        mediaArr.put(
                            JSONObject()
                                .put("kind", m.kind)
                                .put("mime", m.mime)
                                .put("md5", m.md5)
                                .put("b64", m.b64)
                        )
                    }
                    replyObj.put("media", mediaArr)
                }
                root.put("reply", replyObj)
            }
            "skip" -> root.put("reason", reply.reason ?: "skipped")
            "error" -> {
                root.put("code", reply.code ?: "internal_error")
                root.put("message", reply.message ?: "internal error")
            }
        }
        val engine = JSONObject()
            .put("provider", reply.provider)
            .put("model", reply.model)
            .put("latency_ms", reply.latencyMs)
        val tools = JSONArray()
        reply.toolCalls.forEach { t ->
            tools.put(JSONObject().put("tool", t.tool).put("ok", t.ok).put("summary", t.summary))
        }
        engine.put("tool_calls", tools)
        root.put("engine", engine)
        return root
    }

    fun errorResponse(code: String, message: String): JSONObject = JSONObject()
        .put("ok", false)
        .put("action", "error")
        .put("code", code)
        .put("message", message)

    fun pingResponse(
        version: String,
        engineState: String,
        paused: Boolean,
        tokenRequired: Boolean,
        now: Long,
        stats: JSONObject,
    ): JSONObject = JSONObject()
        .put("ok", true)
        .put("name", "WeChatAI")
        .put("version", version)
        .put("protocol", 1)
        .put("engine", engineState)
        .put("paused", paused)
        .put("token_required", tokenRequired)
        .put("server_time", now)
        .put("stats", stats)

    fun pluginConfigResponse(config: PluginTriggerConfig): JSONObject =
        JSONObject().put("ok", true).put("config", config.toJson())
}
