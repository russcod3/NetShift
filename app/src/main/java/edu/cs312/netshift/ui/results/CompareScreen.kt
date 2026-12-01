package edu.cs312.netshift.ui.results

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import edu.cs312.netshift.data.LocationComparison
import edu.cs312.netshift.data.MetricPair
import edu.cs312.netshift.data.CompareModel
import edu.cs312.netshift.data.db.entity.TestResultEntity
import edu.cs312.netshift.model.TransportKey
import kotlin.math.abs
import edu.cs312.netshift.ui.components.*
import edu.cs312.netshift.ui.theme.WifiMint
import edu.cs312.netshift.ui.theme.MobileGold

@Composable
fun CompareScreen(comparisons: List<LocationComparison> = emptyList(), tests: List<TestResultEntity> = emptyList(), onTest: () -> Unit = {}) {
    val completed = remember(tests) { tests.filter(CompareModel::isCompletedForComparison) }
    val wifiRuns = completed.filter { it.measuredTransport == TransportKey.WIFI }
    val allMobileRuns = completed.filter { it.measuredTransport == TransportKey.CELLULAR }
    var wifiId by remember { mutableStateOf<String?>(null) }
    var mobileId by remember { mutableStateOf<String?>(null) }
    var wifiMenu by remember { mutableStateOf(false) }
    var mobileMenu by remember { mutableStateOf(false) }
    val preferredWifiId = comparisons.firstOrNull()?.wifi?.id
    val wifi = wifiRuns.firstOrNull { it.id == wifiId }
        ?: wifiRuns.firstOrNull { it.id == preferredWifiId }
        ?: wifiRuns.firstOrNull()
    val mobileRuns = allMobileRuns.filter { wifi != null && it.locationKey == wifi.locationKey && it.profileId == wifi.profileId }
    val preferredMobileId = wifi?.let { chosen ->
        comparisons.firstOrNull { it.locationKey == chosen.locationKey && it.wifi.profileId == chosen.profileId }?.cellular?.id
    }
    val mobile = mobileRuns.firstOrNull { it.id == mobileId }
        ?: mobileRuns.firstOrNull { it.id == preferredMobileId }
        ?: mobileRuns.firstOrNull()
    ScreenPage("Compare networks", "Compare Wi-Fi and mobile at the same place.") {
        if (wifi == null) {
            EmptyState("No completed Wi-Fi test", "Save a completed Wi-Fi test to start a comparison.")
            Button(onClick = onTest, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Take a test") }
        } else {
            InfoCard {
                Text("Choose saved tests", style = MaterialTheme.typography.titleLarge)
                Box {
                    OutlinedButton(onClick = { wifiMenu = true }) {
                        Text("Wi-Fi · ${wifi.probeCountSucceeded}/${wifi.probeCountAttempted} · ${formatTimestamp(wifi.startedAtEpochMs)}")
                    }
                    DropdownMenu(wifiMenu, { wifiMenu = false }) {
                        wifiRuns.forEach { run ->
                            DropdownMenuItem(
                                text = { Text("${run.locationName} · ${run.probeCountSucceeded}/${run.probeCountAttempted} checks · ${formatTimestamp(run.startedAtEpochMs)}") },
                                onClick = { wifiId = run.id; mobileId = null; wifiMenu = false },
                            )
                        }
                    }
                }
                Box {
                    OutlinedButton(onClick = { mobileMenu = true }, enabled = mobileRuns.isNotEmpty()) {
                        Text(mobile?.let { "Mobile · ${it.probeCountSucceeded}/${it.probeCountAttempted} · ${formatTimestamp(it.startedAtEpochMs)}" } ?: "Mobile · Select matching test")
                    }
                    DropdownMenu(mobileMenu, { mobileMenu = false }) {
                        mobileRuns.forEach { run ->
                            DropdownMenuItem(
                                text = { Text("${run.locationName} · ${run.probeCountSucceeded}/${run.probeCountAttempted} checks · ${formatTimestamp(run.startedAtEpochMs)}") },
                                onClick = { mobileId = run.id; mobileMenu = false },
                            )
                        }
                    }
                }
                if (mobileRuns.isEmpty()) {
                    val message = when {
                        allMobileRuns.isEmpty() -> "No completed mobile test is saved yet."
                        allMobileRuns.none { it.locationKey == wifi.locationKey } -> "No completed mobile test for ${wifi.locationName}. Save a mobile test at this location to compare it."
                        else -> "No completed mobile test for ${wifi.locationName} with this test setup."
                    }
                    Text(message)
                    Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text("Take a mobile test") }
                } else if (mobile != null) {
                    val gap = abs(wifi.startedAtEpochMs - mobile.startedAtEpochMs)
                    val pair = LocationComparison(wifi.locationKey, wifi.locationName, wifi, mobile, gap, gap <= CompareModel.PREFERRED_GAP_MS)
                    ComparisonCard(pair)
                }
            }
        }
        Text("These are HTTP measurements. Upload speed is not tested.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ComparisonCard(pair: LocationComparison) {
    Text(pair.locationName, style = MaterialTheme.typography.titleLarge)
    Text("Wi-Fi · ${pair.wifi.probeCountSucceeded} of ${pair.wifi.probeCountAttempted} HTTP checks succeeded · ${formatTimestamp(pair.wifi.startedAtEpochMs)}\nMobile · ${pair.cellular.probeCountSucceeded} of ${pair.cellular.probeCountAttempted} HTTP checks succeeded · ${formatTimestamp(pair.cellular.startedAtEpochMs)}")
    if (!pair.withinPreferredGap) Text("More than 15 minutes apart; conditions may have changed.", color = MaterialTheme.colorScheme.tertiary)
    ComparisonMetric("Download", pair.downloadMbps, "Mbps", false)
    ComparisonMetric("HTTP response time", pair.latencyMs, "ms", true)
    ComparisonMetric("Response variation", pair.jitterMs, "ms", true)
    ComparisonMetric("HTTP probe failure rate", pair.probeLossPercent, "%", true)
}
@Composable
private fun ComparisonMetric(label: String, pair: MetricPair, unit: String, lowerBetter: Boolean) {
    val largest = maxOf(pair.wifi ?: 0.0, pair.cellular ?: 0.0).coerceAtLeast(.001)
    Text(label, style = MaterialTheme.typography.titleMedium)
    listOf(Triple("Wi-Fi", pair.wifi, WifiMint), Triple("Mobile", pair.cellular, MobileGold)).forEach { (name,value,color) ->
        val fraction by animateFloatAsState(((value ?: 0.0) / largest).toFloat(), tween(650), label = "Comparison bar")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(formatMetric(value, unit).replace("Unavailable", "Not available"), style = MaterialTheme.typography.bodyMedium)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (value != null) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f,1f)).fillMaxHeight().background(color))
        }
    }
    Text(if (lowerBetter) "Lower is better" else "Higher is better",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
