package com.wechatai.app.data

import com.wechatai.app.core.memory.ContactBio
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.model.MESSAGE_FUTURE_SKEW_MS
import com.wechatai.app.core.model.MESSAGE_SECONDS_THRESHOLD

/**
 * DB schema 的建表/建索引 SQL（纯 JVM 常量，可被测试拿到真实 SQLite 上执行）。
 *
 * 之所以集中到常量：C4.2 的 v1→v2 迁移只有在**真实 SQLite** 上执行过才能证明「旧数据保留、新列生效」；
 * 原来的契约单测只能断言 SQL 字符串形态。onCreate 与迁移测试共用同一份 SQL，避免两边漂移。
 */
object DbSchema {
    private const val NORMALIZED_TIME = "(CASE WHEN create_time > 0 AND create_time < $MESSAGE_SECONDS_THRESHOLD " +
        "THEN create_time * 1000 ELSE coalesce(create_time, 0) END)"
    const val MESSAGE_TIME = "(CASE WHEN $NORMALIZED_TIME BETWEEN $MESSAGE_SECONDS_THRESHOLD AND " +
        "(CAST(strftime('%s', 'now') AS INTEGER) * 1000 + $MESSAGE_FUTURE_SKEW_MS) THEN $NORMALIZED_TIME ELSE 0 END)"
    const val MESSAGE_ORDER = "$MESSAGE_TIME DESC, _id DESC"

    const val PRUNE_SEEN_EVENTS = "(key GLOB '${KvRetention.SEEN_EVENT_PREFIX}*' OR " +
        "key GLOB '${KvRetention.SCOPED_EVENT_PREFIX}*') AND " +
        "value <> '' AND value NOT GLOB '*[^0-9]*' AND CAST(value AS INTEGER) < CAST(? AS INTEGER)"
    const val PRUNE_DAILY_REPLIES = "key GLOB 'replies_[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]' AND key < ?"
    const val TRIM_VISION_DESCS = "key GLOB '${KvRetention.VISION_DESC_PREFIX}*' AND rowid NOT IN " +
        "(SELECT rowid FROM kv WHERE key GLOB '${KvRetention.VISION_DESC_PREFIX}*' ORDER BY rowid DESC LIMIT ?)"
    const val DELETE_OWNER_VISION_DESCS = "key GLOB ? AND instr(substr(key, ?), '_') = 0"


    /** v2（当前）messages 建表语句（含 C4.2 的 msg_type/media_path/media_md5） */
    const val MESSAGES_V2 = "CREATE TABLE messages (_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, talker TEXT NOT NULL, sender TEXT, sender_name TEXT, is_self INTEGER, text TEXT, create_time INTEGER, event_id TEXT, msg_type TEXT DEFAULT 'text', media_path TEXT, media_md5 TEXT)"

    /** v1（C4.2 之前）messages 建表语句：只有 9 列，用于模拟旧库 */
    const val MESSAGES_V1 = "CREATE TABLE messages (_id INTEGER PRIMARY KEY AUTOINCREMENT, msg_id INTEGER, talker TEXT NOT NULL, sender TEXT, sender_name TEXT, is_self INTEGER, text TEXT, create_time INTEGER, event_id TEXT)"

