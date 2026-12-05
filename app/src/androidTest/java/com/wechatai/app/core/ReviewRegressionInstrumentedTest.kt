package com.wechatai.app.core

import android.content.ComponentName
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wechatai.app.AppContainer
import com.wechatai.app.BridgeController
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.config.PluginTriggerConfig
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.service.WakeReceiver
import com.wechatai.app.service.WakeService
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 使用测试 APK 的数据库和配置。所有模型响应均在内存生成。 */
@RunWith(AndroidJUnit4::class)
class ReviewRegressionInstrumentedTest {
    private lateinit var container: AppContainer
    private lateinit var controller: BridgeController
    private lateinit var fixtures: FixtureContext
    private val token = "review-fixture-token"
    private var responder: (String) -> String = { """{"type":"reply","text":"收到"}""" }
    private val calls = AtomicInteger()

    @Before
    fun setUp() {
        fixtures = FixtureContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val transport = object : LlmTransport {
            override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
                calls.incrementAndGet()
                val message = JSONObject().put("content", responder(body))
                return HttpResponse(200, JSONObject()
                    .put("choices", JSONArray().put(JSONObject().put("message", message))).toString())
            }

            override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse =
                error("本测试未配置搜索或目录查找")
        }
        container = AppContainer(fixtures, transport)
        container.settings.save(AppSettings(
            provider = ProviderConfig(baseUrl = "https://fixture.invalid/v1", apiKey = "synthetic", model = "test"),
            bridge = BridgeConfig(token = token),
            triggers = PluginTriggerConfig(rateLimitPerMin = 1),
            paused = false,
        ))
        controller = BridgeController(container)
    }

    @After
    fun tearDown() {
        if (::container.isInitialized) {
            container.scope.cancel()
            container.db.close()
        }
        if (::fixtures.isInitialized) fixtures.cleanUp()
    }

    private class FixtureContext(base: android.content.Context) : ContextWrapper(base) {
        private val prefix = "review_" + java.util.UUID.randomUUID() + "_"
        private val fixtureCache = java.io.File(base.cacheDir, prefix).apply { check(mkdir()) }

        override fun getCacheDir() = fixtureCache
        override fun getSharedPreferences(name: String, mode: Int) = baseContext.getSharedPreferences(prefix + name, mode)
        override fun getDatabasePath(name: String) = baseContext.getDatabasePath(prefix + name)
        override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?) =
            baseContext.openOrCreateDatabase(prefix + name, mode, factory)
        override fun openOrCreateDatabase(
            name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, handler: DatabaseErrorHandler?,
        ) = baseContext.openOrCreateDatabase(prefix + name, mode, factory, handler)

        fun cleanUp() {
            baseContext.deleteSharedPreferences(prefix + "wechatai_settings")
            baseContext.deleteDatabase(prefix + "wechatai.db")
            fixtureCache.deleteRecursively()
        }
    }

    private fun imageEvent(talker: String, id: String): JSONObject {
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        return JSONObject().put("event_id", id).put("message", JSONObject()
            .put("talker", talker).put("sender", talker.trim()).put("text", "[图片]")
            .put("msg_type", "image").put("image_b64", Base64.getEncoder().encodeToString(bytes)))
    }

    @Test
    fun pausedAndMutedEventsDoNotResolveMediaOrSpendRateQuota() {
        val talker = "wxid_review"
        container.settings.update { it.copy(paused = true) }
        assertEquals("paused", controller.handlePluginEvent(imageEvent("  $talker  ", "paused")).getString("reason"))
        container.settings.update { it.copy(paused = false) }
        container.db.setMeta("mute_" + talker, "1")
        assertEquals("contact_muted", controller.handlePluginEvent(imageEvent("  $talker  ", "muted")).getString("reason"))
        assertNull(container.lastMedia(talker))
        assertEquals(0, calls.get())
        assertTrue(container.db.recentMessages(talker, 5).isEmpty())
        container.db.deleteMeta("mute_" + talker)
        assertEquals("reply", controller.handlePluginEvent(imageEvent(talker, "allowed")).getString("action"))
    }

    @Test
    fun parallelDuplicateOnlyCallsModelAndWritesOneIncomingMessage() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        responder = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"type":"reply","text":"收到"}"""
        }
        val work = Executors.newFixedThreadPool(2)
        try {
            val first = work.submit<JSONObject> { controller.handlePluginEvent(imageEvent("  wxid_same ", "same")) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            val duplicate = work.submit<JSONObject> { controller.handlePluginEvent(imageEvent("wxid_same", "same")) }
            release.countDown()
            assertEquals("reply", first.get(5, TimeUnit.SECONDS).getString("action"))
            assertEquals("duplicate", duplicate.get(5, TimeUnit.SECONDS).getString("reason"))
            assertEquals(1, calls.get())
            assertEquals(1, container.db.recentMessages("wxid_same", 10).count { !it.isSelf })
        } finally {
            release.countDown()
            work.shutdownNow()
        }
    }

    @Test
    fun clearingContactDuringConsolidationDiscardsItsResults() {
        val talker = "wxid_clear"
        container.settings.update { it.copy(tools = ToolPermissions().withMode("memory_save", ToolPermissions.MODE_AUTO)) }
        container.db.appendMessages(listOf(StoredMessage(
            talker = talker, sender = talker, senderName = "仿真联系人", isSelf = false,
            text = "合成测试消息", createTime = System.currentTimeMillis(),
        )))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        responder = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"summary":"临时摘要"}"""
        }
        val work = Executors.newSingleThreadExecutor()
        try {
            val result = work.submit<com.wechatai.app.core.agent.ConsolidationReport> { container.consolidateNow(talker, "测试") }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            container.clearContactData(talker)
            release.countDown()
            assertEquals(listOf("work_canceled"), result.get(5, TimeUnit.SECONDS).errors)
            assertNull(container.db.getSummary(talker))
            assertTrue(container.db.memoriesFor(talker, 10).isEmpty())
            assertTrue(container.db.recentMessages(talker, 10).isEmpty())
            assertNull(container.db.meta(KvRetention.LAST_CONSOLIDATED_PREFIX + talker))
        } finally {
            release.countDown()
            work.shutdownNow()
        }
    }

    @Test
    fun nativeSqlitePruneAndTrimReturnExactDeleteCounts() {
        container.db.setMeta("seen_event_old", "9")
        container.db.setMeta("seen_event_new", "100")
        container.db.setMeta("seenXevent_old", "9")
        assertEquals(1, container.db.pruneSeenEvents(20))
        assertEquals(0, container.db.pruneSeenEvents(20))
        assertEquals("9", container.db.meta("seenXevent_old"))
        container.db.setMeta("vision_desc_old", "old")
        container.db.setMeta("vision_desc_new", "new")
        assertEquals(1, container.db.trimVisionDescs(1))
        assertEquals("new", container.db.meta("vision_desc_new"))
        assertNull(container.db.meta("vision_desc_old"))
    }

    @Test
    fun destructiveDebugEndpointsRequireAuthAndWakeServiceIsPrivate() {
        container.settings.update { it.copy(bridge = it.bridge.copy(authEnabled = false)) }
        for (path in listOf("/v1/debug/settings", "/v1/debug/reset")) {
            val response = controller.handle(HttpRequest("POST", path, "", emptyMap(), "{}", "127.0.0.1"))
            assertEquals(401, response.code)
        }
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val service = target.packageManager.getServiceInfo(ComponentName(target, WakeService::class.java), 0)
        val receiver = target.packageManager.getReceiverInfo(ComponentName(target, WakeReceiver::class.java), 0)
        assertFalse(service.exported)
        assertTrue(receiver.exported)
    }
}
