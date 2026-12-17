package com.wechatai.app

import android.content.Context
import android.os.SystemClock
import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.ConsolidationReport
import com.wechatai.app.core.agent.MemoryWorkGuard
import com.wechatai.app.core.agent.VisionOutcome
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.LocalHttpServer
import com.wechatai.app.core.bridge.PluginActivity
import com.wechatai.app.core.bridge.RateLimiter
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.ModelMetaClient
import com.wechatai.app.core.llm.RequestBudget
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.media.HttpMediaFetcher
import com.wechatai.app.core.media.ImageMediaResolver
import com.wechatai.app.core.media.LlmVisionDescriber
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.VisionDescCache
import com.wechatai.app.core.media.VisionDescStore
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.StoredContactsBatch
import com.wechatai.app.data.WeChatAiDb
import com.wechatai.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

data class LogEntry(val time: Long, val level: String, val message: String) {
    fun line(): String {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA)
        return fmt.format(Date(time)) + " [" + level + "] " + message
    }
}

data class EngineState(
    val serviceRunning: Boolean = false,
    val bridgeRunning: Boolean = false,
    val port: Int = 0,
    val pluginLastSeenAt: Long = 0L,
    val pluginLoginWxid: String = "",
    val pairedLoginWxid: String = "",
    val accountMismatch: Boolean = false,
    val pluginHostVer: String = "",
    val pluginVer: String = "",
    val lastEventAt: Long = 0L,
    val lastReplyAt: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val consolidations: Int = 0,
    val reflections: Int = 0,
    val lastError: String? = null,
    val lastMediaAt: Long = 0L,
    val lastMediaPath: String = "",
    val lastMediaBytes: Int = 0,
    val lastMediaOk: Boolean = false,
    // C4.3：视觉调用统计（/v1/debug/state.vision；latency/tokens 只累计真实 API 调用，不含缓存命中）
    val visionRequests: Long = 0L,
    val visionCacheHits: Long = 0L,
    val visionApiCalls: Long = 0L,
    val visionFailures: Long = 0L,
    val visionLatencyMs: Long = 0L,
    val visionPromptTokens: Long = 0L,
    val visionCompletionTokens: Long = 0L,
    val lastVisionAt: Long = 0L,
    val lastVisionLatencyMs: Long = 0L,
)

/** 应用级依赖容器：数据库、设置、引擎、桥接服务、日志 */
class AppContainer(val context: Context, val transport: LlmTransport = UrlConnectionTransport()) {
    val db = WeChatAiDb(context)
    val settings = SettingsRepository(context)
    // 模型页改版：聚合模型元数据源（OpenRouter 公开目录，内存缓存；失败静默降级预置表）
    val modelMetaClient = ModelMetaClient(transport)
    // Phase B2：视觉模型（图片理解）；未配置时引擎自动回落 Phase A 占位提示词
    val visionDescriber = LlmVisionDescriber(transport)
    // C4.1：视觉描述缓存（复用 DB kv 表，不新增表；C4.2 起 DB 为 v2）
    // P1-4c：写入成功后按上限（KvRetention.VISION_DESC_MAX）裁剪，防止 kv 随图片数无限增长
    private val visionDescStore = object : VisionDescStore {
        override fun recentEntries(): List<Pair<String, String>> = db.recentVisionDescs()

        override fun get(key: String): String? = try {
            db.meta(key)
        } catch (e: Exception) {
            null
        }

        override fun put(key: String, value: String) {
            try {
                db.inTransaction {
                    db.setMeta(key, value)
                    db.trimVisionDescs(KvRetention.VISION_DESC_MAX)
                }
            } catch (e: Exception) {
                // 缓存写失败/裁剪失败不影响主流程
            }
        }
    }
    val visionCache = VisionDescCache(visionDescStore)
    /** 语音 ASR 客户端按当前 provider 构造（设置变化即时生效；仅 OpenAI 兼容端点生效） */
    private fun asrClient(provider: com.wechatai.app.core.config.ProviderConfig): com.wechatai.app.core.llm.AsrClient =
        com.wechatai.app.core.llm.AsrClient(provider)

