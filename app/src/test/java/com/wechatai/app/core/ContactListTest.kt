package com.wechatai.app.core

import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.filterContacts
import com.wechatai.app.core.model.mergeContacts
import com.wechatai.app.core.model.sortContacts
import com.wechatai.app.core.persona.PersonaEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactListTest {
    @Test
    fun unicodeSpacesAreEquivalentAcrossDisplayNameNicknameAndRemark() {
        val contacts = mergeContacts(emptyList(), listOf(
            DirectoryContact("a", "李　明"),
            DirectoryContact("b", "李\u00a0明", "隐藏昵称"),
            DirectoryContact("c", "别名", "李  明"),
        ))
        for (query in listOf("李 明", " 李　明 ", "李\u00a0明")) {
            assertEquals(contacts, filterContacts(contacts, query))
        }
        assertEquals("李　明", contacts.first().displayName)
    }

    @Test
    fun memoryFlagsFollowBothInteractionAndDirectoryRows() {
        val entries = mergeContacts(
            listOf(PersonaEngine.initialAttitude("a", "Alice", 1)),
            listOf(DirectoryContact("b"), DirectoryContact("c")), setOf("a", "c"),
        )
        assertEquals(listOf(true, false, true), entries.map { it.memoryDisabled })
    }

    @Test
    fun searchesHiddenRemarksAndNicknamesIndependentlyOfDisplayName() {
        val contacts = mergeContacts(
            listOf(PersonaEngine.initialAttitude("profile", "聊天显示名", 1)),
            listOf(
                DirectoryContact("profile", "Alice", "老同学"),
                DirectoryContact("directory", "Bob", "同学家属"),
            ),
        )

        assertEquals(listOf("profile"), filterContacts(contacts, "  aLI  ").map { it.contactId })
        assertEquals(listOf("profile"), filterContacts(contacts, "老同").map { it.contactId })
        assertEquals(listOf("directory"), filterContacts(contacts, "bob").map { it.contactId })
        assertEquals(listOf("profile", "directory"), filterContacts(contacts, "同学").map { it.contactId })
        assertEquals(listOf("profile"), filterContacts(contacts, "聊天显示").map { it.contactId })
        assertEquals(contacts, filterContacts(contacts, " "))
        assertTrue(filterContacts(contacts, "没有匹配").isEmpty())
    }

    @Test
    fun sortsByDisplayNameThenContactIdRegardlessOfInputOrder() {
        val contacts = mergeContacts(emptyList(), listOf(
            DirectoryContact("a-last", "Aaron", "Charlie"),
            DirectoryContact("z-first", "Zoe", "Alice"),
            DirectoryContact("b-same", "bob"),
            DirectoryContact("a-same", "Bob"),
        ))
        val expected = listOf("z-first", "a-same", "b-same", "a-last")

        assertEquals(expected, sortContacts(contacts).map { it.contactId })
        assertEquals(expected, sortContacts(contacts.reversed()).map { it.contactId })
        assertEquals(listOf("a-same", "b-same"), filterContacts(sortContacts(contacts), "BOB").map { it.contactId })
    }
}
