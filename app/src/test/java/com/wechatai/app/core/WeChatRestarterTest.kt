package com.wechatai.app.core

import com.wechatai.app.core.util.WeChatRestarter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WeChatRestarter 单测（2026-11-29）：用注入 CommandRunner 模拟各分支，不执行真实 su。
 */
class WeChatRestarterTest {

    /** 按命令片段匹配（片段从长到短排序，避免 'id' 误匹配 'pidof' 的子串） */
    private fun runner(responses: Map<String, Pair<Int, String>>): WeChatRestarter.CommandRunner {
        val ordered = responses.entries.sortedByDescending { it.key.length }
        return WeChatRestarter.CommandRunner { command, _ ->
            ordered.firstOrNull { command.contains(it.key) }?.value ?: (0 to "")
        }
    }

    @Test
    fun `su 不可用时失败并给原因`() {
        val r = runner(mapOf("su -c id" to (1 to "su: inaccessible or not found")))
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("su 不可用"))
    }

    @Test
    fun `su 返回非 root uid 时失败`() {
        val r = runner(mapOf("id" to (0 to "uid=10181")))
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isFailure)
    }

    @Test
    fun `强停失败时返回失败`() {
        val r = runner(
            mapOf(
                "id" to (0 to "uid=0(root)"),
                "force-stop" to (1 to "Error: java.lang.SecurityException"),
            )
        )
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("停止微信失败"))
    }

    @Test
    fun `启动失败时返回失败`() {
        val r = runner(
            mapOf(
                "id" to (0 to "uid=0(root)"),
                "force-stop" to (0 to ""),
                "pidof" to (0 to ""),
                "am start" to (1 to "Error: Activity not started"),
            )
        )
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("启动微信失败"))
    }

    @Test
    fun `拉起后 pidof 有 pid 时成功`() {
        val r = runner(
            mapOf(
                "id" to (0 to "uid=0(root)"),
                "force-stop" to (0 to ""),
                "pidof" to (0 to "29753"),
                "am start" to (0 to "Starting: Intent..."),
            )
        )
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isSuccess)
    }

    @Test
    fun `拉起后 pidof 始终为空时超时失败`() {
        val r = runner(
            mapOf(
                "id" to (0 to "uid=0(root)"),
                "force-stop" to (0 to ""),
                "pidof" to (0 to ""),
                "am start" to (0 to "Starting: Intent..."),
            )
        )
        val result = WeChatRestarter.restart(r)
        assertTrue(result.isFailure)
        assertFalse(result.exceptionOrNull()!!.message!!.isBlank())
    }

    @Test
    fun `强停后进程短暂残留仍继续走拉起流程`() {
        // pidof 第一次返回残留 pid、之后返回空（模拟进程退出延迟）
        var pidCall = 0
        val r = WeChatRestarter.CommandRunner { command, _ ->
            when {
                command.contains("su -c id") -> 0 to "uid=0(root)"
                command.contains("force-stop") -> 0 to ""
                command.contains("pidof") -> {
                    pidCall++
                    if (pidCall == 1) 0 to "12345" else 0 to "29753"
                }
                command.contains("am start") -> 0 to "Starting"
                else -> 0 to ""
            }
        }
        val result = WeChatRestarter.restart(r)
        // 残留一次 pid、之后拉起成功 → 最终成功
        assertEquals(true, result.isSuccess)
    }
}
