package com.wechatai.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.wechatai.app.WeChatAiApp
import com.wechatai.app.service.AgentService
import com.wechatai.app.ui.theme.WeChatAITheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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