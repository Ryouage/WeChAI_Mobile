package com.wechatai.app.core.agent

import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.bridge.EventGate
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.llm.ReplyTiming
import com.wechatai.app.core.llm.AsrClient
import com.wechatai.app.core.llm.LlmClient
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmException
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.RequestBudget
import com.wechatai.app.core.llm.isRetryableTransientHttp
import java.net.SocketTimeoutException
import com.wechatai.app.core.llm.LlmResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.media.CachedMedia
import com.wechatai.app.core.media.DetailedImageDescriber
import com.wechatai.app.core.media.ImageDescriber
import com.wechatai.app.core.media.MediaCache
import com.wechatai.app.core.media.VisionDescCache
import com.wechatai.app.core.media.VisionDescResult
import com.wechatai.app.core.media.VisionAttempt
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.memory.MemoryRetrieval
import com.wechatai.app.core.memory.MemorySubject
import com.wechatai.app.core.model.AgentReply
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.ReplyMedia
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolTrace
import com.wechatai.app.core.model.validMessageTimestamp
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.core.tools.MemorySaveTool
import com.wechatai.app.core.tools.NoteAddTool
import com.wechatai.app.core.tools.ToolContext
import com.wechatai.app.core.tools.ToolRegistry
import com.wechatai.app.core.tools.WebSearchTool
import java.io.File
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
    val apiAttempted: Boolean = kind == KIND_MISS,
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
    val timedOut: Boolean = false,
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
    private val allowVisionUpload: (com.wechatai.app.core.config.VisionConfig) -> Boolean = { true },
    private val liveSettings: (() -> AppSettings)? = null,
    private val withCurrentMedia: (StoredMessage, () -> Unit) -> Unit = { _, work -> work() },
    private val pruneDanglingMediaPointers: (() -> Unit)? = null,
    private val writeGuard: ((talker: String, toolName: String, write: () -> Unit) -> Boolean)? = null,
    private val retryBackoffMs: Long = DEFAULT_RETRY_BACKOFF_MS,
    private val retrySleep: (Long) -> Unit = { Thread.sleep(it) },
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

    fun handleEvent(event: ChatEvent, settings: AppSettings, canReply: () -> Boolean = { true }): AgentReply {
        return handleEvent(event, settings, ReplyTiming(), canReply)
    }

    internal fun handleEvent(
        event: ChatEvent,
        settings: AppSettings,
        timing: ReplyTiming,
        canReply: () -> Boolean = { true },
    ): AgentReply {
        if (event.isGroup != event.talker.endsWith("@chatroom")) {
            return AgentReply(timing.requestId, "skip", reason = "invalid_conversation")
        }
        val preparation = timing.start()
        val now = clock.now()
        val requestId = timing.requestId
        val pairingStatus = AccountPairing.checkAndBind(store, event.loginWxid, event.loginGeneration)
        if (pairingStatus != AccountPairing.Status.PAIRED_MATCH) {
            return AgentReply(
                requestId,
                "skip",
                reason = AccountPairing.skipReason(pairingStatus),
                provider = settings.provider.name,
                model = settings.provider.model,
            )
        }
        if (settings.paused || !settings.agent.autoReplyEnabled || !canReply()) {
            return AgentReply(requestId, "skip", reason = "paused", provider = settings.provider.name, model = settings.provider.model)
        }
        if (!settings.provider.isConfigured()) {
            return AgentReply(
                requestId, "error", code = "llm_not_configured",
                message = "请先在 App 中配置大模型 API Key 与模型", provider = settings.provider.name, model = settings.provider.model
            )
        }
        val dedupeKey = EventGate.dedupeKey(event)
        if (event.eventId.isNotBlank() && (EventGate.isDuplicate(store, event) || !store.setMetaIfAbsent(dedupeKey, now.toString()))) {
            return AgentReply(requestId, "skip", reason = "duplicate", provider = settings.provider.name, model = settings.provider.model)
        }
        store.setMeta("last_event_at", now.toString())
        // P1-4b：写去重键处顺带清理过期条目（7 天 TTL；24h 节流；失败不影响主链路）
        maybePruneSeenEvents(now)

        val contactId = event.talker
        val login = event.loginWxid?.trim().orEmpty()
        val lookupId = if (event.isGroup) event.personId.orEmpty() else event.talker
        val directoryContact = if (login.isNotBlank() && lookupId.isNotBlank()) {
            store.findContact(login, lookupId)
        } else null
        val displayName = resolveDisplayName(event, directoryContact)
        val persona = store.getPersona()
        val agentName = settings.agent.agentName.ifBlank { persona.name }
        val previousAttitude = if (event.isGroup) null else store.getAttitude(event.talker)
        val contactAliases = resolvePrivateAliases(event, displayName, previousAttitude, directoryContact)
        val attitude = relationshipFor(event, settings, now, persist = true)
        val summary = store.getSummary(contactId)
        val (contactBio, groupBio) = resolveBios(event)

        val mediaFile = mediaCache?.readableFile(event.mediaPath)
        val rowEventId = event.eventId.ifBlank { requestId }
        val eventTime = validMessageTimestamp(event.createTime, now).takeIf { it > 0 } ?: now
        // L0：写入当前入站消息（群聊使用剥离私聊备注的安全显示名）
        val safeInboundSenderName = if (event.isGroup) displayName else event.senderName
        timing.measure("app_persist_inbound") {
            store.appendMessages(
                listOf(
                    StoredMessage(
                        msgId = event.msgId,
                        talker = event.talker,
                        sender = event.sender,
                        senderName = safeInboundSenderName,
                        isSelf = false,
                        text = event.text,
                        createTime = eventTime,
                        eventId = rowEventId,
                        // C4.2（DB v2）：媒体元信息落库，供 C4.4 历史媒体重识别（不含图片字节）
                        msgType = event.msgType,
                        mediaPath = mediaFile?.path,
                        mediaMd5 = event.imageMd5,
                    )
                )
            )
        }

        val historyLimit = settings.agent.maxHistoryMessages.coerceIn(0, 120)
        val storedHistory = store.recentMessages(event.talker, historyLimit + 1)
        val history = mergeHistory(storedHistory, event.history, historyLimit, event, rowEventId, now, login)
        val memQuery = (event.text + " " + history.takeLast(3).joinToString(" ") { it.text }).take(600)
        val memories = MemoryRetrieval.retrieve(store, contactId, memQuery, settings.agent.memoryTopK, now)
        val nativeWebSearch = settings.provider.hasNativeWebSearch()
        val nativeReadUrl = settings.provider.hasNativeReadUrl()
        val language = if (event.msgType == ChatEvent.MSG_TYPE_TEXT)
            LanguageRequest.resolve(event.text, storedHistory, event.sender, rowEventId) else null
        val quotedNote = language != null
        val natural = if (!quotedNote && event.msgType == ChatEvent.MSG_TYPE_TEXT) NaturalToolRequest.detect(
            event.text, NaturalToolRequest.priorNote(storedHistory, event.sender, rowEventId)
        ) else null
        val requestedTool = if (quotedNote) null else natural?.tool ?: toolRegistry.requestedTool(event.text)
        val excludedTools = toolRegistry.otherTools(requestedTool, quotedNote) +
            if (nativeWebSearch) setOf(WebSearchTool.NAME) else emptySet()
        val localWebSearchEnabled = WebSearchTool.NAME !in excludedTools && settings.tools.isAllowed(WebSearchTool.NAME) && settings.search.isConfigured()
        val toolDocs = toolRegistry.toolDocs(settings.tools, false, excludedTools)
        RequestBudget.checkCurrent()
        if (!canReply()) return AgentReply(requestId, "skip", reason = "paused")
        val imageDescription = timing.measure("app_vision") {
            resolveImageDescription(event.talker, event.msgType, settings, mediaFile, canReply = canReply)?.description
        }
        val voiceTranscript = timing.measure("app_asr") {
            if (canReply()) resolveVoiceTranscript(event, settings, mediaFile) else null
        }
        val promptBudget = settings.agent.maxPromptChars.takeIf { it > 0 }
            ?.coerceIn(PromptBuilder.MIN_PROMPT_CHARS + PromptBuilder.CURRENT_MESSAGE_FLOOR, 120_000)
            ?: 12_000
        val systemBudget = (promptBudget - (promptBudget / 3).coerceAtMost(3_500))
            .coerceAtLeast(PromptBuilder.MIN_PROMPT_CHARS)
        // Phase C3：本会话最近一张已缓存媒体（需归属当前账号与会话）
        val lastMedia = lastMediaProvider?.invoke(event.talker)
            ?.takeIf { it.ownerWxid.isNotBlank() && it.ownerWxid == login }
        val builtPrompt = PromptBuilder.buildSystemWithCapabilities(
            config = settings.agent.copy(maxPromptChars = systemBudget),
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
                hasVoiceTranscript = !voiceTranscript.isNullOrBlank(),
                hasCachedMedia = lastMedia != null,
                contactBio = contactBio,
                groupBio = groupBio,
                nativeWebSearch = nativeWebSearch,
                nativeReadUrl = nativeReadUrl,
                localWebSearchEnabled = localWebSearchEnabled,
                contactAliases = contactAliases,
                naturalTool = natural?.tool,
                languageInstruction = language?.instruction,
            ),
            maxToolRounds = settings.agent.maxToolRounds,
        )
        val systemPrompt = builtPrompt.system
        val effectiveExcludedTools = buildSet {
            addAll(excludedTools)
            if (!builtPrompt.localWebSearchAllowed) add(WebSearchTool.NAME)
        }

        val messages = ArrayList<LlmMessage>()
        // 明确操作已经按同一发言者的上下文消歧，旧回复不能替代本轮查询结果。
        val chatHistory = if (natural == null && !quotedNote) history.dropWhile { it.isSelf } else emptyList()
        for (h in chatHistory) {
            val content = if (event.isGroup && !h.isSelf) h.senderName.ifBlank { h.sender } + "：" + h.text else h.text
            messages.add(LlmMessage(if (h.isSelf) LlmMessage.ASSISTANT else LlmMessage.USER, content))
        }
        // 当前消息文本附带视觉识别结果，避免主模型把历史里的 [图片] 占位误当成「图没加载出来」
        val currentText = when {
            language != null -> org.json.JSONObject.quote(language.modelText)
            !imageDescription.isNullOrBlank() ->
                event.text + "（图片内容：" + PromptBuilder.escapeVisionData(imageDescription.trim().take(800)) + "）"
            !voiceTranscript.isNullOrBlank() -> event.text + "\n[语音转写] " + org.json.JSONObject.quote(voiceTranscript.trim().take(800))
            else -> event.text
        }
        val currentLabel = if (event.isGroup && !quotedNote) displayName + "：" + currentText else currentText
        val currentIndex = messages.size
        messages.add(LlmMessage(LlmMessage.USER, currentLabel))

        val client = clientFor(settings)
        timing.record("app_prepare", preparation)
        fun chat(): LlmResponse {
            val request = timing.measure("app_prompt_bound") {
                LlmRequest(
                    PromptBuilder.boundMessages(messages, currentIndex, promptBudget - systemPrompt.length),
                    systemPrompt, settings.provider.temperature, settings.provider.maxTokens,
                    settings.provider.thinkingParam, settings.provider.reasoningEffort,
                    webSearch = builtPrompt.nativeWebSearchAllowed,
                    readUrl = builtPrompt.nativeReadUrlAllowed,
                )
            }
            val response = try {
                timing.model { client.chat(request) }
            } catch (e: LlmException) {
                if (!e.isRetryableTransientHttp() || !canReply()) throw e
                val remainingMs = RequestBudget.remainingOr(Long.MAX_VALUE)
                if (remainingMs <= retryBackoffMs + MIN_RETRY_REMAINING_MS) {
                    logger?.invoke("模型调用瞬时失败(${settings.provider.model}): ${e.message.orEmpty()}，剩余预算不足跳过重试")
                    throw e
                }
                logger?.invoke("模型调用瞬时失败(${settings.provider.model}): ${e.message.orEmpty()}，${retryBackoffMs}ms 后重试 1 次")
                if (retryBackoffMs > 0L) {
                    try {
                        retrySleep(retryBackoffMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw e
                    }
                }
                RequestBudget.checkCurrent()
                if (!canReply()) throw e
                timing.model { client.chat(request) }
            }
            if (response.serverWebToolUses > 0) {
                logger?.invoke("模型原生联网工具调用: ${response.serverWebToolUses} 次")
            }
            return response
        }
        val traces = ArrayList<ToolTrace>()
        val clarification = language?.clarify ?: if (!quotedNote && natural == null && event.msgType == ChatEvent.MSG_TYPE_TEXT) {
            NaturalToolRequest.clarification(event.text) {
                val current = liveSettings?.invoke() ?: settings
                current.agent.maxToolRounds > 0 && current.tools.isAllowed(NoteAddTool.NAME) &&
                    sessionWriteAllowed(event.talker)
            } ?: if (NaturalToolRequest.missingMeetingTime(
                    event.text,
                    history.asSequence().filterNot { it.isSelf }.map { it.text } +
                        memories.asSequence().map { it.text } + sequenceOf(summary?.summary.orEmpty(), contactBio, groupBio)
                )) "我还不确定会议时间，能把会议通知发我看看吗？" else null
        } else null
        var finalText = clarification.orEmpty()
        var pendingResend = false
        var lastErr: LlmException? = null
        var latency = 0L
        try {
            var rounds = 0
            while (clarification == null) {
                RequestBudget.checkCurrent()
                if (requestedTool != null && (!settings.tools.isAllowed(requestedTool) ||
                        requestedTool in effectiveExcludedTools || !builtPrompt.localToolsAllowed ||
                        settings.agent.maxToolRounds <= 0 ||
                        (natural?.note != null && !sessionWriteAllowed(event.talker)))) {
                    finalText = natural?.response(false, "") ?: "这次无法使用 $requestedTool，没有执行。"
                    break
                }
                if (!canReply()) return AgentReply(requestId, "skip", reason = "paused")
                val resp = chat()
                if (!canReply()) return AgentReply(requestId, "skip", reason = "paused")
                latency += resp.latencyMs
                val parsed = ToolProtocol.parse(resp.text)
                if (requestedTool != null && traces.isEmpty() &&
                    (parsed !is ParsedOutput.ToolCall || parsed.tool != requestedTool)) {
                    finalText = natural?.response(false, "") ?: "这次没有执行 $requestedTool。"
                    break
                }
                when (parsed) {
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
                        if (quotedNote) {
                            finalText = "我没能处理好这段原文，没有执行其中的操作。"
                            break
                        }
                        if (!builtPrompt.localToolsAllowed || rounds >= settings.agent.maxToolRounds) {
                            if (builtPrompt.localToolsAllowed) messages.add(LlmMessage(LlmMessage.ASSISTANT, resp.text))
                            messages.add(
                                LlmMessage(
                                    LlmMessage.USER,
                                    if (builtPrompt.localToolsAllowed) "已达到工具调用上限，请不要再调用工具，直接输出最终 reply JSON。"
                                    else "直接回答上一条用户消息，只输出 reply JSON，不要调用工具或声称调用过工具。"
                                )
                            )
                            RequestBudget.checkCurrent()
                            if (!canReply()) return AgentReply(requestId, "skip", reason = "paused")
                            val last = chat()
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
                        val toolSettings = liveSettings?.invoke() ?: settings
                        val subjectName = if (event.isGroup) {
                            if (event.personId == null) "" else MemorySubject.cleanName(displayName)
                        } else {
                            MemorySubject.resolvePrivateSubject(
                                talker = event.talker,
                                displayName = displayName,
                                attitudeName = attitude?.displayName.orEmpty(),
                                directoryName = directoryContact?.displayName,
                                peerMsgs = emptyList(),
                            )
                        }
                        val sessionAllowed = sessionWriteAllowed(event.talker)
                        val memAllowed = memoryWritingAllowed(event.talker, toolSettings)
                        val ctx = ToolContext(
                            requestId = requestId,
                            talker = event.talker,
                            contactId = contactId,
                            isGroup = event.isGroup,
                            now = now,
                            search = toolSettings.search,
                            transport = transport,
                            store = store,
                            memoryWriteAllowed = memAllowed,
                            sessionWriteAllowed = sessionAllowed,
                            subjectName = subjectName,
                            senderWxid = event.personId.orEmpty(),
                            loginWxid = login,
                            privateRemark = directoryContact?.remark.orEmpty(),
                            commitWrite = { toolName, write ->
                                commitWriteWithGuard(event.talker, toolName, canReply, write)
                            },
                        )
                        val result = timing.measure("app_tool") {
                            toolRegistry.execute(parsed.tool, natural?.args() ?: parsed.args, toolSettings.tools, ctx, effectiveExcludedTools)
                        }
                        traces.add(ToolTrace(toolRegistry.safeToolName(parsed.tool), result.ok, summary = "结果 ${result.output.length} 字"))
                        if (natural != null) {
                            finalText = natural.response(result.ok, result.output)
                            break
                        }
                        if (requestedTool == "time_now" && parsed.tool == requestedTool && ONLY_RESULT.containsMatchIn(event.text)) {
                            finalText = if (result.ok) result.output else "这次没能查到时间。"
                            break
                        }
                        messages.add(LlmMessage(LlmMessage.ASSISTANT, resp.text))
                        messages.add(LlmMessage(LlmMessage.USER, "[tool_result:" + toolRegistry.safeToolName(parsed.tool) + "]\n" + result.output))
                        rounds++
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            lastErr = LlmException("timeout", "事件超过处理期限", cause = e)
        } catch (e: LlmException) {
            lastErr = e
        } catch (e: Exception) {
            lastErr = LlmException("internal_error", "处理模型回复失败", 0, e)
        }
        if (lastErr != null) {
            val detail = lastErr.message.orEmpty().ifBlank { lastErr.code }
            val causeName = lastErr.cause?.javaClass?.simpleName
            val causeHint = if (lastErr.code == "internal_error" && causeName != null) " ($causeName)" else ""
            logger?.invoke("模型调用失败(${settings.provider.model}): code=${lastErr.code} $detail$causeHint")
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
        RequestBudget.checkCurrent()
        if (!canReply()) return AgentReply(requestId, "skip", reason = "paused")
        if (language != null && clarification == null) {
            finalText = if (language.translate) language.restoreTranslation(finalText)
                else NaturalToolRequest.checkQuotedReply(event.text, finalText)
        }
        val enforceBoundary = event.isGroup || attitude?.specialLabel.isNullOrBlank()
        val replyText = if (enforceBoundary) ReplySanitizer.removeRedundantAddress(finalText) else finalText
        val candidate = ReplySanitizer.sanitize(replyText, settings.agent.maxReplyChars, settings.agent.maxReplyParts)
        // 在写历史和返回桥接之前统一处理，避免下一轮沿用模型误认的身份。
        val parts = if (enforceBoundary && ReplySanitizer.violatesOwnerBoundary(candidate)) {
            ReplySanitizer.sanitize("咱们就按普通朋友聊吧。", settings.agent.maxReplyChars, settings.agent.maxReplyParts)
        } else candidate
        if (parts.isEmpty()) {
            logger?.invoke("模型返回空回复(${settings.provider.model})")
            return AgentReply(
                requestId, "error", code = "empty_reply", message = "模型返回了空回复",
                provider = settings.provider.name, model = settings.provider.model, latencyMs = latency, toolCalls = traces
            )
        }
        timing.measure("app_persist_reply") {
            val replyBaseTime = maxOf(clock.now(), eventTime + 1L)
            for ((idx, part) in parts.withIndex()) {
                store.appendMessages(
                    listOf(
                        StoredMessage(
                            talker = event.talker,
                            sender = event.loginWxid ?: "self",
                            senderName = agentName,
                            isSelf = true,
                            text = part,
                            createTime = replyBaseTime + idx * 800L,
                            eventId = event.eventId,
                        )
                    )
                )
            }
            bumpReplyStats(now)
        }
        val delayMs = (260L + parts.joinToString("").length * 14L + Random().nextInt(400)).coerceAtMost(2600L)
        // Phase C3：优先模型标记；模型未输出标记但用户明确要求重发时，兜底附加最近媒体（保证「说了就发」）
        val resendRequested = !quotedNote && lastMedia != null && wantsResendMedia(voiceTranscript ?: event.text, pendingResend)
        val autoResend = resendRequested && !pendingResend
        if (autoResend) logger?.invoke("命中重发意图（模型未加标记，兜底附加媒体）")
        val media = if (resendRequested) buildResendMedia(lastMedia, event.talker, login) else emptyList()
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
     * P2-4 / #06：该会话当前是否允许写入记忆（`memory_save` 工具与自动巩固共用同一判定）。
     * 读取策略异常时按拒绝写入处理（fail-closed）。
     */
    fun memoryWritingAllowed(talker: String, settings: AppSettings): Boolean {
        val raw = try {
            store.meta(MemoryPolicy.keyFor(talker))
        } catch (_: Exception) {
            return false
        }
        return MemoryPolicy.writingAllowed(settings.tools.isAllowed(MemorySaveTool.NAME), raw)
    }

    /** #06：该会话是否未被显式禁止写入（对 memory_save / note_add / persona_note 统一生效；读取异常拒写）。 */
    fun sessionWriteAllowed(talker: String): Boolean {
        val raw = try {
            store.meta(MemoryPolicy.keyFor(talker))
        } catch (_: Exception) {
            return false
        }
        return MemoryPolicy.stateOf(raw) != MemoryPolicy.STATE_OFF
    }

    private fun commitWriteWithGuard(
        talker: String,
        toolName: String,
        canReply: () -> Boolean,
        write: () -> Unit,
    ): Boolean {
        if (!canReply()) return false
        val externalGuard = writeGuard
        if (externalGuard != null) {
            return externalGuard(talker, toolName, write)
        }
        val latest = liveSettings?.invoke()
        if (latest != null) {
            if (latest.paused || !latest.tools.isAllowed(toolName)) return false
            if (!sessionWriteAllowed(talker)) return false
            if (toolName == MemorySaveTool.NAME && !memoryWritingAllowed(talker, latest)) return false
        } else if (!sessionWriteAllowed(talker)) {
            return false
        }
        write()
        return true
    }

    /** Phase C3：用户文本是否明确要求重发最近媒体（模型未输出 JSON 标记时的兜底判断） */
    private fun wantsResendMedia(text: String, modelRequested: Boolean): Boolean {
        val utterance = text.trim().take(300)
        if (utterance.isEmpty() || RESEND_NEGATION.containsMatchIn(utterance)) return false
        val action = RESEND_ACTION.containsMatchIn(utterance)
        val referencesMedia = MEDIA_REFERENCE.containsMatchIn(utterance)
        return (action && (referencesMedia || SHORT_RESEND.matches(utterance))) ||
            (modelRequested && referencesMedia && RESEND_REQUEST.containsMatchIn(utterance))
    }

    /**
     * Phase C3：把最近缓存媒体编码为 reply.media。
     * 文件不存在/为空/超过上限/读取异常都返回空列表并记日志（不影响正常回复）。
     */
    private fun buildResendMedia(m: CachedMedia?, talker: String, login: String): List<ReplyMedia> {
        if (m == null) {
            logger?.invoke("重发媒体失败或缺失（忽略）")
            return emptyList()
        }
        if (login.isBlank() || m.ownerWxid != login) {
            logger?.invoke("重发媒体账号归属不匹配，已跳过")
            return emptyList()
        }
        return try {
            val file = mediaCache?.readableFile(m.path)
            val scopedOwner = com.wechatai.app.core.media.MediaOwner.scoped(login, talker)
            val ownerOk = file != null &&
                (mediaCache.isOwnedPath(file.path, scopedOwner) || mediaCache.isOwnedPath(file.path, talker))
            if (file == null || !ownerOk || file.length() <= 0L || file.length() > MAX_RESEND_BYTES) {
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
        val paired = AccountPairing.pairedAccount(store).ifBlank { "wxid_simulator" }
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
            loginWxid = paired,
        )
        return handleEvent(event, settings)
    }

    fun buildDebugPrompt(event: ChatEvent, settings: AppSettings): String {
        val persona = store.getPersona()
        val login = event.loginWxid?.trim().orEmpty()
        val lookupId = if (event.isGroup) event.personId.orEmpty() else event.talker
        val dir = if (login.isNotBlank() && lookupId.isNotBlank()) store.findContact(login, lookupId) else null
        val displayName = resolveDisplayName(event, dir)
        val previousAttitude = if (event.isGroup) null else store.getAttitude(event.talker)
        val contactAliases = resolvePrivateAliases(event, displayName, previousAttitude, dir)
        val attitude = relationshipFor(event, settings, clock.now(), persist = false)
        val summary = store.getSummary(event.talker)
        val (contactBio, groupBio) = resolveBios(event)
        val memories = MemoryRetrieval.retrieve(store, event.talker, event.text, settings.agent.memoryTopK, clock.now())
        val nativeWebSearch = settings.provider.hasNativeWebSearch()
        val nativeReadUrl = settings.provider.hasNativeReadUrl()
        val storedHistory = store.recentMessages(event.talker, settings.agent.maxHistoryMessages.coerceIn(0, 120))
        val language = if (event.msgType == ChatEvent.MSG_TYPE_TEXT)
            LanguageRequest.resolve(event.text, storedHistory, event.sender, event.eventId) else null
        val quotedNote = language != null
        val natural = if (!quotedNote && event.msgType == ChatEvent.MSG_TYPE_TEXT) NaturalToolRequest.detect(
            event.text, NaturalToolRequest.priorNote(storedHistory, event.sender, event.eventId)
        ) else null
        val requestedTool = if (quotedNote) null else natural?.tool ?: toolRegistry.requestedTool(event.text)
        val excludedTools = toolRegistry.otherTools(requestedTool, quotedNote) +
            if (nativeWebSearch) setOf(WebSearchTool.NAME) else emptySet()
        val localWebSearchEnabled = WebSearchTool.NAME !in excludedTools && settings.tools.isAllowed(WebSearchTool.NAME) && settings.search.isConfigured()
        val lastMedia = lastMediaProvider?.invoke(event.talker)
            ?.takeIf { it.ownerWxid.isNotBlank() && it.ownerWxid == login }
        return PromptBuilder.buildSystem(
            settings.agent,
            settings.agent.agentName.ifBlank { persona.name },
            persona,
            attitude,
            summary,
            memories,
            toolRegistry.toolDocs(settings.tools, false, excludedTools),
            clock.now(),
            PromptContext(
                displayName, event.isGroup, event.groupName, event.memberCount, event.loginWxid,
                event.msgType, event.mediaPath,
                hasCachedMedia = lastMedia != null,
                contactBio = contactBio,
                groupBio = groupBio,
                nativeWebSearch = nativeWebSearch,
                nativeReadUrl = nativeReadUrl,
                localWebSearchEnabled = localWebSearchEnabled,
                contactAliases = contactAliases,
                naturalTool = natural?.tool,
                languageInstruction = language?.instruction,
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
        var timedOut = false
        for (m in msgs) {
            var filePath: String? = null
            var result: VisionResolution? = null
            try {
                RequestBudget.checkCurrent()
                withCurrentMedia(m) {
                    RequestBudget.checkCurrent()
                    val file = mediaCache?.readableFile(m.mediaPath)
                    if (file != null) {
                        filePath = file.path
                        result = resolveImageDescription(m.talker, m.msgType, settings, file, ignoreCache = force)
                    }
                }
            } catch (_: SocketTimeoutException) {
                timedOut = true
                break
            }
            val path = filePath
            if (path == null) {
                missing++
                items.add(MediaReanalysisItem(m.msgId, m.msgType, MediaReanalysisItem.OUTCOME_MISSING, m.mediaPath.orEmpty()))
                continue
            }
            val resolution = result
            processed++
            if (resolution?.outcome?.apiAttempted == true) api++
            val outcome = when {
                resolution?.description == null -> {
                    failures++
                    MediaReanalysisItem.OUTCOME_FAIL
                }
                resolution.outcome.kind == VisionOutcome.KIND_HIT -> {
                    hits++
                    MediaReanalysisItem.OUTCOME_HIT
                }
                else -> MediaReanalysisItem.OUTCOME_API
            }
            items.add(MediaReanalysisItem(m.msgId, m.msgType, outcome, path))
        }
        return MediaReanalysisReport(
            scanned = msgs.size,
            processed = processed,
            cachedHits = hits,
            apiCalls = api,
            failures = failures,
            missing = missing,
            items = items,
            timedOut = timedOut,
        )
    }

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
        } catch (_: Exception) {
            null
        }
        if (liveSettings?.invoke()?.asr?.let { !it.isConfigured() || it.provider != settings.asr.provider } == true) return null
        return if (!transcript.isNullOrBlank()) {
            logger?.invoke("语音转写成功: ${transcript.length} 字 · ${System.currentTimeMillis() - t0}ms")
            transcript
        } else {
            logger?.invoke("语音转写失败（回落占位） · ${System.currentTimeMillis() - t0}ms")
            null
        }
    }

    private data class VisionResolution(val description: String?, val outcome: VisionOutcome)

    private fun resolveImageDescription(
        talker: String,
        msgType: String,
        settings: AppSettings,
        file: File?,
        ignoreCache: Boolean = false,
        canReply: () -> Boolean = { true },
    ): VisionResolution? {
        if (msgType != ChatEvent.MSG_TYPE_IMAGE && msgType != ChatEvent.MSG_TYPE_EMOJI) return null
        if (!settings.vision.isConfigured() || file == null || !allowVisionUpload(settings.vision) || !canReply()) return null
        val describer = visionDescriber ?: return null
        val provider = settings.vision.provider
        val key = mediaCache?.contentKey(file)
        if (!ignoreCache && key != null) {
            val owned = visionCache?.get(key, provider, owner = talker)
            val cached = owned ?: visionCache?.copyFromDonor(key, provider, talker, clock.now())
            if (cached != null) {
                val outcome = VisionOutcome(
                    VisionOutcome.KIND_HIT, cached.latencyMs, cached.promptTokens, cached.completionTokens, cached.desc.length,
                )
                val source = if (owned == null) "复用同内容描述" else "本会话缓存命中"
                logger?.invoke("视觉描述$source: ${cached.desc.length} 字")
                notifyVision(outcome)
                return VisionResolution(cached.desc, outcome)
            }
        }

        fun mayUpload() = canReply() && allowVisionUpload(settings.vision)
        val startedAt = System.nanoTime()
        val attempt = if (describer is DetailedImageDescriber) {
            try {
                describer.describeAttempt(file.path, settings.vision, ::mayUpload)
            } catch (_: Exception) {
                VisionAttempt(apiAttempted = true)
            }
        } else if (mayUpload()) {
            val text = try { describer.describe(file.path, settings.vision) } catch (_: Exception) { null }
            VisionAttempt(apiAttempted = true, result = text?.let { VisionDescResult(it) })
        } else VisionAttempt()
        val result = attempt.result
        val description = result?.description?.takeIf { it.isNotBlank() && mayUpload() }
        val latency = result?.latencyMs?.takeIf { it > 0 } ?: ((System.nanoTime() - startedAt) / 1_000_000)
        val outcome = VisionOutcome(
            kind = if (description == null) VisionOutcome.KIND_FAIL else VisionOutcome.KIND_MISS,
            latencyMs = if (attempt.apiAttempted) latency else 0,
            promptTokens = result?.promptTokens ?: 0,
            completionTokens = result?.completionTokens ?: 0,
            descChars = description?.length ?: 0,
            apiAttempted = attempt.apiAttempted,
        )
        notifyVision(outcome)
        if (description != null) {
            logger?.invoke("视觉识别成功: ${description.length} 字 · ${latency}ms")
            if (key != null) visionCache?.put(key, provider, requireNotNull(result), clock.now(), owner = talker)
        } else {
            logger?.invoke("视觉识别未返回描述 · ${latency}ms")
        }
        return VisionResolution(description, outcome)
    }

    /**
     * P1-4b：按 24h 节流清理过期的事件去重键（7 天前的 seen_event_*）。
     * 去重标记、历史日计数和失效媒体指针共用一次节流，清理失败不影响回复。
     */
    private fun maybePruneSeenEvents(now: Long) {
        synchronized(this) {
            if (lastSeenEventPruneAt != 0L && now - lastSeenEventPruneAt < KvRetention.SEEN_EVENT_PRUNE_INTERVAL_MS) return
            lastSeenEventPruneAt = now
        }
        try {
            val cutoff = KvRetention.seenEventCutoff(now)
            val removed = store.pruneSeenEvents(cutoff)
            store.pruneDailyReplies(replyDay(cutoff))
            pruneDanglingMediaPointers?.invoke()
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

    companion object {
        internal const val DEFAULT_RETRY_BACKOFF_MS = 800L
        internal const val MIN_RETRY_REMAINING_MS = 5_000L

        private val ONLY_RESULT = Regex("只(?:需|要)?(?:报告|返回|输出|告诉我|给我)")
        private val RESEND_ACTION = Regex("再发|重发|复读|再来一次|再来一张")
        private val RESEND_NEGATION = Regex("(别|不要|不用|不必|拒绝|禁止).{0,12}(发|复读|再来)")
        private val MEDIA_REFERENCE = Regex("图片|那张图|刚才.*图|上张图|照片|表情|那个图")
        private val SHORT_RESEND = Regex("(请|麻烦)?(再发(一次|一遍|一张)?|重发(一次|一遍)?|复读|再来一次|再来一张)[嘛吧啦啊哦哈。！？!?～~ ]*")
        private val RESEND_REQUEST = Regex("发.{0,8}(给我|看看)|给我.{0,6}(发|看)|给我看看")
    }

    @Synchronized
    private fun clientFor(settings: AppSettings): LlmClient {
        val key = settings.provider.type + "|" + settings.provider.baseUrl + "|" +
            settings.provider.model + "|" + settings.provider.apiKey + "|" + settings.provider.timeoutMs
        val cached = warmClient
        if (cached != null && key == warmKey) return cached
        val client = LlmClientFactory.create(settings.provider, transport)
        warmClient = client
        warmKey = key
        return client
    }

    private fun relationshipFor(event: ChatEvent, settings: AppSettings, now: Long, persist: Boolean): ContactAttitude? {
        val rules = settings.relationships
        fun read(): ContactAttitude? {
            val login = event.loginWxid?.trim().orEmpty()
            if (persist && event.isGroup) {
                // 兼容 v4：群行只用于群列表、群名及本轮登录账号，不再评估整个群的分数。
                val group = store.getAttitude(event.talker)
                val next = (group ?: ContactAttitude(event.talker, updatedAt = now)).copy(
                    displayName = event.groupName?.takeIf { it.isNotBlank() } ?: event.talker,
                    lastPrivateOwner = login,
                )
                if (group != next) store.saveAttitude(next)
            }
            val id = event.personId ?: return null
            val previous = store.getAttitude(id)
            val initial = previous ?: PersonaEngine.initialAttitude(
                id,
                if (event.isGroup) "" else event.senderName.ifBlank { id },
                now,
                rules.ordinary,
            )
            // 群昵称不能覆盖私聊名，群互动也不能授予私聊绑定资格。
            val base = if (event.isGroup) initial else initial.copy(
                displayName = event.senderName.ifBlank { initial.displayName }, lastPrivateOwner = login)
            if (persist && previous != base) store.saveAttitude(base)
            val active = rules.effective(base, login)
            return if (event.isGroup) active.forGroup() else active
        }
        return if (persist) store.withAttitudes { read() } else read()
    }

    private fun resolveBios(event: ChatEvent): Pair<String, String> {
        val contactBio = ContactBio.readForContext(store, event.personId, event.talker, event.isGroup)
        val groupBio = if (event.isGroup) ContactBio.read(store, event.talker) else ""
        return contactBio to groupBio
    }

    private fun resolveDisplayName(event: ChatEvent, directoryContact: DirectoryContact?): String {
        if (event.isGroup) {
            return MemorySubject.safeGroupMemberLabel(
                roomId = event.talker,
                senderWxid = event.sender,
                rawSenderName = event.senderName,
                privateRemark = directoryContact?.remark,
                publicNickname = directoryContact?.nickname,
            )
        }
        if (event.senderName.isNotBlank()) return event.senderName
        return directoryContact?.displayName ?: event.talker
    }

    private fun resolvePrivateAliases(
        event: ChatEvent,
        primaryName: String,
        previousAttitude: ContactAttitude?,
        directoryContact: DirectoryContact?,
    ): List<String> {
        if (event.isGroup) return emptyList()
        val login = event.loginWxid?.trim().orEmpty()
        if (login.isEmpty()) return emptyList()
        val dir = directoryContact?.takeIf { c -> c.ownerWxid == login }
        val attitudeAlias = previousAttitude?.takeIf { a ->
            a.lastPrivateOwner.isNotBlank() && a.lastPrivateOwner == login
        }?.displayName
        val cleanPrimary = MemorySubject.cleanName(primaryName)
        return listOf(dir?.remark, dir?.nickname, attitudeAlias)
            .asSequence()
            .map { MemorySubject.cleanName(it) }
            .filter { it.isNotEmpty() && it != primaryName && it != cleanPrimary && it != event.talker }
            .distinct()
            .take(2)
            .toList()
    }

    private fun mergeHistory(
        stored: List<StoredMessage>,
        pluginHistory: List<HistoryItem>,
        limit: Int,
        event: ChatEvent,
        rowEventId: String,
        now: Long,
        login: String,
    ): List<StoredMessage> {
        val currentTime = validMessageTimestamp(event.createTime, now)
        val validStored = stored.filterNot { row ->
            !row.isSelf && (row.eventId == rowEventId || (event.msgId > 0 && row.msgId == event.msgId))
        }
        val pluginRows = pluginHistory.map { h ->
            val safeName = if (event.isGroup && !h.isSelf) {
                val memberDir = if (login.isNotBlank() && h.sender.isNotBlank()) store.findContact(login, h.sender) else null
                MemorySubject.safeGroupMemberLabel(
                    roomId = event.talker,
                    senderWxid = h.sender,
                    rawSenderName = h.senderName,
                    privateRemark = memberDir?.remark,
                    publicNickname = memberDir?.nickname,
                )
            } else h.senderName
            StoredMessage(
                msgId = h.msgId, talker = event.talker, sender = h.sender, senderName = safeName,
                isSelf = h.isSelf, text = h.text, createTime = validMessageTimestamp(h.createTime, now),
            )
        }

        fun matches(first: StoredMessage, second: StoredMessage): Boolean {
            if (first.isSelf != second.isSelf) return false
            if (first.msgId > 0 && second.msgId > 0) return first.msgId == second.msgId
            if (first.sender != second.sender || first.text != second.text) return false
            if (first.createTime <= 0 || second.createTime <= 0) return false
            return kotlin.math.abs(first.createTime - second.createTime) < 2_000
        }

        val current = StoredMessage(
            msgId = event.msgId, talker = event.talker, sender = event.sender, senderName = event.senderName,
            isSelf = false, text = event.text, createTime = currentTime,
        )
        val hasExplicitCurrent = current.msgId > 0 && pluginRows.any { !it.isSelf && it.msgId == current.msgId }
        val inferredCurrent = if (hasExplicitCurrent) null else pluginRows.indices.reversed()
            .filter { matches(current, pluginRows[it]) }
            .minByOrNull { kotlin.math.abs(currentTime - pluginRows[it].createTime) }

        val used = BooleanArray(validStored.size)
        val missing = ArrayList<StoredMessage>()
        val seenPluginIds = HashSet<Pair<Boolean, Long>>()
        for ((index, row) in pluginRows.withIndex()) {
            if (index == inferredCurrent || (!row.isSelf && current.msgId > 0 && row.msgId == current.msgId)) continue
            if (row.msgId > 0 && !seenPluginIds.add(row.isSelf to row.msgId)) continue
            // 每条本地历史最多匹配一条插件历史。先匹配相同正 ID，再用最近的同来源消息。
            val match = validStored.indices.filter { !used[it] && matches(validStored[it], row) }
                .minWithOrNull(compareBy<Int> { row.msgId <= 0 || validStored[it].msgId != row.msgId }
                    .thenBy { kotlin.math.abs(validStored[it].createTime - row.createTime) })
            if (match == null) missing.add(row) else used[match] = true
        }
        return (validStored + missing).sortedBy { it.createTime }.takeLast(limit.coerceAtLeast(0))
    }

    private fun replyDay(time: Long): String = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date(time))

    @Synchronized
    private fun bumpReplyStats(now: Long) {
        val day = replyDay(now)
        val key = "replies_" + day
        val cur = store.meta(key)?.toIntOrNull() ?: 0
        store.setMeta(key, (cur + 1).toString())
        val total = store.meta("replies_total")?.toIntOrNull() ?: 0
        store.setMeta("replies_total", (total + 1).toString())
    }
}

/** Phase C3：重发媒体单文件字节上限（base64 约 667K 字符，低于协议 700,000 上限） */
private const val MAX_RESEND_BYTES = 500_000L
