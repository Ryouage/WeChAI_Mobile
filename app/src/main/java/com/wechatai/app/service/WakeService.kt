package com.wechatai.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.wechatai.app.WeChatAiApp

/**
 * 唤醒服务（exported）：供 WAuxiliary 插件在发送消息前调用 startService。
 * 系统为投递 startService 会解冻被 ROM"速冻"的 App 进程；随后插件访问本地桥接即可成功。
 */
class WakeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = applicationContext as? WeChatAiApp
        if (app != null) {
            val container = app.container
            container.log("INFO", "收到唤醒服务调用")
            if (!container.bridgeRunning()) container.startBridge()
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
