package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.ModelListClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 模型页改版（2026-11-28）：三种接口格式的模型列表拉取（URL / 鉴权头 / 解析 / 错误语义，纯 JVM 不联网） */
class ModelListClientTest {

    private fun client(responder: ScriptedTransport.Responder): Pair<ModelListClient, ScriptedTransport> {
        val t = ScriptedTransport()
        t.responder = responder
        return ModelListClient(t) to t
    }

    // ---------- OpenAI 兼容 ----------

    @Test
    fun openAiFetchesModelsListWithBearerAuth() {
        val body = """{"data":[{"id":"gpt-4o"},{"id":"deepseek-chat"},{"id":"text-embedding-3-small"},{"id":"dall-e-3"},{"id":"whisper-1"}]}"""
        val (c, t) = client { _, _ -> HttpResponse(200, body) }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "sk-key-1")
        assertNull(r.error)
        // 过滤非对话模型并排序；供应商未提供上下文 → contextTokens=0（由聚合目录/预置表补齐）
        assertEquals(listOf("deepseek-chat", "gpt-4o"), r.models.map { it.id })
        assertTrue(r.models.all { it.contextTokens == 0L })
        assertEquals("https://api.x.com/v1/models", t.requests[0])
        assertEquals("Bearer sk-key-1", t.getHeaders[0]["Authorization"])
    }

    @Test
    fun openAiTrimsTrailingSlashOnBaseUrl() {
        val (c, t) = client { _, _ -> HttpResponse(200, """{"data":[]}""") }
        c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1/", "")
        assertEquals("https://api.x.com/v1/models", t.requests[0])
    }

    // ---------- Anthropic ----------

    @Test
    fun anthropicAppendsV1AndUsesApiKeyHeaders() {
        val body = """{"data":[{"id":"claude-3-5-haiku-20241022"},{"id":"claude-sonnet-4-5"}]}"""
        val (c, t) = client { _, _ -> HttpResponse(200, body) }
        val r = c.fetch(ProviderConfig.TYPE_ANTHROPIC, "https://api.anthropic.com", "ak-key")
        assertNull(r.error)
        assertEquals(listOf("claude-3-5-haiku-20241022", "claude-sonnet-4-5"), r.models.map { it.id })
        assertEquals("https://api.anthropic.com/v1/models", t.requests[0])
        assertEquals("ak-key", t.getHeaders[0]["x-api-key"])
        assertEquals("2023-06-01", t.getHeaders[0]["anthropic-version"])
    }

    @Test
    fun anthropicBaseUrlWithV1NotDuplicated() {
        val (c, t) = client { _, _ -> HttpResponse(200, """{"data":[]}""") }
        c.fetch(ProviderConfig.TYPE_ANTHROPIC, "https://api.anthropic.com/v1", "")
        assertEquals("https://api.anthropic.com/v1/models", t.requests[0])
    }

    // ---------- Gemini ----------

    @Test
    fun geminiListsModelsStripsPrefixAndFiltersGeneration() {
        val body = """
            {"models":[
              {"name":"models/gemini-2.0-flash","supportedGenerationMethods":["generateContent"]},
              {"name":"models/gemini-2.5-pro","supportedGenerationMethods":["generateContent","countTokens"]},
              {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
              {"name":"models/no-methods-field"}
            ]}
        """.trimIndent()
        val (c, t) = client { _, _ -> HttpResponse(200, body) }
        val r = c.fetch(ProviderConfig.TYPE_GEMINI, "https://generativelanguage.googleapis.com", "g-key")
        assertNull(r.error)
        assertEquals(listOf("gemini-2.0-flash", "gemini-2.5-pro", "no-methods-field"), r.models.map { it.id })
        assertTrue(t.requests[0].startsWith("https://generativelanguage.googleapis.com/v1beta/models?key=g-key"))
        assertTrue(t.requests[0].contains("pageSize=200"))
    }

    @Test
    fun geminiReadsInputTokenLimitAsContextTruth() {
        val body = """
            {"models":[
              {"name":"models/gemini-2.5-flash","supportedGenerationMethods":["generateContent"],"inputTokenLimit":1048576},
              {"name":"models/gemini-no-limit","supportedGenerationMethods":["generateContent"]}
            ]}
        """.trimIndent()
        val (c, _) = client { _, _ -> HttpResponse(200, body) }
        val r = c.fetch(ProviderConfig.TYPE_GEMINI, "https://g.local", "k")
        assertNull(r.error)
        assertEquals(1_048_576L, r.models.first { it.id == "gemini-2.5-flash" }.contextTokens)
        assertEquals(0L, r.models.first { it.id == "gemini-no-limit" }.contextTokens)
    }

    // ---------- 错误语义 ----------

    @Test
    fun blankBaseUrlReturnsErrorWithoutRequest() {
        val (c, t) = client { _, _ -> HttpResponse(200, "{}") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "   ", "k")
        assertNotNull(r.error)
        assertEquals(0, t.requests.size)
    }

    @Test
    fun httpErrorSurfacesProviderMessage() {
        val (c, _) = client { _, _ -> HttpResponse(401, """{"error":{"message":"invalid api key"}}""") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "bad")
        assertNotNull(r.error)
        assertTrue(r.error!!.contains("401"))
        assertTrue(r.error!!.contains("invalid api key"))
        assertTrue(r.models.isEmpty())
    }

    @Test
    fun malformedJsonReturnsError() {
        val (c, _) = client { _, _ -> HttpResponse(200, "<html>gateway</html>") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "k")
        assertNotNull(r.error)
    }

    @Test
    fun missingDataArrayReturnsError() {
        val (c, _) = client { _, _ -> HttpResponse(200, """{"object":"list"}""") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "k")
        assertNotNull(r.error)
        assertTrue(r.error!!.contains("data"))
    }

    @Test
    fun emptyDataArrayIsEmptyListWithoutError() {
        val (c, _) = client { _, _ -> HttpResponse(200, """{"data":[]}""") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "k")
        assertNull(r.error)
        assertTrue(r.models.isEmpty())
    }

    @Test
    fun transportExceptionBecomesErrorResult() {
        val (c, _) = client { _, _ -> throw java.net.SocketTimeoutException("timeout") }
        val r = c.fetch(ProviderConfig.TYPE_OPENAI, "https://api.x.com/v1", "k")
        assertNotNull(r.error)
        assertTrue(r.error!!.contains("获取失败"))
    }
}
