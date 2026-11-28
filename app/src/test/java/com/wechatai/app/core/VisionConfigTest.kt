package com.wechatai.app.core

import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.VisionConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 视觉改版（2026-11-28）：UI 合并为单个「启用视觉」开关；enabled/consent 双字段语义与隐私红线不回退 */
class VisionConfigTest {

    private fun configuredProvider() = ProviderConfig(
        name = "视觉模型",
        baseUrl = "https://api.deepseek.com/v1",
        apiKey = "sk-test",
        model = "deepseek-flash",
    )

    @Test
    fun mergedSwitchOnSetsBothFieldsTrue() {
        val next = VisionConfig().withMergedSwitch(true)
        assertTrue(next.enabled)
        assertTrue(next.consent)
        assertTrue(next.mergedSwitchOn)
    }

    @Test
    fun mergedSwitchOffSetsBothFieldsFalse() {
        val next = VisionConfig(enabled = true, consent = true).withMergedSwitch(false)
        assertFalse(next.enabled)
        assertFalse(next.consent)
        assertFalse(next.mergedSwitchOn)
    }

    @Test
    fun mergedSwitchDoesNotTouchProviderOrMaxTokens() {
        val cfg = VisionConfig(enabled = true, consent = true, provider = configuredProvider(), maxTokens = 1234)
        val next = cfg.withMergedSwitch(false)
        assertEquals(configuredProvider(), next.provider)
        assertEquals(1234, next.maxTokens)
    }

    /** 旧数据兼容：enabled=true / consent=false（两字段不一致）时合并开关显示为关，打开后同步为双 true */
    @Test
    fun legacyPartialConsentShowsOffAndTogglesToBoth() {
        val legacy = VisionConfig.fromJson(
            JSONObject(VisionConfig(enabled = true, consent = false, provider = configuredProvider()).toJson().toString()),
        )
        assertTrue(legacy.enabled && !legacy.consent)
        assertFalse(legacy.mergedSwitchOn)
        val on = legacy.withMergedSwitch(true)
        assertTrue(on.enabled && on.consent)
        assertTrue(on.isConfigured())
    }

    /** 隐私红线回归：isConfigured 仍要求 enabled+consent 双开 + provider 完整，任一不满足即 false */
    @Test
    fun isConfiguredStillRequiresBothSwitches() {
        assertFalse(VisionConfig(enabled = true, consent = false, provider = configuredProvider()).isConfigured())
        assertFalse(VisionConfig(enabled = false, consent = true, provider = configuredProvider()).isConfigured())
        assertFalse(VisionConfig(enabled = true, consent = true).isConfigured())
        assertTrue(VisionConfig(enabled = true, consent = true, provider = configuredProvider()).isConfigured())
    }

    /** JSON 往返不变：enabled/consent 仍作为独立字段持久化（debug state 掩码与桥接兼容面不变） */
    @Test
    fun jsonRoundTripKeepsBothFields() {
        val json = VisionConfig(enabled = true, consent = true, provider = configuredProvider(), maxTokens = 900).toJson()
        assertEquals(true, json.optBoolean("enabled"))
        assertEquals(true, json.optBoolean("consent"))
        val back = VisionConfig.fromJson(json)
        assertTrue(back.mergedSwitchOn)
        assertEquals(900, back.maxTokens)
    }
}
