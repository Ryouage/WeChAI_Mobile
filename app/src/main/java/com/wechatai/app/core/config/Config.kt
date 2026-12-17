package com.wechatai.app.core.config

import com.wechatai.app.core.llm.EndpointPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** LLM 提供商配置 */
data class ProviderConfig(
    val type: String = TYPE_OPENAI,
    val name: String = "DeepSeek",
    val baseUrl: String = "https://api.deepseek.com/v1",
    val apiKey: String = "",
    val model: String = "deepseek-chat",
    val temperature: Double = 0.8,
    val maxTokens: Int = 800,
    val timeoutMs: Long = 60_000L,
    // 1.7.5：当前使用模型的思考参数（激活配置时同步；默认不添加任何参数——请求体与无思考参数一致）
    /** thinking 参数取值；"" = 不添加该参数（enabled / disabled） */
    val thinkingParam: String = "",
    /** reasoning_effort 取值；"" = 不添加该参数 */
    val reasoningEffort: String = "",
    /** 原生联网搜索开关（OpenAI 兼容端点注入 deepseek_web_search，默认关闭） */
    val webSearch: Boolean = false,
    /** 原生读取链接开关（OpenAI 兼容端点注入 deepseek_read_url，默认关闭） */
    val readUrl: Boolean = false,
) {
    fun isConfigured(): Boolean = apiKey.isNotBlank() && model.isNotBlank() && baseUrl.isNotBlank()

    fun supportsNativeDeepSeekTools(): Boolean {
        if (type != TYPE_OPENAI || !EndpointPolicy.isAllowedEndpointUrl(baseUrl)) return false
        val host = try {
            URI(baseUrl.trim()).host?.lowercase(Locale.ROOT).orEmpty()
        } catch (_: Exception) {
            ""
        }
        return host == "api.deepseek.com" || host.endsWith(".deepseek.com") || EndpointPolicy.isLoopbackHost(host)
    }

    fun hasNativeWebSearch(): Boolean = supportsNativeDeepSeekTools() && webSearch

    fun hasNativeReadUrl(): Boolean = supportsNativeDeepSeekTools() && readUrl

    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type); put("name", name); put("baseUrl", baseUrl); put("apiKey", apiKey)
        put("model", model); put("temperature", temperature); put("maxTokens", maxTokens)
        put("timeoutMs", timeoutMs)
        put("thinkingParam", thinkingParam); put("reasoningEffort", reasoningEffort)
        put("webSearch", webSearch); put("readUrl", readUrl)
    }

    companion object {
        const val TYPE_OPENAI = "openai"
        const val TYPE_ANTHROPIC = "anthropic"
        const val TYPE_GEMINI = "gemini"

        fun fromJson(o: JSONObject): ProviderConfig = ProviderConfig(
            type = o.optString("type", TYPE_OPENAI),
            name = o.optString("name", "DeepSeek"),
            baseUrl = o.optString("baseUrl", ""),
            apiKey = o.optString("apiKey", ""),
            model = o.optString("model", ""),
            temperature = o.optDouble("temperature", 0.8),
            maxTokens = o.optInt("maxTokens", 800),
            timeoutMs = o.optLong("timeoutMs", 60_000L),
            // 旧字段迁移：thinkingLevel 非 off 档位 → reasoningEffort
            thinkingParam = o.optString("thinkingParam", if (o.optBoolean("thinkingEnabled", false)) "enabled" else ""),
            reasoningEffort = o.optString("reasoningEffort", o.optString("thinkingLevel", "").takeUnless { it.isBlank() || it == "off" } ?: ""),
            webSearch = o.optBoolean("webSearch", false),
            readUrl = o.optBoolean("readUrl", false),
        )

        /** 常见提供商预设 */
        val PRESETS: List<ProviderConfig> = listOf(
            ProviderConfig(TYPE_OPENAI, "DeepSeek", "https://api.deepseek.com/v1", "", "deepseek-chat"),
            ProviderConfig(TYPE_OPENAI, "OpenAI", "https://api.openai.com/v1", "", "gpt-4o-mini"),
            ProviderConfig(TYPE_OPENAI, "Kimi (Moonshot)", "https://api.moonshot.cn/v1", "", "moonshot-v1-8k"),
            ProviderConfig(TYPE_OPENAI, "智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "", "glm-4-flash"),
            ProviderConfig(TYPE_OPENAI, "阿里通义", "https://dashscope.aliyuncs.com/compatible-mode/v1", "", "qwen-plus"),
            ProviderConfig(TYPE_OPENAI, "SiliconFlow", "https://api.siliconflow.cn/v1", "", "Qwen/Qwen2.5-7B-Instruct"),
            ProviderConfig(TYPE_ANTHROPIC, "Anthropic Claude", "https://api.anthropic.com", "", "claude-3-5-haiku-20241022"),
            ProviderConfig(TYPE_GEMINI, "Google Gemini", "https://generativelanguage.googleapis.com", "", "gemini-2.0-flash"),
            ProviderConfig(TYPE_OPENAI, "自定义 OpenAI 兼容", "", "", ""),
        )
    }
}

