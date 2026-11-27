package com.wechatai.app.core

import com.wechatai.app.core.bridge.RateLimiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 审查「测试缺口 8」：限频窗口翻转与并发行为（纯 JVM，时间由调用方注入，确定性）。
 *
 * 覆盖：窗口内达上限即拒绝且不计数、窗口翻转后恢复、跨会话互不影响、并发下不超发、
 * maxPerMin<=0 不限制、空闲队列清理。
 */
class RateLimiterTest {

    private val t0 = 1_700_000_000_000L

    @Test
    fun rejectsAfterLimitAndDoesNotCountRejectedAttempts() {
        val limiter = RateLimiter()
        repeat(3) { i ->
            assertTrue("第 " + (i + 1) + " 次应放行", limiter.allow("wxid_a", 3, t0 + i))
        }
        assertFalse("超过上限应拒绝", limiter.allow("wxid_a", 3, t0 + 10))
        assertEquals("被拒绝的请求不得计数", 3, limiter.countInWindow("wxid_a", t0 + 10))
        // 拒绝后再过一段时间（仍在窗口内）依旧拒绝
        assertFalse(limiter.allow("wxid_a", 3, t0 + 30_000))
    }

    @Test
    fun windowRollsOverAndAllowsAgain() {
        val limiter = RateLimiter()
        repeat(2) { limiter.allow("wxid_a", 2, t0) }
        assertFalse("窗口内已满", limiter.allow("wxid_a", 2, t0 + 59_999))
        // 第一条已滑出窗口（now - 60000 > 第一个时间戳）→ 应重新放行
        assertTrue("窗口翻转后应放行", limiter.allow("wxid_a", 2, t0 + 60_001))
        assertEquals("窗口内只剩新记录的 1 条（第二条在 t0 也已滑出）", 1, limiter.countInWindow("wxid_a", t0 + 60_001))
    }

    @Test
    fun slidingWindowIsPerTimestampNotFixedBucket() {
        val limiter = RateLimiter()
        assertTrue(limiter.allow("wxid_a", 2, t0))
        assertTrue(limiter.allow("wxid_a", 2, t0 + 59_000))
        assertFalse("两条都还在窗口内", limiter.allow("wxid_a", 2, t0 + 59_500))
        // 第一条在 t0+60001 滑出（59_000 那条仍在）→ 放行 1 条，再下一条仍拒绝
        assertTrue(limiter.allow("wxid_a", 2, t0 + 60_001))
        assertFalse("窗口内仍是 2 条", limiter.allow("wxid_a", 2, t0 + 60_002))
        // t0+59000 那条滑出后又能放行
        assertTrue(limiter.allow("wxid_a", 2, t0 + 119_002))
    }

    @Test
    fun differentTalkersAreIndependent() {
        val limiter = RateLimiter()
        repeat(2) { limiter.allow("wxid_a", 2, t0) }
        assertFalse("A 已满", limiter.allow("wxid_a", 2, t0 + 1))
        assertTrue("B 不受 A 影响", limiter.allow("wxid_b", 2, t0 + 1))
        assertEquals(2, limiter.countInWindow("wxid_a", t0 + 1))
        assertEquals(1, limiter.countInWindow("wxid_b", t0 + 1))
    }

    @Test
    fun zeroOrNegativeLimitMeansUnlimited() {
        val limiter = RateLimiter()
        repeat(100) { assertTrue(limiter.allow("wxid_a", 0, t0 + it.toLong())) }
        repeat(100) { assertTrue(limiter.allow("wxid_a", -5, t0 + it.toLong())) }
        assertEquals("不限制时不计数", 0, limiter.countInWindow("wxid_a", t0))
    }

    @Test
    fun concurrentCallsNeverExceedLimit() {
        val limiter = RateLimiter()
        val limit = 10
        val threads = 8
        val perThread = 50
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val allowed = AtomicInteger()
        try {
            // 所有线程用同一个 now（同一窗口瞬间），竞争同一会话的限频额度
            val futures = (1..threads).map {
                pool.submit {
                    start.await()
                    repeat(perThread) {
                        if (limiter.allow("wxid_a", limit, t0)) allowed.incrementAndGet()
                    }
                }
            }
            start.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals("并发下放行次数必须恰好等于上限", limit, allowed.get())
            assertEquals("窗口内计数等于上限", limit, limiter.countInWindow("wxid_a", t0))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun pruneIdleRemovesOnlyStaleQueues() {
        val limiter = RateLimiter()
        limiter.allow("old", 5, t0)
        limiter.allow("recent", 5, t0 + 120_000)
        val removed = limiter.pruneIdle(t0 + 130_000)
        assertEquals("只清理已滑空的会话", 1, removed)
        assertEquals("已滑空的队列计数为 0", 0, limiter.countInWindow("old", t0 + 130_000))
        assertEquals("近期活跃的会话保留", 1, limiter.countInWindow("recent", t0 + 130_000))
        assertEquals("再清理一次无残留", 0, limiter.pruneIdle(t0 + 130_000))
    }
}
