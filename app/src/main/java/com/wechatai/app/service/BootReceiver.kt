package com.wechatai.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.wechatai.app.R
import com.wechatai.app.WeChatAiApp
import com.wechatai.app.ui.MainActivity

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED && intent?.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as? WeChatAiApp ?: return
        if (!app.container.settings.current().autoStart) return
        runCatching { AgentService.start(context) }.onFailure { e ->
            app.container.log("WARN", "开机自启失败（系统限制）: " + (e.message ?: e.javaClass.simpleName))
            notifyManualStart(context)
        }
    }

    /** Android 12+/15 对后台启动前台服务有限制：失败时用通知引导用户打开 App 恢复 */
    private fun notifyManualStart(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "WeChatAI 启动提醒",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    )
                )
            }
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context, 2, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("WeChatAI 未自动启动")
                .setContentText("系统限制了开机自启，点按打开 App 恢复后台服务")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFY_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "wechatai_boot"
        private const val NOTIFY_ID = 1002
    }
}
