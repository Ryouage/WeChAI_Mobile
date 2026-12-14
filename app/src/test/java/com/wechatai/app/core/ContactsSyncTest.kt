package com.wechatai.app.core

import com.wechatai.app.BridgeController
import com.wechatai.app.ContactsSync
import com.wechatai.app.ContactsSyncState
import com.wechatai.app.core.bridge.BridgeAuth
import com.wechatai.app.core.bridge.ContactsSyncRoute
import com.wechatai.app.core.bridge.HttpRequest
import com.wechatai.app.core.bridge.RateLimiter
import com.wechatai.app.core.config.BridgeConfig
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ContactsBatch
import com.wechatai.app.core.model.DirectoryContact
import com.wechatai.app.core.model.mergeContacts
import com.wechatai.app.core.persona.PersonaEngine
import com.wechatai.app.data.ContactsSql
import com.wechatai.app.data.DbSchema
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager

class ContactsSyncTest {
    private val store = InMemoryAgentStore()
    private val auth = BridgeConfig(authEnabled = true, token = "test-token")
    private var allowed = true
    private var sync = ContactsSyncState()
    private val contactsSync = ContactsSync(store, store::clearAll, { sync = it }, clock = { 123L })
    private val route = ContactsSyncRoute(
        authorize = { BridgeAuth.preflight(auth, it, debugBuild = false) },
        allowBatch = { allowed },
        storeBatch = contactsSync::storeBatch,
    )
    private val rateLimiter = RateLimiter()
    private val bridge = BridgeController(
        appContainer = { error("The contacts route should only need its injected services") },
        bridgeConfig = { auth },
        allowContactsBatch = { rateLimiter.allow(ContactsSyncRoute.PATH, ContactsSyncRoute.BATCHES_PER_MINUTE, 123L) },
        storeContactsBatch = contactsSync::storeBatch,
    )

    @Test
    fun upsertInsertsAndUpdatesWithoutCreatingInteractionData() {
        assertEquals(1, store.upsertContacts(batch(DirectoryContact("a", "昵称")), 1))
        assertEquals(2, store.upsertContacts(batch(DirectoryContact("a", remark = "备注"), DirectoryContact("b")), 2))
        assertEquals(listOf(DirectoryContact("a", remark = "备注"), DirectoryContact("b")), store.listContacts())
        assertTrue(store.listAttitudes().isEmpty())
        assertEquals(0, store.stats().messages)
        assertEquals(0, store.stats().memories)
    }

    @Test
    fun completeFirstBatchReplacesSnapshotAndLaterBatchesAppend() {
        store.upsertContacts(batch(DirectoryContact("stale")), 1)
        assertEquals(1, store.upsertContacts(batch(DirectoryContact("first"), complete = true), 2))
        assertEquals(2, store.upsertContacts(batch(DirectoryContact("second"), complete = true, offset = 200), 3))
        assertEquals(listOf("first", "second"), store.listContacts().map { it.wxid })
        assertEquals(0, store.upsertContacts(batch(complete = true), 4))
    }

    @Test
    fun ownerSwitchPurgesOldRowsEvenForAnIncrementalBatch() {
        store.upsertContacts(batch(DirectoryContact("old"), DirectoryContact("shared", "旧昵称")), 1)
        val new = DirectoryContact("shared", "新昵称")
        assertEquals(1, store.upsertContacts(batch(new, owner = "second-owner", offset = 200), 2))
        assertEquals(listOf(new), store.listContacts())
        assertTrue(store.listAttitudes().isEmpty())
    }

