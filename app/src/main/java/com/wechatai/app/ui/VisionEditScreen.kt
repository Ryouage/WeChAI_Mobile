package com.wechatai.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ModelProfileEntry
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LoadingRow
import com.wechatai.app.ui.components.OptionButton
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed

/**
 * 视觉改版（2026-11-28）：视觉模型编辑页，UI 复用 ModelEditScreen 的结构。
 * 接口与密钥（格式/URL/Key/备注）+ 模型列表（获取后单选勾选）+ 视觉最大 Tokens；
 * 只保存 vision.provider / vision.maxTokens，不改动 enabled/consent（开关在第一级页面）。
 */
@Composable
fun VisionEditScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val fetch by vm.modelFetchState.collectAsStateWithLifecycle()
    val test by vm.testState.collectAsStateWithLifecycle()
    val vision = settings.vision
    var apiFormat by remember { mutableStateOf(vision.provider.type) }
    var apiKey by remember { mutableStateOf(vision.provider.apiKey) }
    var baseUrl by remember { mutableStateOf(vision.provider.baseUrl) }
    var note by remember { mutableStateOf(if (vision.provider.name == "视觉模型") "" else vision.provider.name) }
    var selectedModel by remember { mutableStateOf(vision.provider.model.takeIf { it.isNotBlank() }) }
    var maxTokens by remember { mutableStateOf(vision.maxTokens.toString()) }

    val fetchedById = remember(fetch.models) { fetch.models.associateBy { it.id } }
    // 展示列表 = 已拉取的模型 ∪ 当前已选模型（拉取失败/模型下线时，已选项仍可见可取消）
    val displayModels = remember(fetch.models, selectedModel) {
        (fetch.models.map { it.id } + listOfNotNull(selectedModel)).distinct().sorted()
    }

    fun currentProvider(): ProviderConfig = ProviderConfig(
        type = apiFormat,
        name = note.trim().ifBlank { "视觉模型" },
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        model = selectedModel ?: "",
        temperature = 0.2,
        maxTokens = 900,
        timeoutMs = 60_000L,
    )

    /** 静默保存（不返回）；校验失败返回 false。供「保存配置」与「测试视觉」共用。 */
    fun saveIfValid(): Boolean {
        val trimmedUrl = baseUrl.trim()
        if (trimmedUrl.isBlank()) {
            vm.showToast("请先填写接口地址 (Base URL)")
            return false
        }
        if (!com.wechatai.app.core.llm.EndpointPolicy.isAllowedEndpointUrl(trimmedUrl)) {
            vm.showToast("接口地址必须使用 HTTPS（仅本机回环地址允许 HTTP）")
            return false
        }
        if (selectedModel.isNullOrBlank()) {
            vm.showToast("请勾选一个视觉模型")
            return false
        }
        vm.saveVisionProvider(currentProvider(), maxTokens.toIntOrNull() ?: 900)
        return true
    }

    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("接口与密钥") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ProviderConfig.TYPE_OPENAI to "OpenAI 兼容",
                        ProviderConfig.TYPE_ANTHROPIC to "Anthropic",
                        ProviderConfig.TYPE_GEMINI to "Gemini",
                    ).forEach { (id, label) ->
                        OptionButton(
                            label,
                            selected = apiFormat == id,
                            onClick = { apiFormat = id },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AppTextField("接口地址 (Base URL)", baseUrl, { baseUrl = it }, placeholder = "https://api.deepseek.com/v1")
                AppTextField("API Key", apiKey, { apiKey = it }, placeholder = "sk-…", isPassword = true)
                AppTextField("名称备注", note, { note = it }, placeholder = "视觉模型")
            }
        }
        item {
            SectionCard("模型列表") {
                Text(
                    "按上方填写的 Key 与接口地址从供应商拉取可用模型；视觉只需勾选一个支持图片输入的模型（如 deepseek-flash / qwen-vl / gpt-4o-mini / gemini-flash），深色 chat 模型不支持图片。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                PrimaryButton("获取模型列表", {
                    if (baseUrl.trim().isBlank()) {
                        vm.showToast("请先填写接口地址 (Base URL)")
                    } else {
                        vm.fetchModelList(apiFormat, baseUrl, apiKey)
                    }
                }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (fetch.loading) {
                    LoadingRow("正在获取模型列表…")
                } else if (fetch.error != null) {
                    Text(fetch.error!!, color = WcaiRed, style = MaterialTheme.typography.bodySmall)
                } else if (displayModels.isEmpty()) {
                    Text("尚未获取到模型列表", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
                displayModels.forEach { id ->
                    val checked = selectedModel == id
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on -> selectedModel = if (on) id else null },
                            colors = CheckboxDefaults.colors(checkedColor = WcaiAccent),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(id, style = MaterialTheme.typography.bodyMedium)
                            if (checked) {
                                val ctx = fetchedById[id]?.contextTokens?.takeIf { it > 0 }
                                Text(
                                    "已选" + (ctx?.let { " · 上下文 " + ModelProfileEntry.formatContext(it) + "（预填信息，仅供参考）" } ?: ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = WcaiMuted,
                                )
                            }
                        }
                    }
                }
            }
        }
        item {
            SectionCard("视觉参数") {
                AppTextField(
                    "视觉最大 Tokens",
                    maxTokens,
                    { maxTokens = it.filter { c -> c.isDigit() } },
                    keyboardType = KeyboardType.Number,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton("DeepSeek Flash 预设", {
                    apiFormat = ProviderConfig.TYPE_OPENAI
                    baseUrl = "https://api.deepseek.com/v1"
                    selectedModel = "deepseek-flash"
                }, Modifier.fillMaxWidth())
                Text(
                    "deepseek-flash 带推理，视觉最大 Tokens 建议 ≥900，过小会导致描述为空。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("保存配置", {
                    if (saveIfValid()) onBack()
                }, Modifier.weight(1f))
                SecondaryButton("测试视觉", {
                    if (saveIfValid()) vm.testVisionConnection()
                }, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            if (test.testing) {
                LoadingRow("正在连接…")
            } else if (test.ok != null) {
                Text(test.message, color = if (test.ok == true) WcaiGreen else WcaiRed, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "保存后回到上一页，用「启用视觉」开关控制是否识别图片；开启即表示同意把图片上传到你配置的视觉 API。",
                style = MaterialTheme.typography.bodySmall,
                color = WcaiMuted,
            )
        }
    }
}
