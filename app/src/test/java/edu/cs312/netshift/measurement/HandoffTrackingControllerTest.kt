package edu.cs312.netshift.measurement

import edu.cs312.netshift.measurement.SchedulerClock.Companion.WALL_BASE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandoffTrackingControllerTest {
    private val source = FakeSnapshotSource()
    private val store = FakeHandoffStore()
    private var observed = 0
    private var ids = 0

    private fun TestScope.newController(maxDurationMs: Long = 10_000) = HandoffTrackingController(
        scope = backgroundScope,
        observeNetwork = { observed++; source.flow },
        store = store,
        clock = SchedulerClock(testScheduler),
        maxDurationMs = maxDurationMs,
        newSessionId = { "s${++ids}" },
    )

    @Test fun startPublishesTrackingStateWithTheSessionWindow() = runTest {
        val controller = newController(maxDurationMs = 10_000)
        assertEquals(TrackingState.Idle, controller.state.value)

        assertTrue(controller.start())

        assertEquals(TrackingState.Tracking("s1", WALL_BASE, WALL_BASE + 10_000), controller.state.value)
        runCurrent()
        assertEquals(1, source.collectors)
    }

    @Test fun secondStartWhileActiveIsANoOp() = runTest {
        val controller = newController()
        assertTrue(controller.start())
        val first = controller.state.value

        assertFalse(controller.start())
        runCurrent()

        assertEquals(first, controller.state.value)
        assertEquals(1, observed)
        assertEquals(1, source.collectors)
    }

    @Test fun stopReturnsToIdleAndAllowsANewSession() = runTest {
        val controller = newController()
        controller.start()
        runCurrent()

        controller.stopAndAwait()
        runCurrent()

        assertEquals(TrackingState.Idle, controller.state.value)
        assertEquals(listOf("s1"), store.closePendingCalls)
        assertEquals(1, source.released)

        assertTrue(controller.start())
        assertEquals("s2", (controller.state.value as TrackingState.Tracking).sessionId)
    }

    @Test fun stopWhileIdleDoesNothing() = runTest {
        val controller = newController()
        controller.stop()
        controller.stopAndAwait()
        runCurrent()
        assertEquals(TrackingState.Idle, controller.state.value)
        assertTrue(store.closePendingCalls.isEmpty())
    }

    @Test fun timeoutReturnsToIdle() = runTest {
        val controller = newController(maxDurationMs = 5_000)
        controller.start()
        runCurrent()

        advanceTimeBy(5_001)
        runCurrent()

        assertEquals(TrackingState.Idle, controller.state.value)
        assertEquals(listOf("s1"), store.closePendingCalls)
    }
}
