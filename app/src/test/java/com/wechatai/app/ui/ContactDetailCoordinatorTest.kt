package com.wechatai.app.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ContactDetailCoordinatorTest {

    private data class Detail(val talker: String, val payload: String)

    @Test
    fun outOfOrderLoadAndClearInvalidationNeverOverwriteWithStaleDetail() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val gates = HashMap<String, CompletableDeferred<String>>()
        val coordinator = ContactDetailCoordinator<Detail>(
            scope = this,
            ioDispatcher = dispatcher,
            talkerOf = { it.talker },
            loader = { talker ->
                val gate = gates.getOrPut(talker) { CompletableDeferred() }
                Detail(talker, gate.await())
            },
        )

        val gateA1 = CompletableDeferred<String>()
        gates["A"] = gateA1
        coordinator.load("A")
        // 不让 A 完成，立刻切到 B 再切回 A2
        val gateB = CompletableDeferred<String>()
        gates["B"] = gateB
        coordinator.load("B")

        // B 先完成，随后 A1 才延迟完成
        gateB.complete("detail-B")
        advanceUntilIdle()
        assertEquals(Detail("B", "detail-B"), coordinator.detail.value)

        gateA1.complete("stale-A1")
        advanceUntilIdle()
        assertEquals("已取消或过期的 A1 不得覆盖 B", Detail("B", "detail-B"), coordinator.detail.value)

        // 加载 B2 时触发清空失效：清空前发起的 B2 返回后不得回写 UI
        val gateB2 = CompletableDeferred<String>()
        gates["B"] = gateB2
        coordinator.load("B")
        coordinator.invalidate("B", clearState = true)
        assertNull(coordinator.detail.value)
        gateB2.complete("stale-after-clear")
        advanceUntilIdle()
        assertNull("清空期间完成的旧加载不得回写详情", coordinator.detail.value)
    }
}
