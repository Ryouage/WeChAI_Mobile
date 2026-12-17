package com.wechatai.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.memory.StoreStats
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolAudit
import com.wechatai.app.core.model.TraitVector
import com.wechatai.app.core.model.validMessageTimestamp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 应用主数据库：分层记忆 + 人格状态 + 审计 + 键值元数据 */
class WeChatAiDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION), AgentStore {

    override fun onCreate(db: SQLiteDatabase) {
        // 建表 SQL 集中在 DbSchema（同一份 SQL 也被 DbMigrationSqliteTest 拿到真实 SQLite 上验证）
        for (sql in DbSchema.CREATE_ALL) {
            db.execSQL(sql)
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 → v2 仅用 ALTER TABLE ADD COLUMN 增加 messages 媒体列，旧数据的 msg_type 默认为 'text'，media_* 为 NULL。
        // v2 → v3 仅用 CREATE TABLE 新增 contacts 表。两步均不重建表、不丢旧数据，SQL 清单在 DbMigrations 中。
        // 降级后再升级时，messages / attitudes 的新增列可能仍然存在，均需先探测再补齐。
        val attitudeCols = tableColumns(db, "attitudes")
        val messageCols = tableColumns(db, "messages")
        for (sql in DbMigrations.sqlFor(oldVersion, newVersion, attitudeCols, messageCols)) {
            db.execSQL(sql)
        }
    }

    private fun tableColumns(db: SQLiteDatabase, table: String): Set<String> = try {
        db.rawQuery("SELECT * FROM $table LIMIT 0", null).use { it.columnNames.toSet() }
    } catch (_: Exception) {
        emptySet()
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // C4.2：v2 只新增列，旧版 App 按显式列名读写（多余列有默认值/NULL），可安全降级共存；
        // v3 仅新增 contacts 表，旧版忽略。
        // 保留数据、不做破坏性回退。若未来出现删列/改语义的迁移，需改为显式提示或清空策略。
    }

    // ---------- L0 工作记忆 ----------

    override fun appendMessages(messages: List<StoredMessage>) {
        if (messages.isEmpty()) return
        inTransaction { db ->
            val now = System.currentTimeMillis()
            for (m in messages) {
                val cv = ContentValues().apply {
                    put("msg_id", m.msgId)
                    put("talker", m.talker)
                    put("sender", m.sender)
                    put("sender_name", m.senderName)
                    put("is_self", if (m.isSelf) 1 else 0)
                    put("text", m.text)
                    put("create_time", validMessageTimestamp(m.createTime, now).takeIf { it > 0 } ?: now)
                    put("event_id", m.eventId)
                    put("msg_type", m.msgType)
                    put("media_path", m.mediaPath)
                    put("media_md5", m.mediaMd5)
                }
                db.insert("messages", null, cv)
            }
            trimMessages(db, messages.map { it.talker }.distinct())
        }
    }

    private fun trimMessages(db: SQLiteDatabase, talkers: List<String>) {
        for (t in talkers) {
            db.execSQL(
                "DELETE FROM messages WHERE talker=? AND _id NOT IN (SELECT _id FROM messages WHERE talker=? ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT 120)",
                arrayOf(t, t)
            )
        }
    }

    override fun recentMessages(talker: String, limit: Int): List<StoredMessage> {
        val out = ArrayList<StoredMessage>()
        readableDatabase.rawQuery(
            "SELECT _id,msg_id,talker,sender,sender_name,is_self,text,${DbSchema.MESSAGE_TIME},event_id,msg_type,media_path,media_md5 FROM messages WHERE talker=? ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT ?",
            arrayOf(talker, limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readMessage(c))
        }
        out.reverse()
        return out
    }

    override fun messagesAfterId(talker: String, afterId: Long, limit: Int): List<StoredMessage> {
        val out = ArrayList<StoredMessage>()
        readableDatabase.rawQuery(
            "SELECT _id,msg_id,talker,sender,sender_name,is_self,text,${DbSchema.MESSAGE_TIME},event_id,msg_type,media_path,media_md5 FROM messages WHERE talker=? AND _id>? ORDER BY _id ASC LIMIT ?",
            arrayOf(talker, afterId.toString(), limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readMessage(c))
        }
        return out
    }

    override fun countMessagesAfterId(talker: String, afterId: Long): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM messages WHERE talker=? AND _id>?",
            arrayOf(talker, afterId.toString())
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** C4.2（DB v2）：带本地媒体的历史消息（msg_type=image|emoji 且 media_path 非空），供 C4.4 历史媒体重识别 */
    override fun messagesWithMedia(talker: String?, limit: Int): List<StoredMessage> {
        val out = ArrayList<StoredMessage>()
        val lim = limit.coerceIn(1, 200)
        val base = "SELECT _id,msg_id,talker,sender,sender_name,is_self,text,${DbSchema.MESSAGE_TIME},event_id,msg_type,media_path,media_md5 " +
            "FROM messages WHERE msg_type IN ('image','emoji') AND media_path IS NOT NULL AND media_path <> '' "
        if (talker.isNullOrBlank()) {
            readableDatabase.rawQuery(base + "ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT ?", arrayOf(lim.toString())).use { c ->
                while (c.moveToNext()) out.add(readMessage(c))
            }
        } else {
            readableDatabase.rawQuery(base + "AND talker=? ORDER BY ${DbSchema.MESSAGE_ORDER} LIMIT ?", arrayOf(talker, lim.toString())).use { c ->
                while (c.moveToNext()) out.add(readMessage(c))
            }
        }
        return out
    }

    internal fun hasMediaMessage(message: StoredMessage): Boolean {
        val path = message.mediaPath ?: return false
        return readableDatabase.rawQuery(
            "SELECT 1 FROM messages WHERE _id=? AND talker=? AND media_path=?",
            arrayOf(message.id.toString(), message.talker, path),
        ).use { it.moveToFirst() }
    }

    override fun lastMessageTime(talker: String): Long {
        readableDatabase.rawQuery("SELECT MAX(${DbSchema.MESSAGE_TIME}) FROM messages WHERE talker=?", arrayOf(talker)).use { c ->
            return if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
    }

    override fun clearMessages(talker: String) {
        writableDatabase.delete("messages", "talker=?", arrayOf(talker))
    }

    private fun readMessage(c: Cursor) = StoredMessage(
        id = c.getLong(0),
        msgId = c.getLong(1),
        talker = c.getString(2),
        sender = c.getString(3) ?: "",
        senderName = c.getString(4) ?: "",
        isSelf = c.getInt(5) == 1,
        text = c.getString(6) ?: "",
        createTime = c.getLong(7),
        eventId = c.getString(8) ?: "",
        msgType = c.getString(9) ?: "text",
        mediaPath = c.getString(10),
        mediaMd5 = c.getString(11),
    )

    // ---------- L1 情景记忆 ----------

    override fun insertMemory(m: MemoryItem): Long {
        val cv = ContentValues().apply {
            put("contact_id", m.contactId)
            put("kind", m.kind)
            put("text", m.text)
            put("importance", m.importance)
            put("emotion", m.emotion)
            put("tags", JSONArray(m.tags).toString())
            put("source", m.source)
            put("confidence", m.confidence)
            put("created_at", if (m.createdAt > 0) m.createdAt else System.currentTimeMillis())
            put("last_access_at", m.lastAccessAt)
            put("access_count", m.accessCount)
            put("expires_at", m.expiresAt)
        }
        return writableDatabase.insert("memories", null, cv)
    }

    override fun updateMemory(m: MemoryItem) {
        if (m.id <= 0) return
        val cv = ContentValues().apply {
            put("contact_id", m.contactId)
            put("kind", m.kind)
            put("text", m.text)
            put("importance", m.importance)
            put("emotion", m.emotion)
            put("tags", JSONArray(m.tags).toString())
            put("source", m.source)
            put("confidence", m.confidence)
            put("created_at", m.createdAt)
            put("last_access_at", m.lastAccessAt)
            put("access_count", m.accessCount)
            put("expires_at", m.expiresAt)
        }
        writableDatabase.update("memories", cv, "_id=?", arrayOf(m.id.toString()))
    }

    override fun memoriesFor(contactId: String?, limit: Int): List<MemoryItem> {
        val out = ArrayList<MemoryItem>()
        val sql: String
        val args: Array<String>
        if (contactId == null) {
            sql = "SELECT * FROM memories ORDER BY created_at DESC LIMIT ?"
            args = arrayOf(limit.toString())
        } else {
            sql = "SELECT * FROM memories WHERE contact_id=? ORDER BY created_at DESC LIMIT ?"
            args = arrayOf(contactId, limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) out.add(readMemory(c)) }
        return out
    }

    override fun notesFor(contactId: String, limit: Int): List<MemoryItem> {
        require(limit >= 0)
        return readableDatabase.rawQuery(SELECT_CONTACT_NOTES, arrayOf(contactId, limit.toString())).use { cursor ->
            buildList { while (cursor.moveToNext()) add(readMemory(cursor)) }
        }
    }

    override fun allMemories(limit: Int): List<MemoryItem> {
        val out = ArrayList<MemoryItem>()
        readableDatabase.rawQuery("SELECT * FROM memories ORDER BY created_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(readMemory(c))
        }
        return out
    }

    override fun sharedMemories(limit: Int): List<MemoryItem> {
        return readableDatabase.rawQuery(
            "SELECT * FROM memories WHERE contact_id IS NULL AND source IS NOT 'note' ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString()),
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(readMemory(cursor)) }
        }
    }

    override fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "_id=?", arrayOf(id.toString()))
    }

    override fun touchMemories(ids: List<Long>, at: Long) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.execSQL("UPDATE memories SET last_access_at=?, access_count=access_count+1 WHERE _id=?", arrayOf(at, id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun readMemory(c: Cursor): MemoryItem {
        val tags = try {
            val arr = JSONArray(c.getString(c.getColumnIndexOrThrow("tags")) ?: "[]")
            (0 until arr.length()).map { arr.optString(it) }
        } catch (e: Exception) {
            emptyList()
        }
        return MemoryItem(
            id = c.getLong(c.getColumnIndexOrThrow("_id")),
            contactId = c.getString(c.getColumnIndexOrThrow("contact_id")),
            kind = c.getString(c.getColumnIndexOrThrow("kind")) ?: "fact",
            text = c.getString(c.getColumnIndexOrThrow("text")) ?: "",
            importance = c.getInt(c.getColumnIndexOrThrow("importance")),
            emotion = c.getDouble(c.getColumnIndexOrThrow("emotion")),
            tags = tags,
            source = c.getString(c.getColumnIndexOrThrow("source")) ?: "",
            confidence = c.getDouble(c.getColumnIndexOrThrow("confidence")),
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
            lastAccessAt = c.getLong(c.getColumnIndexOrThrow("last_access_at")),
            accessCount = c.getInt(c.getColumnIndexOrThrow("access_count")),
            expiresAt = c.getLong(c.getColumnIndexOrThrow("expires_at")),
        )
    }

    // ---------- L2 摘要 ----------

    override fun getSummary(contactId: String): ContactSummary? {
        readableDatabase.rawQuery("SELECT * FROM summaries WHERE contact_id=?", arrayOf(contactId)).use { c ->
            if (!c.moveToFirst()) return null
            val topics = try {
                val arr = JSONArray(c.getString(c.getColumnIndexOrThrow("topics")) ?: "[]")
                (0 until arr.length()).map { arr.optString(it) }
            } catch (e: Exception) {
                emptyList()
            }
            return ContactSummary(
                contactId = contactId,
                displayName = c.getString(c.getColumnIndexOrThrow("display_name")) ?: "",
                summary = c.getString(c.getColumnIndexOrThrow("summary")) ?: "",
                topics = topics,
                messageCount = c.getInt(c.getColumnIndexOrThrow("message_count")),
                updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
            )
        }
    }

    override fun upsertSummary(s: ContactSummary) {
        val cv = ContentValues().apply {
            put("contact_id", s.contactId)
            put("display_name", s.displayName)
            put("summary", s.summary)
            put("topics", JSONArray(s.topics).toString())
            put("message_count", s.messageCount)
            put("updated_at", s.updatedAt)
        }
        writableDatabase.insertWithOnConflict("summaries", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun listSummaries(): List<ContactSummary> {
        val out = ArrayList<ContactSummary>()
        readableDatabase.rawQuery("SELECT * FROM summaries ORDER BY updated_at DESC LIMIT 100", null).use { c ->
            while (c.moveToNext()) {
                val topics = try {
                    val arr = JSONArray(c.getString(c.getColumnIndexOrThrow("topics")) ?: "[]")
                    (0 until arr.length()).map { arr.optString(it) }
                } catch (e: Exception) {
                    emptyList()
                }
                out.add(
                    ContactSummary(
                        contactId = c.getString(c.getColumnIndexOrThrow("contact_id")) ?: "",
                        displayName = c.getString(c.getColumnIndexOrThrow("display_name")) ?: "",
                        summary = c.getString(c.getColumnIndexOrThrow("summary")) ?: "",
                        topics = topics,
                        messageCount = c.getInt(c.getColumnIndexOrThrow("message_count")),
                        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                    )
                )
            }
        }
        return out
    }

    // ---------- L3 人格 ----------

    override fun getPersona(): PersonaState {
        readableDatabase.rawQuery("""SELECT persona.*,
            (SELECT value FROM kv WHERE key='persona_prompt') AS prompt,
            (SELECT value FROM kv WHERE key='persona_editing') AS editing
            FROM persona WHERE id=1""", null).use { c ->
            if (!c.moveToFirst()) {
                // 未初始化时只读，避免并发首次读取覆盖已保存的人格。
                return PersonaState()
            }
            return PersonaState(
                name = c.getString(c.getColumnIndexOrThrow("name")) ?: "小满",
                selfNarrative = c.getString(c.getColumnIndexOrThrow("self_narrative")) ?: "",
                initialPrompt = c.getString(c.getColumnIndexOrThrow("prompt")),
                editing = c.getString(c.getColumnIndexOrThrow("editing")) == "1",
                traits = parseTraits(c.getString(c.getColumnIndexOrThrow("traits"))),
                style = c.getString(c.getColumnIndexOrThrow("style")) ?: "",
                values = parseStringList(c.getString(c.getColumnIndexOrThrow("values_json"))),
                boundaries = parseStringList(c.getString(c.getColumnIndexOrThrow("boundaries_json"))),
                version = c.getInt(c.getColumnIndexOrThrow("version")),
                updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
            )
        }
    }

    override fun savePersona(p: PersonaState) {
        val cv = ContentValues().apply {
            put("id", 1)
            put("name", p.name)
            put("self_narrative", p.selfNarrative)
            put("traits", p.traits.toJson().toString())
            put("style", p.style)
            put("values_json", JSONArray(p.values).toString())
            put("boundaries_json", JSONArray(p.boundaries).toString())
            put("version", p.version)
            put("updated_at", p.updatedAt)
        }
        check(writableDatabase.insertWithOnConflict("persona", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    fun changePersona(legacy: String, prompt: String, scores: TraitVector?) = inTransaction { db ->
        val current = getPersona()
        val now = System.currentTimeMillis()
        val next = if (scores == null) {
            check(current.locked(legacy))
            db.delete("evolutions", "target=?", arrayOf("persona"))
            current.reset(legacy, now)
        } else current.initialize(legacy, prompt, scores, now)
        savePersona(next)
        setMeta("persona_prompt", requireNotNull(next.initialPrompt))
        setMeta("persona_editing", if (next.editing) "1" else "0")
        setMeta(com.wechatai.app.core.agent.Consolidator.KEY_TURNS, "0")
        deleteMeta(com.wechatai.app.core.agent.Consolidator.KEY_LAST_REFLECTION)
        next
    }

    private fun parseTraits(s: String?): TraitVector = try {
        val o = JSONObject(s ?: "{}")
        val m = LinkedHashMap<String, Double>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            m[k] = o.optDouble(k, 0.5)
        }
        if (m.isEmpty()) TraitVector.DEFAULT else TraitVector(m)
    } catch (e: Exception) {
        TraitVector.DEFAULT
    }

    private fun parseStringList(s: String?): List<String> = try {
        val arr = JSONArray(s ?: "[]")
        (0 until arr.length()).map { arr.optString(it) }
    } catch (e: Exception) {
        emptyList()
    }

    override fun listEvolutions(target: String, limit: Int): List<EvolutionRecord> {
        val out = ArrayList<EvolutionRecord>()
        readableDatabase.rawQuery("SELECT * FROM evolutions WHERE target=? ORDER BY created_at DESC LIMIT ?", arrayOf(target, limit.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    EvolutionRecord(
                        id = c.getLong(c.getColumnIndexOrThrow("_id")),
                        target = c.getString(c.getColumnIndexOrThrow("target")) ?: "",
                        version = c.getInt(c.getColumnIndexOrThrow("version")),
                        beforeText = c.getString(c.getColumnIndexOrThrow("before_text")) ?: "",
                        afterText = c.getString(c.getColumnIndexOrThrow("after_text")) ?: "",
                        reason = c.getString(c.getColumnIndexOrThrow("reason")) ?: "",
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    )
                )
            }
        }
        return out
    }

    override fun addEvolution(r: EvolutionRecord) {
        val cv = ContentValues().apply {
            put("target", r.target)
            put("version", r.version)
            put("before_text", r.beforeText)
            put("after_text", r.afterText)
            put("reason", r.reason)
            put("created_at", if (r.createdAt > 0) r.createdAt else System.currentTimeMillis())
        }
        writableDatabase.insert("evolutions", null, cv)
    }

    // ---------- L3 态度 ----------

    override fun <T> withAttitudes(block: () -> T): T = inTransaction { block() }

    override fun getAttitude(contactId: String): ContactAttitude? {
        readableDatabase.rawQuery("SELECT * FROM attitudes WHERE contact_id=?", arrayOf(contactId)).use { c ->
            if (!c.moveToFirst()) return null
            return ContactAttitude(
                contactId = contactId,
                displayName = c.getString(c.getColumnIndexOrThrow("display_name")) ?: "",
                affinity = c.getDouble(c.getColumnIndexOrThrow("affinity")),
                trust = c.getDouble(c.getColumnIndexOrThrow("trust")),
                familiarity = c.getDouble(c.getColumnIndexOrThrow("familiarity")),
                patience = c.getDouble(c.getColumnIndexOrThrow("patience")),
                loyalty = c.getDouble(c.getColumnIndexOrThrow("loyalty")),
                specialState = c.getString(c.getColumnIndexOrThrow("special_state")),
                lastPrivateOwner = c.getString(c.getColumnIndexOrThrow("last_private_owner")),
                stance = c.getString(c.getColumnIndexOrThrow("stance")) ?: "",
                narrative = c.getString(c.getColumnIndexOrThrow("narrative")) ?: "",
                interactionCount = c.getInt(c.getColumnIndexOrThrow("interaction_count")),
                updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
            )
        }
    }

    override fun saveAttitude(a: ContactAttitude) {
        val cv = ContentValues().apply {
            put("contact_id", a.contactId)
            put("display_name", a.displayName)
            put("affinity", a.affinity)
            put("trust", a.trust)
            put("familiarity", a.familiarity)
            put("patience", a.patience)
            put("loyalty", a.loyalty)
            put("special_state", a.specialState)
            put("last_private_owner", a.lastPrivateOwner)
            put("stance", a.stance)
            put("narrative", a.narrative)
            put("interaction_count", a.interactionCount)
            put("updated_at", a.updatedAt)
        }
        writableDatabase.insertWithOnConflict("attitudes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun listAttitudes(): List<ContactAttitude> = listAttitudes(limit = 300)

    fun listAttitudes(limit: Int): List<ContactAttitude> {
        val out = ArrayList<ContactAttitude>()
        readableDatabase.rawQuery("SELECT * FROM attitudes ORDER BY updated_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ContactAttitude(
                        contactId = c.getString(c.getColumnIndexOrThrow("contact_id")) ?: "",
                        displayName = c.getString(c.getColumnIndexOrThrow("display_name")) ?: "",
                        affinity = c.getDouble(c.getColumnIndexOrThrow("affinity")),
                        trust = c.getDouble(c.getColumnIndexOrThrow("trust")),
                        familiarity = c.getDouble(c.getColumnIndexOrThrow("familiarity")),
                        patience = c.getDouble(c.getColumnIndexOrThrow("patience")),
                        loyalty = c.getDouble(c.getColumnIndexOrThrow("loyalty")),
                        specialState = c.getString(c.getColumnIndexOrThrow("special_state")),
                        lastPrivateOwner = c.getString(c.getColumnIndexOrThrow("last_private_owner")),
                        stance = c.getString(c.getColumnIndexOrThrow("stance")) ?: "",
                        narrative = c.getString(c.getColumnIndexOrThrow("narrative")) ?: "",
                        interactionCount = c.getInt(c.getColumnIndexOrThrow("interaction_count")),
                        updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at")),
                    )
                )
            }
        }
        return out
    }

    override fun listContacts(): List<DirectoryContact> = readContacts(includeOwner = false)

    override fun listContactsWithOwner(): List<DirectoryContact> = readContacts(includeOwner = true)

    override fun listContactsForOwner(ownerWxid: String): List<DirectoryContact> {
        if (ownerWxid.isBlank()) return emptyList()
        return readableDatabase.rawQuery(
            "SELECT wxid, nickname, remark, owner_wxid FROM contacts WHERE owner_wxid=? ORDER BY wxid",
            arrayOf(ownerWxid),
        ).use { c ->
            buildList { while (c.moveToNext()) add(DirectoryContact(c.getString(0), c.getString(1), c.getString(2), c.getString(3))) }
        }
    }

    override fun findContact(ownerWxid: String, wxid: String): DirectoryContact? {
        if (ownerWxid.isBlank() || wxid.isBlank()) return null
        return readableDatabase.rawQuery(
            "SELECT wxid, nickname, remark, owner_wxid FROM contacts WHERE wxid=? AND owner_wxid=? LIMIT 1",
            arrayOf(wxid, ownerWxid),
        ).use { c ->
            if (c.moveToFirst()) DirectoryContact(c.getString(0), c.getString(1), c.getString(2), c.getString(3)) else null
        }
    }

    fun readContacts(includeOwner: Boolean): List<DirectoryContact> =
        readableDatabase.rawQuery("SELECT wxid, nickname, remark, owner_wxid FROM contacts ORDER BY wxid", null).use { c ->
            buildList { while (c.moveToNext()) add(DirectoryContact(c.getString(0), c.getString(1), c.getString(2), if (includeOwner) c.getString(3) else "")) }
        }

    override fun upsertContacts(batch: ContactsBatch, syncedAt: Long): Int = inTransaction { db ->
        ContactsSql.applyBatch(batch, syncedAt, db::execSQL) { sql -> countRows(db, sql) }
    }

    // ---------- 工具审计 ----------

    override fun auditTool(t: ToolAudit) {
        val cv = ContentValues().apply {
            put("request_id", t.requestId)
            put("tool", t.tool)
            put("args", t.args)
            put("result_summary", t.resultSummary)
            put("ok", if (t.ok) 1 else 0)
            put("duration_ms", t.durationMs)
            put("created_at", if (t.createdAt > 0) t.createdAt else System.currentTimeMillis())
        }
        writableDatabase.insert("tool_audit", null, cv)
        // 只保留最近 500 条
        writableDatabase.execSQL("DELETE FROM tool_audit WHERE _id NOT IN (SELECT _id FROM tool_audit ORDER BY created_at DESC LIMIT 500)")
    }

    override fun listToolAudit(limit: Int): List<ToolAudit> {
        val out = ArrayList<ToolAudit>()
        readableDatabase.rawQuery("SELECT * FROM tool_audit ORDER BY created_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ToolAudit(
                        id = c.getLong(c.getColumnIndexOrThrow("_id")),
                        requestId = c.getString(c.getColumnIndexOrThrow("request_id")) ?: "",
                        tool = c.getString(c.getColumnIndexOrThrow("tool")) ?: "",
                        args = c.getString(c.getColumnIndexOrThrow("args")) ?: "",
                        resultSummary = c.getString(c.getColumnIndexOrThrow("result_summary")) ?: "",
                        ok = c.getInt(c.getColumnIndexOrThrow("ok")) == 1,
                        durationMs = c.getLong(c.getColumnIndexOrThrow("duration_ms")),
                        createdAt = c.getLong(c.getColumnIndexOrThrow("created_at")),
                    )
                )
            }
        }
        return out
    }

    // ---------- 元数据 ----------

    fun memoryDisabledContacts(): Set<String> =
        readableDatabase.rawQuery(DbSchema.CONTACT_POLICIES, null).use { rows ->
            buildSet {
                while (rows.moveToNext()) {
                    if (MemoryPolicy.stateOf(rows.getString(1)) == MemoryPolicy.STATE_OFF) {
                        add(rows.getString(0).removePrefix(MemoryPolicy.KEY_PREFIX))
                    }
                }
            }
        }

    fun contactBios(): Map<String, String> =
        readableDatabase.rawQuery(DbSchema.CONTACT_BIOS, null).use { rows ->
            buildMap {
                while (rows.moveToNext()) {
                    val id = rows.getString(0).removePrefix(ContactBio.KEY_PREFIX)
                    val bio = ContactBio.normalize(rows.getString(1))
                    if (id.isNotBlank() && bio.isNotEmpty()) put(id, bio)
                }
            }
        }

    fun contactCount(): Int = countRows(readableDatabase, DbSchema.COUNT_CONTACT_UNION)

    override fun meta(key: String): String? {
        readableDatabase.rawQuery("SELECT value FROM kv WHERE key=?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    override fun metaKeysWithPrefix(prefix: String): List<String> =
        readableDatabase.rawQuery(SELECT_META_KEYS_WITH_PREFIX, arrayOf(prefix)).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    override fun setMeta(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        check(writableDatabase.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
    }

    override fun deleteMeta(key: String) {
        writableDatabase.delete("kv", "key=?", arrayOf(key))
    }

    private fun countRows(db: SQLiteDatabase, sql: String): Int =
        db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    fun directoryContactCount(): Int = countRows(readableDatabase, DbSchema.COUNT_DIRECTORY_CONTACTS)

    /** 通知仅需要当天计数，状态切换和亮屏时无需扫描消息、记忆和联系人表。 */
    internal fun repliesToday(): Int {
        val day = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date())
        return meta("replies_" + day)?.toIntOrNull() ?: 0
    }

    override fun stats(): StoreStats {
        val db = readableDatabase
        return StoreStats(
            messages = countRows(db, "SELECT COUNT(*) FROM messages"),
            memories = countRows(db, "SELECT COUNT(*) FROM memories"),
            contacts = contactCount(),
            personaVersion = getPersona().version,
            repliesToday = repliesToday(),
            lastEventAt = meta("last_event_at")?.toLongOrNull() ?: 0L,
        )
    }

    override fun hasExistingUserData(): Boolean {
        val db = readableDatabase
        return db.rawQuery(
            "SELECT EXISTS(SELECT 1 FROM messages) OR EXISTS(SELECT 1 FROM memories) OR " +
                "EXISTS(SELECT 1 FROM summaries) OR EXISTS(SELECT 1 FROM attitudes) OR " +
                "EXISTS(SELECT 1 FROM contacts) OR EXISTS(SELECT 1 FROM kv WHERE key GLOB ?)",
            arrayOf(KvRetention.MEDIA_LAST_PREFIX + "*"),
        ).use { c -> c.moveToFirst() && c.getInt(0) == 1 }
    }

    override fun clearContactData(contactId: String): Unit = inTransaction { db ->
        db.delete("messages", "talker=?", arrayOf(contactId))
        db.delete("memories", "contact_id=?", arrayOf(contactId))
        db.delete("summaries", "contact_id=?", arrayOf(contactId))
        db.delete("attitudes", "contact_id=?", arrayOf(contactId))
        db.execSQL(DbSchema.DELETE_DIRECTORY_CONTACT, arrayOf(contactId))
        db.delete("evolutions", "target=?", arrayOf("attitude:" + contactId))
        for (key in KvRetention.contactKeys(contactId)) {
            db.delete("kv", "key=?", arrayOf(key))
        }
        KvRetention.visionDescOwnerPrefix(contactId)?.let { prefix ->
            db.delete(
                "kv", DbSchema.DELETE_OWNER_VISION_DESCS,
                arrayOf(prefix + "?*", (prefix.length + 1).toString()),
            )
        }
        val genKey = KvRetention.MEMBER_CLEAR_GEN_PREFIX + contactId
        val nextGen = (meta(genKey)?.toLongOrNull() ?: 0L) + 1L
        setMeta(genKey, nextGen.toString())
        setMeta(KvRetention.MEMBER_CLEARED_AT_PREFIX + contactId, System.currentTimeMillis().toString())
        Unit
    }

    override fun setMetaIfAbsent(key: String, value: String): Boolean {
        val entry = ContentValues().apply { put("key", key); put("value", value) }
        return writableDatabase.insertWithOnConflict("kv", null, entry, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    override fun pruneSeenEvents(cutoff: Long): Int =
        writableDatabase.delete("kv", DbSchema.PRUNE_SEEN_EVENTS, arrayOf(cutoff.toString()))

    override fun pruneDailyReplies(cutoffDay: String): Int =
        writableDatabase.delete("kv", DbSchema.PRUNE_DAILY_REPLIES, arrayOf("replies_" + cutoffDay))

    /** 按写入顺序保留指定数量的视觉描述，返回实际删除行数。 */
    override fun trimVisionDescs(keep: Int): Int {
        if (keep <= 0) return 0
        return writableDatabase.delete("kv", DbSchema.TRIM_VISION_DESCS, arrayOf(keep.toString()))
    }

    internal fun recentVisionDescs(): List<Pair<String, String>> = buildList {
        readableDatabase.rawQuery(
            "SELECT key,value FROM kv WHERE key GLOB ? AND value IS NOT NULL ORDER BY rowid DESC LIMIT ?",
            arrayOf(KvRetention.VISION_DESC_PREFIX + "*", KvRetention.VISION_DESC_MAX.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1))
        }
    }

    fun clearAll() = inTransaction { db ->
        DbSchema.CLEAR_ALL_TABLES.forEach {
            db.delete(it, null, null)
        }
    }

    fun <T> inTransaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        internal const val SELECT_CONTACT_NOTES =
            "SELECT * FROM memories WHERE contact_id=? AND source='note' ORDER BY created_at DESC LIMIT ?"
        internal const val SELECT_META_KEYS_WITH_PREFIX = "SELECT key FROM kv WHERE instr(key, ?) = 1"

        private const val DB_NAME = "wechatai.db"
        private const val DB_VERSION = DbMigrations.VERSION
    }
}
