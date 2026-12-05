package com.wechatai.app.core.bridge

import com.wechatai.app.core.config.BridgeConfig
import java.security.MessageDigest

internal object BridgeAuth {
    fun visible(path: String, debugBuild: Boolean): Boolean =
        debugBuild || !path.startsWith("/v1/debug/")

    fun accepts(config: BridgeConfig, request: HttpRequest, debugBuild: Boolean): Boolean {
        val requiresToken = config.authEnabled && config.token.isNotBlank()
        val sensitiveWrite = debugBuild && request.method == "POST" &&
            request.path in SENSITIVE_WRITES
        return (!requiresToken && !sensitiveWrite) ||
            tokenEquals(request.headers["x-wcai-token"].orEmpty(), config.token)
    }

    fun tokenEquals(actual: String, expected: String): Boolean =
        actual.isNotEmpty() && expected.isNotEmpty() &&
            MessageDigest.isEqual(actual.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))

    private val SENSITIVE_WRITES = setOf("/v1/debug/settings", "/v1/debug/reset")
}
