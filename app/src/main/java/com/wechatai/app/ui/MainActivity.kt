package com.wechatai.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.wechatai.app.WeChatAiApp
import com.wechatai.app.service.AgentService
import com.wechatai.app.ui.theme.WeChatAITheme

class MainActivity : ComponentActivity() {

    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            runCatching {
                (application as WeChatAiApp).container.log(
                    "INFO", if (granted) "已授予通知权限" else "未授予通知权限（后台服务通知不可见）"
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 暮光主题始终使用深色背景，系统浅色模式下也需要浅色栏图标。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
        val app = application as WeChatAiApp
        if (app.container.settings.current().autoStart) {
            runCatching { AgentService.start(this) }
        }
        setContent {
            WeChatAITheme {
                AppRoot()
            }
        }
    }
}