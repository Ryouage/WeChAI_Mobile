package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.util.Json
import org.json.JSONArray
import org.json.JSONObject
import java.net.SocketTimeoutException

/** 多模态图片：base64 直传（不含 data: 前缀），不做截断 */
data class LlmImage(val base64: String, val mime: String = "image/jpeg")

data class LlmMessage(
    val role: String,
    val content: String,
    val images: List<LlmImage> = emptyList(),
) {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"
    }
}

data class LlmRequest(
    val messages: List<LlmMessage>,
    val system: String = "",
    val temperature: Double = 0.8,
    val maxTokens: Int = 800,
    // 1.7.5：思考参数由用户自主配置（默认都不添加——请求体与无思考参数完全一致）
    /** thinking 参数取值；"" = 不添加（enabled / disabled） */
    val thinkingParam: String = "",
    /** reasoning_effort 取值；"" = 不添加 */
    val reasoningEffort: String = "",
)

data class LlmResponse(
    val text: String,
    val raw: String = "",
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val latencyMs: Long = 0L,
)

class LlmException(
    val code: String,
    message: String,
    val httpCode: Int = 0,
    cause: Throwable? = null,
) : Exception(message, cause)

data class HttpResponse(val code: Int, val body: String)

interface LlmTransport {
    fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse
    fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse
}

/** 基于 HttpURLConnection 的默认实现（Android / JVM 通用） */
class UrlConnectionTransport : LlmTransport {
    override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse =
        execute(url, headers, connectTimeoutMs, readTimeoutMs, body)

    override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse =
        execute(url, headers, connectTimeoutMs, readTimeoutMs, null)

    private fun execute(
        url: String,
        headers: Map<String, String>,
        connectTimeoutMs: Long,
        readTimeoutMs: Long,
        body: String?,
    ): HttpResponse {
        val readMs = readTimeoutMs.takeIf { it > 0 } ?: 60_000
        return try {
            RequestBudget.limit(readMs) { budget ->
                withHttpConnection(url, budget, connectTimeoutMs, readMs) { connection ->
                    connection.requestMethod = if (body == null) "GET" else "POST"
                    headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                    if (body != null) {
                        val bytes = body.toByteArray(Charsets.UTF_8)
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        connection.setFixedLengthStreamingMode(bytes.size)
                        ReplyTiming.http("model_http_send") { connection.outputStream.use { it.write(bytes) } }
                    }
                    val status = ReplyTiming.http("model_http_headers") { connection.responseCode }
                    if (status !in 200..299) return@withHttpConnection HttpResponse(status, "")
                    if (connection.contentLengthLong > MAX_RESPONSE_BYTES) {
                        throw LlmException("llm_error", "响应超过大小上限", status)
                    }
                    val bytes = ReplyTiming.http("model_http_body") {
                        connection.inputStream.use { it.readBounded(MAX_RESPONSE_BYTES, budget) }
                            ?: throw LlmException("llm_error", "响应超过大小上限", status)
                    }
                    HttpResponse(status, String(bytes, Charsets.UTF_8))
                }
            }
        } catch (e: SocketTimeoutException) {
            throw LlmException("timeout", "网络请求超时", 0, e)
        } catch (e: LlmException) {
            throw e
        } catch (e: Exception) {
            throw LlmException("network_error", "无法完成网络请求", 0, e)
        }
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024
    }
}

interface LlmClient {
    val provider: ProviderConfig
    fun chat(req: LlmRequest): LlmResponse
}

object LlmClientFactory {
    fun create(provider: ProviderConfig, transport: LlmTransport = UrlConnectionTransport()): LlmClient = when (provider.type) {
        ProviderConfig.TYPE_ANTHROPIC -> AnthropicClient(provider, transport)
        ProviderConfig.TYPE_GEMINI -> GeminiClient(provider, transport)
        else -> OpenAiCompatibleClient(provider, transport)
    }
}

