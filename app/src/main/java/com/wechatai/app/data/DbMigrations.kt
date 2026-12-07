package com.wechatai.app.data

/**
 * 数据库版本与迁移 SQL（纯 JVM 常量，便于单测校验迁移契约）。
 *
 * v1 → v2：messages 表增加媒体列；旧数据 msg_type 默认 'text'、media_path/media_md5 为 NULL。
 * v2 → v3：新增账号好友通讯录表。
 */
object DbMigrations {

    const val VERSION = 3

    val V1_TO_V2: List<String> = listOf(
        "ALTER TABLE messages ADD COLUMN msg_type TEXT DEFAULT 'text'",
        "ALTER TABLE messages ADD COLUMN media_path TEXT",
        "ALTER TABLE messages ADD COLUMN media_md5 TEXT",
    )

    fun sqlFor(oldVersion: Int, newVersion: Int): List<String> {
        if (newVersion <= oldVersion) return emptyList()
        val out = ArrayList<String>()
        if (oldVersion < 2 && newVersion >= 2) out.addAll(V1_TO_V2)
        if (oldVersion < 3 && newVersion >= 3) out.add(DbSchema.CONTACTS)
        return out
    }
}
