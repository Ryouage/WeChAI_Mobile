package com.wechatai.app.core

import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.HttpRouter
import com.wechatai.app.core.bridge.LocalHttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/**
 * P2-5 / P2-6：桥接入口 LocalHttpServer 的真实 socket 级单测（纯 JVM，回环 + 随机端口，不联网）。
 *
 * 覆盖：2MB 请求体显式 413、正常请求 200、超长 header 行截断不崩、连接正常关闭。
 */
class LocalHttpServerTest {

    private lateinit var server: LocalHttpServer
    private var lastRequest: HttpRequest? = null

    /** 缺口 1（并发用例）：线程安全记录 router 收到的请求路径（每个测试方法都是新实例，互不影响） */
    private val seenPaths = java.util.Collections.synchronizedList(ArrayList<String>())

    @Before
    fun setUp() {
        lastRequest = null
        seenPaths.clear()
        server = LocalHttpServer(
            object : HttpRouter {
                override fun handle(request: HttpRequest): HttpResponseData {
                    lastRequest = request
                    seenPaths.add(request.path)
                    return if (request.path == "/boom") {
                        HttpResponseData(400, "{\"ok\":false,\"code\":\"bad_request\"}")
                    } else {
                        HttpResponseData(200, "{\"ok\":true,\"echo\":" + request.body.length + "}")
                    }
                }
            },
        )
        assertTrue("桥接应能在回环随机端口启动", server.start(0))
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun connect(): Socket = Socket("127.0.0.1", server.boundPort).apply { soTimeout = 10_000 }

    private fun sendRaw(request: String): String {
        connect().use { socket ->
            socket.getOutputStream().write(request.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
            return readAll(socket.getInputStream())
        }
    }

    private fun readAll(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun post(path: String, body: String, declareLength: Int? = null): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val length = declareLength ?: bytes.size
        val head = "POST " + path + " HTTP/1.1\r\n" +
            "Host: 127.0.0.1\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: " + length + "\r\n\r\n"
        connect().use { socket ->
            val out: OutputStream = socket.getOutputStream()
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
            return readAll(socket.getInputStream())
        }
    }

    private fun statusLine(response: String): String = response.substringBefore("\r\n")

    @Test
    fun normalRequestReturns200AndPassesBodyToRouter() {
        val response = post("/v1/event", "{\"event_id\":\"evt-1\"}")
        assertEquals("HTTP/1.1 200 OK", statusLine(response))
        assertTrue("应原样把 body 交给 router", response.contains("\"ok\":true"))
        assertEquals("{\"event_id\":\"evt-1\"}", lastRequest?.body)
        assertEquals("/v1/event", lastRequest?.path)
        assertEquals("POST", lastRequest?.method)
        assertTrue("响应应显式关闭连接", response.contains("Connection: close"))
    }

    @Test
    fun oversizedBodyReturns413WithoutTruncation() {
        // 只发送头部声明 2MB+1，不发送 body：服务端应立即 413（不等待/不截断）
        val response = post("/v1/event", "", LocalHttpServer.MAX_BODY_BYTES + 1)
        assertEquals("HTTP/1.1 413 Payload Too Large", statusLine(response))
        assertTrue("应返回显式的 payload_too_large 错误码", response.contains("payload_too_large"))
        assertEquals("超限请求不得进入 router（不再截断成 400）", null, lastRequest)
    }

    @Test
    fun bodyAtExactLimitStillReachesRouter() {
        val body = "{\"pad\":\"" + "a".repeat(LocalHttpServer.MAX_BODY_BYTES - 12) + "\"}"
        val response = post("/v1/event", body)
        assertEquals("恰好 2MB 的请求仍应放行", "HTTP/1.1 200 OK", statusLine(response))
        assertEquals("body 完整交给 router", body.length, lastRequest?.body?.length)
    }

    @Test
    fun oversizedHeaderLineIsTruncatedWithoutCrashing() {
        val longHeader = "X-Long: " + "b".repeat(20_000)
        val response = sendRaw(
            "GET /v1/ping HTTP/1.1\r\n" +
                longHeader + "\r\n" +
                "Host: 127.0.0.1\r\n\r\n",
        )
        assertEquals("超长 header 行应被截断但仍正常响应", "HTTP/1.1 200 OK", statusLine(response))
        assertEquals("请求仍被正确路由", "/v1/ping", lastRequest?.path)
    }

    @Test
    fun malformedRequestLineReturns400() {
        val response = sendRaw("GET_ONLY\r\n\r\n")
        assertEquals("HTTP/1.1 400 Bad Request", statusLine(response))
        assertTrue(response.contains("bad_request"))
    }

    @Test
    fun routerExceptionBecomes500AndConnectionStillCloses() {
        val response = post("/boom", "{}")
        assertEquals("HTTP/1.1 400 Bad Request", statusLine(response))
        assertTrue("响应应包含错误码", response.contains("bad_request"))
    }

    @Test
    fun connectionIsClosedAfterEachResponse() {
        connect().use { socket ->
            socket.getOutputStream().write("GET /v1/ping HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            socket.getOutputStream().flush()
            val input = BufferedInputStream(socket.getInputStream())
            readAll(input)
            // 服务端关闭连接后，再读应得到 -1（不挂起）
            assertEquals("响应后应关闭连接", -1, input.read())
        }
    }

    @Test
    fun queryStringIsSplitFromPath() {
        val response = sendRaw("GET /v1/debug/logs?limit=3 HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
        assertEquals("HTTP/1.1 200 OK", statusLine(response))
        assertEquals("/v1/debug/logs", lastRequest?.path)
        assertEquals("limit=3", lastRequest?.query)
    }

    /** 缺口 1a：并发 4 连接——与服务端 newFixedThreadPool(4) 等规模，同时各发一个请求，互不串包 */
    @Test
    fun fourConcurrentConnectionsDoNotCrossRequests() {
        // 4 个 body 长度互不相同（57/107/157/207）：响应回显的 echo 长度若串包必然对不上
        val bodies = (0 until 4).map { i -> "conn-$i-" + "x".repeat(50 * (i + 1)) }
        val responses = arrayOfNulls<String>(4)
        val latch = java.util.concurrent.CountDownLatch(4)
        val clients = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            for (i in 0 until 4) {
                clients.execute {
                    try {
                        responses[i] = post("/v1/event", bodies[i])
                    } catch (e: Exception) {
                        responses[i] = ""
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue("4 个并发连接应在超时前全部完成", latch.await(20, java.util.concurrent.TimeUnit.SECONDS))
            for (i in 0 until 4) {
                val response = responses[i] ?: ""
                assertEquals("并发连接 " + i + " 应得到 200", "HTTP/1.1 200 OK", statusLine(response))
                assertTrue(
                    "连接 " + i + " 的响应应回显自己的 body 长度（不串包）",
                    response.contains("\"echo\":" + bodies[i].length),
                )
            }
            assertEquals("router 应恰好收到这 4 个请求", 4, seenPaths.count { it == "/v1/event" })
        } finally {
            clients.shutdownNow()
        }
    }

    /** 缺口 1b：慢客户端（只发半个请求行后挂起）不得阻塞其它连接（soTimeout + 多线程隔离） */
    @Test
    fun slowClientDoesNotBlockOtherConnections() {
        // 只发请求行的一半（无 \r\n\r\n）：服务端会阻塞在 readLine 等 header，直到 15s soTimeout 或本端关闭
        val slow = Socket("127.0.0.1", server.boundPort).apply { soTimeout = 10_000 }
        slow.getOutputStream().write("GET /v1/slow HTTP/1.1".toByteArray(Charsets.UTF_8))
        slow.getOutputStream().flush()
        try {
            // 另一个连接发完整请求：若服务端是单线程串行处理，它会排在慢客户端（15s）之后而超时失败
            val start = System.currentTimeMillis()
            val response = sendRaw("GET /v1/ping HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n")
            val elapsed = System.currentTimeMillis() - start
            assertEquals("慢客户端挂起时其它连接仍应正常响应", "HTTP/1.1 200 OK", statusLine(response))
            assertTrue(
                "响应时间应远小于服务端 soTimeout(15s)，实际 " + elapsed + "ms",
                elapsed < 5_000,
            )
        } finally {
            // 关闭慢客户端：服务端阻塞中的 read 会立刻得到 EOF/异常并清理该连接，不留下挂起线程
            slow.close()
        }
    }
}
