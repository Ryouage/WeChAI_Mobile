package com.wechatai.app.core.model

import java.text.Collator
import java.util.Locale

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
    val directory: DirectoryContact? = null,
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
            val contact = remaining.remove(id)
            add(ContactListEntry(id, contactDisplayName(id, attitude, contact), attitude, contact))
        }
        for (contact in remaining.values) {
            add(ContactListEntry(contact.wxid, contact.displayName, null, contact))
        }
    }
}

internal fun sortContacts(contacts: List<ContactListEntry>): List<ContactListEntry> {
    val names = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.SECONDARY }
    val byName = compareBy(names) { contact: ContactListEntry -> contact.displayName }
    return contacts.sortedWith(byName.thenBy { it.contactId })
}

internal fun filterContacts(contacts: List<ContactListEntry>, query: String): List<ContactListEntry> {
    val keyword = query.trim()
    if (keyword.isEmpty()) return contacts
    return contacts.filter { contact ->
        contact.displayName.contains(keyword, ignoreCase = true) ||
            contact.directory?.nickname?.contains(keyword, ignoreCase = true) == true ||
            contact.directory?.remark?.contains(keyword, ignoreCase = true) == true
    }
}
