package com.wechatai.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.wechatai.app.core.config.ModelPresets
import com.wechatai.app.core.config.ModelProfileEntry
import com.wechatai.app.core.config.ModelProviderProfile
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ThinkingParams
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.LoadingRow
import com.wechatai.app.ui.components.OptionButton
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.components.SwitchRow
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiRed
import com.wechatai.app.ui.theme.WcaiText
import java.util.UUID

/** AppRoot 二级页参数：新增配置时传该值 */
object ModelEditNav {
    const val NEW_PROFILE_ID = "new"
}

/**
 * 模型页改版（2026-11-28）：添加/编辑供应商配置页。
 * 接口格式选项框 + API Key + Base URL + 供应商名称备注 + 获取模型列表；
 * 勾选模型后上下文与思考等级由 ModelPresets 预填，可在「修改窗口」调整。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelEditScreen(vm: MainViewModel, profileId: String, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val fetch by vm.modelFetchState.collectAsStateWithLifecycle()
    val test by vm.testState.collectAsStateWithLifecycle()
    val existing = remember(profileId) {
        if (profileId == ModelEditNav.NEW_PROFILE_ID) null
        else settings.modelProfiles.firstOrNull { it.id == profileId }
    }
    var apiFormat by remember { mutableStateOf(existing?.apiFormat ?: ProviderConfig.TYPE_OPENAI) }
    var apiKey by remember { mutableStateOf(existing?.apiKey ?: "") }
    var baseUrl by remember { mutableStateOf(existing?.baseUrl ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var selected by remember {
        mutableStateOf<Map<String, ModelProfileEntry>>(existing?.models?.associateBy { it.model } ?: emptyMap())
    }
    var editing by remember { mutableStateOf<ModelProfileEntry?>(null) }
    var deleteConfirm by remember { mutableStateOf(false) }

    // 展示列表 = 已拉取的模型 ∪ 已勾选保存的模型（拉取失败/模型下线时，已保存项仍可见可编辑）
    val displayModels = remember(fetch.models, selected) {
        (fetch.models.map { it.id } + selected.keys).distinct().sorted()
    }
    // 勾选新模型时的预填：仅上下文（聚合真值优先）；思考参数由用户在修改窗口自主配置
    val fetchedById = remember(fetch.models) { fetch.models.associateBy { it.id } }
    fun prefillFor(id: String): ModelProfileEntry {
        val fetched = fetchedById[id]
        return ModelProfileEntry(
            model = id,
            note = "",
            contextTokens = fetched?.contextTokens?.takeIf { it > 0 } ?: ModelPresets.contextTokens(id),
        )
    }

    fun buildProvider(model: String): ProviderConfig {
        val entry = selected[model]
        return ProviderConfig(
            type = apiFormat,
            name = note.trim().ifBlank { "测试" },
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            model = model,
            thinkingParam = entry?.thinkingParam ?: "",
            reasoningEffort = entry?.reasoningEffort ?: "",
            webSearch = entry?.webSearch ?: false,
            readUrl = entry?.readUrl ?: false,
        )
    }

    fun save() {
        val trimmedUrl = baseUrl.trim()
        if (trimmedUrl.isBlank()) {
            vm.showToast("请先填写接口地址 (Base URL)")
            return
        }
        if (!com.wechatai.app.core.llm.EndpointPolicy.isAllowedEndpointUrl(trimmedUrl)) {
            vm.showToast("接口地址必须使用 HTTPS（仅本机回环地址允许 HTTP）")
            return
        }
        if (selected.isEmpty()) {
            vm.showToast("请至少勾选一个模型")
            return
        }
        val profile = ModelProviderProfile(
            id = existing?.id ?: UUID.randomUUID().toString(),
            apiFormat = apiFormat,
            note = note.trim(),
            baseUrl = trimmedUrl,
            apiKey = apiKey.trim(),
            models = selected.values.sortedBy { it.model },
        )
        vm.saveModelProfile(profile)
        onBack()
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
                AppTextField("供应商名称备注", note, { note = it }, placeholder = "DeepSeek")
            }
        }
        item {
            SectionCard("模型列表") {
                Text(
                    "按上方填写的 Key 与接口地址从供应商拉取可用模型；勾选要进入配置的模型。",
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
                    val entry = selected[id]
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = entry != null,
                            onCheckedChange = { on ->
                                selected = if (on) {
                                    selected + (id to (entry ?: prefillFor(id)))
                                } else {
                                    selected - id
                                }
                            },
                            colors = CheckboxDefaults.colors(checkedColor = WcaiAccent),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(id, style = MaterialTheme.typography.bodyMedium)
                            if (entry != null) {
                                val webLabel = entry.webToolsLabel().takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                                Text(
                                    "备注:" + entry.displayName() + " · " + ModelProfileEntry.formatContext(entry.contextTokens) +
                                        " · 思考参数:" + entry.paramsLabel() + webLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = WcaiMuted,
                                )
                            }
                        }
                        if (entry != null) {
                            TextButton(onClick = { editing = entry }) { Text("修改") }
                        }
                    }
                }
                if (displayModels.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "上下文与思考等级已按聚合元数据/预置数据填入；点「修改」可调整备注/上下文/思考等级。",
                        style = MaterialTheme.typography.bodySmall,
                        color = WcaiMuted,
                    )
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("保存配置", { save() }, Modifier.weight(1f))
                SecondaryButton(
                    "测试连接",
                    { vm.testProvider(buildProvider(selected.keys.firstOrNull() ?: "")) },
                    Modifier.weight(1f),
                )
            }
            if (existing != null) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton("删除配置", { deleteConfirm = true }, Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "保存后配置会出现在「语言模型」列表，显示为 供应商备注_模型备注。",
                style = MaterialTheme.typography.bodySmall,
                color = WcaiMuted,
            )
        }
    }

    if (editing != null) {
        val target = editing!!
        var noteText by remember(target) { mutableStateOf(target.note) }
        var ctxText by remember(target) {
            mutableStateOf(if (target.contextTokens > 0) (target.contextTokens / 1024L).toString() else "")
        }
        var thinkingParam by remember(target) { mutableStateOf(target.thinkingParam) }
        var addEffort by remember(target) { mutableStateOf(target.reasoningEffort.isNotBlank()) }
        var effortValue by remember(target) { mutableStateOf(target.reasoningEffort) }
        var webSearch by remember(target) { mutableStateOf(target.webSearch) }
        var readUrl by remember(target) { mutableStateOf(target.readUrl) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("模型参数 · " + target.model) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppTextField("模型名称备注", noteText, { noteText = it }, placeholder = target.model)
                    AppTextField(
                        "上下文长度 (K tokens)",
                        ctxText,
                        { ctxText = it.filter { c -> c.isDigit() } },
                        keyboardType = KeyboardType.Number,
                    )
                    Text("思考参数（由用户自主配置；仅对 OpenAI 兼容端点生效，取值正确性用「测试连接」验证）", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    Text("thinking 参数", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "" to "不添加",
                            "enabled" to "enabled",
                            "disabled" to "disabled",
                        ).forEach { (v, label) ->
                            OptionButton(
                                label,
                                selected = thinkingParam == v,
                                onClick = { thinkingParam = v },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    SwitchRow(
                        title = "添加 reasoning_effort 参数",
                        subtitle = "取值原样直传（DeepSeek v4.1: off/low/high/max）",
                        checked = addEffort,
                        onCheckedChange = {
                            addEffort = it
                            if (it && effortValue.isBlank()) effortValue = "high"
                        },
                    )
                    if (addEffort) {
                        AppTextField("reasoning_effort 取值", effortValue, { effortValue = it.trim() }, placeholder = "high")
                        // 6 个快选项按内容宽度自然排列、放不下时整按钮换行（FlowRow），不再硬塞一行导致文字截断
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThinkingParams.EFFORT_CHOICES.forEach { v ->
                                OptionButton(
                                    v,
                                    selected = effortValue == v,
                                    onClick = { effortValue = v },
                                )
                            }
                        }
                    }
                    Text(
                        "原生联网工具（仅对 OpenAI 兼容端点生效，如 DeepSeek 官方；可用「测试连接」验证）",
                        style = MaterialTheme.typography.bodySmall,
                        color = WcaiMuted,
                    )
                    SwitchRow(
                        title = "原生联网搜索（deepseek_web_search）",
                        subtitle = "主对话需要实时信息时由模型自动联网；相关查询词可能发往搜索服务",
                        checked = webSearch,
                        onCheckedChange = { webSearch = it },
                    )
                    SwitchRow(
                        title = "原生读取链接（deepseek_read_url）",
                        subtitle = "允许模型读取对方发来的网页链接正文",
                        checked = readUrl,
                        onCheckedChange = { readUrl = it },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val k = ctxText.toLongOrNull() ?: 0L
                    selected = selected + (target.model to target.copy(
                        note = noteText.trim(),
                        contextTokens = k * 1024L,
                        thinkingParam = thinkingParam,
                        reasoningEffort = if (addEffort) effortValue.trim() else "",
                        webSearch = webSearch,
                        readUrl = readUrl,
                    ))
                    editing = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { editing = null }) { Text("取消") }
            },
        )
    }

    if (deleteConfirm && existing != null) {
        AlertDialog(
            onDismissRequest = { deleteConfirm = false },
            title = { Text("删除配置") },
            text = {
                Text(
                    "将删除「" + existing.displayName() + "」及其勾选的全部模型（当前使用中的模型不受影响）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = WcaiText,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirm = false
                    vm.deleteModelProfile(existing.id)
                    onBack()
                }) { Text("删除", color = WcaiRed) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirm = false }) { Text("取消") }
            },
        )
    }
}
