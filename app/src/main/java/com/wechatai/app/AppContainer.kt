package com.wechatai.app

import android.content.Context
import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.agent.Consolidator
import com.wechatai.app.core.agent.VisionOutcome
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.LocalHttpServer
import com.wechatai.app.core.bridge.RateLimiter
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.llm.ModelMetaClient
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.media.HttpMediaFetcher
import com.wechatai.app.core.media.ImageMediaResolver
import com.wechatai.app.core.media.LlmVisionDescriber
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.VisionDescCache
import com.wechatai.app.core.media.VisionDescStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.data.WeChatAiDb
import com.wechatai.app.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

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
class AppContainer(val context: Context) {
    val db = WeChatAiDb(context)
    val settings = SettingsRepository(context)
    val transport = UrlConnectionTransport()
    // 模型页改版：聚合模型元数据源（OpenRouter 公开目录，内存缓存；失败静默降级预置表）
    val modelMetaClient = ModelMetaClient(transport)
    // Phase B2：视觉模型（图片理解）；未配置时引擎自动回落 Phase A 占位提示词
    val visionDescriber = LlmVisionDescriber(transport)
    // C4.1：视觉描述缓存（复用 DB kv 表，不新增表；C4.2 起 DB 为 v2）
    // P1-4c：写入成功后按上限（KvRetention.VISION_DESC_MAX）裁剪，防止 kv 随图片数无限增长
    private val visionDescStore = object : VisionDescStore {
        override fun get(key: String): String? = try {
            db.meta(key)
        } catch (e: Exception) {
            null
        }

        override fun put(key: String, value: String) {
            try {
                db.setMeta(key, value)
                db.trimVisionDescs(KvRetention.VISION_DESC_MAX)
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
    val mediaCache = MediaCache(File(context.cacheDir, "media"))
    val engine = AgentEngine(
        store = db,
        mediaCache = mediaCache,
        clock = Clock.SYSTEM,
        transport = transport,
        visionDescriber = visionDescriber,
        logger = { msg -> log("INFO", msg) },
        // Phase C3：把本会话最近一张已缓存媒体交给引擎（用于 AI 明确要求时重发）
        lastMediaProvider = { talker -> lastMedia(talker) },
        // C4.1 描述缓存 + C4.3 调用统计
        visionCache = visionCache,
        visionStats = { outcome -> onVisionOutcome(outcome) },
        // 语音 ASR（2026-11-29）：AsrClient 适配（读落盘 mp3 → MediaCodec 解码转 WAV → 上传；
        // 实测 SiliconFlow 对 WA silkToMp3 产出的低采样率 mp3 服务端解码 500，WAV 正常）
        asrTranscriber = { mp3Path, provider, maxSeconds ->
            try {
                val wav = com.wechatai.app.core.media.VoiceWav.decodeMp3ToWav(File(mp3Path), maxSeconds)
                if (wav == null) {
                    log("WARN", "ASR wav 转换失败: " + mp3Path)
                    null
                } else {
                    log("INFO", "ASR wav 转换成功: " + wav.size + "B")
                    val r = asrClient(provider).transcribe(wav, fileName = "voice.wav", fileMime = "audio/wav")
                    if (r == null) log("WARN", "ASR 上传/解析失败: " + provider.baseUrl)
                    r?.text
                }
            } catch (t: Throwable) {
                log("WARN", "ASR 异常: " + t)
                null
            }
        },
    )
    val mediaResolver = ImageMediaResolver(mediaCache, HttpMediaFetcher())
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(EngineState())
    val state: StateFlow<EngineState> = _state.asStateFlow()

    private val logs = ArrayDeque<LogEntry>()
    private val logLock = Any()
    private val contactLocks = ConcurrentHashMap<String, Any>()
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
        _state.value = block(_state.value)
    }

    @Synchronized
    fun startBridge(): Boolean {
        if (http?.isRunning == true) return true
        val cfg = settings.current().bridge
        val server = LocalHttpServer(BridgeController(this))
        val ok = server.start(cfg.port)
        if (ok) {
            http = server
            _state.value = _state.value.copy(bridgeRunning = true, port = server.boundPort, lastError = null)
            log("INFO", "桥接服务已启动: 127.0.0.1:" + server.boundPort)
        } else {
            _state.value = _state.value.copy(bridgeRunning = false, lastError = "端口 " + cfg.port + " 启动失败")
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
        _state.value = _state.value.copy(bridgeRunning = false, port = 0)
        log("INFO", "桥接服务已停止")
    }

    fun bridgeRunning(): Boolean = http?.isRunning == true

    fun contactLock(talker: String): Any = contactLocks.getOrPut(talker) { Any() }

    /** 服务端限频：每分钟每会话最大次数（实现见 RateLimiter，便于并发/窗口单测） */
    fun allowRate(talker: String, maxPerMin: Int): Boolean =
        rateLimiter.allow(talker, maxPerMin, System.currentTimeMillis())

    fun handlePluginEvent(eventJson: JSONObject): JSONObject = BridgeController(this).handlePluginEvent(eventJson)

    /**
     * 解析事件里的媒体载荷（图片 base64 / 表情包 base64 或 http url）并写入私有缓存：
     * 成功返回本地绝对路径，失败返回 null（回落占位）。
     */
    fun resolveMedia(event: ChatEvent): String? {
        val stored = try {
            mediaResolver.resolve(event)
        } catch (e: Exception) {
            null
        }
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
                log("INFO", "表情包缓存成功: " + stored.path + " · " + stored.bytes + "B · " + stored.ext)
            } else {
                log("INFO", "图片缓存成功: " + stored.path + " · " + stored.bytes + "B · " + stored.ext)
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
        val b64 = event.voiceB64 ?: return null
        val bytes = try {
            java.util.Base64.getDecoder().decode(b64)
        } catch (t: Throwable) {
            null
        } ?: return null
        if (bytes.isEmpty() || bytes.size > MediaCache.MAX_BYTES) return null
        // MP3 魔数：帧同步 0xFF Ex（ff f3/fb/fa...）或 ID3 头
        val isMp3 = (bytes[0].toInt() and 0xFF) == 0xFF || (bytes[0].toInt() == 'I'.toInt() && bytes.size > 3 && bytes[1].toInt() == 'D'.toInt() && bytes[2].toInt() == '3'.toInt())
        if (!isMp3) return null
        return try {
            val stored = mediaCache.storeBytes(bytes, "voice_" + event.eventId) ?: return null
            log("INFO", "语音缓存成功: " + stored.path + " · " + stored.bytes + "B · " + stored.ext)
            stored.path
        } catch (e: Exception) {
            log("WARN", "语音缓存失败（回落占位）")
            null
        }
    }

    /** Phase C3：把最近一次成功缓存的媒体写入 DB kv（key = media_last_<talker>；失败忽略） */
    private fun rememberLastMedia(event: ChatEvent, stored: MediaCache.Stored) {
        try {
            val cached = CachedMedia(
                path = stored.path,
                kind = event.msgType,
                mime = event.imageMime ?: "image/jpeg",
                md5 = event.imageMd5 ?: File(stored.path).name,
                at = System.currentTimeMillis(),
            )
            db.setMeta("media_last_" + event.talker, cached.toJson().toString())
        } catch (e: Exception) {
            // 记录失败不影响主流程
        }
    }

    /** Phase C3：该会话最近一次成功缓存的媒体（无则 null） */
    fun lastMedia(talker: String): CachedMedia? = try {
        CachedMedia.fromJson(db.meta("media_last_" + talker))
    } catch (e: Exception) {
        null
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
                visionApiCalls = st.visionApiCalls + (if (outcome.kind == VisionOutcome.KIND_MISS) 1L else 0L),
                visionFailures = st.visionFailures + (if (outcome.kind == VisionOutcome.KIND_FAIL) 1L else 0L),
                visionLatencyMs = st.visionLatencyMs + (if (outcome.kind == VisionOutcome.KIND_MISS) outcome.latencyMs else 0L),
                visionPromptTokens = st.visionPromptTokens + (if (outcome.kind == VisionOutcome.KIND_MISS) outcome.promptTokens.toLong() else 0L),
                visionCompletionTokens = st.visionCompletionTokens + (if (outcome.kind == VisionOutcome.KIND_MISS) outcome.completionTokens.toLong() else 0L),
                lastVisionAt = now,
                lastVisionLatencyMs = outcome.latencyMs,
            )
        }
    }

    fun scheduleConsolidation(talker: String, displayName: String) {
        val cfg = settings.current()
        // P2-4（方案 B）：该会话关闭记忆写入时，连自动巩固也跳过——否则「我关了记忆，它还自己记」。
        // 对话本身不受影响（回复照常），只是不再产生 L1/L2 写入。

        // P2-4（方案 B）：该会话关闭记忆写入时，连自动巩固也跳过——否则「我关了记忆，它还自己记」。
        // 对话本身不受影响（回复照常），只是不再产生 L1/L2 写入。
        // P2-4（方案 B）：该会话关闭记忆写入时，连自动巩固也跳过——否则「我关了记忆，它还自己记」。
        // 对话本身不受影响（回复照常），只是不再产生 L1/L2 写入。
        // 注意：本守卫位于 Android 侧（AppContainer 依赖 Context），当前只有策略层单测覆盖（MemoryPolicyTest/
        // AgentEngineTest），没有容器级测试；改动此处必须同步确认 memoryWritingAllowed 的契约仍成立。
        if (!engine.memoryWritingAllowed(talker, cfg)) {
            log("INFO", "该会话记忆写入已关闭，跳过巩固: " + talker)
            return
        }
        if (!engine.consolidator.shouldConsolidate(talker, cfg.agent.consolidationEveryMessages)) return
        scope.launch {
            try {
                val report = engine.consolidator.consolidate(talker, displayName, settings.current())
                _state.value = _state.value.copy(
                    consolidations = _state.value.consolidations + 1,
                    reflections = _state.value.reflections + (if (report.reflected) 1 else 0),
                )
                log("INFO", "记忆巩固完成: 摘要=" + report.summarized + " 新记忆=" + report.memoriesAdded + " 态度=" + report.attitudeUpdated + " 反思=" + report.reflected)
            } catch (e: Exception) {
                log("WARN", "记忆巩固失败: " + e.message)
            }
        }
    }

    fun scheduleReflectionIfDue() {
        val cfg = settings.current()
        if (!engine.consolidator.shouldReflect(cfg)) return
        scope.launch {
            try {
                val ok = engine.consolidator.reflect(cfg)
                if (ok) {
                    _state.value = _state.value.copy(reflections = _state.value.reflections + 1)
                    log("INFO", "人格反思完成，人格版本已更新")
                }
            } catch (e: Exception) {
                log("WARN", "人格反思失败: " + e.message)
            }
        }
    }

    fun tick() {
        scheduleReflectionIfDue()
    }

    fun markPluginSeen(loginWxid: String, hostVer: String, pluginVer: String) {
        _state.value = _state.value.copy(
            pluginLastSeenAt = System.currentTimeMillis(),
            pluginLoginWxid = loginWxid,
            pluginHostVer = hostVer,
            pluginVer = pluginVer,
        )
        loginWxid.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_login_wxid", it) }
        hostVer.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_host_ver", it) }
        pluginVer.takeIf { it.isNotBlank() }?.let { db.setMeta("plugin_ver", it) }
    }

    fun resetAllData() {
        db.clearAll()
        log("WARN", "全部记忆/人格数据已清空")
    }
}
