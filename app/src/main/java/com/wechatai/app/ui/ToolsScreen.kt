package com.wechatai.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiDivider
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

private data class ToolDef(val id: String, val title: String, val desc: String)

private val TOOL_DEFS = listOf(
    ToolDef("memory_search", "检索记忆", "聊天中主动检索长期记忆（按相关度召回）"),
    ToolDef("memory_save", "写入记忆", "把重要信息主动写入长期记忆（去重合并；默认关闭，可按联系人单独开）"),
    ToolDef("time_now", "当前时间", "获取日期、时间与星期"),
    ToolDef("web_search", "联网搜索", "搜索实时信息，需要先在设置中配置搜索服务"),
    ToolDef("note_add", "添加笔记", "记录一条当前会话的备忘（会受会话记忆禁写限制）"),
    ToolDef("note_list", "查看笔记", "读出最近的个人笔记"),
    ToolDef("persona_note", "会话觉察", "记录仅限本会话的关系/相处觉察（不进入全局人格反思，受会话禁写限制）"),
)

@Composable
fun ToolsScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val audit by vm.audit.collectAsStateWithLifecycle()
    val perms = settings.tools
    val searchConfigured = settings.search.isConfigured()
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("工具权限") {
                Text(
                    "AI 只能使用这里允许的工具；未授权工具会被直接拒绝并记录审计日志。后台场景没有「确认」交互，因此只有「关闭/自动执行」两档。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "「写入记忆」默认关闭（防被对话诱导固化记忆）。打开后仍可在「联系人档案 → 记忆权限」对单个联系人或群单独禁止；" +
                        "关闭的会话无论全局如何都不会写入记忆，也不会自动巩固。",
                    style = MaterialTheme.typography.bodySmall, color = WcaiMuted,
                )
                Spacer(Modifier.height(6.dp))
                TOOL_DEFS.forEach { t ->
                    SwitchRow(
                        title = t.title,
                        subtitle = t.desc + if (t.id == "web_search" && !searchConfigured) "（尚未配置搜索服务）" else "",
                        checked = perms.isAllowed(t.id),
                        onCheckedChange = { on -> vm.toggleTool(t.id, on) },
                    )
                    HorizontalDivider(color = WcaiDivider)
                }
            }
        }
        item {
            SectionCard("调用审计（最近 60 条）") {
                if (audit.isEmpty()) {
                    Text("暂无工具调用", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    audit.take(60).forEach { a ->
                        Column(Modifier.padding(vertical = 3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(a.tool, style = MaterialTheme.typography.bodyMedium, color = if (a.ok) WcaiGreen else WcaiRed)
                                Text(vm.formatTime(a.createdAt) + " · " + a.durationMs + "ms", style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
                            }
                            if (a.args.isNotBlank()) Text("参数: " + a.args.take(160), style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                            if (a.resultSummary.isNotBlank()) Text("结果: " + a.resultSummary.take(160), style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                        }
                        HorizontalDivider(color = WcaiDivider)
                    }
                }
            }
        }
    }
}