package com.wechatai.app.core

import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.data.DbMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4.2（DB v2）：媒体落库模型/内存 store/迁移 SQL 契约单测（纯 JVM） */
class MediaPersistenceTest {

    private fun msg(
        msgId: Long = 1L,
        talker: String = "wxid_friend",
        text: String = "[图片]",
        msgType: String = "image",
        mediaPath: String? = "/tmp/a.jpg",
        mediaMd5: String? = "m1",
        createTime: Long = 1_700_000_000_000L,
    ) = StoredMessage(
        msgId = msgId,
        talker = talker,
        sender = talker,
        senderName = "张三",
        isSelf = false,
        text = text,
        createTime = createTime,
        eventId = "evt-" + msgId,
        msgType = msgType,
        mediaPath = mediaPath,
        mediaMd5 = mediaMd5,
    )

    @Test
    fun storedMessageDefaultsKeepLegacyTextSemantics() {
        val legacy = StoredMessage(talker = "wxid_friend", sender = "", senderName = "", isSelf = false, text = "hi", createTime = 1L)
        assertEquals("旧数据默认 text", "text", legacy.msgType)
        assertNull(legacy.mediaPath)
        assertNull(legacy.mediaMd5)
    }

    @Test
    fun inMemoryStoreRoundTripsMediaFields() {
        val store = InMemoryAgentStore()
        store.appendMessages(listOf(msg(msgId = 42, msgType = "emoji", mediaPath = "/tmp/b.png", mediaMd5 = "m2")))
        val stored = store.recentMessages("wxid_friend", 10).single()
        assertEquals("emoji", stored.msgType)
        assertEquals("/tmp/b.png", stored.mediaPath)
        assertEquals("m2", stored.mediaMd5)
        assertEquals(42L, stored.msgId)
    }

    @Test
    fun messagesWithMediaFiltersTextAndBlankPaths() {
        val store = InMemoryAgentStore()
        store.appendMessages(
            listOf(
                msg(msgId = 1, text = "hello", msgType = "text", mediaPath = null, mediaMd5 = null),
                msg(msgId = 2, msgType = "image", mediaPath = "/tmp/a.jpg", mediaMd5 = "a"),
                msg(msgId = 3, msgType = "emoji", mediaPath = "  ", mediaMd5 = "b"),
                msg(msgId = 4, msgType = "emoji", mediaPath = "/tmp/c.gif", mediaMd5 = "c", createTime = 1_700_000_001_000L),
            )
        )
        val all = store.messagesWithMedia(null, 10)
        assertEquals("只返回 image/emoji 且 media_path 非空", 2, all.size)
        assertEquals("按时间倒序", 4L, all[0].msgId)
        assertEquals(2L, all[1].msgId)
        assertEquals("按 talker 过滤", 2, store.messagesWithMedia("wxid_friend", 10).size)
        assertEquals("其它 talker 无结果", 0, store.messagesWithMedia("wxid_other", 10).size)
    }

    @Test
    fun messagesWithMediaHonorsLimit() {
        val store = InMemoryAgentStore()
        store.appendMessages(listOf(msg(msgId = 1), msg(msgId = 2, createTime = 1_700_000_002_000L), msg(msgId = 3, createTime = 1_700_000_003_000L)))
        assertEquals(2, store.messagesWithMedia(null, 2).size)
        assertEquals(1, store.messagesWithMedia(null, 1).size)
        assertEquals(3L, store.messagesWithMedia(null, 1)[0].msgId)
    }

    @Test
    fun migrationSqlContractIsAdditiveOnly() {
        assertEquals(2, DbMigrations.VERSION)
        val sql = DbMigrations.sqlFor(1, 2)
        assertEquals("v1->v2 需要 3 条 ALTER", 3, sql.size)
        assertTrue(sql.all { it.startsWith("ALTER TABLE messages ADD COLUMN") })
        assertTrue(sql.any { it.contains("msg_type TEXT DEFAULT 'text'") })
        assertTrue(sql.any { it.contains("media_path TEXT") })
        assertTrue(sql.any { it.contains("media_md5 TEXT") })
        assertTrue("迁移不得重建/删除表", sql.none { it.contains("DROP") || it.contains("DELETE") || it.contains("CREATE") })
    }

    @Test
    fun migrationSqlIsIdempotentForLatestVersion() {
        assertTrue(DbMigrations.sqlFor(2, 2).isEmpty())
        assertTrue(DbMigrations.sqlFor(5, 2).isEmpty())
        assertEquals(3, DbMigrations.sqlFor(0, 2).size)
    }
}
