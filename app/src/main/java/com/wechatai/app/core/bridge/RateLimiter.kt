package com.wechatai.app.core.bridge

import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

/**
 * 服务端限频（审查「测试缺口 8」）：每个会话一个 60s 滑动窗口队列，超过上限即拒绝。
 *
 * 从 AppContainer 抽出为纯 JVM 类，便于对**时间窗口翻转**与**并发**做确定性测试；
 * AppContainer.allowRate 委托给它（行为完全一致：窗口内计数 >= 上限则拒绝且不计数）。
 */
class RateLimiter(private val windowMs: Long = 60_000L) {

    private val queues = ConcurrentHashMap<String, ArrayDeque<Long>>()

    /** 记录一次放行并返回 true；窗口内已达上限则返回 false（不记录本次）。 */
    @Synchronized
    fun allow(talker: String, maxPerMin: Int, now: Long): Boolean {
        if (maxPerMin <= 0) return true // 0/负数表示不限制（与历史行为一致）
        val queue = queues.getOrPut(talker) { ArrayDeque() }
        synchronized(queue) {
            while (queue.isNotEmpty() && queue.first() < now - windowMs) queue.removeFirst()
            if (queue.size >= maxPerMin) return false
            queue.addLast(now)
            return true
        }
    }

    /** 当前窗口内已计数（测试与诊断用） */
    fun countInWindow(talker: String, now: Long): Int {
        val queue = queues[talker] ?: return 0
        synchronized(queue) {
            while (queue.isNotEmpty() && queue.first() < now - windowMs) queue.removeFirst()
            return queue.size
        }
    }

    /** 清理空闲会话队列（P3-10：按 talker 无限增长的小对象） */
    fun pruneIdle(now: Long): Int {
        var removed = 0
        for (key in queues.keys.toList()) {
            val queue = queues[key] ?: continue
            val empty = synchronized(queue) {
                while (queue.isNotEmpty() && queue.first() < now - windowMs) queue.removeFirst()
                queue.isEmpty() && queues.remove(key, queue)
            }
            if (empty) removed++
        }
        return removed
    }
}
