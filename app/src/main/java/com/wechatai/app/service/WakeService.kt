package com.wechatai.app.service

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.wechatai.app.WeChatAiApp

/**
 * 应用内部的兼容唤醒服务。
 */
class WakeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as? WeChatAiApp
        if (app != null && intent?.action == WakeReceiver.ACTION_WAKE) {
            val container = app.container
            container.log("INFO", "收到唤醒服务调用")
            if (!container.bridgeRunning()) container.startBridge()
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
