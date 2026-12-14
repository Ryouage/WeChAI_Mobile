package com.wechatai.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wechatai.app.core.config.RelationScores
import com.wechatai.app.core.config.Relationships
import com.wechatai.app.core.model.filterContacts
import com.wechatai.app.ui.components.*
import com.wechatai.app.ui.theme.WcaiMuted
import java.util.UUID
import kotlin.math.roundToInt

@Composable
internal fun RelationshipCard(vm: MainViewModel, saved: Relationships) {
    val contacts by vm.contacts.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val lastOwner by vm.directoryOwner.collectAsStateWithLifecycle()
    val login = engine.pluginLoginWxid.ifBlank { lastOwner }
    var editing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var draft by remember(saved) { mutableStateOf(saved) }
    fun name(r: Relationships) = contacts.firstOrNull {
        it.contactId == r.contact && it.canBindRelationship(r.owner)
    }?.displayName ?: r.contact.ifBlank { "未绑定" }

    SectionCard("特殊关系") {
        Text(if (saved.contact.isEmpty()) "未绑定 · 新联系人从普通关系开始"
            else name(saved) + " · " + saved.label + if (saved.owner != login) "（待账号匹配）" else "")
        Text("绑定账号下的私聊和群聊共享关系，群内不公开称谓。", color = WcaiMuted, style = MaterialTheme.typography.bodySmall)
        SecondaryButton("设置联系人与初始关系", {
            draft = saved
            editing = true
        }, Modifier.fillMaxWidth())
    }
    if (!editing) return
    if (choosing) {
        var query by remember { mutableStateOf("") }
        val candidates = remember(contacts, login, query) {
            filterContacts(contacts.filter { it.canBindRelationship(login) }, query)
        }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("选择私聊联系人") },
            text = {
                Column {
                    AppTextField("搜索昵称或备注", query, { query = it })
                    if (candidates.isEmpty()) Text("没有匹配的联系人。请检查搜索词，或确认当前微信已同步通讯录或收到私聊。")
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(candidates, key = { it.contactId }) { c ->
                            TextButton(onClick = {
                                draft = draft.copy(owner = login, contact = c.contactId)
                                choosing = false
                            }) { Text(c.displayName + "\n" + c.contactId, Modifier.fillMaxWidth()) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("返回") } },
        )
        return
    }
    val changed = draft.contact != saved.contact || draft.owner != saved.owner
    val reset = changed || draft.special != saved.special
    val valid = draft.contact.isBlank() || !reset || (draft.owner == login && contacts.any {
        it.contactId == draft.contact && it.canBindRelationship(login)
    })
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("关系设置") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("特殊联系人 · " + name(draft))
                if (draft.contact.isNotBlank()) Text(draft.contact, style = MaterialTheme.typography.bodySmall)
                SecondaryButton("选择私聊联系人", { choosing = true }, Modifier.fillMaxWidth())
                if (draft.contact.isNotBlank()) {
                    TextButton(onClick = { draft = draft.copy(owner = "", contact = "") }) { Text("解除绑定") }
                }
                AppTextField("关系称谓", draft.label, { draft = draft.copy(label = it.take(24)) })
                Scores("特殊关系初始值", draft.special) { draft = draft.copy(special = it) }
                SwitchRow("特殊关系保护", draft.protect, { draft = draft.copy(protect = it) },
                    "开启后各项分数不会低于下限，初始值也受保护。")
                if (draft.protect) Scores("保护下限", draft.minimum) { draft = draft.copy(minimum = it) }
                Scores("普通联系人初始值", draft.ordinary) { draft = draft.copy(ordinary = it) }
                Text("普通初始值只影响新档案。解除或更换绑定会恢复原普通关系，保留聊天和记忆。", color = WcaiMuted)
            }
        },
        confirmButton = {
            TextButton(enabled = valid && draft != saved, onClick = {
                val key = when {
                    draft.contact.isEmpty() -> ""
                    reset -> UUID.randomUUID().toString()
                    else -> saved.binding
                }
                val next = draft.copy(binding = key, label = draft.label.trim().ifBlank { "重要的人" })
                vm.updateSettings { it.copy(relationships = next) }
                editing = false
                vm.showToast("关系设置已保存")
            }) { Text(when {
                !valid -> "请重新选择好友"
                changed && draft.contact.isEmpty() -> "确认解绑"
                reset && draft.contact.isNotEmpty() -> "保存并初始化特殊关系"
                else -> "保存"
            }) }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
    )
}

@Composable
private fun Scores(title: String, scores: RelationScores, update: (RelationScores) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(title + if (open) "  收起" else "  展开") }
    if (!open) return
    @Composable
    fun score(label: String, value: Int, change: (Int) -> RelationScores) {
        LabeledSlider(label, value.toFloat(), 0f..100f, { update(change(it.roundToInt())) }, valueText = "$value%")
    }
    score("亲近度", scores.affinity) { scores.copy(affinity = it) }
    score("信任度", scores.trust) { scores.copy(trust = it) }
    score("熟悉度", scores.familiarity) { scores.copy(familiarity = it) }
    score("耐心", scores.patience) { scores.copy(patience = it) }
    score("忠诚度", scores.loyalty) { scores.copy(loyalty = it) }
}
