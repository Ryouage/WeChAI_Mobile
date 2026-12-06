package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.media.VisionDescCache
import com.wechatai.app.core.media.VisionDescResult
import com.wechatai.app.core.media.VisionDescStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C4.1：视觉描述缓存单测（纯 JVM，不依赖 Android/DB） */
class VisionDescCacheTest {

    private class MapStore : VisionDescStore {
        val map = LinkedHashMap<String, String>()
        var failGet = false
        var failPut = false

        override fun recentEntries(): List<Pair<String, String>> = map.toList().asReversed()

        override fun get(key: String): String? {
            if (failGet) throw IllegalStateException("get boom")
            return map[key]
        }

        override fun put(key: String, value: String) {
            if (failPut) throw IllegalStateException("put boom")
            map[key] = value
        }
    }

    private fun provider(
        model: String = "vl",
        baseUrl: String = "http://vision.local/v1/",
        type: String = ProviderConfig.TYPE_OPENAI,
    ): ProviderConfig = ProviderConfig(type = type, name = "Vision", baseUrl = baseUrl, apiKey = "k", model = model)

    private fun result(desc: String = "一只橘猫趴在窗台上"): VisionDescResult =
        VisionDescResult(description = desc, latencyMs = 123L, promptTokens = 10, completionTokens = 5)

    @Test
    fun putThenGetRoundTrip() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("ABC123", provider(), result(), at = 42L)
        val cached = cache.get("abc123", provider())
        assertNotNull(cached)
        assertEquals("一只橘猫趴在窗台上", cached!!.desc)
        assertEquals(123L, cached.latencyMs)
        assertEquals(10, cached.promptTokens)
        assertEquals(5, cached.completionTokens)
        assertEquals(42L, cached.at)
    }

    @Test
    fun keyIsPrefixedLowercaseAndBaseUrlNormalized() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put(" AbC ", provider(baseUrl = "http://vision.local/v1/"), result(), at = 1L)
        assertEquals("只有一个缓存 key，且前缀+小写", listOf("vision_desc_abc"), store.map.keys.toList())
        // 当前配置 baseUrl 不带尾斜杠也应视为同一 provider（写入时已归一化）
        assertNotNull(cache.get("abc", provider(baseUrl = "http://vision.local/v1")))
    }

    @Test
    fun invalidJsonReturnsNull() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        store.map["vision_desc_bad"] = "not-json"
        assertNull(cache.get("bad", provider()))
        store.map["vision_desc_empty"] = "{}"
        assertNull(cache.get("empty", provider()))
        store.map["vision_desc_nod"] = """{"provider_type":"openai"}"""
        assertNull(cache.get("nod", provider()))
    }

    @Test
    fun emptyDescriptionIsNotStored() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("x", provider(), result(desc = "   "), at = 1L)
        assertTrue("空描述不应写缓存", store.map.isEmpty())
        assertNull(cache.get("x", provider()))
    }

    @Test
    fun providerOrModelChangeIsMiss() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("m1", provider(), result(), at = 1L)
        assertNull("换模型应失效", cache.get("m1", provider(model = "vl2")))
        assertNull("换服务商类型应失效", cache.get("m1", provider(type = ProviderConfig.TYPE_ANTHROPIC)))
        assertNull("换 BaseURL 应失效", cache.get("m1", provider(baseUrl = "http://other.local/v1")))
    }

    @Test
    fun storeExceptionsAreSilent() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        store.failGet = true
        assertNull("读缓存异常应静默返回 null", cache.get("k", provider()))
        store.failGet = false
        store.failPut = true
        cache.put("k", provider(), result(), at = 1L) // 不应抛出
        store.failPut = false
        assertNull(cache.get("k", provider()))
    }

    @Test
    fun overwriteKeepsLatest() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("k", provider(), result(desc = "旧描述"), at = 1L)
        cache.put("k", provider(), result(desc = "新描述"), at = 2L)
        assertEquals("新描述", cache.get("k", provider())!!.desc)
    }

    @Test
    fun matchingDonorCopiesToRecipientAndSkipsOtherContentAndProviders() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("abc", provider(), result("match"), at = 1L, owner = "wxid_a")
        cache.put("xyz", provider(), result("other image"), at = 2L, owner = "wxid_a")
        cache.put("abc", provider(model = "other"), result("other model"), at = 3L, owner = "wxid_c")
        cache.put("abc", provider(baseUrl = "http://other.local"), result("other URL"), at = 4L, owner = "wxid_d")
        cache.put("abc", provider(type = ProviderConfig.TYPE_ANTHROPIC), result("other type"), at = 5L, owner = "wxid_e")
        assertNull(cache.get("abc", provider(), owner = "wxid_b"))
        assertNull(cache.copyFromDonor("abc", provider(model = "missing"), "wxid_b", at = 6L))
        val copy = cache.copyFromDonor("abc", provider(), "wxid_b", at = 7L)
        assertEquals("match", copy?.desc)
        assertEquals(copy, cache.get("abc", provider(), owner = "wxid_b"))
        assertEquals(7L, copy?.at)
        assertEquals(1L, cache.get("abc", provider(), owner = "wxid_a")?.at)
        assertEquals("vision_desc_wxid_b_abc", cache.keyFor("ABC", owner = "wxid_b"))
    }

    @Test
    fun legacyDonorIsReadableAndRemainsAfterCopy() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("abc", provider(), result("legacy"), at = 1L)
        assertEquals("legacy", cache.copyFromDonor("abc", provider(), "wxid_a", at = 2L)?.desc)
        assertEquals("legacy", cache.get("abc", provider(), owner = "wxid_a")?.desc)
        assertEquals("legacy", cache.get("abc", provider())?.desc)
        assertEquals(listOf("vision_desc_abc", "vision_desc_wxid_a_abc"), store.map.keys.toList())
    }

    @Test
    fun blankKeyIsIgnored() {
        val store = MapStore()
        val cache = VisionDescCache(store)
        cache.put("   ", provider(), result(), at = 1L)
        assertTrue(store.map.isEmpty())
        assertNull(cache.get("", provider()))
        assertNull(cache.get("  ", provider()))
    }
}
