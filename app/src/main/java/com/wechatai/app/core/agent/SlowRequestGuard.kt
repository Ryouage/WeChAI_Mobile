package com.wechatai.app.core.agent

/**
 * P2-8：慢请求保护（纯 JVM，便于单测）。
 *
 * 背景：一条媒体事件的端到端耗时 = 视觉识别 + 主模型两段。视觉走 `settings.vision.provider.timeoutMs`
 * （默认 60s，可被用户配到更大），主模型另有一段。极端情况下单条事件可占用约 2 分钟；插件单 worker
 * 同步等待，App HTTP 池只有 4 线程，连环发图会互相排队。
 *
 * 设计边界（**刻意保守**）：
 *  - 只对**视觉**收紧，主模型超时不动（主模型慢是模型特性，收紧会误伤正常长回复）；
 *  - 视觉上限 = `min(provider.timeoutMs, MAX_VISION_MS)`，即**只能收紧、不能放宽**；
 *  - 收紧后只是提前失败 → 按既有降级路径回落占位（Phase A 文案），不影响文字回复。
 */
object SlowRequestGuard {

    /** 视觉识别单次硬上限（审查建议 30s；实测 deepseek-flash 单张 1~5s，留足余量） */
    const val MAX_VISION_MS = 30_000L

    /** 视觉超时的最小可用值（防止用户配成 1ms 导致必然失败） */
    const val MIN_VISION_MS = 3_000L

    /**
     * 计算视觉请求实际使用的读超时。
     *
     * @param configuredMs 用户为视觉 provider 配置的超时（可能很大，也可能很小/为 0）
     * @return 落在 [MIN_VISION_MS, MAX_VISION_MS] 内，且**不超过配置值**（配置本身更小时尊重配置但不低于最小值）
     */
    fun effectiveVisionTimeoutMs(configuredMs: Long): Long {
        val base = if (configuredMs <= 0L) MAX_VISION_MS else configuredMs
        return base.coerceAtMost(MAX_VISION_MS).coerceAtLeast(MIN_VISION_MS)
    }

    /** 是否被本守卫收紧（仅用于日志/诊断，说明本次视觉用的是上限而不是用户配置值） */
    fun isVisionTimeoutCapped(configuredMs: Long): Boolean =
        configuredMs > 0L && configuredMs > MAX_VISION_MS
}
