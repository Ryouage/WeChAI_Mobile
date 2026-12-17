package com.wechatai.app.core

import com.wechatai.app.data.DbMigrations
import com.wechatai.app.data.DbSchema
import com.wechatai.app.data.WeChatAiDb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
        exec(conn, "PRAGMA user_version = 2")
    }

    @Test
    fun legacySecondsAreSortedBeforeLimitingAndTrimming() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            upgradeV1ToV2(conn)
            exec(conn, "INSERT INTO messages(talker,msg_id,create_time) VALUES ('wxid_friend',100,1700000001),('wxid_friend',101,1700000001000),('wxid_friend',102,9223372036854775807)")
            fun selected(): List<Long> = conn.createStatement().use { statement ->
                statement.executeQuery("SELECT msg_id FROM messages WHERE talker='wxid_friend' ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT 2")
                    .use { rows -> buildList { while (rows.next()) add(rows.getLong(1)) } }
            }
            assertEquals(listOf(101L, 100L), selected())
            exec(conn, "DELETE FROM messages WHERE talker='wxid_friend' AND _id NOT IN (SELECT _id FROM messages WHERE talker='wxid_friend' ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT 2)")
            assertEquals(2, count(conn, "messages"))
            assertEquals(listOf(101L, 100L), selected())
            conn.createStatement().use {
                it.executeQuery("SELECT MAX(${DbSchema.MESSAGE_TIME}) FROM messages").use { result ->
                    assertTrue(result.next())
                    assertEquals(1_700_000_001_000L, result.getLong(1))
                }
            }
        }
    }

    @Test
    fun kvMaintenanceUsesExactPrefixesAndReportsActualRows() {
        openMemoryDb().use { conn ->
            exec(conn, "CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT)")
            exec(conn, "INSERT INTO kv VALUES ('seen_event_old','9'),('seen_scoped_event_old','9'),('seenXeYent_old','1'),('seen_event_recent','111'),('seen_event_invalid','unparsed'),('vision_desc_a','a'),('vision_desc_b','b'),('visionXdesc_c','c'),('replies_20260101','1'),('replies_20261204','2'),('replies_total','3')")
            fun delete(where: String, bind: String): Int = conn.prepareStatement("DELETE FROM kv WHERE $where").use {
                it.setString(1, bind)
                it.executeUpdate()
            }
            assertEquals(2, delete(DbSchema.PRUNE_SEEN_EVENTS, "10"))
            assertEquals(0, delete(DbSchema.PRUNE_SEEN_EVENTS, "10"))
            assertEquals(1, delete(DbSchema.TRIM_VISION_DESCS, "1"))
            assertEquals(1, delete(DbSchema.PRUNE_DAILY_REPLIES, "replies_20261127"))
            conn.createStatement().use {
                it.executeQuery("SELECT key FROM kv ORDER BY key").use { result ->
                    val remaining = buildList { while (result.next()) add(result.getString(1)) }
                    assertEquals(listOf("replies_20261204", "replies_total", "seenXeYent_old", "seen_event_invalid", "seen_event_recent", "visionXdesc_c", "vision_desc_b"), remaining)
                }
            }
        }
    }

    @Test
    fun ownerVisionDeletionPreservesLegacyAndSimilarOwnerPrefixes() {
        openMemoryDb().use { conn ->
            exec(conn, "CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT)")
            exec(conn, "INSERT INTO kv VALUES ('vision_desc_sha256-content','legacy')," +
                "('vision_desc_wxid_a_sha256-content','a'),('vision_desc_wxid_a_extra_sha256-content','b')")
            val prefix = requireNotNull(com.wechatai.app.core.memory.KvRetention.visionDescOwnerPrefix("wxid_a"))
            conn.prepareStatement("DELETE FROM kv WHERE ${DbSchema.DELETE_OWNER_VISION_DESCS}").use {
                it.setString(1, prefix + "?*")
                it.setInt(2, prefix.length + 1)
                assertEquals(1, it.executeUpdate())
            }
            conn.createStatement().use {
                it.executeQuery("SELECT value FROM kv ORDER BY value").use { result ->
                    assertEquals(listOf("b", "legacy"), buildList { while (result.next()) add(result.getString(1)) })
                }
            }
        }
    }

    @Test
    fun sharedAndContactMemoryQueriesAreDisjoint() {
        openMemoryDb().use { conn ->
            exec(conn, "CREATE TABLE memories (_id INTEGER PRIMARY KEY, contact_id TEXT, source TEXT, text TEXT, created_at INTEGER)")
            exec(conn, "INSERT INTO memories VALUES (1,'wxid_a','note','a-note',50)," +
                "(2,NULL,'note','legacy-note',40),(3,NULL,'extract','shared-fact',30)," +
                "(4,NULL,NULL,'null-source',20),(5,'wxid_b','extract','b-fact',10)")
            // 与 WeChatAiDb.sharedMemories 同口径：无归属且非 note；NULL source 保留（IS NOT 语义）
            conn.prepareStatement("SELECT text FROM memories WHERE contact_id IS NULL AND source IS NOT 'note' ORDER BY created_at DESC").use {
                it.executeQuery().use { r ->
                    assertEquals(listOf("shared-fact", "null-source"), buildList { while (r.next()) add(r.getString(1)) })
                }
            }
            // 与 WeChatAiDb.memoriesFor(contactId) 同口径：只返回本会话的记忆
            conn.prepareStatement("SELECT text FROM memories WHERE contact_id=? ORDER BY created_at DESC").use {
                it.setString(1, "wxid_a")
                it.executeQuery().use { r ->
                    assertEquals(listOf("a-note"), buildList { while (r.next()) add(r.getString(1)) })
                }
            }
        }
    }

    @Test
    fun contactNotesAreFilteredBeforeLimitingInSqlite() {
        openMemoryDb().use { conn ->
            exec(conn, "CREATE TABLE memories (_id INTEGER PRIMARY KEY, contact_id TEXT, source TEXT, text TEXT, created_at INTEGER)")
            val contact = "fixture-a"
            fun insert(contactId: String?, source: String, text: String, at: Int) {
                conn.prepareStatement("INSERT INTO memories (contact_id, source, text, created_at) VALUES (?,?,?,?)").use {
                    it.setString(1, contactId)
                    it.setString(2, source)
                    it.setString(3, text)
                    it.setInt(4, at)
                    it.executeUpdate()
                }
            }
            fun notes(): List<String> =
                conn.prepareStatement(WeChatAiDb.SELECT_CONTACT_NOTES).use { query ->
                    query.setString(1, contact)
                    query.setInt(2, 10)
                    query.executeQuery().use { rows ->
                        buildList { while (rows.next()) add(rows.getString("text")) }
                    }
                }

            repeat(250) { insert(contact, "extract", "fact-$it", 100 + it) }
            insert("fixture-b", "note", "other", 500)
            insert(null, "note", "legacy", 500)
            for (index in 1..5) insert(contact, "note", "note-$index", index)
            assertEquals((5 downTo 1).map { "note-$it" }, notes())

            for (index in 6..12) insert(contact, "note", "note-$index", index)
            assertEquals((12 downTo 3).map { "note-$it" }, notes())
        }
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
    fun freshV4DatabaseMatchesMigratedSchema() {
        // 新建库与迁移库使用同一份通讯录建表 SQL。
        val fresh = openMemoryDb()
        val migrated = openMemoryDb()
        try {
            for (sql in DbSchema.CREATE_ALL) exec(fresh, sql)
            exec(fresh, "PRAGMA user_version = " + DbMigrations.VERSION)
            createV1Database(migrated)
            exec(migrated, DbSchema.ATTITUDES_V3)
            exec(migrated, "INSERT INTO attitudes(contact_id,affinity) VALUES ('old',0.73)")
            for (sql in DbMigrations.sqlFor(1, 4)) exec(migrated, sql)
            exec(migrated, "PRAGMA user_version = 4")
            assertEquals(tableColumns(fresh, "attitudes"), tableColumns(migrated, "attitudes"))
            assertTrue(DbMigrations.sqlFor(3, 4, tableColumns(migrated, "attitudes").toSet()).isEmpty())
            migrated.createStatement().executeQuery("SELECT affinity, loyalty, special_state FROM attitudes").use { rows ->
                assertTrue(rows.next())
                assertEquals(0.73, rows.getDouble(1), 0.001)
                assertEquals(0.0, rows.getDouble(2), 0.001)
                assertEquals("", rows.getString(3))
            }

            assertEquals("messages 列完全一致", tableColumns(fresh, "messages"), tableColumns(migrated, "messages"))
            assertEquals("kv 列一致", tableColumns(fresh, "kv"), tableColumns(migrated, "kv"))
            assertEquals(tableColumns(fresh, "contacts"), tableColumns(migrated, "contacts"))
            assertEquals("版本号一致", userVersion(fresh), userVersion(migrated))
            assertEquals(DbMigrations.VERSION, userVersion(fresh))
        } finally {
            fresh.close()
            migrated.close()
        }
    }

    @Test
    fun v2ToV3AddsOnlyContactsAndCanBeReappliedWithoutDataLoss() {
        openMemoryDb().use { conn ->
            for (sql in DbSchema.CREATE_ALL.filterNot { it == DbSchema.CONTACTS }) exec(conn, sql)
            exec(conn, "INSERT INTO messages(talker,text,msg_type) VALUES ('old','history','image')")
            exec(conn, "INSERT INTO attitudes(contact_id,display_name) VALUES ('old','profile')")
            exec(conn, "INSERT INTO kv(key,value) VALUES ('old_key','old_value')")
            val migration = DbMigrations.sqlFor(2, 3)
            assertEquals(listOf(DbSchema.CONTACTS), migration)
            for (sql in migration) exec(conn, sql)
            assertEquals(listOf("wxid", "nickname", "remark", "synced_at", "owner_wxid"), tableColumns(conn, "contacts"))
            exec(conn, "INSERT INTO contacts(wxid,synced_at) VALUES ('friend',123)")
            for (sql in migration) exec(conn, sql)
            conn.createStatement().use { st ->
                st.executeQuery(
                    "SELECT text, msg_type, display_name, value, nickname, remark, synced_at, owner_wxid " +
                        "FROM messages, attitudes, kv, contacts",
                ).use { row ->
                    assertTrue(row.next())
                    assertEquals(listOf("history", "image", "profile", "old_value", "", "", "123", ""),
                        (1..8).map { row.getString(it) })
                    assertFalse(row.next())
                }
            }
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

    /** 读生产源文件（单元测试工作目录为 app 模块目录；参考 BackupRulesTest 的同款 helper） */
    private fun moduleFile(rel: String): File {
        val candidates = listOf(File(rel), File("app/$rel"))
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到 " + rel + "（已尝试 " + candidates.joinToString { it.absolutePath } + "）")
    }

    /** 插入一条含媒体元信息的 v2 行（msg_id 指定，便于降级后逐字段核对） */
    private fun insertMediaRow(conn: java.sql.Connection, msgId: Long, type: String, md5: String) {
        conn.prepareStatement(
            "INSERT INTO messages (msg_id, talker, sender, sender_name, is_self, text, create_time, event_id, msg_type, media_path, media_md5) VALUES (?,?,?,?,?,?,?,?,?,?,?)"
        ).use { ps ->
            ps.setLong(1, msgId); ps.setString(2, "wxid_friend"); ps.setString(3, "wxid_friend")
            ps.setString(4, "张三"); ps.setInt(5, 0); ps.setString(6, "[" + (if (type == "emoji") "表情包" else "图片") + "]")
            ps.setLong(7, 1_700_000_200_000L + msgId); ps.setString(8, "evt-media-" + msgId)
            ps.setString(9, type); ps.setString(10, "/data/user/0/com.wechatai.app/cache/media/img_" + md5 + ".jpg")
            ps.setString(11, md5)
            ps.executeUpdate()
        }
    }

    /**
     * 审查缺口 3（剩余部分）：`onDowngrade(2→1)` 在真实 SQLite 上模拟「v2 库被旧版（≤v1 期望）App 打开」。
     *
     * 生产实现是空方法（刻意保留数据、不做破坏性回退）；SQLiteOpenHelper 在其返回后把 user_version
     * 设为新版本号。因此等价动作 = 什么都不做 + `PRAGMA user_version = 1`。
     * 断言：数据一行不丢、12 列仍在（旧版 App 按显式列名读，多余列保留原值）、媒体元信息逐字段不变。
     */
    @Test
    fun onDowngradeKeepsAllRowsAndColumnsIntact() {
        openMemoryDb().use { conn ->
            createV1Database(conn)
            upgradeV1ToV2(conn)
            // v2 期间写入的两条媒体消息（image + emoji）
            insertMediaRow(conn, 900L, "image", "md5image900")
            insertMediaRow(conn, 901L, "emoji", "md5emoji901")
            assertEquals("降级前：99 条旧数据 + 2 条媒体消息", 101, count(conn, "messages"))
            assertEquals(2, userVersion(conn))

            // 模拟 SQLiteOpenHelper.onDowngrade：当前实现 = 空操作（仅框架随后把 user_version 置为 1）
            exec(conn, "PRAGMA user_version = 1")

            assertEquals("降级后 user_version = 1", 1, userVersion(conn))
            assertEquals("降级不丢行", 101, count(conn, "messages"))
            assertEquals("messages 12 列仍在（不做破坏性回退）", DbSchema.MESSAGES_V2_COLUMNS, tableColumns(conn, "messages"))
            conn.createStatement().use { st ->
                // 媒体行元信息逐字段保留（旧版回装再升回 v2 后这些历史消息仍可被 C4.4 重识别）
                st.executeQuery("SELECT msg_type, media_path, media_md5 FROM messages WHERE msg_id IN (900, 901) ORDER BY msg_id").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("image", rs.getString("msg_type"))
                    assertEquals("/data/user/0/com.wechatai.app/cache/media/img_md5image900.jpg", rs.getString("media_path"))
                    assertEquals("md5image900", rs.getString("media_md5"))
                    assertTrue(rs.next())
                    assertEquals("emoji", rs.getString("msg_type"))
                    assertEquals("/data/user/0/com.wechatai.app/cache/media/img_md5emoji901.jpg", rs.getString("media_path"))
                    assertEquals("md5emoji901", rs.getString("media_md5"))
                    assertFalse(rs.next())
                }
                // 旧版 App 按 v1 显式列名读旧行仍正常（多余列对它透明）
                st.executeQuery("SELECT msg_id, talker, sender, sender_name, is_self, text, create_time, event_id FROM messages WHERE msg_id = 42").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("历史消息 42", rs.getString("text"))
                }
            }
        }
    }

    /** 契约断言：WeChatAiDb.onDowngrade 必须保持「无任何破坏性操作」（空实现 = 保留数据） */
    @Test
    fun productionOnDowngradeMustStayNonDestructive() {
        val src = moduleFile("src/main/java/com/wechatai/app/data/WeChatAiDb.kt").readText()
        val start = src.indexOf("override fun onDowngrade")
        assertTrue("WeChatAiDb 必须实现 onDowngrade（空实现 = 保留数据）", start >= 0)
        // 取 onDowngrade 到下一个成员函数之间的源码片段（含注释，一并守护）
        val next = src.indexOf("override fun", start + 1)
        val block = src.substring(start, if (next < 0) src.length else next)
        val lower = block.lowercase()
        for (bad in listOf("drop", "delete", "alter", "execsql", "rebuild")) {
            assertFalse("onDowngrade 不得出现破坏性操作（含注释也不写这些词）：$bad", lower.contains(bad))
        }
    }

    @Test
    fun idempotentMigrationsSkipAlreadyPresentColumnsAcrossV1V3AndV4() {
        // v1 已预先带有部分/全部媒体列，及 v3 已带 v4 attitudes 列时均可幂等升级到 v4
        openMemoryDb().use { conn ->
            exec(
                conn,
                "CREATE TABLE messages (_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, talker TEXT NOT NULL, sender TEXT, sender_name TEXT, is_self INTEGER, text TEXT, create_time INTEGER, event_id TEXT, msg_type TEXT DEFAULT 'text', media_path TEXT, media_md5 TEXT)",
            )
            exec(conn, "CREATE TABLE attitudes (contact_id TEXT PRIMARY KEY, display_name TEXT, affinity REAL, trust REAL, familiarity REAL, patience REAL, stance TEXT, narrative TEXT, interaction_count INTEGER, updated_at INTEGER, loyalty REAL NOT NULL DEFAULT 0)")
            val msgCols = tableColumns(conn, "messages").toSet()
            val attCols = tableColumns(conn, "attitudes").toSet()
            val sqls = DbMigrations.sqlFor(1, DbMigrations.VERSION, existingAttitudeColumns = attCols, existingMessageColumns = msgCols)
            for (sql in sqls) exec(conn, sql)
            assertEquals(DbSchema.MESSAGES_V2_COLUMNS, tableColumns(conn, "messages"))
            val finalAttCols = tableColumns(conn, "attitudes").toSet()
            assertTrue("loyalty" in finalAttCols)
            assertTrue("special_state" in finalAttCols)
            assertTrue("last_private_owner" in finalAttCols)
            assertTrue(conn.createStatement().use { st ->
                st.executeQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='contacts'").use { it.next() }
            })
        }
    }
}
