package com.wechatai.app.data

import android.content.Context
import android.content.SharedPreferences
import com.wechatai.app.core.config.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/** 设置持久化（SharedPreferences 中保存完整 JSON，便于导入导出） */
class SettingsRepository internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    private val _settings = MutableStateFlow(ensureToken(AppSettings.fromJsonString(prefs.getString(KEY, null))))
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        // 首次启动即持久化（包含自动生成的桥接令牌），便于插件配置与备份
        if (prefs.getString(KEY, null) == null) {
            prefs.edit().putString(KEY, _settings.value.toJson().toString()).apply()
        }
    }

    private var memoryWorkRevision = 0L
    private var settingsRevision = 1L

    fun current(): AppSettings = _settings.value

    @Synchronized
    fun revision(): Long = settingsRevision

    @Synchronized
    fun saveIfRevision(value: AppSettings, expected: Long): Boolean {
        if (revision() != expected) return false
        save(value)
        return true
    }

    @Synchronized
    fun <T> withMemoryWorkSettings(block: (AppSettings, Long) -> T): T =
        block(_settings.value, memoryWorkRevision)

    @Synchronized
    fun save(value: AppSettings) {
        val withToken = ensureToken(value)
        val previous = _settings.value
        if (previous.relationships != withToken.relationships || previous.paused != withToken.paused || previous.provider != withToken.provider ||
            previous.tools.modeOf("memory_save") != withToken.tools.modeOf("memory_save") ||
            previous.agent.evolutionEnabled != withToken.agent.evolutionEnabled
        ) memoryWorkRevision++
        prefs.edit().putString(KEY, withToken.toJson().toString()).apply()
        settingsRevision++
        _settings.value = withToken
    }

    @Synchronized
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

    private fun ensureToken(s: AppSettings): AppSettings {
        val token = if (s.bridge.token.isBlank()) randomToken() else s.bridge.token
        return if (s.bridge.token != token || !s.bridge.authEnabled) {
            s.copy(bridge = s.bridge.copy(token = token, authEnabled = true))
        } else {
            s
        }
    }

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
