package com.wechatai.app.core

import com.wechatai.app.core.agent.SlowRequestGuard
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.media.LlmVisionDescriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * P2-8：慢请求保护——视觉请求超时只能收紧到 30s，不能放宽；主模型链路不受影响。
 *
 * 纯 JVM：用可注入的 transport 记录实际传入的 readTimeout，不发起真实网络请求。
 */
class SlowRequestGuardTest {

    /** 记录每次 post 的 readTimeout，并按需返回成功/失败响应 */
    private class RecordingTransport(
        private val body: String? = "{\"choices\":[{\"message\":{\"content\":\"一只猫\"}}]}",
    ) : LlmTransport {
        val readTimeouts = ArrayList<Long>()
        override fun post(
            url: String,
            headers: Map<String, String>,
            body: String,
            connectTimeoutMs: Long,
            readTimeoutMs: Long,
        ): HttpResponse {
            readTimeouts.add(readTimeoutMs)
            return if (this.body == null) HttpResponse(500, "boom") else HttpResponse(200, this.body)
        }

        override fun get(
            url: String,
            headers: Map<String, String>,
            connectTimeoutMs: Long,
            readTimeoutMs: Long,
        ): HttpResponse {
            readTimeouts.add(readTimeoutMs)
            return HttpResponse(200, "{}")
        }
    }

    private fun tempJpeg(): File {
        val f = File.createTempFile("wcai-guard-", ".jpg")
        // 至少 12 字节：ImageDescriber.mimeOf 要求 size >= 12 才判 MIME
        f.writeBytes(
            byteArrayOf(
                0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10,
                0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0xD9.toByte(),
            )
        )
        return f
    }

    private fun visionConfig(timeoutMs: Long, model: String = "vision-model"): VisionConfig = VisionConfig(
        enabled = true,
        consent = true,
        provider = ProviderConfig(
            type = ProviderConfig.TYPE_OPENAI,
            name = "v",
            baseUrl = "https://vision.local/v1",
            apiKey = "k",
            model = model,
            timeoutMs = timeoutMs,
        ),
    )

    // ---------- 纯函数层 ----------

    @Test
    fun capsOversizedConfiguredTimeoutToOneSlot() {
        assertEquals("超过 30s 应收紧到 30s", 30_000L, SlowRequestGuard.effectiveVisionTimeoutMs(120_000L))
        assertEquals(30_000L, SlowRequestGuard.effectiveVisionTimeoutMs(60_000L))
        assertEquals("恰好 30s 不变", 30_000L, SlowRequestGuard.effectiveVisionTimeoutMs(30_000L))
    }

    @Test
    fun neverLoosensTimeoutBelowConfigured() {
        // 只能收紧不能放宽：配置比上限小时，尊重配置
        assertEquals(10_000L, SlowRequestGuard.effectiveVisionTimeoutMs(10_000L))
        assertEquals(5_000L, SlowRequestGuard.effectiveVisionTimeoutMs(5_000L))
    }

    @Test
    fun clampsAbsurdlySmallOrZeroTimeout() {
        assertEquals("0/负数按上限处理", 30_000L, SlowRequestGuard.effectiveVisionTimeoutMs(0L))
        assertEquals(30_000L, SlowRequestGuard.effectiveVisionTimeoutMs(-1L))
        assertEquals("过小值抬到最低可用", 3_000L, SlowRequestGuard.effectiveVisionTimeoutMs(1L))
        assertEquals(3_000L, SlowRequestGuard.effectiveVisionTimeoutMs(2_500L))
    }

    @Test
    fun reportsWhetherCapApplied() {
        assertTrue("120s 会被收紧", SlowRequestGuard.isVisionTimeoutCapped(120_000L))
        assertTrue(SlowRequestGuard.isVisionTimeoutCapped(30_001L))
        assertFalse("30s 不需要收紧", SlowRequestGuard.isVisionTimeoutCapped(30_000L))
        assertFalse(SlowRequestGuard.isVisionTimeoutCapped(5_000L))
        assertFalse("未配置不算收紧", SlowRequestGuard.isVisionTimeoutCapped(0L))
    }

    // ---------- 真实调用路径 ----------

    @Test
    fun visionCallUsesCappedTimeoutInsteadOfConfigured() {
        val transport = RecordingTransport()
        val describer = LlmVisionDescriber(transport)
        val file = tempJpeg()
        try {
            val result = describer.describeDetailed(file.absolutePath, visionConfig(120_000L))
            assertTrue("视觉识别应成功", result != null && result.description.isNotBlank())
            assertEquals("应按防误配后的 30s 发起请求，而不是用户的 120s", 30_000L, transport.readTimeouts.single())
        } finally {
            Files.deleteIfExists(file.toPath())
        }
    }

    @Test
    fun visionCallKeepsSmallerConfiguredTimeout() {
        val transport = RecordingTransport()
        val describer = LlmVisionDescriber(transport)
        val file = tempJpeg()
        try {
            describer.describeDetailed(file.absolutePath, visionConfig(8_000L))
            assertEquals("配置本就小于上限时不得被放大", 8_000L, transport.readTimeouts.single())
        } finally {
            Files.deleteIfExists(file.toPath())
        }
    }

    @Test
    fun visionTimeoutFailureStillDegradesToNull() {
        // 上游超时/异常 → 返回 null（调用方按既有降级回落占位），不抛出
        val transport = RecordingTransport(body = null)
        val describer = LlmVisionDescriber(transport)
        val file = tempJpeg()
        try {
            assertNull("失败必须返回 null 而不是抛异常", describer.describeDetailed(file.absolutePath, visionConfig(200_000L)))
            assertEquals("失败路径同样走收紧后的超时", 30_000L, transport.readTimeouts.single())
        } finally {
            Files.deleteIfExists(file.toPath())
        }
    }

    @Test
    fun disabledVisionDoesNotMakeAnyRequest() {
        val transport = RecordingTransport()
        val describer = LlmVisionDescriber(transport)
        val file = tempJpeg()
        try {
            val off = visionConfig(120_000L).copy(consent = false)
            assertNull(describer.describeDetailed(file.absolutePath, off))
            assertTrue("双开关未开时不得发起请求", transport.readTimeouts.isEmpty())
        } finally {
            Files.deleteIfExists(file.toPath())
        }
    }
}
