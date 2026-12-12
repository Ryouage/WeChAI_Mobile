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

    @Synchronized
    fun storeBatch(batch: ContactsBatch): StoredContactsBatch? {
        val supplied = batch.syncGeneration
        if (supplied != null && supplied != generation) return null
        // Even legacy tails may only append to a snapshot opened by this account.
        if (batch.offset > 0 && owner != batch.ownerWxid) return null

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
        generation++
    }
}
