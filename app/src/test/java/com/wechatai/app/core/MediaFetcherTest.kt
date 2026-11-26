package com.wechatai.app.core

import com.wechatai.app.core.media.HttpMediaFetcher
import com.wechatai.app.core.media.MediaFetcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase C1：表情包 URL 下载的 SSRF 白名单 + HttpMediaFetcher 失败语义（纯 JVM，不发起真实请求） */
class MediaFetcherTest {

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
}
