package com.wechatai.app.core

import com.wechatai.app.data.DbMigrations
import com.wechatai.app.data.DbSchema
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

/**
 * C4.2 迁移的真实验证（审查报告「测试缺口 3」）：把 v1→v2 的迁移 SQL 放到**真实 SQLite** 上执行，
 * 断言「旧数据一条不丢、新列按默认值生效、v1/v2 schema 与生产 DDL 一致」。
 *
 * 为什么不用 Robolectric：只需要 SQLite 引擎本身，不需要 Android 运行时；
 * sqlite-jdbc 约 14MB，而 Robolectric 需要 151MB 的 android-all 预置包。
 * 生产代码的建表 SQL 与迁移 SQL 都来自 [DbSchema]/[DbMigrations]（与 App 运行时同源），不存在两套 DDL。
 */
class DbMigrationSqliteTest {

    /** 内存库：每次测试独立、互不影响；关闭后自动销毁 */
    private fun openMemoryDb() = DriverManager.getConnection("jdbc:sqlite::memory:")

    private fun tableColumns(conn: java.sql.Connection, table: String): List<String> {
        val cols = ArrayList<String>()
        conn.createStatement().use { st ->
            st.executeQuery("PRAGMA table_info(" + table + ")").use { rs ->
                while (rs.next()) cols.add(rs.getString("name"))
            }
        }
        return cols
    }

