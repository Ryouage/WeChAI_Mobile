package com.wechatai.app.ui

import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.bridge.PluginActivity
import com.wechatai.app.core.bridge.PluginPresence
import com.wechatai.app.core.bridge.PluginStatus
import com.wechatai.app.ui.components.KeyValueRow
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiOrange
import com.wechatai.app.ui.theme.WcaiRed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow

@Composable
internal fun PluginStatusRows(vm: MainViewModel, bridgeRunning: Boolean, label: String) {
    val activity by vm.container.pluginActivity.collectAsStateWithLifecycle()
    PluginStatusRows(activity, bridgeRunning, label)
}

@Composable
internal fun PluginStatusRows(
    activity: PluginActivity,
    bridgeRunning: Boolean,
    label: String,
    clock: () -> Long = SystemClock::elapsedRealtime,
) {
    val presence = currentPluginPresence(activity, bridgeRunning, clock)
    KeyValueRow(label, presence.status.label, presence.status.displayColor)
    PluginTimingRows(presence)
}

@Composable
internal fun currentPluginPresence(
    activity: PluginActivity,
    bridgeRunning: Boolean,
    clock: () -> Long = SystemClock::elapsedRealtime,
): PluginPresence {
    // 冷流只在页面可见时计时，每次回到前台立即重新计算。
    val updates = remember(activity, bridgeRunning, clock) {
        activity.presenceUpdates(bridgeRunning, clock)
    }
    val presence by updates.collectAsStateWithLifecycle(
        initialValue = activity.presence(bridgeRunning, clock()),
    )
    return presence
}

internal val PluginStatus.displayColor
    get() = when (this) {
        PluginStatus.ONLINE -> WcaiGreen
        PluginStatus.RECENT -> WcaiAmber
        PluginStatus.STALE -> WcaiOrange
        PluginStatus.WAITING -> WcaiMuted
        PluginStatus.STOPPED -> WcaiRed
    }

@Composable
internal fun PluginTimingRows(presence: PluginPresence) {
    KeyValueRow("最近通信", pluginAgeText(presence.communicationAgeMs))
    KeyValueRow("最近心跳", pluginAgeText(presence.heartbeatAgeMs))
    val hint = when (presence.status) {
        PluginStatus.RECENT -> "系统休眠可能延迟心跳，插件仍可能正常回复。"
        PluginStatus.STALE -> "请检查微信是否在运行，以及插件是否已启用。"
        else -> null
    }
    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
}

internal fun PluginActivity.presenceUpdates(bridgeRunning: Boolean, clock: () -> Long) = flow {
    while (true) {
        val current = presence(bridgeRunning, clock())
        emit(current)
        if (!bridgeRunning || current.communicationAgeMs == null) break
        delay(minOf(30_000L, current.nextChangeInMs ?: 30_000L))
    }
}

internal fun pluginAgeText(ageMs: Long?): String = when {
    ageMs == null -> "暂无记录"
    ageMs < 60_000L -> "刚刚"
    ageMs < 3_600_000L -> "${ageMs / 60_000L} 分钟前"
    ageMs < 86_400_000L -> "${ageMs / 3_600_000L} 小时前"
    else -> "${ageMs / 86_400_000L} 天前"
}
