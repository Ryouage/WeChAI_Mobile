package com.wechatai.app.core.bridge

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class HttpRequest(
    val method: String,
    val path: String,
    val query: String,
    val headers: Map<String, String>,
    val body: String,
    val remoteAddress: String,
)

data class HttpResponseData(
    val code: Int = 200,
    val body: String = "{}",
    val contentType: String = "application/json; charset=utf-8",
)

fun interface HttpRouter {
    fun handle(request: HttpRequest): HttpResponseData
}

/**
 * 极简本机 HTTP/1.1 服务（仅 127.0.0.1，不支持 keep-alive）。
 * 之所以不用第三方框架：App 需要尽可能少的依赖，且该服务只处理 JSON 小请求。
 */
class LocalHttpServer(
    private val router: HttpRouter,
    private val host: String = "127.0.0.1",
) {
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val executor = Executors.newFixedThreadPool(4)
    private val running = AtomicBoolean(false)

    val isRunning: Boolean get() = running.get()
    var boundPort: Int = 0
        private set

    fun start(port: Int): Boolean {
        if (running.get()) return true
        return try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(InetAddress.getByName(host), port), 32)
            serverSocket = ss
            boundPort = ss.localPort
            running.set(true)
            acceptThread = Thread({ acceptLoop(ss) }, "wcai-bridge-accept").apply {
                isDaemon = true
                start()
            }
            true
        } catch (e: Exception) {
            running.set(false)
            false
        }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get()) {
            val socket = try {
                ss.accept()
            } catch (e: Exception) {
                if (running.get()) continue else break
            }
            try {
                executor.execute { handleConnection(socket) }
            } catch (e: Exception) {
                try { socket.close() } catch (_: Exception) {}
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 3) {
                writeResponse(output, HttpResponseData(400, "{\"ok\":false,\"code\":\"bad_request\"}"))
                return
            }
            val method = parts[0].uppercase()
            val target = parts[1]
            val path = if (target.contains("?")) target.substringBefore("?") else target
            val query = if (target.contains("?")) target.substringAfter("?") else ""
            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            // P2-5：超过上限的请求体显式拒绝（413），不再截断后交给 router 变成 400。
            // 回 413 后立即关闭连接（finally 中 close），不再读取剩余字节。
            if (contentLength > MAX_BODY_BYTES) {
                writeResponse(
                    output,
                    HttpResponseData(
                        413,
                        "{\"ok\":false,\"code\":\"payload_too_large\",\"message\":\"请求体超过 " +
                            MAX_BODY_BYTES + " 字节上限\"}",
                    ),
                )
                // 只丢弃「已经到达缓冲区」的残留字节（不阻塞等待客户端继续发送），
                // 随后由 finally 关闭连接，客户端仍能正常读到 413 响应。
                drainAvailable(input)
                return
            }
            val bodyBytes = ByteArray(contentLength.coerceIn(0, MAX_BODY_BYTES))
            var read = 0
            while (read < bodyBytes.size) {
                val n = input.read(bodyBytes, read, bodyBytes.size - read)
                if (n < 0) break
                read += n
            }
            val body = if (read > 0) String(bodyBytes, 0, read, Charsets.UTF_8) else ""
            val remote = socket.inetAddress?.hostAddress ?: ""
            val response = try {
                router.handle(HttpRequest(method, path, query, headers, body, remote))
            } catch (e: Exception) {
                HttpResponseData(500, "{\"ok\":false,\"code\":\"internal_error\",\"message\":\"" + escape(e.message ?: "error") + "\"}")
            }
            writeResponse(output, response)
        } catch (e: Exception) {
            // 忽略单次连接失败
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun writeResponse(output: OutputStream, response: HttpResponseData) {
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val header = StringBuilder()
            .append("HTTP/1.1 ").append(response.code).append(' ').append(statusText(response.code)).append("\r\n")
            .append("Content-Type: ").append(response.contentType).append("\r\n")
            .append("Content-Length: ").append(bytes.size).append("\r\n")
            .append("Connection: close\r\n")
            .append("Cache-Control: no-store\r\n")
            .append("\r\n")
            .toString()
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun statusText(code: Int): String = when (code) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        else -> "OK"
    }

    /** 丢弃缓冲区中已到达的字节：只用 available() 判断，绝不阻塞等待客户端继续发送 */
    private fun drainAvailable(input: InputStream) {
        try {
            val buf = ByteArray(4096)
            var left = DRAIN_BYTES
            while (left > 0 && input.available() > 0) {
                val n = input.read(buf, 0, minOf(buf.size, left, input.available()))
                if (n <= 0) break
                left -= n
            }
        } catch (e: Exception) {
            // 丢弃失败不影响已发出的响应
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b < 0) return null
        while (b >= 0) {
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > MAX_LINE_CHARS) return sb.toString()
            b = input.read()
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    companion object {
        /** 请求体上限（与插件侧 2MB 约束一致；超过直接 413，不截断） */
        const val MAX_BODY_BYTES = 2 * 1024 * 1024

        /** 单行（请求行/头部）最大长度，超过即截断当前行，避免畸形请求撑爆内存 */
        const val MAX_LINE_CHARS = 16_384

        /** 413 后最多丢弃的残留字节（保证客户端能读到响应，同时不无上限读、不阻塞等待） */
        private const val DRAIN_BYTES = 64 * 1024
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        executor.shutdownNow()
    }

    private fun escape(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")
}