// 视觉模型配置（图片理解，如 DeepSeek 官方 deepseek-flash）
// P3-9：原 timeoutMs 是死字段（视觉请求实际使用 provider.timeoutMs，见 LlmVisionDescriber），已删除。
data class VisionConfig(
    val enabled: Boolean = false,
    val consent: Boolean = false, // 用户明确同意把图片上传到第三方视觉 API
    val provider: ProviderConfig = ProviderConfig(name = "", baseUrl = "", apiKey = "", model = "", type = ProviderConfig.TYPE_OPENAI),
    val maxTokens: Int = 900, // deepseek-flash 有 reasoning，过小会导致 content 为空
) {
    fun isConfigured(): Boolean = enabled && consent && provider.isConfigured()

    // 视觉改版（2026-11-28）：UI 合并为单个「启用视觉」开关。
    // 隐私红线不变：仍要求 enabled+consent 双开才会上传图片，UI 开=两字段同步置 true、关=同步置 false。
    /** 合并开关：开 = enabled/consent 同步置 true，关 = 同步置 false */
    fun withMergedSwitch(on: Boolean): VisionConfig = copy(enabled = on, consent = on)

    /** 合并开关的显示态：enabled 与 consent 同时为 true 才视为开启（兼容旧数据两字段不一致的情况） */
    val mergedSwitchOn: Boolean get() = enabled && consent

    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled); put("consent", consent); put("provider", provider.toJson())
        put("maxTokens", maxTokens)
    }

    companion object {
        /** 缺失 provider 字段时的空白默认配置（未配置状态） */
        private fun defaultProvider(): ProviderConfig =
            ProviderConfig(name = "", baseUrl = "", apiKey = "", model = "", type = ProviderConfig.TYPE_OPENAI)

        fun fromJson(o: JSONObject): VisionConfig = VisionConfig(
            enabled = o.optBoolean("enabled", false),
            consent = o.optBoolean("consent", false),
            provider = o.optJSONObject("provider")?.let { ProviderConfig.fromJson(it) } ?: defaultProvider(),
            maxTokens = o.optInt("maxTokens", 900),
        )
    }
}

/** 语音 ASR 配置（2026-11-29 语音 ASR Phase V1）：与 VisionConfig 同款双开关（启用+同意上传语音） */
data class AsrConfig(
    val enabled: Boolean = false,
    val consent: Boolean = false, // 用户明确同意把语音上传到第三方 ASR API
    val provider: ProviderConfig = ProviderConfig(name = "", baseUrl = "", apiKey = "", model = "", type = ProviderConfig.TYPE_OPENAI),
    val maxSeconds: Int = 60, // 单条语音上限（超限跳过转写回落占位）
) {
    fun isConfigured(): Boolean = enabled && consent && provider.isConfigured()

    /** 合并开关：开 = enabled/consent 同步置 true，关 = 同步置 false（同视觉合并开关语义） */
    fun withMergedSwitch(on: Boolean): AsrConfig = copy(enabled = on, consent = on)

    /** 合并开关显示态 */
    val mergedSwitchOn: Boolean get() = enabled && consent

    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled); put("consent", consent); put("provider", provider.toJson())
        put("maxSeconds", maxSeconds)
    }

    companion object {
        private fun defaultProvider(): ProviderConfig =
            ProviderConfig(name = "", baseUrl = "", apiKey = "", model = "", type = ProviderConfig.TYPE_OPENAI)

        fun fromJson(o: JSONObject): AsrConfig = AsrConfig(
            enabled = o.optBoolean("enabled", false),
            consent = o.optBoolean("consent", false),
            provider = o.optJSONObject("provider")?.let { ProviderConfig.fromJson(it) } ?: defaultProvider(),
            maxSeconds = o.optInt("maxSeconds", 60),
        )
    }
}

