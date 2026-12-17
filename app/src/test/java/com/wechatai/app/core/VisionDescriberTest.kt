package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.media.LlmVisionDescriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Phase B2：视觉模型描述器（请求格式/失败降级）单测，纯 JVM */
class VisionDescriberTest {

    private val jpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
        0x00, 0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
        0xFF.toByte(), 0xD9.toByte(),
    )

    private fun cfg(
        type: String = ProviderConfig.TYPE_OPENAI,
        enabled: Boolean = true,
        consent: Boolean = true,
    ): VisionConfig = VisionConfig(
        enabled = enabled,
        consent = consent,
        provider = ProviderConfig(
            type = type,
            name = "Vision",
            baseUrl = "https://vision.local/v1",
            apiKey = "k",
            model = "vl",
        ),
        maxTokens = 100,
    )

    private fun tempImage(bytes: ByteArray): String {
        val f = Files.createTempFile("vision-test-", ".jpg")
        Files.write(f, bytes)
        return f.toAbsolutePath().toString()
    }

    @Test
    fun describesImageWithDataUrlForOpenAiCompatible() {
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("一只橘猫趴在窗台上") }
        val desc = LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg())
        assertEquals("一只橘猫趴在窗台上", desc)
        val req = transport.requests.last()
        assertTrue("请求应包含 data URL", req.contains("data:image/jpeg;base64,"))
        assertTrue("请求应为 image_url 结构", req.contains("image_url"))
        assertTrue("请求应携带描述指令", req.contains("描述"))
    }

    @Test
    fun returnsNullWhenFileMissing() {
        val transport = ScriptedTransport()
        assertNull(LlmVisionDescriber(transport).describe("/no/such/file.jpg", cfg()))
        assertTrue("缺失文件不应发起请求", transport.requests.isEmpty())
    }

    @Test
    fun returnsNullForNonImageBytes() {
        val transport = ScriptedTransport()
        val path = tempImage("not an image at all".toByteArray())
        assertNull(LlmVisionDescriber(transport).describe(path, cfg()))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun returnsNullOnHttpError() {
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ -> HttpResponse(500, "{}") }
        assertNull(LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg()))
    }

    @Test
    fun returnsNullWhenVisionDisabledOrNotConsented() {
        val transport = ScriptedTransport()
        assertNull(LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg(enabled = false)))
        assertNull(LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg(consent = false)))
        assertTrue(transport.requests.isEmpty())
    }

    @Test
    fun onlyActualProviderAttemptsAreCountedWhenVisionFails() {
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ -> HttpResponse(500, "{}") }
        }
        val describer = LlmVisionDescriber(transport)
        val path = tempImage(jpeg)
        assertFalse(describer.describeAttempt(path, cfg(), mayUpload = { false }).apiAttempted)
        assertFalse(describer.describeAttempt("/no/such/file.jpg", cfg()).apiAttempted)
        val failure = describer.describeAttempt(path, cfg())
        assertTrue(failure.apiAttempted)
        assertNull(failure.result)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun supportsAnthropicVisionFormat() {
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(200, "{\"content\":[{\"type\":\"text\",\"text\":\"一只橘猫\"}],\"usage\":{}}")
        }
        val desc = LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg(type = ProviderConfig.TYPE_ANTHROPIC))
        assertEquals("一只橘猫", desc)
        val req = transport.requests.last()
        assertTrue("Anthropic 应使用 image content block", req.contains("\"type\":\"image\""))
        assertTrue(req.contains("\"media_type\":\"image/jpeg\""))
    }

    @Test
    fun detailedResultCarriesUsageAndLatency() {
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            ScriptedTransport.openAiText("一只橘猫趴在窗台上")
        }
        val result = LlmVisionDescriber(transport).describeDetailed(tempImage(jpeg), cfg())
        assertNotNull("应返回结构化结果", result)
        assertEquals("一只橘猫趴在窗台上", result!!.description)
        assertEquals("prompt token 应来自响应 usage", 10, result.promptTokens)
        assertEquals("completion token 应来自响应 usage", 5, result.completionTokens)
        assertTrue("耗时应非负", result.latencyMs >= 0L)
        assertEquals(
            "describe 应兼容委托到 describeDetailed",
            "一只橘猫趴在窗台上",
            LlmVisionDescriber(transport).describe(tempImage(jpeg), cfg()),
        )
    }
}
