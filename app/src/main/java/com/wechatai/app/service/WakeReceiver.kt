package com.wechatai.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import com.wechatai.app.WeChatAiApp

/**
 * 唤醒接收器（exported）：供 WAuxiliary 插件在发消息/同步前唤醒被系统冻结的 App。
 *
 * 背景：ColorOS/HyperOS 等 ROM 的"应用速冻"会在后台冻结普通进程（即使有 FGS）；
 * 插件在微信进程内无法直接唤醒 App，因此通过显式广播触发本 Receiver，
 * 系统会为投递广播而解冻 App 进程，随后插件再访问 127.0.0.1 桥接即可成功。
 */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // P2-7：只处理约定的唤醒 action（Receiver 仍 exported —— ColorOS 速冻下插件需要显式广播解冻，
        // 且插件在微信进程内无法签同 permission，因此不加 permission，只做 action 校验收窄面）。
        if (intent?.action != ACTION_WAKE) return
        val now = SystemClock.elapsedRealtime()
        val last = lastWake.get()
        if (now - last < MIN_WAKE_INTERVAL_MS || !lastWake.compareAndSet(last, now)) return
        val app = context.applicationContext as? WeChatAiApp ?: return
        val container = app.container
        container.log("INFO", "收到唤醒广播")
        if (!container.bridgeRunning()) {
            container.startBridge()
        }
        if (!container.stateSnapshot().serviceRunning) {
            runCatching { AgentService.start(context) }
                .onFailure { container.log("WARN", "唤醒时启动前台服务失败: " + it.javaClass.simpleName) }
        }
    }

    companion object {
        /** 插件唤醒广播的唯一合法 action（与 AndroidManifest 的 intent-filter 一致） */
        const val ACTION_WAKE = "com.wechatai.app.action.WAKE"
        private const val MIN_WAKE_INTERVAL_MS = 3_000L
        private val lastWake = AtomicLong(-MIN_WAKE_INTERVAL_MS)
    }
}
