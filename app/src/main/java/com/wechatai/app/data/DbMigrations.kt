package com.wechatai.app.data

/**
 * 数据库版本与迁移 SQL（纯 JVM 常量，便于单测校验迁移契约）。
 *
 * v1 → v2：messages 表增加媒体列；旧数据 msg_type 默认 'text'、media_path/media_md5 为 NULL。
 * v2 → v3：新增账号好友通讯录表。
 * v3 → v4：联系人忠诚度、特殊关系快照和最近私聊账号。
 */
object DbMigrations {

    const val VERSION = 4

    private val messageV2Columns = listOf(
        "msg_type" to "TEXT DEFAULT 'text'",
        "media_path" to "TEXT",
        "media_md5" to "TEXT",
    )

    private val attitudeColumns = mapOf(
        "loyalty" to "REAL NOT NULL DEFAULT 0",
        "special_state" to "TEXT NOT NULL DEFAULT ''",
        "last_private_owner" to "TEXT NOT NULL DEFAULT ''",
    )

    val V1_TO_V2: List<String> = messageV2Columns.map { (name, type) ->
        "ALTER TABLE messages ADD COLUMN $name $type"
    }

    fun sqlFor(
        oldVersion: Int,
        newVersion: Int,
        existingAttitudeColumns: Set<String> = emptySet(),
        existingMessageColumns: Set<String> = emptySet(),
    ): List<String> {
        if (newVersion <= oldVersion) return emptyList()
        val out = ArrayList<String>()
        if (oldVersion < 2 && newVersion >= 2) {
            for ((name, type) in messageV2Columns) {
                if (name !in existingMessageColumns) out.add("ALTER TABLE messages ADD COLUMN $name $type")
            }
        }
        if (oldVersion < 3 && newVersion >= 3) out.add(DbSchema.CONTACTS)
        if (oldVersion < 4 && newVersion >= 4) {
            for ((name, type) in attitudeColumns) {
                if (name !in existingAttitudeColumns) out.add("ALTER TABLE attitudes ADD COLUMN $name $type")
            }
        }
        return out
    }
}
