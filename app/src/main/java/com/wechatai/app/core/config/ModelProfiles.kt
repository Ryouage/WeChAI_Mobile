package com.wechatai.app.core.config

import org.json.JSONArray
import org.json.JSONObject

/**
 * 大模型配置库（模型页改版 2026-11-28）：
 * - [ModelProviderProfile]：一份已保存的供应商配置（接口格式 / Key / Base URL / 备注 + 勾选的模型）
 * - [ModelProfileEntry]：勾选进入配置的单个模型（上下文长度与思考等级由 [ModelPresets] 预填、可在修改窗口调整）
 * 存储在 `AppSettings.modelProfiles`（settings_json，向后兼容：旧 JSON 无该字段 → 空列表）。
 * 「当前使用」仍由 `AppSettings.provider` 承载（引擎零改动）；UI 切换时把配置拷贝进 provider。
 */

/**
 * 思考参数（1.7.5，按用户要求撤销探测/档位体系，改为用户自主配置）：
 * - thinkingParam：是否在请求中添加 `thinking` 参数及其取值（""=不添加；enabled / disabled，GLM 等）
 * - reasoningEffort：是否添加 `reasoning_effort` 参数及其取值（"" = 不添加；DeepSeek v4.1 = off/low/high/max 等）
 * 两者独立、原样直传（OpenAI 兼容端点）；取值正确性由「测试连接」验证。
 */
object ThinkingParams {
    /** reasoning_effort 快选值（也可手输任意值） */
    val EFFORT_CHOICES = listOf("off", "low", "medium", "high", "xhigh", "max")
}

/** 勾选进入配置的一个模型：模型名 + 备注 + 上下文 tokens + 思考参数（thinking / reasoning_effort） */
data class ModelProfileEntry(
    val model: String,
    val note: String = "",
    val contextTokens: Long = 0L,
    /** thinking 参数取值；"" = 不添加该参数（enabled / disabled） */
    val thinkingParam: String = "",
    /** reasoning_effort 取值；"" = 不添加该参数 */
    val reasoningEffort: String = "",
    /** 原生联网搜索开关（OpenAI 兼容端点注入 deepseek_web_search，默认关闭） */
    val webSearch: Boolean = false,
    /** 原生读取链接开关（OpenAI 兼容端点注入 deepseek_read_url，默认关闭） */
    val readUrl: Boolean = false,
) {
    /** 显示名：模型名称备注，未填回落模型名 */
    fun displayName(): String = note.trim().ifBlank { model }

    /** 思考参数摘要（列表副标题用） */
    fun paramsLabel(): String {
        val parts = ArrayList<String>()
        if (thinkingParam == "enabled") parts.add("thinking")
        if (thinkingParam == "disabled") parts.add("thinking=disabled")
        if (reasoningEffort.isNotBlank()) parts.add("effort=" + reasoningEffort)
        return parts.joinToString("+").ifBlank { "无" }
    }

    /** 原生联网能力摘要（列表副标题用） */
    fun webToolsLabel(): String = when {
        webSearch && readUrl -> "联网+读链接"
        webSearch -> "联网"
        readUrl -> "读链接"
        else -> ""
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("model", model); put("note", note)
        put("contextTokens", contextTokens)
        put("thinkingParam", thinkingParam); put("reasoningEffort", reasoningEffort)
        put("webSearch", webSearch); put("readUrl", readUrl)
    }

    companion object {
        fun fromJson(o: JSONObject): ModelProfileEntry {
            // 旧字段迁移（1.7.4 及以前 thinkingLevel 档位）：非 off 档位 → reasoningEffort；off/空 → 不带参数
            val legacy = o.optString("thinkingLevel", "")
            val legacyEffort = if (legacy.isNotBlank() && legacy != "off") legacy else ""
            return ModelProfileEntry(
                model = o.optString("model", ""),
                note = o.optString("note", ""),
                contextTokens = o.optLong("contextTokens", 0L),
                // 旧字段迁移：thinkingEnabled=true → thinkingParam=enabled
                thinkingParam = o.optString("thinkingParam", if (o.optBoolean("thinkingEnabled", false)) "enabled" else ""),
                reasoningEffort = o.optString("reasoningEffort", legacyEffort),
                webSearch = o.optBoolean("webSearch", false),
                readUrl = o.optBoolean("readUrl", false),
            )
        }

        /** 上下文展示：65536→"64K"、1048576→"1M"、0/未知→"-" */
        fun formatContext(tokens: Long): String = when {
            tokens <= 0L -> "-"
            tokens >= 1_048_576L && tokens % 1_048_576L == 0L -> (tokens / 1_048_576L).toString() + "M"
            tokens % 1024L == 0L -> (tokens / 1024L).toString() + "K"
            else -> tokens.toString()
        }
    }
}

