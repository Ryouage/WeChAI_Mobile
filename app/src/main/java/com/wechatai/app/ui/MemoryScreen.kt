package com.wechatai.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.model.ContactKind
import com.wechatai.app.core.model.ContactListEntry
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.contactDisplayName
import com.wechatai.app.core.model.filterContacts
import com.wechatai.app.core.model.sortContacts
import com.wechatai.app.ui.components.AppTextField
import com.wechatai.app.ui.components.EmptyHint
import com.wechatai.app.ui.components.KeyValueRow
import com.wechatai.app.ui.components.OptionButton
import com.wechatai.app.ui.components.PrimaryButton
import com.wechatai.app.ui.components.SecondaryButton
import com.wechatai.app.ui.components.SectionCard
import com.wechatai.app.ui.theme.WcaiAccent
import com.wechatai.app.ui.theme.WcaiAmber
import com.wechatai.app.ui.theme.WcaiDivider
import com.wechatai.app.ui.theme.WcaiGreen
import com.wechatai.app.ui.theme.WcaiMuted
import com.wechatai.app.ui.theme.WcaiOnAccent
import com.wechatai.app.ui.theme.WcaiRed
import com.wechatai.app.ui.theme.WcaiText

@Composable
fun MemoryScreen(vm: MainViewModel, onOpenContact: (String) -> Unit) {
    val memories by vm.memories.collectAsStateWithLifecycle()
    val summaries by vm.summaries.collectAsStateWithLifecycle()
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    var view by rememberSaveable { mutableStateOf("memories") }
    var filter by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<ContactKind?>(null) }
    var contactQuery by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("memories" to "情景记忆", "summaries" to "关系摘要", "contacts" to "联系人").forEach { (id, label) ->
                FilterChip(
                    selected = view == id,
                    onClick = { view = id },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = WcaiAccent, selectedLabelColor = WcaiOnAccent),
                )
            }
        }
        when (view) {
            "memories" -> {
                AppTextField(
                    label = "搜索记忆",
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    placeholder = "输入关键词",
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "all" to "全部", "fact" to "事实", "preference" to "偏好", "event" to "事件",
                        "promise" to "约定", "relation" to "关系", "other" to "其他",
                    ).forEach { (id, label) ->
                        FilterChip(
                            selected = filter == id,
                            onClick = { filter = id },
                            label = { Text(label, style = androidx.compose.material3.MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = WcaiAccent, selectedLabelColor = WcaiOnAccent),
                        )
                    }
                }
                val contactNames = remember(contacts) { contacts.associate { it.contactId to it.displayName } }
                val ownerLabelOf: (MemoryItem) -> String = { m ->
                    if (m.contactId == null) "共享" else contactNames[m.contactId] ?: m.contactId
                }
                val filtered = memories.filter { m ->
                    (filter == "all" || m.kind == filter) &&
                        (query.isBlank() || m.text.contains(query, ignoreCase = true) ||
                            ownerLabelOf(m).contains(query, ignoreCase = true))
                }
                if (filtered.isEmpty()) {
                    EmptyHint("暂无记忆。和微信好友聊几句，或触发一次记忆巩固。")
                } else {
                    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filtered) { m -> MemoryRow(m, ownerLabelOf(m)) { vm.deleteMemory(m.id) } }
                    }
                }
            }
            "summaries" -> {
                if (summaries.isEmpty()) {
                    EmptyHint("暂无关系摘要")
                } else {
                    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(summaries) { s ->
                            SectionCard {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(s.displayName.ifBlank { s.contactId }, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    Text(vm.formatTime(s.updatedAt), style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiMuted)
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(s.summary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                                if (s.topics.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text("话题：" + s.topics.joinToString("、"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                                }
                                Spacer(Modifier.height(8.dp))
                                SecondaryButton("查看档案", { onOpenContact(s.contactId) })
                            }
                        }
                    }
                }
            }
            "contacts" -> {
                val sync by vm.container.manualSyncStatus.collectAsStateWithLifecycle()
                val engine by vm.engineState.collectAsStateWithLifecycle()
                val lastOwner by vm.directoryOwner.collectAsStateWithLifecycle()
                val login = engine.pluginLoginWxid.ifBlank { lastOwner }
                val hint = when {
                    !engine.bridgeRunning -> "请先启动后台服务"
                    login.isBlank() -> "等待微信插件上报登录账号"
                    engine.pluginVer.matches(Regex("""1\.([0-3]\.\d+|4\.[0-8])""")) -> "请先更新微信插件至 1.4.9 或更高版本"
                    else -> null
                }
                SecondaryButton(if (sync.busy) "同步中…" else "从当前通讯录同步", {
                    vm.container.requestContactSync(login)
                }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), enabled = !sync.busy && hint == null)
                val status = hint ?: sync.message
                if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                AppTextField(
                    label = "搜索联系人",
                    value = contactQuery,
                    onValueChange = { contactQuery = it },
                    modifier = Modifier.padding(horizontal = 16.dp),
                    placeholder = "输入备注或昵称",
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(null) + ContactKind.values()).forEach { kind ->
                        FilterChip(selected = category == kind, onClick = { category = kind },
                            label = { Text(kind?.title ?: "全部") },
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = WcaiAccent,
                                selectedLabelColor = WcaiOnAccent))
                    }
                }
                val sorted = remember(contacts) { sortContacts(contacts) }
                val matches = remember(sorted, contactQuery, category) {
                    filterContacts(sorted.filter { category == null || it.kind == category }, contactQuery)
                }
                when {
                    contacts.isEmpty() -> EmptyHint("暂无联系人。同步通讯录或生成联系人档案后会显示在这里。")
                    matches.isEmpty() -> EmptyHint("没有匹配的联系人")
                    else -> LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(matches, key = { it.contactId }) { contact ->
                            ContactRow(contact) { onOpenContact(contact.contactId) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemoryRow(m: MemoryItem, ownerLabel: String, onDelete: () -> Unit) {
    SectionCard {
        val header = buildString {
            append(kindLabel(m.kind))
            if (ownerLabel.isNotBlank()) append(" · ").append(ownerLabel)
            val src = sourceLabel(m.source)
            if (src.isNotBlank()) append(" · ").append(src)
        }
        Text(
            header,
            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
            color = WcaiAccent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(m.text, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "重要度 " + m.importance + "/10 · " + android.text.format.DateFormat.format("MM-dd", m.createdAt),
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = WcaiMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDelete) { Text("删除", color = WcaiRed) }
        }
    }
}

@Composable
internal fun ContactRow(contact: ContactListEntry, onClick: () -> Unit) {
    SectionCard {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(contact.displayName, style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text(contact.kind.title, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiMuted)
                if (contact.userBio.isNotBlank()) {
                    Text(
                        "简介：" + contact.userBio.replace('\n', ' '),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = WcaiText,
                    )
                }
                contact.attitude?.takeUnless { contact.kind == ContactKind.GROUP }?.let { a ->
                    Text(
                        "亲近 " + pct(a.affinity) + " · 信任 " + pct(a.trust) + " · 熟悉 " + pct(a.familiarity) + " · 忠诚 " + pct(a.loyalty),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = WcaiMuted,
                    )
                    if (a.stance.isNotBlank()) Text("立场：" + a.stance, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiAmber)
                    if (a.narrative.isNotBlank()) Text(a.narrative, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, maxLines = 2, color = WcaiMuted)
                }
                // P2-4：一眼看出该会话是否关闭了记忆写入
                if (contact.memoryDisabled) {
                    Text("记忆已关闭", style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiRed)
                }
            }
            Text("›", color = WcaiMuted, style = androidx.compose.material3.MaterialTheme.typography.titleLarge)
        }
    }
}

@Composable
fun ContactDetailScreen(vm: MainViewModel, talker: String) {
    var confirmClear by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(talker) { vm.loadContactDetail(talker) }
    val detail by vm.contactDetail.collectAsStateWithLifecycle()
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val isGroup = talker.endsWith("@chatroom")
    val d = detail
    if (d == null || d.talker != talker) {
        EmptyHint("加载中…")
        return
    }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionCard(if (isGroup) "群聊信息" else "个人关系") {
                val displayName = contacts.firstOrNull { it.contactId == talker }?.displayName
                    ?: contactDisplayName(talker, d.attitude, null)
                KeyValueRow(if (isGroup) "群聊" else "联系人", displayName)
                KeyValueRow("wxid", talker)
                val a = d.attitude
                if (isGroup) {
                    Text("本群单独保存聊天和记忆。个人关系请在成员档案中查看。", color = WcaiMuted)
                } else if (a != null) {
                    Text("关系分数跨群聊和私聊共享，下方记忆和对话仅限私聊。", color = WcaiMuted)
                    if (a.specialLabel.isNotBlank()) KeyValueRow("特殊关系", a.specialLabel, WcaiGreen)
                    KeyValueRow("忠诚度", pct(a.loyalty), WcaiGreen)
                    KeyValueRow("亲近度", pct(a.affinity), WcaiGreen)
                    KeyValueRow("信任度", pct(a.trust), WcaiGreen)
                    KeyValueRow("熟悉度", pct(a.familiarity), WcaiGreen)
                    KeyValueRow("耐心", pct(a.patience), WcaiGreen)
                    KeyValueRow("互动次数", a.interactionCount.toString())
                    if (a.stance.isNotBlank()) KeyValueRow("关系立场", a.stance, WcaiAmber)
                    if (a.narrative.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text("AI 印象（随聊天自动演化）", style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
                        Text(a.narrative, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Text("暂无关系档案", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
            }
        }
        item(key = "bio:$talker") {
            ContactBioCard(
                talker = talker,
                isGroup = isGroup,
                savedBio = d.userBio,
                savedVisibility = d.userBioVisibility,
                savedAllowedGroups = d.userBioAllowedGroups,
                availableGroups = d.availableGroups,
                onSave = { vm.saveContactBio(talker, it) },
                onSaveVisibility = { vis, groups -> vm.saveContactBioVisibility(talker, vis, groups) },
            )
        }
        item {
            // P2-4：按会话单独控制记忆写入（关闭后 memory_save 与自动巩固都跳过，对话照常）
            val state = d.memoryState
            SectionCard(if (isGroup) "本群记忆权限" else "私聊记忆权限") {
                Text(
                    MemoryPolicy.describe(state),
                    style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                    color = if (state == MemoryPolicy.STATE_OFF) WcaiRed else WcaiMuted,
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OptionButton(
                        "跟随全局",
                        selected = state == MemoryPolicy.STATE_INHERIT,
                        onClick = { vm.setMemoryState(talker, MemoryPolicy.STATE_INHERIT) },
                        modifier = Modifier.weight(1f),
                    )
                    OptionButton(
                        "允许",
                        selected = state == MemoryPolicy.STATE_ON,
                        onClick = { vm.setMemoryState(talker, MemoryPolicy.STATE_ON) },
                        modifier = Modifier.weight(1f),
                    )
                    OptionButton(
                        "禁止",
                        selected = state == MemoryPolicy.STATE_OFF,
                        onClick = { vm.setMemoryState(talker, MemoryPolicy.STATE_OFF) },
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "禁止后：AI 不再把此会话信息写入记忆（含自动巩固、memory_save、note_add、persona_note），也不会更新关系摘要；已存的记忆保留，聊天照常回复。",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            }
        }
        item {
            SectionCard("关系摘要") {
                if (d.summary == null) {
                    Text("暂无摘要", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    Text(d.summary!!.summary, style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    if (d.summary!!.topics.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("话题：" + d.summary!!.topics.joinToString("、"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                    }
                }
            }
        }
        if (!isGroup) item {
            SectionCard("态度演化记录") {
                if (d.evolutions.isEmpty()) {
                    Text("暂无记录", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                } else {
                    d.evolutions.take(6).forEach { e ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(vm.formatTime(e.createdAt) + " · " + e.reason, style = androidx.compose.material3.MaterialTheme.typography.labelSmall, color = WcaiMuted)
                            Text(e.afterText, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                        }
                        HorizontalDivider(color = WcaiDivider)
                    }
                }
            }
        }
        item {
            SectionCard("相关记忆 (" + d.memories.size + ")") {
                if (d.memories.isEmpty()) {
                    Text("暂无", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
                d.memories.take(30).forEach { m ->
                    val src = sourceLabel(m.source)
                    val prefix = if (src.isNotBlank()) "· [" + kindLabel(m.kind) + " · $src] " else "· [" + kindLabel(m.kind) + "] "
                    Text(prefix + m.text, style = androidx.compose.material3.MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp), color = WcaiMuted)
                }
            }
        }
        item {
            SectionCard("最近对话") {
                if (d.messages.isEmpty()) {
                    Text("暂无", style = androidx.compose.material3.MaterialTheme.typography.bodySmall, color = WcaiMuted)
                }
                d.messages.takeLast(20).forEach { msg ->
                    Text(
                        (if (msg.isSelf) "我" else msg.senderName.ifBlank { msg.sender }) + "：" + msg.text,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = if (msg.isSelf) WcaiGreen else WcaiText,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        }
        item {
            SecondaryButton(if (isGroup) "清空本群数据" else "清空此联系人数据", { confirmClear = true }, Modifier.fillMaxWidth())
            if (confirmClear) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmClear = false },
                    title = { Text("确认清空？") },
                    text = { Text(if (isGroup) "将删除本群的消息、记忆和摘要，保留你手动编辑的群简介，以及成员的个人关系和其他会话。"
                        else "将删除此人的共享关系分数、演化记录、私聊数据及本地通讯录条目。你手动编辑的联系人简介和群聊记录不受影响。") },
                    confirmButton = { TextButton(onClick = { confirmClear = false; vm.clearContact(talker) }) { Text("清空", color = WcaiRed) } },
                    dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContactBioCard(
    talker: String,
    isGroup: Boolean,
    savedBio: String,
    savedVisibility: String,
    savedAllowedGroups: Set<String>,
    availableGroups: List<Pair<String, String>>,
    onSave: (String) -> Unit,
    onSaveVisibility: (String, Set<String>) -> Unit,
) {
    var editing by rememberSaveable(talker) { mutableStateOf(false) }
    var draft by rememberSaveable(talker) { mutableStateOf(savedBio) }
    var confirmClearBio by remember(talker) { mutableStateOf(false) }
    if (!editing) {
        SectionCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (isGroup) "群简介" else "联系人简介", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { draft = savedBio; editing = true }) {
                    Text(if (savedBio.isBlank()) "添加简介" else "编辑", color = WcaiAccent)
                }
            }
            if (savedBio.isBlank()) {
                Text(
                    if (isGroup) "暂未设置群简介。可填写群定位、群规或发言风格，与 AI 自行形成的群摘要并行生效。"
                    else "暂未设置简介。可填写对方身份、性格、偏好或相处方式，与 AI 自行形成的印象并行生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
            } else {
                Text(savedBio, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (isGroup) "由你手动维护，不会被 AI 自动改写；仅在本群生效，清空本群数据时保留。"
                    else "由你手动维护，不会被 AI 自动改写；清空此联系人数据时保留。",
                    style = MaterialTheme.typography.bodySmall,
                    color = WcaiMuted,
                )
                if (!isGroup) {
                    Spacer(Modifier.height(8.dp))
                    Text("群聊可见范围", style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            ContactBio.VIS_PRIVATE to "仅私聊",
                            ContactBio.VIS_SELECTED_GROUPS to "指定群聊",
                            ContactBio.VIS_ALL_GROUPS to "所有群公开",
                        ).forEach { (vis, label) ->
                            OptionButton(
                                label,
                                selected = savedVisibility == vis,
                                onClick = { onSaveVisibility(vis, savedAllowedGroups) },
                            )
                        }
                    }
                    if (savedVisibility == ContactBio.VIS_SELECTED_GROUPS) {
                        Spacer(Modifier.height(6.dp))
                        if (availableGroups.isEmpty()) {
                            Text("暂无已记录的群聊。进入群聊触发一次对话后即可在这里勾选授权群。", style = MaterialTheme.typography.bodySmall, color = WcaiMuted)
                        } else {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                availableGroups.forEach { (groupId, groupTitle) ->
                                    val selected = groupId in savedAllowedGroups
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val next = if (selected) savedAllowedGroups - groupId else savedAllowedGroups + groupId
                                            onSaveVisibility(ContactBio.VIS_SELECTED_GROUPS, next)
                                        },
                                        label = { Text(groupTitle.ifBlank { groupId }, style = MaterialTheme.typography.labelSmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = WcaiAccent,
                                            selectedLabelColor = WcaiOnAccent,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirmClearBio = true }) { Text("清空简介", color = WcaiRed) }
                }
            }
        }
    }
    if (confirmClearBio) {
        AlertDialog(
            onDismissRequest = { confirmClearBio = false },
            title = { Text("清空简介？") },
            text = { Text("将删除你手动编辑的" + (if (isGroup) "群简介" else "联系人简介并撤销群聊可见授权") + "，不影响聊天记录、记忆与 AI 印象。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearBio = false
                    editing = false
                    draft = ""
                    onSave("")
                }) { Text("清空", color = WcaiRed) }
            },
            dismissButton = { TextButton(onClick = { confirmClearBio = false }) { Text("取消") } },
        )
    }
    if (editing) {
        SectionCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (isGroup) "编辑群简介" else "编辑联系人简介", style = MaterialTheme.typography.titleMedium)
                Text("${draft.length}/${ContactBio.MAX_CHARS}", style = MaterialTheme.typography.labelSmall, color = WcaiMuted)
            }
            Spacer(Modifier.height(8.dp))
            AppTextField(
                label = if (isGroup) "群简介（可选）" else "联系人简介（可选）",
                value = draft,
                onValueChange = { draft = it.take(ContactBio.MAX_CHARS) },
                singleLine = false,
                minLines = 4,
                placeholder = if (isGroup) "例如：公司前端项目群，讨论技术需求为主，语气自然简洁…"
                else "例如：大学室友，在杭州做产品经理，喜欢摄影和猫，说话比较直接…",
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (isGroup) "与 AI 的群摘要并行存在，AI 不会改写它。留空保存即可清空。"
                else when {
                    savedBio.isBlank() -> "默认仅私聊可见，保存后可授权群聊。"
                    savedVisibility == ContactBio.VIS_ALL_GROUPS -> "保存后所有群聊均可使用此简介。"
                    savedVisibility == ContactBio.VIS_SELECTED_GROUPS -> "保存后私聊和已授权的 ${savedAllowedGroups.size} 个群聊可使用此简介。"
                    else -> "保存后仅私聊可使用此简介。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = WcaiMuted,
            )
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("取消", { editing = false; draft = savedBio }, Modifier.weight(1f))
                PrimaryButton(
                    "保存",
                    {
                        if (ContactBio.normalize(draft).isEmpty()) confirmClearBio = true
                        else { onSave(draft); editing = false }
                    },
                    Modifier.weight(1f),
                    enabled = ContactBio.normalize(draft) != savedBio,
                )
            }
        }
    }
}

private fun pct(v: Double): String = Math.round(v * 100).toString() + "%"

private fun sourceLabel(source: String): String = when (source) {
    "extract" -> "自动提取"
    "agent" -> "AI 写入"
    "note" -> "个人笔记"
    "persona_note" -> "会话觉察"
    else -> ""
}

private fun kindLabel(kind: String): String = when (kind) {
    "fact" -> "事实"
    "preference" -> "偏好"
    "event" -> "事件"
    "promise" -> "约定"
    "relation" -> "关系"
    else -> "其他"
}
