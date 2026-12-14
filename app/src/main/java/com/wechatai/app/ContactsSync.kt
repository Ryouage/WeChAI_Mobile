package com.wechatai.app

import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.StoredContactsBatch
import org.json.JSONObject
import com.wechatai.app.core.model.DirectoryContact
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ManualSyncStatus(val busy: Boolean = false, val message: String = "")

data class ContactsSyncState(
    val lastSyncAt: Long = 0L,
    val ownerWxid: String = "",
    val lastBatchAccepted: Int = 0,
    val revision: Long = 0, // Equal-sized batches can commit in the same millisecond.
) {
    fun appendToDebugState(state: JSONObject, stored: Int): JSONObject = state.put(
        "contacts_sync",
        JSONObject()
            .put("last_sync_at", lastSyncAt)
            .put("owner_wxid", ownerWxid)
            .put("stored", stored)
            .put("last_batch_accepted", lastBatchAccepted),
    )
}

internal class ContactsSync(
    private val store: AgentStore,
    private val clearAllData: () -> Unit,
    private val onStored: (ContactsSyncState) -> Unit,
    private val clock: Clock = Clock.SYSTEM,
) {
    // A new process must never resume a previous process's in-flight snapshot.
    @Volatile var generation = java.security.SecureRandom().nextLong()
        private set
    private var owner: String? = null
    private val status = MutableStateFlow(ManualSyncStatus())
    val manualStatus = status.asStateFlow()
    private class Pending(val login: String, val id: String = java.util.UUID.randomUUID().toString()) {
        var claimed = false
        var total: Int? = null
        val rows = ArrayList<DirectoryContact>()
    }
    private var pending: Pending? = null

    @Synchronized
    fun request(login: String): String? {
        if (login.isBlank() || pending != null) return null
        val task = Pending(login)
        pending = task
        status.value = ManualSyncStatus(true, "等待微信插件响应，通常在一分钟内开始")
        return task.id
    }

    @Synchronized
    fun fail(id: String, message: String) {
        if (pending?.id != id) return
        pending = null
        status.value = ManualSyncStatus(message = message)
    }

    @Synchronized
    fun poll(login: String, enabled: Boolean): JSONObject {
        val reply = JSONObject().put("ok", true)
        val task = pending ?: return reply
        when {
            task.login != login -> fail(task.id, "微信账号已变化，请确认登录后重试")
            !enabled -> fail(task.id, "请先在微信插件中开启自动回复和通讯录同步")
            !task.claimed -> {
                task.claimed = true
                status.value = ManualSyncStatus(true, "正在读取微信通讯录…")
                reply.put("manual_id", task.id).put("contacts_generation", generation)
            }
        }
        return reply
    }

    // 手动同步在最后一批到达后一次提交，失败或超时不覆盖原通讯录。
    private fun stage(batch: ContactsBatch): StoredContactsBatch? {
        val task = pending ?: return null
        if (!task.claimed || task.id != batch.manualId || task.login != batch.ownerWxid ||
            batch.syncGeneration != generation || !batch.complete || batch.offset != task.rows.size ||
            batch.total !in 0..12000 || (task.total != null && task.total != batch.total) ||
            batch.contacts.size > batch.total - batch.offset) return null
        task.total = batch.total
        task.rows.addAll(batch.contacts)
        if (task.rows.size < batch.total) {
            status.value = ManualSyncStatus(true, "正在同步联系人 · ${task.rows.size}/${batch.total}")
            return StoredContactsBatch(task.rows.size, generation)
        }
        val snapshot = batch.copy(offset = 0, contacts = task.rows, manualId = null)
        val result = commit(snapshot)
        pending = null
        status.value = ManualSyncStatus(message = "已同步 ${result.totalStored} 位微信好友")
        return result
    }

    @Synchronized
    fun storeBatch(batch: ContactsBatch): StoredContactsBatch? {
        if (batch.manualId != null) return stage(batch)
        val supplied = batch.syncGeneration
        if (supplied != null && supplied != generation) return null
        // Even legacy tails may only append to a snapshot opened by this account.
        if (batch.offset > 0 && owner != batch.ownerWxid) return null

        if (batch.offset == 0) pending?.takeIf { it.claimed }?.let { fail(it.id, "通讯录已变化，请重试") }
        return commit(batch)
    }

    private fun commit(batch: ContactsBatch): StoredContactsBatch {
        val now = clock.now()
        val stored = store.upsertContacts(batch, now)
        if (batch.offset == 0) {
            owner = batch.ownerWxid
            generation++
        }
        onStored(ContactsSyncState(now, batch.ownerWxid, batch.contacts.size))
        return StoredContactsBatch(stored, generation)
    }

    fun clearContactData(talker: String) = invalidateOnClear { store.clearContactData(talker) }

    fun clearAll() = invalidateOnClear(clearAllData)

    // Hold the same monitor from the database clear through the generation advance.
    @Synchronized
    private fun invalidateOnClear(clear: () -> Unit) {
        clear()
        pending?.let { fail(it.id, "联系人已被清除，本次同步取消") }
        generation++
    }
}
