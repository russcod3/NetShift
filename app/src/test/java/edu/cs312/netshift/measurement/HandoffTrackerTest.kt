package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.measurement.HandoffTracker.Effect
import edu.cs312.netshift.model.HandoffKind
import edu.cs312.netshift.model.HandoffStatus
import edu.cs312.netshift.model.HandoffTimingQuality
import edu.cs312.netshift.model.NetworkSnapshot
import edu.cs312.netshift.model.NetworkTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffTrackerTest {
    private class FakeClock : MonotonicClock {
        var ns = 5_000_000_000L
        var wall = 1_700_000_000_000L
        override fun nowNs() = ns
        override fun wallMs() = wall
        fun advanceMs(ms: Long) { ns += ms * 1_000_000; wall += ms }
    }

    private val clock = FakeClock()
    private var idCounter = 0
    private val tracker = HandoffTracker(
        sessionId = "session-1",
        clock = clock,
        newId = { "event-${++idCounter}" },
        encodeIps = { ips -> ips.joinToString(prefix = "[", postfix = "]") { "\"$it\"" } },
    )

    private fun net(
        transport: NetworkTransport,
        handle: Long?,
        ips: List<String> = emptyList(),
        validated: Boolean = true,
    ) = NetworkSnapshot(transport = transport, networkHandle = handle, ipAddresses = ips, isValidated = validated)

    private val offline = NetworkSnapshot(transport = NetworkTransport.NONE)
    private fun wifi(handle: Long = 1, ips: List<String> = listOf("192.168.1.10")) = net(NetworkTransport.WIFI, handle, ips)
    private fun cell(handle: Long = 2, ips: List<String> = listOf("10.20.30.40")) = net(NetworkTransport.CELLULAR, handle, ips)

    private fun List<Effect>.only(): Effect {
        assertEquals("expected exactly one effect: $this", 1, size)
        return first()
    }

    private fun HandoffEventEntity.ips(): Pair<String?, String?> = fromPrimaryIp to toPrimaryIp

    @Test fun firstSnapshotIsOnlyABaseline() {
        assertTrue(tracker.onSnapshot(wifi()).isEmpty())
    }

    @Test fun incompleteSnapshotsAreIgnored() {
        assertTrue(tracker.onSnapshot(NetworkSnapshot()).isEmpty())
        assertTrue(tracker.onSnapshot(NetworkSnapshot(unavailableReason = "denied")).isEmpty())
        // Offline before any baseline is not a handoff either.
        assertTrue(tracker.onSnapshot(offline).isEmpty())
        // Coming online afterwards is just the baseline.
        assertTrue(tracker.onSnapshot(wifi()).isEmpty())
    }

    @Test fun wifiToCellularOverlapInsertsOneHandoffWithBothIps() {
        tracker.onSnapshot(wifi())
        clock.advanceMs(5_000)
        val effect = tracker.onSnapshot(cell()).only() as Effect.Insert
        val e = effect.event
        assertEquals(HandoffKind.HANDOFF, e.kind)
        assertEquals("WIFI", e.fromTransport)
        assertEquals("CELLULAR", e.toTransport)
        assertEquals("192.168.1.10" to "10.20.30.40", e.ips())
        assertEquals("[\"192.168.1.10\"]", e.fromIpAddressesJson)
        assertEquals("[\"10.20.30.40\"]", e.toIpAddressesJson)
        assertEquals(1L, e.fromNetworkHandle)
        assertEquals(2L, e.toNetworkHandle)
        assertEquals(0L, e.routeGapMs)
        assertEquals(HandoffStatus.UNVERIFIED, e.status)
        assertEquals(HandoffTimingQuality.CALLBACK_ONLY, e.timingQuality)
        assertEquals("session-1", e.sessionId)
        assertNull("no probe-based interruption is claimed", e.observedInterruptionMs)
    }

    @Test fun cellularToWifiOverlapIsAHandoff() {
        tracker.onSnapshot(cell())
        val e = (tracker.onSnapshot(wifi()).only() as Effect.Insert).event
        assertEquals(HandoffKind.HANDOFF, e.kind)
        assertEquals("CELLULAR", e.fromTransport)
        assertEquals("WIFI", e.toTransport)
    }

    @Test fun eventIsStampedWhenTheSnapshotIsProcessedWithNoDebounce() {
        tracker.onSnapshot(wifi())
        clock.advanceMs(1_234)
        val e = (tracker.onSnapshot(cell()).only() as Effect.Insert).event
        // The tracker adds no delay of its own; the 2 s detection target is then limited only by callback delivery.
        assertEquals(clock.wall, e.detectedAtEpochMs)
        assertEquals(clock.ns / 1_000_000, e.detectedElapsedMs)
    }

    @Test fun wifiToOfflineToCellularCompletesTheSameRow() {
        tracker.onSnapshot(wifi())
        clock.advanceMs(1_000)
        val open = (tracker.onSnapshot(offline).only() as Effect.Insert).event
        assertEquals(HandoffKind.DISCONNECT, open.kind)
        assertEquals(HandoffStatus.PENDING, open.status)
        assertEquals("NONE", open.toTransport)
        assertEquals("192.168.1.10", open.fromPrimaryIp)
        assertNull(open.toPrimaryIp)

        clock.advanceMs(4_200)
        val done = (tracker.onSnapshot(cell()).only() as Effect.Update).event
        assertEquals(open.id, done.id)
        assertEquals(HandoffKind.HANDOFF, done.kind)
        assertEquals(HandoffStatus.UNVERIFIED, done.status)
        assertEquals(4_200L, done.routeGapMs)
        assertEquals("CELLULAR", done.toTransport)
        assertEquals("10.20.30.40", done.toPrimaryIp)
        assertEquals("192.168.1.10", done.fromPrimaryIp)
        assertEquals(open.detectedAtEpochMs, done.detectedAtEpochMs)
        assertEquals(clock.wall, done.completedAtEpochMs)
    }

    @Test fun reconnectToTheSameTransportIsAReconnect() {
        tracker.onSnapshot(wifi(handle = 1))
        tracker.onSnapshot(offline)
        clock.advanceMs(800)
        val done = (tracker.onSnapshot(wifi(handle = 3, ips = listOf("192.168.1.55"))).only() as Effect.Update).event
        assertEquals(HandoffKind.RECONNECT, done.kind)
        assertEquals(800L, done.routeGapMs)
    }

    @Test fun duplicateSnapshotsDoNotCreateExtraEvents() {
        tracker.onSnapshot(wifi())
        assertTrue(tracker.onSnapshot(wifi()).isEmpty())
        tracker.onSnapshot(cell())
        assertTrue(tracker.onSnapshot(cell()).isEmpty())
        tracker.onSnapshot(offline)
        assertTrue("a repeated loss must not open a second disconnect", tracker.onSnapshot(offline).isEmpty())
    }

    @Test fun addressesThatArriveAfterTheSwitchUpdateTheSameRow() {
        tracker.onSnapshot(wifi())
        val inserted = (tracker.onSnapshot(cell(ips = emptyList())).only() as Effect.Insert).event
        assertEquals(HandoffStatus.PENDING, inserted.status)
        assertNull(inserted.toPrimaryIp)
        assertNull(inserted.completedAtEpochMs)

        clock.advanceMs(400)
        val filled = (tracker.onSnapshot(cell(ips = listOf("10.9.9.9"))).only() as Effect.Update).event
        assertEquals(inserted.id, filled.id)
        assertEquals("10.9.9.9", filled.toPrimaryIp)
        assertEquals(HandoffStatus.UNVERIFIED, filled.status)
        assertEquals(1, idCounter)
    }

    @Test fun missingAddressesAreLeftUnavailableAfterThreeSeconds() {
        tracker.onSnapshot(wifi())
        val inserted = (tracker.onSnapshot(cell(ips = emptyList())).only() as Effect.Insert).event
        clock.advanceMs(2_999)
        assertTrue(tracker.settle().isEmpty())
        clock.advanceMs(1)
        val settled = (tracker.settle().only() as Effect.Update).event
        assertEquals(inserted.id, settled.id)
        assertEquals(HandoffStatus.UNVERIFIED, settled.status)
        assertNull("no address is fabricated", settled.toPrimaryIp)
        assertNull(settled.toIpAddressesJson)
        assertTrue("settling twice is a no-op", tracker.settle().isEmpty())
    }

    @Test fun firstAddressFillAfterBaselineIsNotAnIpChange() {
        assertTrue(tracker.onSnapshot(wifi(ips = emptyList())).isEmpty())
        assertTrue(tracker.onSnapshot(wifi(ips = listOf("192.168.1.10"))).isEmpty())
    }

    @Test fun sameHandleAddressChangeCreatesIpChangeButReorderDoesNot() {
        tracker.onSnapshot(wifi(ips = listOf("192.168.1.10", "fd00::1")))
        assertTrue(tracker.onSnapshot(wifi(ips = listOf("fd00::1", "192.168.1.10"))).isEmpty())
        assertTrue(tracker.onSnapshot(wifi(ips = listOf("192.168.1.10", "fd00::1"))).isEmpty())

        val e = (tracker.onSnapshot(wifi(ips = listOf("192.168.1.77", "fd00::1"))).only() as Effect.Insert).event
        assertEquals(HandoffKind.IP_CHANGE, e.kind)
        assertEquals("WIFI", e.fromTransport)
        assertEquals("WIFI", e.toTransport)
        assertEquals("192.168.1.10" to "192.168.1.77", e.ips())
        assertNull(e.routeGapMs)
    }

    @Test fun sameTransportHandleReplacementIsANetworkChange() {
        tracker.onSnapshot(wifi(handle = 1))
        val e = (tracker.onSnapshot(wifi(handle = 9, ips = listOf("172.16.0.5"))).only() as Effect.Insert).event
        assertEquals(HandoffKind.NETWORK_CHANGE, e.kind)
        assertEquals(0L, e.routeGapMs)
    }

    @Test fun rapidFlapSupersedesTheUnfinishedEventAndKeepsBothSwitches() {
        tracker.onSnapshot(wifi(handle = 1))
        val first = (tracker.onSnapshot(cell(handle = 2, ips = emptyList())).only() as Effect.Insert).event
        clock.advanceMs(300)
        val effects = tracker.onSnapshot(wifi(handle = 3, ips = listOf("192.168.1.11")))
        assertEquals(2, effects.size)
        val superseded = (effects[0] as Effect.Update).event
        assertEquals(first.id, superseded.id)
        assertEquals(HandoffStatus.SUPERSEDED, superseded.status)
        val second = (effects[1] as Effect.Insert).event
        assertEquals(HandoffKind.HANDOFF, second.kind)
        assertEquals("CELLULAR", second.fromTransport)
        assertEquals("WIFI", second.toTransport)
        assertNotEquals(first.id, second.id)
    }

    @Test fun lossWhileWaitingForAddressesFinalizesThePreviousSwitchFirst() {
        tracker.onSnapshot(wifi())
        val first = (tracker.onSnapshot(cell(ips = emptyList())).only() as Effect.Insert).event
        val effects = tracker.onSnapshot(offline)
        assertEquals(2, effects.size)
        val finalized = (effects[0] as Effect.Update).event
        assertEquals(first.id, finalized.id)
        assertEquals(HandoffStatus.UNVERIFIED, finalized.status)
        val disconnect = (effects[1] as Effect.Insert).event
        assertEquals(HandoffKind.DISCONNECT, disconnect.kind)
        assertEquals("CELLULAR", disconnect.fromTransport)
    }

    @Test fun closingWithAnOpenDisconnectKeepsRecoveryUnknown() {
        tracker.onSnapshot(wifi())
        val open = (tracker.onSnapshot(offline).only() as Effect.Insert).event
        clock.advanceMs(10_000)
        val closed = (tracker.close().only() as Effect.Update).event
        assertEquals(open.id, closed.id)
        assertEquals(HandoffStatus.SESSION_ENDED, closed.status)
        assertEquals("NONE", closed.toTransport)
        assertNull(closed.toPrimaryIp)
        assertNull(closed.routeGapMs)
        assertEquals(clock.wall, closed.completedAtEpochMs)
        assertTrue("close is idempotent", tracker.close().isEmpty())
        assertTrue("a closed tracker ignores later snapshots", tracker.onSnapshot(cell()).isEmpty())
    }

    @Test fun closingWithNothingOpenDoesNothing() {
        tracker.onSnapshot(wifi())
        assertTrue(tracker.close().isEmpty())
    }

    @Test fun aRestartedSessionStartsFromANewBaseline() {
        tracker.onSnapshot(wifi())
        tracker.close()
        val restarted = HandoffTracker("session-2", clock, newId = { "x" })
        // The network is now cellular; nothing is inferred about what happened while tracking was off.
        assertTrue(restarted.onSnapshot(cell()).isEmpty())
    }
}
