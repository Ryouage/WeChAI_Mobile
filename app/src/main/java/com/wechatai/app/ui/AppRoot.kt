package com.wechatai.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiBg
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiSurface
import com.wechatai.app.ui.theme.WcaiText
import com.wechatai.app.ui.theme.WcaiTint

private data class TabItem(val id: String, val title: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(viewModel: MainViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf("home") }
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    var subArg by rememberSaveable { mutableStateOf<String?>(null) }
    val memoryState = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val toast by viewModel.toast.collectAsStateWithLifecycle()
    LaunchedEffect(toast) {
        if (toast != null) {
            snackbar.showSnackbar(toast!!)
            viewModel.consumeToast()
        }
    }
    val tabs = listOf(
        TabItem("home", "首页", Icons.Filled.Home),
        TabItem("model", "模型", Icons.Filled.Star),
        TabItem("memory", "记忆", Icons.AutoMirrored.Filled.List),
        TabItem("persona", "人格", Icons.Filled.Person),
        TabItem("settings", "设置", Icons.Filled.Settings),
    )
    val title = when {
        sub == "simulator" -> "模拟聊天"
        sub == "tools" -> "工具权限"
        sub == "plugin" -> "插件部署"
        sub == "logs" -> "运行日志"
        sub == "contact" -> "联系人档案"
        sub == "model_edit" -> if (subArg == ModelEditNav.NEW_PROFILE_ID) "添加模型配置" else "编辑模型配置"
        sub == "vision_edit" -> "编辑视觉模型"
        sub == "asr_edit" -> "编辑语音识别模型"
        tab == "home" -> "WeChatAI"
        tab == "memory" -> "分层记忆"
        tab == "persona" -> "人格与关系"
        tab == "model" -> "大模型配置"
        else -> "设置"
    }
    Scaffold(
        containerColor = WcaiBg,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                // 2026-11-28 修复（用户要求白底黑字）：默认 Snackbar 容器取 inverseSurface（浅色），在
                // 深色主题下配上浅色文字不可读；显式白底 + 消息 Text 显式黑字（Typography 清理后
                // contentColor 已可生效，此处仍显式给色作为兜底）。当前所有 toast 均无 actionLabel。
                Snackbar(
                    containerColor = Color.White,
                    contentColor = Color.Black,
                ) {
                    Text(
                        text = data.visuals.message,
                        color = Color.Black,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        topBar = {
            TopAppBar(
                title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
                navigationIcon = {
                    if (sub != null) {
                        androidx.compose.material3.IconButton(onClick = {
                            sub = null
                            subArg = null
                        }) {
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "返回",
                                tint = WcaiText,
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = WcaiBg, titleContentColor = WcaiText),
            )
        },
        bottomBar = {
            if (sub == null) {
                NavigationBar(
                    modifier = Modifier.navigationBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(32.dp)),
                    containerColor = WcaiSurface,
                    tonalElevation = 0.dp,
                    windowInsets = WindowInsets(0, 0, 0, 0),
                ) {
                    tabs.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item.id,
                            onClick = { tab = item.id },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.title) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = WcaiAccent,
                                selectedTextColor = WcaiAccent,
                                indicatorColor = WcaiTint,
                                unselectedIconColor = WcaiMuted,
                                unselectedTextColor = WcaiMuted,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (sub) {
                "simulator" -> SimulatorScreen(viewModel)
                "tools" -> ToolsScreen(viewModel)
                "plugin" -> PluginScreen(viewModel)
                "logs" -> LogsScreen(viewModel)
                "contact" -> ContactDetailScreen(viewModel, subArg ?: "")
                "model_edit" -> ModelEditScreen(viewModel, subArg ?: ModelEditNav.NEW_PROFILE_ID, onBack = { sub = null; subArg = null })
                "vision_edit" -> VisionEditScreen(viewModel, onBack = { sub = null; subArg = null })
                "asr_edit" -> AsrEditScreen(viewModel, onBack = { sub = null; subArg = null })
                else -> when (tab) {
                    "home" -> HomeScreen(
                        viewModel,
                        onOpenRules = { tab = "settings" },
                        onOpenSimulator = { sub = "simulator" },
                        onOpenPlugin = { sub = "plugin" },
                        onOpenTools = { sub = "tools" },
                        onOpenLogs = { sub = "logs" },
                    )
                    "memory" -> memoryState.SaveableStateProvider("memory") {
                        MemoryScreen(viewModel, onOpenContact = { t -> subArg = t; sub = "contact" })
                    }
                    "persona" -> PersonaScreen(viewModel)
                    "model" -> ModelScreen(viewModel, onOpenEdit = { id -> subArg = id; sub = "model_edit" }, onOpenVisionEdit = { sub = "vision_edit" }, onOpenAsrEdit = { sub = "asr_edit" })
                    else -> SettingsScreen(viewModel, onOpenPlugin = { sub = "plugin" }, onOpenTools = { sub = "tools" }, onOpenLogs = { sub = "logs" })
                }
            }
        }
    }
}