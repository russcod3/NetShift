package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.model.HandoffKind
import edu.cs312.netshift.model.HandoffStatus
import edu.cs312.netshift.model.NetworkSnapshot
import edu.cs312.netshift.model.NetworkTransport
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Clock that follows the test scheduler's virtual time, so settle ticks and tracker timing agree. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SchedulerClock(private val scheduler: TestCoroutineScheduler) : MonotonicClock {
    override fun nowNs() = (5_000L + scheduler.currentTime) * 1_000_000
    override fun wallMs() = WALL_BASE + scheduler.currentTime

    companion object {
        const val WALL_BASE = 1_700_000_000_000L
    }
}

/** In-memory stand-in for the repository: records every call and mirrors the DAO's closePending query. */
internal class FakeHandoffStore : HandoffStore {
    val ops = mutableListOf<String>()
    val rows = LinkedHashMap<String, HandoffEventEntity>()
    val closePendingCalls = mutableListOf<String>()
    var failNextInserts = 0
    var failClosePending = false

    override suspend fun insert(event: HandoffEventEntity) {
        ops += "insert:${event.kind}:${event.status}"
        if (failNextInserts > 0) {
            failNextInserts--
            throw IOException("disk full")
        }
        rows[event.id] = event
    }

    override suspend fun update(event: HandoffEventEntity) {
        ops += "update:${event.kind}:${event.status}"
        if (event.id in rows) rows[event.id] = event // like Room: updating a missing row changes nothing
    }

    override suspend fun closePendingForSession(sessionId: String) {
        closePendingCalls += sessionId
        if (failClosePending) throw IOException("db closed")
        rows.replaceAll { _, e ->
            if (e.sessionId == sessionId && e.status == HandoffStatus.PENDING) {
                e.copy(status = HandoffStatus.SESSION_ENDED)
            } else e
        }
    }
}

internal fun testNetwork(transport: NetworkTransport, handle: Long, ips: List<String>) =
    NetworkSnapshot(transport = transport, networkHandle = handle, ipAddresses = ips, isValidated = true)

internal val testOffline = NetworkSnapshot(transport = NetworkTransport.NONE)
internal fun testWifi(handle: Long = 1, ips: List<String> = listOf("192.168.1.10")) =
    testNetwork(NetworkTransport.WIFI, handle, ips)
internal fun testCell(handle: Long = 2, ips: List<String> = listOf("10.20.30.40")) =
    testNetwork(NetworkTransport.CELLULAR, handle, ips)

/** A snapshot source that counts how often it is collected and released, like a registered callback. */
internal class FakeSnapshotSource {
    val channel = Channel<NetworkSnapshot>(Channel.UNLIMITED)
    var collectors = 0
    var released = 0
    val flow: Flow<NetworkSnapshot> = flow {
        collectors++
        try {
            emitAll(channel.receiveAsFlow())
        } finally {
            released++
        }
    }