    const val ATTITUDES_V3 = "CREATE TABLE attitudes (contact_id TEXT PRIMARY KEY, display_name TEXT, affinity REAL, trust REAL, familiarity REAL, patience REAL, stance TEXT, narrative TEXT, interaction_count INTEGER, updated_at INTEGER)"
    const val CONTACTS = "CREATE TABLE IF NOT EXISTS contacts (wxid TEXT PRIMARY KEY, nickname TEXT NOT NULL DEFAULT '', remark TEXT NOT NULL DEFAULT '', synced_at INTEGER NOT NULL, owner_wxid TEXT NOT NULL DEFAULT '')"
    const val DELETE_STALE_CONTACTS = "DELETE FROM contacts WHERE owner_wxid <> ? OR ? = 1"
    const val DELETE_DIRECTORY_CONTACT = "DELETE FROM contacts WHERE wxid = ?"
    const val UPSERT_CONTACT = "INSERT OR REPLACE INTO contacts (wxid, nickname, remark, synced_at, owner_wxid) VALUES (?, ?, ?, ?, ?)"
    const val COUNT_DIRECTORY_CONTACTS = "SELECT COUNT(*) FROM contacts"
    const val CONTACT_POLICIES = "SELECT key, value FROM kv WHERE key GLOB '${MemoryPolicy.KEY_PREFIX}*'"
    const val CONTACT_BIOS = "SELECT key, value FROM kv WHERE key GLOB '${ContactBio.KEY_PREFIX}*'"
    const val COUNT_CONTACT_UNION = "SELECT COUNT(*) FROM (SELECT contact_id FROM attitudes UNION SELECT wxid FROM contacts)"

    val CLEAR_ALL_TABLES: List<String> = listOf(
        "messages", "memories", "summaries", "persona", "evolutions", "attitudes", "contacts", "tool_audit", "kv",
    )

    /** v1 的 messages 列（顺序与 MESSAGES_V1 一致） */
    val MESSAGES_V1_COLUMNS: List<String> = listOf(
        "_id", "msg_id", "talker", "sender", "sender_name", "is_self", "text", "create_time", "event_id",
    )

    /** v2 的 messages 列（顺序与 MESSAGES_V2 一致） */
    val MESSAGES_V2_COLUMNS: List<String> = MESSAGES_V1_COLUMNS + listOf("msg_type", "media_path", "media_md5")

    /** 全部建表/建索引语句（onCreate 执行）。 */
    val CREATE_ALL: List<String> = listOf(
        MESSAGES_V2,
        "CREATE INDEX idx_messages_talker ON messages(talker, create_time)",
        "CREATE TABLE memories (_id INTEGER PRIMARY KEY AUTOINCREMENT, contact_id TEXT, kind TEXT, text TEXT, importance INTEGER, emotion REAL, tags TEXT, source TEXT, confidence REAL, created_at INTEGER, last_access_at INTEGER, access_count INTEGER, expires_at INTEGER)",
        "CREATE INDEX idx_memories_contact ON memories(contact_id, created_at)",
        "CREATE TABLE summaries (contact_id TEXT PRIMARY KEY, display_name TEXT, summary TEXT, topics TEXT, message_count INTEGER, updated_at INTEGER)",
        "CREATE TABLE persona (id INTEGER PRIMARY KEY CHECK(id=1), name TEXT, self_narrative TEXT, traits TEXT, style TEXT, values_json TEXT, boundaries_json TEXT, version INTEGER, updated_at INTEGER)",
        "CREATE TABLE evolutions (_id INTEGER PRIMARY KEY AUTOINCREMENT, target TEXT, version INTEGER, before_text TEXT, after_text TEXT, reason TEXT, created_at INTEGER)",
        "CREATE INDEX idx_evolutions_target ON evolutions(target, created_at)",
        "CREATE TABLE attitudes (contact_id TEXT PRIMARY KEY, display_name TEXT, affinity REAL, trust REAL, familiarity REAL, patience REAL, stance TEXT, narrative TEXT, interaction_count INTEGER, updated_at INTEGER, loyalty REAL NOT NULL DEFAULT 0, special_state TEXT NOT NULL DEFAULT '', last_private_owner TEXT NOT NULL DEFAULT '')",
        CONTACTS,
        "CREATE TABLE tool_audit (_id INTEGER PRIMARY KEY AUTOINCREMENT, request_id TEXT, tool TEXT, args TEXT, result_summary TEXT, ok INTEGER, duration_ms INTEGER, created_at INTEGER)",
        "CREATE TABLE kv (key TEXT PRIMARY KEY, value TEXT)",
    )
}