/** 智能体行为配置 */
data class AgentConfig(
    val agentName: String = "小满",
    val basePersona: String = "",
    val autoReplyEnabled: Boolean = true,
    val evolutionEnabled: Boolean = true,
    val maxHistoryMessages: Int = 16,
    val maxPromptChars: Int = 12000,
    val maxReplyChars: Int = 400,
    val maxReplyParts: Int = 2,
    val quietHours: String = "",
    val consolidationEveryMessages: Int = 8,
    val reflectionEveryTurns: Int = 20,
    val maxToolRounds: Int = 2,
    val memoryTopK: Int = 8,
    val evolutionRate: Double = 1.0,
    val groupReplyEnabled: Boolean = true,
    val proactiveEnabled: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("agentName", agentName); put("basePersona", basePersona)
        put("autoReplyEnabled", autoReplyEnabled); put("evolutionEnabled", evolutionEnabled)
        put("maxHistoryMessages", maxHistoryMessages); put("maxPromptChars", maxPromptChars)
        put("maxReplyChars", maxReplyChars); put("maxReplyParts", maxReplyParts)
        put("quietHours", quietHours); put("consolidationEveryMessages", consolidationEveryMessages)
        put("reflectionEveryTurns", reflectionEveryTurns); put("maxToolRounds", maxToolRounds)
        put("memoryTopK", memoryTopK); put("evolutionRate", evolutionRate)
        put("groupReplyEnabled", groupReplyEnabled); put("proactiveEnabled", proactiveEnabled)
    }

    companion object {
        fun fromJson(o: JSONObject): AgentConfig = AgentConfig(
            agentName = o.optString("agentName", "小满"),
            basePersona = o.optString("basePersona", ""),
            autoReplyEnabled = o.optBoolean("autoReplyEnabled", true),
            evolutionEnabled = o.optBoolean("evolutionEnabled", true),
            maxHistoryMessages = o.optInt("maxHistoryMessages", 16).coerceIn(0, 120),
            maxPromptChars = o.optInt("maxPromptChars", 12000),
            maxReplyChars = o.optInt("maxReplyChars", 400).coerceIn(1, 4000),
            maxReplyParts = o.optInt("maxReplyParts", 2).coerceIn(1, 10),
            quietHours = o.optString("quietHours", ""),
            consolidationEveryMessages = o.optInt("consolidationEveryMessages", 8).coerceIn(2, 200),
            reflectionEveryTurns = o.optInt("reflectionEveryTurns", 20).coerceIn(3, 200),
            maxToolRounds = o.optInt("maxToolRounds", 2).coerceIn(0, 10),
            memoryTopK = o.optInt("memoryTopK", 8).coerceIn(0, 50),
            evolutionRate = o.optDouble("evolutionRate", 1.0).coerceIn(0.0, 2.0),
            groupReplyEnabled = o.optBoolean("groupReplyEnabled", true),
            proactiveEnabled = o.optBoolean("proactiveEnabled", false),
        )
    }
}

/** 工具权限：off / auto */
data class ToolPermissions(val modes: Map<String, String> = emptyMap()) {
    fun modeOf(tool: String): String = modes[tool] ?: DEFAULT_MODES[tool] ?: MODE_OFF
    fun isAllowed(tool: String): Boolean = modeOf(tool) == MODE_AUTO
    fun withMode(tool: String, mode: String): ToolPermissions = ToolPermissions(modes + (tool to mode))

