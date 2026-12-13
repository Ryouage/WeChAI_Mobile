package com.wechatai.app.core.bridge

import com.wechatai.app.core.llm.RequestBudget
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class HttpRequest(
    val method: String,
    val path: String,
    val query: String,
    val headers: Map<String, String>,
    val body: String,
    val remoteAddress: String,
    val acceptedAtNanos: Long? = null,
    val queuedAtNanos: Long? = null,
)

data class HttpResponseData(
    val code: Int = 200,
    val body: String = "{}",
    val contentType: String = "application/json; charset=utf-8",
    val afterResponse: (() -> Unit)? = null,
)

fun interface HttpRouter {
    fun handle(request: HttpRequest): HttpResponseData

    fun preflight(request: HttpRequest): HttpResponseData? = null

    fun isMediaEvent(request: HttpRequest): Boolean = false
}

/** 本机 HTTP/1.1 桥接，每条连接处理一个请求。 */
class LocalHttpServer(
    private val router: HttpRouter,
    private val host: String = "127.0.0.1",
    private val requestTimeoutMs: Int = 5_000,
) {
    private class Listener(val socket: ServerSocket) {
        val connections = ConcurrentHashMap.newKeySet<Socket>()
        val readers = pool(4, 8, "wcai-bridge-reader")
        val events = pool(4, 4, "wcai-bridge-event")
        val mediaEvents = pool(2, 4, "wcai-bridge-media")
        val contacts = pool(1, 2, "wcai-bridge-contacts")
        val maintenance = pool(1, 2, "wcai-bridge-maintenance")
        val writeTimeouts = ScheduledThreadPoolExecutor(1) { work ->
            Thread(work, "wcai-bridge-write-timeout").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
    }

    @Volatile private var listener: Listener? = null
    val isRunning: Boolean get() = listener != null
    val boundPort: Int get() = listener?.socket?.localPort ?: 0

    @Synchronized
    fun start(port: Int): Boolean {
        if (isRunning) return true
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName(host), port), 32)
        } catch (_: Exception) {
            close(socket)
            return false
        }
        val active = Listener(socket)
        listener = active
        Thread({ acceptLoop(active) }, "wcai-bridge-accept").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun acceptLoop(active: Listener) {
        while (!active.socket.isClosed) {
            val socket = try {
                active.socket.accept()
            } catch (_: Exception) {
                break
            }
            val acceptedAt = System.nanoTime()
            active.connections.add(socket)
            try {
                active.readers.execute { readConnection(active, socket, acceptedAt) }
            } catch (_: RejectedExecutionException) {
                closeConnection(active, socket)
            }
        }
    }

    private fun readConnection(active: Listener, socket: Socket, acceptedAt: Long) {
        var handedOff = false
        try {
            socket.tcpNoDelay = true
            val deadline = acceptedAt + TimeUnit.MILLISECONDS.toNanos(requestTimeoutMs.toLong())
            val reader = RequestReader(socket, deadline)
            val (head, length) = reader.readHead() ?: return
            val rejected = router.preflight(head)
            if (rejected != null) {
                finishResponse(active, socket, rejected)
                return
            }
            val request = head.copy(body = reader.readBody(length), acceptedAtNanos = acceptedAt)
            if (socket.isClosed) return
            val pool = when {
                request.method == "POST" && request.path == "/v1/event" ->
                    if (router.isMediaEvent(request)) active.mediaEvents else active.events
                ContactsSyncRoute.matches(request) -> active.contacts
                request.method == "POST" && request.path in MAINTENANCE_ROUTES -> active.maintenance
                else -> null
            }
            if (pool == null) {
                respond(active, socket, request)
                return
            }
            val queued = request.copy(queuedAtNanos = System.nanoTime())
            try {
                pool.execute {
                    try {
                        if (!socket.isClosed) {
                            try {
                                RequestBudget.limit(EVENT_TIMEOUT_MS, startedAt = acceptedAt) {
                                    respond(active, socket, queued)
                                }
                            } catch (_: SocketTimeoutException) {
                                respondError(socket, 408, "request_timeout")
                            }
                        }
                    } catch (_: Exception) {
                        // 客户端断开不会影响其他连接。
                    } finally {
                        closeConnection(active, socket)
                    }
                }
                handedOff = true
            } catch (_: RejectedExecutionException) {
                respondError(socket, 503, "busy")
            }
        } catch (e: InvalidRequest) {
            respondError(socket, e.status, e.code)
        } catch (_: SocketTimeoutException) {
            respondError(socket, 408, "request_timeout")
        } catch (_: Exception) {
            // 单次连接失败。
        } finally {
            if (!handedOff) closeConnection(active, socket)
        }
    }

    private fun respond(active: Listener, socket: Socket, request: HttpRequest) {
        val response = try {
            router.handle(request)
        } catch (_: Exception) {
            HttpResponseData(500, """{"ok":false,"code":"internal_error"}""")
        }
        finishResponse(active, socket, response)
    }

    private fun finishResponse(active: Listener, socket: Socket, response: HttpResponseData) {
        val timeout = active.writeTimeouts.schedule({ close(socket) }, 5_000, TimeUnit.MILLISECONDS)
        try {
            writeResponse(socket.getOutputStream(), response)
        } finally {
            timeout.cancel(false)
            response.afterResponse?.invoke()
        }
    }

    private fun respondError(socket: Socket, status: Int, code: String) {
        try {
            writeResponse(socket.getOutputStream(), HttpResponseData(status, """{"ok":false,"code":"$code"}"""))
        } catch (_: Exception) {
            // 客户端可能已关闭连接。
        }
    }

    private fun writeResponse(output: OutputStream, response: HttpResponseData) {
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 ${response.code} ${statusText(response.code)}\r\n" +
            "Content-Type: ${response.contentType}\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\nCache-Control: no-store\r\n\r\n"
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
        408 -> "Request Timeout"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        500 -> "Internal Server Error"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    @Synchronized
    fun stop() {
        val active = listener ?: return
        listener = null
        close(active.socket)
        active.readers.shutdownNow()
        active.events.shutdownNow()
        active.mediaEvents.shutdownNow()
        active.contacts.shutdownNow()
        active.maintenance.shutdownNow()
        active.writeTimeouts.shutdownNow()
        active.connections.forEach { closeConnection(active, it) }
    }

    private fun closeConnection(active: Listener, socket: Socket) {
        close(socket)
        active.connections.remove(socket)
    }

    private class InvalidRequest(val status: Int = 400, val code: String = "bad_request") : Exception()

    private class RequestReader(private val socket: Socket, private val deadline: Long) {
        private val raw = socket.getInputStream()
        private val input = BufferedInputStream(object : InputStream() {
            override fun read(): Int {
                refreshTimeout()
                return raw.read()
            }

            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                refreshTimeout()
                return raw.read(bytes, offset, length)
            }
        })
        private var headerBytes = 0

        private fun checkDeadline(): Long {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw SocketTimeoutException()
            return remaining
        }

        private fun refreshTimeout() {
            socket.soTimeout = TimeUnit.NANOSECONDS.toMillis(checkDeadline()).coerceAtLeast(1).toInt()
        }

        fun readHead(): Pair<HttpRequest, Int>? {
            val start = line() ?: return null
            val parts = start.split(' ')
            if (parts.size != 3 || parts[0].isEmpty() || !parts[1].startsWith('/') ||
                parts[2] !in HTTP_VERSIONS
            ) throw InvalidRequest()

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = line() ?: throw InvalidRequest()
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon <= 0) throw InvalidRequest()
                val name = line.substring(0, colon)
                if (!HEADER_NAME.matches(name)) throw InvalidRequest()
                if (headers.put(name.lowercase(), line.substring(colon + 1).trim()) != null) throw InvalidRequest()
            }
            if ("transfer-encoding" in headers) throw InvalidRequest()
            val hostHeader = headers["host"]
            if (hostHeader != null && !isLoopbackHost(hostHeader)) throw InvalidRequest()
            val length = contentLength(headers["content-length"])
            val target = parts[1]
            val request = HttpRequest(
                parts[0].uppercase(), target.substringBefore('?'), target.substringAfter('?', ""),
                headers, "", socket.inetAddress.hostAddress.orEmpty(),
            )
            return request to length
        }

        fun readBody(length: Int): String {
            val bytes = ByteArray(length)
            var read = 0
            while (read < length) {
                val count = input.read(bytes, read, length - read)
                if (count < 0) throw InvalidRequest()
                read += count
            }
            checkDeadline()
            return String(bytes, Charsets.UTF_8)
        }

        private fun contentLength(rawLength: String?): Int {
            if (rawLength == null) return 0
            if (rawLength.isEmpty() || rawLength.any { it !in '0'..'9' }) throw InvalidRequest()
            val digits = rawLength.trimStart('0')
            if (digits.isEmpty()) return 0
            val count = digits.toIntOrNull()
            if (count == null || count > MAX_BODY_BYTES) throw InvalidRequest(413, "payload_too_large")
            return count
        }

        private fun isLoopbackHost(value: String): Boolean {
            val name = value.substringBefore(':')
            if (name != "127.0.0.1" && !name.equals("localhost", ignoreCase = true)) return false
            if (value == name) return true
            val port = value.substringAfter(':')
            // ADB 转发和其他本机转发可以在客户端一侧使用不同端口。
            return port.length in 1..5 && port.all { it in '0'..'9' } && port.toInt() in 1..65_535
        }

        private fun line(): String? {
            val line = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0) {
                    if (line.isEmpty()) return null
                    throw InvalidRequest()
                }
                headerBytes++
                if (headerBytes > MAX_HEADER_BYTES || line.length > MAX_LINE_CHARS) {
                    throw InvalidRequest(431, "headers_too_large")
                }
                if (byte == '\n'.code) return line.toString().trimEnd('\r')
                line.append(byte.toChar())
            }
        }
    }

    companion object {
        const val MAX_BODY_BYTES = 2 * 1024 * 1024
        private const val MAX_LINE_CHARS = 16_384
        private const val MAX_HEADER_BYTES = 32 * 1024
        private val HTTP_VERSIONS = setOf("HTTP/1.0", "HTTP/1.1")
        private val HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private const val EVENT_TIMEOUT_MS = 150_000L
        private val MAINTENANCE_ROUTES = setOf(
            "/v1/debug/consolidate", "/v1/debug/reflect", "/v1/debug/media/reanalyze", "/v1/debug/reset",
        )

        private fun pool(workers: Int, queued: Int, name: String) = ThreadPoolExecutor(
            workers, workers, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(queued),
            { work -> Thread(work, name).apply { isDaemon = true } },
        )

        private fun close(socket: AutoCloseable) {
            try {
                socket.close()
            } catch (_: Exception) {
                // 关闭时连接可能已被对端释放。
            }
        }
    }
}
