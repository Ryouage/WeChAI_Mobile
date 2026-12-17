package com.wechatai.app.core.config

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * P1-1 / #16：debug 状态输出的白名单脱敏构造器（纯 JVM，便于单测）。
 *
 * 仅按允许字段显式构造调试状态 JSON，绝不从全量设置序列化再回写；
 * 同时对所有端点 URL 剥离 userInfo、query、fragment 与疑似秘钥路径段，
 * 覆盖主模型、视觉、ASR、联网搜索、桥接令牌及模型配置库。
 */
object SettingsRedaction {

    private val SECRET_SEGMENT = Regex("(sk-|pk-|rk-|ak-|tvly-|key-|tok-)[A-Za-z0-9._-]+|^[A-Za-z0-9_-]{24,}$", RegexOption.IGNORE_CASE)

    /** 掩码格式：前 4 位 + `****` + 后 4 位（如 `sk-a****wxyz`）；≤8 字符一律 `***` */
    fun maskKey(key: String): String =
        if (key.length <= 8) "***" else key.substring(0, 4) + "****" + key.substring(key.length - 4)

    fun redactUrl(rawUrl: String): String {
        val raw = rawUrl.trim()
        if (raw.isEmpty()) return ""
        val uri = try {
            URI(raw)
        } catch (_: Exception) {
            return "<invalid_url>"
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)?.takeIf { it == "http" || it == "https" } ?: return "<invalid_url>"
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return "<invalid_url>"
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        val safePath = sanitizePath(uri.rawPath.orEmpty())
        return "$scheme://$host$portPart$safePath"
    }

    private fun sanitizePath(rawPath: String): String {
        if (rawPath.isBlank() || rawPath == "/") return ""
        val kept = rawPath.split('/')
            .filter { it.isNotEmpty() }
            .map { seg ->
                if (SECRET_SEGMENT.containsMatchIn(seg)) "***" else seg
            }
            .take(4)
        return if (kept.isEmpty()) "" else "/" + kept.joinToString("/")
    }

    private fun redactedProvider(p: ProviderConfig): JSONObject = JSONObject().apply {
        put("type", p.type)
        put("name", p.name)
        put("baseUrl", redactUrl(p.baseUrl))
        put("apiKey", maskKey(p.apiKey))
        put("apiKeyConfigured", p.apiKey.isNotBlank())
        put("model", p.model)
        put("temperature", p.temperature)
        put("maxTokens", p.maxTokens)
        put("timeoutMs", p.timeoutMs)
        put("thinkingParam", p.thinkingParam)
        put("reasoningEffort", p.reasoningEffort)
        put("webSearch", p.webSearch)
        put("readUrl", p.readUrl)
    }

    /** 返回一份按白名单构造、可直接放进 debug state 的脱敏设置 JSON */
    fun maskedSettings(cfg: AppSettings): JSONObject = JSONObject().apply {
        put("provider", redactedProvider(cfg.provider))
        put("vision", JSONObject().apply {
            put("enabled", cfg.vision.enabled)
            put("consent", cfg.vision.consent)
            put("provider", redactedProvider(cfg.vision.provider))
            put("maxTokens", cfg.vision.maxTokens)
        })
        put("asr", JSONObject().apply {
            put("enabled", cfg.asr.enabled)
            put("consent", cfg.asr.consent)
            put("provider", redactedProvider(cfg.asr.provider))
            put("maxSeconds", cfg.asr.maxSeconds)
        })
        put("agent", cfg.agent.toJson())
        put("tools", cfg.tools.toJson())
        put("search", JSONObject().apply {
            put("provider", cfg.search.provider)
            put("endpoint", redactUrl(cfg.search.endpoint))
            put("apiKey", maskKey(cfg.search.apiKey))
            put("apiKeyConfigured", cfg.search.apiKey.isNotBlank())
            put("maxResults", cfg.search.maxResults)
        })
        put("bridge", JSONObject().apply {
            put("port", cfg.bridge.port)
            put("token", maskKey(cfg.bridge.token))
            put("tokenConfigured", cfg.bridge.token.isNotBlank())
            put("authEnabled", cfg.bridge.authEnabled)
        })
        put("triggers", cfg.triggers.toJson())
        put("modelProfiles", JSONArray().apply {
            cfg.modelProfiles.forEach { p ->
                put(JSONObject().apply {
                    put("id", p.id)
                    put("apiFormat", p.apiFormat)
                    put("note", p.note)
                    put("baseUrl", redactUrl(p.baseUrl))
                    put("apiKey", maskKey(p.apiKey))
                    put("apiKeyConfigured", p.apiKey.isNotBlank())
                    put("models", JSONArray().apply { p.models.forEach { put(it.toJson()) } })
                })
            }
        })
        put("relationships", cfg.relationships.toJson())
        put("paused", cfg.paused)
        put("setupCompleted", cfg.setupCompleted)
        put("autoStart", cfg.autoStart)
    }
}
