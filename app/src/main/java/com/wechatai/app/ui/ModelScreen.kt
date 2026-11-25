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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LabeledSlider
import com.wechatai.app.ui.components.LoadingRow
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

@Composable
fun ModelScreen(vm: MainViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val test by vm.testState.collectAsStateWithLifecycle()
    var type by remember { mutableStateOf(settings.provider.type) }
    var name by remember { mutableStateOf(settings.provider.name) }
    var baseUrl by remember { mutableStateOf(settings.provider.baseUrl) }
    var apiKey by remember { mutableStateOf(settings.provider.apiKey) }
    var model by remember { mutableStateOf(settings.provider.model) }
    var temperature by remember { mutableStateOf(settings.provider.temperature.toFloat()) }
    var maxTokens by remember { mutableStateOf(settings.provider.maxTokens.toString()) }
    var presetOpen by remember { mutableStateOf(false) }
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
        type = settings.provider.type
        name = settings.provider.name
        baseUrl = settings.provider.baseUrl
        apiKey = settings.provider.apiKey
        model = settings.provider.model
        temperature = settings.provider.temperature.toFloat()
        maxTokens = settings.provider.maxTokens.toString()
    }
    fun save() {
        val cfg = ProviderConfig(
            type = type,
            name = name,
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            model = model.trim(),
            temperature = temperature.toDouble(),
            maxTokens = maxTokens.toIntOrNull() ?: 800,
            timeoutMs = settings.provider.timeoutMs,
        )
        vm.updateSettings { it.copy(provider = cfg) }
        vm.showToast("模型配置已保存")
        vm.refresh()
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
            timeoutMs = settings.vision.timeoutMs,
        )
        vm.updateSettings { it.copy(vision = cfg) }
        vm.showToast("视觉模型配置已保存")
        vm.refresh()
    }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("提供商") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(name.ifBlank { "选择预设" }, { presetOpen = true }, Modifier.weight(1f))
                }
                DropdownMenu(expanded = presetOpen, onDismissRequest = { presetOpen = false }) {
                    ProviderConfig.PRESETS.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(p.name + (if (p.model.isNotBlank()) " · " + p.model else "")) },
                            onClick = {
                                presetOpen = false
                                type = p.type
                                name = p.name
                                baseUrl = p.baseUrl
                                model = p.model
                            },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ProviderConfig.TYPE_OPENAI to "OpenAI 兼容",
                        ProviderConfig.TYPE_ANTHROPIC to "Anthropic",
                        ProviderConfig.TYPE_GEMINI to "Gemini",
                    ).forEach { (id, label) ->
                        SecondaryButton(
                            (if (type == id) "● " else "") + label,
                            { type = id },
                            Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AppTextField("配置名称", name, { name = it }, placeholder = "DeepSeek")
                AppTextField("接口地址 (Base URL)", baseUrl, { baseUrl = it }, placeholder = "https://api.deepseek.com/v1")
                AppTextField("API Key", apiKey, { apiKey = it }, placeholder = "sk-…", isPassword = true)
                AppTextField("模型名称", model, { model = it }, placeholder = "deepseek-chat")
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
                    PrimaryButton("保存配置", { save() }, Modifier.weight(1f))
                    SecondaryButton("测试连接", { save(); vm.testConnection() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                if (test.testing) {
                    LoadingRow("正在连接…")
                } else if (test.ok != null) {
                    Text(test.message, color = if (test.ok == true) WcaiGreen else WcaiRed, style = MaterialTheme.typography.bodySmall)
                } else {
                    Text("提示：API Key 只保存在本机，不会上传到除所选模型服务之外的任何地方。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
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
                        visionType = type
                        visionBaseUrl = baseUrl
                        visionApiKey = apiKey
                        visionModel = model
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
