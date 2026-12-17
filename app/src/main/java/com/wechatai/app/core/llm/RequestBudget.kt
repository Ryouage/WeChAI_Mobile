package com.wechatai.app.core.llm

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 单调时钟期限。同一线程内的模型、媒体与工具请求继承当前事件剩余时间。 */
internal class RequestBudget private constructor(private val deadline: Long) {
    fun remainingMillis(): Long {
        if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw SocketTimeoutException()
        return TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1)
    }

    fun <T> cancelAtDeadline(cancel: () -> Unit, work: () -> T): T {
        val timer = connectionTimeouts.schedule(cancel, remainingMillis(), TimeUnit.MILLISECONDS)
        try {
            return work().also { remainingMillis() }
        } finally {
            timer.cancel(false)
        }
    }

    companion object {
        private val active = ThreadLocal<RequestBudget>()

        fun checkCurrent() {
            active.get()?.remainingMillis()
        }

        fun remainingOr(defaultMs: Long): Long = minOf(defaultMs, active.get()?.remainingMillis() ?: defaultMs)

        fun <T> limit(timeoutMs: Long, startedAt: Long = System.nanoTime(), work: (RequestBudget) -> T): T {
            val previous = active.get()
            val deadline = startedAt + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceIn(1, 600_000))
            val budget = RequestBudget(if (previous == null) deadline else minOf(deadline, previous.deadline))
            active.set(budget)
            try {
                budget.remainingMillis()
                return work(budget)
            } finally {
                if (previous == null) active.remove() else active.set(previous)
            }
        }
    }
}

private val connectionTimeouts = ScheduledThreadPoolExecutor(4) { task ->
    Thread(task, "wcai-http-timeout").apply { isDaemon = true }
}.apply { removeOnCancelPolicy = true }

/** 超期尝试终止阻塞中的连接，且读写路径单独检查剩余时间与字节上限。 */
internal fun <T> withHttpConnection(
    url: String,
    budget: RequestBudget,
    connectTimeoutMs: Long,
    readTimeoutMs: Long,
    work: (HttpURLConnection) -> T,
): T {
    EndpointPolicy.requireAllowedEndpoint(url, "请求地址")
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        val left = budget.remainingMillis()
        connection.connectTimeout = minOf(left, connectTimeoutMs).coerceAtLeast(1).toInt()
        connection.readTimeout = minOf(left, readTimeoutMs).coerceAtLeast(1).toInt()
        connection.instanceFollowRedirects = false
        return budget.cancelAtDeadline(connection::disconnect) { work(connection) }
    } finally {
        connection.disconnect()
    }
}

internal fun InputStream.readBounded(maxBytes: Int, budget: RequestBudget): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8_192)
    while (true) {
        budget.remainingMillis()
        val count = read(buf)
        if (count < 0) break
        if (count > maxBytes - out.size()) return null
        out.write(buf, 0, count)
    }
    budget.remainingMillis()
    return out.toByteArray()
}
