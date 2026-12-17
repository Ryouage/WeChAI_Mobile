package com.wechatai.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiMuted

/**
 * 语音 ASR 编辑页（2026-11-29 语音 ASR V1）：复用 VisionEditScreen 结构。
 * 接口与密钥（OpenAI 兼容格式固定：仅 Base URL / API Key / 名称备注）+ ASR 参数（单条语音上限秒数）+ 两个预设；
 * 只保存 asr.provider / asr.maxSeconds，不改动 enabled/consent（开关在第一级页面）。
 */
@Composable
fun AsrEditScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val asr = settings.asr
    var baseUrl by remember { mutableStateOf(asr.provider.baseUrl) }
    var apiKey by remember { mutableStateOf(asr.provider.apiKey) }
    var note by remember { mutableStateOf(if (asr.provider.name == "语音识别模型") "" else asr.provider.name) }
    var model by remember { mutableStateOf(asr.provider.model) }
    var maxSeconds by remember { mutableStateOf(asr.maxSeconds.toString()) }

    fun currentProvider(): ProviderConfig = ProviderConfig(
        type = ProviderConfig.TYPE_OPENAI,
        name = note.trim().ifBlank { "语音识别模型" },
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        model = model.trim(),
    )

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
        if (model.trim().isBlank()) {
            vm.showToast("请填写 ASR 模型名（如 whisper-1）")
            return false
        }
        vm.saveAsrProvider(currentProvider(), maxSeconds.toIntOrNull() ?: 60)
        return true
    }

    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard("接口与密钥") {
                Text(
                    "ASR 走 OpenAI 兼容 audio/transcriptions 端点：Base URL 填到 /v1（如 https://api.openai.com/v1），系统自动拼接 /audio/transcriptions。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                Spacer(Modifier.height(8.dp))
                AppTextField("接口地址 (Base URL)", baseUrl, { baseUrl = it }, placeholder = "https://api.openai.com/v1")
                AppTextField("API Key", apiKey, { apiKey = it }, placeholder = "sk-…", isPassword = true)
                AppTextField("名称备注", note, { note = it }, placeholder = "语音识别模型")
                AppTextField("ASR 模型名", model, { model = it }, placeholder = "whisper-1")
            }
        }
        item {
            SectionCard("转写参数") {
                AppTextField(
                    "单条语音上限（秒，超限回落占位不转写）",
                    maxSeconds,
                    { maxSeconds = it.filter { c -> c.isDigit() } },
                    keyboardType = KeyboardType.Number,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("保存配置", {
                        if (saveIfValid()) onBack()
                    }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                SecondaryButton("OpenAI Whisper 预设", {
                    baseUrl = "https://api.openai.com/v1"
                    model = "whisper-1"
                }, Modifier.fillMaxWidth())
                SecondaryButton("Groq whisper-large-v3 预设", {
                    baseUrl = "https://api.groq.com/openai/v1"
                    model = "whisper-large-v3"
                }, Modifier.fillMaxWidth())
                Text(
                    "语音以 mp3 上传到该 ASR API；费用与隐私自担。转写失败/超限时语音按占位处理（AI 会礼貌请求对方打字说明）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
    }
}
