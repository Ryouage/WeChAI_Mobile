package com.wechatai.app.core.llm

import java.util.UUID

/** Per-turn monotonic durations. The sink receives no request or response data. */
internal class ReplyTiming(
    val requestId: String = newId(),
    private val now: () -> Long = System::nanoTime,
    private val sink: (String) -> Unit = {},
) {
    private var rounds = 0

    fun start(): Long = now()

    fun record(stage: String, started: Long, error: String? = null, round: Int? = null) {
        val elapsed = (now() - started).coerceAtLeast(0) / 1_000_000
        val failure = error?.let { " error=" + safeError(it) }.orEmpty()
        val roundField = round?.let { " round=$it" }.orEmpty()
        sink("reply_timing request_id=$requestId stage=$stage duration_ms=$elapsed$roundField$failure")
    }

    inline fun <T> measure(stage: String, round: Int? = null, work: () -> T): T {
        val started = start()
        try {
            return work().also { record(stage, started, round = round) }
        } catch (e: Exception) {
            record(stage, started, if (e is LlmException) e.code else e.javaClass.simpleName, round)
            throw e
        }
    }

    fun <T> model(work: () -> T): T {
        val previous = currentModel.get()
        val call = ModelCall(this, ++rounds)
        currentModel.set(call)
        return try {
            measure("model_total", call.round, work)
        } finally {
            if (previous == null) currentModel.remove() else currentModel.set(previous)
        }
    }

    internal class ModelCall(val timing: ReplyTiming, val round: Int) {
        inline fun <T> measure(stage: String, work: () -> T): T = timing.measure(stage, round, work)
    }

    companion object {
        // Clients and the transport are synchronous. Keep the scope to a single model call,
        // so vision, ASR, tools and background tasks cannot be attributed to it.
        private val currentModel = ThreadLocal<ModelCall>()
        private val validId = Regex("req-[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
        private val validError = Regex("[A-Za-z_][A-Za-z_0-9]{0,39}")

        fun newId(): String = "req-" + UUID.randomUUID()
        fun idFrom(value: String): String = value.takeIf(validId::matches) ?: newId()
        fun safeError(value: String): String = value.takeIf(validError::matches) ?: "unknown_error"

        inline fun <T> http(stage: String, work: () -> T): T {
            val call = currentModel.get() ?: return work()
            return call.measure(stage, work)
        }
    }
}
