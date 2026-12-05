package com.wechatai.app.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.HttpRouter
import com.wechatai.app.core.bridge.LocalHttpServer
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.AsrClient
import com.wechatai.app.core.media.HttpMediaFetcher
import com.wechatai.app.core.media.MediaCache
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceNetworkInstrumentedTest {
    @Test
    fun androidLoopbackRejectsPartialBodyAfterClientHalfCloses() {
        val calls = AtomicInteger()
        val http = LocalHttpServer(HttpRouter {
            calls.incrementAndGet()
            HttpResponseData()
        })
        assertTrue(http.start(0))
        try {
            Socket("127.0.0.1", http.boundPort).use { socket ->
                socket.soTimeout = 3_000
                val request = "POST /v1/event HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 5\r\n\r\n{}"
                socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
                socket.shutdownOutput()
                assertEquals("HTTP/1.1 400 Bad Request", socket.getInputStream().bufferedReader().readLine())
                assertEquals(0, calls.get())
            }
        } finally {
            http.stop()
        }
    }

    @Test
    fun androidAsrTransportSendsMultipartAndRejectsOversizedResponse() {
        var requestReceived = false
        var oversized = false
        val http = LocalHttpServer(HttpRouter { request ->
            requestReceived = request.path == "/v1/audio/transcriptions" &&
                request.headers["content-type"].orEmpty().startsWith("multipart/form-data; boundary=") &&
                request.body.contains("filename=\"fixture.wav\"") &&
                request.body.contains("audio/wav")
            if (oversized) HttpResponseData(body = "x".repeat(256 * 1024 + 1))
            else HttpResponseData(body = """{"text":"合成转写夹具"}""")
        })
        assertTrue(http.start(0))
        try {
            val client = AsrClient(ProviderConfig(
                baseUrl = "http://127.0.0.1:${http.boundPort}/v1",
                apiKey = "synthetic-test-key",
                model = "synthetic",
            ))
            val audio = byteArrayOf(1, 2, 3, 4)
            assertEquals("合成转写夹具", client.transcribe(audio, fileName = "fixture.wav", fileMime = "audio/wav")?.text)
            assertTrue(requestReceived)
            oversized = true
            assertNull(client.transcribe(audio, fileName = "fixture.wav", fileMime = "audio/wav"))
        } finally {
            http.stop()
        }
    }

    @Test
    fun configuredPublicTencentEndpointUsesAndroidDnsAndTls() {
        val url = InstrumentationRegistry.getArguments().getString("wcaiCdnUrl").orEmpty()
        assumeTrue("需要显式提供公开的 HTTPS 腾讯 CDN 验收地址", url.startsWith("https://"))
        val bytes = HttpMediaFetcher().fetch(url, MediaCache.MAX_BYTES.toLong())
        assertNotNull("设备 DNS、TLS 或 CDN 正文读取失败", bytes)
        assertTrue(bytes!!.isNotEmpty())
    }
}