/** OpenAI / DeepSeek / Kimi / GLM / 通义 / SiliconFlow 等兼容接口 */
class OpenAiCompatibleClient(
    override val provider: ProviderConfig,
    private val transport: LlmTransport,
) : LlmClient {

    override fun chat(req: LlmRequest): LlmResponse {
        val url = endpoint()
        val messages = JSONArray()
        if (req.system.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", req.system))
        }
        req.messages.forEach { messages.put(JSONObject().put("role", it.role).put("content", contentOf(it))) }
        val body = JSONObject().apply {
            put("model", provider.model)
            put("messages", messages)
            put("temperature", req.temperature)
            put("max_tokens", req.maxTokens)
            put("stream", false)
            if (req.thinkingParam.isNotBlank()) put("thinking", JSONObject().put("type", req.thinkingParam))
            if (req.reasoningEffort.isNotBlank()) put("reasoning_effort", req.reasoningEffort)
        }
        val headers = mapOf("Authorization" to "Bearer ${provider.apiKey}", "Accept" to "application/json")
        val t0 = System.currentTimeMillis()
        val resp = transport.post(url, headers, body.toString(), 15_000L, provider.timeoutMs)
        val latency = System.currentTimeMillis() - t0
        if (resp.code !in 200..299) throw errorFromHttp(resp)
        val root = Json.obj(resp.body) ?: throw LlmException("llm_error", "无法解析响应", resp.code)
        val choices = root.optJSONArray("choices") ?: throw LlmException("llm_error", "响应缺少 choices", resp.code)
        if (choices.length() == 0) throw LlmException("llm_error", "响应 choices 为空", resp.code)
        val message = choices.getJSONObject(0).optJSONObject("message")
        val text = when (val c = message?.opt("content")) {
            is String -> c
            is JSONArray -> (0 until c.length()).joinToString("") { i ->
                val p = c.optJSONObject(i)
                p?.optString("text", "") ?: c.optString(i, "")
            }
            else -> ""
        }
        val usage = root.optJSONObject("usage")
        return LlmResponse(
            text = text.trim(),
            raw = resp.body,
            promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0,
            completionTokens = usage?.optInt("completion_tokens", 0) ?: 0,
            latencyMs = latency,
        )
    }

    /** 无图时保持纯字符串 content；有图时改为 OpenAI 多模态块数组 */
    private fun contentOf(m: LlmMessage): Any {
        if (m.images.isEmpty()) return m.content
        val parts = JSONArray()
        if (m.content.isNotBlank()) {
            parts.put(JSONObject().put("type", "text").put("text", m.content))
        }
        m.images.forEach { img ->
            parts.put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", "data:${img.mime};base64,${img.base64}"))
            )
        }
        return parts
    }

    private fun endpoint(): String {
        val base = provider.baseUrl.trim().trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

}

/** Anthropic Messages API */
class AnthropicClient(
    override val provider: ProviderConfig,
    private val transport: LlmTransport,
) : LlmClient {

    override fun chat(req: LlmRequest): LlmResponse {
        val base = provider.baseUrl.trim().trimEnd('/')
        val url = if (base.endsWith("/v1/messages") || base.endsWith("/messages")) base else "$base/v1/messages"
        val merged = mergeRoles(req.messages)
        val messages = JSONArray()
        var first = true
        for (m in merged) {
            if (first && m.role != LlmMessage.USER) {
                messages.put(JSONObject().put("role", "user").put("content", contentOf(m)))
            } else {
                messages.put(JSONObject().put("role", if (m.role == LlmMessage.ASSISTANT) "assistant" else "user").put("content", contentOf(m)))
            }
            first = false
        }
        if (messages.length() == 0) messages.put(JSONObject().put("role", "user").put("content", "你好"))
        val body = JSONObject().apply {
            put("model", provider.model)
            put("max_tokens", req.maxTokens)
            put("temperature", req.temperature)
            if (req.system.isNotBlank()) put("system", req.system)
            put("messages", messages)
        }
        val headers = mapOf(
            "x-api-key" to provider.apiKey,
            "anthropic-version" to "2023-06-01",
            "Accept" to "application/json",
        )
        val t0 = System.currentTimeMillis()
        val resp = transport.post(url, headers, body.toString(), 15_000L, provider.timeoutMs)
        val latency = System.currentTimeMillis() - t0
        if (resp.code !in 200..299) throw errorFromHttp(resp)
        val root = Json.obj(resp.body) ?: throw LlmException("llm_error", "无法解析响应", resp.code)
        val content = root.optJSONArray("content") ?: throw LlmException("llm_error", "响应缺少 content", resp.code)
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val block = content.optJSONObject(i) ?: continue
            if (block.optString("type", "") == "text") sb.append(block.optString("text", ""))
        }
        val usage = root.optJSONObject("usage")
        return LlmResponse(
            text = sb.toString().trim(),
            raw = resp.body,
            promptTokens = usage?.optInt("input_tokens", 0) ?: 0,
            completionTokens = usage?.optInt("output_tokens", 0) ?: 0,
            latencyMs = latency,
        )
    }

    private fun mergeRoles(items: List<LlmMessage>): List<LlmMessage> {
        val out = ArrayList<LlmMessage>()
        for (m in items) {
            if (m.role == LlmMessage.SYSTEM) continue
            val last = out.lastOrNull()
            if (last != null && roleGroup(last.role) == roleGroup(m.role)) {
                out[out.size - 1] = last.copy(
                    content = last.content + "\n" + m.content,
                    images = last.images + m.images,
                )
            } else {
                out.add(m)
            }
        }
        return out
    }

    /** 无图时保持纯字符串 content；有图时改为 Anthropic image/text 块数组 */
    private fun contentOf(m: LlmMessage): Any {
        if (m.images.isEmpty()) return m.content
        val blocks = JSONArray()
        m.images.forEach { img ->
            blocks.put(
                JSONObject().put("type", "image")
                    .put("source", JSONObject().put("type", "base64").put("media_type", img.mime).put("data", img.base64))
            )
        }
        if (m.content.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", m.content))
        return blocks
    }

    private fun roleGroup(role: String) = if (role == LlmMessage.ASSISTANT) "assistant" else "user"
}