    fun toJson(): JSONObject = JSONObject().apply { modes.forEach { (k, v) -> put(k, v) } }

    companion object {
        const val MODE_OFF = "off"
        const val MODE_AUTO = "auto"
        val DEFAULT_MODES = mapOf(
            "memory_search" to MODE_AUTO, // 服务端固定为当前会话范围
            // P2-4（2026-11-28，用户确认）：memory_save 默认 OFF，防记忆投毒/被诱导固化。
            // AI 仍可检索记忆（memory_search 保持 auto）；如需让 AI 主动写记忆，在「工具权限」打开，
            // 并可按联系人在「联系人档案 → 记忆权限」单独开/关。
            "memory_save" to MODE_OFF,
            "time_now" to MODE_AUTO,
            "web_search" to MODE_OFF,
            "note_add" to MODE_OFF,
            "note_list" to MODE_OFF,
            "persona_note" to MODE_OFF,
        )
        fun fromJson(o: JSONObject): ToolPermissions {
            val m = LinkedHashMap<String, String>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                m[k] = o.optString(k, MODE_OFF)
            }
            return ToolPermissions(m)
        }
    }
}

/** 联网搜索配置 */
data class SearchConfig(
    val provider: String = "none", // none | tavily | searxng | bing(custom url)
    val endpoint: String = "",
    val apiKey: String = "",
    val maxResults: Int = 5,
) {
    fun isConfigured(): Boolean = provider != "none" && endpoint.isNotBlank()

    fun toJson(): JSONObject = JSONObject().apply {
        put("provider", provider); put("endpoint", endpoint); put("apiKey", apiKey); put("maxResults", maxResults)
    }

    companion object {
        fun fromJson(o: JSONObject): SearchConfig = SearchConfig(
            provider = o.optString("provider", "none"),
            endpoint = o.optString("endpoint", ""),
            apiKey = o.optString("apiKey", ""),
            maxResults = o.optInt("maxResults", 5),
        )
    }
}

/** 桥接服务配置 */
data class BridgeConfig(
    val port: Int = 18765,
    val token: String = "",
    val authEnabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("port", port); put("token", token); put("authEnabled", authEnabled)
    }

    companion object {
        fun fromJson(o: JSONObject): BridgeConfig = BridgeConfig(
            port = o.optInt("port", 18765),
            token = o.optString("token", ""),
            authEnabled = o.optBoolean("authEnabled", true),
        )
    }
}

/** App 全量设置 */
data class AppSettings(
    val provider: ProviderConfig = ProviderConfig(),
    val vision: VisionConfig = VisionConfig(),
    val asr: AsrConfig = AsrConfig(),
    val agent: AgentConfig = AgentConfig(),
    val tools: ToolPermissions = ToolPermissions(),
    val search: SearchConfig = SearchConfig(),
    val bridge: BridgeConfig = BridgeConfig(),
    val triggers: PluginTriggerConfig = PluginTriggerConfig(),
    // 模型页改版（2026-11-28）：已保存的模型配置库；「当前使用」仍由 provider 承载（引擎零改动）
    val modelProfiles: List<ModelProviderProfile> = emptyList(),
    val paused: Boolean = false,
    val setupCompleted: Boolean = false,
    val autoStart: Boolean = true,
    val relationships: Relationships = Relationships(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("provider", provider.toJson()); put("vision", vision.toJson()); put("asr", asr.toJson())
        put("agent", agent.toJson()); put("tools", tools.toJson())
        put("search", search.toJson()); put("bridge", bridge.toJson()); put("triggers", triggers.toJson())
        put("modelProfiles", JSONArray().apply { modelProfiles.forEach { put(it.toJson()) } })
        put("relationships", relationships.toJson())
        put("paused", paused); put("setupCompleted", setupCompleted); put("autoStart", autoStart)
    }

    companion object {
        fun fromJson(o: JSONObject): AppSettings = AppSettings(
            provider = ProviderConfig.fromJson(o.optJSONObject("provider") ?: JSONObject()),
            vision = VisionConfig.fromJson(o.optJSONObject("vision") ?: JSONObject()),
            asr = AsrConfig.fromJson(o.optJSONObject("asr") ?: JSONObject()),
            agent = AgentConfig.fromJson(o.optJSONObject("agent") ?: JSONObject()),
            tools = ToolPermissions.fromJson(o.optJSONObject("tools") ?: JSONObject()),
            search = SearchConfig.fromJson(o.optJSONObject("search") ?: JSONObject()),
            bridge = BridgeConfig.fromJson(o.optJSONObject("bridge") ?: JSONObject()),
            triggers = PluginTriggerConfigJson.fromJson(o.optJSONObject("triggers") ?: JSONObject()),
            modelProfiles = o.optJSONArray("modelProfiles")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { ModelProviderProfile.fromJson(it) } }
            } ?: emptyList(),
            paused = o.optBoolean("paused", false),
            setupCompleted = o.optBoolean("setupCompleted", false),
            relationships = Relationships.fromJson(o.optJSONObject("relationships") ?: JSONObject()),
            autoStart = o.optBoolean("autoStart", true),
        )

        fun fromJsonString(s: String?): AppSettings = try {
            if (s.isNullOrBlank()) AppSettings() else fromJson(JSONObject(s))
        } catch (e: Exception) {
            AppSettings()
        }
    }
}

