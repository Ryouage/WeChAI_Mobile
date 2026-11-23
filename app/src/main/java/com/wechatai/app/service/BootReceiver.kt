package com.wechatai.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wechatai.app.WeChatAiApp

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED && intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? WeChatAiApp ?: return
        if (!app.container.settings.current().autoStart) return
        runCatching { AgentService.start(context) }
    }
}
