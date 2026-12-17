package com.wechatai.app.data

import com.wechatai.app.core.model.ContactsBatch

internal object ContactsSql {
    /** Run the batch and count in the caller's SQLite transaction. */
    fun applyBatch(
        batch: ContactsBatch,
        syncedAt: Long,
        execute: (String, Array<out Any>) -> Unit,
        countRows: (String) -> Int,
    ): Int {
        val owner = batch.ownerWxid
        for (contact in batch.contacts) {
            require(contact.ownerWxid.isBlank() || contact.ownerWxid == owner) {
                "conflicting contact owner: ${contact.ownerWxid} != $owner"
            }
        }
        execute(DbSchema.DELETE_STALE_CONTACTS, arrayOf(owner, if (batch.startsSnapshot) 1 else 0))
        for (contact in batch.contacts) {
            execute(DbSchema.UPSERT_CONTACT, arrayOf(contact.wxid, contact.nickname, contact.remark, syncedAt, owner))
        }
        return countRows(DbSchema.COUNT_DIRECTORY_CONTACTS)
    }
}
