package com.wechatai.app.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ModelProfileEntry
import com.wechatai.app.core.config.ModelProviderProfile
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.EmptyHint
import com.wechatai.app.ui.components.LabeledSlider
import com.wechatai.app.ui.components.LoadingRow
import com.wechatai.app.ui.components.OptionButton
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

/** 接口格式展示名（第一级列表副标题 / 编辑页共用） */
internal fun apiFormatLabel(format: String): String = when (format) {
    ProviderConfig.TYPE_ANTHROPIC -> "Anthropic"
    ProviderConfig.TYPE_GEMINI -> "Gemini"
    else -> "OpenAI 兼容"
}

@Composable
fun ModelScreen(vm: MainViewModel, onOpenEdit: (String) -> Unit, onOpenVisionEdit: () -> Unit, onOpenAsrEdit: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val test by vm.testState.collectAsStateWithLifecycle()
    // 生成参数为全局卡片，作用于「当前使用中」的 settings.provider
    var temperature by remember { mutableStateOf(settings.provider.temperature.toFloat()) }
    var maxTokens by remember { mutableStateOf(settings.provider.maxTokens.toString()) }
    LaunchedEffect(settings.provider) {
        temperature = settings.provider.temperature.toFloat()
        maxTokens = settings.provider.maxTokens.toString()
    }
    fun saveGenParams() {
        vm.updateSettings {
            it.copy(
                provider = it.provider.copy(
                    temperature = temperature.toDouble(),
                    maxTokens = maxTokens.toIntOrNull() ?: 800,
                ),
            )
        }
        vm.showToast("生成参数已保存")
    }
    /** 语音 ASR（2026-11-29）：把当前语言模型的接口/Key 拷贝为 ASR 配置（模型需 ASR 端，如 whisper-1；provider 侧仅 baseUrl/apiKey 有效） */
    fun reuseMainProviderForAsr() {
        val p = settings.provider
        if (p.baseUrl.isBlank() || p.apiKey.isBlank()) {
            vm.showToast("语言模型尚未配置，无法复用")
            return
        }
        vm.updateSettings {
            it.copy(
                asr = it.asr.copy(
                    provider = ProviderConfig(
                        type = ProviderConfig.TYPE_OPENAI,
                        name = "语音识别模型",
                        baseUrl = p.baseUrl,
                        apiKey = p.apiKey,
                        model = "whisper-1",
                    ),
                ),
            )
        }
        vm.showToast("已复用语言模型接口与 Key；模型名已预置 whisper-1，请在编辑页确认")
        vm.refresh()
    }

    /** 视觉改版：把当前语言模型的接口/Key/模型拷贝为视觉配置（保留视觉侧 temperature/maxTokens/timeout 默认值） */
    fun reuseMainProviderForVision() {
        val p = settings.provider
        if (!p.isConfigured()) {
            vm.showToast("语言模型尚未配置，无法复用")
            return
        }
        vm.updateSettings {
            it.copy(
                vision = it.vision.copy(
                    provider = ProviderConfig(
                        type = p.type,
                        name = "视觉模型",
                        baseUrl = p.baseUrl,
                        apiKey = p.apiKey,
                        model = p.model,
                        temperature = 0.2,
                        maxTokens = 900,
                        timeoutMs = 60_000L,
                    ),
                ),
            )
        }
        vm.showToast("已复用语言模型配置；深色 chat 模型不支持图片，请在编辑页确认模型名")
        vm.refresh()
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("语言模型") {
                if (settings.modelProfiles.isEmpty()) {
                    EmptyHint("暂无已保存配置\n点击「添加配置」录入接口地址与 API Key，从模型列表勾选要启用的模型")
                }
                settings.modelProfiles.forEach { p ->
                    p.models.forEach { m ->
                        val webLabel = m.webToolsLabel().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                        ProfileRow(
                            title = p.displayName() + "_" + m.displayName(),
                            subtitle = apiFormatLabel(p.apiFormat) + " · " + ModelProfileEntry.formatContext(m.contextTokens) +
                                " · 思考参数:" + m.paramsLabel() + webLabel,
                            active = isActive(settings.provider, p, m),
                            onEdit = { onOpenEdit(p.id) },
                            onActivate = { vm.activateModelProfile(p.id, m.model) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                PrimaryButton("＋ 添加配置", { onOpenEdit(ModelEditNav.NEW_PROFILE_ID) }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "点条目进入编辑；「设为使用」把该模型切换为当前对话使用的大模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
        item {
            SectionCard("生成参数") {
                LabeledSlider(
                    label = "Temperature",
                    value = temperature,
                    valueRange = 0f..2f,
                    steps = 19,
                    valueText = String.format("%.2f", temperature),
                    onValueChange = { temperature = it },
                )
                AppTextField("最大 Tokens", maxTokens, { maxTokens = it.filter { c -> c.isDigit() } }, keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("保存参数", { saveGenParams() }, Modifier.weight(1f))
                    SecondaryButton("测试连接", { vm.testConnection() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                if (test.testing) {
                    LoadingRow("正在连接…")
                } else if (test.ok != null) {
                    Text(test.message, color = if (test.ok == true) WcaiGreen else WcaiRed, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("生成参数作用于「当前使用」的模型；API Key 只保存在本机，不会上传到除所选模型服务之外的任何地方。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
            }
        }
        item {
            SectionCard("视觉模型（图片理解）") {
                Text(
                    "开启后图片/表情包会先交给视觉模型识别画面，再把识别结果提供给主模型回复。图片会上传到你配置的视觉 API（开启即表示同意），请确认隐私与费用。深色 chat 模型（如 deepseek-chat）不支持图片，请使用 deepseek-flash / qwen-vl / gpt-4o-mini / gemini-flash 等。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                val vp = settings.vision.provider
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Column(Modifier.fillMaxWidth().clickable(onClick = onOpenVisionEdit)) {
                        Text(
                            if (vp.name.isNotBlank()) vp.name else "视觉模型",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (vp.isConfigured()) apiFormatLabel(vp.type) + " · " + vp.model + " · " + settings.vision.maxTokens + " tokens"
                            else "未配置 · 点击录入接口地址与 API Key",
                            style = MaterialTheme.typography.bodySmall,
                            color = WcaiMuted,
                        )
                    }
                    SwitchRow(
                        title = "启用视觉",
                        checked = settings.vision.mergedSwitchOn,
                        onCheckedChange = { on -> vm.setVisionEnabled(on) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("复用语言模型配置", { reuseMainProviderForVision() }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "点配置行编辑视觉模型（接口/Key/模型列表）；「复用语言模型配置」把当前使用模型的接口/Key/模型拷贝为视觉配置。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
        item {
            SectionCard("语音识别（ASR）") {
                Text(
                    "开启后语音消息会先经 ASR API 转写成文字，再提供给主模型回复。语音会以 mp3 上传到你配置的 ASR API（开启即表示同意），请确认隐私与费用。需 OpenAI 兼容 audio/transcriptions 端点（如 OpenAI Whisper / Groq whisper-large-v3 / SiliconFlow Fun-ASR）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                val ap = settings.asr.provider
                Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Column(Modifier.fillMaxWidth().clickable(onClick = onOpenAsrEdit)) {
                        Text(
                            if (ap.name.isNotBlank()) ap.name else "语音识别模型",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (ap.isConfigured()) "OpenAI 兼容 · " + ap.model + " · 单条上限 " + settings.asr.maxSeconds + " 秒"
                            else "未配置 · 点击录入接口地址与 API Key",
                            style = MaterialTheme.typography.bodySmall,
                            color = WcaiMuted,
                        )
                    }
                    SwitchRow(
                        title = "启用语音识别",
                        checked = settings.asr.mergedSwitchOn,
                        onCheckedChange = { on -> vm.setAsrEnabled(on) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                SecondaryButton("复用语言模型配置", { reuseMainProviderForAsr() }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    "点配置行编辑语音识别模型（接口/Key/模型）；「复用语言模型配置」把当前使用模型的接口/Key 拷贝为 ASR 配置（模型名需换成 ASR 模型，如 whisper-1）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
    }
}

/** 当前使用判定：格式 / 地址 / Key / 模型名 四者一致（name 是展示名，不参与比较） */
private fun isActive(provider: ProviderConfig, p: ModelProviderProfile, m: ModelProfileEntry): Boolean =
    provider.type == p.apiFormat &&
        provider.baseUrl == p.baseUrl &&
        provider.apiKey == p.apiKey &&
        provider.model == m.model

@Composable
private fun ProfileRow(title: String, subtitle: String, active: Boolean, onEdit: () -> Unit, onActivate: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).clickable(onClick = onEdit)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
        }
        // 固定宽度对齐：「设为使用/使用中」按钮按 4 字宽度统一（宽度不随内容收缩，各行列表对齐）
        OptionButton(
            if (active) "使用中" else "设为使用",
            selected = active,
            onClick = onActivate,
            modifier = Modifier.widthIn(min = 92.dp),
        )
    }
}
