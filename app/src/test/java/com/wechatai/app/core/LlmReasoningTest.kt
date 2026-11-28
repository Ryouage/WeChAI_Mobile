package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 思考参数自主配置（1.7.5，按用户要求撤销档位/探测体系）：
 * 用户决定是否添加 thinking（值固定 enabled）与 reasoning_effort 参数及其取值，
 * 两个参数相互独立、原样直传（OpenAI 兼容端点）；默认都不添加 → 请求体与无思考参数完全一致（红线回归）。
 */
class LlmReasoningTest {

    private fun chatBody(cfg: ProviderConfig, thinkingParam: String, effort: String): String {
        val t = ScriptedTransport()
        t.responder = ScriptedTransport.Responder { _, _ ->
            when (cfg.type) {
                ProviderConfig.TYPE_ANTHROPIC ->
                    HttpResponse(200, """{"content":[{"type":"text","text":"ok"}],"usage":{"input_tokens":10,"output_tokens":5}}""")
                ProviderConfig.TYPE_GEMINI ->
                    HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"ok"}],"role":"model"}}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5}}""")
                else -> ScriptedTransport.openAiText("ok")
            }
        }
        val client = LlmClientFactory.create(cfg, t)
        client.chat(
            LlmRequest(
                messages = listOf(LlmMessage(LlmMessage.USER, "hi")),
                system = "sys",
                temperature = 0.1,
                maxTokens = 800,
                thinkingParam = thinkingParam,
                reasoningEffort = effort,
            ),
        )
        return t.requests[0]
    }

    private fun provider(type: String, model: String, baseUrl: String = "https://api.x.com/v1") = ProviderConfig(
        type = type, name = "t", baseUrl = baseUrl, apiKey = "k", model = model,
    )

    // ---------- thinking 参数 ----------

    @Test
    fun thinkingParamInjectedVerbatim() {
        for (v in listOf("enabled", "disabled")) {
            val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "glm-4.6"), thinkingParam = v, effort = "")
            assertEquals(v, JSONObject(body).getJSONObject("thinking").optString("type"))
        }
    }

    @Test
    fun noThinkingParamByDefault() {
        val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "glm-4.6"), thinkingParam = "", effort = "")
        assertFalse(body.contains("\"thinking\""))
    }

    // ---------- reasoning_effort 参数 ----------

    @Test
    fun effortPassedThroughVerbatim() {
        // 用户自主取值，任何字符串原样直传（DeepSeek v4.1 = off/low/high/max 等）
        for (v in listOf("off", "low", "high", "max", "custom-value")) {
            val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "deepseek-v4.1-flash"), thinkingParam = "", effort = v)
            assertEquals(v, JSONObject(body).optString("reasoning_effort"))
        }
    }

    @Test
    fun noEffortParamWhenBlank() {
        val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "deepseek-v4.1-flash"), thinkingParam = "", effort = "")
        assertFalse(body.contains("reasoning_effort"))
    }

    @Test
    fun bothParamsIndependent() {
        val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "deepseek-v4.1-flash"), thinkingParam = "enabled", effort = "max")
        val root = JSONObject(body)
        assertEquals("enabled", root.getJSONObject("thinking").optString("type"))
        assertEquals("max", root.optString("reasoning_effort"))
    }

    // ---------- 默认回归 ----------

    @Test
    fun legacyDefaultKeepsLegacyBody() {
        // 红线回归：两个参数都不添加（默认/旧数据）→ 请求体字段集合与无思考参数时完全一致
        val body = chatBody(provider(ProviderConfig.TYPE_OPENAI, "gpt-5"), thinkingParam = "", effort = "")
        assertFalse(body.contains("reasoning_effort"))
        assertFalse(body.contains("\"thinking\""))
        assertFalse(body.contains("enable_thinking"))
        assertEquals(
            listOf("max_tokens", "messages", "model", "stream", "temperature"),
            JSONObject(body).keys().asSequence().sorted().toList(),
        )
    }

    // ---------- Anthropic / Gemini：原生端点不注入 ----------

    @Test
    fun anthropicKeepsLegacyBodyRegardlessOfParams() {
        val cfg = provider(ProviderConfig.TYPE_ANTHROPIC, "claude-sonnet-4.5", "https://api.anthropic.com")
        for (params in listOf("" to "high", "enabled" to "max", "" to "")) {
            val root = JSONObject(chatBody(cfg, params.first, params.second))
            assertFalse(root.has("thinking"))
            assertTrue(root.has("temperature"))
            assertEquals(800, root.optInt("max_tokens"))
        }
    }

    @Test
    fun geminiKeepsLegacyBodyRegardlessOfParams() {
        val cfg = provider(ProviderConfig.TYPE_GEMINI, "gemini-2.5-flash", "https://generativelanguage.googleapis.com")
        for (params in listOf("" to "high", "enabled" to "max", "" to "")) {
            val gen = JSONObject(chatBody(cfg, params.first, params.second)).getJSONObject("generationConfig")
            assertFalse(gen.has("thinkingConfig"))
            assertEquals(800, gen.optInt("maxOutputTokens"))
        }
    }
}
