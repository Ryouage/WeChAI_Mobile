package com.wechatai.app.core

import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.BridgeAuth
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.HttpRouter
import com.wechatai.app.core.bridge.LocalHttpServer
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Socket

/**
 * P2-6：桥接鉴权语义（错误 token 401 / 空 token 401 / 正确 token 200），
 * 走真实 LocalHttpServer + 一个最小的 token 校验 router（BridgeController 依赖 Android 上下文，无法在纯 JVM 构造）。
 */
class BridgeAuthTest {

    private val token = "0123456789abcdef0123456789abcdef"

    private lateinit var server: LocalHttpServer
    private var settings = AppSettings()

    /** 与 BridgeController.handle 相同的鉴权前置逻辑（定长时间比较 + authEnabled 开关） */
    private fun authRouter(): HttpRouter = HttpRouter { request ->
        if (!BridgeAuth.accepts(settings.bridge, request, debugBuild = true)) {
            HttpResponseData(401, "{\"ok\":false,\"code\":\"unauthorized\"}")
        } else {
            HttpResponseData(200, "{\"ok\":true}")
        }
    }

    @Test
    fun allDebugRoutesRequireTokenAndAreHiddenInRelease() {
        val gets = listOf("logs", "state", "media/history")
        val posts = listOf("reset", "settings", "consolidate", "reflect", "pair", "media/reanalyze")
        for ((method, routes) in mapOf("GET" to gets, "POST" to posts)) {
            for (route in routes) {
                val path = "/v1/debug/$route"
                val request = HttpRequest(method, path, "", emptyMap(), "{}", "127.0.0.1")
                assertFalse(path, BridgeAuth.visible(path, debugBuild = false))
                assertTrue(path, BridgeAuth.visible(path, debugBuild = true))
                for (enabled in listOf(false, true)) {
                    val config = BridgeConfig(authEnabled = enabled, token = token)
                    for (header in listOf(null, "", "wrong", token)) {
                        val headers = header?.let { mapOf("x-wcai-token" to it) }.orEmpty()
                        assertEquals("$method $path authEnabled=$enabled", header == token,
                            BridgeAuth.accepts(config, request.copy(headers = headers), debugBuild = true))
                    }
                    val blank = config.copy(token = " ")
                    assertFalse(path, BridgeAuth.accepts(blank,
                        request.copy(headers = mapOf("x-wcai-token" to " ")), debugBuild = true))
                }
            }
        }
    }

    @Test
    fun ordinaryRoutesRequireTokenRegardlessOfAuthEnabledSwitch() {
        val gets = listOf("/", "/health", "/v1/ping", "/v1/plugin/config")
        val posts = listOf("/v1/event", "/v1/heartbeat")
        for ((method, paths) in mapOf("GET" to gets, "POST" to posts)) {
            for (path in paths) {
                val request = HttpRequest(method, path, "", emptyMap(), "", "127.0.0.1")
                for (debug in listOf(false, true)) {
                    assertTrue(path, BridgeAuth.visible(path, debug))
                    for (enabled in listOf(false, true)) {
                        val cfg = BridgeConfig(authEnabled = enabled, token = token)
                        assertFalse(path, BridgeAuth.accepts(cfg, request, debug))
                        assertFalse(path, BridgeAuth.accepts(cfg, request.copy(headers = mapOf("x-wcai-token" to "wrong")), debug))
                        assertTrue(path, BridgeAuth.accepts(cfg, request.copy(headers = mapOf("x-wcai-token" to token)), debug))
                    }
                    assertFalse(path, BridgeAuth.accepts(BridgeConfig(authEnabled = true, token = " "), request.copy(headers = mapOf("x-wcai-token" to " ")), debug))
                }
            }
        }
    }

    @Before
    fun setUp() {
        settings = AppSettings(bridge = BridgeConfig(token = token, authEnabled = true))
        server = LocalHttpServer(authRouter())
        assertTrue(server.start(0))
    }

    @After
    fun tearDown() {
        server.stop()
    }

    private fun get(path: String, tokenHeader: String?): String {
        val head = "GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
            (tokenHeader?.let { "X-WCAI-Token: " + it + "\r\n" } ?: "") + "\r\n"
        Socket("127.0.0.1", server.boundPort).use { socket ->
            socket.getOutputStream().write(head.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
            return readAll(socket.getInputStream())
        }
    }

    private fun readAll(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun status(response: String): String = response.substringBefore("\r\n")

    @Test
    fun correctTokenReturns200() {
        val response = get("/v1/ping", token)
        assertEquals("HTTP/1.1 200 OK", status(response))
        assertTrue(response.contains("\"ok\":true"))
    }

    @Test
    fun wrongTokenReturns401() {
        assertEquals("HTTP/1.1 401 Unauthorized", status(get("/v1/ping", token.dropLast(1) + "x")))
    }

    @Test
    fun missingOrEmptyTokenReturns401() {
        assertEquals("缺少 token 必须 401", "HTTP/1.1 401 Unauthorized", status(get("/v1/ping", null)))
        assertEquals("空 token 必须 401", "HTTP/1.1 401 Unauthorized", status(get("/v1/ping", "")))
    }

    @Test
    fun tokenComparisonIsCaseAndLengthSensitive() {
        assertFalse(BridgeAuth.tokenEquals(token.uppercase(), token))
        assertFalse(BridgeAuth.tokenEquals(token + "x", token))
        assertFalse("空 token 永不匹配", BridgeAuth.tokenEquals("", ""))
        assertTrue(BridgeAuth.tokenEquals(token, token))
    }

    @Test
    fun authDisabledStillRequiresTokenOnAllRoutes() {
        settings = settings.copy(bridge = settings.bridge.copy(authEnabled = false))
        assertEquals("即使 authEnabled=false 仍强制鉴权", "HTTP/1.1 401 Unauthorized", status(get("/v1/ping", null)))
        assertEquals("HTTP/1.1 200 OK", status(get("/v1/ping", token)))
    }

    @Test
    fun blankConfiguredTokenStillRejectsUnauthenticatedRequests() {
        settings = settings.copy(bridge = settings.bridge.copy(token = ""))
        assertEquals("未配置有效 token 时拒绝一切请求", "HTTP/1.1 401 Unauthorized", status(get("/v1/ping", null)))
        assertEquals("HTTP/1.1 401 Unauthorized", status(get("/v1/ping", "")))
    }

    // ---------- P2-6：删除 allowRemote 死字段后 JSON 兼容 ----------

    @Test
    fun bridgeConfigJsonNoLongerContainsAllowRemote() {
        val json = BridgeConfig(token = token).toJson()
        assertFalse("死字段 allowRemote 不应再输出", json.has("allowRemote"))
        assertTrue(json.has("port"))
        assertTrue(json.has("authEnabled"))
    }

    @Test
    fun legacySettingsWithAllowRemoteStillParse() {
        val legacy = JSONObject("{\"port\":18765,\"token\":\"" + token + "\",\"authEnabled\":true,\"allowRemote\":true}")
        val cfg = BridgeConfig.fromJson(legacy)
        assertEquals(18765, cfg.port)
        assertEquals(token, cfg.token)
        assertTrue("旧 settings 的多余键自然忽略，无需迁移", cfg.authEnabled)
        assertEquals(
            "整体设置解析也不受影响",
            token,
            AppSettings.fromJsonString("{\"bridge\":{\"token\":\"" + token + "\",\"allowRemote\":true}}").bridge.token,
        )
    }
}