object PluginTriggerConfigJson {
    fun fromJson(o: JSONObject): PluginTriggerConfig = PluginTriggerConfig(
        enabled = o.optBoolean("enabled", true),
        triggerMode = o.optString("trigger_mode", "all"),
        keyword = o.optString("keyword", ""),
        prefix = o.optString("prefix", ""),
        groupEnabled = o.optBoolean("group_enabled", true),
        groupTriggerMode = o.optString("group_trigger_mode", "at_me"),
        whitelistUsers = Json2.strList(o, "whitelist_users"),
        blacklistUsers = Json2.strList(o, "blacklist_users"),
        whitelistGroups = Json2.strList(o, "whitelist_groups"),
        blacklistGroups = Json2.strList(o, "blacklist_groups"),
        rateLimitPerMin = o.optInt("rate_limit_per_min", 8),
        quietHours = o.optString("quiet_hours", ""),
        replyPrefix = o.optString("reply_prefix", ""),
        maxReplyParts = o.optInt("max_reply_parts", 2),
        typingHint = o.optBoolean("typing_hint", false),
        ownerWxid = o.optString("owner_wxid", ""),
    )
}

object Json2 {
    fun strList(o: JSONObject, key: String): List<String> {
        val a = o.optJSONArray(key) ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until a.length()) {
            val v = a.opt(i)
            if (v != null && v != JSONObject.NULL) out.add(v.toString())
        }
        return out
    }
}

/** 触发器配置（下发给插件） */
data class PluginTriggerConfig(
    val enabled: Boolean = true,
    val triggerMode: String = "all",
    val keyword: String = "",
    val prefix: String = "",
    val groupEnabled: Boolean = true,
    val groupTriggerMode: String = "at_me",
    val whitelistUsers: List<String> = emptyList(),
    val blacklistUsers: List<String> = emptyList(),
    val whitelistGroups: List<String> = emptyList(),
    val blacklistGroups: List<String> = emptyList(),
    val rateLimitPerMin: Int = 8,
    val quietHours: String = "",
    val replyPrefix: String = "",
    val maxReplyParts: Int = 2,
    val typingHint: Boolean = false,
    val ownerWxid: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("enabled", enabled); put("trigger_mode", triggerMode); put("keyword", keyword); put("prefix", prefix)
        put("group_enabled", groupEnabled); put("group_trigger_mode", groupTriggerMode)
        put("whitelist_users", JSONArray(whitelistUsers)); put("blacklist_users", JSONArray(blacklistUsers))
        put("whitelist_groups", JSONArray(whitelistGroups)); put("blacklist_groups", JSONArray(blacklistGroups))
        put("rate_limit_per_min", rateLimitPerMin); put("quiet_hours", quietHours)
        put("reply_prefix", replyPrefix); put("max_reply_parts", maxReplyParts)
        put("typing_hint", typingHint); put("owner_wxid", ownerWxid)
    }
}