    @Test
    fun mergedContactsPreserveInteractionNamesAndFillMissingNames() {
        val profiles = listOf("both" to "互动名字", "placeholder" to "placeholder", "blank" to " ", "profile" to "")
        for ((id, name) in profiles) store.saveAttitude(PersonaEngine.initialAttitude(id, name, 1).copy(displayName = name))
        store.upsertContacts(batch(
            DirectoryContact("both", "旧昵称", "旧备注"),
            DirectoryContact("placeholder", "昵称", "补充备注"),
            DirectoryContact("blank", "补充昵称"),
            DirectoryContact("remark", "备用", "通讯录备注"),
            DirectoryContact("nickname", "通讯录昵称", " "),
            DirectoryContact("nameless"),
        ), 1)
        val merged = mergeContacts(store.listAttitudes(), store.listContacts())
        assertEquals(
            listOf("互动名字", "补充备注", "补充昵称", "profile", "nameless", "通讯录昵称", "通讯录备注"),
            merged.map { it.displayName },
        )
        assertEquals(listOf(false, false, false, false, true, true, true), merged.map { it.fromDirectory })
        assertEquals(merged.size, store.stats().contacts)
        assertEquals("placeholder", store.getAttitude("placeholder")?.displayName)
    }

    @Test
    fun contactAndFullClearDeleteDirectoryRows() {
        store.upsertContacts(batch(DirectoryContact("a"), DirectoryContact("a_more")), 1)
        store.saveAttitude(PersonaEngine.initialAttitude("a", "互动档案", 1))
        store.clearContactData("a")
        assertTrue(store.listAttitudes().isEmpty())
        assertEquals(listOf("a_more"), store.listContacts().map { it.wxid })
        store.clearAll()
        assertTrue(store.listContacts().isEmpty())
        assertEquals(0, store.stats().contacts)
    }

