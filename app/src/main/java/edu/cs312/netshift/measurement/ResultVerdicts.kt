package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.db.entity.TestResultEntity
import edu.cs312.netshift.model.MeasurementConfig
import edu.cs312.netshift.model.TestStatus
import org.json.JSONArray

/** Re-evaluate older verdicts from their saved evidence without changing the measurements or history. */
object ResultVerdicts {
    fun forResult(row: TestResultEntity): VerdictSet? {
        val saved = MeasurementJson.parseActivityVerdicts(row.activityVerdictsJson)
        if (saved?.rulesVersion == VerdictRules.VERSION || row.profileId != MeasurementConfig.PROFILE_ID) return saved
        val flags = try {
            val values = JSONArray(row.qualityFlagsJson)
            (0 until values.length()).map { values.getString(it) }.toSet()
        } catch (_: Exception) { return null }
        return VerdictEvaluator.evaluate(VerdictInput(
            completed = row.status == TestStatus.COMPLETE && row.failureReason == null,
            probeCountPlanned = row.probeCountPlanned, probeCountAttempted = row.probeCountAttempted,
            probeCountSucceeded = row.probeCountSucceeded, probeCountFailed = row.probeCountFailed,
            jitterPairCount = row.jitterPairCount, latencyMedianMs = row.latencyMedianMs, jitterMs = row.jitterMs,
            downloadBodyDurationMs = row.downloadBodyDurationMs, downloadMbps = row.downloadMbps, qualityFlags = flags,
            downloadBytes = row.downloadBytes, downloadWallDurationMs = row.downloadWallDurationMs,
            downloadStopReason = row.downloadStopReason,
        ))
    }
}