/** 一份已保存的供应商配置（配置列表项按 供应商备注_模型备注 展示） */
data class ModelProviderProfile(
    val id: String,
    val apiFormat: String = ProviderConfig.TYPE_OPENAI,
    val note: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val models: List<ModelProfileEntry> = emptyList(),
) {
    /** 供应商备注显示名：未填回落 Base URL 主机名，再回落「未命名」 */
    fun displayName(): String {
        note.trim().takeIf { it.isNotBlank() }?.let { return it }
        host()?.let { return it }
        return "未命名"
    }

    fun host(): String? = try {
        java.net.URI(baseUrl.trim()).host?.takeIf { it.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("apiFormat", apiFormat); put("note", note)
        put("baseUrl", baseUrl); put("apiKey", apiKey)
        put("models", JSONArray().apply { models.forEach { put(it.toJson()) } })
    }

    companion object {
        fun fromJson(o: JSONObject): ModelProviderProfile = ModelProviderProfile(
            id = o.optString("id", ""),
            apiFormat = o.optString("apiFormat", ProviderConfig.TYPE_OPENAI),
            note = o.optString("note", ""),
            baseUrl = o.optString("baseUrl", ""),
            apiKey = o.optString("apiKey", ""),
            models = o.optJSONArray("models")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { ModelProfileEntry.fromJson(it) } }
            } ?: emptyList(),
        )
    }
}

/**
 * 预置数据（模型页改版）：按模型名启发式匹配，为勾选的模型预填上下文长度与思考等级。
 * 2026-11-28 起【降级兜底】用：优先取聚合目录真值（ModelMetaClient/ModelMetaResolver），
 * 供应商列表自带真值（Gemini inputTokenLimit）次之，本表只在两者都缺失时兜底；
 * 仅作 UI 预填（上下文），用户可在「修改窗口」调整；未命中 → 128K。
 */
object ModelPresets {
    private const val K = 1024L
    private const val M = 1024L * 1024L
    private const val DEFAULT_CONTEXT = 128L * K

    fun contextTokens(modelId: String): Long {
        val id = modelId.trim().lowercase()
        if (id.isBlank()) return DEFAULT_CONTEXT
        // Kimi / Moonshot：按档位后缀
        if (id.contains("moonshot-v1-8k") || id.contains("kimi-8k")) return 8L * K
        if (id.contains("moonshot-v1-32k") || id.contains("kimi-32k")) return 32L * K
        if (id.contains("moonshot-v1-128k") || id.contains("kimi-128k")) return 128L * K
        if (id.contains("kimi")) return 256L * K
        // Qwen
        if (id.contains("qwen-long")) return 10L * M
        if (id.contains("qwq")) return 32L * K
        if (id.contains("qwen")) return 128L * K
        // DeepSeek（V3 起为 128K；V4+ 更大，命中聚合目录时用真值）
        if (id.contains("deepseek")) return 128L * K
        // Claude
        if (id.contains("claude")) return 200L * K
        // Gemini
        if (id.contains("gemini")) return 1L * M
        // OpenAI（gpt-4.1 与 o 系列判断在 gpt-4o 之前，避免 "4o"/"4.1" 干扰）
        if (id.contains("gpt-5")) return 400L * K
        if (id.contains("gpt-4.1")) return 1L * M
        if (id.contains("o1") || id.contains("o3") || id.contains("o4")) return 200L * K
        if (id.contains("gpt-4o")) return 128L * K
        if (id.contains("gpt-4-32k")) return 32L * K
        if (id.contains("gpt-4")) return 8L * K
        if (id.contains("gpt-3.5")) return 16L * K
        // GLM
        if (id.contains("glm-4-long")) return 1L * M
        if (id.contains("glm")) return 128L * K
        // Doubao
        if (id.contains("doubao")) return 128L * K
        return DEFAULT_CONTEXT
    }
}
