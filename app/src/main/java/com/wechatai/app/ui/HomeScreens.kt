package com.wechatai.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.ui.components.KeyValueRow
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SmallChip
import com.wechatai.app.ui.components.StatTile
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed
import com.wechatai.app.ui.theme.WcaiSurfaceVariant
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenSimulator: () -> Unit,
    onOpenPlugin: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val state by vm.engineState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
    val pluginOnline = System.currentTimeMillis() - state.pluginLastSeenAt < 15 * 60_000L
    val engineOk = settings.provider.isConfigured()
    val engineLabel = when {
        !engineOk -> "未配置模型"
        settings.paused -> "已暂停"
        state.bridgeRunning -> "就绪"
        else -> "桥接未启动"
    }
    val engineColor = when {
        !engineOk -> WcaiRed
        settings.paused -> WcaiAmber
        state.bridgeRunning -> WcaiGreen
        else -> WcaiAmber
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
    ) {
        item {
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("微信 AI 智能体", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
                        Text("基于 WAuxiliary · 分层记忆 · 有限工具权限", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    }
                    SmallChip(engineLabel, engineColor)
                }
                Spacer(Modifier.height(12.dp))
                SwitchRow(
                    title = "自动回复",
                    subtitle = if (settings.paused) "已暂停：所有消息都不会自动回复" else "开启后按触发规则自主回复微信消息",
                    checked = !settings.paused,
                    onCheckedChange = { vm.setPaused(!it) },
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.serviceRunning) {
                        SecondaryButton("停止服务", { vm.stopService() }, Modifier.weight(1f))
                    } else {
                        PrimaryButton("启动后台服务", { vm.startService() }, Modifier.weight(1f))
                    }
                    SecondaryButton("模拟聊天", onOpenSimulator, Modifier.weight(1f))
                }
                // 重启微信（2026-11-29）：su 强停+拉起微信；依赖设备 KernelSU 对本 App 的 allow_su 授权
                Spacer(Modifier.height(8.dp))
                val wechatRestarting by vm.wechatRestarting.collectAsStateWithLifecycle()
                if (wechatRestarting) {
                    com.wechatai.app.ui.components.LoadingRow("正在重启微信…")
                } else {
                    SecondaryButton("重启微信", { vm.restartWeChat() }, Modifier.fillMaxWidth())
                }
            }
        }
        item {
            SectionCard("运行状态") {
                KeyValueRow("后台服务", if (state.serviceRunning) "运行中" else "未运行", if (state.serviceRunning) WcaiGreen else WcaiMuted)
                KeyValueRow("桥接服务", if (state.bridgeRunning) "127.0.0.1:" + state.port else "未启动", if (state.bridgeRunning) WcaiGreen else WcaiRed)
                KeyValueRow(
                    "微信插件",
                    if (pluginOnline) "在线 · " + (state.pluginLoginWxid.ifBlank { "已连接" }) else "未连接",
                    if (pluginOnline) WcaiGreen else WcaiAmber,
                )
                KeyValueRow("插件/微信版本", (state.pluginVer.ifBlank { "-" }) + " / " + (state.pluginHostVer.ifBlank { "-" }))
                KeyValueRow("大模型", settings.provider.name + " · " + settings.provider.model)
                KeyValueRow("最近延迟", if (state.lastLatencyMs > 0) state.lastLatencyMs.toString() + " ms" else "-")
            }
        }
        item {
            SectionCard("记忆与人格") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("今日回复", stats.repliesToday.toString(), Modifier.weight(1f))
                    StatTile("记忆条数", stats.memories.toString(), Modifier.weight(1f))
                    StatTile("联系人", stats.contacts.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("人格版本", "v" + stats.personaVersion, Modifier.weight(1f))
                    StatTile("对话消息", stats.messages.toString(), Modifier.weight(1f))
                    StatTile("反思次数", state.reflections.toString(), Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                val enabledTools = ToolPermissions.DEFAULT_MODES.keys.count { settings.tools.isAllowed(it) }
                KeyValueRow("已启用工具", enabledTools.toString() + " 个")
                KeyValueRow("人格演化", if (settings.agent.evolutionEnabled) "开启（变化有界）" else "关闭")
            }
        }
        item {
            SectionCard("快捷入口") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("插件部署", onOpenPlugin, Modifier.weight(1f))
                    SecondaryButton("工具权限", onOpenTools, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("运行日志", onOpenLogs, Modifier.weight(1f))
                    SecondaryButton("模拟聊天", onOpenSimulator, Modifier.weight(1f))
                }
            }
        }
        if (!engineOk) {
            item {
                SectionCard("开始使用") {
                    Text("还没有配置大模型。请到「模型」页填写 API Key 与模型名称。", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium, color = WcaiAmber)
                    Spacer(Modifier.height(8.dp))
                    Text("然后到「设置 → 插件部署」一键部署 WAuxiliary 插件。", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
            }
        }
        item {
            SectionCard("最近日志") {
                if (logs.isEmpty()) {
                    Text("暂无日志", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    logs.take(4).forEach { line ->
                        Text(line, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    }
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("查看全部日志", onOpenLogs, Modifier.fillMaxWidth())
            }
        }
    }
}
