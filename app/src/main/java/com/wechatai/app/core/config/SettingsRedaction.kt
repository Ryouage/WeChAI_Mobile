package com.wechatai.app.core.config

import org.json.JSONArray
import org.json.JSONObject

/**
 * P1-1：debug 状态输出的密钥掩码（纯 JVM，便于单测）。
 *
 * `AppSettings.toJson()` 会原样输出全部密钥字段；[maskedSettings] 对其中**六组**密钥类字段做掩码，
 * 供 `GET /v1/debug/state` 使用，确保任何本机调用方（持有 token 即可）读不到明文：
 * 1. `provider.apiKey`（主模型）
 * 2. `vision.provider.apiKey`（视觉模型）
 * 3. `search.apiKey`（联网搜索）
 * 4. `bridge.token`（桥接鉴权令牌）
 * 5. `modelProfiles[].apiKey`（模型配置库，2026-11-28 模型页改版新增）
 * 6. `asr.provider.apiKey`（语音 ASR，2026-11-29 语音 ASR V1 新增）
 */
object SettingsRedaction {

    /** 掩码格式：前 4 位 + `****` + 后 4 位（如 `sk-a****wxyz`）；≤8 字符一律 `***` */
    fun maskKey(key: String): String =
        if (key.length <= 8) "***" else key.substring(0, 4) + "****" + key.substring(key.length - 4)

    /** 返回一份可直接放进 debug state 的设置 JSON（六组密钥字段均已掩码） */
    fun maskedSettings(cfg: AppSettings): JSONObject {
        val json = cfg.toJson()
        json.put(
            "provider",
            cfg.provider.toJson().also { it.put("apiKey", maskKey(cfg.provider.apiKey)) },
        )
        json.put(
            "vision",
            cfg.vision.toJson().also { v ->
                v.put(
                    "provider",
                    cfg.vision.provider.toJson().also { it.put("apiKey", maskKey(cfg.vision.provider.apiKey)) },
                )
            },
        )
        json.put(
            "asr",
            cfg.asr.toJson().also { a ->
                a.put(
                    "provider",
                    cfg.asr.provider.toJson().also { it.put("apiKey", maskKey(cfg.asr.provider.apiKey)) },
                )
            },
        )
        json.put(
            "search",
            cfg.search.toJson().also { it.put("apiKey", maskKey(cfg.search.apiKey)) },
        )
        json.put(
            "bridge",
            cfg.bridge.toJson().also { it.put("token", maskKey(cfg.bridge.token)) },
        )
        json.put(
            "modelProfiles",
            JSONArray().apply {
                cfg.modelProfiles.forEach { p -> put(p.toJson().also { it.put("apiKey", maskKey(p.apiKey)) }) }
            },
        )
        return json
    }
}
