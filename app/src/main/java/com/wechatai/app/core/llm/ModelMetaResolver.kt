package com.wechatai.app.core.llm

import com.wechatai.app.core.config.ModelPresets

/**
 * 上下文降级链：供应商自带（Gemini inputTokenLimit）> 聚合目录匹配（context_length）> ModelPresets 预置表
 * 思考参数由用户自主配置（1.7.5），本类不再预填。
 * 模型元数据合并（模型页改版补充，2026-11-28，纯 JVM 可测）：
 * 把「供应商模型列表」与「聚合目录（OpenRouter）」合并成预填元数据。
 *
 * 匹配规则（确定性，无模糊语义）：
 * - 目录 id 取最后一段（"deepseek/deepseek-chat-v3.1" → "deepseek-chat-v3.1"），小写比较
 * - 精确相等 > 前缀匹配（剩余部分必须以 `.` `-` `_` 或数字开头，防 "gpt-4" 误配 "gpt-4o"）
 * - 多候选取分最高；同分取 id 字典序最小（确定性）
 * - 匹配不到 → 降级链兜底
 */
object ModelMetaResolver {

    private const val SCORE_EXACT = 100
    private const val SCORE_PREFIX = 80
    private const val SCORE_SUFFIX = 70

    /** 供应商列表 + 聚合目录 → 预填元数据列表（与入参同序同规模；思考参数由用户自主配置，不做预填） */
    fun resolve(
        providerModels: List<ModelListClient.FetchedModel>,
        catalog: List<ModelMetaClient.CatalogModel>,
    ): List<ModelListClient.FetchedModel> = providerModels.map { m ->
        val hit = matchCatalog(m.id, catalog)
        ModelListClient.FetchedModel(
            id = m.id,
            contextTokens = contextOf(m, hit),
        )
    }

    /** 单个模型在聚合目录中的最佳匹配（无则 null） */
    fun matchCatalog(modelId: String, catalog: List<ModelMetaClient.CatalogModel>): ModelMetaClient.CatalogModel? {
        val target = modelId.trim().lowercase()
        if (target.isBlank()) return null
        var best: ModelMetaClient.CatalogModel? = null
        var bestScore = 0
        var bestLocal = ""
        for (c in catalog) {
            val local = c.id.trim().lowercase().substringAfter('/').trim()
            if (local.isBlank()) continue
            val score = matchScore(target, local)
            if (score <= 0) continue
            // 同分取 id 字典序最小，保证确定性
            if (score > bestScore || (score == bestScore && local < bestLocal)) {
                best = c
                bestScore = score
                bestLocal = local
            }
        }
        return best
    }

    private fun matchScore(target: String, local: String): Int = when {
        local == target -> SCORE_EXACT
        local.startsWith(target) && remainderIsSeparate(local, target) -> SCORE_PREFIX
        target.startsWith(local) && remainderIsSeparate(target, local) -> SCORE_SUFFIX
        else -> 0
    }

    /** `whole` 以 `part` 开头时，剩余部分必须以 `.` `-` `_` 或数字开头（版本/变体），排除 "gpt-4"→"gpt-4o" 这类误配 */
    private fun remainderIsSeparate(whole: String, part: String): Boolean {
        val rest = whole.removePrefix(part)
        if (rest.isEmpty()) return true
        val c = rest[0]
        return c == '.' || c == '-' || c == '_' || c.isDigit()
    }

    private fun contextOf(provider: ModelListClient.FetchedModel, hit: ModelMetaClient.CatalogModel?): Long = when {
        provider.contextTokens > 0 -> provider.contextTokens // 供应商自带真值（Gemini inputTokenLimit）
        hit != null && hit.contextTokens > 0 -> hit.contextTokens // 聚合目录
        else -> ModelPresets.contextTokens(provider.id) // 预置表
    }

}
