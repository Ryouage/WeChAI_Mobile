package com.wechatai.app.core

import com.wechatai.app.core.llm.ReplyTiming
import com.wechatai.app.core.llm.UrlConnectionTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class ReplyTimingTest {
    @Test
    fun monotonicClockSeparatesRoundsAndKeepsErrorMessagePrivate() {
        val id = ReplyTiming.idFrom("req-12345678-aaaa-bbbb-cccc-1234567890ab")
        assertNotEquals("text containing a credential", ReplyTiming.idFrom("text containing a credential"))
        var now = 0L
        val logs = mutableListOf<String>()
        val trace = ReplyTiming(id, { now }, logs::add)
        trace.model {
            assertNull(ReplyTiming.http("model_http_body") {
                now += 12_999_999
                null
            })
        }
        assertThrows(SocketTimeoutException::class.java) {
            trace.model {
                ReplyTiming.http("model_http_headers") {
                    now += 42_000_000
                    throw SocketTimeoutException("private request details")
                }
            }
        }
        ReplyTiming.http("model_http_body") { now++ }
        val prefix = "reply_timing request_id=$id stage="
        assertEquals(listOf(
            prefix + "model_http_body duration_ms=12 round=1",
            prefix + "model_total duration_ms=12 round=1",
            prefix + "model_http_headers duration_ms=42 round=2 error=SocketTimeoutException",
            prefix + "model_total duration_ms=42 round=2 error=SocketTimeoutException",
        ), logs)
    }

    @Test
    fun actualTransportMeasuresHeaderWaitAndBodyReadSeparately() {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val peer = FutureTask {
            server.accept().use { socket ->
                socket.soTimeout = 3_000
                val source = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                check(source.readLine().startsWith("POST "))
                while (source.readLine()?.isNotEmpty() == true) Unit
                assertEquals("fixture", buildString { repeat(7) { append(source.read().toChar()) } })
                val sink = socket.getOutputStream()
                Thread.sleep(110)
                sink.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n".toByteArray())
                sink.flush()
                Thread.sleep(180)
                sink.write("ok".toByteArray())
                sink.flush()
            }
        }
        thread(isDaemon = true, name = "reply-timing-fixture") { peer.run() }
        try {
            val logs = mutableListOf<String>()
            val trace = ReplyTiming(sink = logs::add)
            val response = trace.model {
                UrlConnectionTransport().post("http://127.0.0.1:${server.localPort}/", emptyMap(), "fixture", 2000, 5000)
            }
            peer.get(5, TimeUnit.SECONDS)
            assertEquals("ok", response.body)
            val values = logs.associate { line ->
                val fields = line.split(" ")
                fields[2].substringAfter("=") to fields[3].substringAfter("=").toLong()
            }
            val send = values.getValue("model_http_send")
            val headers = values.getValue("model_http_headers")
            val body = values.getValue("model_http_body")
            val total = values.getValue("model_total")
            assertTrue("headers=$headers", headers >= 100)
            assertTrue("body=$body", body >= 160)
            assertTrue(total + 2 >= send + headers + body)
            println("HTTP fixture send=$send headers=$headers body=$body total=$total")
        } finally {
            server.close()
        }
    }
}
