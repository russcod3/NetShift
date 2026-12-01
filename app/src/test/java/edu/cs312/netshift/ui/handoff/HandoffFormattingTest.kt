package edu.cs312.netshift.ui.handoff

import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.measurement.TrackingState
import edu.cs312.netshift.model.HandoffKind
import edu.cs312.netshift.model.HandoffStatus
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffFormattingTest {
    private fun event(
        id: String = "e",
        session: String = "s1",
        kind: String = HandoffKind.HANDOFF,
        status: String = HandoffStatus.UNVERIFIED,
        at: Long = 1_000L,
        from: String = "WIFI",
        to: String = "CELLULAR",
        fromIp: String? = "192.168.1.5",
        toIp: String? = "10.20.30.40",
        gap: Long? = null,
    ) = HandoffEventEntity(
        id = id, sessionId = session, kind = kind, status = status,
        detectedAtEpochMs = at, detectedElapsedMs = at,
        fromTransport = from, toTransport = to,
        fromPrimaryIp = fromIp, toPrimaryIp = toIp, routeGapMs = gap,
    )

    @Test fun titlesFollowKindAndTransports() {
        assertEquals("Wi-Fi to Mobile data", handoffTitle(HandoffKind.HANDOFF, "WIFI", "CELLULAR"))
        assertEquals("Mobile data to Wi-Fi", handoffTitle(HandoffKind.HANDOFF, "CELLULAR", "WIFI"))
        assertEquals("Connection lost", handoffTitle(HandoffKind.DISCONNECT, "WIFI", "NONE"))
        assertEquals("Reconnected", handoffTitle(HandoffKind.RECONNECT, "WIFI", "WIFI"))
        assertEquals("Address changed", handoffTitle(HandoffKind.IP_CHANGE, "WIFI", "WIFI"))
        assertEquals("Network changed", handoffTitle(HandoffKind.NETWORK_CHANGE, "WIFI", "WIFI"))
    }

    @Test fun unknownValuesFallBackSafely() {
        assertEquals("Network changed", handoffTitle("SOMETHING_NEW", "WIFI", "CELLULAR"))
        assertEquals("Network changed", handoffTitle(HandoffKind.HANDOFF, "WIFI", "BOGUS"))
        assertEquals("Unknown network", transportLabel(null))
        assertEquals("Offline", transportLabel("NONE"))
    }

    @Test fun transportSummaryOnlyForNonHandoffKinds() {
        assertNull(transportSummary(event(kind = HandoffKind.HANDOFF)))
        assertEquals(
            "Wi-Fi → Offline",
            transportSummary(event(kind = HandoffKind.DISCONNECT, to = "NONE")),
        )
    }

    @Test fun statusLabels() {
        assertEquals("Pending", handoffStatusLabel(HandoffStatus.PENDING))
        assertEquals("Unverified", handoffStatusLabel(HandoffStatus.UNVERIFIED))
        assertEquals("Superseded", handoffStatusLabel(HandoffStatus.SUPERSEDED))
        assertEquals("Session ended", handoffStatusLabel(HandoffStatus.SESSION_ENDED))
        assertEquals("Unknown status", handoffStatusLabel("RECOVERED_LATER"))
    }

    @Test fun ipTextUsesUnavailableForMissingValues() {
        assertEquals("1.2.3.4 → 5.6.7.8", formatIpChange("1.2.3.4", "5.6.7.8"))
        assertEquals("Unavailable → 5.6.7.8", formatIpChange(null, "5.6.7.8"))
        assertEquals("1.2.3.4 → Unavailable", formatIpChange("1.2.3.4", " "))
    }

    @Test fun gapIsHiddenUnlessPositive() {
        assertNull(formatGap(null))
        assertNull(formatGap(0))
        assertNull(formatGap(-5))
        assertNull(gapLine(0))
        assertEquals("Time without a default network: 450 ms", gapLine(450))
    }

    @Test fun gapFormatsMillisecondsSecondsAndMinutes() {
        assertEquals("1 ms", formatGap(1))
        assertEquals("999 ms", formatGap(999))
        assertEquals("1.0 s", formatGap(1_000))
        assertEquals("2.3 s", formatGap(2_345))
        assertEquals("59.9 s", formatGap(59_999))
        assertEquals("1 min 0 s", formatGap(60_000))
        assertEquals("2 min 5 s", formatGap(125_000))
    }

    @Test fun countdownRoundsUpAndNeverGoesNegative() {
        assertEquals("10:00", formatCountdown(600_000))
        assertEquals("9:59", formatCountdown(599_000))
        assertEquals("1:00", formatCountdown(59_001))
        assertEquals("0:01", formatCountdown(1))
        assertEquals("0:00", formatCountdown(0))
        assertEquals("0:00", formatCountdown(-5_000))
        assertEquals("0:09", formatCountdown(8_001))
    }

    @Test fun remainingTimeIsClampedAtZero() {
        assertEquals(30_000L, remainingMs(endsAtEpochMs = 100_000, nowEpochMs = 70_000))
        assertEquals(0L, remainingMs(endsAtEpochMs = 100_000, nowEpochMs = 120_000))
    }

    @Test fun eventTimeIncludesSeconds() {
        assertEquals(
            "Jan 1, 12:00:07 AM",
            formatEventTime(7_000L, ZoneOffset.UTC, Locale.US),
        )
    }

    @Test fun headersSeparateSessionsAndKeepNewestFirstOrder() {
        val events = listOf(
            event(id = "a", session = "s2", at = 9_000),
            event(id = "b", session = "s2", at = 8_000),
            event(id = "c", session = "s1", at = 3_000),
            event(id = "d", session = "s1", at = 2_000),
        )
        val items = buildLogItems(events, TrackingState.Idle)
        assertEquals(6, items.size)
        val first = items[0] as LogItem.Header
        assertEquals("s2", first.sessionId)
        assertEquals(8_000L, first.firstShownEventAtEpochMs)
        assertNull(first.startedAtEpochMs)
        assertEquals("a", (items[1] as LogItem.Event).event.id)
        assertEquals("b", (items[2] as LogItem.Event).event.id)
        assertEquals("s1", (items[3] as LogItem.Header).sessionId)
        assertEquals("d", (items[5] as LogItem.Event).event.id)
        assertEquals(items.size, items.map { it.key }.toSet().size)
    }

    @Test fun nonAdjacentRunsOfTheSameSessionGetOwnHeaders() {
        val events = listOf(
            event(id = "a", session = "s1", at = 9_000),
            event(id = "b", session = "s2", at = 8_000),
            event(id = "c", session = "s1", at = 7_000),
        )
        assertEquals(3, buildLogItems(events, TrackingState.Idle).count { it is LogItem.Header })
    }

    @Test fun activeSessionHeaderShowsRealStartTime() {
        val events = listOf(event(id = "a", session = "live", at = 9_000), event(id = "b", session = "old", at = 2_000))
        val active = TrackingState.Tracking("live", startedAtEpochMs = 5_000, endsAtEpochMs = 605_000)
        val headers = buildLogItems(events, active).filterIsInstance<LogItem.Header>()
        assertEquals(5_000L, headers[0].startedAtEpochMs)
        assertNull(headers[1].startedAtEpochMs)
        assertEquals("Session started T5000", sessionHeaderLabel(headers[0]) { "T$it" })
        assertEquals("Session · first change T2000", sessionHeaderLabel(headers[1]) { "T$it" })
    }

    @Test fun emptyEventListHasNoItems() {
        assertTrue(buildLogItems(emptyList(), TrackingState.Idle).isEmpty())
    }

    @Test fun spokenDescriptionCoversTitleIpGapAndStatus() {
        val text = eventDescription(
            event(gap = 2_300, toIp = null, status = HandoffStatus.SUPERSEDED),
        ) { "T$it" }
        assertTrue(text.startsWith("Wi-Fi to Mobile data. T1000."))
        assertTrue(text.contains("IP address before 192.168.1.5, after Unavailable."))
        assertTrue(text.contains("Time without a default network: 2.3 s."))
        assertTrue(text.endsWith("Status: Superseded"))
        assertTrue(!eventDescription(event(gap = null)) { "T$it" }.contains("Time without a default network"))
    }

    @Test fun trackingDescriptionReportsStateAndCountdown() {
        assertEquals("Tracking is off.", trackingStateDescription(TrackingState.Idle, 0))
        val on = TrackingState.Tracking("s", startedAtEpochMs = 1_000, endsAtEpochMs = 61_000)
        assertEquals(
            "Tracking is on. Started T1000. Stops automatically in 0:30.",
            trackingStateDescription(on, nowEpochMs = 31_000) { "T$it" },
        )
    }
}
