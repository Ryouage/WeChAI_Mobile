package com.wechatai.app.core.model

data class DirectoryContact(
    val wxid: String,
    val nickname: String = "",
    val remark: String = "",
) {
    val displayName: String get() = remark.ifBlank { nickname }.ifBlank { wxid }
}

data class ContactsBatch(
    val ownerWxid: String,
    val complete: Boolean,
    val offset: Int,
    val contacts: List<DirectoryContact>,
    val syncGeneration: Long? = null,
) {
    val startsSnapshot: Boolean get() = complete && offset == 0
}

internal data class StoredContactsBatch(val totalStored: Int, val generation: Long)

data class ContactListEntry(
    val contactId: String,
    val displayName: String,
    val attitude: ContactAttitude?,
) {
    val fromDirectory: Boolean get() = attitude == null
}

fun contactDisplayName(wxid: String, attitude: ContactAttitude?, directory: DirectoryContact?): String =
    attitude?.displayName?.takeIf { it.isNotBlank() && it != wxid } ?: directory?.displayName ?: wxid

fun mergeContacts(attitudes: List<ContactAttitude>, directory: List<DirectoryContact>): List<ContactListEntry> {
    val remaining = directory.associateByTo(LinkedHashMap()) { it.wxid }
    return buildList {
        for (attitude in attitudes) {
            val id = attitude.contactId
            add(ContactListEntry(id, contactDisplayName(id, attitude, remaining.remove(id)), attitude))
        }
        for (contact in remaining.values) {
            add(ContactListEntry(contact.wxid, contact.displayName, null))
        }
    }
}
