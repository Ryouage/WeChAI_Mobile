package com.wechatai.app.core.media

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 按 URL 获取图片字节（Phase C1：仅微信表情包允许联网下载）。
 *
 * 任何失败（非法 URL / 非 2xx / 超过上限 / 网络异常）都返回 null，由调用方回落占位，不阻塞主流程。
 */
fun interface MediaFetcher {
    fun fetch(url: String, maxBytes: Long): ByteArray?

    companion object {
        /** 允许下载的域名后缀：微信表情包 CDN 均为腾讯域名 */
        private val ALLOWED_HOST_SUFFIXES = listOf(
            ".qq.com",
            ".qpic.cn",
            ".weixin.qq.com",
            ".wechat.com",
            ".gtimg.cn",
            ".tencent.com",
        )

        /** URL 最大长度（防御超长畸形串） */
        const val MAX_URL_LENGTH = 4096

        /** 手动跟随重定向的最大跳数（P1-2：只跟随 1 次，且每一跳都要重新过白名单） */
        const val MAX_REDIRECT_HOPS = 1

        private val IPV4_PATTERN = Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")

        /**
         * SSRF 防护：只允许 http/https、长度 ≤ 4096、host 命中微信/腾讯 CDN 域名后缀。
         * 拒绝 localhost、IP 字面量（IPv4/IPv6）以及其他协议（file 等）。
         */
        fun isAllowedUrl(url: String): Boolean {
            val raw = url.trim()
            if (raw.isEmpty() || raw.length > MAX_URL_LENGTH) return false
            val uri = try {
                URI(raw)
            } catch (e: Exception) {
                return false
            }
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host?.lowercase() ?: return false
            if (host.isEmpty() || host == "localhost") return false
            // IPv6 字面量（形如 [::1]）含冒号；普通域名不可能含冒号
            if (host.contains(":")) return false
            // IPv4 字面量（127.0.0.1 / 192.168.x.x 等）
            if (IPV4_PATTERN.matches(host)) return false
            if (host.startsWith(".") || host.endsWith(".")) return false
            return ALLOWED_HOST_SUFFIXES.any { host.endsWith(it) }
        }

        /**
         * P1-2 纯函数：给定本次请求的 URL 与响应头 `Location`，算出下一跳的绝对 URL。
         *
         * - 用 [URI.resolve] 处理相对地址（/a/b、c.png、//host/x、../x）；
         * - 结果必须再次通过 [isAllowedUrl]（重定向目标同样受 SSRF 白名单约束）；
         * - 非 2xx/3xx 由调用方判断；本函数只负责「下一跳是否可以请求」。
         *
         * @return 允许跟随的绝对 URL；Location 缺失/畸形/越界/不在白名单时返回 null（终止跟随）
         */
        fun resolveRedirectLocation(currentUrl: String, location: String?): String? {
            val loc = location?.trim()
            if (loc.isNullOrEmpty()) return null
            if (!isAllowedUrl(currentUrl)) return null
            val next = try {
                URI(currentUrl).resolve(loc).toString()
            } catch (e: Exception) {
                return null
            }
            if (next.isEmpty() || !isAllowedUrl(next)) return null
            return next
        }

        /** P1-2：判断是否 3xx 重定向 */
        fun isRedirect(code: Int): Boolean = code in 300..399

        /**
         * P1-2 重定向跟随主循环（可注入单次请求实现，便于纯 JVM 单测）。
         *
         * - 每次拿到 3xx 都必须重新走 [isAllowedUrl]（见 [resolveRedirectLocation]）；
         * - 最多跟随 [MAX_REDIRECT_HOPS] 次（超过即放弃，返回 null）；
         * - 最终只接受 2xx 且字节非空。
         *
         * @param request 单次请求（生产环境为真实 HttpURLConnection，单测注入假实现）
         */
        fun fetchFollowingRedirects(
            url: String,
            maxBytes: Long,
            request: (String) -> MediaFetchAttempt,
        ): ByteArray? {
            if (maxBytes <= 0L || !isAllowedUrl(url)) return null
            var current = url
            var hops = 0
            while (true) {
                val attempt = request(current)
                val code = attempt.code
                if (isRedirect(code)) {
                    // 超出跳数上限：放弃（不再发起任何请求）
                    if (hops >= MAX_REDIRECT_HOPS) return null
                    current = resolveRedirectLocation(current, attempt.location) ?: return null
                    hops++
                    continue
                }
                if (code !in 200..299) return null
                return attempt.bytes?.takeIf { it.isNotEmpty() }
            }
        }
    }
}

