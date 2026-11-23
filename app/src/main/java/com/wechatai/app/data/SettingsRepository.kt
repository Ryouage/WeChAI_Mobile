package com.wechatai.app.data

import android.content.Context
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/** 设置持久化（SharedPreferences 中保存完整 JSON，便于导入导出） */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(ensureToken(AppSettings.fromJsonString(prefs.getString(KEY, null))))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        // 首次启动即持久化（包含自动生成的桥接令牌），便于插件配置与备份
        if (prefs.getString(KEY, null) == null) {
            prefs.edit().putString(KEY, _settings.value.toJson().toString()).apply()
        }
    }

    fun current(): AppSettings = _settings.value

    fun save(value: AppSettings) {
        val withToken = ensureToken(value)
        prefs.edit().putString(KEY, withToken.toJson().toString()).apply()
        _settings.value = withToken
    }

    fun update(block: (AppSettings) -> AppSettings): AppSettings {
        val next = block(_settings.value)
        save(next)
        return _settings.value
    }

    fun regenerateToken(): String {
        val token = randomToken()
        update { it.copy(bridge = it.bridge.copy(token = token)) }
        return token
    }

    private fun ensureToken(s: AppSettings): AppSettings =
        if (s.bridge.token.isBlank()) s.copy(bridge = s.bridge.copy(token = randomToken())) else s

    private fun randomToken(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { String.format("%02x", it) }
    }

    companion object {
        private const val PREFS_NAME = "wechatai_settings"
        private const val KEY = "settings_json"
    }
}