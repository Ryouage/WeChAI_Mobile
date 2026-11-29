package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.AsrClient
import com.wechatai.app.core.llm.AsrTransport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语音 ASR 单测（2026-11-29 语音 ASR V1）：注入假 AsrTransport 验证端点/鉴权/表单字段/结果解析/失败回落。
 */
class AsrClientTest {

    private fun provider(url: String = "https://api.example.com/v1", key: String = "sk-test", model: String = "whisper-1") =
        ProviderConfig(type = ProviderConfig.TYPE_OPENAI, name = "t", baseUrl = url, apiKey = key, model = model)

    private class CapturedTransport(val status: Int, val body: String) : AsrTransport {
        var lastUrl: String? = null
        var lastHeaders: Map<String, String>? = null
        var lastFields: Map<String, String>? = null
        var lastFileName: String? = null
        var lastBytes: ByteArray? = null
        override fun postMultipart(
            url: String,
            headers: Map<String, String>,
            fields: Map<String, String>,
            fileField: String,
            fileName: String,
            fileBytes: ByteArray,
            fileMime: String,
        ): Pair<Int, String> {
            lastUrl = url
            lastHeaders = headers
            lastFields = fields
            lastFileName = fileName
            lastBytes = fileBytes
            return status to body
        }
    }

    @Test
    fun `成功转写返回文本`() {
        val t = CapturedTransport(200, JSONObject().put("text", " 你好世界 ").toString())
        val r = AsrClient(provider(), t).transcribe(byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 1, 2))
        assertNotNull(r)
        assertEquals("你好世界", r!!.text)
    }

    @Test
    fun `端点拼接 audio-transcriptions`() {
        val t = CapturedTransport(200, JSONObject().put("text", "x").toString())
        AsrClient(provider("https://api.example.com/v1/"), t).transcribe(byteArrayOf(1))
        assertEquals("https://api.example.com/v1/audio/transcriptions", t.lastUrl)
    }

    @Test
    fun `Bearer 鉴权头与模型语言表单字段`() {
        val t = CapturedTransport(200, JSONObject().put("text", "x").toString())
        AsrClient(provider(), t).transcribe(byteArrayOf(1))
        assertEquals("Bearer sk-test", t.lastHeaders?.get("Authorization"))
        assertEquals("whisper-1", t.lastFields?.get("model"))
        assertEquals("zh", t.lastFields?.get("language"))
        assertEquals("voice.mp3", t.lastFileName)
        assertEquals(1, t.lastBytes?.size)
    }

    @Test
    fun `HTTP 错误返回 null 不抛异常`() {
        val t = CapturedTransport(500, "server error")
        assertNull(AsrClient(provider(), t).transcribe(byteArrayOf(1)))
    }

    @Test
    fun `空 text 返回 null`() {
        val t = CapturedTransport(200, JSONObject().put("text", "  ").toString())
        assertNull(AsrClient(provider(), t).transcribe(byteArrayOf(1)))
    }

    @Test
    fun `空字节返回 null 不发请求`() {
        val t = CapturedTransport(200, JSONObject().put("text", "x").toString())
        assertNull(AsrClient(provider(), t).transcribe(ByteArray(0)))
        assertNull(t.lastUrl)
    }

    @Test
    fun `provider 未配置返回 null`() {
        val t = CapturedTransport(200, JSONObject().put("text", "x").toString())
        assertNull(AsrClient(provider(key = ""), t).transcribe(byteArrayOf(1)))
    }

    @Test
    fun `非 OpenAI 类型返回 null`() {
        val t = CapturedTransport(200, JSONObject().put("text", "x").toString())
        val anthropic = ProviderConfig(type = ProviderConfig.TYPE_ANTHROPIC, name = "t", baseUrl = "https://x", apiKey = "k", model = "m")
        assertNull(AsrClient(anthropic, t).transcribe(byteArrayOf(1)))
    }

    @Test
    fun `响应非法 JSON 返回 null`() {
        val t = CapturedTransport(200, "not-json")
        assertNull(AsrClient(provider(), t).transcribe(byteArrayOf(1)))
    }
}

class AsrConfigTest {
    @Test
    fun `合并开关同步置位 enabled 与 consent`() {
        val cfg = com.wechatai.app.core.config.AsrConfig()
        assertTrue(cfg.withMergedSwitch(true).enabled && cfg.withMergedSwitch(true).consent)
        assertTrue(!cfg.withMergedSwitch(false).enabled && !cfg.withMergedSwitch(false).consent)
    }

    @Test
    fun `isConfigured 要求双开加 provider 完整`() {
        val p = ProviderConfig(type = ProviderConfig.TYPE_OPENAI, name = "t", baseUrl = "https://x", apiKey = "k", model = "m")
        assertTrue(com.wechatai.app.core.config.AsrConfig(enabled = true, consent = true, provider = p).isConfigured())
        assertTrue(!com.wechatai.app.core.config.AsrConfig(enabled = true, consent = false, provider = p).isConfigured())
        assertTrue(!com.wechatai.app.core.config.AsrConfig(enabled = true, consent = true).isConfigured())
    }

    @Test
    fun `JSON 往返保留字段`() {
        val p = ProviderConfig(type = ProviderConfig.TYPE_OPENAI, name = "asr名", baseUrl = "https://b", apiKey = "k", model = "whisper-1")
        val cfg = com.wechatai.app.core.config.AsrConfig(enabled = true, consent = true, provider = p, maxSeconds = 120)
        val back = com.wechatai.app.core.config.AsrConfig.fromJson(cfg.toJson())
        assertEquals(true, back.enabled)
        assertEquals(true, back.consent)
        assertEquals("https://b", back.provider.baseUrl)
        assertEquals(120, back.maxSeconds)
    }
}