    @Test
    fun sqliteUsesSnapshotAndOwnerPredicatesAndCountsTheUnion() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st -> DbSchema.CREATE_ALL.forEach { st.execute(it) } }
            fun contacts(): List<List<String>> = db.createStatement().use { st ->
                st.executeQuery("SELECT wxid, nickname, remark, synced_at, owner_wxid FROM contacts ORDER BY wxid").use { rs ->
                    buildList { while (rs.next()) add((1..5).map { rs.getString(it) }) }
                }
            }
            assertEquals(1, applySqlBatch(db, batch(DirectoryContact("stale")), 1))
            assertEquals(1, applySqlBatch(db, batch(DirectoryContact("profile", "昵称"), complete = true), 2))
            val next = batch(DirectoryContact("profile", remark = "更新"), DirectoryContact("profile_more"), complete = true, offset = 1)
            assertEquals(2, applySqlBatch(db, next, 3))
            assertEquals(listOf(
                listOf("profile", "", "更新", "3", "owner"),
                listOf("profile_more", "", "", "3", "owner"),
            ), contacts())
            db.createStatement().use { st ->
                st.execute("INSERT INTO attitudes(contact_id) VALUES ('profile'), ('attitude_only')")
                st.executeQuery(DbSchema.COUNT_CONTACT_UNION).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(3, rs.getInt(1))
                }
            }
            db.prepareStatement(DbSchema.DELETE_DIRECTORY_CONTACT).use {
                it.setString(1, "profile")
                assertEquals(1, it.executeUpdate())
            }
            assertEquals(listOf("profile_more"), contacts().map { it.first() })
            assertEquals(1, applySqlBatch(db, batch(DirectoryContact("other"), owner = "new", offset = 1), 4))
            assertEquals(listOf(listOf("other", "", "", "4", "new")), contacts())
        }
    }

    @Test
    fun sqliteClearAllTableListDeletesContacts() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st -> DbSchema.CREATE_ALL.forEach { st.execute(it) } }
            assertEquals(1, applySqlBatch(db, batch(DirectoryContact("fixture")), 1))
            db.createStatement().use { st -> DbSchema.CLEAR_ALL_TABLES.forEach { st.executeUpdate("DELETE FROM $it") } }
            assertEquals(0, sqlCount(db, DbSchema.COUNT_DIRECTORY_CONTACTS))
        }
    }

    @Test
    fun bridgeDispatchesContactsAndReportsActualStoredCount() {
        store.upsertContacts(batch(DirectoryContact("old")), 1)
        val first = bridge.handle(request(body(JSONObject().put("wxid", "first")).put("total", 2).toString()))
        assertEquals(200, first.code)
        val generation = JSONObject(first.body).getLong("generation")
        assertEquals(contactsSync.generation, generation)
        val next = bridge.handle(request(laterBody("second", generation).toString()))
        assertEquals(200, next.code)
        with(JSONObject(next.body)) {
            assertTrue(getBoolean("ok"))
            assertEquals(1, getInt("accepted"))
            assertEquals(2, getInt("total_stored"))
        }
        assertEquals(listOf("first", "second"), store.listContacts().map { it.wxid })
    }

    @Test
    fun bridgeRejectsInvalidTokenBeforeHandlingMalformedContactsBody() {
        val req = request(body = "invalid", token = "wrong")
        assertEquals(401, bridge.preflight(req)?.code)
        val reply = bridge.handle(req)
        assertEquals(401, reply.code)
        assertEquals("unauthorized", JSONObject(reply.body).getString("code"))
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun bridgeRejectsWrongContactsProtocolAndOversizeBatch() {
        val rows = Array(201) { JSONObject().put("wxid", "friend-$it") }
        assertEquals(400, bridge.handle(request(body().put("protocol", 2).toString())).code)
        assertEquals(400, bridge.handle(request(body(*rows).toString())).code)
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun bridgeRateLimitsContactsWithoutWritingRejectedBatch() {
        val req = request(body().toString())
        repeat(ContactsSyncRoute.BATCHES_PER_MINUTE) { assertEquals(200, bridge.handle(req).code) }
        val reply = bridge.handle(request(body(JSONObject().put("wxid", "rate-limited")).toString()))
        assertEquals(429, reply.code)
        assertEquals("rate_limited", JSONObject(reply.body).getString("code"))
        assertEquals(listOf("a"), store.listContacts().map { it.wxid })
    }

    @Test
    fun previousOwnerCannotReplaceNewSnapshotEvenWithoutGeneration() {
        val previous = startSnapshot("old")
        val next = body(JSONObject().put("wxid", "keep")).put("login_wxid", "B")
            .put("sync_generation", previous)
        assertEquals(200, bridge.handle(request(next.toString())).code)
        assertStaleGeneration(previous)
        val legacy = laterBody("late", previous).apply { remove("sync_generation") }
        assertEquals(409, bridge.handle(request(legacy.toString())).code)
        assertStaleGeneration(contactsSync.generation)
        assertEquals(listOf("keep"), store.listContacts().map { it.wxid })
    }

    @Test
    fun staleFirstBatchCannotUndoEitherClearOrReplaceNewerSnapshot() {
        for (all in listOf(false, true)) {
            val before = startSnapshot("remove")
            val pending = body(JSONObject().put("wxid", "remove")).put("sync_generation", before)
            if (all) contactsSync.clearAll() else contactsSync.clearContactData("remove")
            assertEquals(409, bridge.handle(request(pending.toString())).code)
            assertTrue(store.listContacts().isEmpty())
            pending.put("sync_generation", contactsSync.generation)
            assertEquals(200, bridge.handle(request(pending.toString())).code)
            assertEquals(409, bridge.handle(request(pending.toString())).code)
        }
    }

    @Test
    fun restartedProcessRejectsOldSnapshotAndOrphanTail() {
        val before = startSnapshot("keep")
        val restarted = ContactsSync(store, store::clearAll, {})
        val late = batch(DirectoryContact("late"), complete = true)
        assertEquals(null, restarted.storeBatch(late.copy(syncGeneration = before)))
        assertEquals(null, restarted.storeBatch(late.copy(offset = 1)))
        assertEquals(listOf("keep"), store.listContacts().map { it.wxid })
    }

    @Test
    fun bulkPolicyQueryMatchesTwoThousandIndividualLookups() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st ->
                DbSchema.CREATE_ALL.forEach { st.execute(it) }
                st.execute("INSERT INTO kv(key,value) VALUES ('memoryXpolicyXunrelated','1')")
                for (i in 0 until 2000 step 4) {
                    st.execute("INSERT INTO kv(key,value) VALUES ('memory_policy_id$i','1')")
                }
                val individual = mutableSetOf<String>()
                val bulk = mutableSetOf<String>()
                val before = kotlin.system.measureNanoTime {
                    for (i in 0 until 2000) {
                        st.executeQuery("SELECT value FROM kv WHERE key='memory_policy_id$i'").use {
                            if (it.next() && it.getString(1) == "1") individual.add("id$i")
                        }
                    }
                }
                val after = kotlin.system.measureNanoTime {
                    st.executeQuery(DbSchema.CONTACT_POLICIES).use {
                        while (it.next()) if (it.getString(2) == "1") bulk.add(it.getString(1).removePrefix("memory_policy_"))
                    }
                }
                assertEquals(500, individual.size)
                assertEquals(individual, bulk)
                println("SQLite policy lookup ns: 2000 queries=$before, bulk=$after")
            }
        }
    }

    @Test
    fun duplicateIdsCountOnceAndKeepLastName() {
        val rows = body(JSONObject().put("wxid", "a"), JSONObject().put("wxid", "a").put("nickname", "last"))
        val reply = JSONObject(bridge.handle(request(rows.toString())).body)
        assertEquals(1, reply.getInt("accepted"))
        assertEquals(1, reply.getInt("total_stored"))
        assertEquals(1, sync.lastBatchAccepted)
        assertEquals(listOf(DirectoryContact("a", "last")), store.listContacts())
    }

    @Test
    fun clearAllRejectsAnInFlightBatchAndAllowsAFreshSnapshot() {
        val oldGeneration = startSnapshot("before-clear")
        contactsSync.clearAll()
        assertStaleGeneration(oldGeneration)
        assertTrue(store.listContacts().isEmpty())

        val nextGeneration = startSnapshot("fresh")
        assertEquals(oldGeneration + 2, nextGeneration)
        assertStaleGeneration(oldGeneration)
        assertEquals(200, bridge.handle(request(laterBody("fresh-later", nextGeneration).toString())).code)
        assertEquals(listOf("fresh", "fresh-later"), store.listContacts().map { it.wxid })
    }

    @Test
    fun clearContactDataAlsoRejectsAnInFlightBatchWithoutPurgingOtherContacts() {
        val oldGeneration = startSnapshot("keep", "remove")
        val previousState = sync
        contactsSync.clearContactData("remove")
        assertStaleGeneration(oldGeneration, "remove")
        assertEquals(listOf("keep"), store.listContacts().map { it.wxid })
        assertEquals(previousState, sync)
        assertEquals(oldGeneration + 2, startSnapshot("fresh"))
    }

    @Test
    fun bridgeParsesLongGenerationsButStillAcceptsLegacyBatchesWithoutOne() {
        startSnapshot("before-clear")
        contactsSync.clearAll()
        assertStaleGeneration(3_000_000_000L)
        for (invalid in listOf("1", 1.5, JSONObject.NULL)) {
            val req = request(laterBody("invalid", 0).put("sync_generation", invalid).toString())
            assertEquals(400, bridge.handle(req).code)
        }
        assertTrue(store.listContacts().isEmpty())
        val legacy = laterBody("legacy", 0).apply { remove("sync_generation") }
        assertEquals(200, bridge.handle(request(legacy.toString())).code)
        assertEquals(listOf("legacy"), store.listContacts().map { it.wxid })
    }

    @Test
    fun contactsPostRequiresTokenBeforeParsing() {
        val request = request(body = "invalid", token = "wrong")
        assertEquals(401, route.preflight(request)?.code)
        val response = route.handle(request)
        assertEquals(401, response.code)
        assertEquals("unauthorized", JSONObject(response.body).getString("code"))
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun contactsPostRejectsBadProtocolAndMalformedBatches() {
        val invalidBodies = listOf(
            "invalid",
            body().put("protocol", 2).toString(),
            body().put("protocol", "1").toString(),
            body().put("login_wxid", " ").toString(),
            body().put("offset", -1).toString(),
            body().put("total", 0).toString(),
            body().put("complete", "true").toString(),
            body(JSONObject().put("wxid", "a").put("nickname", 12)).toString(),
        )
        for (invalid in invalidBodies) assertEquals(invalid, 400, route.handle(request(invalid)).code)
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun contactsPostTruncatesLongFieldsAndDefaultsOmittedNames() {
        val reply = route.handle(request(body(
            JSONObject().put("wxid", "x".repeat(129)).put("nickname", "昵".repeat(257)).put("remark", "备".repeat(257)),
            JSONObject().put("wxid", "blank"),
        ).toString()))
        assertEquals(200, reply.code)
        assertEquals(
            listOf(DirectoryContact("blank"), DirectoryContact("x".repeat(128), "昵".repeat(256), "备".repeat(256))),
            store.listContacts(),
        )
    }

    @Test
    fun contactsPostRejectsMoreThanTwoHundredAndDoesNotEraseSnapshot() {
        val rows = Array(201) { JSONObject().put("wxid", "friend-$it") }
        assertEquals(200, route.handle(request(body(*rows.copyOfRange(0, 200)).toString())).code)
        assertEquals(400, route.handle(request(body(*rows).toString())).code)
        assertEquals(200, store.listContacts().size)
    }

    @Test
    fun contactsPostReportsStoredCountAndDebugSyncState() {
        val first = route.handle(request(body(JSONObject().put("wxid", "a")).put("total", 2).toString()))
        assertEquals(200, first.code)
        val next = route.handle(request(body(JSONObject().put("wxid", "b")).put("offset", 1).put("total", 2).toString()))
        assertEquals(200, next.code)
        val reply = JSONObject(next.body)
        assertTrue(reply.getBoolean("ok"))
        assertEquals(1, reply.getInt("accepted"))
        assertEquals(2, reply.getInt("total_stored"))
        val debugState = sync.appendToDebugState(JSONObject(), store.listContacts().size)
        with(debugState.getJSONObject("contacts_sync")) {
            assertEquals(123L, getLong("last_sync_at"))
            assertEquals("owner", getString("owner_wxid"))
            assertEquals(2, getInt("stored"))
            assertEquals(1, getInt("last_batch_accepted"))
        }
        assertEquals(2, store.stats().contacts)
        assertTrue(store.listAttitudes().isEmpty())
    }

    @Test
    fun contactsPostUsesAdmissionAndDoesNotHandleOtherRoutes() {
        allowed = false
        val req = request(body().toString())
        assertEquals(429, route.handle(req).code)
        assertFalse(ContactsSyncRoute.matches(req.copy(path = "/v1/event")))
        assertFalse(ContactsSyncRoute.matches(req.copy(method = "GET")))
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun manualRefreshClaimsOnceAndCommitsOnlyTheLastBatch() {
        startSnapshot("old")
        val id = requireNotNull(contactsSync.request("owner"))
        assertEquals(null, contactsSync.request("owner"))
        val claim = contactsSync.poll("owner", true)
        assertEquals(id, claim.getString("manual_id"))
        assertFalse(contactsSync.poll("owner", true).has("manual_id"))
        fun part(offset: Int, name: String) = body(JSONObject().put("wxid", name))
            .put("manual_id", id).put("offset", offset).put("total", 2)
            .put("sync_generation", claim.getLong("contacts_generation"))
        assertEquals(200, route.handle(request(part(0, "a").toString())).code)
        assertEquals(listOf("old"), store.listContacts().map { it.wxid })
        assertTrue(contactsSync.manualStatus.value.busy)
        assertEquals(409, route.handle(request(part(1, "b").put("login_wxid", "other").toString())).code)
        assertEquals(200, route.handle(request(part(1, "b").toString())).code)
        assertEquals(listOf("a", "b"), store.listContacts().map { it.wxid })
        assertFalse(contactsSync.manualStatus.value.busy)
        assertEquals(409, route.handle(request(part(0, "a").toString())).code)
    }

    @Test
    fun manualFailureOrClearRejectsDelayedWrites() {
        startSnapshot("old")
        val id = requireNotNull(contactsSync.request("owner"))
        contactsSync.poll("owner", true)
        val first = batch(DirectoryContact("a"), complete = true).copy(
            manualId = id, syncGeneration = contactsSync.generation, total = 2)
        assertTrue(contactsSync.storeBatch(first) != null)
        contactsSync.fail(id, "timeout")
        assertEquals(null, contactsSync.storeBatch(first.copy(offset = 1)))
        assertEquals(listOf("old"), store.listContacts().map { it.wxid })
        val next = requireNotNull(contactsSync.request("owner"))
        contactsSync.poll("owner", true)
        contactsSync.fail(id, "stale")
        assertTrue(contactsSync.manualStatus.value.busy)
        contactsSync.clearContactData("old")
        assertEquals(null, contactsSync.storeBatch(first.copy(manualId = next, total = 1)))
        assertTrue(store.listContacts().isEmpty())
    }

    @Test
    fun manualRefreshRejectsAccountSwitchAndDisabledPlugin() {
        assertEquals(null, contactsSync.request(""))
        for ((login, enabled) in listOf("other" to true, "owner" to false)) {
            requireNotNull(contactsSync.request("owner"))
            assertFalse(contactsSync.poll(login, enabled).has("manual_id"))
            assertFalse(contactsSync.manualStatus.value.busy)
        }
    }

    private fun startSnapshot(vararg ids: String): Long {
        val rows = ids.map { JSONObject().put("wxid", it) }.toTypedArray()
        val reply = bridge.handle(request(body(*rows).put("total", ids.size + 1).toString()))
        assertEquals(200, reply.code)
        return JSONObject(reply.body).getLong("generation")
    }

    private fun assertStaleGeneration(generation: Long, wxid: String = "in-flight") {
        val reply = bridge.handle(request(laterBody(wxid, generation).toString()))
        assertEquals(409, reply.code)
        val error = JSONObject(reply.body)
        assertFalse(error.getBoolean("ok"))
        assertEquals("stale_generation", error.getString("error"))
        assertEquals(2, error.length())
    }

    private fun laterBody(wxid: String, generation: Long): JSONObject = body(JSONObject().put("wxid", wxid))
        .put("offset", 1).put("total", 2).put("sync_generation", generation)

    private fun applySqlBatch(db: Connection, batch: ContactsBatch, syncedAt: Long): Int {
        db.autoCommit = false
        try {
            val count = ContactsSql.applyBatch(batch, syncedAt, execute = { sql, args ->
                db.prepareStatement(sql).use { statement ->
                    args.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                    statement.executeUpdate()
                }
            }, countRows = { sql -> sqlCount(db, sql) })
            db.commit()
            return count
        } finally {
            db.rollback()
            db.autoCommit = true
        }
    }

    private fun sqlCount(db: Connection, sql: String): Int = db.createStatement().use { st ->
        st.executeQuery(sql).use { rows ->
            assertTrue(rows.next())
            rows.getInt(1)
        }
    }

    private fun batch(vararg contacts: DirectoryContact, owner: String = "owner", complete: Boolean = false, offset: Int = 0) =
        ContactsBatch(owner, complete, offset, contacts.toList())

    private fun request(body: String, token: String = auth.token) =
        HttpRequest("POST", "/v1/contacts", "", mapOf("x-wcai-token" to token), body, "127.0.0.1")

    private fun body(vararg contacts: JSONObject = arrayOf(JSONObject().put("wxid", "a"))) = JSONObject()
        .put("protocol", 1).put("login_wxid", "owner").put("complete", true)
        .put("offset", 0).put("total", contacts.size).put("contacts", JSONArray(contacts.toList()))
}
