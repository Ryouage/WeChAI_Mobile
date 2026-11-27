package com.wechatai.app.data

/**
 * C4.2（DB v2）：数据库版本与迁移 SQL（纯 JVM 常量，便于单测校验迁移契约）。
 *
 * v1 → v2：messages 表增加媒体列；旧数据 msg_type 默认 'text'、media_path/media_md5 为 NULL。
 * 迁移只做 ALTER TABLE ADD COLUMN（可重复安全），不重建表、不丢旧数据。
 */
object DbMigrations {

    const val VERSION = 2

    val V1_TO_V2: List<String> = listOf(
        "ALTER TABLE messages ADD COLUMN msg_type TEXT DEFAULT 'text'",
        "ALTER TABLE messages ADD COLUMN media_path TEXT",
        "ALTER TABLE messages ADD COLUMN media_md5 TEXT",
    )

    /** 返回从 oldVersion 升级到 newVersion 需要执行的 SQL（当前只支持 v0/v1 → v2） */
    fun sqlFor(oldVersion: Int, newVersion: Int): List<String> {
        if (newVersion <= oldVersion) return emptyList()
        val out = ArrayList<String>()
        if (oldVersion < 2) out.addAll(V1_TO_V2)
        return out
    }
}
