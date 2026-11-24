package com.wechatai.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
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
        val app = context.applicationContext as? WeChatAiApp ?: return
        val container = app.container
        container.log("INFO", "收到唤醒广播: " + (intent?.action ?: ""))
        if (!container.bridgeRunning()) {
            container.startBridge()
        }
        if (!container.stateSnapshot().serviceRunning) {
            runCatching { AgentService.start(context) }
                .onFailure { container.log("WARN", "唤醒时启动前台服务失败: " + it.message) }
        }
    }
}
