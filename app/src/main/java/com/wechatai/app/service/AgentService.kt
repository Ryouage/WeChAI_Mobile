package com.wechatai.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.wechatai.app.AppContainer
import com.wechatai.app.R
import com.wechatai.app.WeChatAiApp
import com.wechatai.app.core.bridge.PluginStatus
import com.wechatai.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal fun pluginNotificationText(status: PluginStatus, port: Int, repliesToday: () -> Int): String =
    if (status == PluginStatus.STOPPED) status.label
    else "桥接 :$port · 插件${status.label} · 今日回复 ${repliesToday()}"

/** 前台服务：常驻后台保持引擎与桥接可用 */
class AgentService : Service() {

    private val container: AppContainer get() = (application as WeChatAiApp).container
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastNotifyText = ""
    private val statusDeadline = Runnable { refreshNotification() }
    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshNotification()
    }

    private val tick = object : Runnable {
        override fun run() {
            runCatching { container.tick() }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundCompat(buildNotification("正在启动…"))
        container.updateState { it.copy(serviceRunning = true) }
        container.startBridge()
        handler.postDelayed(tick, 60_000L)
        ContextCompat.registerReceiver(
            this, screenOn, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            combine(
                container.state,
                container.pluginActivity,
                container.settings.settings.map { it.paused }.distinctUntilChanged(),
            ) { _, _, _ -> Unit }.collect { refreshNotification() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        container.startBridge()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        handler.removeCallbacks(statusDeadline)
        unregisterReceiver(screenOn)
        scope.cancel()
        container.stopBridge()
        container.updateState { it.copy(serviceRunning = false) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WeChatAI 后台服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持微信 AI 智能体在后台运行"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, AgentService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("WeChatAI")
            .setContentText(text)
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "停止", stopIntent)
            .build()
    }

    private fun refreshNotification() {
        val state = container.stateSnapshot()
        val presence = container.pluginActivity.value.presence(state.bridgeRunning, SystemClock.elapsedRealtime())
        // Handler 不唤醒设备。休眠跨过阈值时，在亮屏或下一次通信时校正。
        handler.removeCallbacks(statusDeadline)
        val text = when {
            container.settings.current().paused -> "已暂停自动回复 · 点按打开控制台"
            else -> {
                presence.nextChangeInMs?.let { handler.postDelayed(statusDeadline, it) }
                pluginNotificationText(presence.status, state.port, container.db::repliesToday)
            }
        }
        if (text == lastNotifyText) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
        lastNotifyText = text
    }

    /**
     * Android 14+ 使用 specialUse 前台服务类型：dataSync 在 Android 15+ 有"每 24 小时最长 6 小时"的
     * 运行时长限制，不适合常驻的 AI 网关；specialUse 无该限制（需声明权限与 subtype）。
     * Android 12/13 仍使用 dataSync（旧系统不认识 specialUse）。
     */
    private fun startForegroundCompat(notification: Notification) {
        // ColorOS 对 specialUse 类型的 FGS 可能不识别、仍会速冻进程；实测用 dataSync 更兼容。
        // 本 App targetSdk=34，Android 15 的 dataSync 6 小时限制不适用于 targetSdk<35 的应用。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val CHANNEL_ID = "wechatai_service"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.wechatai.app.STOP_SERVICE"
        private const val TICK_MS = 5 * 60_000L

        fun start(context: Context) {
            val intent = Intent(context, AgentService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AgentService::class.java))
        }
    }
}
