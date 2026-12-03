package com.wechatai.app.core.agent

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.llm.AsrClient
import com.wechatai.app.core.llm.LlmClient
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmException
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.LlmResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.media.DetailedImageDescriber
import com.wechatai.app.core.media.ImageDescriber
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.VisionDescCache
import com.wechatai.app.core.media.VisionDescResult
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.memory.MemoryRetrieval
import com.wechatai.app.core.model.AgentReply
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.ReplyMedia
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolTrace
import com.wechatai.app.core.model.normalizeTimestampMs
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.core.tools.MemorySaveTool
import com.wechatai.app.core.tools.ToolContext
import com.wechatai.app.core.tools.ToolRegistry
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.UUID

fun interface Clock {
    fun now(): Long

    companion object {
        val SYSTEM: Clock = Clock { System.currentTimeMillis() }
    }
}

/** C4.3：一次视觉查询的结果分类，供 AppContainer 汇总到 /v1/debug/state.vision（hit=缓存命中未调 API） */
data class VisionOutcome(
    val kind: String,
    val latencyMs: Long = 0L,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val descChars: Int = 0,
) {
    companion object {
        const val KIND_HIT = "hit"
        const val KIND_MISS = "miss"
        const val KIND_FAIL = "fail"
    }
}

/** C4.4：历史媒体重识别的单条结果 */
data class MediaReanalysisItem(
    val msgId: Long,
    val msgType: String,
    val outcome: String,
    val path: String = "",
) {
    companion object {
        /** 命中 C4.1 缓存，未调用视觉 API */
        const val OUTCOME_HIT = "hit"
        /** 调用视觉 API 并写入/覆盖缓存 */
        const val OUTCOME_API = "api"
        /** 视觉识别失败（不写缓存） */
        const val OUTCOME_FAIL = "fail"
        /** 媒体文件已被 trim/系统清理，跳过 */
        const val OUTCOME_MISSING = "missing"
    }
}

/** C4.4：历史媒体重识别汇总（debug 路由返回，只刷新描述缓存、不触发回复） */
data class MediaReanalysisReport(
    val scanned: Int = 0,
    val processed: Int = 0,
    val cachedHits: Int = 0,
    val apiCalls: Int = 0,
    val failures: Int = 0,
    val missing: Int = 0,
    val items: List<MediaReanalysisItem> = emptyList(),
)

/** 语音 ASR 转写器接口（2026-11-29）：读 mp3 文件 → 返回转写文本；实现见 AppContainer 注入 AsrClient 适配。maxSeconds 为 ASR 配置的单条语音上限（供解码 PCM 预算）。 */
fun interface AsrTranscriber {
    fun transcribe(mp3Path: String, provider: com.wechatai.app.core.config.ProviderConfig, maxSeconds: Int): String?
}

