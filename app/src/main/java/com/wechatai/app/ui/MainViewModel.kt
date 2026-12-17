package com.wechatai.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wechatai.app.WeChatAiApp
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ModelProviderProfile
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.ModelListClient
import com.wechatai.app.core.llm.ModelMetaResolver
import com.wechatai.app.core.media.LlmVisionDescriber
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.memory.StoreStats
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactListEntry
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.ToolAudit
import com.wechatai.app.core.model.mergeContacts
import com.wechatai.app.deploy.PluginDeployer
import com.wechatai.app.service.AgentService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SimMessage(val role: String, val text: String, val detail: String = "", val time: Long = System.currentTimeMillis())

data class TestState(val testing: Boolean, val ok: Boolean? = null, val message: String = "")

/** 模型页改版：模型列表拉取状态（添加/编辑页使用；models 为已合并聚合元数据的预填项） */
data class ModelFetchState(
    val loading: Boolean = false,
    val models: List<ModelListClient.FetchedModel> = emptyList(),
    val error: String? = null,
)
data class ContactDetailData(
    val talker: String,
    val attitude: ContactAttitude?,
    val summary: ContactSummary?,
    val memories: List<MemoryItem>,
    val evolutions: List<EvolutionRecord>,
    val messages: List<com.wechatai.app.core.model.StoredMessage>,
    /** P2-4：该会话的记忆写入状态（inherit/on/off） */
    val memoryState: String = MemoryPolicy.STATE_INHERIT,
    val userBio: String = "",
    val userBioVisibility: String = ContactBio.VIS_PRIVATE,
    val userBioAllowedGroups: Set<String> = emptySet(),
    val availableGroups: List<Pair<String, String>> = emptyList(),
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as WeChatAiApp
    val container = app.container

    val settings: StateFlow<AppSettings> = container.settings.settings
    val engineState = container.state

    private val _stats = MutableStateFlow<StoreStats>(StoreStats())
    val stats: StateFlow<StoreStats> = _stats.asStateFlow()
    private val _persona = MutableStateFlow<PersonaState?>(null)
    val persona: StateFlow<PersonaState?> = _persona.asStateFlow()
    private val _memories = MutableStateFlow<List<MemoryItem>>(emptyList())
    val memories: StateFlow<List<MemoryItem>> = _memories.asStateFlow()
    private val _summaries = MutableStateFlow<List<ContactSummary>>(emptyList())
    val summaries: StateFlow<List<ContactSummary>> = _summaries.asStateFlow()
    private val _directoryOwner = MutableStateFlow("")
    val directoryOwner = _directoryOwner.asStateFlow()
    private val _contacts = MutableStateFlow<List<ContactListEntry>>(emptyList())
    val contacts: StateFlow<List<ContactListEntry>> = _contacts.asStateFlow()
    private val contactsRefreshLock = Mutex()
    private val _audit = MutableStateFlow<List<ToolAudit>>(emptyList())
    val audit: StateFlow<List<ToolAudit>> = _audit.asStateFlow()
    private val _evolutions = MutableStateFlow<List<EvolutionRecord>>(emptyList())
    val evolutions: StateFlow<List<EvolutionRecord>> = _evolutions.asStateFlow()
    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()
    private val detailCoordinator = ContactDetailCoordinator(
        scope = viewModelScope,
        talkerOf = { it.talker },
        loader = { talker -> loadDetailSnapshot(talker) },
    )
    val contactDetail: StateFlow<ContactDetailData?> = detailCoordinator.detail
    private val refreshLock = Mutex()
    @Volatile private var refreshPending = false
    @Volatile private var refreshRunning = false
    private val _simulatorMessages = MutableStateFlow<List<SimMessage>>(emptyList())
    val simulatorMessages: StateFlow<List<SimMessage>> = _simulatorMessages.asStateFlow()
    private val _testState = MutableStateFlow<TestState>(TestState(false))
    val testState: StateFlow<TestState> = _testState.asStateFlow()
    private val _modelFetch = MutableStateFlow(ModelFetchState())
    val modelFetchState: StateFlow<ModelFetchState> = _modelFetch.asStateFlow()
    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()
    private val _deployResult = MutableStateFlow<PluginDeployer.Result?>(null)
    val deployResult: StateFlow<PluginDeployer.Result?> = _deployResult.asStateFlow()

    private var bridgePort: Int = settings.value.bridge.port

    init {
        viewModelScope.launch { container.state.collect { refresh() } }
        viewModelScope.launch(Dispatchers.IO) {
            container.directorySync.collect { if (it.revision != 0L) refreshContacts() }
        }
    }

    private suspend fun refreshContacts(full: Boolean = false) = contactsRefreshLock.withLock {
        val db = container.db
        val owner = AccountPairing.pairedAccount(db)
            .ifBlank { db.meta("plugin_login_wxid").orEmpty() }
            .trim()
        val directory = if (owner.isNotBlank()) db.listContactsForOwner(owner) else emptyList()
        val attitudes = db.listAttitudes(limit = -1)
        val rules = settings.value.relationships
        _directoryOwner.value = owner
        _contacts.value = mergeContacts(attitudes, directory, db.memoryDisabledContacts(), db.contactBios()).map { entry ->
            if (!rules.matches(owner, entry.contactId)) return@map entry
            val base = entry.attitude ?: ContactAttitude(entry.contactId, entry.displayName)
            entry.copy(attitude = rules.effective(base, owner))
        }
        _stats.value = if (full) db.stats() else _stats.value.copy(contacts = db.contactCount())
    }

    fun refresh() {
        refreshPending = true
        if (refreshRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            refreshLock.withLock {
                refreshRunning = true
                try {
                    while (refreshPending) {
                        refreshPending = false
                        val db = container.db
                        refreshContacts(full = true)
                        _persona.value = db.getPersona()
                        _memories.value = db.allMemories(300)
                        _summaries.value = db.listSummaries()
                        _audit.value = db.listToolAudit(200)
                        _evolutions.value = db.listEvolutions("persona", 50)
                        _logs.value = container.logs().map { it.line() }.reversed()
                    }
                } finally {
                    refreshRunning = false
                }
            }
        }
    }

    fun refreshLogs() {
        _logs.value = container.logs().map { it.line() }.reversed()
    }

    fun showToast(message: String) {
        _toast.value = message
    }

    fun consumeToast() {
        _toast.value = null
    }

    fun updateSettings(block: (AppSettings) -> AppSettings) {
        val before = settings.value
        val next = container.settings.update(block)
        if (before.bridge.port != next.bridge.port) {
            container.restartBridge()
            bridgePort = next.bridge.port
        }
        refresh()
    }

    fun setPaused(paused: Boolean) = updateSettings { it.copy(paused = paused) }

    fun startService() {
        AgentService.start(app)
        container.updateState { it.copy(serviceRunning = true) }
        showToast("后台服务已启动")
    }

    fun stopService() {
        AgentService.stop(app)
        container.updateState { it.copy(serviceRunning = false) }
        showToast("后台服务已停止")
    }

    fun confirmLegacyPairing(loginWxid: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = container.confirmLegacyPairing(loginWxid)
            refresh()
            showToast(if (ok) "已绑定当前账号" else "绑定失败：账号为空或已与其他账号配对")
        }
    }

    fun testConnection() {
        testProvider(settings.value.provider)
    }

    /** 连通性测试（通用）：模型页改版后既测试当前使用中的配置，也测试添加/编辑页的未保存表单 */
    fun testProvider(cfg: ProviderConfig) {
        if (!cfg.isConfigured()) {
            _testState.value = TestState(false, false, "请先填写接口地址 / API Key，并勾选至少一个模型")
            return
        }
        _testState.value = TestState(true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val client = LlmClientFactory.create(cfg, container.transport)
                    val t0 = System.currentTimeMillis()
                    val resp = client.chat(
                        LlmRequest(
                            messages = listOf(LlmMessage(LlmMessage.USER, "只回复：连接成功")),
                            system = "你是一个连通性测试助手。",
                            temperature = 0.1,
                            maxTokens = 20,
                            // 连通性测试带上配置的思考参数与原生联网开关：验证真实对话将发送的参数组合
                            thinkingParam = cfg.thinkingParam,
                            reasoningEffort = cfg.reasoningEffort,
                            webSearch = cfg.webSearch,
                            readUrl = cfg.readUrl,
                        )
                    )
                    TestState(false, true, "连接成功 · " + (System.currentTimeMillis() - t0) + "ms · 返回: " + resp.text.take(80))
                } catch (e: Exception) {
                    TestState(false, false, "连接失败: " + (e.message ?: e.javaClass.simpleName))
                }
            }
            _testState.value = result
        }
    }

    /**
     * 模型页改版：按表单里的接口格式 / Base URL / Key 拉取供应商模型列表，
     * 并行拉取聚合目录（OpenRouter，含 context_length/推理能力；失败静默降级）合并为预填元数据。
     */
    fun fetchModelList(apiFormat: String, baseUrl: String, apiKey: String) {
        if (_modelFetch.value.loading) return
        _modelFetch.value = ModelFetchState(loading = true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val providerDeferred = async {
                        ModelListClient(container.transport).fetch(apiFormat, baseUrl, apiKey)
                    }
                    val catalogDeferred = async { container.modelMetaClient.fetchCatalog() }
                    val provider = providerDeferred.await()
                    when {
                        provider.error != null -> ModelListClient.Result(emptyList(), provider.error)
                        provider.models.isEmpty() -> ModelListClient.Result(emptyList(), "接口未返回任何可用模型")
                        else -> ModelListClient.Result(
                            ModelMetaResolver.resolve(provider.models, catalogDeferred.await().models),
                        )
                    }
                } catch (e: Exception) {
                    ModelListClient.Result(emptyList(), "获取失败: " + (e.message ?: e.javaClass.simpleName))
                }
            }
            _modelFetch.value = when {
                result.error != null -> ModelFetchState(false, emptyList(), result.error)
                result.models.isEmpty() -> ModelFetchState(false, emptyList(), "接口未返回任何可用模型")
                else -> ModelFetchState(false, result.models)
            }
        }
    }

    /** 模型页改版：保存（新增或覆盖）一份供应商配置 */
    fun saveModelProfile(profile: ModelProviderProfile) {
        updateSettings { s ->
            val next = ArrayList(s.modelProfiles)
            val idx = next.indexOfFirst { it.id == profile.id }
            if (idx >= 0) next[idx] = profile else next.add(profile)
            s.copy(modelProfiles = next)
        }
        showToast("模型配置已保存")
    }

    /** 模型页改版：删除一份供应商配置（当前使用中的 provider 不受影响） */
    fun deleteModelProfile(id: String) {
        updateSettings { s -> s.copy(modelProfiles = s.modelProfiles.filterNot { it.id == id }) }
        showToast("配置已删除")
    }

    /** 模型页改版：把配置库中的某一条设为当前使用（同步写入 provider，引擎零改动） */
    fun activateModelProfile(profileId: String, modelId: String) {
        val before = settings.value
        val p = before.modelProfiles.firstOrNull { it.id == profileId } ?: return
        val entry = p.models.firstOrNull { it.model == modelId } ?: return
        updateSettings { s ->
            val cp = s.modelProfiles.firstOrNull { it.id == profileId } ?: return@updateSettings s
            val ce = cp.models.firstOrNull { it.model == modelId } ?: return@updateSettings s
            s.copy(
                provider = ProviderConfig(
                    type = cp.apiFormat,
                    name = cp.displayName() + "_" + ce.displayName(),
                    baseUrl = cp.baseUrl,
                    apiKey = cp.apiKey,
                    model = modelId,
                    temperature = s.provider.temperature,
                    maxTokens = s.provider.maxTokens,
                    timeoutMs = s.provider.timeoutMs,
                    // 1.7.5：思考参数随激活同步（用户自主配置，原样直传）
                    thinkingParam = ce.thinkingParam,
                    reasoningEffort = ce.reasoningEffort,
                    webSearch = ce.webSearch,
                    readUrl = ce.readUrl,
                ),
            )
        }
        showToast("当前使用: " + p.displayName() + "_" + entry.displayName())
    }

    /** 视觉改版：合并后的「启用视觉」开关（开 = enabled+consent 同步置 true，隐私红线不变） */
    fun setVisionEnabled(on: Boolean) {
        updateSettings { it.copy(vision = it.vision.withMergedSwitch(on)) }
        showToast(if (on) "视觉已启用（图片将上传到你配置的视觉 API）" else "视觉已关闭")
    }


    /** 语音 ASR（2026-11-29）：合并开关（开 = enabled+consent 同步置 true，同视觉红线） */
    fun setAsrEnabled(on: Boolean) {
        updateSettings { it.copy(asr = it.asr.withMergedSwitch(on)) }
        showToast(if (on) "语音识别已启用（语音将上传到你配置的 ASR API）" else "语音识别已关闭")
    }

    /** 语音 ASR：保存 provider 与 maxSeconds（不改动 enabled/consent） */
    fun saveAsrProvider(provider: ProviderConfig, maxSeconds: Int) {
        updateSettings { it.copy(asr = it.asr.copy(provider = provider, maxSeconds = maxSeconds)) }
        showToast("语音识别配置已保存")
    }

    /** 视觉改版：保存视觉 provider 与 maxTokens（不改动 enabled/consent，开关在第一级页面） */
    fun saveVisionProvider(provider: ProviderConfig, maxTokens: Int) {
        updateSettings { it.copy(vision = it.vision.copy(provider = provider, maxTokens = maxTokens)) }
        showToast("视觉模型配置已保存")
    }

    /** 视觉连通性测试：写入 1 张内联测试 PNG，调用视觉模型要求描述 */
    fun testVisionConnection() {
        val cfg = settings.value.vision
        if (!cfg.isConfigured()) {
            _testState.value = TestState(false, false, "请先启用视觉，并在视觉配置中填写接口地址 / API Key / 模型名")
            return
        }
        _testState.value = TestState(true)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val cache = container.mediaCache
                    val stored = cache.storeBase64(VISION_TEST_IMAGE_B64)
                    val file = cache.readableFile(stored?.path)
                        ?: return@withContext TestState(false, false, "视觉测试失败：无法读取测试图片")
                    val t0 = System.currentTimeMillis()
                    val desc = try {
                        LlmVisionDescriber(container.transport).describe(file.path, cfg)
                    } finally {
                        file.delete()
                    }
                    if (desc.isNullOrBlank()) TestState(false, false, "视觉测试失败：模型未返回描述")
                    else TestState(false, true, "视觉连接成功 · " + (System.currentTimeMillis() - t0) + "ms · " + desc.take(60))
                } catch (e: Exception) {
                    TestState(false, false, "视觉连接失败: " + (e.message ?: e.javaClass.simpleName))
                }
            }
            _testState.value = result
        }
    }

    private val VISION_TEST_IMAGE_B64 =
        "iVBORw0KGgoAAAANSUhEUgAAAGAAAABgCAIAAABt+uBvAAAAo0lEQVR42u3aQQ0AMAgDQETgXxleQMGeS0i4pgKaezcqc1WXzakABAgQIECAAAECBAgQIECAAAECBAgQIECAAAECBAgQIECAAAECBAjQs/05gAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABAgQIECBAgAABcqACBAgQIECAAAECBAgQIECAAAECBAgQIECAAAECBAgQIECAAAECBOgg0ABYtXaVTXIOOgAAAABJRU5ErkJggg=="

    fun sendSimulator(input: String) {
        val text = input.trim()
        if (text.isEmpty()) return
        val msgs = _simulatorMessages.value + SimMessage("user", text)
        _simulatorMessages.value = msgs
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    container.withContact(SIM_TALKER) {
                        container.engine.respondToText(
                            talker = SIM_TALKER, senderName = SIM_NAME, text = text,
                            isGroup = false, settings = container.settings.current(),
                        )
                    }
                } catch (e: Exception) {
                    null
                }
            }
            val added = ArrayList(_simulatorMessages.value)
            if (result == null) {
                added.add(SimMessage("system", "处理异常"))
            } else when (result.action) {
                "reply" -> {
                    result.parts.forEach { part -> added.add(SimMessage("assistant", part)) }
                    if (result.toolCalls.isNotEmpty()) {
                        added.add(SimMessage("system", "工具调用: " + result.toolCalls.joinToString { it.tool + (if (it.ok) "✓" else "✗") }))
                    }
                }
                "skip" -> added.add(SimMessage("system", "已跳过: " + (result.reason ?: "")))
                else -> added.add(SimMessage("system", "错误: " + (result.message ?: result.code ?: "")))
            }
            _simulatorMessages.value = added
            refresh()
        }
    }

    fun clearSimulator() {
        _simulatorMessages.value = emptyList()
    }

    fun triggerConsolidation(talker: String, displayName: String) {
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                try {
                    container.consolidateNow(talker, displayName)
                } catch (e: Exception) {
                    container.log("WARN", "手动巩固失败: " + e.javaClass.simpleName)
                    null
                }
            }
            refresh()
            val message = when {
                report == null -> "记忆巩固失败"
                "memory_disabled" in report.errors -> "该会话已关闭记忆写入"
                "work_unavailable" in report.errors -> "该会话已有巩固任务在运行"
                "work_canceled" in report.errors -> "记忆巩固已取消"
                "llm_not_configured" in report.errors -> "请先配置语言模型"
                report.summarized || report.memoriesAdded > 0 || report.attitudeUpdated -> "记忆巩固已完成"
                else -> "本次巩固未产生更新"
            }
            showToast(message)
        }
    }

    suspend fun extractTraits(prompt: String) = withContext(Dispatchers.IO) {
        container.engine.consolidator.extractTraits(settings.value.provider, prompt)
    }

    fun changePersona(prompt: String, scores: com.wechatai.app.core.model.TraitVector?) {
        viewModelScope.launch {
            try {
                _persona.value = withContext(Dispatchers.IO) { container.changePersona(prompt, scores) }
                if (scores == null) _evolutions.value = emptyList()
                showToast(if (scores == null) "已重置人格，可以重新编辑" else "已保存并锁定初始人格")
            } catch (e: Exception) {
                showToast("人格更新失败，请刷新后重试")
            }
            refresh()
        }
    }

    fun triggerReflection() {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    container.reflectNow()
                } catch (e: Exception) {
                    false
                }
            }
            refresh()
            showToast(if (ok) "人格反思完成" else "反思未产生变化（可能证据不足）")
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            container.db.deleteMemory(id)
            refresh()
        }
    }

    private fun loadDetailSnapshot(talker: String): ContactDetailData {
        val owner = AccountPairing.pairedAccount(container.db)
            .ifBlank { container.db.meta("plugin_login_wxid").orEmpty() }
            .trim()
        val groups = _contacts.value
            .filter { it.contactId.endsWith("@chatroom") }
            .map { it.contactId to it.displayName }
        return ContactDetailData(
            talker = talker,
            attitude = container.db.getAttitude(talker)?.let {
                settings.value.relationships.effective(it, owner)
            } ?: contacts.value.firstOrNull { it.contactId == talker }?.attitude?.takeIf { it.specialLabel.isNotBlank() },
            summary = container.db.getSummary(talker),
            memories = container.db.memoriesFor(talker, 100),
            evolutions = container.db.listEvolutions("attitude:" + talker, 30),
            messages = container.db.recentMessages(talker, 40),
            memoryState = memoryStateOf(talker),
            userBio = ContactBio.read(container.db, talker),
            userBioVisibility = ContactBio.readVisibility(container.db, talker),
            userBioAllowedGroups = ContactBio.readAllowedGroups(container.db, talker),
            availableGroups = groups,
        )
    }

    fun loadContactDetail(talker: String) {
        detailCoordinator.load(talker)
    }

    /** P2-4：读取某会话的记忆写入状态（inherit / on / off） */
    private fun memoryStateOf(talker: String): String = try {
        MemoryPolicy.stateOf(container.db.meta(MemoryPolicy.keyFor(talker)))
    } catch (e: Exception) {
        MemoryPolicy.STATE_INHERIT
    }

    /** P2-4：设置某会话的记忆写入状态；inherit 表示删除该键、跟随全局 */
    fun setMemoryState(talker: String, state: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                container.setMemoryState(talker, state)
                refreshContacts()
                showToast("已更新：" + MemoryPolicy.describe(state))
                loadContactDetail(talker)
            } catch (e: Exception) {
                showToast("保存失败: " + e.message)
            }
        }
    }

    fun saveContactBio(talker: String, rawBio: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val saved = container.saveContactBio(talker, rawBio)
                refreshContacts()
                loadContactDetail(talker)
                showToast(if (saved.isEmpty()) "简介已清空" else "简介已保存")
            } catch (e: Exception) {
                showToast("保存失败: " + e.message)
            }
        }
    }

    fun saveContactBioVisibility(talker: String, visibility: String, allowedGroups: Collection<String>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                container.saveContactBioVisibility(talker, visibility, allowedGroups)
                loadContactDetail(talker)
                showToast("简介可见范围已更新")
            } catch (e: Exception) {
                showToast("保存失败: " + e.message)
            }
        }
    }

    fun clearContact(talker: String) {
        detailCoordinator.invalidate(talker)
        viewModelScope.launch(Dispatchers.IO) {
            container.clearContactData(talker)
            val hasBio = ContactBio.read(container.db, talker).isNotBlank()
            val isGroup = talker.endsWith("@chatroom")
            refresh()
            loadContactDetail(talker)
            showToast(
                when {
                    isGroup && hasBio -> "本群数据已清空（已保留群简介）"
                    isGroup -> "本群数据已清空"
                    hasBio -> "该联系人的数据已清空（已保留手写简介）"
                    else -> "该联系人的数据已清空"
                }
            )
        }
    }

    fun deployPlugin() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { PluginDeployer.deploy(app) }
            _deployResult.value = result
            showToast(result.message)
        }
    }

    fun exportPlugin() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { PluginDeployer.exportZip(app) }
            _deployResult.value = result
            showToast(result.message)
        }
    }

    fun clearAllData() {
        detailCoordinator.invalidate()
        viewModelScope.launch(Dispatchers.IO) {
            container.resetAllData()
            refresh()
            showToast("全部数据已清空")
        }
    }

    fun toggleTool(name: String, allowed: Boolean) {
        updateSettings { s ->
            s.copy(tools = s.tools.withMode(name, if (allowed) "auto" else "off"))
        }
    }

    fun formatTime(ts: Long): String {
        if (ts <= 0) return "-"
        return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(ts))
    }

    companion object {
        const val SIM_TALKER = "wxid_sim_friend"
        const val SIM_NAME = "模拟好友"
    }
}
