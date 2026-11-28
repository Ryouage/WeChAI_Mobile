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
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LabeledSlider
import com.wechatai.app.ui.components.LoadingRow
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.EmptyHint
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
fun ModelScreen(vm: MainViewModel, onOpenEdit: (String) -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val test by vm.testState.collectAsStateWithLifecycle()
    // 生成参数为全局卡片，作用于「当前使用中」的 settings.provider
    var temperature by remember { mutableStateOf(settings.provider.temperature.toFloat()) }
    var maxTokens by remember { mutableStateOf(settings.provider.maxTokens.toString()) }
    var visionEnabled by remember { mutableStateOf(settings.vision.enabled) }
    var visionConsent by remember { mutableStateOf(settings.vision.consent) }
    var visionType by remember { mutableStateOf(settings.vision.provider.type) }
    var visionBaseUrl by remember { mutableStateOf(settings.vision.provider.baseUrl) }
    var visionApiKey by remember { mutableStateOf(settings.vision.provider.apiKey) }
    var visionModel by remember { mutableStateOf(settings.vision.provider.model) }
    var visionMaxTokens by remember { mutableStateOf(settings.vision.maxTokens.toString()) }
    LaunchedEffect(settings.vision) {
        visionEnabled = settings.vision.enabled
        visionConsent = settings.vision.consent
        visionType = settings.vision.provider.type
        visionBaseUrl = settings.vision.provider.baseUrl
        visionApiKey = settings.vision.provider.apiKey
        visionModel = settings.vision.provider.model
        visionMaxTokens = settings.vision.maxTokens.toString()
    }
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
    fun saveVision() {
        val cfg = VisionConfig(
            enabled = visionEnabled,
            consent = visionConsent,
            provider = ProviderConfig(
                type = visionType,
                name = "视觉模型",
                baseUrl = visionBaseUrl.trim(),
                apiKey = visionApiKey.trim(),
                model = visionModel.trim(),
                temperature = 0.2,
                maxTokens = 900,
                timeoutMs = 60_000L,
            ),
            maxTokens = visionMaxTokens.toIntOrNull() ?: 900,
        )
        vm.updateSettings { it.copy(vision = cfg) }
        vm.showToast("视觉模型配置已保存")
        vm.refresh()
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("语言模型") {
                if (settings.modelProfiles.isEmpty()) {
                    EmptyHint("暂无已保存配置\n点击「添加配置」录入接口地址与 API Key，从模型列表勾选要启用的模型")
                }
                settings.modelProfiles.forEach { p ->
                    p.models.forEach { m ->
                        ProfileRow(
                            title = p.displayName() + "_" + m.displayName(),
                            subtitle = apiFormatLabel(p.apiFormat) + " · " + ModelProfileEntry.formatContext(m.contextTokens) +
                                " · 思考参数:" + m.paramsLabel(),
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
                    "开启并同意后，图片消息会先交给视觉模型识别画面，再把识别结果提供给主模型回复。图片会上传到你配置的视觉 API，请确认隐私与费用。深色 chat 模型（如 deepseek-chat）不支持图片，请使用 deepseek-flash / qwen-vl / gpt-4o-mini / gemini-flash 等。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton((if (visionEnabled) "● " else "") + "启用视觉", { visionEnabled = !visionEnabled }, Modifier.weight(1f))
                    SecondaryButton((if (visionConsent) "● " else "") + "同意上传图片", { visionConsent = !visionConsent }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("复用上方配置", {
                        visionType = settings.provider.type
                        visionBaseUrl = settings.provider.baseUrl
                        visionApiKey = settings.provider.apiKey
                        visionModel = settings.provider.model
                    }, Modifier.weight(1f))
                    SecondaryButton("DeepSeek Flash", {
                        visionType = ProviderConfig.TYPE_OPENAI
                        visionBaseUrl = "https://api.deepseek.com/v1"
                        visionModel = "deepseek-flash"
                    }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ProviderConfig.TYPE_OPENAI to "OpenAI 兼容",
                        ProviderConfig.TYPE_ANTHROPIC to "Anthropic",
                        ProviderConfig.TYPE_GEMINI to "Gemini",
                    ).forEach { (id, label) ->
                        SecondaryButton(
                            (if (visionType == id) "● " else "") + label,
                            { visionType = id },
                            Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AppTextField("视觉接口地址 (Base URL)", visionBaseUrl, { visionBaseUrl = it }, placeholder = "https://api.deepseek.com/v1")
                AppTextField("视觉 API Key", visionApiKey, { visionApiKey = it }, placeholder = "sk-…", isPassword = true)
                AppTextField("视觉模型名称", visionModel, { visionModel = it }, placeholder = "deepseek-flash")
                AppTextField("视觉最大 Tokens", visionMaxTokens, { visionMaxTokens = it.filter { c -> c.isDigit() } }, keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("保存视觉配置", { saveVision() }, Modifier.weight(1f))
                    SecondaryButton("测试视觉", { saveVision(); vm.testVisionConnection() }, Modifier.weight(1f))
                }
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
        SecondaryButton(if (active) "● 使用中" else "设为使用", onActivate)
    }
}
