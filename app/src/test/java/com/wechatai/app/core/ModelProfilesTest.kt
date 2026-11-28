package com.wechatai.app.core

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ModelPresets
import com.wechatai.app.core.config.ModelProfileEntry
import com.wechatai.app.core.config.ModelProviderProfile
import com.wechatai.app.core.config.ProviderConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 模型页改版（2026-11-28）：预置数据 + 配置库 JSON 往返 + 旧 settings JSON 兼容 */
class ModelProfilesTest {

    private val K = 1024L
    private val M = K * 1024L

    // ---------- ModelPresets：上下文预置 ----------

    @Test
    fun contextPresetsByFamily() {
        // DeepSeek V3 起为 128K（聚合目录命中时用真值，本表为兜底）
        assertEquals(128L * K, ModelPresets.contextTokens("deepseek-chat"))
        assertEquals(128L * K, ModelPresets.contextTokens("DeepSeek-Reasoner"))
        assertEquals(200L * K, ModelPresets.contextTokens("claude-3-5-haiku-20241022"))
        assertEquals(1L * M, ModelPresets.contextTokens("gemini-2.0-flash"))
        assertEquals(128L * K, ModelPresets.contextTokens("gpt-4o-mini"))
        assertEquals(1L * M, ModelPresets.contextTokens("gpt-4.1"))
        assertEquals(200L * K, ModelPresets.contextTokens("o3-mini"))
        assertEquals(8L * K, ModelPresets.contextTokens("moonshot-v1-8k"))
        assertEquals(32L * K, ModelPresets.contextTokens("moonshot-v1-32k"))
        assertEquals(128L * K, ModelPresets.contextTokens("moonshot-v1-128k"))
        assertEquals(256L * K, ModelPresets.contextTokens("kimi-k2-0711-preview"))
        assertEquals(10L * M, ModelPresets.contextTokens("qwen-long"))
        assertEquals(1L * M, ModelPresets.contextTokens("glm-4-long"))
        assertEquals(128L * K, ModelPresets.contextTokens("glm-4-flash"))
    }

    @Test
    fun contextPresetFallbackForUnknownModels() {
        assertEquals(128L * K, ModelPresets.contextTokens("some-unknown-model"))
        assertEquals(128L * K, ModelPresets.contextTokens(""))
        assertEquals(128L * K, ModelPresets.contextTokens("   "))
    }

    // ---------- ModelProfileEntry：格式化与显示名 ----------

    @Test
    fun contextFormatting() {
        assertEquals("-", ModelProfileEntry.formatContext(0L))
        assertEquals("64K", ModelProfileEntry.formatContext(64L * K))
        assertEquals("1M", ModelProfileEntry.formatContext(1L * M))
        assertEquals("10M", ModelProfileEntry.formatContext(10L * M))
        assertEquals("5000", ModelProfileEntry.formatContext(5000L))
    }

    @Test
    fun entryDisplayNameFallsBackToModel() {
        assertEquals("小鲸", ModelProfileEntry("deepseek-chat", note = "小鲸").displayName())
        assertEquals("deepseek-chat", ModelProfileEntry("deepseek-chat").displayName())
        assertEquals("deepseek-chat", ModelProfileEntry("deepseek-chat", note = "  ").displayName())
    }

    // ---------- JSON 往返 ----------

    @Test
    fun entryJsonRoundtrip() {
        val e = ModelProfileEntry("deepseek-chat", note = "小鲸", contextTokens = 64L * K, thinkingParam = "enabled", reasoningEffort = "high")
        val back = ModelProfileEntry.fromJson(e.toJson())
        assertEquals(e, back)
    }

    @Test
    fun entryLegacyThinkingLevelMigrates() {
        // 旧字段迁移：thinkingLevel 非 off 档位 → reasoningEffort；off/空 → 不带 effort 参数
        val back = ModelProfileEntry.fromJson(org.json.JSONObject("{\"model\":\"deepseek-chat\",\"thinkingLevel\":\"high\"}"))
        assertEquals("high", back.reasoningEffort)
        assertEquals("", back.thinkingParam)
        val legacyOff = ModelProfileEntry.fromJson(org.json.JSONObject("{\"model\":\"x\",\"thinkingLevel\":\"off\"}"))
        assertEquals("", legacyOff.reasoningEffort)
    }

    @Test
    fun entryParamsLabel() {
        assertEquals("无", ModelProfileEntry("m").paramsLabel())
        assertEquals("thinking", ModelProfileEntry("m", thinkingParam = "enabled").paramsLabel())
        assertEquals("thinking=disabled", ModelProfileEntry("m", thinkingParam = "disabled").paramsLabel())
        assertEquals("effort=low", ModelProfileEntry("m", reasoningEffort = "low").paramsLabel())
        assertEquals("thinking+effort=max", ModelProfileEntry("m", thinkingParam = "enabled", reasoningEffort = "max").paramsLabel())
    }

    @Test
    fun entryLegacyThinkingEnabledMigrates() {
        // 旧字段迁移：thinkingEnabled=true → thinkingParam=enabled
        val back = ModelProfileEntry.fromJson(org.json.JSONObject("{\"model\":\"x\",\"thinkingEnabled\":true}"))
        assertEquals("enabled", back.thinkingParam)
        val off = ModelProfileEntry.fromJson(org.json.JSONObject("{\"model\":\"x\",\"thinkingEnabled\":false}"))
        assertEquals("", off.thinkingParam)
    }

    @Test
    fun profileJsonRoundtrip() {
        val p = ModelProviderProfile(
            id = "p1",
            apiFormat = ProviderConfig.TYPE_OPENAI,
            note = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-test",
            models = listOf(
                ModelProfileEntry("deepseek-chat", "小鲸", 64L * K),
                ModelProfileEntry("deepseek-reasoner", "", 64L * K, thinkingParam = "enabled", reasoningEffort = "max"),
            ),
        )
        val back = ModelProviderProfile.fromJson(p.toJson())
        assertEquals(p, back)
    }

    @Test
    fun profileDefaultsOnMissingFields() {
        val back = ModelProviderProfile.fromJson(org.json.JSONObject("{}"))
        assertEquals("", back.id)
        assertEquals(ProviderConfig.TYPE_OPENAI, back.apiFormat)
        assertTrue(back.models.isEmpty())
    }

    // ---------- AppSettings 兼容 ----------

    @Test
    fun appSettingsRoundtripWithProfiles() {
        val s = AppSettings(
            modelProfiles = listOf(
                ModelProviderProfile(
                    id = "p1",
                    note = "GLM",
                    baseUrl = "https://open.bigmodel.cn/api/paas/v4",
                    apiKey = "glm-key",
                    models = listOf(ModelProfileEntry("glm-4-flash", contextTokens = 128L * K)),
                ),
            ),
        )
        val back = AppSettings.fromJson(s.toJson())
        assertEquals(s.modelProfiles, back.modelProfiles)
    }

    @Test
    fun oldSettingsJsonWithoutProfilesBackCompat() {
        // 旧版本 settings_json 没有 modelProfiles 字段 → 空列表，不抛异常
        val old = AppSettings().toJson().toString()
        val back = AppSettings.fromJsonString(old)
        assertTrue(back.modelProfiles.isEmpty())
        assertTrue(back.modelProfiles.isEmpty() && back.provider.isConfigured() == false)
    }

    @Test
    fun malformedSettingsJsonFallsBackToDefaults() {
        val back = AppSettings.fromJsonString("not-json{")
        assertTrue(back.modelProfiles.isEmpty())
    }
}
