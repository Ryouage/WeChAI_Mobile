package com.wechatai.app.core.media

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.memory.KvRetention
import org.json.JSONObject

/**
 * C4.1：视觉描述缓存条目（只存描述与元信息，不含图片字节）。
 *
 * 持久化在 App 私有数据库的 kv 表，键包含会话归属和图片内容标识。
 * provider 维度用于换服务商/换模型后自动失效（不同模型的描述质量/风格可能不同）。
 */
data class CachedVisionDesc(
    val desc: String,
    val providerType: String,
    val providerBaseUrl: String,
    val model: String,
    val latencyMs: Long = 0L,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val at: Long = 0L,
    val copiedFrom: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("desc", desc)
        .put("provider_type", providerType)
        .put("provider_base_url", providerBaseUrl)
        .put("model", model)
        .put("latency_ms", latencyMs)
        .put("prompt_tokens", promptTokens)
        .put("completion_tokens", completionTokens)
        .put("at", at)
        .apply { copiedFrom?.let { put("copied_from", it) } }

    companion object {
        /** 容错解析：空白/非法 JSON/缺描述均返回 null（不抛出） */
        fun fromJson(json: String?): CachedVisionDesc? {
            if (json.isNullOrBlank()) return null
            return try {
                val o = JSONObject(json)
                val desc = o.optString("desc", "").trim()
                if (desc.isEmpty()) {
                    null
                } else {
                    CachedVisionDesc(
                        desc = desc,
                        providerType = o.optString("provider_type", "").trim(),
                        providerBaseUrl = o.optString("provider_base_url", "").trim(),
                        model = o.optString("model", "").trim(),
                        latencyMs = o.optLong("latency_ms", 0L),
                        promptTokens = o.optInt("prompt_tokens", 0),
                        completionTokens = o.optInt("completion_tokens", 0),
                        at = o.optLong("at", 0L),
                        copiedFrom = o.optString("copied_from", "").takeIf { it == "owner" || it == "legacy" },
                    )
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

/** C4.1：kv 存储抽象（App 侧由 WeChatAiDb 的 kv 表实现；单测用内存 Map，不依赖 Android） */
interface VisionDescStore {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun recentEntries(): List<Pair<String, String>> = emptyList()
}

/**
 * C4.1 视觉描述缓存：
 * - 按会话保存实际媒体文件 SHA-256 对应的描述，兼容升级前的无归属条目；
 * - 命中条件：provider 类型 / BaseURL / model 与当前视觉配置完全一致，避免换模型后复用旧描述；
 * - 只缓存非空描述；失败不写；任何存储异常静默忽略（缓存永远不影响主流程）。
 */
class VisionDescCache(private val store: VisionDescStore) {

    /** 规范化缓存 key：去空白、转小写；空 key 视为不可缓存 */
    fun keyFor(cacheKey: String, owner: String? = null): String? {
        val raw = cacheKey.trim().lowercase()
        if (raw.isEmpty() || raw.length > MAX_KEY_LEN) return null
        val prefix = KvRetention.visionDescOwnerPrefix(owner)
        if (prefix != null && '_' in raw) return null
        return (prefix ?: PREFIX) + raw
    }

    fun get(cacheKey: String, provider: ProviderConfig, owner: String? = null): CachedVisionDesc? {
        val key = keyFor(cacheKey, owner) ?: return null
        return try {
            val cached = CachedVisionDesc.fromJson(store.get(key)) ?: return null
            if (providerMatches(cached, provider)) cached else null
        } catch (e: Exception) {
            null
        }
    }

    /** 复用同一内容和配置下的描述，同时为接收会话保存自己的条目。 */
    fun copyFromDonor(cacheKey: String, provider: ProviderConfig, owner: String, at: Long): CachedVisionDesc? {
        val legacyKey = keyFor(cacheKey) ?: return null
        val target = keyFor(cacheKey, owner) ?: return null
        if (target == legacyKey) return null
        val suffix = "_" + legacyKey.removePrefix(PREFIX)
        val (donorKey, donor) = try {
            store.recentEntries().asSequence().take(KvRetention.VISION_DESC_MAX)
                .filter { (key, _) ->
                    key != target && (key == legacyKey ||
                        (key.startsWith(PREFIX) && key.removePrefix(PREFIX).endsWith(suffix)))
                }
                .mapNotNull { (key, value) -> CachedVisionDesc.fromJson(value)?.let { key to it } }
                .firstOrNull { (_, entry) -> providerMatches(entry, provider) }
        } catch (_: Exception) {
            null
        } ?: return null
        // copied_from 记录直接 donor 的类型（legacy=无归属旧条目 / owner=其他会话条目），
        // 链式复制时表示上一跳来源而非最终来源；latency/tokens 保留那次真实 API 调用的原值。
        val copy = donor.copy(at = at, copiedFrom = if (donorKey == legacyKey) "legacy" else "owner")
        storeEntry(target, copy)
        return copy
    }

    /** 写入一次成功识别结果（失败/空描述调用方不应调用本方法） */
    fun put(cacheKey: String, provider: ProviderConfig, result: VisionDescResult, at: Long, owner: String? = null) {
        val key = keyFor(cacheKey, owner) ?: return
        val desc = result.description.trim()
        if (desc.isEmpty()) return
        val entry = CachedVisionDesc(
            desc = desc,
            providerType = provider.type.trim(),
            providerBaseUrl = normalizeBaseUrl(provider.baseUrl),
            model = provider.model.trim(),
            latencyMs = result.latencyMs.coerceAtLeast(0L),
            promptTokens = result.promptTokens.coerceAtLeast(0),
            completionTokens = result.completionTokens.coerceAtLeast(0),
            at = at,
        )
        storeEntry(key, entry)
    }

    private fun storeEntry(key: String, entry: CachedVisionDesc) {
        try {
            store.put(key, entry.toJson().toString())
        } catch (e: Exception) {
            // 缓存写失败不影响本次识别
        }
    }

    private fun providerMatches(cached: CachedVisionDesc, provider: ProviderConfig): Boolean =
        cached.providerType == provider.type.trim() &&
            cached.providerBaseUrl == normalizeBaseUrl(provider.baseUrl) &&
            cached.model == provider.model.trim()

    private fun normalizeBaseUrl(baseUrl: String): String = baseUrl.trim().trimEnd('/')

    companion object {
        const val PREFIX = KvRetention.VISION_DESC_PREFIX
        private const val MAX_KEY_LEN = 96
    }
}
