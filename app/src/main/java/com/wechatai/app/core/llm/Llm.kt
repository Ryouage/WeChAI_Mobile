package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.util.Json
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

data class LlmMessage(val role: String, val content: String) {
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
    override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
        val conn = open(url, connectTimeoutMs, readTimeoutMs)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            return read(conn)
        } finally {
            conn.disconnect()
        }
    }

    override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
        val conn = open(url, connectTimeoutMs, readTimeoutMs)
        conn.requestMethod = "GET"
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            return read(conn)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs.toInt()
        conn.readTimeout = readTimeoutMs.toInt()
        conn.instanceFollowRedirects = true
        return conn
    }

    private fun read(conn: HttpURLConnection): HttpResponse {
        val code = try {
            conn.responseCode
        } catch (e: SocketTimeoutException) {
            throw LlmException("timeout", "网络请求超时", 0, e)
        }
        val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = try {
            stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        } catch (e: Exception) {
            ""
        }
        return HttpResponse(code, body)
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
        req.messages.forEach { messages.put(JSONObject().put("role", it.role).put("content", it.content)) }
        val body = JSONObject().apply {
            put("model", provider.model)
            put("messages", messages)
            put("temperature", req.temperature)
            put("max_tokens", req.maxTokens)
            put("stream", false)
        }
        val headers = mapOf("Authorization" to "Bearer ${provider.apiKey}", "Accept" to "application/json")
        val t0 = System.currentTimeMillis()
        val resp = transport.post(url, headers, body.toString(), 15_000L, provider.timeoutMs)
        val latency = System.currentTimeMillis() - t0
        if (resp.code !in 200..299) throw errorFromHttp(resp)
        val root = Json.obj(resp.body) ?: throw LlmException("llm_error", "无法解析响应: ${resp.body.take(200)}", resp.code)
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
                messages.put(JSONObject().put("role", "user").put("content", m.content))
            } else {
                messages.put(JSONObject().put("role", if (m.role == LlmMessage.ASSISTANT) "assistant" else "user").put("content", m.content))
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
                out[out.size - 1] = last.copy(content = last.content + "\n" + m.content)
            } else {
                out.add(m)
            }
        }
        return out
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
                    .put("parts", JSONArray().put(JSONObject().put("text", m.content)))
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
                out[out.size - 1] = last.copy(content = last.content + "\n" + m.content)
            } else {
                out.add(m)
            }
        }
        return out
    }

    private fun roleGroup(role: String) = if (role == LlmMessage.ASSISTANT) "assistant" else "user"
}

internal fun errorFromHttp(resp: HttpResponse): LlmException {
    val root = Json.obj(resp.body)
    val msg = root?.optJSONObject("error")?.optString("message")
        ?: root?.optString("message")
        ?: root?.optString("error")
        ?: ("HTTP ${resp.code}: " + resp.body.take(300))
    return LlmException("llm_error", msg, resp.code)
}
