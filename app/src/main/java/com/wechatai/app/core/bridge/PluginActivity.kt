package com.wechatai.app.core.bridge

/** 仅在当前进程内比较 elapsedRealtime，包含深度休眠时间，不受系统时间校准影响。 */
internal data class PluginActivity(
    val lastCommunicationMs: Long? = null,
    val lastHeartbeatMs: Long? = null,
) {
    fun record(nowMs: Long, heartbeat: Boolean = false) = copy(
        lastCommunicationMs = maxOf(lastCommunicationMs ?: nowMs, nowMs),
        lastHeartbeatMs = if (heartbeat) maxOf(lastHeartbeatMs ?: nowMs, nowMs) else lastHeartbeatMs,
    )

    fun presence(bridgeRunning: Boolean, nowMs: Long): PluginPresence {
        val age = lastCommunicationMs?.let { (nowMs - it).coerceAtLeast(0) }
        val heartbeatAge = lastHeartbeatMs?.let { (nowMs - it).coerceAtLeast(0) }
        return when {
            !bridgeRunning -> PluginPresence(PluginStatus.STOPPED, age, heartbeatAge)
            age == null -> PluginPresence(PluginStatus.WAITING, null, heartbeatAge)
            age < ONLINE_MS -> PluginPresence(PluginStatus.ONLINE, age, heartbeatAge, ONLINE_MS - age)
            age < RECENT_MS -> PluginPresence(PluginStatus.RECENT, age, heartbeatAge, RECENT_MS - age)
            else -> PluginPresence(PluginStatus.STALE, age, heartbeatAge)
        }
    }

    private companion object {
        const val ONLINE_MS = 15 * 60_000L
        const val RECENT_MS = 30 * 60_000L
    }
}

internal enum class PluginStatus(val label: String) {
    STOPPED("桥接未启动"),
    WAITING("等待连接"),
    ONLINE("在线"),
    RECENT("最近在线"),
    STALE("长时间未通信"),
}

internal data class PluginPresence(
    val status: PluginStatus,
    val communicationAgeMs: Long?,
    val heartbeatAgeMs: Long?,
    val nextChangeInMs: Long? = null,
)
