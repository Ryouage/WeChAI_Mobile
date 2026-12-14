package com.wechatai.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.model.TraitVector
import com.wechatai.app.ui.components.AppSlider
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LabeledSlider
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiSurfaceVariant
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun PersonaScreen(vm: MainViewModel) {
    val persona = vm.persona.collectAsStateWithLifecycle().value ?: return
    val settings by vm.settings.collectAsStateWithLifecycle()
    val evolutions by vm.evolutions.collectAsStateWithLifecycle()
    val locked = persona.locked(settings.agent.basePersona)
    var basePersona by rememberSaveable(locked) { mutableStateOf(persona.initialPrompt ?: settings.agent.basePersona) }
    val keys = TraitVector.TRAIT_LABELS.keys.toList()
    var scores by rememberSaveable(locked) {
        mutableStateOf(IntArray(keys.size) { (persona.traits.get(keys[it]) * 100).roundToInt() })
    }
    var extracting by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    if (confirmReset && locked) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("重置人格？") },
            text = { Text("将清除人格演化历史和反思计数，八项性格恢复默认值。原提示词保留为草稿，重新保存前不生效。聊天、记忆和联系人关系不变。此操作无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    vm.changePersona("", null)
                }) { Text("确认重置") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("取消") } },
        )
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("人格状态", style = MaterialTheme.typography.titleLarge)
                        if (locked) {
                            Text("第 " + persona.version + " 版 · " + vm.formatTime(persona.updatedAt) + " 更新", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                        }
                    }
                    if (locked) {
                        Text(
                            if (settings.agent.evolutionEnabled) "演化中" else "固定",
                            color = if (settings.agent.evolutionEnabled) WcaiGreen else WcaiMuted,
                        )
                    } else {
                        PrimaryButton("保存", {
                            val traits = TraitVector(keys.indices.associate { keys[it] to scores[it] / 100.0 })
                            vm.changePersona(basePersona, traits)
                        }, enabled = !extracting)
                    }
                }
                if (!locked) {
                    Text("保存后将锁定提示词和八项分数，重置人格后可重新编辑。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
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
            SectionCard(if (locked) "初始人设 · 已锁定" else "初始人设") {
                if (locked) {
                    Text(persona.activePrompt(settings.agent.basePersona).ifBlank { "使用默认人设" })
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("重置人格", { confirmReset = true }, Modifier.fillMaxWidth())
                } else {
                    AppTextField(
                        label = "人格提示词（可选）",
                        value = basePersona,
                        onValueChange = { basePersona = it },
                        singleLine = false,
                        minLines = 4,
                        placeholder = "例如：有点毒舌但内心温柔…",
                    )
                    Text("提取时仅把提示词提交给当前语言模型。结果可继续微调。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    SecondaryButton(if (extracting) "提取中…" else "从提示词提取性格", {
                        val input = basePersona
                        if (!settings.provider.isConfigured()) {
                            vm.showToast("请先配置语言模型")
                        } else {
                            extracting = true
                            scope.launch {
                                try {
                                    val result = vm.extractTraits(input)
                                    when {
                                        input != basePersona -> vm.showToast("提示词已修改，请重新提取")
                                        result == null -> vm.showToast("提取失败或分数不完整，原分数已保留")
                                        else -> scores = IntArray(keys.size) { (result.get(keys[it]) * 100).roundToInt() }
                                    }
                                } finally {
                                    extracting = false
                                }
                            }
                        }
                    }, Modifier.fillMaxWidth(), !extracting && basePersona.isNotBlank())
                }
            }
        }
        if (!locked) {
            item {
                SectionCard("性格特征（0~100）") {
                    val scoreWidth = with(LocalDensity.current) { 32.sp.toDp() }
                    keys.forEachIndexed { i, key ->
                        val label = TraitVector.TRAIT_LABELS.getValue(key)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            AppSlider(
                                label = label,
                                value = scores[i].toFloat(),
                                onValueChange = { value ->
                                    scores = scores.copyOf().also { it[i] = value.roundToInt() }
                                },
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                enabled = !extracting,
                                valueRange = 0f..100f,
                                steps = 99,
                            )
                            Text(
                                scores[i].toString(),
                                modifier = Modifier.widthIn(min = scoreWidth),
                                style = MaterialTheme.typography.bodyMedium,
                                color = WcaiGreen,
                                textAlign = TextAlign.End,
                            )
                        }
                    }
                }
            }
        } else item {
            SectionCard("性格特征（0~100）") {
                TraitVector.TRAIT_LABELS.forEach { (key, label) ->
                    val v = persona.traits.get(key)
                    Column(Modifier.padding(vertical = 3.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                            Text((v * 100).roundToInt().toString(), style = MaterialTheme.typography.bodySmall, color = WcaiGreen)
                        }
                        LinearProgressIndicator(
                            progress = { v.toFloat() },
                            modifier = Modifier.fillMaxWidth().height(6.dp).padding(top = 2.dp),
                            color = WcaiAccent,
                            trackColor = WcaiSurfaceVariant,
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
            RelationshipCard(vm, settings.relationships)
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
                    PrimaryButton("立即反思", { vm.triggerReflection() }, Modifier.weight(1f), locked)
                    SecondaryButton("刷新", { vm.refresh() }, Modifier.weight(1f))
                }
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
