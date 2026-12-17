package com.wechatai.app.core

import com.wechatai.app.core.memory.MemoryRetrieval
import com.wechatai.app.core.memory.MemorySubject
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.StoredMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemorySubjectTest {

    @Test
    fun replacesVaguePronounsInPrivateChatAndAddsPrefixWhenMissing() {
        assertEquals(
            "张三喜欢喝美式，尤其是冰美式",
            MemorySubject.normalize("对方喜欢喝美式，尤其是冰美式", "张三", ensureSubjectPrefix = true),
        )
        assertEquals(
            "张三说TA的朋友下周来，该用户很期待",
            MemorySubject.normalize("用户说TA的朋友下周来，该用户很期待", "张三", ensureSubjectPrefix = true),
        )
        assertEquals(
            "张三周末想和TA家人一起去爬山",
            MemorySubject.normalize("TA 周末想和TA家人一起去爬山", "张三", ensureSubjectPrefix = true),
        )
        assertEquals(
            "张三：下周六上午十点在市图书馆见面",
            MemorySubject.normalize("下周六上午十点在市图书馆见面", "张三", ensureSubjectPrefix = true),
        )
    }

    @Test
    fun protectsThirdPartyOpponentAndNormalWordsAndSpecialChars() {
        val thirdParty = "张三和同事吵架，对方态度很差"
        assertEquals(thirdParty, MemorySubject.normalize(thirdParty, "张三", ensureSubjectPrefix = true))

        val normalWords = "李四做用户界面设计，用 tailwind 写样式，编号 TA123"
        assertEquals(normalWords, MemorySubject.normalize(normalWords, "李四", ensureSubjectPrefix = true))
        assertFalse(MemorySubject.hasVagueSubject(normalWords))

        val specialName = "\$100\\猫"
        assertEquals(
            "\$100\\猫喜欢晒太阳",
            MemorySubject.normalize("对方喜欢晒太阳", specialName, ensureSubjectPrefix = true),
        )
    }

    @Test
    fun resolvePrivateSubjectFollowsPriorityOrder() {
        val msgs = listOf(
            StoredMessage(talker = "wxid_a", sender = "wxid_a", senderName = "消息昵称", isSelf = false, text = "hi", createTime = 1L),
        )
        assertEquals(
            "传入名",
            MemorySubject.resolvePrivateSubject("wxid_a", "传入名", "态度名", "通讯录名", msgs),
        )
        assertEquals(
            "通讯录名",
            MemorySubject.resolvePrivateSubject("wxid_a", "wxid_a", "态度名", "通讯录名", msgs),
        )
        assertEquals(
            "态度名",
            MemorySubject.resolvePrivateSubject("wxid_a", "对方", "态度名", null, msgs),
        )
        assertEquals(
            "消息昵称",
            MemorySubject.resolvePrivateSubject("wxid_a", "", "wxid_a", "", msgs),
        )
        assertEquals(
            "wxid_a",
            MemorySubject.resolvePrivateSubject("wxid_a", "", "", null, emptyList()),
        )
    }

    @Test
    fun normalizeGroupMemoryHandlesSpeakerAndAmbiguity() {
        val speakers = listOf("张三", "李四")

        assertEquals(
            "李四周末去北京出差",
            MemorySubject.normalizeGroupMemory("对方周末去北京出差", "李四", speakers),
        )
        assertEquals(
            "张三：周六请大家吃饭",
            MemorySubject.normalizeGroupMemory("周六请大家吃饭", "张三", speakers),
        )
        assertEquals(
            "张三周末去北京出差",
            MemorySubject.normalizeGroupMemory("对方周末去北京出差", null, listOf("张三")),
        )
        assertEquals(
            "李四打算下周换新电脑",
            MemorySubject.normalizeGroupMemory("李四打算下周换新电脑", "", speakers),
        )
        assertNull(MemorySubject.normalizeGroupMemory("对方周末去北京出差", "", speakers))
        assertNull(MemorySubject.normalizeGroupMemory("群友建议周末聚餐", "未知成员", speakers))
        assertEquals(
            "本群每周五晚上九点开例会",
            MemorySubject.normalizeGroupMemory("本群每周五晚上九点开例会", "", speakers),
        )
    }

    @Test
    fun dedupeUpgradesLegacyVagueSubjectToConcreteName() {
        val oldItem = MemoryItem(
            id = 1L,
            contactId = "wxid_friend",
            text = "对方喜欢吃火锅，尤其是牛油锅底",
            importance = 7,
            createdAt = 1_700_000_000_000L,
        )
        val newItem = MemoryItem(
            contactId = "wxid_friend",
            text = "张三喜欢吃火锅，尤其是牛油锅底",
            importance = 7,
            createdAt = 1_700_000_100_000L,
        )
        val merged = MemoryRetrieval.dedupe(listOf(oldItem), newItem)
        assertNotNull(merged)
        assertEquals("张三喜欢吃火锅，尤其是牛油锅底", merged!!.text)

        val reversed = MemoryRetrieval.dedupe(listOf(newItem.copy(id = 2L)), oldItem.copy(id = 0L))
        assertNotNull(reversed)
        assertEquals("张三喜欢吃火锅，尤其是牛油锅底", reversed!!.text)
        assertTrue(MemorySubject.hasVagueSubject(oldItem.text))
    }

    @Test
    fun handlesThirdPartyShortNameNicknameEmojiAndDedupeGuards() {
        // #11 第三方、短名、带「对方」昵称、$ / \ 与 emoji 48 码点截断
        assertEquals(
            "张三和同事吵架，对方态度很差",
            MemorySubject.normalize("用户和同事吵架，对方态度很差", "张三", ensureSubjectPrefix = true),
        )
        assertEquals(
            "安喜欢安静，周末爱在公园长椅上看书",
            MemorySubject.normalize("对方喜欢安静，周末爱在公园长椅上看书", "安", ensureSubjectPrefix = true),
        )
        assertEquals(
            "对方粉丝每天都打卡",
            MemorySubject.normalize("对方粉丝每天都打卡", "对方粉丝", ensureSubjectPrefix = true),
        )
        val emojis55 = "😀".repeat(55)
        val clipped = MemorySubject.clipCodePoints(emojis55, 48)
        assertEquals(48, clipped.codePointCount(0, clipped.length))
        assertFalse(Character.isHighSurrogate(clipped.last()))

        // #12 极性冲突不可合并
        val likeSpicy = MemoryItem(id = 1L, contactId = "wxid_f", text = "张三喜欢吃火锅", importance = 7)
        val dislikeSpicy = MemoryItem(id = 0L, contactId = "wxid_f", text = "张三不喜欢吃火锅", importance = 7)
        assertNull(MemoryRetrieval.dedupe(listOf(likeSpicy), dislikeSpicy))

        // note / persona_note 不得参与归并
        val note = MemoryItem(id = 2L, contactId = "wxid_f", source = "note", text = "张三周六聚餐")
        val extract = MemoryItem(id = 0L, contactId = "wxid_f", source = "extract", text = "张三周六聚餐")
        assertNull(MemoryRetrieval.dedupe(listOf(note), extract))
        assertNull(MemoryRetrieval.dedupe(listOf(extract), note.copy(id = 0L)))

        // 同群不同成员不归并，且群聊默认不做模糊升级
        val alice = MemoryItem(id = 3L, contactId = "r@chatroom", tags = listOf("subject:wxid_a"), text = "张三周六要加班写代码")
        val bob = MemoryItem(id = 0L, contactId = "r@chatroom", tags = listOf("subject:wxid_b"), text = "张三周六要加班写代码")
        assertNull(MemoryRetrieval.dedupe(listOf(alice), bob))
        val groupVague = MemoryItem(id = 4L, contactId = "r@chatroom", text = "对方喜欢喝冰美式咖啡")
        val groupNamed = MemoryItem(id = 0L, contactId = "r@chatroom", tags = listOf("subject:wxid_b"), text = "李四喜欢喝冰美式咖啡")
        assertNull(MemoryRetrieval.dedupe(listOf(groupVague), groupNamed))
    }
}