class AgentEngine(
    private val store: AgentStore,
    private val clock: Clock = Clock.SYSTEM,
    private val transport: LlmTransport = UrlConnectionTransport(),
    /** 视觉模型描述器（未配置/为空时图片消息走 Phase A 占位提示词） */
    private val visionDescriber: ImageDescriber? = null,
    /** 运行日志回调（由 AppContainer 注入，写 App 运行日志） */
    private val logger: ((String) -> Unit)? = null,
    /** Phase C3：该会话最近一次成功缓存的媒体提供者（未注入时禁用主动重发） */
    private val lastMediaProvider: ((String) -> CachedMedia?)? = null,
    /** C4.1：视觉描述缓存（未注入时禁用缓存，行为与 Phase B/C1 完全一致） */
    private val visionCache: VisionDescCache? = null,
    /** C4.3：视觉调用统计回调（命中/API 调用/失败、耗时与 token 用量；未注入时忽略） */
    private val visionStats: ((VisionOutcome) -> Unit)? = null,
    /** 语音 ASR 转写器（未注入/未配置时语音消息走占位提示词） */
    private val asrTranscriber: AsrTranscriber? = null,
    private val mediaCache: MediaCache? = null,
) {
    private val toolRegistry = ToolRegistry(store)
    val consolidator: Consolidator = Consolidator(store, clock, transport)

    private var warmClient: LlmClient? = null
    private var warmKey: String = ""

    /**
     * P1-4b：上次清理 seen_event_* 的时间（内存字段节流）。
     * 初值 0 → 每个进程的第一条事件会清理一次（每次冷启动最多一次全表扫），之后最多 24h 一次。
     */
    private var lastSeenEventPruneAt: Long = 0L

    fun handleEvent(event: ChatEvent, settings: AppSettings): AgentReply {
        val now = clock.now()
        val requestId = "req-" + now + "-" + UUID.randomUUID().toString().take(8)
        if (settings.paused || !settings.agent.autoReplyEnabled) {
            return AgentReply(requestId, "skip", reason = "paused", provider = settings.provider.name, model = settings.provider.model)
        }
        if (!settings.provider.isConfigured()) {
            return AgentReply(
                requestId, "error", code = "llm_not_configured",
                message = "请先在 App 中配置大模型 API Key 与模型", provider = settings.provider.name, model = settings.provider.model
            )
        }
        val dedupeKey = "seen_event_" + event.eventId
        if (event.eventId.isNotBlank() && store.meta(dedupeKey) != null) {
            return AgentReply(requestId, "skip", reason = "duplicate", provider = settings.provider.name, model = settings.provider.model)
        }
        if (event.eventId.isNotBlank()) store.setMeta(dedupeKey, now.toString())
        store.setMeta("last_event_at", now.toString())
        // P1-4b：写去重键处顺带清理过期条目（7 天 TTL；24h 节流；失败不影响主链路）
        maybePruneSeenEvents(now)

        val contactId = event.talker
        val displayName = resolveDisplayName(event)
        val persona = store.getPersona()
        val agentName = settings.agent.agentName.ifBlank { persona.name }
        var attitude = store.getAttitude(contactId)
        if (attitude == null) {
            attitude = PersonaEngine.initialAttitude(contactId, displayName, now)
            store.saveAttitude(attitude)
        } else if (displayName.isNotBlank() && attitude.displayName != displayName) {
            attitude = attitude.copy(displayName = displayName)
            store.saveAttitude(attitude)
        }
        val summary = store.getSummary(contactId)

        val mediaFile = mediaCache?.readableFile(event.mediaPath)
        // L0：写入当前入站消息
        store.appendMessages(
            listOf(
                StoredMessage(
                    msgId = event.msgId,
                    talker = event.talker,
                    sender = event.sender,
                    senderName = event.senderName,
                    isSelf = false,
                    text = event.text,
                    createTime = if (event.createTime > 0) event.createTime else now,
                    eventId = event.eventId,
                    // C4.2（DB v2）：媒体元信息落库，供 C4.4 历史媒体重识别（不含图片字节）
                    msgType = event.msgType,
                    mediaPath = mediaFile?.path,
                    mediaMd5 = event.imageMd5,
                )
            )
        )

        val history = mergeHistory(store.recentMessages(event.talker, settings.agent.maxHistoryMessages), event.history, settings.agent.maxHistoryMessages, event)
        val memQuery = (event.text + " " + history.takeLast(3).joinToString(" ") { it.text }).take(600)
        val memories = MemoryRetrieval.retrieve(store, contactId, memQuery, settings.agent.memoryTopK, now)
        val toolDocs = toolRegistry.toolDocs(settings.tools, false)
        val imageDescription = resolveImageDescription(event, settings, mediaFile)
        val voiceTranscript = resolveVoiceTranscript(event, settings, mediaFile)
        // Phase C3：本会话最近一张已缓存媒体（仅在模型明确要求重发时使用）
        val lastMedia = lastMediaProvider?.invoke(event.talker)
        val systemPrompt = PromptBuilder.buildSystem(
            config = settings.agent,
            agentName = agentName,
            persona = persona,
            attitude = attitude,
            summary = summary,
            memories = memories,
            toolDocs = toolDocs,
            now = now,
            ctx = PromptContext(
                contactName = displayName,
                isGroup = event.isGroup,
                groupName = event.groupName,
                memberCount = event.memberCount,
                loginWxid = event.loginWxid,
                msgType = event.msgType,
                mediaPath = mediaFile?.path,
                imageDescription = imageDescription,
                voiceTranscript = voiceTranscript,
                hasCachedMedia = lastMedia != null,
            ),
            maxToolRounds = settings.agent.maxToolRounds,
        )

        val messages = ArrayList<LlmMessage>()
        for (h in history) {
            val content = if (event.isGroup && !h.isSelf) h.senderName.ifBlank { h.sender } + "：" + h.text else h.text
            messages.add(LlmMessage(if (h.isSelf) LlmMessage.ASSISTANT else LlmMessage.USER, content))
        }
        // 当前消息文本附带视觉识别结果，避免主模型把历史里的 [图片] 占位误当成「图没加载出来」
        val currentText = when {
            !imageDescription.isNullOrBlank() -> event.text + "（图片内容：" + imageDescription.trim().take(800) + "）"
            !voiceTranscript.isNullOrBlank() -> event.text + "（语音内容：" + voiceTranscript.trim().take(800) + "）"
            else -> event.text
        }
        val currentLabel = if (event.isGroup) displayName + "：" + currentText else currentText
        messages.add(LlmMessage(LlmMessage.USER, currentLabel))

        val client = clientFor(settings)
        val traces = ArrayList<ToolTrace>()
        var finalText = ""
        var pendingResend = false
        var lastErr: LlmException? = null
        var latency = 0L
        try {
            var rounds = 0
            while (true) {
                val resp = client.chat(LlmRequest(messages.toList(), systemPrompt, settings.provider.temperature, settings.provider.maxTokens, settings.provider.thinkingParam, settings.provider.reasoningEffort))
                latency += resp.latencyMs
                when (val parsed = ToolProtocol.parse(resp.text)) {
                    is ParsedOutput.Reply -> {
                        finalText = parsed.text
                        pendingResend = parsed.resendLastMedia
                        break
                    }
                    is ParsedOutput.Raw -> {
                        finalText = parsed.text
                        break
                    }
                    is ParsedOutput.ToolCall -> {
                        if (rounds >= settings.agent.maxToolRounds) {
                            messages.add(LlmMessage(LlmMessage.ASSISTANT, resp.text))
                            messages.add(
                                LlmMessage(
                                    LlmMessage.USER,
                                    "已达到工具调用上限，请不要再调用工具，直接输出最终 reply JSON。"
                                )
                            )
                            val last = client.chat(LlmRequest(messages.toList(), systemPrompt, settings.provider.temperature, settings.provider.maxTokens, settings.provider.thinkingParam, settings.provider.reasoningEffort))
                            latency += last.latencyMs
                            finalText = when (val lp = ToolProtocol.parse(last.text)) {
                                is ParsedOutput.Reply -> {
                                    pendingResend = lp.resendLastMedia
                                    lp.text
                                }
                                is ParsedOutput.Raw -> lp.text
                                is ParsedOutput.ToolCall -> ""
                            }
                            break
                        }
                        val ctx = ToolContext(
                            requestId = requestId,
                            talker = event.talker,
                            contactId = contactId,
                            isGroup = event.isGroup,
                            now = now,
                            search = settings.search,
                            transport = transport,
                            store = store,
                            // P2-4：会话级记忆写入开关（全局 off 时 isAllowed 已为 false）
                            memoryWriteAllowed = memoryWritingAllowed(event.talker, settings),
                        )
                        val result = toolRegistry.execute(parsed.tool, parsed.args, settings.tools, ctx)
                        traces.add(ToolTrace(parsed.tool, result.ok, parsed.args.toString(), result.summary))
                        messages.add(LlmMessage(LlmMessage.ASSISTANT, resp.text))
                        messages.add(LlmMessage(LlmMessage.USER, "[tool_result:" + parsed.tool + "]\n" + result.output))
                        rounds++
                    }
                }
            }
        } catch (e: LlmException) {
            lastErr = e
        } catch (e: Exception) {
            lastErr = LlmException("internal_error", e.message ?: "未知错误", 0, e)
        }
        if (lastErr != null) {
            return AgentReply(
                requestId = requestId,
                action = "error",
                code = lastErr.code,
                message = lastErr.message,
                provider = settings.provider.name,
                model = settings.provider.model,
                latencyMs = latency,
                toolCalls = traces,
            )
        }
        val parts = ReplySanitizer.sanitize(finalText, settings.agent.maxReplyChars, settings.agent.maxReplyParts)
        if (parts.isEmpty()) {
            return AgentReply(
                requestId, "error", code = "empty_reply", message = "模型返回了空回复",
                provider = settings.provider.name, model = settings.provider.model, latencyMs = latency, toolCalls = traces
            )
        }
        for ((idx, part) in parts.withIndex()) {
            store.appendMessages(
                listOf(
                    StoredMessage(
                        talker = event.talker,
                        sender = event.loginWxid ?: "self",
                        senderName = agentName,
                        isSelf = true,
                        text = part,
                        createTime = now + idx * 800L,
                        eventId = event.eventId,
                    )
                )
            )
        }
        bumpReplyStats(now)
        val delayMs = (260L + parts.joinToString("").length * 14L + Random().nextInt(400)).coerceAtMost(2600L)
        // Phase C3：优先模型标记；模型未输出标记但用户明确要求重发时，兜底附加最近媒体（保证「说了就发」）
        val autoResend = !pendingResend && lastMedia != null && wantsResendMedia(event.text)
        if (autoResend) logger?.invoke("命中重发意图（模型未加标记，兜底附加媒体）")
        val media = if (pendingResend || autoResend) buildResendMedia(lastMedia) else emptyList()
        return AgentReply(
            requestId = requestId,
            action = "reply",
            parts = parts,
            delayMs = delayMs,
            provider = settings.provider.name,
            model = settings.provider.model,
            latencyMs = latency,
            media = media,
            toolCalls = traces,
        )
    }

    /**
     * P2-4：该会话当前是否允许写入记忆（`memory_save` 工具与自动巩固共用同一判定）。
     *
     * 全局：`settings.tools.isAllowed("memory_save")`（默认 off）；
     * 会话级：`kv` 的 `memory_policy_<talker>` 可显式关闭或显式开启（见 MemoryPolicy）。
     */
    fun memoryWritingAllowed(talker: String, settings: AppSettings): Boolean {
        val raw = try {
            store.meta(MemoryPolicy.keyFor(talker))
        } catch (e: Exception) {
            null
        }
        return MemoryPolicy.writingAllowed(settings.tools.isAllowed(MemorySaveTool.NAME), raw)
    }

    /** Phase C3：用户文本是否明确要求重发最近媒体（模型未输出 JSON 标记时的兜底判断） */
    private fun wantsResendMedia(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val keywords = listOf("再发", "重发", "复读", "再来一次", "再来一张")
        return keywords.any { t.contains(it) }
    }

    /**
     * Phase C3：把最近缓存媒体编码为 reply.media。
     * 文件不存在/为空/超过上限/读取异常都返回空列表并记日志（不影响正常回复）。
     */
    private fun buildResendMedia(m: CachedMedia?): List<ReplyMedia> {
        if (m == null) {
            logger?.invoke("重发媒体失败或缺失（忽略）")
            return emptyList()
        }
        return try {
            val file = mediaCache?.readableFile(m.path)
            if (file == null || file.length() <= 0L || file.length() > MAX_RESEND_BYTES) {
                logger?.invoke("重发媒体失败或缺失（忽略）")
                return emptyList()
            }
            val bytes = file.readBytes()
            val media = ReplyMedia(
                kind = m.kind,
                mime = mimeOfPath(file.path),
                md5 = m.md5,
                b64 = Base64.getEncoder().encodeToString(bytes),
            )
            logger?.invoke("已附加重发媒体: " + m.kind + " " + bytes.size + "B")
            listOf(media)
        } catch (e: Exception) {
            logger?.invoke("重发媒体失败或缺失（忽略）")
            emptyList()
        }
    }

    /** 重发媒体 MIME 按扩展名推断（缓存扩展名来自字节魔数嗅探，可信） */
    private fun mimeOfPath(path: String): String {
        val lower = path.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".webp") -> "image/webp"
            else -> "image/jpeg"
        }
    }

    /** 模拟器入口：直接以某个联系人身份说话 */
    fun respondToText(
        talker: String,
        senderName: String,
        text: String,
        isGroup: Boolean,
        settings: AppSettings,
    ): AgentReply {
        val now = clock.now()
        val event = ChatEvent(
            eventId = "sim-" + now + "-" + UUID.randomUUID().toString().take(6),
            msgId = now,
            talker = talker,
            sender = talker,
            senderName = senderName,
            isGroup = isGroup,
            isAtMe = true,
            text = text,
            createTime = now,
        )
        return handleEvent(event, settings)
    }

    fun buildDebugPrompt(event: ChatEvent, settings: AppSettings): String {
        val persona = store.getPersona()
        val attitude = store.getAttitude(event.talker)
        val summary = store.getSummary(event.talker)
        val memories = MemoryRetrieval.retrieve(store, event.talker, event.text, settings.agent.memoryTopK, clock.now())
        return PromptBuilder.buildSystem(
            settings.agent,
            settings.agent.agentName.ifBlank { persona.name },
            persona,
            attitude,
            summary,
            memories,
            toolRegistry.toolDocs(settings.tools, false),
            clock.now(),
            PromptContext(
                event.senderName, event.isGroup, event.groupName, event.memberCount, event.loginWxid,
                event.msgType, event.mediaPath,
                hasCachedMedia = lastMediaProvider?.invoke(event.talker) != null,
            ),
            settings.agent.maxToolRounds,
        )
    }

    /**
     * C4.4：对历史图片/表情消息按需重跑视觉链路（只刷新 C4.1 描述缓存，不触发主模型回复）。
     *
     * - 只处理 DB 中 msg_type=image|emoji 且 media_path 非空的消息（C4.2 落库）；
     * - force=false 时优先命中 C4.1 缓存（不调用视觉 API）；force=true 时强制重新识别并覆盖缓存；
     * - 媒体文件已被 trim/系统清理的消息计入 missing，不报错；
     * - 视觉未配置时每一条都会失败（调用方应先检查 vision.isConfigured）。
     */
    fun reanalyzeMedia(
        talker: String?,
        limit: Int,
        settings: AppSettings,
        force: Boolean = false,
    ): MediaReanalysisReport {
        val msgs = store.messagesWithMedia(talker, limit)
        val items = ArrayList<MediaReanalysisItem>()
        var processed = 0
        var hits = 0
        var api = 0
        var failures = 0
        var missing = 0
        for (m in msgs) {
            val file = mediaCache?.readableFile(m.mediaPath)
            if (file == null) {
                missing++
                items.add(MediaReanalysisItem(m.msgId, m.msgType, MediaReanalysisItem.OUTCOME_MISSING, m.mediaPath.orEmpty()))
                continue
            }
            val isEmoji = m.msgType == ChatEvent.MSG_TYPE_EMOJI
            val ev = ChatEvent(
                eventId = "reanalyze-" + m.msgId + "-" + System.nanoTime(),
                msgId = m.msgId,
                talker = m.talker,
                sender = m.sender,
                senderName = m.senderName,
                text = if (isEmoji) "[表情包]" else "[图片]",
                createTime = m.createTime,
                msgType = if (isEmoji) ChatEvent.MSG_TYPE_EMOJI else ChatEvent.MSG_TYPE_IMAGE,
                mediaPath = file.path,
                imageMd5 = m.mediaMd5,
            )
            val key = visionCacheKey(ev, file)
            val hitBefore = !force && key != null && visionCache != null && try {
                visionCache.get(key, settings.vision.provider) != null
            } catch (e: Exception) {
                false
            }
            val desc = resolveImageDescription(ev, settings, file, ignoreCache = force)
            processed++
            val outcome = when {
                desc == null -> {
                    failures++
                    MediaReanalysisItem.OUTCOME_FAIL
                }
                hitBefore -> {
                    hits++
                    MediaReanalysisItem.OUTCOME_HIT
                }
                else -> {
                    api++
                    MediaReanalysisItem.OUTCOME_API
                }
            }
            items.add(MediaReanalysisItem(m.msgId, m.msgType, outcome, file.path))
        }
        return MediaReanalysisReport(
            scanned = msgs.size,
            processed = processed,
            cachedHits = hits,
            apiCalls = api,
            failures = failures,
            missing = missing,
            items = items,
        )
    }

    /**
     * 图片/表情包消息 + 视觉模型已配置 + 本地媒体文件存在时，生成描述：
     * - C4.1：先查本地描述缓存（image_md5 优先，缺失时用文件内容 SHA-256），命中则跳过视觉 API；
     * - C4.3：命中/API 成功/失败都会回调统计（耗时与 token 用量）；
     * - 失败不写缓存；任何失败（未配置/无路径/识别失败/异常）返回 null（回落占位）。
     * @param ignoreCache C4.4：true 时跳过缓存查询、强制重新识别（成功后仍会覆盖缓存）
     */
    /** 语音 ASR（2026-11-29）：voice 事件 → 落盘 mp3 → ASR 转写；未配置/失败/超时长返回 null（占位两段式） */
    private fun resolveVoiceTranscript(event: ChatEvent, settings: AppSettings, file: File?): String? {
        if (event.msgType != ChatEvent.MSG_TYPE_VOICE) return null
        if (!settings.asr.isConfigured()) return null
        val transcriber = asrTranscriber ?: return null
        if (file == null) return null
        val maxSec = settings.asr.maxSeconds.coerceIn(1, 600)
        if (event.voiceMs > maxSec * 1000L) {
            logger?.invoke("语音超长跳过转写（回落占位）: " + event.voiceMs + "ms > " + maxSec + "s")
            return null
        }
        val t0 = System.currentTimeMillis()
        val transcript = try {
            transcriber.transcribe(file.path, settings.asr.provider, maxSec)
        } catch (t: Throwable) {
            null
        }
        return if (!transcript.isNullOrBlank()) {
            logger?.invoke("语音转写成功(" + (System.currentTimeMillis() - t0) + "ms): " + transcript.take(80))
            transcript
        } else {
            logger?.invoke("语音转写失败（回落占位）")
            null
        }
    }

    private fun resolveImageDescription(
        event: ChatEvent,
        settings: AppSettings,
        file: File?,
        ignoreCache: Boolean = false,
    ): String? {
        if (event.msgType != ChatEvent.MSG_TYPE_IMAGE && event.msgType != ChatEvent.MSG_TYPE_EMOJI) return null
        if (!settings.vision.isConfigured() || file == null) return null
        val path = file.path
        val describer = visionDescriber ?: return null
        val provider = settings.vision.provider
        val cacheKey = visionCacheKey(event, file)

        // C4.1：命中缓存直接复用描述（不调用视觉 API，省钱、降延迟；C4.4 force 时跳过）
        if (!ignoreCache && visionCache != null && cacheKey != null) {
            val cached = try {
                visionCache.get(cacheKey, provider)
            } catch (e: Exception) {
                null
            }
            if (cached != null) {
                logger?.invoke("视觉描述缓存命中: " + cached.desc.take(100))
                notifyVision(
                    VisionOutcome(
                        kind = VisionOutcome.KIND_HIT,
                        latencyMs = cached.latencyMs,
                        promptTokens = cached.promptTokens,
                        completionTokens = cached.completionTokens,
                        descChars = cached.desc.length,
                    )
                )
                return cached.desc
            }
        }

        val startedAt = System.currentTimeMillis()
        val result: VisionDescResult? = try {
            if (describer is DetailedImageDescriber) {
                describer.describeDetailed(path, settings.vision)
            } else {
                // 旧式 ImageDescriber（含测试 lambda）：引擎自行计时，用量记 0
                describer.describe(path, settings.vision)?.takeIf { it.isNotBlank() }?.let {
                    VisionDescResult(it, System.currentTimeMillis() - startedAt)
                }
            }
        } catch (e: Exception) {
            logger?.invoke("视觉识别异常: " + (e.message ?: "unknown"))
            null
        }
        val elapsed = System.currentTimeMillis() - startedAt
        if (result == null || result.description.isBlank()) {
            logger?.invoke("视觉识别失败（回落占位）")
            notifyVision(VisionOutcome(kind = VisionOutcome.KIND_FAIL, latencyMs = elapsed))
            return null
        }
        val latency = if (result.latencyMs > 0L) result.latencyMs else elapsed
        logger?.invoke("视觉识别成功: " + result.description.take(100))
        notifyVision(
            VisionOutcome(
                kind = VisionOutcome.KIND_MISS,
                latencyMs = latency,
                promptTokens = result.promptTokens,
                completionTokens = result.completionTokens,
                descChars = result.description.length,
            )
        )
        // 只缓存成功且非空的描述（失败不缓存）
        if (visionCache != null && cacheKey != null) {
            try {
                visionCache.put(cacheKey, provider, result, clock.now())
            } catch (e: Exception) {
                // 缓存写失败不影响本次识别
            }
        }
        return result.description
    }

    /**
     * P1-4b：按 24h 节流清理过期的事件去重键（7 天前的 seen_event_*）。
     * kv 表的 value 是 13 位毫秒时间戳字符串，等宽比较成立；清理异常静默（不影响回复）。
     */
    private fun maybePruneSeenEvents(now: Long) {
        if (now - lastSeenEventPruneAt < KvRetention.SEEN_EVENT_PRUNE_INTERVAL_MS) return
        lastSeenEventPruneAt = now
        try {
            val removed = store.pruneSeenEvents(KvRetention.seenEventCutoff(now))
            if (removed > 0) logger?.invoke("已清理过期事件去重键: " + removed + " 条")
        } catch (e: Exception) {
            // 清理失败不影响主流程
        }
    }

    /** C4.3：通知统计回调；回调自身异常不影响主流程 */
    private fun notifyVision(outcome: VisionOutcome) {
        try {
            visionStats?.invoke(outcome)
        } catch (e: Exception) {
            // 统计失败不影响回复
        }
    }

    /**
     * C4.1 缓存 key：优先插件上报的 image_md5（表情包为资源 md5，跨消息稳定）；
     * 缺失时退化为本地媒体文件内容的 SHA-256 前 32 hex（内容寻址）；都不可得返回 null（不缓存）。
     */
    private fun visionCacheKey(event: ChatEvent, file: File): String? {
        val md5 = event.imageMd5?.trim()?.lowercase(Locale.ROOT)
        if (!md5.isNullOrEmpty() && md5.length in 8..64) return md5
        return try {
            if (!file.isFile || file.length() <= 0L || file.length() > MAX_VISION_HASH_BYTES) return null
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n > 0) digest.update(buf, 0, n)
                }
            }
            val sb = StringBuilder(32)
            for (b in digest.digest()) {
                sb.append(HEX_CHARS[(b.toInt() shr 4) and 0x0F]).append(HEX_CHARS[b.toInt() and 0x0F])
                if (sb.length >= 32) break
            }
            sb.toString()
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        val HEX_CHARS = "0123456789abcdef".toCharArray()
    }

    private fun clientFor(settings: AppSettings): LlmClient {
        val key = settings.provider.type + "|" + settings.provider.baseUrl + "|" + settings.provider.model + "|" + settings.provider.apiKey
        val cached = warmClient
        if (cached != null && key == warmKey) return cached
        val client = LlmClientFactory.create(settings.provider, transport)
        warmClient = client
        warmKey = key
        return client
    }

    private fun resolveDisplayName(event: ChatEvent): String {
        if (event.senderName.isNotBlank()) return event.senderName
        return if (event.isGroup) event.groupName ?: event.sender else event.sender.ifBlank { event.talker }
    }

    private fun mergeHistory(
        stored: List<StoredMessage>,
        pluginHistory: List<HistoryItem>,
        limit: Int,
        event: ChatEvent,
    ): List<StoredMessage> {
        /**
         * 当前消息在这里必须被排除：它已由调用方单独追加为最后一条 user 消息。
         * 若同时留在 history 里，模型会看到同一句话出现两次（现象：用户只说了一句，
         * 模型却说「你发了两声」）。两个来源都要过滤：
         *  - stored：入站消息在读取 history 之前已落库，因此一定包含当前这条；
         *  - pluginHistory：插件按 msgId 排除当前消息，但部分消息 getMsgId() 可能为 0 而漏排。
         * 判断依据优先 msgId（可靠），退化到「相同文本 + 时间相近（<2s）」。
         */
        fun isCurrentMessage(msgId: Long, text: String, createTime: Long): Boolean {
            if (event.msgId > 0L && msgId > 0L && msgId == event.msgId) return true
            if (text != event.text) return false
            val evTime = event.createTime
            if (evTime <= 0L || createTime <= 0L) return false
            return Math.abs(createTime - evTime) < 2000L
        }

        val out = ArrayList<StoredMessage>()
        for (s in stored) {
            if (!s.isSelf && isCurrentMessage(s.msgId, s.text, normalizeTimestampMs(s.createTime))) continue
            out.add(s)
        }
        for (h in pluginHistory) {
            if (!h.isSelf && isCurrentMessage(0L, h.text, normalizeTimestampMs(h.createTime))) continue
            val exists = out.any {
                it.text == h.text &&
                    Math.abs(normalizeTimestampMs(it.createTime) - normalizeTimestampMs(h.createTime)) < 2000
            }
            if (!exists) {
                out.add(
                    StoredMessage(
                        talker = event.talker,
                        sender = h.sender,
                        senderName = h.senderName,
                        isSelf = h.isSelf,
                        text = h.text,
                        createTime = h.createTime,
                    )
                )
            }
        }
        return out.sortedBy { normalizeTimestampMs(it.createTime) }.takeLast(limit)
    }

    private fun bumpReplyStats(now: Long) {
        val day = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date(now))
        val key = "replies_" + day
        val cur = store.meta(key)?.toIntOrNull() ?: 0
        store.setMeta(key, (cur + 1).toString())
        val total = store.meta("replies_total")?.toIntOrNull() ?: 0
        store.setMeta("replies_total", (total + 1).toString())
    }
}

/** Phase C3：重发媒体单文件字节上限（base64 约 667K 字符，低于协议 700,000 上限） */
private const val MAX_RESEND_BYTES = 500_000L

/** C4.1：无 image_md5 时用文件内容哈希做缓存 key 的最大读取字节数（媒体缓存上限 1.2MB，留余量） */
private const val MAX_VISION_HASH_BYTES = 1_500_000L
