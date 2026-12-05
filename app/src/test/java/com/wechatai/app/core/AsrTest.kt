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

class AsrHttpTransportTest {
    private fun withServer(
        serve: (String, ByteArray, java.io.OutputStream) -> Unit,
        test: (String) -> Unit,
    ) {
        java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1")).use { listener ->
            val worker = Thread {
                while (!listener.isClosed) {
                    val client = try { listener.accept() } catch (_: java.io.IOException) { break }
                    client.use { socket ->
                        socket.soTimeout = 3_000
                        try {
                            val input = java.io.BufferedInputStream(socket.getInputStream())
                            val path = line(input).split(' ')[1]
                            var length = 0
                            while (true) {
                                val header = line(input)
                                if (header.isEmpty()) break
                                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                    length = header.substringAfter(':').trim().toInt()
                                }
                            }
                            val body = ByteArray(length)
                            java.io.DataInputStream(input).readFully(body)
                            serve(path, body, socket.getOutputStream())
                        } catch (_: java.io.IOException) {
                            // 客户端超期断开时，服务端可能无法继续写入。
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            try {
                test("http://127.0.0.1:${listener.localPort}")
            } finally {
                listener.close()
                worker.join(2_000)
            }
        }
    }

    private fun line(input: java.io.InputStream): String = buildString {
        while (true) {
            val byte = input.read()
            if (byte == '\n'.code) break
            if (byte < 0) throw java.io.EOFException()
            if (byte != '\r'.code) append(byte.toChar())
        }
    }

    private fun request(base: String, path: String, timeoutMs: Long = 3_000): Pair<Int, String> =
        com.wechatai.app.core.llm.UrlConnectionAsrTransport(timeoutMs).postMultipart(
            base + path, mapOf("Authorization" to "Bearer synthetic-test-credential"),
            mapOf("language" to "zh"), "file", "voice.wav", byteArrayOf(1, 2, 3), "audio/wav",
        )

    @Test
    fun sendsMultipartAndDoesNotFollowRedirect() {
        val nextCalls = java.util.concurrent.atomic.AtomicInteger()
        val received = java.util.concurrent.atomic.AtomicReference<ByteArray>()
        withServer(
            serve = { path, body, out ->
                if (path == "/redirect") {
                    received.set(body)
                    out.write("HTTP/1.1 307 Temporary Redirect\r\nLocation: /next\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    nextCalls.incrementAndGet()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                }
            },
        ) { base ->
            assertEquals(307 to "", request(base, "/redirect"))
            assertEquals(0, nextCalls.get())
            val body = received.get().decodeToString()
            assertTrue(body.contains("name=\"language\"\r\n\r\nzh"))
            assertTrue(body.contains("name=\"file\"; filename=\"voice.wav\""))
            assertTrue(body.contains("Content-Type: audio/wav\r\n\r\n\u0001\u0002\u0003"))
        }
    }

    @Test
    fun oversizedAndSlowResponsesFallBackWithoutExposingBody() = withServer(
        serve = { path, _, out ->
            if (path == "/oversize") {
                val bytes = ByteArray(256 * 1024 + 1)
                out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(bytes)
            } else {
                out.write("HTTP/1.1 200 OK\r\nContent-Length: 15\r\nConnection: close\r\n\r\n".toByteArray())
                repeat(15) {
                    out.write('{'.code)
                    out.flush()
                    Thread.sleep(30)
                }
            }
        },
    ) { base ->
        assertEquals(0 to "", request(base, "/oversize"))
        val started = System.nanoTime()
        assertEquals(0 to "", request(base, "/slow", timeoutMs = 220))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_500)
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

/**
 * VoiceWav.pcmToWav 单测（P1-N3，2026-12-04）：纯 JVM 可测部分——WAV/RIFF 头正确性与块对齐。
 * MediaCodec 解码路径（decodeMp3ToPcm）仅真机/模拟器可用，需 instrumented 测试覆盖（见交接文档）。
 */
class VoiceWavTest {

    private fun readI32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readI16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun ascii(b: ByteArray, off: Int, len: Int): String = String(b, off, len, Charsets.US_ASCII)

    @Test
    fun `pcmToWav 头字段与 PCM 载荷正确`() {
        val pcm = ByteArray(4) { it.toByte() } // 4 字节，单声道 16-bit = 2 个样本
        val wav = com.wechatai.app.core.media.VoiceWav.pcmToWav(pcm, 16000, 1)
        assertEquals(44 + pcm.size, wav.size)
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals(36 + pcm.size, readI32(wav, 4))          // ChunkSize
        assertEquals("WAVE", ascii(wav, 8, 4))
        assertEquals("fmt ", ascii(wav, 12, 4))
        assertEquals(16, readI32(wav, 16))                     // Subchunk1Size
        assertEquals(1, readI16(wav, 20))                      // AudioFormat = PCM
        assertEquals(1, readI16(wav, 22))                      // NumChannels
        assertEquals(16000, readI32(wav, 24))                  // SampleRate
        assertEquals(16000 * 2, readI32(wav, 28))              // ByteRate = SR*ch*2
        assertEquals(2, readI16(wav, 32))                      // BlockAlign = ch*2
        assertEquals(16, readI16(wav, 34))                     // BitsPerSample
        assertEquals("data", ascii(wav, 36, 4))
        assertEquals(pcm.size, readI32(wav, 40))               // Subchunk2Size
        assertTrue(pcm.contentEquals(wav.copyOfRange(44, wav.size)))
    }

    @Test
    fun `pcmToWav 双声道块对齐与字节率`() {
        val pcm = ByteArray(8) // 立体声 16-bit = 2 帧
        val wav = com.wechatai.app.core.media.VoiceWav.pcmToWav(pcm, 8000, 2)
        assertEquals(2, readI16(wav, 22))                      // NumChannels=2
        assertEquals(8000, readI32(wav, 24))
        assertEquals(8000 * 2 * 2, readI32(wav, 28))           // ByteRate = SR*ch*2
        assertEquals(4, readI16(wav, 32))                      // BlockAlign = ch*2 = 4
        assertEquals(8, readI32(wav, 40))
    }

    @Test
    fun `pcmToWav 空 PCM 仍产出合法 44 字节头`() {
        val wav = com.wechatai.app.core.media.VoiceWav.pcmToWav(ByteArray(0), 16000, 1)
        assertEquals(44, wav.size)
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals(36, readI32(wav, 4))
        assertEquals(0, readI32(wav, 40))
    }
}
