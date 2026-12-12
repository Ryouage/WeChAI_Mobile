package com.wechatai.app.core

import com.wechatai.app.core.bridge.BridgeJson
import com.wechatai.app.core.bridge.PluginActivity
import com.wechatai.app.core.bridge.PluginStatus
import com.wechatai.app.ui.pluginAgeText
import com.wechatai.app.ui.presenceUpdates
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PluginActivityTest {
    private val minute = 60_000L

    @Test
    fun stoppedBridgeTakesPriorityAndNoActivityMeansWaiting() {
        val empty = PluginActivity()
        assertEquals(PluginStatus.WAITING, empty.presence(true, 0).status)
        assertNull(empty.presence(true, 0).nextChangeInMs)
        val stopped = empty.record(0).presence(false, 1)
        assertEquals(PluginStatus.STOPPED, stopped.status)
        assertNull(stopped.nextChangeInMs)
    }

    @Test
    fun transitionsUseExactElapsedBoundariesAndRescheduleFromLatestActivity() {
        val history = PluginActivity().record(0, heartbeat = true)
        fun check(age: Long, status: PluginStatus, next: Long?) {
            val result = history.presence(true, age)
            assertEquals(status, result.status)
            assertEquals(next, result.nextChangeInMs)
        }
        check(0, PluginStatus.ONLINE, 15 * minute)
        check(15 * minute - 1, PluginStatus.ONLINE, 1)
        check(15 * minute, PluginStatus.RECENT, 15 * minute)
        check(30 * minute - 1, PluginStatus.RECENT, 1)
        check(30 * minute, PluginStatus.STALE, null)
        val reconnected = history.record(40 * minute).presence(true, 40 * minute)
        assertEquals(PluginStatus.ONLINE, reconnected.status)
        assertEquals(15 * minute, reconnected.nextChangeInMs)
        assertEquals(40 * minute, reconnected.heartbeatAgeMs)
    }

    @Test
    fun coldMessageMarksCommunicationWithoutFabricatingHeartbeat() {
        val presence = PluginActivity().record(1200).presence(true, 1500)
        assertEquals(PluginStatus.ONLINE, presence.status)
        assertEquals(300L, presence.communicationAgeMs)
        assertNull(presence.heartbeatAgeMs)
    }

    @Test
    fun olderSamplesCannotMoveEitherTimestampBackwards() {
        val history = PluginActivity().record(200, heartbeat = true).record(300).record(100, heartbeat = true)
        assertEquals(300L, history.lastCommunicationMs)
        assertEquals(200L, history.lastHeartbeatMs)
    }

    @Test
    fun returningAfterSleepRecomputesOnFirstEmission() = runTest {
        var now = 0L
        val updates = PluginActivity().record(0, heartbeat = true).presenceUpdates(true) { now }
        assertEquals(PluginStatus.ONLINE, updates.first().status)
        now = 1_287_260L // 12-12 实测最长心跳间隔
        assertEquals(PluginStatus.RECENT, updates.first().status)
        now = 61 * minute
        assertEquals(PluginStatus.STALE, updates.first().status)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun visiblePageUpdatesEveryThirtySecondsAndAtBoundary() = runTest {
        val start = 15 * minute - 31_000L
        val samples = PluginActivity().record(0).presenceUpdates(true) {
            start + testScheduler.currentTime
        }.take(3).toList()
        assertEquals(listOf(start, start + 30_000, start + 31_000), samples.map { it.communicationAgeMs })
        assertEquals(PluginStatus.RECENT, samples.last().status)
        assertEquals(1, PluginActivity().presenceUpdates(true) { 0 }.toList().size)
    }

    @Test
    fun relativeTimesDistinguishMissingFromJustNow() {
        assertEquals("暂无记录", pluginAgeText(null))
        assertEquals("刚刚", pluginAgeText(59_999))
        assertEquals("21 分钟前", pluginAgeText(1_287_260))
        assertEquals("1 小时前", pluginAgeText(60 * minute))
        assertEquals("1 天前", pluginAgeText(24 * 60 * minute))
    }

    @Test
    fun heartbeatAllowsLoggedOutPluginButRejectsInvalidSignals() {
        assertNotNull(BridgeJson.parseHeartbeat("""{"login_wxid":"","host_ver":"8","plugin_version":"1.4.7","last_event_at":0,"muted_count":0}"""))
        assertNotNull(BridgeJson.parseHeartbeat("""{"login_wxid":"test"}"""))
        for (invalid in listOf(
            "", "garbage", "[]", "{}", """{"plugin_version":" "}""",
            """{"login_wxid":null}""", """{"host_ver":[],"login_wxid":"test"}""",
            """{"plugin_version":"1","protocol":2}""", """{"plugin_version":"1","last_event_at":"wrong"}""",
        )) assertNull(invalid, BridgeJson.parseHeartbeat(invalid))
    }
}
