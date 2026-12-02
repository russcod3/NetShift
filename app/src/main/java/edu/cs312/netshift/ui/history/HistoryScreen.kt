package edu.cs312.netshift.ui.history

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import edu.cs312.netshift.data.db.entity.TestResultEntity
import edu.cs312.netshift.data.CompareModel
import edu.cs312.netshift.model.TransportKey
import edu.cs312.netshift.ui.theme.WifiMint
import edu.cs312.netshift.ui.theme.MobileGold
import edu.cs312.netshift.ui.components.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(tests: List<TestResultEntity>, comparisonCount: Int = 0,
    onResult: (String) -> Unit, onCompare: () -> Unit, onTest: () -> Unit = {},
    onRenameLocation: (String, String) -> Unit = { _, _ -> }, onClearHistory: () -> Unit = {}) {
    var prompt by rememberSaveable { mutableStateOf(false) }
    var moreInfo by rememberSaveable { mutableStateOf(false) }
    var transport by rememberSaveable { mutableStateOf("ALL") }
    var locationKey by rememberSaveable { mutableStateOf("ALL") }
    var locationMenu by remember { mutableStateOf(false) }
    var metric by rememberSaveable { mutableStateOf("DOWNLOAD") }
    var metricMenu by remember { mutableStateOf(false) }
    var trendExpanded by rememberSaveable { mutableStateOf(false) }
    var renameOpen by rememberSaveable { mutableStateOf(false) }
    var clearOpen by rememberSaveable { mutableStateOf(false) }
    var renameText by rememberSaveable { mutableStateOf("") }
    val locations = remember(tests) { tests.distinctBy { it.locationKey }.sortedBy { it.locationName } }
    val chosenLocation = locations.firstOrNull { it.locationKey == locationKey }
    LaunchedEffect(locations, locationKey) { if (locationKey != "ALL" && chosenLocation == null) locationKey = "ALL" }
    val visibleTests = remember(tests, transport, locationKey) { tests.filter { t ->
        (locationKey == "ALL" || t.locationKey == locationKey) &&
            (transport == "ALL" || (t.measuredTransport ?: t.requestedTransport) == transport)
    } }
    val metricLabel = when (metric) { "LATENCY" -> "HTTP response time"; "JITTER" -> "Response variation"; "LOSS" -> "HTTP probe failures"; else -> "Download" }
    fun metricValue(t: TestResultEntity): Double? = when (metric) { "LATENCY" -> t.latencyMedianMs; "JITTER" -> t.jitterMs; "LOSS" -> t.probeLossPercent; else -> t.downloadMbps }
    val metricUnit = when (metric) { "LATENCY", "JITTER" -> "ms"; "LOSS" -> "%"; else -> "Mbps" }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun closePrompt(action: () -> Unit = {}) {
        scope.launch { sheetState.hide(); prompt = false; action() }
    }
    ScreenPage("Test history", "Every connection has a story. Here are yours.", scrollable = false) {
        FilledTonalButton(onClick = { prompt = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text("Compare networks")
        }
        if (tests.isEmpty()) {
            EmptyState("No saved tests", "Take your first test to start a picture of your connection over time.")
            OutlinedButton(onClick = onTest) { Text("Take a test") }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL" to "All", TransportKey.WIFI to "Wi-Fi", TransportKey.CELLULAR to "Mobile").forEach { (key, label) ->
                    FilterChip(transport == key, onClick = { transport = key }, label = { Text(label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    OutlinedButton(onClick = { locationMenu = true }) { Text(chosenLocation?.locationName ?: "All locations") }
                    DropdownMenu(expanded = locationMenu, onDismissRequest = { locationMenu = false }) {
                        DropdownMenuItem(text = { Text("All locations") }, onClick = { locationKey = "ALL"; locationMenu = false })
                        locations.forEach { loc -> DropdownMenuItem(text = { Text(loc.locationName) }, onClick = { locationKey = loc.locationKey; locationMenu = false }) }
                    }
                }
                if (chosenLocation != null) TextButton(onClick = { renameText = chosenLocation.locationName; renameOpen = true }) { Text("Rename") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { clearOpen = true }) { Text("Clear") }
            }
            InfoCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("History trend", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { trendExpanded = !trendExpanded }) { Text(if (trendExpanded) "Hide" else "Show") }
                }
                if (trendExpanded) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(metricLabel, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Box {
                        TextButton(onClick = { metricMenu = true }) { Text("Metric ▾") }
                        DropdownMenu(expanded = metricMenu, onDismissRequest = { metricMenu = false }) {
                            listOf("DOWNLOAD" to "Download", "LATENCY" to "HTTP response", "JITTER" to "Variation", "LOSS" to "HTTP probe failures").forEach { (key, label) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = { metric = key; metricMenu = false })
                            }
                        }
                    }
                }
                if (trendExpanded) {
                    val points = remember(visibleTests, metric) { visibleTests.filter(CompareModel::isEligible).take(50).sortedBy { it.startedAtEpochMs } }
                    if (points.isEmpty()) Text("No eligible tests to chart yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else {
                        HistoryTrend(points, metric, ::metricValue)
                        MetricRow("Latest value", formatMetric(metricValue(points.last()), metricUnit))
                        Text("${formatTimestamp(points.first().startedAtEpochMs)} → ${formatTimestamp(points.last().startedAtEpochMs)} · ${points.size} tests",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (visibleTests.isEmpty()) EmptyState("No tests match", "Try another location or connection filter.")
            else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 12.dp)) {
                items(visibleTests, key = { it.id }) { test ->
                    Card(onClick = { onResult(test.id) }, modifier = Modifier.fillMaxWidth().animateItem(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(test.locationName, style = MaterialTheme.typography.titleMedium)
                                    Text(formatTimestamp(test.startedAtEpochMs), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
                                    Text(if ((test.measuredTransport ?: test.requestedTransport) == "WIFI") "Wi-Fi" else "Mobile",
                                        Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(formatMetric(test.downloadMbps, "Mbps"), style = MaterialTheme.typography.titleMedium)
                                    Text("Download", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(formatMetric(test.latencyMedianMs, "ms"), style = MaterialTheme.typography.titleMedium)
                                    Text("Response time", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(test.status.lowercase().replaceFirstChar { it.uppercase() } + "  ·  View result →",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            }
        }
    }
    if (prompt) {
        ModalBottomSheet(onDismissRequest = { prompt = false }, sheetState = sheetState, shape = MaterialTheme.shapes.extraLarge,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp)
                .animateContentSize(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { closePrompt() }) { Text("Close") }
                }
                ShiftyMascot(Modifier.size(128.dp), waving = true)
                Text("Compare your connections", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text(if (comparisonCount > 0) "Your saved Wi-Fi and mobile results are ready. Let’s find what works better."
                    else "Test Wi-Fi and mobile data at the same place to see them side by side.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Button(onClick = {
                    closePrompt { if (comparisonCount > 0) onCompare() else onTest() }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text(if (comparisonCount > 0) "View comparison" else "Take a test")
                }
                OutlinedButton(onClick = { moreInfo = !moreInfo }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("How comparison works")
                }
                if (moreInfo) Text(
                    "Use the same location name for both networks. Complete tests need at least 16 successful checks, 10 adjacent pairs and one second of download evidence. Pairs within 15 minutes are preferred.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { closePrompt { onCompare() } }) { Text("Open comparisons") }
            }
        }
    }
    if (renameOpen && chosenLocation != null) AlertDialog(
        onDismissRequest = { renameOpen = false }, title = { Text("Rename location") },
        text = { OutlinedTextField(renameText, { renameText = it.take(60) }, label = { Text("Location name") }, singleLine = true) },
        confirmButton = { TextButton(enabled = renameText.isNotBlank(), onClick = {
            val newName = renameText.trim(); onRenameLocation(chosenLocation.locationKey, newName)
            locationKey = newName.lowercase().replace(Regex("\\s+"), " "); renameOpen = false
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Cancel") } },
    )
    if (clearOpen) AlertDialog(
        onDismissRequest = { clearOpen = false }, title = { Text("Clear all history?") },
        text = { Text("This permanently deletes every saved test on this device.") },
        confirmButton = { TextButton(onClick = { onClearHistory(); clearOpen = false; locationKey = "ALL" }) { Text("Clear history") } },
        dismissButton = { TextButton(onClick = { clearOpen = false }) { Text("Cancel") } },
    )
}

@Composable
private fun HistoryTrend(rows: List<TestResultEntity>, metric: String, value: (TestResultEntity) -> Double?) {
    val values = rows.mapNotNull(value)
    val min = values.minOrNull() ?: 0.0
    val max = values.maxOrNull() ?: 1.0
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics {
        contentDescription = "$metric trend for ${rows.size} eligible tests. Wi-Fi is mint and mobile is gold; exact latest value is listed."
    }) {
        val range = (max - min).takeIf { it > 0.0 } ?: 1.0
        listOf(TransportKey.WIFI to WifiMint, TransportKey.CELLULAR to MobileGold).forEach { (network, color) ->
            val series = rows.filter { it.measuredTransport == network }
            val path = Path(); var started = false
            series.forEach { row ->
                val yValue = value(row) ?: return@forEach
                val index = rows.indexOf(row)
                val x = if (rows.size <= 1) size.width / 2 else index.toFloat() / (rows.size - 1) * size.width
                val y = size.height - ((yValue - min) / range).toFloat() * size.height
                if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
            }
            if (started) drawPath(path, color, style = Stroke(4.dp.toPx()))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { Text("● Wi-Fi", color = WifiMint); Text("● Mobile", color = MobileGold) }
}
