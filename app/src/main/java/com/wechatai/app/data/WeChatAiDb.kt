package com.wechatai.app.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.wechatai.app.core.memory.AgentStore
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.StoreStats
import com.wechatai.app.core.model.ContactAttitude
import com.wechatai.app.core.model.ContactSummary
import com.wechatai.app.core.model.EvolutionRecord
import com.wechatai.app.core.model.MemoryItem
import com.wechatai.app.core.model.PersonaState
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.core.model.ToolAudit
import com.wechatai.app.core.model.TraitVector
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 应用主数据库：分层记忆 + 人格状态 + 审计 + 键值元数据 */
class WeChatAiDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION), AgentStore {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE messages (_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, talker TEXT NOT NULL, sender TEXT, sender_name TEXT, is_self INTEGER, text TEXT, create_time INTEGER, event_id TEXT, msg_type TEXT DEFAULT 'text', media_path TEXT, media_md5 TEXT)")
        db.execSQL("CREATE INDEX idx_messages_talker ON messages(talker, create_time)")
        db.execSQL("CREATE TABLE memories (_id INTEGER PRIMARY KEY AUTOINCREMENT, contact_id TEXT, kind TEXT, text TEXT, importance INTEGER, emotion REAL, tags TEXT, source TEXT, confidence REAL, created_at INTEGER, last_access_at INTEGER, access_count INTEGER, expires_at INTEGER)")
        db.execSQL("CREATE INDEX idx_memories_contact ON memories(contact_id, created_at)")
        db.execSQL("CREATE TABLE summaries (contact_id TEXT PRIMARY KEY, display_name TEXT, summary TEXT, topics TEXT, message_count INTEGER, updated_at INTEGER)")
        db.execSQL("CREATE TABLE persona (id INTEGER PRIMARY KEY CHECK(id=1), name TEXT, self_narrative TEXT, traits TEXT, style TEXT, values_json TEXT, boundaries_json TEXT, version INTEGER, updated_at INTEGER)")
        db.execSQL("CREATE TABLE evolutions (_id INTEGER PRIMARY KEY AUTOINCREMENT, target TEXT, version INTEGER, before_text TEXT, after_text TEXT, reason TEXT, created_at INTEGER)")
        db.execSQL("CREATE INDEX idx_evolutions_target ON evolutions(target, created_at)")
        db.execSQL("CREATE TABLE attitudes (contact_id TEXT PRIMARY KEY, display_name TEXT, affinity REAL, trust REAL, familiarity REAL, patience REAL, stance TEXT, narrative TEXT, interaction_count INTEGER, updated_at INTEGER)")
        db.execSQL("CREATE TABLE tool_audit (_id INTEGER PRIMARY KEY AUTOINCREMENT, request_id TEXT, tool TEXT, args TEXT, result_summary TEXT, ok INTEGER, duration_ms INTEGER, created_at INTEGER)")
        db.execSQL("CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // C4.2（DB v2）：messages 增加媒体列；旧数据 msg_type 默认 'text'、media_* 为 NULL。
        // 只做 ALTER TABLE ADD COLUMN（不重建表、不丢旧数据）；SQL 清单在 DbMigrations 中，便于单测校验。
        for (sql in DbMigrations.sqlFor(oldVersion, newVersion)) {
            db.execSQL(sql)
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // C4.2：v2 只新增列，旧版 App 按显式列名读写（多余列有默认值/NULL），可安全降级共存；
        // 保留数据、不做破坏性回退。若未来出现删列/改语义的迁移，需改为显式提示或清空策略。
    }

    // ---------- L0 工作记忆 ----------

    override fun appendMessages(messages: List<StoredMessage>) {
        if (messages.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (m in messages) {
                val cv = ContentValues().apply {
                    put("msg_id", m.msgId)
                    put("talker", m.talker)
                    put("sender", m.sender)
                    put("sender_name", m.senderName)
                    put("is_self", if (m.isSelf) 1 else 0)
                    put("text", m.text)
                    put("create_time", if (m.createTime > 0) m.createTime else System.currentTimeMillis())
                    put("event_id", m.eventId)
                    put("msg_type", m.msgType)
                    put("media_path", m.mediaPath)
                    put("media_md5", m.mediaMd5)
                }
                db.insert("messages", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        trimMessages(messages.map { it.talker }.distinct())
    }

    private fun trimMessages(talkers: List<String>) {
        val db = writableDatabase
        for (t in talkers) {
            db.execSQL(
                "DELETE FROM messages WHERE talker=? AND _id NOT IN (SELECT _id FROM messages WHERE talker=? ORDER BY create_time DESC LIMIT 120)",
                arrayOf(t, t)
            )
        }
    }

    override fun recentMessages(talker: String, limit: Int): List<StoredMessage> {
        val out = ArrayList<StoredMessage>()
        readableDatabase.rawQuery(
            "SELECT _id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id,msg_type,media_path,media_md5 FROM messages WHERE talker=? ORDER BY create_time DESC LIMIT ?",
            arrayOf(talker, limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readMessage(c))
        }
        out.reverse()
        return out
    }

    /** C4.2（DB v2）：带本地媒体的历史消息（msg_type=image|emoji 且 media_path 非空），供 C4.4 历史媒体重识别 */
    override fun messagesWithMedia(talker: String?, limit: Int): List<StoredMessage> {
        val out = ArrayList<StoredMessage>()
        val lim = limit.coerceIn(1, 200)
        val base = "SELECT _id,msg_id,talker,sender,sender_name,is_self,text,create_time,event_id,msg_type,media_path,media_md5 " +
            "FROM messages WHERE msg_type IN ('image','emoji') AND media_path IS NOT NULL AND media_path <> '' "
        if (talker.isNullOrBlank()) {
            readableDatabase.rawQuery(base + "ORDER BY create_time DESC LIMIT ?", arrayOf(lim.toString())).use { c ->
                while (c.moveToNext()) out.add(readMessage(c))
            }
        } else {
            readableDatabase.rawQuery(base + "AND talker=? ORDER BY create_time DESC LIMIT ?", arrayOf(talker, lim.toString())).use { c ->
                while (c.moveToNext()) out.add(readMessage(c))
            }
        }
        return out
    }

    override fun lastMessageTime(talker: String): Long {
        readableDatabase.rawQuery("SELECT MAX(create_time) FROM messages WHERE talker=?", arrayOf(talker)).use { c ->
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
            sql = "SELECT * FROM memories WHERE contact_id IS NULL OR contact_id=? ORDER BY created_at DESC LIMIT ?"
            args = arrayOf(contactId, limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use { c -> while (c.moveToNext()) out.add(readMemory(c)) }
        return out
    }

    override fun allMemories(limit: Int): List<MemoryItem> {
        val out = ArrayList<MemoryItem>()
        readableDatabase.rawQuery("SELECT * FROM memories ORDER BY created_at DESC LIMIT ?", arrayOf(limit.toString())).use { c ->
            while (c.moveToNext()) out.add(readMemory(c))
        }
        return out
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
        readableDatabase.rawQuery("SELECT * FROM persona WHERE id=1", null).use { c ->
            if (!c.moveToFirst()) {
                val p = PersonaState(updatedAt = System.currentTimeMillis())
                savePersona(p)
                return p
            }
            return PersonaState(
                name = c.getString(c.getColumnIndexOrThrow("name")) ?: "小满",
                selfNarrative = c.getString(c.getColumnIndexOrThrow("self_narrative")) ?: "",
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
        writableDatabase.insertWithOnConflict("persona", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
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
            put("stance", a.stance)
            put("narrative", a.narrative)
            put("interaction_count", a.interactionCount)
            put("updated_at", a.updatedAt)
        }
        writableDatabase.insertWithOnConflict("attitudes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun listAttitudes(): List<ContactAttitude> {
        val out = ArrayList<ContactAttitude>()
        readableDatabase.rawQuery("SELECT * FROM attitudes ORDER BY updated_at DESC LIMIT 300", null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ContactAttitude(
                        contactId = c.getString(c.getColumnIndexOrThrow("contact_id")) ?: "",
                        displayName = c.getString(c.getColumnIndexOrThrow("display_name")) ?: "",
                        affinity = c.getDouble(c.getColumnIndexOrThrow("affinity")),
                        trust = c.getDouble(c.getColumnIndexOrThrow("trust")),
                        familiarity = c.getDouble(c.getColumnIndexOrThrow("familiarity")),
                        patience = c.getDouble(c.getColumnIndexOrThrow("patience")),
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

    override fun meta(key: String): String? {
        readableDatabase.rawQuery("SELECT value FROM kv WHERE key=?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    override fun setMeta(key: String, value: String) {
        val cv = ContentValues().apply {
            put("key", key)
            put("value", value)
        }
        writableDatabase.insertWithOnConflict("kv", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun stats(): StoreStats {
        fun count(table: String): Int {
            readableDatabase.rawQuery("SELECT COUNT(*) FROM " + table, null).use { c ->
                return if (c.moveToFirst()) c.getInt(0) else 0
            }
        }
        val day = SimpleDateFormat("yyyyMMdd", Locale.CHINA).format(Date())
        return StoreStats(
            messages = count("messages"),
            memories = count("memories"),
            contacts = count("attitudes"),
            personaVersion = getPersona().version,
            repliesToday = meta("replies_" + day)?.toIntOrNull() ?: 0,
            lastEventAt = meta("last_event_at")?.toLongOrNull() ?: 0L,
        )
    }

    override fun clearContactData(contactId: String) {
        val db = writableDatabase
        db.delete("messages", "talker=?", arrayOf(contactId))
        db.delete("memories", "contact_id=?", arrayOf(contactId))
        db.delete("summaries", "contact_id=?", arrayOf(contactId))
        db.delete("attitudes", "contact_id=?", arrayOf(contactId))
        db.delete("evolutions", "target=?", arrayOf("attitude:" + contactId))
        // P1-4a：清空该联系人的 kv 指针（键名在 Kotlin 侧拼好、只作为参数绑定，防注入）。
        // 不清会让「已清空」的联系人仍保留 media_last_<talker>（重发命中残留媒体）、
        // last_consolidated_<talker> 与 mute_<talker> 沉默开关。
        for (key in KvRetention.contactKeys(contactId)) {
            db.delete("kv", "key=?", arrayOf(key))
        }
    }

    /**
     * P1-4b：删除过期的 `seen_event_*` 去重键（value 为 13 位毫秒时间戳，等宽字符串比较成立）。
     * 用 rawQuery 先数再删，便于调用方记录日志；异常由调用方捕获（清理失败不影响主链路）。
     */
    override fun pruneSeenEvents(cutoff: Long): Int {
        val db = writableDatabase
        var removed = 0
        db.rawQuery(
            "DELETE FROM kv WHERE key LIKE '" + KvRetention.SEEN_EVENT_PREFIX + "%' AND value < ?",
            arrayOf(cutoff.toString()),
        ).use {
            it.moveToFirst()
            removed = it.getInt(0)
        }
        return removed
    }

    /**
     * P1-4c：`vision_desc_*` 条数上限（默认 500）。
     *
     * kv 是 rowid 表，CONFLICT_REPLACE 会按新 rowid 重写，因此 rowid 近似写入时间；
     * 保留 rowid 最大的 [keep] 条（= 最近写入），删除其余。异常由调用方捕获。
     *
     * @return 实际删除的条数（≥0）
     */
    override fun trimVisionDescs(keep: Int): Int {
        if (keep <= 0) return 0
        val db = writableDatabase
        var removed = 0
        db.rawQuery(
            "DELETE FROM kv WHERE key LIKE '" + KvRetention.VISION_DESC_PREFIX + "%' AND key NOT IN " +
                "(SELECT key FROM kv WHERE key LIKE '" + KvRetention.VISION_DESC_PREFIX +
                "%' ORDER BY rowid DESC LIMIT ?)",
            arrayOf(keep.toString()),
        ).use {
            it.moveToFirst()
            removed = it.getInt(0)
        }
        return removed
    }

    /** 清空全部数据（保留数据库结构） */
    fun clearAll() {
        val db = writableDatabase
        listOf("messages", "memories", "summaries", "persona", "evolutions", "attitudes", "tool_audit", "kv").forEach {
            db.delete(it, null, null)
        }
    }

    companion object {
        private const val DB_NAME = "wechatai.db"
        private const val DB_VERSION = DbMigrations.VERSION
    }
}
