package com.wechatai.app.core.media

import com.wechatai.app.core.llm.RequestBudget
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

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
            if (uri.userInfo != null || uri.fragment != null) return false
            val defaultPort = if (scheme == "https") 443 else 80
            if (uri.port != -1 && uri.port != defaultPort) return false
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
            val current = URI(currentUrl.trim())
            val next = try {
                current.resolve(loc).toString()
            } catch (e: Exception) {
                return null
            }
            if (next.isEmpty() || !isAllowedUrl(next)) return null
            if (current.scheme.equals("https", ignoreCase = true) && !URI(next).scheme.equals("https", ignoreCase = true)) return null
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
         * @param request 单次请求（生产环境使用校验过的连接地址，单测注入假实现）
         */
        fun fetchFollowingRedirects(
            url: String,
            maxBytes: Long,
            request: (String) -> MediaFetchAttempt,
        ): ByteArray? {
            if (maxBytes <= 0L || !isAllowedUrl(url)) return null
            var current = url.trim()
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
                return attempt.bytes?.takeIf { it.isNotEmpty() && it.size <= maxBytes }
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

/** 表情下载器。每一跳校验 DNS 答案并连接获准的具体地址。 */
class HttpMediaFetcher internal constructor(
    private val resolve: (String) -> List<InetAddress>,
    private val request: (URI, InetAddress, Int, RequestBudget) -> MediaFetchAttempt,
    private val timeoutMs: Long = 10_000,
) : MediaFetcher {
    constructor() : this({ host -> InetAddress.getAllByName(host).toList() }, CdnHttp::request)

    override fun fetch(url: String, maxBytes: Long): ByteArray? {
        if (!MediaFetcher.isAllowedUrl(url) || maxBytes !in 1..MediaCache.MAX_BYTES.toLong()) return null
        return try {
            RequestBudget.limit(timeoutMs) { budget ->
                MediaFetcher.fetchFollowingRedirects(url, maxBytes) { next ->
                    val uri = URI(URI(next).toASCIIString())
                    val addresses = resolveWithinDeadline(uri.host, budget)
                    if (addresses.isEmpty() || addresses.any { !CdnHttp.isPublic(it) }) {
                        MediaFetchAttempt()
                    } else {
                        addresses.distinct().take(3).asSequence()
                            .map { address -> request(uri, address, maxBytes.toInt(), budget) }
                            .firstOrNull { it.code != 0 } ?: MediaFetchAttempt()
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveWithinDeadline(host: String, budget: RequestBudget): List<InetAddress> {
        val lookup = dnsWorkers.submit<List<InetAddress>> { resolve(host) }
        return try {
            lookup.get(budget.remainingMillis(), TimeUnit.MILLISECONDS)
        } finally {
            lookup.cancel(true)
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 4_000
        const val READ_TIMEOUT_MS = 6_000
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; wv) MicroMessenger/8.0.65"

        private val dnsWorkers = ThreadPoolExecutor(
            2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(4),
            { work -> Thread(work, "wcai-cdn-dns").apply { isDaemon = true } },
        )
    }
}
