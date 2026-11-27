package com.wechatai.app.core.memory

/**
 * P2-4：按会话（联系人 / 群）控制「记忆写入」的策略（纯 JVM，便于单测）。
 *
 * 两层判定：
 *  1. **全局**：`ToolPermissions.memory_save` 为 auto 才可能写入（默认 off —— 见 ToolPermissions.DEFAULT_MODES）；
 *  2. **会话级**：在全局允许的前提下，可对某个 talker 单独关闭（`kv` 键 `memory_policy_<talker>`）。
 *
 * 会话级三态来自 kv 值：
 *  - 键不存在 → 跟随全局（`inherit`）；
 *  - `"1"` → 该会话禁止写入；
 *  - `"0"` → 该会话显式允许。
 *
 * 群聊按会话处理：`talker` 就是群 id（`xxx@chatroom`），与记忆归属（`contactId`）一致。
 */
object MemoryPolicy {

    /** kv 键前缀（与 KvRetention 同构，清空联系人数据时必须一并删除） */
    const val KEY_PREFIX = "memory_policy_"

    /** 会话级状态：跟随全局 / 显式关闭 / 显式开启 */
    const val STATE_INHERIT = "inherit"
    const val STATE_OFF = "off"
    const val STATE_ON = "on"

    fun keyFor(talker: String): String = KEY_PREFIX + talker

    /** 从 kv 原始值解析会话级状态（未知值一律按「遵循全局」，避免脏数据误开） */
    fun stateOf(raw: String?): String = when (raw?.trim()) {
        "1" -> STATE_OFF
        "0" -> STATE_ON
        else -> STATE_INHERIT
    }

    /** 会话级状态 → kv 值；`inherit` 返回 null（表示删除该键） */
    fun valueFor(state: String): String? = when (state) {
        STATE_OFF -> "1"
        STATE_ON -> "0"
        else -> null
    }

    /**
     * 该会话是否允许**写入**记忆（`memory_save` 与自动巩固都会用到）。
     *
     * @param globalMemorySaveAllowed 全局工具权限是否为 auto（`ToolPermissions.isAllowed("memory_save")`）
     * @param rawStateFromKv 该会话的 kv 原始值（`db.meta(keyFor(talker))`）
     */
    fun writingAllowed(globalMemorySaveAllowed: Boolean, rawStateFromKv: String?): Boolean =
        when (stateOf(rawStateFromKv)) {
            // 显式关闭优先于全局：即使全局开了，这个会话也不写
            STATE_OFF -> false
            STATE_ON -> true
            else -> globalMemorySaveAllowed
        }

    /** 给 UI/日志用的中文说明 */
    fun describe(state: String): String = when (state) {
        STATE_OFF -> "已关闭（该会话不写记忆）"
        STATE_ON -> "已开启（覆盖全局设置）"
        else -> "跟随全局"
    }
}
