package com.wechatai.app

import com.wechatai.app.BuildConfig
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.bridge.BridgeJson
import com.wechatai.app.core.bridge.BridgeAuth
import com.wechatai.app.core.bridge.ContactsSyncRoute
import com.wechatai.app.core.bridge.EventGate
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.HttpRouter
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.config.PluginTriggerConfig
import com.wechatai.app.core.config.SettingsRedaction
import com.wechatai.app.core.util.Json
import com.wechatai.app.core.llm.ReplyTiming
import com.wechatai.app.core.llm.RequestBudget
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.StoredContactsBatch
import com.wechatai.app.data.SettingsRepository
import java.net.SocketTimeoutException
import org.json.JSONObject
import java.net.URLDecoder

/** 桥接路由：鉴权、限频、事件处理、状态查询 */
class BridgeController internal constructor(
    private val appContainer: () -> AppContainer,
    private val bridgeConfig: () -> BridgeConfig,
    allowContactsBatch: () -> Boolean,
    storeContactsBatch: (ContactsBatch) -> StoredContactsBatch?,
) : HttpRouter {
    constructor(container: AppContainer) : this(
        { container },
        { container.settings.current().bridge },
        { container.allowRate(ContactsSyncRoute.PATH, ContactsSyncRoute.BATCHES_PER_MINUTE) },
        { batch -> container.storeContactsBatch(batch)?.also { container.markPluginCommunication() } },
    )

    private val container get() = appContainer()
    private val contactsSync = ContactsSyncRoute(
        authorize = ::preflight,
        allowBatch = allowContactsBatch,
        storeBatch = storeContactsBatch,
    )
    private val debugSettings by lazy {
        DebugSettingsRoutes(
            container.settings, container::debugDataIsEmpty, container::withDebugDataWrite,
            container::resetAllData, { container.restartBridge() },
        )
    }

    override fun preflight(request: HttpRequest): HttpResponseData? =
        BridgeAuth.preflight(bridgeConfig(), request, BuildConfig.DEBUG)

    override fun isMediaEvent(request: HttpRequest): Boolean =
        Json.obj(request.body)?.optJSONObject("message")?.optString("msg_type")?.trim()?.lowercase() in MEDIA_TYPES

    override fun handle(request: HttpRequest): HttpResponseData {
        if (ContactsSyncRoute.matches(request)) return contactsSync.handle(request)
        preflight(request)?.let { return it }
        return when {
            request.method == "GET" && request.path == "/v1/ping" -> json(200, ping())
            request.method == "GET" && request.path == "/v1/plugin/config" -> json(200, pluginConfig())
            BuildConfig.DEBUG && request.method == "GET" && request.path == "/v1/debug/logs" -> json(200, debugLogs(request.query))
            request.method == "POST" && request.path == "/v1/event" -> handleEventBody(request)
            request.method == "POST" && request.path == "/v1/contacts/request" -> {
                val body = Json.obj(request.body)
                    ?: return json(400, BridgeJson.errorResponse("bad_request", "invalid sync request"))
                json(200, container.pollContactSync(body.optString("login_wxid"), body.optBoolean("enabled"),
                    body.optString("failed_id")))
            }
            request.method == "POST" && request.path == "/v1/heartbeat" -> handleHeartbeat(request.body)
            request.method == "GET" && (request.path == "/" || request.path == "/health") -> {
                HttpResponseData(200, statusPage(), "text/html; charset=utf-8")
            }
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/settings" -> debugSettings.save(request.body)
            BuildConfig.DEBUG && request.method == "GET" && request.path == "/v1/debug/state" -> json(200, debugState())
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/consolidate" -> debugConsolidate(request.body)
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/reflect" -> debugReflect()
            // C4.4/C4.2：历史媒体重识别 + 带媒体历史消息查询（仅 debug）
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/media/reanalyze" -> debugMediaReanalyze(request.body)
            BuildConfig.DEBUG && request.method == "GET" && request.path == "/v1/debug/media/history" -> json(200, debugMediaHistory(request.query))
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/pair" -> debugPair(request.body)
            BuildConfig.DEBUG && request.method == "POST" && request.path == "/v1/debug/reset" -> debugSettings.reset(request.body)
            else -> json(404, BridgeJson.errorResponse("not_found", "未知接口"))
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
            tokenRequired = true,
            now = System.currentTimeMillis(),
            stats = statsObj,
        )
    }

    private fun pluginConfig(): JSONObject {
        val cfg = container.settings.current()
        val t = cfg.triggers
        val owner = AccountPairing.pairedAccount(container.db)
            .ifBlank { t.ownerWxid }
            .ifBlank { container.db.meta("plugin_login_wxid") ?: "" }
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

    private fun handleEventBody(request: HttpRequest): HttpResponseData {
        val eventJson = Json.obj(request.body)
            ?: return json(400, BridgeJson.errorResponse("bad_request", "invalid json"))
        val timing = ReplyTiming(ReplyTiming.idFrom(eventJson.optString("request_id"))) { container.log("INFO", it) }
        request.acceptedAtNanos?.let { timing.record("app_ingress", it) }
        request.queuedAtNanos?.let { timing.record("app_executor_queue", it) }
        val start = timing.start()
        val result = handlePluginEvent(eventJson, fromBridge = true, timing)
        val error = if (!result.optBoolean("ok")) result.optString("code", "unknown_error") else null
        timing.record("app_total", start, error)
        return json(200, result.put("request_id", timing.requestId))
    }

    fun handlePluginEvent(eventJson: JSONObject): JSONObject =
        handlePluginEvent(eventJson, fromBridge = false, ReplyTiming())

    private fun handlePluginEvent(eventJson: JSONObject, fromBridge: Boolean, timing: ReplyTiming): JSONObject {
        val contactStart = timing.start()
        return try {
            val event = BridgeJson.parseEvent(eventJson)
            // 鉴权和解析成功已能证明插件通信，暂停、静默或模型失败都不改变这一事实。
            if (fromBridge) container.markPluginCommunication()
            val talker = event.talker
            val contactWait = timing.start()
            container.withContact(talker) {
                timing.record("app_contact_lock", contactWait)
                RequestBudget.checkCurrent()
                val pairing = AccountPairing.checkAndBind(container.db, event.loginWxid, event.loginGeneration)
                if (pairing != AccountPairing.Status.PAIRED_MATCH) {
                    return@withContact skip(AccountPairing.skipReason(pairing))
                }
                val cfg = container.settings.current()
                if (cfg.paused || !cfg.agent.autoReplyEnabled || !cfg.triggers.enabled) return@withContact skip("paused")
                if (!triggerPolicyAllows(event, cfg.triggers)) {
                    return@withContact skip("trigger_filtered")
                }
                if (event.isGroup && (!cfg.agent.groupReplyEnabled || !cfg.triggers.groupEnabled)) {
                    return@withContact skip("group_disabled")
                }
                if (!cfg.provider.isConfigured()) {
                    return@withContact BridgeJson.replyResponse(container.engine.handleEvent(event, cfg, timing))
                }
                fun isActive(): Boolean {
                    val current = container.settings.current()
                    return !current.paused && current.agent.autoReplyEnabled && current.triggers.enabled &&
                        (!event.isGroup || (current.agent.groupReplyEnabled && current.triggers.groupEnabled)) &&
                        current.provider == cfg.provider && container.db.meta("mute_" + talker) != "1"
                }
                val admission = timing.measure("app_admission") {
                    EventGate.admit(
                        event = event,
                        muted = container.db.meta("mute_" + talker) == "1",
                        isDuplicate = EventGate.isDuplicate(container.db, event),
                        allowRate = { container.allowRate(talker, cfg.triggers.rateLimitPerMin) },
                        resolveMedia = { container.resolveMedia(it, ::isActive) },
                        resolveVoice = { if (isActive()) container.resolveVoice(it) else null },
                    )
                }
                if (admission is EventGate.Admission.Skip) return@withContact skip(admission.reason)
                val inbound = (admission as EventGate.Admission.Proceed).event
                RequestBudget.checkCurrent()
                val latest = container.settings.current()
                if (latest.paused || !latest.agent.autoReplyEnabled || !latest.triggers.enabled) return@withContact skip("paused")
                if (event.isGroup && (!latest.agent.groupReplyEnabled || !latest.triggers.groupEnabled)) {
                    return@withContact skip("group_disabled")
                }
                if (!isActive()) return@withContact skip("paused")
                val start = timing.start()
                val reply = container.engine.handleEvent(inbound, latest, timing, ::isActive)
                val error = reply.code.takeIf { reply.action == "error" }
                timing.record("app_engine", start, error)
                if (reply.action == "reply" && !isActive()) return@withContact skip("paused")
                val latency = (timing.start() - start) / 1_000_000
                when (reply.action) {
                    "reply" -> {
                        container.updateState {
                            it.copy(lastEventAt = System.currentTimeMillis(), lastReplyAt = System.currentTimeMillis(), lastLatencyMs = latency)
                        }
                        container.scheduleConsolidation(talker, if (inbound.isGroup) inbound.groupName.orEmpty() else inbound.senderName)
                        BridgeJson.replyResponse(reply)
                    }
                    "skip" -> skip(reply.reason ?: "skipped")
                    else -> BridgeJson.replyResponse(reply)
                }
            }
        } catch (_: SocketTimeoutException) {
            BridgeJson.errorResponse("timeout", "事件超过处理期限")
        } catch (e: BridgeJson.BadRequest) {
            BridgeJson.errorResponse("bad_request", e.message ?: "bad request")
        } catch (e: Exception) {
            timing.record("app_exception", contactStart, e.javaClass.simpleName)
            BridgeJson.errorResponse("internal_error", "处理事件失败")
        }
    }

    private fun handleHeartbeat(body: String): HttpResponseData {
        val o = BridgeJson.parseHeartbeat(body)
            ?: return json(400, BridgeJson.errorResponse("bad_request", "invalid heartbeat"))
        val generation = container.contactsGeneration
        container.markPluginSeen(
            loginWxid = o.optString("login_wxid", ""),
            hostVer = o.optString("host_ver", ""),
            pluginVer = o.optString("plugin_version", ""),
        )
        container.log("INFO", "收到插件心跳")
        return json(200, JSONObject().put("ok", true).put("server_time", System.currentTimeMillis())
            .put("contacts_generation", generation))
    }

    // ---------- 仅 debug 构建可用的测试接口 ----------

    /** debug：最近日志（可带 limit 参数，默认 100，范围 1..500） */
    private fun debugLogs(query: String): JSONObject {
        val limit = queryParam(query, "limit")?.toIntOrNull()?.coerceIn(1, 500) ?: 100
        val all = container.logs()
        val logs = org.json.JSONArray()
        for (i in (all.size - limit).coerceAtLeast(0) until all.size) {
            val e = all[i]
            logs.put(JSONObject().put("time", e.time).put("level", e.level).put("message", e.message))
        }
        return JSONObject().put("ok", true).put("total", all.size).put("logs", logs)
    }

    /** 读取原始 query 串里的参数（HTTP 层不解析 query） */
    private fun queryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (part in query.split("&")) {
            val idx = part.indexOf('=')
            val k = if (idx >= 0) part.substring(0, idx) else part
            if (k != key) continue
            val v = if (idx >= 0) part.substring(idx + 1) else ""
            return try {
                URLDecoder.decode(v, "UTF-8")
            } catch (e: Exception) {
                v
            }
        }
        return null
    }

    private fun debugState(): JSONObject {
        val settingsState = debugSettings.state()
        val persona = container.db.getPersona()
        val attitudes = org.json.JSONArray()
        val rules = container.settings.current().relationships
        val owner = AccountPairing.pairedAccount(container.db)
        container.db.listAttitudes().forEach { base ->
            val a = rules.effective(base, owner)
            attitudes.put(JSONObject().put("contact_id", a.contactId).put("display_name", a.displayName)
                .put("loyalty", a.loyalty).put("affinity", a.affinity).put("trust", a.trust)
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
            audits.put(JSONObject().put("tool", a.tool).put("ok", a.ok).put("duration_ms", a.durationMs))
        }
        val stats = container.db.stats()
        val state = container.stateSnapshot()
        return container.directorySync.value.appendToDebugState(settingsState, container.db.directoryContactCount())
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
            .put("contact_bios", JSONObject(container.db.contactBios()))
            .put("summaries", summaries)
            .put("memories", memories)
            .put("tool_audit", audits)
            .put("evolutions", org.json.JSONArray(container.db.listEvolutions("persona", 20).map { it.reason }))
            .put("state", JSONObject()
                .put("bridge_running", state.bridgeRunning)
                .put("port", state.port)
                .put("plugin_last_seen", state.pluginLastSeenAt)
                .put("plugin_ver", state.pluginVer)
                .put("plugin_host_ver", state.pluginHostVer)
                .put("paired_login_wxid", AccountPairing.pairedAccount(container.db))
                .put("account_mismatch", state.accountMismatch))
            .put("media", JSONObject()
                .put("last_at", state.lastMediaAt)
                .put("last_path", state.lastMediaPath)
                .put("last_bytes", state.lastMediaBytes)
                .put("last_ok", state.lastMediaOk))
            .put("vision", JSONObject()
                .put("requests", state.visionRequests)
                .put("cache_hits", state.visionCacheHits)
                .put("api_calls", state.visionApiCalls)
                .put("failures", state.visionFailures)
                .put("latency_ms_total", state.visionLatencyMs)
                .put("prompt_tokens", state.visionPromptTokens)
                .put("completion_tokens", state.visionCompletionTokens)
                .put("last_at", state.lastVisionAt)
                .put("last_latency_ms", state.lastVisionLatencyMs)
                .put("cache_enabled", true))
    }

    private fun debugConsolidate(body: String): HttpResponseData {
        return try {
            val o = Json.obj(body) ?: JSONObject()
            val talker = o.optString("talker", "")
            val name = o.optString("display_name", talker)
            if (talker.isBlank()) return json(400, BridgeJson.errorResponse("bad_request", "talker required"))
            // P2-4：该会话关闭记忆写入时，手动巩固同样拒绝（与自动巩固同一口径）
            if (!container.engine.memoryWritingAllowed(talker, container.settings.current())) {
                return json(200, JSONObject().put("ok", false)
                    .put("code", "memory_disabled")
                    .put("message", "该会话已关闭记忆写入"))
            }
            val report = container.consolidateNow(talker, name)
            val unavailable = report.errors.firstOrNull { it in CONSOLIDATION_SKIPS }
            if (unavailable != null) return json(200, BridgeJson.errorResponse(unavailable, "巩固未执行"))
            json(200, JSONObject().put("ok", true)
                .put("summarized", report.summarized)
                .put("memories_added", report.memoriesAdded)
                .put("attitude_updated", report.attitudeUpdated)
                .put("reflected", report.reflected)
                .put("errors", org.json.JSONArray(report.errors)))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", "巩固失败"))
        }
    }

    private fun debugReflect(): HttpResponseData {
        return try {
            val ok = container.reflectNow()
            json(200, JSONObject().put("ok", true).put("evolved", ok))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", "反思失败"))
        }
    }

    private fun debugPair(body: String): HttpResponseData {
        val o = Json.obj(body)
        val login = (o?.optString("login_wxid", "") ?: "")
            .ifBlank {
                container.stateSnapshot().pluginLoginWxid
                    .ifBlank { container.db.meta("plugin_login_wxid").orEmpty() }
            }
            .trim()
        if (login.isEmpty()) {
            return json(400, BridgeJson.errorResponse("bad_request", "login_wxid required"))
        }
        if (!container.confirmLegacyPairing(login)) {
            return json(409, BridgeJson.errorResponse("account_mismatch", "已与其他账号配对，请先清空数据"))
        }
        container.log("INFO", "已确认绑定历史数据账号")
        return json(200, JSONObject().put("ok", true).put("paired_login_wxid", login))
    }

    /**
     * C4.4 debug：对历史图片/表情消息按需重跑视觉链路（只刷新 C4.1 描述缓存，不触发 AI 回复）。
     * body: {"talker":"可选","limit":5,"force":false}；limit 1..20。
     */
    private fun debugMediaReanalyze(body: String): HttpResponseData {
        return try {
            val cfg = container.settings.current()
            if (!cfg.vision.isConfigured()) {
                return json(400, BridgeJson.errorResponse("vision_not_configured", "视觉模型未启用/未同意上传或未配置"))
            }
            val o = Json.obj(body) ?: JSONObject()
            val talker = o.optString("talker", "").trim().ifEmpty { null }
            val limit = o.optInt("limit", 5).coerceIn(1, 20)
            val force = o.optBoolean("force", false)
            val report = RequestBudget.limit(60_000) { container.engine.reanalyzeMedia(talker, limit, cfg, force) }
            container.log(
                "INFO",
                "历史媒体重识别: scanned=" + report.scanned + " processed=" + report.processed +
                    " hit=" + report.cachedHits + " api=" + report.apiCalls +
                    " fail=" + report.failures + " missing=" + report.missing + " force=" + force
            )
            val items = org.json.JSONArray()
            report.items.forEach { item ->
                items.put(
                    JSONObject()
                        .put("msg_id", item.msgId)
                        .put("msg_type", item.msgType)
                        .put("outcome", item.outcome)
                        .put("path", item.path)
                )
            }
            json(200, JSONObject()
                .put("ok", true)
                .put("scanned", report.scanned)
                .put("timed_out", report.timedOut)
                .put("processed", report.processed)
                .put("cache_hits", report.cachedHits)
                .put("api_calls", report.apiCalls)
                .put("failures", report.failures)
                .put("missing", report.missing)
                .put("force", force)
                .put("items", items))
        } catch (e: Exception) {
            json(500, BridgeJson.errorResponse("internal_error", "历史媒体重识别失败"))
        }
    }

    /** C4.2 debug：最近带媒体（msg_type=image|emoji 且 media_path 非空）的历史消息，只读 */
    private fun debugMediaHistory(query: String): JSONObject {
        val limit = queryParam(query, "limit")?.toIntOrNull()?.coerceIn(1, 100) ?: 20
        val talker = queryParam(query, "talker")?.trim()?.ifEmpty { null }
        val msgs = container.db.messagesWithMedia(talker, limit)
        val arr = org.json.JSONArray()
        msgs.forEach { m ->
            arr.put(
                JSONObject()
                    .put("msg_id", m.msgId)
                    .put("talker", m.talker)
                    .put("msg_type", m.msgType)
                    .put("media_path", m.mediaPath ?: "")
                    .put("media_md5", m.mediaMd5 ?: "")
                    .put("text", m.text.take(80))
                    .put("create_time", m.createTime)
            )
        }
        return JSONObject().put("ok", true).put("total", msgs.size).put("media", arr)
    }

    private fun triggerPolicyAllows(event: com.wechatai.app.core.model.ChatEvent, triggers: PluginTriggerConfig): Boolean {
        val sender = event.sender.ifBlank { event.talker }
        if (sender in triggers.blacklistUsers) return false
        if (event.isGroup) {
            if (event.talker in triggers.blacklistGroups) return false
            if (triggers.whitelistGroups.isNotEmpty() && event.talker !in triggers.whitelistGroups) return false
            return true
        }
        if (triggers.whitelistUsers.isNotEmpty() && sender !in triggers.whitelistUsers) return false
        if (triggers.triggerMode == "whitelist" && sender !in triggers.whitelistUsers) return false
        return true
    }

    private fun skip(reason: String): JSONObject = JSONObject()
        .put("ok", true).put("action", "skip").put("reason", reason)

    private companion object {
        val MEDIA_TYPES = setOf("image", "emoji", "voice")
        val CONSOLIDATION_SKIPS = setOf("memory_disabled", "work_unavailable", "work_canceled", "llm_not_configured")
    }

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

/** Settings and data operations shared by the authenticated debug routes. */
internal class DebugSettingsRoutes(
    private val settings: SettingsRepository,
    private val dataIsEmpty: () -> Boolean,
    private val withDataWrite: (() -> HttpResponseData) -> HttpResponseData,
    private val clearData: () -> Unit,
    private val restartBridge: () -> Unit,
) {
    fun state(): JSONObject = synchronized(settings) {
        JSONObject().put("ok", true)
            .put("settings", SettingsRedaction.maskedSettings(settings.current()))
            .put("settings_revision", settings.revision())
    }

    fun save(body: String): HttpResponseData {
        val json = Json.obj(body) ?: return badRequest("invalid json")
        val expected = when (val value = json.remove("expect_revision")) {
            null -> null
            is Int -> value.toLong()
            is Long -> value
            else -> return badRequest("expect_revision must be an integer")
        }
        val requireEmpty = when (val value = json.remove("require_empty_data")) {
            null -> false
            is Boolean -> value
            else -> return badRequest("require_empty_data must be a boolean")
        }

        return try {
            val next = AppSettings.fromJson(json)
            val save = { saveSettings(next, expected, requireEmpty) }
            if (requireEmpty) withDataWrite(save) else save()
        } catch (e: Exception) {
            error(500, "internal_error", "设置保存失败")
        }
    }

    private fun saveSettings(next: AppSettings, expected: Long?, requireEmpty: Boolean): HttpResponseData =
        synchronized(settings) {
            if (requireEmpty && !dataIsEmpty()) {
                return@synchronized error(409, "data_not_empty", "测试资料非空")
            }
            val oldPort = settings.current().bridge.port
            if (expected == null) {
                settings.save(next)
            } else if (!settings.saveIfRevision(next, expected)) {
                return@synchronized error(409, "settings_conflict", "设置修订号已变化")
            }
            success(oldPort)
        }

    fun reset(body: String): HttpResponseData {
        val json = Json.obj(body)
        val value = json?.optJSONObject("settings")
        if (json?.has("settings") == true && value == null) return badRequest("settings must be an object")

        return try {
            val restored = value?.let(AppSettings::fromJson)
            withDataWrite {
                synchronized(settings) {
                    val oldPort = settings.current().bridge.port
                    clearData()
                    if (restored != null) settings.save(restored)
                    success(oldPort, JSONObject().put("settings_restored", restored != null))
                }
            }
        } catch (e: Exception) {
            error(500, "internal_error", "资料清理或设置恢复失败")
        }
    }

    private fun success(oldPort: Int, json: JSONObject = JSONObject()): HttpResponseData =
        HttpResponseData(200, json.put("ok", true).toString(),
            afterResponse = restartBridge.takeIf { settings.current().bridge.port != oldPort })

    private fun badRequest(message: String): HttpResponseData = error(400, "bad_request", message)

    private fun error(status: Int, code: String, message: String): HttpResponseData =
        HttpResponseData(status, BridgeJson.errorResponse(code, message).toString())
}
