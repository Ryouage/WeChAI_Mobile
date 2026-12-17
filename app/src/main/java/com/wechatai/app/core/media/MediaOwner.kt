package com.wechatai.app.core.media

import java.security.MessageDigest

internal object MediaOwner {
    private val unsafe = Regex("[^A-Za-z0-9_-]")

    fun scoped(loginWxid: String?, talker: String): String {
        val login = loginWxid?.trim().orEmpty()
        return if (login.isEmpty()) talker else "$login::$talker"
    }

    fun key(owner: String?): String? {
        if (owner.isNullOrBlank()) return null
        val safe = owner.replace(unsafe, "_")
        if (safe == owner && safe.length <= 64 && !safe.startsWith("__") &&
            safe.none { it in 'A'..'Z' }
        ) return safe

        // Keep ordinary wxids readable. Reserve a namespace for IDs that could alias
        // after replacement, truncation or case folding on the cache filesystem.
        val digest = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray(Charsets.UTF_8))
        val suffix = digest.take(23).joinToString("") { "%02x".format(it) }
        return "__" + safe.take(15) + "_" + suffix
    }
}