    // Phase B1：图片接收缓存（App 私有 cacheDir，失败不阻塞主流程）
    // Phase C1：表情包可回落 http image_url 下载，下载器负责 SSRF 白名单与超时
    val mediaCache = MediaCache(File(context.cacheDir, "media"), logger = ::log)
    val engine = AgentEngine(
        store = db,
        mediaCache = mediaCache,
        pruneDanglingMediaPointers = ::pruneDanglingMediaPointers,
        clock = Clock.SYSTEM,
        transport = transport,
        visionDescriber = visionDescriber,
        logger = { msg ->
            val level = if (msg.startsWith("模型调用失败") || msg.startsWith("模型调用瞬时失败") || msg.startsWith("模型返回空回复")) "WARN" else "INFO"
            log(level, msg)
        },
        // Phase C3：把本会话最近一张已缓存媒体交给引擎（用于 AI 明确要求时重发）
        lastMediaProvider = { talker -> lastMedia(talker) },
        // C4.1 描述缓存 + C4.3 调用统计
        visionCache = visionCache,
        visionStats = { outcome -> onVisionOutcome(outcome) },
        allowVisionUpload = { vision -> settings.current().vision == vision },
        liveSettings = settings::current,
        withCurrentMedia = { message, work ->
            withContact(message.talker) {
                if (db.hasMediaMessage(message)) work()
            }
        },
        writeGuard = { talker, toolName, write ->
            commitToolWrite(talker, toolName, write)
        },
        // 语音 ASR（2026-11-29）：AsrClient 适配（读落盘 mp3 → MediaCodec 解码转 WAV → 上传；
        // 实测 SiliconFlow 对 WA silkToMp3 产出的低采样率 mp3 服务端解码 500，WAV 正常）
        asrTranscriber = transcribe@{ mp3Path, provider, maxSeconds ->
            try {
                val current = settings.current()
                if (current.paused || !current.asr.isConfigured() || current.asr.provider != provider) {
                    return@transcribe null
                }
                val maxDecodeMs = RequestBudget.remainingOr(20_000)
                val wav = com.wechatai.app.core.media.VoiceWav.decodeMp3ToWav(File(mp3Path), maxSeconds, maxDecodeMs)
                if (wav == null) {
                    log("WARN", "ASR WAV 转换失败")
                    null
                } else if (settings.current().let { it.paused || !it.asr.isConfigured() || it.asr.provider != provider }) {
                    null
                } else {
                    log("INFO", "ASR WAV 转换成功: ${wav.size}B")
                    val r = asrClient(provider).transcribe(wav, fileName = "voice.wav", fileMime = "audio/wav")
                    if (r == null) log("WARN", "ASR 上传或解析失败")
                    r?.text
                }
            } catch (e: Exception) {
                log("WARN", "ASR 异常: ${e.javaClass.simpleName}")
                null
            }
        },
    )
    val mediaResolver = ImageMediaResolver(mediaCache, HttpMediaFetcher())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        EngineState(
            pluginLoginWxid = db.meta("plugin_login_wxid").orEmpty(),
            pairedLoginWxid = AccountPairing.pairedAccount(db),
            pluginHostVer = db.meta("plugin_host_ver").orEmpty(),
            pluginVer = db.meta("plugin_ver").orEmpty(),
        )
    )
    val state: StateFlow<EngineState> = _state.asStateFlow()

    // 独立于引擎状态，避免每次收信都触发 MainViewModel 的整库刷新。
    private val _pluginActivity = MutableStateFlow(PluginActivity())
    internal val pluginActivity = _pluginActivity.asStateFlow()

    private val logs = ArrayDeque<LogEntry>()
    private val logLock = Any()
    private val contactLocks = Array(128) { Any() }
    private val dataLock = ReentrantReadWriteLock(true)
    private val _directorySync = MutableStateFlow(ContactsSyncState())
    internal val directorySync = _directorySync.asStateFlow()
    private val contactsSync = ContactsSync(db, db::clearAll, { sync ->
        _directorySync.update { sync.copy(revision = it.revision + 1) }
    })
    private val rateLimiter = RateLimiter()

    private var http: LocalHttpServer? = null

    fun log(level: String, message: String) {
        synchronized(logLock) {
            logs.addLast(LogEntry(System.currentTimeMillis(), level, message))
            while (logs.size > 500) logs.removeFirst()
        }
    }

    fun logs(): List<LogEntry> = synchronized(logLock) { logs.toList() }

    fun stateSnapshot(): EngineState = _state.value

    fun updateState(block: (EngineState) -> EngineState) {
        _state.update(block)
    }

    @Synchronized
    fun startBridge(): Boolean {
        if (http?.isRunning == true) return true
        val cfg = settings.current().bridge
        val server = LocalHttpServer(BridgeController(this))
        val ok = server.start(cfg.port)
        if (ok) {
            http = server
            updateState { it.copy(bridgeRunning = true, port = server.boundPort, lastError = null) }
            log("INFO", "桥接服务已启动: 127.0.0.1:" + server.boundPort)
        } else {
            updateState { it.copy(bridgeRunning = false, lastError = "端口 " + cfg.port + " 启动失败") }
            log("ERROR", "桥接服务启动失败，端口 " + cfg.port)
        }
        return ok
    }

    @Synchronized
    fun restartBridge(): Boolean {
        stopBridge()
        return startBridge()
    }

    @Synchronized
    fun stopBridge() {
        http?.stop()
        http = null
        updateState { it.copy(bridgeRunning = false, port = 0) }
        _pluginActivity.value = PluginActivity()
        log("INFO", "桥接服务已停止")
    }

    fun bridgeRunning(): Boolean = http?.isRunning == true

    fun <T> withContact(talker: String, work: () -> T): T = dataLock.read {
        synchronized(contactLocks[Math.floorMod(talker.hashCode(), contactLocks.size)], work)
    }

    internal val manualSyncStatus get() = contactsSync.manualStatus

    internal fun requestContactSync(login: String) {
        val status = AccountPairing.checkAndBind(db, login)
        if (status != AccountPairing.Status.PAIRED_MATCH) {
            log("WARN", "拒绝通讯录同步：账号状态=${AccountPairing.skipReason(status)}")
            return
        }
        scope.launch {
            val id = contactsSync.request(login) ?: return@launch
            kotlinx.coroutines.delay(150_000L)
            contactsSync.fail(id, "同步超时，请检查微信插件是否已启用并升级至 1.4.9 或更高版本")
        }
    }

    internal fun pollContactSync(login: String, enabled: Boolean, failedId: String): JSONObject {
        if (failedId.isNotBlank()) {
            contactsSync.fail(failedId, "同步失败，原通讯录已保留，请稍后重试")
            return JSONObject().put("ok", true)
        }
        val status = AccountPairing.checkAndBind(db, login)
        if (status != AccountPairing.Status.PAIRED_MATCH) {
            return JSONObject().put("ok", false).put("reason", AccountPairing.skipReason(status))
        }
        return contactsSync.poll(login, enabled)
    }

    internal val contactsGeneration: Long get() = contactsSync.generation

    internal fun storeContactsBatch(batch: ContactsBatch): StoredContactsBatch? = dataLock.read {
        val status = AccountPairing.checkAndBind(db, batch.ownerWxid)
        if (status != AccountPairing.Status.PAIRED_MATCH) return@read null
        contactsSync.storeBatch(batch)
    }

    internal fun <T> withDebugDataWrite(work: () -> T): T = dataLock.write {
        // Same lock order as contact work and memory commits before taking the settings monitor.
        synchronized(memoryWorkLock, work)
    }

    internal fun debugDataIsEmpty(): Boolean {
        // Check the same tables as stats(), whose persona lookup may initialize a row.
        return db.readableDatabase.rawQuery(
            "SELECT NOT EXISTS(SELECT 1 FROM messages) AND " +
                "NOT EXISTS(SELECT 1 FROM memories) AND NOT EXISTS(SELECT 1 FROM attitudes) AND " +
                "NOT EXISTS(SELECT 1 FROM contacts)",
            null,
        ).use { cursor -> cursor.moveToFirst() && cursor.getInt(0) == 1 }
    }

    /** 服务端限频：每分钟每会话最大次数（实现见 RateLimiter，便于并发/窗口单测） */
    fun allowRate(talker: String, maxPerMin: Int): Boolean =
        rateLimiter.allow(talker, maxPerMin, System.currentTimeMillis())

    fun handlePluginEvent(eventJson: JSONObject): JSONObject = BridgeController(this).handlePluginEvent(eventJson)

    /**
     * 解析事件里的媒体载荷（图片 base64 / 表情包 base64 或 http url）并写入私有缓存：
     * 成功返回本地绝对路径，失败返回 null（回落占位）。
     */
    fun resolveMedia(event: ChatEvent, isActive: () -> Boolean): String? {
        if (!isActive()) return null
        val stored = mediaResolver.resolve(event)
        if (!isActive()) return null
        val isEmoji = event.msgType == ChatEvent.MSG_TYPE_EMOJI
        if (stored != null) {
            updateState {
                it.copy(
                    lastMediaAt = System.currentTimeMillis(),
                    lastMediaPath = stored.path,
                    lastMediaBytes = stored.bytes,
                    lastMediaOk = true,
                )
            }
            if (isEmoji) {
                log("INFO", "表情包缓存成功: ${stored.bytes}B · ${stored.ext}")
            } else {
                log("INFO", "图片缓存成功: ${stored.bytes}B · ${stored.ext}")
            }
            // Phase C3：记录该会话最近一张已缓存媒体（供 AI 明确要求时重发；失败忽略）
            rememberLastMedia(event, stored)
            return stored.path
        }
        val emojiPayload = isEmoji && (!event.imageUrl.isNullOrBlank() || !event.imageB64.isNullOrBlank())
        val imagePayload = event.msgType == ChatEvent.MSG_TYPE_IMAGE && !event.imageB64.isNullOrBlank()
        if (imagePayload || emojiPayload) {
            updateState {
                it.copy(lastMediaAt = System.currentTimeMillis(), lastMediaPath = "", lastMediaBytes = 0, lastMediaOk = false)
            }
        }
        if (emojiPayload) {
            log("WARN", "表情包缓存失败（回落占位）")
        } else if (event.msgType == ChatEvent.MSG_TYPE_IMAGE && !event.imageB64.isNullOrBlank()) {
            log("WARN", "图片缓存失败（回落占位）")
        }
        return null
    }


    /** 语音 ASR（2026-11-29）：voice 事件 mp3 base64 → 校验落盘私有缓存（魔数 ff f3 / 大小上限）；
     *  失败返回 null（回落占位）。与图片通道同构：字节只在 App 私有 cacheDir，不落库。 */
    fun resolveVoice(event: ChatEvent): String? {
        if (event.msgType != ChatEvent.MSG_TYPE_VOICE) return null
        val owner = com.wechatai.app.core.media.MediaOwner.scoped(event.loginWxid, event.talker)
        val stored = mediaCache.storeBase64(event.voiceB64, voice = true, owner = owner)
        if (stored != null) log("INFO", "语音缓存成功: ${stored.bytes}B")
        return stored?.path
    }

    /** Phase C3：把最近一次成功缓存的媒体写入 DB kv（key = media_last_<talker>；附带当前账号归属） */
    private fun rememberLastMedia(event: ChatEvent, stored: MediaCache.Stored) {
        try {
            val cached = CachedMedia(
                path = stored.path,
                kind = event.msgType,
                mime = event.imageMime ?: "image/jpeg",
                md5 = event.imageMd5 ?: File(stored.path).name,
                at = System.currentTimeMillis(),
                ownerWxid = event.loginWxid?.trim().orEmpty(),
            )
            db.setMeta(KvRetention.MEDIA_LAST_PREFIX + event.talker, cached.toJson().toString())
        } catch (e: Exception) {
            // 记录失败不影响主流程
        }
    }

    /** Phase C3：该会话最近一次成功缓存的媒体（无则 null） */
    fun lastMedia(talker: String): CachedMedia? = try {
        CachedMedia.fromJson(db.meta(KvRetention.MEDIA_LAST_PREFIX + talker))
    } catch (e: Exception) {
        null
    }

    internal fun pruneDanglingMediaPointers() {
        // 扫描与删除共用事务，避免误删同一键刚写入的新指针。
        db.inTransaction { removeDanglingMediaPointers(db, mediaCache) }
        updateState {
            if (it.lastMediaPath.isNotEmpty() && mediaCache.readableFile(it.lastMediaPath) == null) {
                it.copy(lastMediaAt = 0L, lastMediaPath = "", lastMediaBytes = 0, lastMediaOk = false)
            } else it
        }
    }

    /**
     * C4.3：汇总一次视觉查询到 EngineState（供 /v1/debug/state.vision 观察成本/延迟）。
     * 只有真实 API 调用（miss）才累计耗时与 token；缓存命中单独计数。
     */
    private fun onVisionOutcome(outcome: VisionOutcome) {
        val now = System.currentTimeMillis()
        updateState { st ->
            st.copy(
                visionRequests = st.visionRequests + 1,
                visionCacheHits = st.visionCacheHits + (if (outcome.kind == VisionOutcome.KIND_HIT) 1L else 0L),
                visionApiCalls = st.visionApiCalls + (if (outcome.apiAttempted) 1L else 0L),
                visionFailures = st.visionFailures + (if (outcome.kind == VisionOutcome.KIND_FAIL) 1L else 0L),
                visionLatencyMs = st.visionLatencyMs + (if (outcome.apiAttempted) outcome.latencyMs else 0L),
                visionPromptTokens = st.visionPromptTokens + (if (outcome.apiAttempted) outcome.promptTokens.toLong() else 0L),
                visionCompletionTokens = st.visionCompletionTokens + (if (outcome.apiAttempted) outcome.completionTokens.toLong() else 0L),
                lastVisionAt = now,
                lastVisionLatencyMs = outcome.latencyMs,
            )
        }
    }

    private data class MemoryJob(
        val talker: String?,
        val config: AppSettings,
        val revision: Long,
        var invalidated: Boolean = false,
    )

    private val memoryWorkLock = Any()
    private val memoryJobs = HashMap<String?, MemoryJob>()

    fun changePersona(prompt: String, scores: com.wechatai.app.core.model.TraitVector?) = synchronized(memoryWorkLock) {
        val next = db.changePersona(settings.current().agent.basePersona, prompt, scores)
        memoryJobs[null]?.invalidated = true
        next
    }

    private fun beginMemoryWork(talker: String?, auto: Boolean): MemoryJob? = synchronized(memoryWorkLock) {
        if (memoryJobs.containsKey(talker)) return null
        settings.withMemoryWorkSettings { cfg, revision ->
            if (auto && cfg.paused) return@withMemoryWorkSettings null
            if (talker != null && !engine.memoryWritingAllowed(talker, cfg)) return@withMemoryWorkSettings null
            if (auto && talker != null && !engine.consolidator.shouldConsolidate(talker, cfg.agent.consolidationEveryMessages)) {
                return@withMemoryWorkSettings null
            }
            if (auto && talker == null && !engine.consolidator.shouldReflect(cfg)) return@withMemoryWorkSettings null
            if (talker == null && !db.getPersona().locked(cfg.agent.basePersona)) return@withMemoryWorkSettings null
            MemoryJob(talker, cfg, revision).also { memoryJobs[talker] = it }
        }
    }

    private fun finishMemoryWork(job: MemoryJob) = synchronized(memoryWorkLock) {
        if (memoryJobs[job.talker] === job) memoryJobs.remove(job.talker)
    }

    private fun memoryGuard(job: MemoryJob): MemoryWorkGuard {
        fun isValid(cfg: AppSettings, revision: Long): Boolean =
            !job.invalidated && job.revision == revision &&
                (job.talker == null || engine.memoryWritingAllowed(job.talker, cfg))

        fun commit(write: () -> Unit): Boolean = synchronized(memoryWorkLock) {
            RequestBudget.checkCurrent()
            settings.withMemoryWorkSettings { cfg, revision ->
                if (!isValid(cfg, revision)) return@withMemoryWorkSettings false
                db.inTransaction { write() }
                true
            }
        }

        return MemoryWorkGuard(
            isCurrent = {
                synchronized(memoryWorkLock) {
                    settings.withMemoryWorkSettings(::isValid)
                }
            },
            commit = { write ->
                val talker = job.talker
                if (talker == null) commit(write) else withContact(talker) { commit(write) }
            },
        )
    }

    fun consolidateNow(talker: String, displayName: String): ConsolidationReport {
        val cfg = settings.current()
        if (!engine.memoryWritingAllowed(talker, cfg)) {
            return ConsolidationReport(talker, errors = listOf("memory_disabled"))
        }
        val job = beginMemoryWork(talker, auto = false)
            ?: return ConsolidationReport(talker, errors = listOf("work_unavailable"))
        return runConsolidation(job, talker, displayName)
    }

    private fun runConsolidation(job: MemoryJob, talker: String, displayName: String): ConsolidationReport {
        val report = try {
            RequestBudget.limit(90_000) {
                engine.consolidator.consolidate(talker, displayName, job.config, memoryGuard(job), reflectAfter = false)
            }
        } finally {
            finishMemoryWork(job)
        }
        if ("work_canceled" !in report.errors && engine.consolidator.shouldReflect(settings.current())) {
            return report.copy(reflected = reflectNow(auto = true))
        }
        return report
    }

    fun scheduleConsolidation(talker: String, displayName: String) {
        val job = beginMemoryWork(talker, auto = true) ?: return
        scope.launch {
            try {
                val report = runConsolidation(job, talker, displayName)
                if ("work_canceled" !in report.errors) {
                    updateState { it.copy(consolidations = it.consolidations + 1) }
                    log("INFO", "记忆巩固完成: 摘要=${report.summarized} 新记忆=${report.memoriesAdded}")
                }
            } catch (e: Exception) {
                log("WARN", "记忆巩固失败: ${e.javaClass.simpleName}")
            }
        }.invokeOnCompletion { finishMemoryWork(job) }
    }

    fun reflectNow(auto: Boolean = false): Boolean {
        val job = beginMemoryWork(null, auto) ?: return false
        return runReflection(job)
    }

    private fun runReflection(job: MemoryJob): Boolean {
        return try {
            RequestBudget.limit(60_000) {
                engine.consolidator.reflect(job.config, guard = memoryGuard(job))
            }.also { ok ->
                if (ok) {
                    updateState { it.copy(reflections = it.reflections + 1) }
                    log("INFO", "人格反思完成，人格版本已更新")
                }
            }
        } finally {
            finishMemoryWork(job)
        }
    }

    fun scheduleReflectionIfDue() {
        val job = beginMemoryWork(null, auto = true) ?: return
        scope.launch {
            try {
                runReflection(job)
            } catch (e: Exception) {
                log("WARN", "人格反思失败: ${e.javaClass.simpleName}")
            }
        }.invokeOnCompletion { finishMemoryWork(job) }
    }

    private fun commitToolWrite(talker: String, toolName: String, write: () -> Unit): Boolean =
        synchronized(memoryWorkLock) {
            settings.withMemoryWorkSettings { cfg, _ ->
                if (cfg.paused || !cfg.tools.isAllowed(toolName)) return@withMemoryWorkSettings false
                if (!engine.sessionWriteAllowed(talker)) return@withMemoryWorkSettings false
                if (toolName == com.wechatai.app.core.tools.MemorySaveTool.NAME &&
                    !engine.memoryWritingAllowed(talker, cfg)
                ) return@withMemoryWorkSettings false
                db.inTransaction { write() }
                true
            }
        }

    fun setMemoryState(talker: String, state: String) = synchronized(memoryWorkLock) {
        val key = MemoryPolicy.keyFor(talker)
        val value = MemoryPolicy.valueFor(state)
        if (value == null) db.deleteMeta(key) else db.setMeta(key, value)
        memoryJobs[talker]?.invalidated = true
        memoryJobs[null]?.invalidated = true
    }

    fun saveContactBio(talker: String, bio: String): String = withContact(talker) {
        ContactBio.save(db, talker, bio)
    }

    fun saveContactBioVisibility(
        talker: String,
        visibility: String,
        allowedGroups: Collection<String>,
    ): String = withContact(talker) {
        ContactBio.saveVisibility(db, talker, visibility, allowedGroups)
    }

    fun clearContactData(talker: String) = withContact(talker) {
        synchronized(memoryWorkLock) {
            val paired = AccountPairing.pairedAccount(db)
            contactsSync.clearContactData(talker)
            // 先作废在途作业，同时覆盖包含该成员的群任务（在群事务中逐人校验清除代次）。
            memoryJobs[talker]?.invalidated = true
            memoryJobs[null]?.invalidated = true
            // 文件删除独立于 SQLite 事务。共享临界区使记忆作业看不到中间态。
            // 锁序：memoryWorkLock → MediaCache 的 FILE_LOCK。
            mediaCache.deleteForOwner(talker)
            if (paired.isNotBlank()) {
                mediaCache.deleteForOwner(com.wechatai.app.core.media.MediaOwner.scoped(paired, talker))
            }
        }
        updateState {
            val paired = AccountPairing.pairedAccount(db)
            val owned = mediaCache.isOwnedPath(it.lastMediaPath, talker) ||
                (paired.isNotBlank() && mediaCache.isOwnedPath(
                    it.lastMediaPath,
                    com.wechatai.app.core.media.MediaOwner.scoped(paired, talker),
                ))
            if (owned) {
                it.copy(lastMediaAt = 0L, lastMediaPath = "", lastMediaBytes = 0, lastMediaOk = false)
            } else it
        }
    }

    fun tick() {
        scheduleReflectionIfDue()
    }

    internal fun markPluginCommunication() {
        _pluginActivity.update { it.record(SystemClock.elapsedRealtime()) }
    }

    fun markPluginSeen(loginWxid: String, hostVer: String, pluginVer: String) {
        _pluginActivity.update { it.record(SystemClock.elapsedRealtime(), heartbeat = true) }
        val pairingStatus = AccountPairing.checkAndBind(db, loginWxid, allowBindFresh = true)
        val paired = AccountPairing.pairedAccount(db)
        val mismatch = loginWxid.isNotBlank() && pairingStatus != AccountPairing.Status.PAIRED_MATCH
        if (mismatch) {
            log("WARN", "插件账号状态异常(${AccountPairing.skipReason(pairingStatus)}): 已配对=$paired, 上报=$loginWxid")
        }
        updateState { it.copy(
            pluginLastSeenAt = System.currentTimeMillis(),
            pluginLoginWxid = loginWxid,
            pairedLoginWxid = paired,
            accountMismatch = mismatch,
            pluginHostVer = hostVer,
            pluginVer = pluginVer,
        ) }
        if (pairingStatus == AccountPairing.Status.PAIRED_MATCH) {
            loginWxid.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_login_wxid", it) }
        }
        hostVer.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_host_ver", it) }
        pluginVer.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_ver", it) }
    }

    fun confirmLegacyPairing(loginWxid: String): Boolean {
        val ok = AccountPairing.confirmLegacyPairing(db, loginWxid)
        if (ok) {
            db.setMeta("plugin_login_wxid", loginWxid.trim())
            updateState { it.copy(pairedLoginWxid = loginWxid.trim(), accountMismatch = false) }
        }
        return ok
    }

    fun resetAllData() = dataLock.write {
        synchronized(memoryWorkLock) {
            contactsSync.clearAll()
            _directorySync.update { ContactsSyncState(revision = it.revision + 1) }
            memoryJobs.values.forEach { it.invalidated = true }
        }
        mediaCache.clearAll()
        updateState {
            it.copy(
                pairedLoginWxid = "",
                accountMismatch = false,
                lastMediaAt = 0L,
                lastMediaPath = "",
                lastMediaBytes = 0,
                lastMediaOk = false,
            )
        }
        log("WARN", "全部记忆/人格数据已清空")
    }
}

internal fun removeDanglingMediaPointers(store: AgentStore, mediaCache: MediaCache) {
    for (key in store.metaKeysWithPrefix(KvRetention.MEDIA_LAST_PREFIX)) {
        val pointer = CachedMedia.fromJson(store.meta(key))
        if (mediaCache.readableFile(pointer?.path) == null) store.deleteMeta(key)
    }
}
