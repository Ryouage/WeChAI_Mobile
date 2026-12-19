package com.wechatai.app.ui

import com.wechatai.app.BuildConfig
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onOpenPlugin: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.engineState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var port by remember { mutableStateOf(settings.bridge.port.toString()) }
    var quiet by remember { mutableStateOf(settings.triggers.quietHours) }
    var keyword by remember { mutableStateOf(settings.triggers.keyword) }
    var prefix by remember { mutableStateOf(settings.triggers.prefix) }
    var replyPrefix by remember { mutableStateOf(settings.triggers.replyPrefix) }
    var rate by remember { mutableStateOf(settings.triggers.rateLimitPerMin.toString()) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(settings) {
        port = settings.bridge.port.toString()
        quiet = settings.triggers.quietHours
        keyword = settings.triggers.keyword
        prefix = settings.triggers.prefix
        replyPrefix = settings.triggers.replyPrefix
        rate = settings.triggers.rateLimitPerMin.toString()
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("触发规则") {
                DropdownSetting(
                    title = "私聊触发方式",
                    current = modeLabel(settings.triggers.triggerMode),
                    options = listOf(
                        "all" to "回复所有消息", "whitelist" to "仅白名单联系人",
                        "keyword" to "包含关键词", "prefix" to "以指定前缀开头",
                    ),
                    onSelect = { v -> vm.updateSettings { it.copy(triggers = it.triggers.copy(triggerMode = v)) } },
                )
                SwitchRow(
                    "群聊自动回复",
                    settings.triggers.groupEnabled,
                    { on -> vm.updateSettings { it.copy(triggers = it.triggers.copy(groupEnabled = on)) } },
                )
                DropdownSetting(
                    title = "群聊触发方式",
                    current = groupModeLabel(settings.triggers.groupTriggerMode),
                    options = listOf(
                        "at_me" to "仅 @我", "all" to "所有消息",
                        "keyword" to "包含关键词", "prefix" to "以指定前缀开头",
                    ),
                    onSelect = { v -> vm.updateSettings { it.copy(triggers = it.triggers.copy(groupTriggerMode = v)) } },
                )
                AppTextField("触发关键词", keyword, { keyword = it }, placeholder = "例如：AI")
                AppTextField("触发前缀", prefix, { prefix = it }, placeholder = "例如：/ai ")
                AppTextField("回复前缀（可选）", replyPrefix, { replyPrefix = it }, placeholder = "例如：[AI] ")
                AppTextField("每分钟限频", rate, { rate = it.filter { c -> c.isDigit() } }, keyboardType = KeyboardType.Number)
                AppTextField("静默时段", quiet, { quiet = it }, placeholder = "例如 23:30-07:30，留空不启用")
                SwitchRow(
                    "群消息显示思考提示",
                    settings.triggers.typingHint,
                    { on -> vm.updateSettings { it.copy(triggers = it.triggers.copy(typingHint = on)) } },
                )
                Spacer(Modifier.height(6.dp))
                PrimaryButton("保存触发规则", {
                    vm.updateSettings {
                        it.copy(
                            triggers = it.triggers.copy(
                                keyword = keyword.trim(),
                                prefix = prefix.trim(),
                                replyPrefix = replyPrefix,
                                rateLimitPerMin = rate.toIntOrNull() ?: 8,
                                quietHours = quiet.trim(),
                            )
                        )
                    }
                    vm.showToast("触发规则已保存")
                }, Modifier.fillMaxWidth())
            }
        }
        item {
            SectionCard("桥接服务（连接微信插件）") {
                Text(
                    "插件通过本机回环地址连接 App。端口与令牌需和插件设置一致。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField("端口", port, { port = it.filter { c -> c.isDigit() } }, keyboardType = KeyboardType.Number)
                Spacer(Modifier.height(6.dp))
                AppTextField("访问令牌", settings.bridge.token, { }, isPassword = false)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("复制令牌", {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("wechatai_token", settings.bridge.token))
                        vm.showToast("令牌已复制")
                    }, Modifier.weight(1f))
                    SecondaryButton("重新生成", {
                        vm.container.settings.regenerateToken()
                        vm.showToast("令牌已重新生成，请同步更新插件配置")
                    }, Modifier.weight(1f))
                }
                Text(
                    "令牌鉴权已强制开启：所有桥接接口（含 /v1/event、/v1/heartbeat、/v1/contacts 等）均需校验有效令牌。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(6.dp))
                PrimaryButton("保存并重启桥接", {
                    val p = port.toIntOrNull()?.coerceIn(1024, 65535) ?: 18765
                    vm.updateSettings { it.copy(bridge = it.bridge.copy(port = p)) }
                    vm.container.restartBridge()
                    vm.showToast("桥接已使用端口 " + p + " 重启")
                }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "当前地址: http://127.0.0.1:" + state.port + "/v1/event",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
            }
        }
        item {
            SectionCard("联网搜索（可选工具）") {
                val search = settings.search
                DropdownSetting(
                    title = "搜索服务",
                    current = when (search.provider) {
                        "tavily" -> "Tavily"
                        "searxng" -> "SearXNG"
                        "custom" -> "自定义"
                        else -> "未启用"
                    },
                    options = listOf("none" to "未启用", "tavily" to "Tavily", "searxng" to "SearXNG", "custom" to "自定义 GET 接口"),
                    onSelect = { v -> vm.updateSettings { it.copy(search = it.search.copy(provider = v)) } },
                )
                AppTextField("接口地址", search.endpoint, {
                    vm.updateSettings { s -> s.copy(search = s.search.copy(endpoint = it)) }
                }, placeholder = "https://api.tavily.com/search")
                if (search.provider != "none" && search.endpoint.isNotBlank() &&
                    !com.wechatai.app.core.llm.EndpointPolicy.isAllowedEndpointUrl(search.endpoint)
                ) {
                    Text(
                        "搜索接口必须使用 HTTPS（仅本机回环地址允许 HTTP），否则搜索工具将被拒绝执行。",
                        style = MaterialTheme.typography.bodySmall, color = WcaiRed,
                    )
                }
                AppTextField("API Key", search.apiKey, {
                    vm.updateSettings { s -> s.copy(search = s.search.copy(apiKey = it)) }
                }, isPassword = true)
                Text("启用后需在「工具权限」中打开 web_search。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
            }
        }
        item {
            SectionCard("后台与通知") {
                SwitchRow(
                    "开机自动启动",
                    settings.autoStart,
                    { on -> vm.updateSettings { it.copy(autoStart = on) } },
                    subtitle = "重启手机后自动拉起后台服务（需系统允许自启动）",
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.serviceRunning) {
                        SecondaryButton("停止后台服务", { vm.stopService() }, Modifier.weight(1f))
                    } else {
                        PrimaryButton("启动后台服务", { vm.startService() }, Modifier.weight(1f))
                    }
                    SecondaryButton("运行日志", onOpenLogs, Modifier.weight(1f))
                }
            }
        }
        item {
            SectionCard("插件与数据") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("插件部署", onOpenPlugin, Modifier.weight(1f))
                    SecondaryButton("工具权限", onOpenTools, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("清空全部数据", { confirmClear = true }, Modifier.fillMaxWidth())
                if (confirmClear) {
                    AlertDialog(
                        onDismissRequest = { confirmClear = false },
                        title = { Text("确认清空全部数据？") },
                        text = {
                            Text(
                                "将删除所有消息、记忆、摘要、人格与关系状态，且不可恢复。建议先备份。通讯录条目会在插件下次同步时重新出现。",
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { confirmClear = false; vm.clearAllData() }) {
                                Text("确认清空", color = WcaiRed)
                            }
                        },
                        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
                    )
                }
            }
        }
        item {
            SectionCard("关于") {
                Text("WeChatAI ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "基于 WAuxiliary（LSPosed）插件体系的微信个人 AI 智能体。\n" +
                        "App 负责大脑：大模型、分层记忆、人格演化、工具权限；\n" +
                        "插件负责手脚：接收/发送微信消息。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
            }
        }
    }
}

@Composable
private fun DropdownSetting(
    title: String,
    current: String,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        androidx.compose.foundation.layout.Box {
            SecondaryButton(current + "  ▾", { open = true }, Modifier.fillMaxWidth())
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (id, label) ->
                    DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onSelect(id) })
                }
            }
        }
    }
}

private fun modeLabel(mode: String): String = when (mode) {
    "whitelist" -> "仅白名单联系人"
    "keyword" -> "包含关键词"
    "prefix" -> "以指定前缀开头"
    else -> "回复所有消息"
}

private fun groupModeLabel(mode: String): String = when (mode) {
    "all" -> "所有消息"
    "keyword" -> "包含关键词"
    "prefix" -> "以指定前缀开头"
    else -> "仅 @我"
}
