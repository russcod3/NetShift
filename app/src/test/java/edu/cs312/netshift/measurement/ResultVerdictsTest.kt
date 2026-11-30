package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.db.entity.TestResultEntity
import org.junit.Assert.*
import org.junit.Test

class ResultVerdictsTest {
    private fun oldFastResult(): TestResultEntity {
        val old = VerdictSet(1, ActivityType.values().map {
            ActivityVerdict(it, VerdictLevel.UNKNOWN, null, "The download sample was shorter than one second.", "Old verdict")
        })
        return TestResultEntity(
            startedAtEpochMs = 1, requestedTransport = "WIFI", measuredTransport = "WIFI", status = "COMPLETE",
            probeCountAttempted = 20, probeCountSucceeded = 20, jitterPairCount = 19,
            latencyMedianMs = 25.0, jitterMs = 4.0, probeLossPercent = 0.0,
            downloadBytes = 18_000_000, downloadBodyDurationMs = 250.0, downloadWallDurationMs = 400,
            downloadMbps = 576.0, downloadStopReason = "BYTE_LIMIT", qualityFlagsJson = "[\"SHORT_DOWNLOAD\"]",
            verdictRulesVersion = 1, activityVerdictsJson = MeasurementJson.activityVerdicts(old),
        )
    }

    @Test fun anOldSavedFastTestGetsQualifiedEstimatesWithoutRewritingHistory() {
        val original = oldFastResult()
        val jsonBefore = original.activityVerdictsJson
        val updated = ResultVerdicts.forResult(original)!!
        assertEquals(2, updated.rulesVersion)
        assertTrue(updated.activities.all { it.level == VerdictLevel.GOOD })
        assertNotNull(updated.confidenceNote)
        assertEquals(jsonBefore, original.activityVerdictsJson)
        assertEquals(1, original.verdictRulesVersion)
    }

    @Test fun incompleteAndMalformedOldEvidenceDoesNotBecomeAnUnqualifiedVerdict() {
        assertTrue(ResultVerdicts.forResult(oldFastResult().copy(downloadBytes = 1_000))!!
            .activities.all { it.level == VerdictLevel.UNKNOWN })
        assertNull(ResultVerdicts.forResult(oldFastResult().copy(qualityFlagsJson = "broken")))
    }
}
