package com.wechatai.app.core.util

/**
 * 重启微信（2026-11-29，任务 3）：供首页「重启微信」按钮调用。
 *
 * 机制：普通 App 无权 force-stop 其他应用，依赖设备 KernelSU（root 框架）对
 * `com.wechatai.app` 的 allow_su profile 授权——App 进程内可执行 `su -c <cmd>`。
 * 流程：su 强停 com.tencent.mm → 等待进程退出 → 延时 1.5s（避免 ROM 立即拉起的竞态）
 * → 用 LAUNCHER intent 拉起微信 → 等 pidof 确认进程存活。
 *
 * 约束（红线）：
 * - 仅重启微信（包名固定 com.tencent.mm），不接受任意包名——避免被滥用为任意杀进程工具；
 * - 失败只返回 false + 原因，不抛异常、不影响 App 自身服务；
 * - su 不可用（未授权/无 root 设备）时明确报错提示，不静默失败。
 */
object WeChatRestarter {

    private const val WECHAT_PACKAGE = "com.tencent.mm"
    private const val WECHAT_ACTIVITY = "com.tencent.mm/.ui.LauncherUI"

    /** 执行器抽象：默认 Runtime.exec，测试注入用 */
    fun interface CommandRunner {
        /** 返回 (exitCode, stdout+stderr)；超时/异常返回 (-1, 错误信息) */
        fun exec(command: String, timeoutMs: Long): Pair<Int, String>
    }

    val defaultRunner: CommandRunner = CommandRunner { command, timeoutMs ->
        try {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val output = StringBuilder()
            val stdout = process.inputStream.bufferedReader().readText()
            val stderr = process.errorStream.bufferedReader().readText()
            output.append(stdout).append(stderr)
            val finished = process.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (finished) process.exitValue() to output.toString()
            else {
                process.destroy()
                -1 to "timeout"
            }
        } catch (t: Throwable) {
            -1 to (t.message ?: t.toString())
        }
    }

    /**
     * 重启微信。返回 Result：成功 = 进程已被拉起；失败含用户可读原因。
     * 整体耗时上限约 25s（强停 8s + 拉起 12s + 延时），在调用方 IO 协程执行。
     */
    fun restart(runner: CommandRunner = defaultRunner): Result<Unit> {
        // 1) su 可用性检查（未授权的 KernelSU 设备/无 root 设备会在此失败）
        val idCheck = runner.exec("su -c id", 8_000L)
        if (idCheck.first != 0 || !idCheck.second.contains("uid=0")) {
            return failure("su 不可用（设备未 root 或未授权本 App）：${idCheck.second.trim().take(80)}")
        }
        // 2) 强停微信
        val stop = runner.exec("su -c am force-stop $WECHAT_PACKAGE", 8_000L)
        if (stop.first != 0) {
            return failure("停止微信失败：${stop.second.trim().take(80)}")
        }
        // 3) 等待进程退出（最多 3 次 × 1s）
        var stopped = false
        repeat(3) {
            val pid = runner.exec("pidof $WECHAT_PACKAGE", 3_000L)
            if (pid.second.isBlank()) {
                stopped = true
                return@repeat
            }
            Thread.sleep(1_000L)
        }
        if (!stopped) {
            // 部分进程残留不阻断——继续尝试拉起（force-stop 已下发，微信侧表现通常已停止）
        }
        // 4) 延时 1.5s：避开 ColorOS 对「刚杀死的应用立即重启」的缓存恢复竞态
        Thread.sleep(1_500L)
        // 5) 拉起微信（LAUNCHER intent；su 保证跨应用启动权限）
        val start = runner.exec("su -c am start -n $WECHAT_ACTIVITY", 8_000L)
        if (start.first != 0) {
            return failure("启动微信失败：${start.second.trim().take(80)}")
        }
        // 6) 确认进程存活（最多 3 次 × 2s）
        repeat(3) {
            Thread.sleep(2_000L)
            val pid = runner.exec("pidof $WECHAT_PACKAGE", 3_000L)
            if (pid.second.isNotBlank()) {
                return Result.success(Unit)
            }
        }
        return failure("微信进程未在预期时间内启动（可手动点开微信图标确认）")
    }

    private fun failure(msg: String) = Result.failure<Unit>(IllegalStateException(msg))
}
