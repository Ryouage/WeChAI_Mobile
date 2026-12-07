package com.wechatai.app.core

import android.content.SharedPreferences
import com.wechatai.app.DebugSettingsRoutes
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.StoredMessage
import com.wechatai.app.data.SettingsRepository
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.write
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SettingsCasTest {
    private val preferences = MemoryPreferences()
    private val repo = SettingsRepository(preferences.prefs)
    private val store = InMemoryAgentStore()
    private val dataLock = ReentrantReadWriteLock()
    private val routes = DebugSettingsRoutes(
        repo, { store.stats().let { it.messages == 0 && it.memories == 0 && it.contacts == 0 } },
        { dataLock.write(it) }, { store.clearContactData("fixture") }, {},
    )

    private fun addMessage() {
        store.appendMessages(listOf(StoredMessage(
            talker = "fixture", sender = "fixture", senderName = "Fixture", isSelf = false,
            text = "Fixture message", createTime = System.currentTimeMillis(),
        )))
    }

    @Test
    fun matchingRevisionWritesAndStaleRevisionDoesNot() {
        val old = repo.current()
        val expected = repo.revision()
        val next = old.copy(paused = true)
        assertEquals(200, routes.save(next.toJson().put("expect_revision", expected).toString()).code)
        assertEquals(next, repo.current())

        val response = routes.save(old.toJson().put("expect_revision", expected).toString())
        assertEquals(409, response.code)
        assertEquals("settings_conflict", JSONObject(response.body).getString("code"))
        assertEquals(next, repo.current())
        assertEquals(next, SettingsRepository(preferences.prefs).current())
        assertEquals(expected + 1, repo.revision())
        assertNull(response.afterResponse)
    }

    @Test
    fun emptyDataGuardRejectsExistingMessagesAndAllowsAnEmptyStore() {
        val old = repo.current()
        val next = old.copy(bridge = old.bridge.copy(port = old.bridge.port + 1))
        val expected = repo.revision()
        val body = next.toJson().put("require_empty_data", true).put("expect_revision", expected).toString()
        addMessage()
        val response = routes.save(body)
        assertEquals(409, response.code)
        assertEquals("data_not_empty", JSONObject(response.body).getString("code"))
        assertEquals(old, repo.current())
        assertEquals(expected, repo.revision())
        assertNull(response.afterResponse)

        store.clearContactData("fixture")
        val saved = routes.save(body)
        assertEquals(200, saved.code)
        assertEquals(next, repo.current())
        assertNotNull(saved.afterResponse)
    }

    @Test
    fun concurrentWritesWithTheSameRevisionHaveOneWinner() {
        val old = repo.current()
        val expected = repo.revision()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val candidates = listOf(old.copy(paused = true), old.copy(autoStart = false))
            val writes = candidates.map { candidate ->
                pool.submit<Int> {
                    ready.countDown()
                    assertTrue(start.await(5, TimeUnit.SECONDS))
                    routes.save(candidate.toJson().put("expect_revision", expected).toString()).code
                }
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            start.countDown()
            val codes = writes.map { it.get(5, TimeUnit.SECONDS) }
            assertEquals(listOf(200, 409), codes.sorted())
            assertEquals(candidates[codes.indexOf(200)], repo.current())
            assertEquals(expected + 1, repo.revision())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun legacySaveReplacesSettingsWithExistingData() {
        val old = repo.current()
        val next = old.copy(paused = true)
        addMessage()
        assertEquals(200, routes.save(next.toJson().toString()).code)
        assertEquals(next, repo.current())
        assertEquals(1, store.stats().messages)
    }

    @Test
    fun resetCanClearDataAndRestoreSettings() {
        val old = repo.current()
        repo.update { it.copy(paused = true) }
        addMessage()
        val response = routes.reset(JSONObject().put("settings", old.toJson()).toString())
        assertEquals(200, response.code)
        assertTrue(JSONObject(response.body).getBoolean("settings_restored"))
        assertEquals(0, store.stats().messages)
        assertEquals(old, repo.current())
        assertEquals(3L, repo.revision())
    }

    @Test
    fun resetWithoutSettingsOnlyClearsData() {
        val old = repo.current()
        for (body in listOf("", "{}")) {
            addMessage()
            val response = routes.reset(body)
            assertEquals(200, response.code)
            assertFalse(JSONObject(response.body).getBoolean("settings_restored"))
            assertEquals(0, store.stats().messages)
            assertEquals(old, repo.current())
            assertEquals(1L, repo.revision())
        }
    }

    @Test
    fun saveRejectsNonIntegerExpectedRevision() {
        val old = repo.current()
        val body = old.copy(paused = !old.paused).toJson().put("expect_revision", 1.5)
        val response = routes.save(body.toString())

        assertEquals(400, response.code)
        assertEquals("bad_request", JSONObject(response.body).getString("code"))
        assertEquals(old, repo.current())
        assertEquals(1L, repo.revision())
    }

    @Test
    fun saveRejectsNonBooleanEmptyDataGuard() {
        val old = repo.current()
        val body = old.copy(paused = !old.paused).toJson().put("require_empty_data", "true")
        val response = routes.save(body.toString())

        assertEquals(400, response.code)
        assertEquals("bad_request", JSONObject(response.body).getString("code"))
        assertEquals(old, repo.current())
        assertEquals(1L, repo.revision())
    }

    @Test
    fun resetRejectsNonObjectSettingsWithoutClearingData() {
        val old = repo.current()
        addMessage()
        val response = routes.reset(JSONObject().put("settings", "invalid").toString())

        assertEquals(400, response.code)
        assertEquals("bad_request", JSONObject(response.body).getString("code"))
        assertEquals(1, store.stats().messages)
        assertEquals(old, repo.current())
        assertEquals(1L, repo.revision())
    }

    @Test
    fun stateShowsRevisionForSaveAndUpdateIndependentlyOfMemoryWork() {
        val old = repo.current()
        val memoryRevision = repo.withMemoryWorkSettings { _, revision -> revision }
        assertEquals(1L, routes.state().getLong("settings_revision"))
        repo.save(old)
        assertEquals(2L, routes.state().getLong("settings_revision"))
        repo.update { it.copy(autoStart = !it.autoStart) }
        assertEquals(3L, routes.state().getLong("settings_revision"))
        assertEquals(memoryRevision, repo.withMemoryWorkSettings { _, revision -> revision })
        repo.update { it.copy(paused = !it.paused) }
        val state = routes.state()
        assertEquals(4L, state.getLong("settings_revision"))
        assertEquals(repo.current().paused, state.getJSONObject("settings").getBoolean("paused"))
        assertEquals(memoryRevision + 1, repo.withMemoryWorkSettings { _, revision -> revision })
    }

    private class MemoryPreferences {
        private var saved: String? = null
        private val editor = proxy(SharedPreferences.Editor::class.java) { self, name, args ->
            when (name) {
                "putString" -> {
                    saved = args[1] as String
                    self
                }
                "apply" -> null
                else -> error("Unexpected editor call: $name")
            }
        }
        val prefs = proxy(SharedPreferences::class.java) { _, name, _ ->
            when (name) {
                "getString" -> saved
                "edit" -> editor
                else -> error("Unexpected preferences call: $name")
            }
        }

        private fun <T> proxy(type: Class<T>, call: (Any, String, Array<out Any?>) -> Any?): T =
            type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
                call(instance, method.name, args ?: emptyArray())
            })
    }
}
