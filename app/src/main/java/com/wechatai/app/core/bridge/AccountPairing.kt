package com.wechatai.app.core.bridge

import com.wechatai.app.core.memory.AgentStore

/**
 * 固定配对单账号守卫（#01 账号隔离）：
 * - 空库首次接入有效 login_wxid 时自动绑定；
 * - 已有旧数据但未配对时返回 LEGACY_UNBOUND，禁止通过心跳自动批量认领旧数据；
 * - 缺失账号、切换账号或旧登录代次均拒绝准入。
 */
internal object AccountPairing {
    const val KEY_PAIRED_ACCOUNT = "paired_login_wxid"
    const val KEY_PAIRED_LOGIN_GEN = "paired_login_generation"

    enum class Status {
        PAIRED_MATCH,
        MISSING_LOGIN,
        LEGACY_UNBOUND,
        ACCOUNT_MISMATCH,
        STALE_GENERATION,
    }

    fun pairedAccount(store: AgentStore): String =
        store.meta(KEY_PAIRED_ACCOUNT)?.trim().orEmpty()

    fun checkAndBind(
        store: AgentStore,
        loginWxid: String?,
        loginGeneration: Long? = null,
        allowBindFresh: Boolean = true,
    ): Status = synchronized(store) {
        val login = loginWxid?.trim().orEmpty()
        if (login.isEmpty()) return@synchronized Status.MISSING_LOGIN
        val paired = pairedAccount(store)
        if (paired.isEmpty()) {
            if (store.hasExistingUserData()) return@synchronized Status.LEGACY_UNBOUND
            if (!allowBindFresh) return@synchronized Status.LEGACY_UNBOUND
            store.setMeta(KEY_PAIRED_ACCOUNT, login)
            if (loginGeneration != null && loginGeneration > 0L) {
                store.setMeta(KEY_PAIRED_LOGIN_GEN, loginGeneration.toString())
            }
            return@synchronized Status.PAIRED_MATCH
        }
        if (paired != login) return@synchronized Status.ACCOUNT_MISMATCH
        val lastGen = store.meta(KEY_PAIRED_LOGIN_GEN)?.toLongOrNull()
        if (loginGeneration != null && lastGen != null && loginGeneration < lastGen) {
            return@synchronized Status.STALE_GENERATION
        }
        if (loginGeneration != null && loginGeneration > 0L && (lastGen == null || loginGeneration > lastGen)) {
            store.setMeta(KEY_PAIRED_LOGIN_GEN, loginGeneration.toString())
        }
        Status.PAIRED_MATCH
    }

    fun confirmLegacyPairing(store: AgentStore, loginWxid: String): Boolean = synchronized(store) {
        val login = loginWxid.trim()
        if (login.isEmpty()) return@synchronized false
        val paired = pairedAccount(store)
        if (paired.isNotEmpty() && paired != login) return@synchronized false
        store.setMeta(KEY_PAIRED_ACCOUNT, login)
        true
    }

    fun clearPairing(store: AgentStore) = synchronized(store) {
        store.deleteMeta(KEY_PAIRED_ACCOUNT)
        store.deleteMeta(KEY_PAIRED_LOGIN_GEN)
    }

    fun skipReason(status: Status): String = when (status) {
        Status.PAIRED_MATCH -> ""
        Status.MISSING_LOGIN -> "account_missing"
        Status.LEGACY_UNBOUND -> "account_unpaired"
        Status.ACCOUNT_MISMATCH -> "account_mismatch"
        Status.STALE_GENERATION -> "stale_login_generation"
    }
}