/** Google Gemini generateContent */
class GeminiClient(
    override val provider: ProviderConfig,
    private val transport: LlmTransport,
) : LlmClient {

    override fun chat(req: LlmRequest): LlmResponse {
        val base = provider.baseUrl.trim().trimEnd('/')
        val url = if (base.contains("/models/")) {
            "$base:generateContent?key=${provider.apiKey}"
        } else {
            "$base/v1beta/models/${provider.model}:generateContent?key=${provider.apiKey}"
        }
        val contents = JSONArray()
        val merged = mergeRoles(req.messages)
        for (m in merged) {
            val role = if (m.role == LlmMessage.ASSISTANT) "model" else "user"
            contents.put(
                JSONObject().put("role", role)
                    .put("parts", partsOf(m))
            )
        }
        if (contents.length() == 0) contents.put(
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "你好")))
        )
        val body = JSONObject().apply {
            if (req.system.isNotBlank()) {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", req.system))))
            }
            put("contents", contents)
            put("generationConfig", JSONObject().put("temperature", req.temperature).put("maxOutputTokens", req.maxTokens))
        }
        val headers = mapOf("Content-Type" to "application/json")
        val t0 = System.currentTimeMillis()
        val resp = transport.post(url, headers, body.toString(), 15_000L, provider.timeoutMs)
        val latency = System.currentTimeMillis() - t0
        if (resp.code !in 200..299) throw errorFromHttp(resp)
        val root = Json.obj(resp.body) ?: throw LlmException("llm_error", "无法解析响应", resp.code)
        val candidates = root.optJSONArray("candidates") ?: throw LlmException("llm_error", "响应缺少 candidates", resp.code)
        val text = StringBuilder()
        if (candidates.length() > 0) {
            val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    text.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
                }
            }
        }
        val usage = root.optJSONObject("usageMetadata")
        return LlmResponse(
            text = text.toString().trim(),
            raw = resp.body,
            promptTokens = usage?.optInt("promptTokenCount", 0) ?: 0,
            completionTokens = usage?.optInt("candidatesTokenCount", 0) ?: 0,
            latencyMs = latency,
        )
    }

    private fun mergeRoles(items: List<LlmMessage>): List<LlmMessage> {
        val out = ArrayList<LlmMessage>()
        for (m in items) {
            if (m.role == LlmMessage.SYSTEM) continue
            val last = out.lastOrNull()
            if (last != null && roleGroup(last.role) == roleGroup(m.role)) {
                out[out.size - 1] = last.copy(
                    content = last.content + "\n" + m.content,
                    images = last.images + m.images,
                )
            } else {
                out.add(m)
            }
        }
        return out
    }

    /** 无图时保持 [{text: content}]；有图时 inline_data parts + text part */
    private fun partsOf(m: LlmMessage): JSONArray {
        val parts = JSONArray()
        if (m.images.isEmpty()) {
            parts.put(JSONObject().put("text", m.content))
            return parts
        }
        m.images.forEach { img ->
            parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", img.mime).put("data", img.base64)))
        }
        if (m.content.isNotBlank()) parts.put(JSONObject().put("text", m.content))
        return parts
    }

    private fun roleGroup(role: String) = if (role == LlmMessage.ASSISTANT) "assistant" else "user"
}

internal fun errorFromHttp(resp: HttpResponse): LlmException {
    val reason = when (resp.code) {
        401, 403 -> "invalid api key or insufficient permissions"
        429 -> "上游请求受限"
        in 300..399 -> "上游重定向"
        in 500..599 -> "上游服务错误"
        else -> "上游拒绝请求"
    }
    return LlmException("llm_error", "HTTP ${resp.code}: $reason", resp.code)
}
