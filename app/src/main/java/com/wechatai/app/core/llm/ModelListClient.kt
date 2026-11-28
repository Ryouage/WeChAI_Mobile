package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.util.Json
import java.net.URLEncoder

/**
 * 拉取供应商可用模型列表（模型页改版 2026-11-28）：根据已填的接口格式 / Base URL / Key 请求列表接口。
 * 复用 [LlmTransport]（纯 JVM 可测）；任何失败以 error 返回、不抛异常。
 *
 * - OpenAI 兼容：GET {base}/models（Authorization: Bearer）→ data[].id
 * - Anthropic：GET {base}/v1/models（x-api-key + anthropic-version）→ data[].id
 * - Gemini：GET {base}/v1beta/models?key=… → models[].name（去 "models/" 前缀，仅保留 generateContent），
 *   顺带读取 `inputTokenLimit` 作为上下文真值（Gemini 列表接口自带）。
 *
 * contextTokens=0 表示「供应商未提供上下文真值，待聚合源/预置表补齐」。
 */
class ModelListClient(private val transport: LlmTransport) {

    /** 列表中的一项：id + 供应商侧已知的上下文真值（未知为 0） */
    data class FetchedModel(
        val id: String,
        val contextTokens: Long = 0L,
    )

    data class Result(val models: List<FetchedModel>, val error: String? = null)

    fun fetch(apiFormat: String, baseUrl: String, apiKey: String): Result {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return Result(emptyList(), "请先填写接口地址 (Base URL)")
        return try {
            when (apiFormat) {
                ProviderConfig.TYPE_ANTHROPIC -> fetchAnthropic(base, apiKey.trim())
                ProviderConfig.TYPE_GEMINI -> fetchGemini(base, apiKey.trim())
                else -> fetchOpenAi(base, apiKey.trim())
            }
        } catch (e: Exception) {
            Result(emptyList(), "获取失败: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun fetchOpenAi(base: String, key: String): Result {
        val resp = transport.get(
            "$base/models",
            mapOf("Authorization" to "Bearer $key", "Accept" to "application/json"),
            10_000L, 15_000L,
        )
        if (resp.code !in 200..299) return Result(emptyList(), httpError(resp))
        val root = Json.obj(resp.body) ?: return Result(emptyList(), "响应不是有效 JSON")
        val arr = root.optJSONArray("data") ?: return Result(emptyList(), "响应缺少 data 数组")
        val out = ArrayList<FetchedModel>()
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
            if (id.isNotBlank() && !isNonChatModel(id)) out.add(FetchedModel(id))
        }
        return Result(out.distinctBy { it.id }.sortedBy { it.id })
    }

    private fun fetchAnthropic(base: String, key: String): Result {
        val url = if (base.endsWith("/v1")) "$base/models" else "$base/v1/models"
        val resp = transport.get(
            url,
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01", "Accept" to "application/json"),
            10_000L, 15_000L,
        )
        if (resp.code !in 200..299) return Result(emptyList(), httpError(resp))
        val root = Json.obj(resp.body) ?: return Result(emptyList(), "响应不是有效 JSON")
        val arr = root.optJSONArray("data") ?: return Result(emptyList(), "响应缺少 data 数组")
        val out = ArrayList<FetchedModel>()
        for (i in 0 until arr.length()) {
            val id = arr.optJSONObject(i)?.optString("id", "").orEmpty().trim()
            if (id.isNotBlank()) out.add(FetchedModel(id))
        }
        return Result(out.distinctBy { it.id }.sortedBy { it.id })
    }

    private fun fetchGemini(base: String, key: String): Result {
        val encodedKey = URLEncoder.encode(key, "UTF-8")
        val url = if (base.endsWith("/v1beta")) {
            "$base/models?key=$encodedKey&pageSize=200"
        } else {
            "$base/v1beta/models?key=$encodedKey&pageSize=200"
        }
        val resp = transport.get(url, mapOf("Accept" to "application/json"), 10_000L, 15_000L)
        if (resp.code !in 200..299) return Result(emptyList(), httpError(resp))
        val root = Json.obj(resp.body) ?: return Result(emptyList(), "响应不是有效 JSON")
        val arr = root.optJSONArray("models") ?: return Result(emptyList(), "响应缺少 models 数组")
        val out = ArrayList<FetchedModel>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            // name 形如 "models/gemini-2.0-flash"
            val name = o.optString("name", "").trim().substringAfter('/').trim()
            if (name.isBlank()) continue
            val methods = o.optJSONArray("supportedGenerationMethods")
            if (methods != null && methods.length() > 0) {
                var supportsChat = false
                for (j in 0 until methods.length()) {
                    if (methods.optString(j, "").equals("generateContent", ignoreCase = true)) supportsChat = true
                }
                if (!supportsChat) continue
            }
            // Gemini 列表接口自带 inputTokenLimit → 上下文真值
            val ctx = o.optLong("inputTokenLimit", 0L)
            out.add(FetchedModel(name, contextTokens = if (ctx > 0) ctx else 0L))
        }
        return Result(out.distinctBy { it.id }.sortedBy { it.id })
    }

    /** OpenAI /v1/models 会混入非对话模型（向量/绘图/语音等），勾选列表中过滤掉 */
    private fun isNonChatModel(id: String): Boolean {
        val lower = id.lowercase()
        return NON_CHAT_MARKERS.any { lower.contains(it) }
    }

    private fun httpError(resp: HttpResponse): String {
        val root = Json.obj(resp.body)
        val msg = root?.optJSONObject("error")?.optString("message")
            ?: root?.optString("message")
            ?: resp.body.take(200)
        return "HTTP ${resp.code}: $msg"
    }

    companion object {
        private val NON_CHAT_MARKERS = listOf(
            "embedding", "dall-e", "whisper", "tts-1", "moderation", "sora", "davinci", "babbage", "curie",
        )
    }
}
