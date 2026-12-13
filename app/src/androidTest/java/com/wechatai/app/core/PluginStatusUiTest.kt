package com.wechatai.app.core

import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wechatai.app.core.bridge.PluginActivity
import com.wechatai.app.core.bridge.PluginStatus
import com.wechatai.app.service.pluginNotificationText
import com.wechatai.app.ui.MainActivity
import com.wechatai.app.ui.PluginStatusRows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run on the isolated emulator user with notifications pre-granted. */
@RunWith(AndroidJUnit4::class)
class PluginStatusUiTest {
    @Test
    fun bothStatusPanelsFollowNotificationAfterResumeAndStop() {
        val activity = PluginActivity().record(0, heartbeat = true)
        val running = mutableStateOf(true)
        // Control the panel lifecycle separately from the host window and system dialogs.
        val panel = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        var now = 0L
        val clock = { now }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { host ->
                panel.lifecycle.currentState = Lifecycle.State.RESUMED
                host.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides panel) {
                        Column {
                            PluginStatusRows(activity, running.value, "微信插件", clock)
                            PluginStatusRows(activity, running.value, "插件状态", clock)
                        }
                    }
                }
            }
            fun verify(status: PluginStatus) {
                val notification = pluginNotificationText(activity.presence(running.value, now).status, 18765) { 0 }
                assertTrue(notification == status.label || notification.contains("插件${status.label} ·"))
                val deadline = SystemClock.elapsedRealtime() + 15_000L
                var matches = 0
                do {
                    scenario.onActivity { host ->
                        val root = host.findViewById<android.view.ViewGroup>(android.R.id.content)
                            .descendants.filterIsInstance<ViewRootForTest>().firstOrNull()
                        matches = root?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = false)?.count { node ->
                            node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == status.label } == true
                        } ?: 0
                    }
                    if (matches == 2) return
                    SystemClock.sleep(100)
                } while (SystemClock.elapsedRealtime() < deadline)
                error("Expected two panels showing $status, got $matches")
            }
            verify(PluginStatus.ONLINE)
            for ((minutes, status) in listOf(15 to PluginStatus.RECENT, 30 to PluginStatus.STALE)) {
                scenario.onActivity { panel.lifecycle.currentState = Lifecycle.State.CREATED }
                scenario.onActivity {
                    now = minutes * 60_000L
                    panel.lifecycle.currentState = Lifecycle.State.RESUMED
                }
                verify(status)
            }
            scenario.onActivity { running.value = false }
            verify(PluginStatus.STOPPED)
            scenario.onActivity { panel.lifecycle.currentState = Lifecycle.State.DESTROYED }
        }
    }
}