    private fun userVersion(conn: java.sql.Connection): Int =
        conn.createStatement().use { st ->
            st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getInt(1) else -1 }
        }

    private fun exec(conn: java.sql.Connection, sql: String) {
        conn.createStatement().use { it.execute(sql) }
    }

    /** 建一个真实的 v1 库（C4.2 之前的结构：messages 只有 9 列），并插入旧数据 */
    private fun createV1Database(conn: java.sql.Connection) {
        exec(conn, DbSchema.MESSAGES_V1)
        exec(conn, "CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT)")
        exec(conn, "PRAGMA user_version = 1")
        // 99 条旧消息（模拟真机升级前的真实库规模）
        conn.prepareStatement(
            "INSERT INTO messages (msg_id, talker, sender, sender_name, is_self, text, create_time, event_id) VALUES (?,?,?,?,?,?,?,?)"
        ).use { ps ->
            for (i in 1..99) {
                ps.setLong(1, i.toLong())
                ps.setString(2, "wxid_friend")
                ps.setString(3, "wxid_friend")
                ps.setString(4, "张三")
                ps.setInt(5, if (i % 3 == 0) 1 else 0)
                ps.setString(6, "历史消息 " + i)
                ps.setLong(7, 1_700_000_000_000L + i)
                ps.setString(8, "evt-" + i)
                ps.addBatch()
            }
            ps.executeBatch()
        }
    }

    /** 模拟 SQLiteOpenHelper.onUpgrade：按顺序执行 DbMigrations.sqlFor(1, 2) */
    private fun upgradeV1ToV2(conn: java.sql.Connection) {
        for (sql in DbMigrations.sqlFor(1, 2)) exec(conn, sql)
        exec(conn, "PRAGMA user_version = " + DbMigrations.VERSION)
    }

    @Test
    fun v1ToV2MigrationKeepsAllOldRowsAndAddsColumns() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            assertEquals("迁移前是 v1", 1, userVersion(conn))
            assertEquals("迁移前 messages 是 9 列", DbSchema.MESSAGES_V1_COLUMNS, tableColumns(conn, "messages"))
            assertEquals(99, count(conn, "messages"))

            upgradeV1ToV2(conn)

            assertEquals("迁移后 user_version = 2", 2, userVersion(conn))
            assertEquals("迁移后 12 列（3 个新增）", DbSchema.MESSAGES_V2_COLUMNS, tableColumns(conn, "messages"))
            assertEquals("旧数据一条不丢", 99, count(conn, "messages"))

            // 旧行：msg_type 回落到默认 'text'，media_* 为 NULL
            conn.createStatement().use { st ->
                st.executeQuery("SELECT msg_type, media_path, media_md5, text, msg_id FROM messages ORDER BY _id LIMIT 1").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("旧行 msg_type 默认 text", "text", rs.getString("msg_type"))
                    assertNull("旧行 media_path 为 NULL", rs.getString("media_path"))
                    assertNull("旧行 media_md5 为 NULL", rs.getString("media_md5"))
                    assertEquals("旧行其它列不变", "历史消息 1", rs.getString("text"))
                    assertEquals(1L, rs.getLong("msg_id"))
                }
                val types = ArrayList<String>()
                st.executeQuery("SELECT DISTINCT msg_type FROM messages").use { rs ->
                    while (rs.next()) types.add(rs.getString(1))
                }
                assertEquals("全部旧行都是 text", listOf("text"), types)
            }
        }
    }

    @Test
    fun migrationIsAdditiveAndDoesNotTouchExistingColumns() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            // 记录迁移前某行的全部旧列值
            val before = ArrayList<String>()
            conn.createStatement().use { st ->
                st.executeQuery("SELECT _id, msg_id, talker, sender, sender_name, is_self, text, create_time, event_id FROM messages WHERE msg_id = 42").use { rs ->
                    assertTrue(rs.next())
                    for (i in 1..9) before.add(cell(rs, i))
                }
            }
            upgradeV1ToV2(conn)
            val after = ArrayList<String>()
            conn.createStatement().use { st ->
                st.executeQuery("SELECT _id, msg_id, talker, sender, sender_name, is_self, text, create_time, event_id FROM messages WHERE msg_id = 42").use { rs ->
                    assertTrue(rs.next())
                    for (i in 1..9) after.add(cell(rs, i))
                }
            }
            assertEquals("旧列的值逐列保持不变", before, after)
        }
    }

    @Test
    fun migrationSqlIsIdempotentWhenReappliedOrAlreadyV2() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            upgradeV1ToV2(conn)
            assertEquals(2, userVersion(conn))
            // 已经是 v2：sqlFor(2,2) 为空，不应再执行任何 ALTER
            assertTrue(DbMigrations.sqlFor(2, 2).isEmpty())
            assertEquals("再次进入 v2 后列数不变", DbSchema.MESSAGES_V2_COLUMNS, tableColumns(conn, "messages"))
            // 重复执行同一批 ALTER 在真实 SQLite 上应因「列已存在」失败（证明不能被重复调用）
            var failed = false
            try {
                for (sql in DbMigrations.V1_TO_V2) exec(conn, sql)
            } catch (e: Exception) {
                failed = true
            }
            assertTrue("重复 ALTER 会被 SQLite 拒绝（因此必须靠版本号避免重复执行）", failed)
        }
    }

    @Test
    fun freshV2DatabaseMatchesMigratedSchema() {
        // 新建库（onCreate 走的 DbSchema.CREATE_ALL）与「v1 迁移上来的库」结构必须完全一致
        val fresh = openMemoryDb()
        val migrated = openMemoryDb()
        try {
            for (sql in DbSchema.CREATE_ALL) exec(fresh, sql)
            exec(fresh, "PRAGMA user_version = " + DbMigrations.VERSION)
            createV1Database(migrated)
            upgradeV1ToV2(migrated)

            assertEquals("messages 列完全一致", tableColumns(fresh, "messages"), tableColumns(migrated, "messages"))
            assertEquals("kv 列一致", tableColumns(fresh, "kv"), tableColumns(migrated, "kv"))
            assertEquals("版本号一致", userVersion(fresh), userVersion(migrated))
            assertEquals(DbMigrations.VERSION, userVersion(fresh))
        } finally {
            fresh.close()
            migrated.close()
        }
    }

    @Test
    fun newColumnsAcceptMediaMetadataForNewRows() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            upgradeV1ToV2(conn)
            conn.prepareStatement(
                "INSERT INTO messages (msg_id, talker, sender, sender_name, is_self, text, create_time, event_id, msg_type, media_path, media_md5) VALUES (?,?,?,?,?,?,?,?,?,?,?)"
            ).use { ps ->
                ps.setLong(1, 500L); ps.setString(2, "wxid_friend"); ps.setString(3, "wxid_friend")
                ps.setString(4, "张三"); ps.setInt(5, 0); ps.setString(6, "[表情包]")
                ps.setLong(7, 1_700_000_100_000L); ps.setString(8, "evt-new")
                ps.setString(9, "emoji"); ps.setString(10, "/data/user/0/com.wechatai.app/cache/media/img_abc.gif")
                ps.setString(11, "abc")
                ps.executeUpdate()
            }
            conn.createStatement().use { st ->
                st.executeQuery("SELECT msg_type, media_path, media_md5 FROM messages WHERE msg_id = 500").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("emoji", rs.getString("msg_type"))
                    assertEquals("/data/user/0/com.wechatai.app/cache/media/img_abc.gif", rs.getString("media_path"))
                    assertEquals("abc", rs.getString("media_md5"))
                }
            }
            assertEquals("新行与旧行共存", 100, count(conn, "messages"))
        }
    }

    @Test
    fun productionDdlMatchesDeclaredColumns() {
        // 防漂移：DbSchema.CREATE_ALL 里 messages 的真建表语句必须与 MESSAGES_V2_COLUMNS 声明一致
        openMemoryDb().use { conn ->
            for (sql in DbSchema.CREATE_ALL) exec(conn, sql)
            assertEquals(DbSchema.MESSAGES_V2_COLUMNS, tableColumns(conn, "messages"))
            assertEquals("迁移新增的 3 列必须在生产建表语句里也存在", 3, DbSchema.MESSAGES_V2_COLUMNS.size - DbSchema.MESSAGES_V1_COLUMNS.size)
            for (table in listOf("memories", "summaries", "persona", "evolutions", "attitudes", "tool_audit", "kv")) {
                assertTrue("表 " + table + " 应存在于 onCreate", tableColumns(conn, table).isNotEmpty())
            }
        }
    }

    /** 取第 i 列的可比较文本表示（含 NULL 标记），用于逐列比对迁移前后 */
    private fun cell(rs: java.sql.ResultSet, i: Int): String = rs.getObject(i)?.toString() ?: "<null>"

    private fun count(conn: java.sql.Connection, table: String): Int =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT COUNT(*) FROM " + table).use { rs -> if (rs.next()) rs.getInt(1) else -1 }
        }
}