    fun send(snapshot: NetworkSnapshot) {
        channel.trySend(snapshot)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class HandoffSessionTest {
    private val source = FakeSnapshotSource()
    private val store = FakeHandoffStore()
    private val logged = mutableListOf<String>()

    private fun TestScope.newSession(
        maxDurationMs: Long = 10_000,
        snapshots: Flow<NetworkSnapshot> = source.flow,
    ) = HandoffSession(
        sessionId = "s1",
        snapshots = snapshots,
        clock = SchedulerClock(testScheduler),
        store = store,
        maxDurationMs = maxDurationMs,
        log = { message, _ -> logged += message },
    )

    @Test fun effectsAreAppliedInOrder() = runTest {
        val session = newSession()
        assertTrue(session.start(backgroundScope))
        runCurrent()

        source.send(testWifi()) // baseline, nothing stored
        source.send(testOffline) // DISCONNECT inserted
        source.send(testWifi()) // same transport again: the same row is updated to RECONNECT
        source.send(testCell()) // direct switch: HANDOFF inserted
        runCurrent()

        assertEquals(
            listOf(
                "insert:${HandoffKind.DISCONNECT}:${HandoffStatus.PENDING}",
                "update:${HandoffKind.RECONNECT}:${HandoffStatus.UNVERIFIED}",
                "insert:${HandoffKind.HANDOFF}:${HandoffStatus.UNVERIFIED}",
            ),
            store.ops,
        )
        session.stop()
    }

    @Test fun timeoutClosesTheSessionAndEndsPendingDisconnects() = runTest {
        val session = newSession(maxDurationMs = 10_000)
        session.start(backgroundScope)
        runCurrent()
        source.send(testWifi())
        source.send(testOffline)
        runCurrent()
        assertEquals(HandoffStatus.PENDING, store.rows.values.single().status)

        advanceTimeBy(10_001)
        runCurrent()

        assertEquals(SessionEndReason.TIMEOUT, session.awaitEnd())
        val row = store.rows.values.single()
        assertEquals(HandoffKind.DISCONNECT, row.kind)
        assertEquals(HandoffStatus.SESSION_ENDED, row.status)
        assertNull(row.routeGapMs)
        assertEquals(listOf("s1"), store.closePendingCalls)
        assertEquals("update:${HandoffKind.DISCONNECT}:${HandoffStatus.SESSION_ENDED}", store.ops.last())
        assertEquals(1, source.released) // the network source is released, not left registered
    }

    @Test fun repositoryExceptionDoesNotStopTracking() = runTest {
        val session = newSession()
        session.start(backgroundScope)
        runCurrent()
        store.failNextInserts = 1

        source.send(testWifi())
        source.send(testCell()) // insert throws
        runCurrent()
        source.send(testWifi(handle = 3)) // still collected: this insert succeeds
        runCurrent()

        assertEquals(2, store.ops.size)
        assertEquals(1, store.rows.size)
        assertEquals(1, logged.size)
        assertEquals(0, source.released) // still collecting
        session.stop()
    }

    @Test fun closePendingFailureStillEndsTheSession() = runTest {
        val session = newSession()
        session.start(backgroundScope)
        runCurrent()
        store.failClosePending = true

        session.stop()

        assertEquals(SessionEndReason.STOPPED, session.awaitEnd())
        assertEquals(1, logged.size)
    }

    @Test fun stopIsIdempotentAndClosesOpenRows() = runTest {
        val session = newSession()
        session.start(backgroundScope)
        runCurrent()
        source.send(testWifi())
        source.send(testOffline)
        runCurrent()

        session.stop()
        session.stop()

        assertEquals(SessionEndReason.STOPPED, session.awaitEnd())
        assertEquals(HandoffStatus.SESSION_ENDED, store.rows.values.single().status)
        assertEquals(listOf("s1"), store.closePendingCalls)
        assertEquals(1, source.released)
    }

    @Test fun stopBeforeStartingDoesNothing() = runTest {
        val session = newSession()
        session.stop()
        assertTrue(store.closePendingCalls.isEmpty())
    }

    @Test fun secondStartIsANoOp() = runTest {
        val session = newSession()
        assertTrue(session.start(backgroundScope))
        assertFalse(session.start(backgroundScope))
        runCurrent()

        assertEquals(1, source.collectors)
        session.stop()
        assertFalse(session.start(backgroundScope)) // a finished session cannot be restarted either
        assertEquals(1, source.collectors)
    }

    @Test fun settleFinalizesASwitchWhoseAddressesNeverArrive() = runTest {
        val session = newSession(maxDurationMs = 60_000)
        session.start(backgroundScope)
        runCurrent()
        source.send(testWifi())
        source.send(testCell(ips = emptyList()))
        runCurrent()
        assertEquals(listOf("insert:${HandoffKind.HANDOFF}:${HandoffStatus.PENDING}"), store.ops)

        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, store.ops.size) // still inside the 3 s wait

        advanceTimeBy(1_500)
        runCurrent()
        assertEquals("update:${HandoffKind.HANDOFF}:${HandoffStatus.UNVERIFIED}", store.ops.last())
        assertEquals(2, store.ops.size)
        session.stop()
    }

    @Test fun sourceEndingFinishesTheSession() = runTest {
        val session = newSession()
        session.start(backgroundScope)
        runCurrent()
        source.send(testWifi())
        source.send(testOffline)
        source.channel.close()
        runCurrent()

        assertEquals(SessionEndReason.SOURCE_ENDED, session.awaitEnd())
        assertEquals(HandoffStatus.SESSION_ENDED, store.rows.values.single().status)
    }

    @Test fun failingSourceClosesRowsAndReportsFailure() = runTest {
        val failing = flow<NetworkSnapshot> {
            emit(testWifi())
            emit(testOffline)
            delay(100) // let the session consume both snapshots before the source fails
            throw IllegalStateException("callback failed")
        }
        val session = newSession(snapshots = failing)
        session.start(backgroundScope)
        advanceTimeBy(200)
        runCurrent()

        assertEquals(SessionEndReason.FAILED, session.awaitEnd())
        assertEquals(HandoffStatus.SESSION_ENDED, store.rows.values.single().status)
        assertEquals(listOf("s1"), store.closePendingCalls)
    }
}
