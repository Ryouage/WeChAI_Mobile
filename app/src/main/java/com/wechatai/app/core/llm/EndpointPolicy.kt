package com.wechatai.app.core.llm

import java.net.URI
import java.util.Locale

/**
 * 传输端点策略（#17）：
 * 所有模型、视觉、ASR、搜索与模型列表端点要求 HTTPS；
 * 仅本地回环（127.0.0.1 / localhost / ::1）允许明文 HTTP 用于本地 Mock/调试。
 */
object EndpointPolicy {

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1", "[::1]")

    fun isLoopbackHost(host: String?): Boolean {
        val normalized = host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return normalized in LOOPBACK_HOSTS
    }

    fun isAllowedEndpointUrl(rawUrl: String?): Boolean {
        val s = rawUrl?.trim().orEmpty()
        if (s.isEmpty() || s.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return false
        val uri = try {
            URI(s)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host?.trim().orEmpty()
        if (host.isEmpty()) return false
        return when (scheme) {
            "https" -> true
            "http" -> isLoopbackHost(host)
            else -> false
        }
    }

    fun requireAllowedEndpoint(rawUrl: String?, label: String = "接口地址"): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (!isAllowedEndpointUrl(trimmed)) {
            throw LlmException(
                "insecure_endpoint",
                "$label 必须使用 HTTPS（仅本机回环地址允许 HTTP）",
            )
        }
        return trimmed
    }
}
