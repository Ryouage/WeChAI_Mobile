package com.wechatai.app.core

import com.wechatai.app.core.config.ModelPresets
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.ModelListClient
import com.wechatai.app.core.llm.ModelMetaClient
import com.wechatai.app.core.llm.ModelMetaResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 模型页改版补充（2026-11-28）：聚合元数据源（OpenRouter 目录）+ 匹配合并器。
 * 背景：供应商模型列表接口不返回上下文/思考元数据，预填改为「聚合目录真值 > Gemini inputTokenLimit > 预置表」。
 */
class ModelMetaTest {

    private val K = 1024L
    private val M = K * 1024L

    private fun catalog(vararg items: Quadruple): List<ModelMetaClient.CatalogModel> =
        items.map { ModelMetaClient.CatalogModel(it.id, it.name, it.ctx, it.reasoning) }

    private data class Quadruple(val id: String, val name: String = "", val ctx: Long, val reasoning: Boolean = false)

    // ---------- ModelMetaClient：目录解析 ----------

    @Test
    fun catalogParsesContextAndReasoningFlag() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(
                200,
                """{"data":[
                  {"id":"deepseek/deepseek-chat-v3.1","name":"DeepSeek Chat","context_length":131072,
                   "supported_parameters":["max_tokens","include_reasoning"]},
                  {"id":"openai/gpt-4.1","name":"GPT-4.1","context_length":1047576,
                   "supported_parameters":["max_tokens"]}
                ]}""",
            )
        }
        val c = ModelMetaClient(t)
        val cat = c.fetchCatalog(forceRefresh = true)
        assertFalse(cat.failed)
        assertEquals(2, cat.models.size)
        val ds = cat.models.first { it.id == "deepseek/deepseek-chat-v3.1" }
        assertEquals(131_072L, ds.contextTokens)
        assertTrue(ds.supportsReasoning)
        val gpt = cat.models.first { it.id == "openai/gpt-4.1" }
        assertEquals(1_047_576L, gpt.contextTokens)
        assertFalse(gpt.supportsReasoning)
    }

    @Test
    fun catalogSkipsVariantsAndNonNamespacedIds() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(
                200,
                """{"data":[
                  {"id":"deepseek/deepseek-chat:batch","context_length":131072},
                  {"id":"~deepseek/deepseek-pro-latest","context_length":1048576},
                  {"id":"no-namespace","context_length":999},
                  {"id":"deepseek/deepseek-chat","context_length":131072}
                ]}""",
            )
        }
        val cat = ModelMetaClient(t).fetchCatalog(forceRefresh = true)
        assertEquals(listOf("deepseek/deepseek-chat"), cat.models.map { it.id })
    }

    @Test
    fun catalogHttpErrorFailsSoftly() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ -> HttpResponse(503, "unavailable") }
        val cat = ModelMetaClient(t).fetchCatalog(forceRefresh = true)
        assertTrue(cat.failed)
        assertTrue(cat.models.isEmpty())
    }

    @Test
    fun catalogExceptionFailsSoftly() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ -> throw java.net.SocketTimeoutException("timeout") }
        val cat = ModelMetaClient(t).fetchCatalog(forceRefresh = true)
        assertTrue(cat.failed)
        assertTrue(cat.models.isEmpty())
    }

    @Test
    fun catalogIsCachedWithinTtl() {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ -> HttpResponse(200, """{"data":[{"id":"a/b","context_length":1000}]}""") }
        val c = ModelMetaClient(t)
        c.fetchCatalog(forceRefresh = true)
        c.fetchCatalog() // 命中缓存，不再发请求
        assertEquals(1, t.requests.size)
    }

    @Test
    fun staleCacheIsKeptOnFailure() {
        val t = ScriptedTransport()
        var fail = false
        t.responder = ScriptedTransport.Responder { _, _ ->
            if (fail) throw java.net.SocketTimeoutException("down") else HttpResponse(200, """{"data":[{"id":"a/b","context_length":1000}]}""")
        }
        val c = ModelMetaClient(t)
        val first = c.fetchCatalog(forceRefresh = true)
        assertEquals(1, first.models.size)
        fail = true
        val second = c.fetchCatalog(forceRefresh = true)
        // 失败时保留旧缓存（仍可命中），而非清空
        assertEquals(1, second.models.size)
        assertFalse(second.failed)
    }

    // ---------- ModelMetaResolver：匹配规则 ----------

    @Test
    fun matchIsExactOnLastSegment() {
        val cat = catalog(Quadruple("moonshotai/kimi-k2", ctx = 262144), Quadruple("deepseek/deepseek-chat", ctx = 131072))
        assertEquals("moonshotai/kimi-k2", ModelMetaResolver.matchCatalog("kimi-k2", cat)?.id)
        assertEquals("deepseek/deepseek-chat", ModelMetaResolver.matchCatalog("deepseek-chat", cat)?.id)
    }

    @Test
    fun matchAcceptsVersionedPrefix() {
        val cat = catalog(Quadruple("deepseek/deepseek-chat-v3.1", ctx = 131072))
        // "deepseek-chat" 是 "deepseek-chat-v3.1" 的前缀，剩余部分以 '-' 开头 → 命中
        assertEquals("deepseek/deepseek-chat-v3.1", ModelMetaResolver.matchCatalog("deepseek-chat", cat)?.id)
    }

    @Test
    fun matchRejectsLoosePrefix() {
        val cat = catalog(Quadruple("openai/gpt-4o", ctx = 131072))
        // "gpt-4" 前缀命中的剩余部分是 "o"（字母），必须拒绝，否则 gpt-4 会拿到 gpt-4o 的上下文
        assertNull(ModelMetaResolver.matchCatalog("gpt-4", cat))
    }

    @Test
    fun matchAcceptsSuffixWithVersionRemainder() {
        val cat = catalog(Quadruple("z-ai/glm-4", ctx = 131072))
        // 用户 id 带版本、目录是无版本主条目：剩余 "-4.6" 以 '-' 开头 → 命中
        assertEquals("z-ai/glm-4", ModelMetaResolver.matchCatalog("glm-4.6", cat)?.id)
    }

    @Test
    fun matchPrefersExactOverPrefixAndIsDeterministic() {
        val cat = catalog(
            Quadruple("deepseek/deepseek-chat-v3.1", ctx = 131072),
            Quadruple("deepseek/deepseek-chat", ctx = 163840),
        )
        assertEquals("deepseek/deepseek-chat", ModelMetaResolver.matchCatalog("deepseek-chat", cat)?.id)
        // 同分（都是前缀命中、无精确命中）取目录 id 字典序最小，保证确定性
        val tie = catalog(Quadruple("a/deepseek-chat-v2", ctx = 1L), Quadruple("z/deepseek-chat-v1", ctx = 2L))
        assertEquals("z/deepseek-chat-v1", ModelMetaResolver.matchCatalog("deepseek-chat", tie)?.id)
    }

    @Test
    fun matchReturnsNullForUnknownModel() {
        assertNull(ModelMetaResolver.matchCatalog("totally-unknown-model", catalog(Quadruple("a/b", ctx = 1000L))))
        assertNull(ModelMetaResolver.matchCatalog("  ", catalog(Quadruple("a/b", ctx = 1000L))))
    }

    // ---------- ModelMetaResolver：合并与降级链 ----------

    @Test
    fun resolveUsesCatalogTruthOverPresets() {
        val cat = catalog(Quadruple("deepseek/deepseek-chat", ctx = 163840, reasoning = false))
        val out = ModelMetaResolver.resolve(listOf(ModelListClient.FetchedModel("deepseek-chat")), cat)
        assertEquals(163_840L, out[0].contextTokens)
    }

    @Test
    fun resolvePrefersProviderSuppliedContextOverCatalog() {
        // 供应商自带真值（Gemini inputTokenLimit）优先于聚合目录
        val cat = catalog(Quadruple("google/gemini-2.5-pro", ctx = 2_000_000L))
        val out = ModelMetaResolver.resolve(
            listOf(ModelListClient.FetchedModel("gemini-2.5-pro", contextTokens = 1_048_576L)),
            cat,
        )
        assertEquals(1_048_576L, out[0].contextTokens)
    }

    @Test
    fun resolveFallsBackToPresetsWhenNoMatch() {
        val out = ModelMetaResolver.resolve(listOf(ModelListClient.FetchedModel("totally-unknown")), emptyList())
        assertEquals(ModelPresets.contextTokens("totally-unknown"), out[0].contextTokens)
    }

    @Test
    fun resolvePreservesProviderOrderAndSize() {
        val cat = emptyList<ModelMetaClient.CatalogModel>()
        val input = listOf(
            ModelListClient.FetchedModel("b-model"),
            ModelListClient.FetchedModel("a-model"),
            ModelListClient.FetchedModel("c-model"),
        )
        val out = ModelMetaResolver.resolve(input, cat)
        assertEquals(input.map { it.id }, out.map { it.id })
    }
}
