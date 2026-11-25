package com.wechatai.app

import com.wechatai.app.BuildConfig
import com.wechatai.app.core.bridge.BridgeJson
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.HttpRouter
import com.wechatai.app.core.config.PluginTriggerConfig
import com.wechatai.app.core.util.Json
import org.json.JSONObject

/** 桥接路由：鉴权、限频、事件处理、状态查询 */
class BridgeController(private val container: AppContainer) : HttpRouter {

    override fun handle(request: HttpRequest): HttpResponseData {
        val cfg = container.settings.current()
        val tokenRequired = cfg.bridge.authEnabled && cfg.bridge.token.isNotBlank()
        val token = request.headers["x-wcai-token"] ?: ""
        if (tokenRequired && token != cfg.bridge.token) {
            return json(401, BridgeJson.errorResponse("unauthorized", "令牌无效"))
        }
        return when {
            request.method == "GET" && request.path == "/v1/ping" -> json(200, ping())
            request.method == "GET" && request.path == "/v1/plugin/config" -> json(200, pluginConfig())
            request.method == "POST" && request.path == "/v1/event" -> handleEventBody(request.body)
            request.method == "POST" && request.path == "/v1/heartbeat" -> handleHeartbeat(request.body)
            request.method == "GET" && (request.path == "/" || request.path == "/health") -> {
                HttpResponseData(200, statusPage(), "text/html; charset=utf-8")
            }
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/settings" -> debugSettings(request.body)
            BuildConfig.DEBUG && request.method == "GET" && request.path == "/v1/debug/state" -> json(200, debugState())
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/consolidate" -> debugConsolidate(request.body)
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/reflect" -> debugReflect()
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/reset" -> {
                container.resetAllData(); json(200, JSONObject().put("ok", true))
            }
            else -> json(404, BridgeJson.errorResponse("not_found", "未知接口 " + request.path))
        }
    }

    private fun ping(): JSONObject {
        val cfg = container.settings.current()
        val stats = container.stateSnapshot()
        val engineState = when {
            !cfg.provider.isConfigured() -> "error"
            cfg.paused || !cfg.agent.autoReplyEnabled -> "paused"
            else -> "ready"
        }
        val statsObj = JSONObject()
            .put("replies_today", container.db.stats().repliesToday)
            .put("memories", container.db.stats().memories)
            .put("last_event_at", stats.lastEventAt)
            .put("plugin_last_seen_at", stats.pluginLastSeenAt)
        return BridgeJson.pingResponse(
            version = BuildConfig.VERSION_NAME,
            engineState = engineState,
            paused = cfg.paused || !cfg.agent.autoReplyEnabled,
            tokenRequired = cfg.bridge.authEnabled && cfg.bridge.token.isNotBlank(),
            now = System.currentTimeMillis(),
            stats = statsObj,
        )
    }

    private fun pluginConfig(): JSONObject {
        val cfg = container.settings.current()
        val t = cfg.triggers
        val owner = t.ownerWxid.ifBlank { container.db.meta("plugin_login_wxid") ?: "" }
        val merged = PluginTriggerConfig(
            enabled = t.enabled && cfg.agent.autoReplyEnabled && !cfg.paused,
            triggerMode = t.triggerMode,
            keyword = t.keyword,
            prefix = t.prefix,
            groupEnabled = t.groupEnabled && cfg.agent.groupReplyEnabled,
            groupTriggerMode = t.groupTriggerMode,
            whitelistUsers = t.whitelistUsers,
            blacklistUsers = t.blacklistUsers,
            whitelistGroups = t.whitelistGroups,
            blacklistGroups = t.blacklistGroups,
            rateLimitPerMin = t.rateLimitPerMin,
            quietHours = t.quietHours.ifBlank { cfg.agent.quietHours },
            replyPrefix = t.replyPrefix,
            maxReplyParts = cfg.agent.maxReplyParts,
            typingHint = t.typingHint,
            ownerWxid = owner,
        )
        return BridgeJson.pluginConfigResponse(merged)
    }

    private fun handleEventBody(body: String): HttpResponseData {
        val eventJson = Json.obj(body)
            ?: return json(400, BridgeJson.errorResponse("bad_request", "invalid json"))
        return json(200, handlePluginEvent(eventJson))
    }

    fun handlePluginEvent(eventJson: JSONObject): JSONObject {
        val cfg = container.settings.current()
        val eventId = eventJson.optString("event_id", "")
        val message = eventJson.optJSONObject("message")
            ?: return BridgeJson.errorResponse("bad_request", "message required")
        val talker = message.optString("talker", "")
        val trigger = cfg.triggers
        val muted = container.db.meta("mute_" + talker) == "1"
        if (muted) return skip("contact_muted")
        if (!container.allowRate(talker, trigger.rateLimitPerMin)) return skip("rate_limited")
        return try {
            val event = BridgeJson.parseEvent(eventJson.toString())
            synchronized(container.contactLock(talker)) {
                val start = System.currentTimeMillis()
                container.log("INFO", "收到消息: " + event.senderName + " → " + event.text.take(60))
                val reply = container.engine.handleEvent(event, cfg)
                val latency = System.currentTimeMillis() - start
                when (reply.action) {
                    "reply" -> {
                        container.updateState {
                            it.copy(lastEventAt = System.currentTimeMillis(), lastReplyAt = System.currentTimeMillis(), lastLatencyMs = latency)
                        }
                        container.log("INFO", "回复(" + reply.provider + "/" + reply.model + ", " + latency + "ms): " + reply.parts.joinToString(" ").take(80))
                        container.scheduleConsolidation(talker, event.senderName)
                        BridgeJson.replyResponse(reply)
                    }
                    "skip" -> skip(reply.reason ?: "skipped")
                    else -> {
                        container.log("ERROR", "处理失败: " + (reply.message ?: ""))
                        BridgeJson.replyResponse(reply)
                    }
                }
            }
        } catch (e: BridgeJson.BadRequest) {
            BridgeJson.errorResponse("bad_request", e.message ?: "bad request")
        } catch (e: Exception) {
            container.log("ERROR", "桥接处理异常: " + e.message)
            BridgeJson.errorResponse("internal_error", e.message ?: "internal error")
        }
    }

    private fun handleHeartbeat(body: String): HttpResponseData {
        val o = Json.obj(body)
        container.markPluginSeen(
            loginWxid = o?.optString("login_wxid", "") ?: "",
            hostVer = o?.optString("host_ver", "") ?: "",
            pluginVer = o?.optString("plugin_version", "") ?: "",
        )
        container.log("INFO", "插件心跳: " + (o?.optString("host_ver", "?") ?: "?"))
        return json(200, JSONObject().put("ok", true).put("server_time", System.currentTimeMillis()))
    }

    // ---------- 仅 debug 构建可用的测试接口 ----------

    private fun debugSettings(body: String): HttpResponseData {
        return try {
            val o = Json.obj(body) ?: return json(400, BridgeJson.errorResponse("bad_request", "invalid json"))
            val next = com.wechatai.app.core.config.AppSettings.fromJson(o)
            container.settings.save(next)
            container.restartBridge()
            json(200, JSONObject().put("ok", true))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", e.message ?: "error"))
        }
    }

    private fun debugState(): JSONObject {
        val cfg = container.settings.current()
        val settingsJson = cfg.toJson()
        settingsJson.put("provider", cfg.provider.toJson().also { it.put("apiKey", maskKey(cfg.provider.apiKey)) })
        settingsJson.put("bridge", cfg.bridge.toJson().also { it.put("token", maskKey(cfg.bridge.token)) })
        val persona = container.db.getPersona()
        val attitudes = org.json.JSONArray()
        container.db.listAttitudes().forEach { a ->
            attitudes.put(JSONObject().put("contact_id", a.contactId).put("display_name", a.displayName)
                .put("affinity", a.affinity).put("trust", a.trust)
                .put("familiarity", a.familiarity).put("patience", a.patience)
                .put("stance", a.stance).put("narrative", a.narrative)
                .put("interaction_count", a.interactionCount))
        }
        val summaries = org.json.JSONArray()
        container.db.listSummaries().forEach { s ->
            summaries.put(JSONObject().put("contact_id", s.contactId).put("display_name", s.displayName)
                .put("summary", s.summary).put("topics", org.json.JSONArray(s.topics)))
        }
        val memories = org.json.JSONArray()
        container.db.allMemories(50).forEach { m ->
            memories.put(JSONObject().put("kind", m.kind).put("text", m.text)
                .put("importance", m.importance).put("contact_id", m.contactId ?: ""))
        }
        val audits = org.json.JSONArray()
        container.db.listToolAudit(30).forEach { a ->
            audits.put(JSONObject().put("tool", a.tool).put("ok", a.ok).put("summary", a.resultSummary))
        }
        val stats = container.db.stats()
        return JSONObject()
            .put("ok", true)
            .put("settings", settingsJson)
            .put("persona", JSONObject()
                .put("version", persona.version)
                .put("self_narrative", persona.selfNarrative)
                .put("traits", persona.traits.toJson())
                .put("style", persona.style))
            .put("stats", JSONObject()
                .put("messages", stats.messages).put("memories", stats.memories)
                .put("contacts", stats.contacts).put("replies_today", stats.repliesToday)
                .put("persona_version", stats.personaVersion))
            .put("attitudes", attitudes)
            .put("summaries", summaries)
            .put("memories", memories)
            .put("tool_audit", audits)
            .put("evolutions", org.json.JSONArray(container.db.listEvolutions("persona", 20).map { it.reason }))
            .put("state", JSONObject()
                .put("bridge_running", container.stateSnapshot().bridgeRunning)
                .put("port", container.stateSnapshot().port)
                .put("plugin_last_seen", container.stateSnapshot().pluginLastSeenAt))
    }

    private fun debugConsolidate(body: String): HttpResponseData {
        return try {
            val o = Json.obj(body) ?: JSONObject()
            val talker = o.optString("talker", "")
            val name = o.optString("display_name", talker)
            if (talker.isBlank()) return json(400, BridgeJson.errorResponse("bad_request", "talker required"))
            val report = synchronized(container.contactLock(talker)) {
                container.engine.consolidator.consolidate(talker, name, container.settings.current())
            }
            json(200, JSONObject().put("ok", true)
                .put("summarized", report.summarized)
                .put("memories_added", report.memoriesAdded)
                .put("attitude_updated", report.attitudeUpdated)
                .put("reflected", report.reflected)
                .put("errors", org.json.JSONArray(report.errors)))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", e.message ?: "error"))
        }
    }

    private fun debugReflect(): HttpResponseData {
        return try {
            val ok = container.engine.consolidator.reflect(container.settings.current())
            json(200, JSONObject().put("ok", true).put("evolved", ok))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", e.message ?: "error"))
        }
    }

    private fun maskKey(key: String): String =
        if (key.length <= 8) "***" else key.substring(0, 4) + "****" + key.substring(key.length - 4)

    private fun skip(reason: String): JSONObject = JSONObject()
        .put("ok", true).put("action", "skip").put("reason", reason)

    private fun json(code: Int, obj: JSONObject): HttpResponseData = HttpResponseData(code, obj.toString())

    private fun statusPage(): String = """
        <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width">
        <title>WeChatAI Bridge</title><style>body{font-family:system-ui;background:#10141b;color:#e6edf3;padding:24px;line-height:1.6}
        code{background:#1c2330;padding:2px 6px;border-radius:6px}h1{font-size:20px}.muted{color:#8b949e}</style></head><body>
        <h1>WeChatAI Bridge</h1>
        <p class="muted">本机桥接服务运行中。插件应请求 <code>http://127.0.0.1:$port/v1/event</code></p>
        <ul>
        <li>引擎状态: <b>$engine</b></li>
        <li>暂停: <b>$paused</b></li>
        <li>桥接端口: <b>$port</b></li>
        </ul>
        </body></html>
    """.trimIndent()

    private val port: Int get() = container.stateSnapshot().port
    private val paused: Boolean get() = container.settings.current().paused
    private val engine: String
        get() {
            val cfg = container.settings.current()
            return when {
                !cfg.provider.isConfigured() -> "未配置模型"
                cfg.paused -> "已暂停"
                else -> "就绪"
            }
        }
}