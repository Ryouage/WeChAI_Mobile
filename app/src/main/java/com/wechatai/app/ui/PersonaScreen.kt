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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.model.TraitVector
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LabeledSlider
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun PersonaScreen(vm: MainViewModel) {
    val persona by vm.persona.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val evolutions by vm.evolutions.collectAsStateWithLifecycle()
    var basePersona by remember { mutableStateOf(settings.agent.basePersona) }
    LaunchedEffect(settings.agent.basePersona) { basePersona = settings.agent.basePersona }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("人格状态", style = MaterialTheme.typography.titleLarge)
                        Text("第 " + persona.version + " 版 · " + vm.formatTime(persona.updatedAt) + " 更新", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    }
                    Text(if (settings.agent.evolutionEnabled) "演化中" else "固定", color = if (settings.agent.evolutionEnabled) WcaiGreen else WcaiMuted)
                }
                if (persona.selfNarrative.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text("历史自我叙事（仅本地展示）", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    Text(persona.selfNarrative, style = MaterialTheme.typography.bodyMedium)
                }
                if (persona.style.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text("历史表达风格（仅本地展示）", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    Text(persona.style, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            SectionCard("性格特征（0~100）") {
                TraitVector.TRAIT_LABELS.forEach { (key, label) ->
                    val v = persona.traits.get(key)
                    Column(Modifier.padding(vertical = 3.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                            Text((v * 100).toInt().toString(), style = MaterialTheme.typography.bodySmall, color = WcaiGreen)
                        }
                        LinearProgressIndicator(
                            progress = { v.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp),
                            color = WcaiGreen,
                            trackColor = Color(0xFF1F2A3A),
                        )
                    }
                }
            }
        }
        item {
            SectionCard("价值观与边界") {
                Text("坚守原则", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                persona.values.forEach { Text("· " + it, style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(8.dp))
                Text("安全边界（不可被演化改写）", style = MaterialTheme.typography.bodySmall, color = WcaiAmber)
                persona.boundaries.forEach { Text("· " + it, style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item {
            SectionCard("演化设置") {
                SwitchRow(
                    title = "允许人格与关系自主演化",
                    subtitle = "随聊天积累缓慢变化；关闭后人格固定",
                    checked = settings.agent.evolutionEnabled,
                    onCheckedChange = { on -> vm.updateSettings { it.copy(agent = it.agent.copy(evolutionEnabled = on)) } },
                )
                LabeledSlider(
                    label = "演化速率",
                    value = settings.agent.evolutionRate.toFloat(),
                    valueRange = 0f..2f,
                    steps = 3,
                    valueText = String.format("%.1fx", settings.agent.evolutionRate),
                    onValueChange = { v -> vm.updateSettings { it.copy(agent = it.agent.copy(evolutionRate = v.toDouble())) } },
                )
                LabeledSlider(
                    label = "反思间隔（巩固次数）",
                    value = settings.agent.reflectionEveryTurns.toFloat(),
                    valueRange = 5f..60f,
                    steps = 10,
                    valueText = settings.agent.reflectionEveryTurns.toString(),
                    onValueChange = { v -> vm.updateSettings { it.copy(agent = it.agent.copy(reflectionEveryTurns = v.toInt())) } },
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("立即反思", { vm.triggerReflection() }, Modifier.weight(1f))
                    SecondaryButton("刷新", { vm.refresh() }, Modifier.weight(1f))
                }
            }
        }
        item {
            SectionCard("初始人设（可选）") {
                Text(
                    "可以只写一两句，剩下的交给 AI 在聊天中自然形成。留空则使用默认的自然真诚基线。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField(
                    label = "人格提示词",
                    value = basePersona,
                    onValueChange = { basePersona = it },
                    singleLine = false,
                    minLines = 4,
                    placeholder = "例如：你是一个有点毒舌但内心温柔的年轻人…",
                )
                Spacer(Modifier.height(8.dp))
                PrimaryButton("保存人设", {
                    vm.updateSettings { it.copy(agent = it.agent.copy(basePersona = basePersona.trim())) }
                    vm.showToast("人设已保存")
                }, Modifier.fillMaxWidth())
            }
        }
        item {
            SectionCard("人格演化历史") {
                if (evolutions.isEmpty()) {
                    Text("暂无演化记录", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    evolutions.take(10).forEach { e ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text("v" + e.version + " · " + vm.formatTime(e.createdAt), style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
                            Text(e.reason.ifBlank { "（无理由）" }, style = MaterialTheme.typography.bodySmall, color = WcaiAmber)
                            Text(e.afterText, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                        }
                    }
                }
            }
        }
    }
}
