package com.wechatai.app.core

import com.wechatai.app.core.media.HttpMediaFetcher
import com.wechatai.app.core.media.CdnHttp
import com.wechatai.app.core.llm.RequestBudget
import java.net.InetAddress
import com.wechatai.app.core.media.MediaFetchAttempt
import com.wechatai.app.core.media.MediaFetcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase C1：表情包 URL 下载的 SSRF 白名单 + HttpMediaFetcher 失败语义（纯 JVM，不发起真实请求） */
class MediaFetcherTest {

    @Test
    fun dnsPolicyRejectsPrivateAddressesAndPinsPublicDestination() {
        val public = InetAddress.getByName("8.8.8.8")
        val privateAddress = InetAddress.getByName("10.20.30.40")
        val url = "https://mmsns.qpic.cn/sample"
        var requested: InetAddress? = null
        val mixed = HttpMediaFetcher({ listOf(public, privateAddress) }, { _, resolved, _, _ ->
            requested = resolved
            MediaFetchAttempt(200, byteArrayOf(7))
        })
        assertNull(mixed.fetch(url, 8))
        assertNull(requested)

        val allowed = HttpMediaFetcher({ listOf(public) }, { uri, resolved, _, _ ->
            assertEquals("mmsns.qpic.cn", uri.host)
            requested = resolved
            MediaFetchAttempt(200, byteArrayOf(7))
        })
        assertEquals(7.toByte(), allowed.fetch(url, 8)?.single())
        assertEquals(public, requested)
        assertFalse(CdnHttp.isPublic(InetAddress.getByName("fc00::1")))
        assertFalse(CdnHttp.isPublic(InetAddress.getByName("100.64.0.3")))
        assertFalse(CdnHttp.isPublic(InetAddress.getByName("2001:db8::1")))
        assertNull(MediaFetcher.resolveRedirectLocation(url, "http://mmsns.qpic.cn/sample"))
    }

    @Test
    fun chunkedResponseReachesByteLimitAndTruncationIsRejected() {
        fun response(payload: String, max: Int): ByteArray? = try {
            RequestBudget.limit(1_000) { budget ->
                CdnHttp.readResponse(payload.byteInputStream(), max, budget).bytes
            }
        } catch (_: java.io.IOException) {
            null
        }

        val head = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
        val body = "3\r\nabc\r\n2\r\nde\r\n0\r\n\r\n"
        assertEquals("abcde", response(head + body, 5)?.decodeToString())
        assertNull(response(head + body, 4))
        assertNull(response(head + body.substringBefore("0\r\n"), 5))
        assertNull(response("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nabc", 5))
    }

