package edu.cs312.netshift.ui

import edu.cs312.netshift.model.NetworkTransport.*
import org.junit.Assert.*
import org.junit.Test

class ConnectionChangeTrackerTest {
    @Test fun startupAndRepeatedMetadataUpdatesDoNotShowPopups() {
        val tracker = ConnectionChangeTracker()
        listOf(UNKNOWN, NONE, WIFI, WIFI, WIFI).forEach { assertNull(tracker.update(it)) }
    }

    @Test fun bothDirectionsAreReportedAcrossTransientOfflineStates() {
        val tracker = ConnectionChangeTracker()
        assertNull(tracker.update(WIFI))
        assertNull(tracker.update(NONE))
        assertNull(tracker.update(UNKNOWN))
        assertEquals(CELLULAR, tracker.update(CELLULAR))
        assertNull(tracker.update(CELLULAR))
        assertNull(tracker.update(NONE))
        assertEquals(WIFI, tracker.update(WIFI))
    }

    @Test fun anOfflineReconnectToTheSameTransportIsNotAChange() {
        val tracker = ConnectionChangeTracker()
        assertNull(tracker.update(CELLULAR))
        assertNull(tracker.update(NONE))
        assertNull(tracker.update(VPN))
        assertNull(tracker.update(CELLULAR))
    }
}
