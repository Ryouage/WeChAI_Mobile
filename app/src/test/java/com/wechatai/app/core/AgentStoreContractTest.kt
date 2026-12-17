package com.wechatai.app.core

import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.data.ContactsSql
import com.wechatai.app.data.DbSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

/**
 * 验证 InMemoryAgentStore 与真实 SQLite Schema/SQL 契约一致（#19, #24）：
 * - 通讯录批次 owner 冲突直接报错，而非静默覆写；
 * - listContacts() 不携带 owner，listContactsWithOwner()/listContactsForOwner()/findContact() 严格按 owner 过滤；
 * - clearContactData 清理 attitude:<id> 演化并递增 member_clear_gen_；
 * - messagesAfterId / countMessagesAfterId 按 _id 严格单调分页。
 */
class AgentStoreContractTest {

    private fun sqlite(): Connection = DriverManager.getConnection("jdbc:sqlite::memory:").apply {
        createStatement().use { st -> DbSchema.CREATE_ALL.forEach { st.execute(it) } }
    }

    @Test
    fun conflictingOwnerInContactsBatchThrowsInBothInMemoryAndSqlite() {
        val mem = InMemoryAgentStore()
        val badBatch = ContactsBatch(
            ownerWxid = "wxid_A",
            complete = true,
            offset = 0,
            contacts = listOf(DirectoryContact(wxid = "wxid_1", nickname = "N", ownerWxid = "wxid_B")),
        )
        try {
            mem.upsertContacts(badBatch, 100L)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }

        sqlite().use { conn ->
            try {
                ContactsSql.applyBatch(
                    badBatch, 100L,
                    execute = { sql, args ->
                        conn.prepareStatement(sql).use { ps ->
                            args.forEachIndexed { idx, v -> ps.setObject(idx + 1, v) }
                            ps.executeUpdate()
                        }
                    },
                    countRows = { sql ->
                        conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getInt(1) else 0 } }
                    },
                )
                fail("expected IllegalArgumentException")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun contactOwnerProjectionAndPointLookupAndEvolutionClearParity() {
        val mem = InMemoryAgentStore()
        val batch = ContactsBatch(
            ownerWxid = "wxid_A",
            complete = true,
            offset = 0,
            contacts = listOf(
                DirectoryContact("wxid_u1", "Nick1", "Remark1"),
                DirectoryContact("wxid_u2", "Nick2", ""),
            ),
        )
        assertEquals(2, mem.upsertContacts(batch, 1_000L))
        assertTrue(mem.listContacts().all { it.ownerWxid.isEmpty() })
        assertTrue(mem.listContactsWithOwner().all { it.ownerWxid == "wxid_A" })
        assertEquals(2, mem.listContactsForOwner("wxid_A").size)
        assertTrue(mem.listContactsForOwner("wxid_B").isEmpty())
        assertEquals("Remark1", mem.findContact("wxid_A", "wxid_u1")?.remark)
        assertNull(mem.findContact("wxid_B", "wxid_u1"))

        mem.addEvolution(EvolutionRecord(target = "attitude:wxid_u1", version = 1, beforeText = "b", afterText = "a", reason = "r", createdAt = 10L))
        mem.addEvolution(EvolutionRecord(target = "attitude:wxid_u2", version = 1, beforeText = "b", afterText = "a", reason = "r", createdAt = 10L))
        mem.clearContactData("wxid_u1")
        assertTrue(mem.listEvolutions("attitude:wxid_u1", 10).isEmpty())
        assertEquals(1, mem.listEvolutions("attitude:wxid_u2", 10).size)
        assertEquals("1", mem.meta(KvRetention.MEMBER_CLEAR_GEN_PREFIX + "wxid_u1"))
        assertTrue((mem.meta(KvRetention.MEMBER_CLEARED_AT_PREFIX + "wxid_u1")?.toLongOrNull() ?: 0L) > 0L)
        assertNull(mem.findContact("wxid_A", "wxid_u1"))

        sqlite().use { conn ->
            ContactsSql.applyBatch(
                batch, 1_000L,
                execute = { sql, args ->
                    conn.prepareStatement(sql).use { ps ->
                        args.forEachIndexed { idx, v -> ps.setObject(idx + 1, v) }
                        ps.executeUpdate()
                    }
                },
                countRows = { sql ->
                    conn.createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getInt(1) else 0 } }
                },
            )
            conn.prepareStatement("SELECT wxid, nickname, remark, owner_wxid FROM contacts WHERE wxid=? AND owner_wxid=? LIMIT 1").use { ps ->
                ps.setString(1, "wxid_u1")
                ps.setString(2, "wxid_A")
                ps.executeQuery().use { rs ->
                    assertTrue(rs.next())
                    assertEquals("Remark1", rs.getString(3))
                    assertEquals("wxid_A", rs.getString(4))
                }
            }
            conn.prepareStatement("SELECT COUNT(*) FROM contacts WHERE wxid=? AND owner_wxid=?").use { ps ->
                ps.setString(1, "wxid_u1")
                ps.setString(2, "wxid_B")
                ps.executeQuery().use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
            }
        }
    }

    @Test
    fun messagesAfterIdPagesMonotonicallyAcrossBacklog() {
        val mem = InMemoryAgentStore()
        val talker = "wxid_backlog"
        mem.appendMessages((1..120).map { idx ->
            StoredMessage(
                msgId = idx.toLong(), talker = talker, sender = talker, senderName = "友",
                isSelf = false, text = "msg-$idx", createTime = 1_700_000_000_000L + idx,
            )
        })
        assertEquals(120, mem.countMessagesAfterId(talker, 0L))
        val page1 = mem.messagesAfterId(talker, 0L, 40)
        assertEquals(40, page1.size)
        val cursor1 = page1.last().id
        assertEquals(80, mem.countMessagesAfterId(talker, cursor1))
        val page2 = mem.messagesAfterId(talker, cursor1, 40)
        assertEquals(40, page2.size)
        val page3 = mem.messagesAfterId(talker, page2.last().id, 40)
        assertEquals(40, page3.size)
        assertEquals(0, mem.countMessagesAfterId(talker, page3.last().id))

        sqlite().use { conn ->
            conn.prepareStatement("INSERT INTO messages(msg_id,talker,sender,sender_name,is_self,text,create_time,event_id) VALUES (?,?,?,?,?,?,?,?)").use { ps ->
                for (idx in 1..120) {
                    ps.setLong(1, idx.toLong())
                    ps.setString(2, talker)
                    ps.setString(3, talker)
                    ps.setString(4, "友")
                    ps.setInt(5, 0)
                    ps.setString(6, "msg-$idx")
                    ps.setLong(7, 1_700_000_000_000L + idx)
                    ps.setString(8, "e-$idx")
                    ps.addBatch()
                }
                ps.executeBatch()
            }
            conn.prepareStatement("SELECT _id, text FROM messages WHERE talker=? AND _id>? ORDER BY _id ASC LIMIT ?").use { ps ->
                ps.setString(1, talker)
                ps.setLong(2, 40L)
                ps.setInt(3, 40)
                ps.executeQuery().use { rs ->
                    val texts = buildList { while (rs.next()) add(rs.getString(2)) }
                    assertEquals(40, texts.size)
                    assertEquals("msg-41", texts.first())
                    assertEquals("msg-80", texts.last())
                }
            }
        }
    }
}
