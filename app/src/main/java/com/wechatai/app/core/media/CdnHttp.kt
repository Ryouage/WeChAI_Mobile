package com.wechatai.app.core.media

import com.wechatai.app.core.llm.RequestBudget
import com.wechatai.app.core.llm.readBounded
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** 无代理的单跳 CDN 下载。TLS 保留原域名用于 SNI 与证书校验，TCP 只连接已批准的 DNS 地址。 */
internal object CdnHttp {
    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return false
        val bytes = address.address.map { it.toInt() and 255 }
        if (address is Inet4Address) {
            val (a, b, c) = bytes
            return when {
                a == 0 || a == 10 || a == 127 || a >= 224 -> false
                a == 100 && b in 64..127 -> false
                a == 169 && b == 254 -> false
                a == 172 && b in 16..31 -> false
                a == 192 && ((b == 0 && c in setOf(0, 2)) || (b == 88 && c == 99) || b == 168) -> false
                a == 198 && (b in 18..19 || (b == 51 && c == 100)) -> false
                a == 203 && b == 0 && c == 113 -> false
                else -> true
            }
        }
        if (address !is Inet6Address || bytes[0] !in 0x20..0x3F) return false
        if (bytes[0] == 0x20 && bytes[1] in 0..2) {
            // 2001::/23 的特殊用途、2001:db8::/32 文档地址与 2002::/16 转换地址。
            if (bytes[1] == 0x02) return false
            if (bytes[1] == 0x01 && (bytes[2] <= 1 || (bytes[2] == 0x0D && bytes[3] == 0xB8))) return false
        }
        return bytes[0] != 0x3F || (bytes[1] and 0xF0) != 0xF0
    }

    fun request(uri: URI, address: InetAddress, maxBytes: Int, budget: RequestBudget): MediaFetchAttempt {
        return try {
            val https = uri.scheme.equals("https", ignoreCase = true)
            val port = if (https) 443 else 80
            Socket(Proxy.NO_PROXY).use { socket ->
                socket.connect(InetSocketAddress(address, port),
                    minOf(budget.remainingMillis(), HttpMediaFetcher.CONNECT_TIMEOUT_MS.toLong()).toInt())
                socket.soTimeout = readTimeout(budget)
                budget.cancelAtDeadline(socket::close) {
                    if (https) {
                        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                        (factory.createSocket(socket, uri.host, port, true) as SSLSocket).use { secure ->
                            secure.sslParameters = secure.sslParameters.apply {
                                endpointIdentificationAlgorithm = "HTTPS"
                                serverNames = listOf(SNIHostName(uri.host))
                            }
                            secure.soTimeout = readTimeout(budget)
                            secure.startHandshake()
                            exchange(secure, uri, maxBytes, budget)
                        }
                    } else {
                        exchange(socket, uri, maxBytes, budget)
                    }
                }
            }
        } catch (_: Exception) {
            MediaFetchAttempt()
        }
    }

    private fun exchange(socket: Socket, uri: URI, maxBytes: Int, budget: RequestBudget): MediaFetchAttempt {
        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        val target = path + (uri.rawQuery?.let { "?$it" } ?: "")
        val request = "GET $target HTTP/1.1\r\nHost: ${uri.host}\r\nConnection: close\r\n" +
            "User-Agent: ${HttpMediaFetcher.USER_AGENT}\r\nAccept: image/*,*/*;q=0.8\r\n" +
            "Accept-Encoding: identity\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(request.toByteArray(Charsets.US_ASCII))
        out.flush()
        val raw = socket.getInputStream()
        val input = BufferedInputStream(object : InputStream() {
            override fun read(): Int {
                socket.soTimeout = readTimeout(budget)
                return raw.read()
            }

            override fun read(bytes: ByteArray, offset: Int, size: Int): Int {
                socket.soTimeout = readTimeout(budget)
                return raw.read(bytes, offset, size)
            }
        })
        return readResponse(input, maxBytes, budget)
    }

    fun readResponse(input: InputStream, maxBytes: Int, budget: RequestBudget): MediaFetchAttempt {
        val status = readLine(input).split(' ', limit = 3)
        if (status.size < 2 || status[0] !in setOf("HTTP/1.0", "HTTP/1.1")) throw IOException()
        val code = status[1].toIntOrNull()?.takeIf { it in 100..599 } ?: throw IOException()
        val headers = readHeaders(input)
        if (MediaFetcher.isRedirect(code)) return MediaFetchAttempt(code, location = headers["location"])
        if (code !in 200..299 || code == 204 || code == 205) return MediaFetchAttempt(code)
        val encoding = headers["content-encoding"]
        if (encoding != null && !encoding.equals("identity", ignoreCase = true)) throw IOException()
        val length = headers["content-length"]
        val transfer = headers["transfer-encoding"]
        val bytes = when {
            transfer != null -> {
                if (length != null || !transfer.equals("chunked", ignoreCase = true)) throw IOException()
                readChunks(input, maxBytes, budget)
            }
            length != null -> {
                if (length.isEmpty() || length.any { it !in '0'..'9' }) throw IOException()
                val count = length.toIntOrNull()?.takeIf { it <= maxBytes } ?: throw IOException()
                ByteArrayOutputStream(count).apply { copyExactly(input, this, count, budget) }.toByteArray()
            }
            else -> input.readBounded(maxBytes, budget) ?: throw IOException()
        }
        return MediaFetchAttempt(code, bytes)
    }

    private fun readHeaders(input: InputStream): Map<String, String> {
        val headers = HashMap<String, String>()
        var total = 0
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) return headers
            total += line.length + 2
            if (total > 16_384) throw IOException()
            val colon = line.indexOf(':')
            if (colon <= 0) throw IOException()
            val name = line.substring(0, colon).lowercase(java.util.Locale.ROOT)
            val previous = headers.put(name, line.substring(colon + 1).trim())
            if (previous != null && name in FRAMING_HEADERS) throw IOException()
        }
    }

    private fun readChunks(input: InputStream, maxBytes: Int, budget: RequestBudget): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            budget.remainingMillis()
            val size = readLine(input).substringBefore(';')
            if (!HEX.matches(size)) throw IOException()
            val count = size.toIntOrNull(16)?.takeIf { it <= maxBytes - out.size() } ?: throw IOException()
            if (count == 0) {
                readHeaders(input)
                return out.toByteArray()
            }
            copyExactly(input, out, count, budget)
            if (readLine(input) != "") throw IOException()
        }
    }

    private fun copyExactly(input: InputStream, out: ByteArrayOutputStream, count: Int, budget: RequestBudget) {
        val block = ByteArray(minOf(count, 8192))
        var remaining = count
        while (remaining > 0) {
            budget.remainingMillis()
            val read = input.read(block, 0, minOf(remaining, block.size))
            if (read < 0) throw EOFException()
            out.write(block, 0, read)
            remaining -= read
        }
    }

    private fun readLine(input: InputStream): String {
        val line = StringBuilder()
        while (line.length <= 8192) {
            val byte = input.read()
            if (byte < 0) throw EOFException()
            if (byte == '\r'.code && input.read() == '\n'.code) return line.toString()
            if (byte < 0x20 && byte != '\t'.code) throw IOException()
            line.append(byte.toChar())
        }
        throw IOException()
    }

    private fun readTimeout(budget: RequestBudget): Int =
        minOf(budget.remainingMillis(), HttpMediaFetcher.READ_TIMEOUT_MS.toLong()).toInt()

    private val HEX = Regex("[0-9a-fA-F]{1,8}")
    private val FRAMING_HEADERS = setOf("content-length", "transfer-encoding", "content-encoding", "location")
}
