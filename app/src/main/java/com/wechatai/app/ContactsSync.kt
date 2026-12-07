package com.wechatai.app

import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.StoredContactsBatch
import org.json.JSONObject

data class ContactsSyncState(
    val lastSyncAt: Long = 0L,
    val ownerWxid: String = "",
    val lastBatchAccepted: Int = 0,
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
    private var generation = 0L

    @Synchronized
    fun storeBatch(batch: ContactsBatch): StoredContactsBatch? {
        val supplied = batch.syncGeneration
        if (batch.offset > 0 && supplied != null && supplied != generation) return null

        val now = clock.now()
        val stored = store.upsertContacts(batch, now)
        onStored(ContactsSyncState(now, batch.ownerWxid, batch.contacts.size))
        return StoredContactsBatch(stored, generation)
    }

    fun clearContactData(talker: String) = invalidateOnClear { store.clearContactData(talker) }

    fun clearAll() = invalidateOnClear(clearAllData)

    // Hold the same monitor from the database clear through the generation advance.
    @Synchronized
    private fun invalidateOnClear(clear: () -> Unit) {
        clear()
        generation++
    }
}
