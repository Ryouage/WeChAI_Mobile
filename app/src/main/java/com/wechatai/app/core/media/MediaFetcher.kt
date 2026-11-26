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
    }
}

/** 基于 HttpURLConnection 的默认实现：微信表情包 cdnurl 为 http、免鉴权、明文 PNG/WebP/GIF */
class HttpMediaFetcher : MediaFetcher {

    override fun fetch(url: String, maxBytes: Long): ByteArray? {
        // 非法 URL / 非法上限直接拒绝，绝不发起网络请求
        if (maxBytes <= 0L || !MediaFetcher.isAllowedUrl(url)) return null
        var conn: HttpURLConnection? = null
        return try {
            val opened = URL(url).openConnection()
            if (opened !is HttpURLConnection) return null
            conn = opened
            opened.connectTimeout = CONNECT_TIMEOUT_MS
            opened.readTimeout = READ_TIMEOUT_MS
            opened.instanceFollowRedirects = true
            opened.useCaches = false
            opened.requestMethod = "GET"
            opened.setRequestProperty("User-Agent", USER_AGENT)
            opened.setRequestProperty("Accept", "image/*,*/*;q=0.8")
            // 只接受 2xx（3xx 已由 instanceFollowRedirects 内部跟随）
            if (opened.responseCode !in 200..299) return null
            if (opened.contentLengthLong > maxBytes) return null
            opened.inputStream.use { readLimited(it, maxBytes) }
        } catch (e: Exception) {
            null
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
