package com.wechatai.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.ui.components.KeyValueRow
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SmallChip
import com.wechatai.app.ui.components.StatTile
import com.wechatai.app.ui.theme.TwilightBanner
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed
import com.wechatai.app.ui.theme.WcaiSurface
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun HomeScreen(
    vm: MainViewModel,
    onOpenRules: () -> Unit,
    onOpenSimulator: () -> Unit,
    onOpenPlugin: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenLogs: () -> Unit,
) {
    val state by vm.engineState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val stats by vm.stats.collectAsStateWithLifecycle()
    val logs by vm.logs.collectAsStateWithLifecycle()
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
            ReplyBanner(engineLabel, engineColor, !settings.paused) { vm.setPaused(!it) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("运行日志", onOpenLogs, Modifier.weight(1f))
                SecondaryButton("触发规则", onOpenRules, Modifier.weight(1f))
            }
        }
        item {
            val activity by vm.container.pluginActivity.collectAsStateWithLifecycle()
            val presence = currentPluginPresence(activity, state.bridgeRunning)
            Text("运行状态", Modifier.padding(top = 16.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusTile(Icons.Outlined.CheckCircle, "后台服务", if (state.serviceRunning) "运行中" else "未运行",
                    Modifier.weight(1f), if (state.serviceRunning) WcaiText else WcaiAmber)
                StatusTile(Icons.Outlined.Email, "微信插件", presence.status.label,
                    Modifier.weight(1f), presence.status.displayColor)
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusTile(Icons.Outlined.Build, "桥接服务", if (state.bridgeRunning) "运行中" else "未启动",
                    Modifier.weight(1f), if (state.bridgeRunning) WcaiText else WcaiRed)
                StatusTile(Icons.Outlined.Refresh, "最近延迟",
                    if (state.lastLatencyMs > 0) "${state.lastLatencyMs} ms" else "暂无记录", Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("今日回复", stats.repliesToday.toString(), Modifier.weight(1f))
                    StatTile("记忆条数", stats.memories.toString(), Modifier.weight(1f))
                    StatTile("联系人", stats.contacts.toString(), Modifier.weight(1f))
                }
            }
            SectionCard("连接详情") {
                KeyValueRow("桥接地址", if (state.bridgeRunning) "127.0.0.1:${state.port}" else "未启动")
                PluginTimingRows(presence)
                if (state.pluginLoginWxid.isNotBlank()) KeyValueRow("上次登录微信", state.pluginLoginWxid)
                KeyValueRow("已配对账号", state.pairedLoginWxid.ifBlank { "未配对" })
                KeyValueRow("插件/微信版本", (state.pluginVer.ifBlank { "-" }) + " / " + (state.pluginHostVer.ifBlank { "-" }))
                KeyValueRow("大模型", settings.provider.name + " · " + settings.provider.model)
                if (state.pairedLoginWxid.isBlank() && state.pluginLoginWxid.isNotBlank() &&
                    (stats.messages > 0 || stats.memories > 0 || stats.contacts > 0 || state.accountMismatch)
                ) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "检测到历史数据尚未绑定账号，自动回复与同步已暂停。请确认当前登录微信归属该历史数据后再绑定。",
                        style = MaterialTheme.typography.bodySmall,
                        color = WcaiAmber,
                    )
                    Spacer(Modifier.height(6.dp))
                    PrimaryButton("确认绑定当前账号", { vm.confirmLegacyPairing(state.pluginLoginWxid) }, Modifier.fillMaxWidth())
                } else if (state.accountMismatch && state.pairedLoginWxid.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "当前登录微信与已配对账号不一致，自动回复与同步已拦截。如需切换账号，请先在设置中清空数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = WcaiRed,
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (state.serviceRunning) {
                    SecondaryButton("停止服务", { vm.stopService() }, Modifier.fillMaxWidth())
                } else {
                    PrimaryButton("启动后台服务", { vm.startService() }, Modifier.fillMaxWidth())
                }
            }
        }
        item {
            SectionCard("记忆与人格") {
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
                SecondaryButton("模拟聊天", onOpenSimulator, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("插件部署", onOpenPlugin, Modifier.weight(1f))
                    SecondaryButton("工具权限", onOpenTools, Modifier.weight(1f))
                }
            }
        }
        if (!engineOk) {
            item {
                SectionCard("开始使用") {
                    Text("还没有配置大模型。请到「模型」页填写 API Key 与模型名称。", style = MaterialTheme.typography.bodyMedium, color = WcaiAmber)
                    Spacer(Modifier.height(8.dp))
                    Text("然后到「设置 → 插件部署」一键部署 WAuxiliary 插件。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
            }
        }
        item {
            SectionCard("最近日志") {
                if (logs.isEmpty()) {
                    Text("暂无日志", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    logs.take(4).forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    }
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("查看全部日志", onOpenLogs, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ReplyBanner(status: String, statusColor: Color, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 140.dp)
            .clip(MaterialTheme.shapes.large)
            .drawBehind {
                drawRect(TwilightBanner)
                val glow = Offset(size.width * .88f, size.height * 1.18f)
                drawRect(Brush.radialGradient(
                    listOf(Color(0xFFF69FC7), Color(0xFF8368FF), Color.Transparent),
                    center = glow, radius = size.width * .54f,
                ))
                val center = Offset(size.width - 54.dp.toPx(), size.height * .68f)
                for (radius in listOf(68, 80, 92)) {
                    drawCircle(Color.White.copy(alpha = if (radius == 68) .28f else .1f),
                        radius.dp.toPx(), center, style = Stroke(1.dp.toPx()))
                }
            }
            .padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            SmallChip(status, statusColor)
            Spacer(Modifier.height(8.dp))
            Text("自动回复", style = MaterialTheme.typography.headlineSmall, color = Color.White)
            Text(if (enabled) "已开启 · 按触发规则回复" else "已暂停 · 不自动回复消息",
                style = MaterialTheme.typography.bodySmall, color = WcaiText)
        }
        Switch(
            checked = enabled, onCheckedChange = onChange,
            modifier = Modifier.semantics { contentDescription = "自动回复" },
            colors = SwitchDefaults.colors(
                checkedTrackColor = Color(0xFFC3FFE6),
                checkedThumbColor = Color(0xFF125B52),
            ),
        )
    }
}

@Composable
private fun StatusTile(icon: ImageVector, label: String, value: String, modifier: Modifier, color: Color = WcaiText) {
    Column(modifier.background(WcaiSurface, MaterialTheme.shapes.large).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = WcaiAccent, modifier = Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        }
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = color)
    }
}
