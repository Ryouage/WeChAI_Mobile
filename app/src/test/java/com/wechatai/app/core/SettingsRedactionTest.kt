package com.wechatai.app.core

import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.SearchConfig
import com.wechatai.app.core.config.SettingsRedaction
import com.wechatai.app.core.config.VisionConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P1-1：/v1/debug/state 的设置输出必须对全部四个密钥字段掩码（不泄漏明文 Key/token） */
class SettingsRedactionTest {

    private val providerKey = "sk-provider-1234567890abcd"
    private val visionKey = "sk-vision-0987654321wxyz"
    private val searchKey = "tvly-search-abcdefgh12345"
    private val token = "0123456789abcdef0123456789abcdef"

    private fun settings(): AppSettings = AppSettings(
        provider = ProviderConfig(apiKey = providerKey),
        vision = VisionConfig(
            enabled = true,
            consent = true,
            provider = ProviderConfig(
                name = "视觉模型",
                baseUrl = "http://vision.local/v1",
                apiKey = visionKey,
                model = "vision-model",
            ),
        ),
        search = SearchConfig(provider = "tavily", endpoint = "http://search.local", apiKey = searchKey),
        bridge = BridgeConfig(port = 18765, token = token, authEnabled = true),
    )

    @Test
    fun maskedSettingsHidesAllFourSecrets() {
        val text = SettingsRedaction.maskedSettings(settings()).toString()
        assertFalse("主模型 Key 不得出现明文", text.contains(providerKey))
        assertFalse("视觉 Key 不得出现明文", text.contains(visionKey))
        assertFalse("搜索 Key 不得出现明文（P1-1）", text.contains(searchKey))
        assertFalse("桥接 token 不得出现明文", text.contains(token))
    }

    @Test
    fun searchApiKeyUsesSameMaskFormatAsOtherKeys() {
        val masked = SettingsRedaction.maskedSettings(settings())
        val expected = searchKey.substring(0, 4) + "****" + searchKey.substring(searchKey.length - 4)
        assertEquals("搜索 Key 掩码格式应与现有一致", expected, masked.getJSONObject("search").getString("apiKey"))
        assertEquals(
            providerKey.substring(0, 4) + "****" + providerKey.substring(providerKey.length - 4),
            masked.getJSONObject("provider").getString("apiKey"),
        )
        assertEquals(
            visionKey.substring(0, 4) + "****" + visionKey.substring(visionKey.length - 4),
            masked.getJSONObject("vision").getJSONObject("provider").getString("apiKey"),
        )
        assertEquals(
            token.substring(0, 4) + "****" + token.substring(token.length - 4),
            masked.getJSONObject("bridge").getString("token"),
        )
    }

    @Test
    fun shortOrEmptyKeysBecomeAsterisks() {
        assertEquals("***", SettingsRedaction.maskKey(""))
        assertEquals("***", SettingsRedaction.maskKey("12345678"))
        assertEquals("1234****6789", SettingsRedaction.maskKey("123456789"))
        val masked = SettingsRedaction.maskedSettings(AppSettings())
        assertEquals("***", masked.getJSONObject("search").getString("apiKey"))
        assertEquals("***", masked.getJSONObject("bridge").getString("token"))
    }

    @Test
    fun nonSecretFieldsSurviveMasking() {
        val masked = SettingsRedaction.maskedSettings(settings())
        assertEquals("tavily", masked.getJSONObject("search").getString("provider"))
        assertEquals("http://search.local", masked.getJSONObject("search").getString("endpoint"))
        assertEquals(18765, masked.getJSONObject("bridge").getInt("port"))
        assertTrue(masked.has("agent"))
    }

    @Test
    fun modelProfileApiKeysAreMasked() {
        val profileKey = "sk-profile-abcdef123456"
        val cfg = settings().copy(
            modelProfiles = listOf(
                com.wechatai.app.core.config.ModelProviderProfile(
                    id = "p1",
                    note = "DeepSeek",
                    baseUrl = "https://api.deepseek.com/v1",
                    apiKey = profileKey,
                    models = listOf(com.wechatai.app.core.config.ModelProfileEntry("deepseek-chat")),
                ),
                com.wechatai.app.core.config.ModelProviderProfile(
                    id = "p2",
                    note = "短Key",
                    baseUrl = "https://x.local",
                    apiKey = "short",
                ),
            ),
        )
        val text = SettingsRedaction.maskedSettings(cfg).toString()
        assertFalse("配置库 Key 不得出现明文", text.contains(profileKey))
        val profiles = SettingsRedaction.maskedSettings(cfg).getJSONArray("modelProfiles")
        assertEquals(2, profiles.length())
        val first = profiles.getJSONObject(0)
        assertEquals(profileKey.substring(0, 4) + "****" + profileKey.substring(profileKey.length - 4), first.getString("apiKey"))
        assertEquals("DeepSeek", first.getString("note"))
        assertEquals("***", profiles.getJSONObject(1).getString("apiKey"))
    }
}
