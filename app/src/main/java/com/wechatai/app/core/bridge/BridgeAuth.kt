package com.wechatai.app.core.bridge

import com.wechatai.app.core.config.BridgeConfig
import java.security.MessageDigest

internal object BridgeAuth {
    private const val DEBUG_PREFIX = "/v1/debug/"

    fun visible(path: String, debugBuild: Boolean): Boolean =
        debugBuild || !path.startsWith(DEBUG_PREFIX)

    fun accepts(config: BridgeConfig, request: HttpRequest, debugBuild: Boolean): Boolean {
        val requiresToken = config.authEnabled && config.token.isNotBlank()
        val debugRoute = debugBuild && request.path.startsWith(DEBUG_PREFIX)
        if (!requiresToken && !debugRoute) return true
        return config.token.isNotBlank() &&
            tokenEquals(request.headers["x-wcai-token"].orEmpty(), config.token)
    }

    fun tokenEquals(actual: String, expected: String): Boolean =
        actual.isNotEmpty() && expected.isNotEmpty() &&
            MessageDigest.isEqual(actual.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
}