    @Test
    fun downloadIncludesDnsInTotalDeadline() {
        val fetcher = HttpMediaFetcher(
            resolve = { Thread.sleep(700); emptyList() },
            request = { _, _, _, _ -> error("DNS failed to finish within the deadline") },
            timeoutMs = 80,
        )
        val started = System.nanoTime()
        assertNull(fetcher.fetch("https://mmsns.qpic.cn/sample", 8))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 600)
    }


    @Test
    fun allowsWechatTencentCdnHosts() {
        assertTrue(
            MediaFetcher.isAllowedUrl(
                "http://vweixinf.tc.qq.com/100/1/stodownload?encfilekey=abc&wxampicformat=1"
            )
        )
        assertTrue(MediaFetcher.isAllowedUrl("https://mmsns.qpic.cn/mmsns/abc123"))
        assertTrue(MediaFetcher.isAllowedUrl("https://mm.weixin.qq.com/some/path"))
        assertTrue(MediaFetcher.isAllowedUrl("https://open.wechat.com/cgi-bin/x"))
        assertTrue(MediaFetcher.isAllowedUrl("http://img.gtimg.cn/x.png"))
        assertTrue(MediaFetcher.isAllowedUrl("https://cdn.tencent.com/x.png"))
        // 大小写不敏感
        assertTrue(MediaFetcher.isAllowedUrl("HTTP://VWEIXINF.TC.QQ.COM/x.png"))
    }

    @Test
    fun rejectsNonHttpSchemesAndIpLiterals() {
        assertFalse("file 协议必须拒绝", MediaFetcher.isAllowedUrl("file:///etc/passwd"))
        assertFalse("ftp 协议必须拒绝", MediaFetcher.isAllowedUrl("ftp://vweixinf.tc.qq.com/x.png"))
        assertFalse("localhost 必须拒绝", MediaFetcher.isAllowedUrl("http://localhost/x"))
        assertFalse("IPv4 字面量必须拒绝", MediaFetcher.isAllowedUrl("http://127.0.0.1/x"))
        assertFalse("内网 IPv4 必须拒绝", MediaFetcher.isAllowedUrl("http://192.168.1.1/x"))
        assertFalse("IPv6 字面量必须拒绝", MediaFetcher.isAllowedUrl("http://[::1]/x"))
        assertFalse("缺 host 必须拒绝", MediaFetcher.isAllowedUrl("http:///x"))
        assertFalse("空串必须拒绝", MediaFetcher.isAllowedUrl(""))
        assertFalse("空白串必须拒绝", MediaFetcher.isAllowedUrl("   "))
    }

    @Test
    fun rejectsHostsOutsideWhitelistAndOversizedUrls() {
        assertFalse("非腾讯域名必须拒绝", MediaFetcher.isAllowedUrl("http://evil.example.com/x"))
        assertFalse("仿冒后缀必须拒绝", MediaFetcher.isAllowedUrl("http://evilqq.com/x"))
        assertFalse("后缀必须带前导点", MediaFetcher.isAllowedUrl("http://qq.com/x"))
        assertFalse(
            "超过 4096 字符的 URL 必须拒绝",
            MediaFetcher.isAllowedUrl("http://vweixinf.tc.qq.com/" + "a".repeat(MediaFetcher.MAX_URL_LENGTH)),
        )
    }

    @Test
    fun httpFetcherRejectsIllegalUrlWithoutNetwork() {
        val fetcher = HttpMediaFetcher()
        assertNull("file 协议直接拒绝，不发起请求", fetcher.fetch("file:///tmp/evil.png", 1024L))
        assertNull("本地回环直接拒绝", fetcher.fetch("http://127.0.0.1:8080/x.png", 1024L))
        assertNull("非白名单域名直接拒绝", fetcher.fetch("http://evil.example.com/x.png", 1024L))
        assertNull("非法上限直接拒绝", fetcher.fetch("http://vweixinf.tc.qq.com/x.png", 0L))
    }

    @Test
    fun customFetcherCanBeLambda() {
        // fun interface：测试可传假实现，避免联网
        val fake = MediaFetcher { url, maxBytes ->
            if (url.isEmpty()) null else ByteArray(maxBytes.toInt().coerceAtMost(8))
        }
        assertTrue(fake.fetch("http://vweixinf.tc.qq.com/x", 8L)!!.isNotEmpty())
        assertNull(fake.fetch("", 8L))
    }

    // ---------- P1-2：重定向目标必须重新过白名单 ----------

    @Test
    fun redirectToNonWhitelistedHostIsRejected() {
        val requested = ArrayList<String>()
        val result = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { url ->
            requested.add(url)
            if (requested.size == 1) {
                MediaFetchAttempt(302, null, "http://127.0.0.1/x")
            } else {
                // 若真的发起第二次请求，这里会被记录（测试据此断言「没有第二次请求」）
                MediaFetchAttempt(200, byteArrayOf(1, 2, 3))
            }
        }
        assertNull("重定向到白名单外（本地回环）必须返回 null", result)
        assertEquals("不得对白名单外目标发起第二次请求", 1, requested.size)
        assertEquals("http://vweixinf.tc.qq.com/a.png", requested[0])
    }

    @Test
    fun redirectToNonWhitelistedDomainIsRejectedWithoutSecondRequest() {
        val requested = ArrayList<String>()
        val result = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { url ->
            requested.add(url)
            MediaFetchAttempt(301, null, "https://evil.example.com/steal.png")
        }
        assertNull("重定向到非腾讯域必须拒绝", result)
        assertEquals(1, requested.size)
    }

    @Test
    fun redirectToWhitelistedHostIsFollowedOnce() {
        val requested = ArrayList<String>()
        val payload = byteArrayOf(9, 8, 7)
        val result = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { url ->
            requested.add(url)
            if (requested.size == 1) {
                MediaFetchAttempt(302, null, "https://mmsns.qpic.cn/real.png")
            } else {
                MediaFetchAttempt(200, payload)
            }
        }
        assertArrayEquals("白名单域之间的重定向应跟随并返回字节", payload, result)
        assertEquals(2, requested.size)
        assertEquals("http://vweixinf.tc.qq.com/a.png", requested[0])
        assertEquals("https://mmsns.qpic.cn/real.png", requested[1])
    }

    @Test
    fun redirectChainLongerThanOneHopIsAbandoned() {
        val requested = ArrayList<String>()
        val result = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { url ->
            requested.add(url)
            MediaFetchAttempt(302, null, "https://mmsns.qpic.cn/next.png")
        }
        assertNull("最多只跟随 1 次，跳数超限返回 null", result)
        assertEquals("首跳 + 1 次跟随 = 2 次请求后放弃", 2, requested.size)
        assertEquals(MediaFetcher.MAX_REDIRECT_HOPS, 1)
    }

    @Test
    fun relativeLocationIsResolvedAgainstCurrentUrl() {
        assertEquals(
            "相对路径按当前 URL 解析",
            "http://vweixinf.tc.qq.com/100/20401/real.png",
            MediaFetcher.resolveRedirectLocation(
                "http://vweixinf.tc.qq.com/100/20401/stodownload?encfilekey=abc",
                "/100/20401/real.png",
            ),
        )
        assertEquals(
            "同目录相对地址",
            "http://vweixinf.tc.qq.com/100/20401/real.png",
            MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/100/20401/stodownload", "real.png"),
        )
        assertEquals(
            "绝对 URL 原样返回",
            "https://mmsns.qpic.cn/x.png",
            MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/a.png", "https://mmsns.qpic.cn/x.png"),
        )
        assertNull("缺 Location 返回 null", MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/a.png", null))
        assertNull("空 Location 返回 null", MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/a.png", "  "))
        assertNull(
            "相对解析后落到非白名单域返回 null",
            MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/a.png", "//evil.example.com/x.png"),
        )
        assertNull(
            "Location 为 file 协议返回 null",
            MediaFetcher.resolveRedirectLocation("http://vweixinf.tc.qq.com/a.png", "file:///etc/passwd"),
        )
    }

    @Test
    fun nonRedirectStatusesAreNotFollowed() {
        val requested = ArrayList<String>()
        val notFound = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { url ->
            requested.add(url)
            MediaFetchAttempt(404)
        }
        assertNull("404 不跟随、不返回字节", notFound)
        assertEquals(1, requested.size)

        val noLocation = MediaFetcher.fetchFollowingRedirects(
            "http://vweixinf.tc.qq.com/a.png",
            1024L,
        ) { MediaFetchAttempt(302, null, null) }
        assertNull("3xx 但没有 Location 视为失败", noLocation)

        assertTrue(MediaFetcher.isRedirect(302))
        assertFalse(MediaFetcher.isRedirect(200))
    }

    @Test
    fun empty2xxBodyIsTreatedAsFailure() {
        assertNull(
            "2xx 但空字节返回 null",
            MediaFetcher.fetchFollowingRedirects("http://vweixinf.tc.qq.com/a.png", 1024L) {
                MediaFetchAttempt(200, ByteArray(0))
            },
        )
        assertNull(
            "首跳 URL 本身不在白名单时不发起任何请求",
            MediaFetcher.fetchFollowingRedirects("http://127.0.0.1/a.png", 1024L) {
                throw AssertionError("不得发起请求")
            },
        )
    }
}
