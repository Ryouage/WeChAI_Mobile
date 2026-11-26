package com.wechatai.app.core.agent

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.llm.LlmClient
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmException
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.LlmResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.media.ImageDescriber
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.MemoryRetrieval
import com.wechatai.app.core.model.AgentReply
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.HistoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolTrace
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.core.tools.ToolContext
import com.wechatai.app.core.tools.ToolRegistry
import java.text.SimpleDateFormat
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

class AgentEngine(
    private val store: AgentStore,
    private val clock: Clock = Clock.SYSTEM,
    private val transport: LlmTransport = UrlConnectionTransport(),
    /** 视觉模型描述器（未配置/为空时图片消息走 Phase A 占位提示词） */
    private val visionDescriber: ImageDescriber? = null,
    /** 运行日志回调（由 AppContainer 注入，写 App 运行日志） */
    private val logger: ((String) -> Unit)? = null,
) {
    private val toolRegistry = ToolRegistry(store)
    val consolidator: Consolidator = Consolidator(store, clock, transport)

    private var warmClient: LlmClient? = null
    private var warmKey: String = ""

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
                )
            )
        )

        val history = mergeHistory(store.recentMessages(event.talker, settings.agent.maxHistoryMessages), event.history, settings.agent.maxHistoryMessages, event)
        val memQuery = (event.text + " " + history.takeLast(3).joinToString(" ") { it.text }).take(600)
        val memories = MemoryRetrieval.retrieve(store, contactId, memQuery, settings.agent.memoryTopK, now)
        val toolDocs = toolRegistry.toolDocs(settings.tools, false)
        val imageDescription = resolveImageDescription(event, settings)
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
                mediaPath = event.mediaPath,
                imageDescription = imageDescription,
            ),
            maxToolRounds = settings.agent.maxToolRounds,
        )

        val messages = ArrayList<LlmMessage>()
        for (h in history) {
            val content = if (event.isGroup && !h.isSelf) h.senderName.ifBlank { h.sender } + "：" + h.text else h.text
            messages.add(LlmMessage(if (h.isSelf) LlmMessage.ASSISTANT else LlmMessage.USER, content))
        }
        // 当前消息文本附带视觉识别结果，避免主模型把历史里的 [图片] 占位误当成「图没加载出来」
        val currentText = if (!imageDescription.isNullOrBlank()) {
            event.text + "（图片内容：" + imageDescription.trim().take(800) + "）"
        } else {
            event.text
        }
        val currentLabel = if (event.isGroup) displayName + "：" + currentText else currentText
        messages.add(LlmMessage(LlmMessage.USER, currentLabel))

        val client = clientFor(settings)
        val traces = ArrayList<ToolTrace>()
        var finalText = ""
        var lastErr: LlmException? = null
        var latency = 0L
        try {
            var rounds = 0
            while (true) {
                val resp = client.chat(LlmRequest(messages.toList(), systemPrompt, settings.provider.temperature, settings.provider.maxTokens))
                latency += resp.latencyMs
                when (val parsed = ToolProtocol.parse(resp.text)) {
                    is ParsedOutput.Reply -> {
                        finalText = parsed.text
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
                            val last = client.chat(LlmRequest(messages.toList(), systemPrompt, settings.provider.temperature, settings.provider.maxTokens))
                            latency += last.latencyMs
                            finalText = when (val lp = ToolProtocol.parse(last.text)) {
                                is ParsedOutput.Reply -> lp.text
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
        return AgentReply(
            requestId = requestId,
            action = "reply",
            parts = parts,
            delayMs = delayMs,
            provider = settings.provider.name,
            model = settings.provider.model,
            latencyMs = latency,
            toolCalls = traces,
        )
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
            ),
            settings.agent.maxToolRounds,
        )
    }

    /**
     * 图片/表情包消息 + 视觉模型已配置 + 本地媒体文件存在时，调用视觉 API 生成描述；
     * 任何失败（未配置/无路径/识别失败/异常）返回 null（回落占位）。
     */
    private fun resolveImageDescription(event: ChatEvent, settings: AppSettings): String? {
        if (event.msgType != ChatEvent.MSG_TYPE_IMAGE && event.msgType != ChatEvent.MSG_TYPE_EMOJI) return null
        if (!settings.vision.isConfigured()) return null
        val path = event.mediaPath
        if (path.isNullOrBlank()) return null
        val describer = visionDescriber ?: return null
        return try {
            val desc = describer.describe(path, settings.vision)
            if (desc.isNullOrBlank()) {
                logger?.invoke("视觉识别失败（回落占位）")
                null
            } else {
                logger?.invoke("视觉识别成功: " + desc.take(100))
                desc
            }
        } catch (e: Exception) {
            logger?.invoke("视觉识别异常: " + (e.message ?: "unknown"))
            null
        }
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
        val out = ArrayList<StoredMessage>()
        out.addAll(stored)
        for (h in pluginHistory) {
            val exists = out.any { it.text == h.text && Math.abs(it.createTime - h.createTime) < 2000 }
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
        // 去掉与当前消息重复的最后一条
        out.removeAll { it.text == event.text && !it.isSelf && Math.abs(it.createTime - (if (event.createTime > 0) event.createTime else it.createTime)) < 2000 && out.indexOf(it) > out.size - 3 }
        return out.sortedBy { it.createTime }.takeLast(limit)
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