/**
 * P1-2：单次 HTTP 请求的结果。
 * code=0 表示请求失败（异常/非 HTTP 连接），调用方据此终止；3xx 时 [location] 为响应头 `Location`。
 */
data class MediaFetchAttempt(
    val code: Int = 0,
    val bytes: ByteArray? = null,
    val location: String? = null,
)

/**
 * 基于 HttpURLConnection 的默认实现：微信表情包 cdnurl 为 http、免鉴权、明文 PNG/WebP/GIF。
 *
 * P1-2（SSRF）：**不自动跟随重定向**（`instanceFollowRedirects = false`），手动解析 30x 的
 * `Location`（相对地址用 [URI.resolve] 解析），下一跳必须重新通过 [MediaFetcher.isAllowedUrl]；
 * 最多跟随 [MediaFetcher.MAX_REDIRECT_HOPS] 次，最终仍只接受 2xx。
 */
class HttpMediaFetcher : MediaFetcher {

    override fun fetch(url: String, maxBytes: Long): ByteArray? =
        // 非法 URL / 非法上限直接拒绝（绝不发起网络请求）；重定向由共享主循环统一校验
        MediaFetcher.fetchFollowingRedirects(url, maxBytes) { next -> requestOnce(next, maxBytes) }

    /** 单次请求：区分「拿到了 2xx 字节」与「3xx 的 Location」，其余失败一律 code=0 */
    private fun requestOnce(url: String, maxBytes: Long): MediaFetchAttempt {
        var conn: HttpURLConnection? = null
        return try {
            val opened = URL(url).openConnection()
            if (opened !is HttpURLConnection) return MediaFetchAttempt()
            conn = opened
            opened.connectTimeout = CONNECT_TIMEOUT_MS
            opened.readTimeout = READ_TIMEOUT_MS
            // P1-2：关掉自动跟随，30x 的 Location 必须重新过白名单
            opened.instanceFollowRedirects = false
            opened.useCaches = false
            opened.requestMethod = "GET"
            opened.setRequestProperty("User-Agent", USER_AGENT)
            opened.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            val code = opened.responseCode
            if (MediaFetcher.isRedirect(code)) {
                return MediaFetchAttempt(code, null, opened.getHeaderField("Location"))
            }
            if (code !in 200..299) return MediaFetchAttempt(code)
            if (opened.contentLengthLong > maxBytes) return MediaFetchAttempt()
            val bytes = opened.inputStream.use { readLimited(it, maxBytes) }
            if (bytes == null) return MediaFetchAttempt()
            MediaFetchAttempt(code, bytes)
        } catch (e: Exception) {
            MediaFetchAttempt()
        } finally {
            conn?.disconnect()
        }
    }

    /** 分块读取；超过 maxBytes 立即放弃并返回 null */
    private fun readLimited(input: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(READ_CHUNK_BYTES)
        var total = 0L
        while (true) {
            val n = try {
                input.read(buf)
            } catch (e: Exception) {
                return null
            }
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray().takeIf { it.isNotEmpty() }
    }

    companion object {
        /** 建连超时（表情包下载必须快速失败，不拖慢回复） */
        const val CONNECT_TIMEOUT_MS = 4000
        /** 读取超时 */
        const val READ_TIMEOUT_MS = 6000
        /** 伪装微信内置浏览器 UA，避免 CDN 对非常规 UA 做额外校验 */
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; wv) MicroMessenger/8.0.65"
        private const val READ_CHUNK_BYTES = 16 * 1024
    }
}
