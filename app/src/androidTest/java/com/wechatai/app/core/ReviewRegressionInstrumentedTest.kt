package com.wechatai.app.core

import android.content.ComponentName
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wechatai.app.AppContainer
import com.wechatai.app.BridgeController
import com.wechatai.app.core.agent.Consolidator
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.HttpResponseData
import com.wechatai.app.core.bridge.LocalHttpServer
import com.wechatai.app.core.bridge.PluginStatus
import com.wechatai.app.data.DbSchema
import com.wechatai.app.data.WeChatAiDb
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.config.PluginTriggerConfig
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.config.ToolPermissions
import com.wechatai.app.core.config.VisionConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.media.VisionDescResult
import com.wechatai.app.core.memory.KvRetention
import com.wechatai.app.core.memory.MemoryPolicy
import com.wechatai.app.core.model.mergeContacts
import com.wechatai.app.core.model.sortContacts
import com.wechatai.app.ui.ContactRow
import com.wechatai.app.ui.MainActivity
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.MemoryItem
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
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(12)
        return JSONObject().put("event_id", id).put("message", JSONObject()
            .put("talker", talker).put("sender", talker.trim()).put("text", "[图片]")
            .put("msg_type", "image").put("image_b64", Base64.getEncoder().encodeToString(bytes)))
    }

    private fun directoryFixture() = List(205) { index ->
        DirectoryContact("wxid_friend_" + index.toString().padStart(3, '0'), "好友 $index", "备注 $index")
    }

    private fun postContacts(
        contacts: List<DirectoryContact>,
        offset: Int,
        total: Int,
        generation: Long? = null,
    ): HttpResponseData {
        val rows = JSONArray()
        for (contact in contacts) {
            rows.put(JSONObject()
                .put("wxid", contact.wxid)
                .put("nickname", contact.nickname)
                .put("remark", contact.remark))
        }
        val body = JSONObject()
            .put("protocol", 1)
            .put("login_wxid", "wxid_fixture_owner")
            .put("complete", true)
            .put("offset", offset)
            .put("total", total)
            .put("contacts", rows)
        generation?.let { body.put("sync_generation", it) }
        return controller.handle(HttpRequest(
            "POST", "/v1/contacts", "", mapOf("x-wcai-token" to token), body.toString(), "127.0.0.1",
        ))
    }

    private fun assertContactsAccepted(response: HttpResponseData, accepted: Int, stored: Int): JSONObject {
        assertEquals(response.body, 200, response.code)
        return JSONObject(response.body).also {
            assertTrue(it.getBoolean("ok"))
            assertEquals(accepted, it.getInt("accepted"))
            assertEquals(stored, it.getInt("total_stored"))
        }
    }

    private fun request(path: String, body: String? = null, auth: String = token) = controller.handle(
        HttpRequest(if (body == null) "GET" else "POST", path, "", mapOf("x-wcai-token" to auth), body.orEmpty(), "127.0.0.1"),
    )

    @Test
    fun coldTextEventEstablishesPresenceBeforeAnyHeartbeat() {
        val id = "req-12345678-aaaa-bbbb-cccc-1234567890ab"
        val event = """{"request_id":"$id","event_id":"cold","message":{"talker":"fixture","text":"hello"}}"""
        val response = JSONObject(request("/v1/event", event).body)
        assertEquals("reply", response.getString("action"))
        assertEquals(id, response.getString("request_id"))
        val timing = container.logs().map { it.message }.filter { it.startsWith("reply_timing ") }
        assertTrue(timing.any { it.contains("stage=app_total ") })
        assertTrue(timing.any { it.contains("stage=model_total ") })
        assertTrue(timing.all { it.contains("request_id=$id ") && !it.contains("hello") })
        val activity = container.pluginActivity.value
        assertEquals(PluginStatus.ONLINE, activity.presence(true, android.os.SystemClock.elapsedRealtime()).status)
        assertNull(activity.lastHeartbeatMs)
        assertEquals(0L, JSONObject(request("/v1/ping").body).getJSONObject("stats").getLong("plugin_last_seen_at"))
        assertEquals(0L, JSONObject(request("/v1/debug/state").body).getJSONObject("state").getLong("plugin_last_seen"))
    }

    @Test
    fun rejectedRequestsAndDiagnosticsNeverEstablishPresence() {
        for (path in listOf("/v1/ping", "/v1/plugin/config", "/v1/debug/state", "/v1/debug/logs")) {
            assertEquals(path, 200, request(path).code)
        }
        val event = """{"event_id":"a","message":{"talker":"fixture","text":"hello"}}"""
        assertEquals(401, request("/v1/event", event, "wrong").code)
        assertEquals(401, request("/v1/heartbeat", """{"plugin_version":"1"}""", "wrong").code)
        assertEquals(401, request("/v1/contacts", "{}", "wrong").code)
        assertEquals(400, request("/v1/heartbeat", "{}").code)
        assertEquals(400, request("/v1/contacts", "{}").code)
        assertEquals(400, request("/v1/event", "bad json").code)
        assertFalse(JSONObject(request("/v1/event", "{}").body).getBoolean("ok"))
        assertNull(container.pluginActivity.value.lastCommunicationMs)
        assertEquals(0L, container.stateSnapshot().pluginLastSeenAt)
    }

    @Test
    fun contactsUpdateCommunicationOnlyAfterSuccessfulStore() {
        val friend = DirectoryContact("friend", "昵称")
        assertEquals(409, postContacts(listOf(friend), 1, 2, 999).code)
        assertNull(container.pluginActivity.value.lastCommunicationMs)
        assertContactsAccepted(postContacts(listOf(friend), 0, 1), 1, 1)
        assertTrue(container.pluginActivity.value.lastCommunicationMs != null)
        assertNull(container.pluginActivity.value.lastHeartbeatMs)
        assertEquals(0L, container.stateSnapshot().pluginLastSeenAt)
    }

    @Test
    fun heartbeatFieldsRemainHeartbeatOnlyWhenPausedMessagesArrive() {
        val body = """{"login_wxid":"test","plugin_version":"1.4.7","host_ver":"8"}"""
        assertEquals(200, request("/v1/heartbeat", body).code)
        val seen = container.stateSnapshot().pluginLastSeenAt
        val heartbeat = requireNotNull(container.pluginActivity.value.lastHeartbeatMs)
        assertTrue(seen > 0)
        assertEquals(heartbeat, container.pluginActivity.value.lastCommunicationMs)
        container.settings.update { it.copy(paused = true) }
        val event = """{"event_id":"paused","message":{"talker":"fixture","text":"hello"}}"""
        // 确保两次采样跨过一个毫秒刻度，才能检查通信时间确实前移。
        android.os.SystemClock.sleep(2)
        assertEquals("paused", JSONObject(request("/v1/event", event).body).getString("reason"))
        assertTrue(requireNotNull(container.pluginActivity.value.lastCommunicationMs) > heartbeat)
        assertEquals(seen, container.stateSnapshot().pluginLastSeenAt)
        assertEquals(heartbeat, container.pluginActivity.value.lastHeartbeatMs)
        assertEquals("test", container.stateSnapshot().pluginLoginWxid)
        assertEquals(0, calls.get())
        container.stopBridge()
        assertNull(container.pluginActivity.value.lastCommunicationMs)
    }

    @Test
    fun diagnosticsAndDirectCallsDoNotProlongAnExistingConnection() {
        assertEquals(200, request("/v1/heartbeat", """{"plugin_version":"1.4.7"}""").code)
        val previous = container.pluginActivity.value
        container.settings.update { it.copy(paused = true) }
        controller.handlePluginEvent(imageEvent("fixture", "internal"))
        assertEquals(200, request("/v1/ping").code)
        assertEquals(200, request("/v1/debug/state").code)
        assertEquals(400, request("/v1/heartbeat", "null").code)
        assertEquals(401, request("/v1/heartbeat", """{"plugin_version":"1"}""", "wrong").code)
        assertEquals(409, postContacts(listOf(DirectoryContact("a", "A")), 1, 2, 99).code)
        assertEquals(previous, container.pluginActivity.value)
        assertEquals(container.db.stats().repliesToday, container.db.repliesToday())
    }

    @Test
    fun sqliteHelperUpgradesLegacyVersionsWithoutLosingRows() {
        for (version in 1..3) {
            val isolated = FixtureContext(InstrumentationRegistry.getInstrumentation().targetContext)
            try {
                isolated.openOrCreateDatabase("wechatai.db", 0, null).use { db ->
                    for (sql in DbSchema.CREATE_ALL) {
                        if (version < 3 && sql == DbSchema.CONTACTS) continue
                        if (sql.startsWith("CREATE TABLE attitudes")) {
                            db.execSQL(DbSchema.ATTITUDES_V3)
                            continue
                        }
                        db.execSQL(if (version == 1 && sql == DbSchema.MESSAGES_V2) DbSchema.MESSAGES_V1 else sql)
                    }
                    db.execSQL("INSERT INTO messages(talker,text) VALUES ('fixture','kept')")
                    if (version >= 2) db.execSQL("UPDATE messages SET msg_type='image', media_path='fixture.jpg'")
                    db.execSQL("INSERT INTO kv(key,value) VALUES ('sentinel','kept')")
                    db.version = version
                }
                WeChatAiDb(isolated).use { helper ->
                    val db = helper.writableDatabase
                    assertEquals(4, db.version)
                    assertEquals("kept", helper.meta("sentinel"))
                    assertTrue(helper.listContacts().isEmpty())
                    db.rawQuery("SELECT text,msg_type,media_path FROM messages", null).use { row ->
                        assertTrue(row.moveToFirst())
                        assertEquals("kept", row.getString(0))
                        assertEquals(if (version == 1) "text" else "image", row.getString(1))
                        assertEquals(if (version == 1) null else "fixture.jpg", row.getString(2))
                    }
                }
            } finally {
                isolated.cleanUp()
            }
        }
    }

    @Test
    fun heartbeatAndEmptySnapshotThroughRealServerRejectStaleFirstBatch() {
        val server = LocalHttpServer(controller)
        assertTrue(server.start(0))
        try {
            fun post(path: String, data: JSONObject, expected: Int, auth: String = token): JSONObject {
                val url = java.net.URL("http://127.0.0.1:${server.boundPort}/v1/$path")
                val conn = url.openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
                try {
                    conn.connectTimeout = 5000
                    conn.readTimeout = 10000
                    conn.doOutput = true
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("X-WCAI-Token", auth)
                    conn.outputStream.use { it.write(data.toString().toByteArray()) }
                    assertEquals(expected, conn.responseCode)
                    val stream = if (expected == 200) conn.inputStream else conn.errorStream
                    return JSONObject(stream.bufferedReader().use { it.readText() })
                } finally {
                    conn.disconnect()
                }
            }
            val beat = JSONObject().put("login_wxid", "owner")
            val initial = post("heartbeat", beat, 200).getLong("contacts_generation")
            val batch = JSONObject().put("protocol", 1).put("login_wxid", "owner")
                .put("offset", 0).put("complete", true).put("total", 1)
                .put("contacts", JSONArray().put(JSONObject().put("wxid", "friend")))
                .put("sync_generation", initial)
            post("contacts", batch, 401, "bad-token")
            assertTrue(container.db.listContacts().isEmpty())
            container.resetAllData()
            assertEquals("stale_generation", post("contacts", batch, 409).getString("error"))
            assertTrue(container.db.listContacts().isEmpty())
            batch.put("sync_generation", post("heartbeat", beat, 200).getLong("contacts_generation"))
            val written = post("contacts", batch, 200)
            assertEquals(1, written.getInt("total_stored"))
            batch.put("sync_generation", written.getLong("generation")).put("contacts", JSONArray()).put("total", 0)
            assertEquals(0, post("contacts", batch, 200).getInt("total_stored"))
            assertTrue(container.db.listContacts().isEmpty())
        } finally {
            server.stop()
        }
    }

    @Test
    fun compareFirstDrawForTwoThousandContacts() {
        val friends = List(2000) { DirectoryContact("id$it", "好友 $it") }
        container.setMemoryState("id0", MemoryPolicy.STATE_OFF)
        val disabled = container.db.memoryDisabledContacts()
        val rows = sortContacts(mergeContacts(emptyList(), friends, disabled))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Warm up composition, then compare identical data and layout. No device-specific time threshold.
            for ((round, legacy) in listOf(false, true, false).withIndex()) {
                val drawn = CountDownLatch(1)
                val lookups = AtomicInteger()
                var start = 0L
                var elapsed = 0L
                scenario.onActivity { host ->
                    start = System.nanoTime()
                    host.setContent {
                        key(round) {
                            LazyColumn(Modifier.drawWithContent {
                                drawContent()
                                if (drawn.count != 0L) {
                                    elapsed = System.nanoTime() - start
                                    drawn.countDown()
                                }
                            }) {
                                items(rows, key = { it.contactId }) { row ->
                                    val item = if (legacy) {
                                        lookups.incrementAndGet()
                                        val raw = container.db.meta(MemoryPolicy.keyFor(row.contactId))
                                        row.copy(memoryDisabled = MemoryPolicy.stateOf(raw) == MemoryPolicy.STATE_OFF)
                                    } else row
                                    ContactRow(item) {}
                                }
                            }
                        }
                    }
                }
                assertTrue(drawn.await(60, TimeUnit.SECONDS))
                if (legacy) assertTrue(lookups.get() > 0) else assertEquals(0, lookups.get())
                android.util.Log.i("DirectoryDraw", "round=$round legacy=$legacy queries=${lookups.get()} ns=$elapsed")
            }
        }
    }

    @Test
    fun directoryBatchesDoNotInvalidateFullEngineState() {
        val friends = directoryFixture()
        val initial = container.state.value
        val generation = assertContactsAccepted(postContacts(friends.take(200), 0, 205), 200, 200)
            .getLong("generation")
        assertTrue(initial === container.state.value)
        assertContactsAccepted(postContacts(friends.drop(200), 200, 205, generation), 5, 205)
        assertTrue(initial === container.state.value)
        assertEquals(2L, container.directorySync.value.revision)
        container.setMemoryState(friends.first().wxid, "off")
        container.setMemoryState(friends.last().wxid, "on")
        assertEquals(setOf(friends.first().wxid), container.db.memoryDisabledContacts())
        assertEquals(205, container.db.contactCount())
        container.setMemoryState(friends.first().wxid, "inherit")
        assertTrue(container.db.memoryDisabledContacts().isEmpty())
    }

    @Test
    fun contactsSnapshotStoresMoreThanTwoHundredFriendsAcrossBatches() {
        val friends = directoryFixture()
        val firstBatch = friends.take(200)
        val generation = assertContactsAccepted(postContacts(firstBatch, 0, friends.size), 200, 200)
            .getLong("generation")
        assertEquals(firstBatch, container.db.listContacts())

        assertContactsAccepted(postContacts(friends.drop(200), 200, friends.size, generation), 5, 205)
        assertEquals(friends, container.db.listContacts())
        assertEquals(205, container.db.stats().contacts)
        assertTrue(container.db.listAttitudes().isEmpty())
    }

    @Test
    fun repeatedContactsSnapshotReplacesDeletedFriendsAndUpsertsRetriedBatches() {
        val original = directoryFixture()
        val initialGeneration = assertContactsAccepted(postContacts(original.take(200), 0, 205), 200, 200)
            .getLong("generation")
        assertContactsAccepted(postContacts(original.drop(200), 200, 205, initialGeneration), 5, 205)

        val updated = original.dropLast(1).toMutableList().apply {
            this[0] = this[0].copy(remark = "更新首批备注")
            this[200] = this[200].copy(nickname = "更新后续批次昵称")
        }
        val generation = assertContactsAccepted(postContacts(updated.take(200), 0, 204), 200, 200)
            .getLong("generation")
        val tail = updated.drop(200)
        repeat(2) {
            assertContactsAccepted(postContacts(tail, 200, 204, generation), 4, 204)
            assertEquals(updated, container.db.listContacts())
        }
    }

    @Test
    fun clearingAllContactsRejectsInFlightBatchAndAllowsFreshSnapshot() {
        val friends = directoryFixture()
        val firstBatch = friends.take(200)
        val oldGeneration = assertContactsAccepted(postContacts(firstBatch, 0, 205), 200, 200)
            .getLong("generation")

        container.resetAllData()
        val tail = friends.drop(200)
        val stale = postContacts(tail, 200, 205, oldGeneration)
        assertEquals(stale.body, 409, stale.code)
        assertEquals("stale_generation", JSONObject(stale.body).getString("error"))
        assertTrue(container.db.listContacts().isEmpty())

        val generation = assertContactsAccepted(postContacts(firstBatch, 0, 205), 200, 200)
            .getLong("generation")
        assertTrue(generation != oldGeneration)
        assertContactsAccepted(postContacts(tail, 200, 205, generation), 5, 205)
        assertEquals(friends, container.db.listContacts())
    }

    @Test
    fun clearingOneContactRejectsInFlightBatchAndKeepsOtherFriends() {
        val friends = directoryFixture()
        val firstBatch = friends.take(200)
        val generation = assertContactsAccepted(postContacts(firstBatch, 0, 205), 200, 200)
            .getLong("generation")

        container.clearContactData(friends.first().wxid)
        val stale = postContacts(friends.drop(200), 200, 205, generation)
        assertEquals(stale.body, 409, stale.code)
        assertEquals("stale_generation", JSONObject(stale.body).getString("error"))
        assertEquals(firstBatch.drop(1), container.db.listContacts())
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
    fun clearingMediaRemovesOnlyOwnedFilesAndDescriptionsUntilFullReset() {
        val a = "wxid_media"
        val b = "wxid_media_other"
        val provider = container.settings.current().provider
        container.settings.update { it.copy(vision = VisionConfig(provider = provider).withMergedSwitch(true)) }
        responder = { body -> if (body.contains("image_url")) "一只小猫" else """{"type":"reply","text":"收到"}""" }
        assertEquals("reply", controller.handlePluginEvent(imageEvent(a, "media-a")).getString("action"))
        assertEquals("reply", controller.handlePluginEvent(imageEvent(b, "media-b")).getString("action"))
        val pathA = requireNotNull(container.lastMedia(a)).path
        val pathB = requireNotNull(container.lastMedia(b)).path
        assertTrue(pathA != pathB)
        val fileA = requireNotNull(container.mediaCache.readableFile(pathA))
        val key = requireNotNull(container.mediaCache.contentKey(fileA))
        val legacy = requireNotNull(container.mediaCache.storeBytes(fileA.readBytes()))
        val uniqueA = requireNotNull(container.mediaCache.storeBytes(fileA.readBytes() + 1.toByte(), owner = a))
        container.visionCache.put(key, provider, VisionDescResult("旧描述"), at = 1L)
        assertEquals(3, calls.get())
        assertEquals(1L, container.stateSnapshot().visionApiCalls)
        assertEquals(1L, container.stateSnapshot().visionCacheHits)
        assertEquals("一只小猫", container.visionCache.get(key, provider, owner = b)?.desc)

        container.clearContactData(a)
        assertNull(container.lastMedia(a))
        assertTrue(container.db.recentMessages(a, 10).isEmpty())
        assertNull(container.mediaCache.readableFile(pathA))
        assertNull(container.mediaCache.readableFile(uniqueA.path))
        assertNull(container.visionCache.get(key, provider, owner = a))
        assertEquals(pathB, container.lastMedia(b)?.path)
        assertTrue(container.db.recentMessages(b, 10).any { it.mediaPath == pathB })
        assertTrue(container.mediaCache.readableFile(pathB) != null)
        assertEquals("一只小猫", container.visionCache.get(key, provider, owner = b)?.desc)
        assertTrue(container.mediaCache.readableFile(legacy.path) != null)
        assertEquals("旧描述", container.visionCache.get(key, provider)?.desc)

        container.resetAllData()
        assertEquals(0, container.db.stats().messages)
        assertNull(container.lastMedia(b))
        assertNull(container.mediaCache.readableFile(pathB))
        assertNull(container.mediaCache.readableFile(legacy.path))
        assertNull(container.visionCache.get(key, provider, owner = b))
        assertNull(container.visionCache.get(key, provider))
    }

    @Test
    fun parallelDuplicateOnlyCallsModelAndWritesOneIncomingMessage() {
        // Only TCG runs opt in to a longer precondition. Keep the default and all
        // concurrency deadlines unchanged, including the blocked model's deadline.
        val software = InstrumentationRegistry.getArguments().getString("wcaiSoftwareEmulator") == "true"
        val startupSeconds = if (software) 30L else 5L
        val duplicateStarted = CountDownLatch(1)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        responder = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"type":"reply","text":"收到"}"""
        }
        val work = Executors.newFixedThreadPool(2)
        try {
            val begin = System.nanoTime()
            val first = work.submit<JSONObject> { controller.handlePluginEvent(imageEvent("  wxid_same ", "same")) }
            if (!started.await(startupSeconds, TimeUnit.SECONDS)) {
                error(if (first.isDone) "Unexpected first response: ${first.get()}" else "First request did not reach model")
            }
            val ready = System.nanoTime() - begin
            val duplicate = work.submit<JSONObject> {
                val event = imageEvent("wxid_same", "same")
                duplicateStarted.countDown()
                controller.handlePluginEvent(event)
            }
            assertTrue(duplicateStarted.await(5, TimeUnit.SECONDS))
            assertFalse(first.isDone)
            release.countDown()
            android.util.Log.i("DuplicateFixture", "software=$software first_model_ns=$ready")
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
    fun sharedMemoriesSqliteFiltersNullContactOrdersAndLimits() {
        val db = container.db
        val sharedOlder = db.insertMemory(MemoryItem(contactId = null, text = "shared older", createdAt = 200L))
        val privateANewest = db.insertMemory(MemoryItem(contactId = "wxid_fixture_a", text = "private A newest", createdAt = 700L))
        val sharedNewest = db.insertMemory(MemoryItem(contactId = null, text = "shared newest", createdAt = 600L))
        val sharedOldest = db.insertMemory(MemoryItem(contactId = null, text = "shared oldest", createdAt = 100L))
        val privateB = db.insertMemory(MemoryItem(contactId = "wxid_fixture_b", text = "private B", createdAt = 500L))
        val privateAOlder = db.insertMemory(MemoryItem(contactId = "wxid_fixture_a", text = "private A older", createdAt = 300L))
        val sharedNewer = db.insertMemory(MemoryItem(contactId = null, text = "shared newer", createdAt = 400L))

        val expectedSharedIds = listOf(sharedNewest, sharedNewer, sharedOlder, sharedOldest)
        for (limit in listOf(0, 1, 2, expectedSharedIds.size, 10)) {
            val shared = db.sharedMemories(limit)
            assertTrue("limit=$limit", shared.all { it.contactId == null })
            assertEquals("limit=$limit", expectedSharedIds.take(limit), shared.map { it.id })
        }

        assertEquals(listOf(privateANewest, sharedNewest), db.memoriesFor(null, 2).map { it.id })
        assertEquals(
            listOf(privateANewest, sharedNewest, privateB, sharedNewer, privateAOlder, sharedOlder, sharedOldest),
            db.memoriesFor(null, 10).map { it.id },
        )
    }

    @Test
    fun debugRequestsWithoutValidAuthReturnNoPrivateDataAndHaveNoSideEffects() {
        val talker = "wxid_debug_fixture"
        val marker = "private-debug-fixture"
        val image = java.io.File(fixtures.cacheDir, "debug.jpg").apply {
            writeBytes(byteArrayOf(-1, -40, -1, -32))
        }
        container.settings.update {
            it.copy(
                bridge = it.bridge.copy(authEnabled = false),
                tools = it.tools.withMode("memory_save", ToolPermissions.MODE_AUTO),
                vision = VisionConfig(enabled = true, consent = true, provider = it.provider),
            )
        }
        container.db.appendMessages(listOf(StoredMessage(
            talker = talker, sender = talker, senderName = "测试", isSelf = false, text = marker,
            createTime = System.currentTimeMillis(), msgType = "image", mediaPath = image.path,
        )))
        container.db.insertMemory(MemoryItem(contactId = talker, text = marker))
        container.db.setMeta(Consolidator.KEY_TURNS, "3")
        container.log("INFO", marker)
        val settingsBefore = container.settings.current()
        val statsBefore = container.db.stats()
        val personaBefore = container.db.getPersona()
        val routes = listOf(
            Triple("GET", "state", ""),
            Triple("GET", "logs", ""),
            Triple("GET", "media/history", ""),
            Triple("POST", "settings", settingsBefore.copy(paused = true).toJson().toString()),
            Triple("POST", "reset", "{}"),
            Triple("POST", "consolidate", """{"talker":"$talker"}"""),
            Triple("POST", "reflect", "{}"),
            Triple("POST", "media/reanalyze", """{"talker":"$talker","force":true}"""),
        )
        for ((method, route, body) in routes) {
            val request = HttpRequest(method, "/v1/debug/$route", "", emptyMap(), body, "127.0.0.1")
            for (headers in listOf(emptyMap(), mapOf("x-wcai-token" to "wrong"))) {
                val rejected = request.copy(headers = headers)
                assertEquals(route, 401, controller.preflight(rejected)?.code)
                val response = controller.handle(rejected)
                assertEquals(route, 401, response.code)
                assertFalse(route, response.body.contains(marker))
            }
        }
        assertEquals(0, calls.get())
        assertEquals(settingsBefore, container.settings.current())
        assertEquals(statsBefore, container.db.stats())
        assertEquals(personaBefore, container.db.getPersona())
        assertEquals("3", container.db.meta(Consolidator.KEY_TURNS))
        assertNull(container.db.getSummary(talker))
        for (route in listOf("state", "logs", "media/history")) {
            val allowed = controller.handle(HttpRequest(
                "GET", "/v1/debug/$route", "", mapOf("x-wcai-token" to token), "", "127.0.0.1",
            ))
            assertEquals(route, 200, allowed.code)
            assertTrue(route, allowed.body.contains(marker))
            assertFalse(route, allowed.body.contains(token))
        }
    }

    @Test
    fun personaResetKeepsRelationshipsAndDiscardsPendingReflection() {
        val db = container.db
        val traits = com.wechatai.app.core.model.TraitVector.DEFAULT
        container.changePersona("原提示词", traits)
        db.addEvolution(com.wechatai.app.core.model.EvolutionRecord(target = "persona"))
        db.addEvolution(com.wechatai.app.core.model.EvolutionRecord(target = "attitude:friend"))
        db.setMeta(Consolidator.KEY_TURNS, "3")
        db.setMeta(Consolidator.KEY_LAST_REFLECTION, "123")
        responder = {
            container.changePersona("", null)
            """{"traits_delta":{"warmth":0.04}}"""
        }
        assertFalse(container.reflectNow())
        assertFalse(container.reflectNow())
        assertTrue(db.getPersona().editing)
        assertEquals("原提示词", db.getPersona().initialPrompt)
        assertEquals("0", db.meta(Consolidator.KEY_TURNS))
        assertNull(db.meta(Consolidator.KEY_LAST_REFLECTION))
        assertTrue(db.listEvolutions("persona", 10).isEmpty())
        assertEquals(1, db.listEvolutions("attitude:friend", 10).size)
        container.changePersona("", traits)
        assertTrue(db.getPersona().locked(""))
    }

    @Test
    fun clearingContactDuringReflectionDiscardsItsResult() {
        container.changePersona("测试", com.wechatai.app.core.model.TraitVector.DEFAULT)
        val talker = "wxid_clear_reflection"
        val marker = "private-reflection-fixture"
        container.db.insertMemory(MemoryItem(contactId = talker, text = marker))
        container.db.insertMemory(MemoryItem(text = "shared-reflection-fixture"))
        container.db.setMeta(Consolidator.KEY_TURNS, "3")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        responder = { body ->
            assertFalse(body.contains(marker))
            assertTrue(body.contains("shared-reflection-fixture"))
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            """{"traits_delta":{"warmth":0.04}}"""
        }
        val work = Executors.newSingleThreadExecutor()
        try {
            val before = container.db.getPersona()
            val result = work.submit<Boolean> { container.reflectNow() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            container.clearContactData(talker)
            release.countDown()
            assertFalse(result.get(5, TimeUnit.SECONDS))
            assertEquals(before, container.db.getPersona())
            assertTrue(container.db.listEvolutions("persona", 10).isEmpty())
            assertEquals("3", container.db.meta(Consolidator.KEY_TURNS))
            assertTrue(container.db.memoriesFor(talker, 10).isEmpty())
            assertEquals(listOf("shared-reflection-fixture"), container.db.sharedMemories(10).map { it.text })
        } finally {
            release.countDown()
            work.shutdownNow()
        }
    }

    @Test
    fun wakeServiceIsPrivate() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val service = target.packageManager.getServiceInfo(ComponentName(target, WakeService::class.java), 0)
        val receiver = target.packageManager.getReceiverInfo(ComponentName(target, WakeReceiver::class.java), 0)
        assertFalse(service.exported)
        assertTrue(receiver.exported)
    }
}
