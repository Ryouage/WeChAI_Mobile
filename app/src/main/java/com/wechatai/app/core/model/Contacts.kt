package com.wechatai.app.core.model

import com.wechatai.app.core.memory.ContactBio
import java.text.Collator
import java.util.Locale

data class DirectoryContact(
    val wxid: String,
    val nickname: String = "",
    val remark: String = "",
    val ownerWxid: String = "",
) {
    val displayName: String get() = remark.ifBlank { nickname }.ifBlank { wxid }
}

data class ContactsBatch(
    val ownerWxid: String,
    val complete: Boolean,
    val offset: Int,
    val contacts: List<DirectoryContact>,
    val syncGeneration: Long? = null,
    val manualId: String? = null,
    val total: Int = offset + contacts.size,
) {
    val startsSnapshot: Boolean get() = complete && offset == 0
}

internal data class StoredContactsBatch(val totalStored: Int, val generation: Long)

enum class ContactKind(val title: String) {
    FRIEND("微信好友"), NON_FRIEND("非好友"), GROUP("群聊")
}

data class ContactListEntry(
    val contactId: String,
    val displayName: String,
    val attitude: ContactAttitude?,
    val directory: DirectoryContact? = null,
    val memoryDisabled: Boolean = false,
    val userBio: String = "",
) {
    val fromDirectory: Boolean get() = attitude == null
    val kind: ContactKind get() = when {
        contactId.endsWith("@chatroom") -> ContactKind.GROUP
        directory != null -> ContactKind.FRIEND
        else -> ContactKind.NON_FRIEND
    }

    // 清除联系人后，私聊可先于下一轮通讯录同步重建档案。
    fun canBindRelationship(login: String): Boolean {
        if (login.isBlank() || contactId.isBlank() || contactId == login || contactId.endsWith("@chatroom")) return false
        return (directory?.ownerWxid ?: attitude?.lastPrivateOwner) == login
    }
}

fun contactDisplayName(wxid: String, attitude: ContactAttitude?, directory: DirectoryContact?): String =
    attitude?.displayName?.takeIf { it.isNotBlank() && it != wxid } ?: directory?.displayName ?: wxid

fun mergeContacts(
    attitudes: List<ContactAttitude>,
    directory: List<DirectoryContact>,
    disabled: Set<String> = emptySet(),
    bios: Map<String, String> = emptyMap(),
): List<ContactListEntry> {
    val remaining = directory.associateByTo(LinkedHashMap()) { it.wxid }
    val remainingBios = LinkedHashMap<String, String>()
    for ((id, raw) in bios) {
        val bio = ContactBio.normalize(raw)
        if (id.isNotBlank() && bio.isNotEmpty()) remainingBios[id] = bio
    }
    return buildList {
        for (attitude in attitudes) {
            val id = attitude.contactId
            val contact = remaining.remove(id)
            val bio = remainingBios.remove(id).orEmpty()
            add(ContactListEntry(id, contactDisplayName(id, attitude, contact), attitude, contact, id in disabled, bio))
        }
        for (contact in remaining.values) {
            val bio = remainingBios.remove(contact.wxid).orEmpty()
            add(ContactListEntry(contact.wxid, contact.displayName, null, contact, contact.wxid in disabled, bio))
        }
        for ((id, bio) in remainingBios) {
            add(ContactListEntry(id, id, null, null, id in disabled, bio))
        }
    }
}

internal fun sortContacts(contacts: List<ContactListEntry>): List<ContactListEntry> {
    val names = Collator.getInstance(Locale.SIMPLIFIED_CHINESE).apply { strength = Collator.SECONDARY }
    val byName = compareBy(names) { contact: ContactListEntry -> contact.displayName }
    return contacts.sortedWith(byName.thenBy { it.contactId })
}

private val searchWhitespace = Regex("[\\p{Z}\\s\\u0085]+")
private fun String.searchText() = replace(searchWhitespace, " ").trim()

internal fun filterContacts(contacts: List<ContactListEntry>, query: String): List<ContactListEntry> {
    val keyword = query.searchText()
    if (keyword.isEmpty()) return contacts
    return contacts.filter { contact ->
        contact.displayName.searchText().contains(keyword, ignoreCase = true) ||
            contact.directory?.nickname?.searchText()?.contains(keyword, ignoreCase = true) == true ||
            contact.directory?.remark?.searchText()?.contains(keyword, ignoreCase = true) == true
    }
}
