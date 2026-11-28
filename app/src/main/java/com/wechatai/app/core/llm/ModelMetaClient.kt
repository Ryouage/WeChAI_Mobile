package com.wechatai.app.core.llm

import com.wechatai.app.core.util.Json

/**
 * 聚合元数据源（模型页改版补充，2026-11-28）：OpenRouter 公开模型目录
 * `GET https://openrouter.ai/api/v1/models`（免 Key），返回每个模型的
 * `context_length` 与 `supported_parameters`（含 `reasoning`/`include_reasoning`）。
 *
 * 用途：供应商列表接口（OpenAI/Anthropic）不返回上下文/思考元数据，改为按模型 id
 * 在聚合目录中匹配真值；匹配不到再回落 `ModelPresets`（预置表）。
 *
 * - 无用户数据出站（只 GET 公开目录，不带任何 Key/模型密钥）
 * - 结果内存缓存 [CACHE_TTL_MS]（同一会话反复打开编辑页不重复拉取）
 * - 任何失败返回空目录（静默降级到预置表），不抛异常、不阻塞「获取模型列表」主流程
 */
class ModelMetaClient(private val transport: LlmTransport) {

    /** 聚合目录中的一个模型条目 */
    data class CatalogModel(
        val id: String,            // 形如 "deepseek/deepseek-chat-v3.1"
        val name: String,          // 显示名 "DeepSeek: DeepSeek Chat V3.1"
        val contextTokens: Long,   // context_length，0=未知
        val supportsReasoning: Boolean,
    )

    data class Catalog(val models: List<CatalogModel>, val fetchedAt: Long, val failed: Boolean = false)

    private val lock = Any()
    private var cache: Catalog? = null

    fun fetchCatalog(forceRefresh: Boolean = false): Catalog {
        synchronized(lock) {
            val cached = cache
            if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.fetchedAt < CACHE_TTL_MS) {
                return cached
            }
            val fresh = try {
                fetchRemote()
            } catch (e: Exception) {
                // 失败时保留旧缓存（可能仍命中），无旧缓存则记失败空目录
                cached?.copy(fetchedAt = System.currentTimeMillis())
                    ?: Catalog(emptyList(), System.currentTimeMillis(), failed = true)
            }
            cache = fresh
            return fresh
        }
    }

    private fun fetchRemote(): Catalog {
        val resp = transport.get(
            CATALOG_URL,
            mapOf("Accept" to "application/json"),
            CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS,
        )
        if (resp.code !in 200..299) {
            return Catalog(emptyList(), System.currentTimeMillis(), failed = true)
        }
        val root = Json.obj(resp.body) ?: return Catalog(emptyList(), System.currentTimeMillis(), failed = true)
        val arr = root.optJSONArray("data") ?: return Catalog(emptyList(), System.currentTimeMillis(), failed = true)
        val out = ArrayList<CatalogModel>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            if (id.isBlank() || !id.contains('/')) continue
            // 跳过变体条目（":batch" 折扣变体、前缀 "~" 的限速变体）——匹配用主条目即可
            if (id.startsWith("~")) continue
            val mainId = id.substringBefore(':')
            val params = o.optJSONArray("supported_parameters")
            var reasoning = false
            if (params != null) {
                for (j in 0 until params.length()) {
                    val p = params.optString(j, "").lowercase()
                    if (p == "reasoning" || p == "include_reasoning" || p == "thinking") reasoning = true
                }
            }
            out.add(
                CatalogModel(
                    id = mainId,
                    name = o.optString("name", "").trim(),
                    contextTokens = o.optLong("context_length", 0L),
                    supportsReasoning = reasoning,
                ),
            )
        }
        return Catalog(out.distinctBy { it.id }, System.currentTimeMillis())
    }

    companion object {
        const val CATALOG_URL = "https://openrouter.ai/api/v1/models"
        const val CONNECT_TIMEOUT_MS = 5_000L
        const val READ_TIMEOUT_MS = 8_000L
        const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L
    }
}
