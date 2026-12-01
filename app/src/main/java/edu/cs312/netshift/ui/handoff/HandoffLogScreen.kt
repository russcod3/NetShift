package edu.cs312.netshift.ui.handoff

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.measurement.HandoffSession
import edu.cs312.netshift.measurement.TrackingState
import edu.cs312.netshift.platform.HandoffTrackingService
import edu.cs312.netshift.ui.components.EmptyState
import edu.cs312.netshift.ui.components.InfoCard
import edu.cs312.netshift.ui.components.ScreenPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Stateful entry point: owns the notification-permission request and the foreground-service calls.
 * The service is only started from a click (or the permission result that follows one) on this visible screen.
 */
@Composable
fun HandoffLogScreen(
    events: List<HandoffEventEntity>,
    trackingState: StateFlow<TrackingState>,
    onClearLog: () -> Unit = {},
) {
    val context = LocalContext.current
    val state by trackingState.collectAsStateWithLifecycle()
    var notificationMayBeHidden by rememberSaveable { mutableStateOf(false) }
    var requestingPermission by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        requestingPermission = false
        // Denial never blocks tracking; the service still shows its required notification, it may just be hidden.
        notificationMayBeHidden = !granted
        HandoffTrackingService.start(context)
    }

    HandoffLogContent(
        events = events,
        state = state,
        notificationMayBeHidden = notificationMayBeHidden,
        startEnabled = state is TrackingState.Idle && !requestingPermission,
        onStart = {
            val needsRequest = Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            if (needsRequest) {
                requestingPermission = true
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                notificationMayBeHidden = false
                HandoffTrackingService.start(context)
            }
        },
        onStop = { HandoffTrackingService.stop(context) },
        onClearLog = onClearLog,
    )
}

/** Stateless content so UI tests can drive it with fixtures and no service or permission prompt. */
@Composable
fun HandoffLogContent(
    events: List<HandoffEventEntity>,
    state: TrackingState,
    notificationMayBeHidden: Boolean,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onClearLog: () -> Unit = {},
) {
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    // Ticks once per second, only while tracking and while the screen is at least STARTED.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state, lifecycle) {
        if (state is TrackingState.Tracking) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    nowMs = System.currentTimeMillis()
                    delay(1_000)
                }
            }
        }
    }
    val items = remember(events, state) { buildLogItems(events, state) }

    ScreenPage("Handoff log", "Follow changes between Wi-Fi and mobile data.", scrollable = false) {
        TrackingCard(state, nowMs, notificationMayBeHidden, startEnabled, onStart, onStop)
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (events.isNotEmpty()) {
                item(key = "log-actions") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirmClear = true }) { Text("Clear log") }
                    }
                }
            }
            item(key = "info") { TimingInfoCard() }
            if (events.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        "No recorded handoffs",
                        "Start tracking to log Wi-Fi and mobile data switches for up to " +
                            "${HandoffSession.DEFAULT_MAX_DURATION_MS / 60_000} minutes. " +
                            "Switches appear here as they happen.",
                    )
                }
            } else {
                items(items, key = { it.key }) { item ->
                    when (item) {
                        is LogItem.Header -> SessionHeader(item)
                        is LogItem.Event -> EventRow(item.event)
                    }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear handoff log?") },
            text = { Text("This deletes all saved handoff events. Tracking will keep running, and new events may appear afterward.") },
            confirmButton = {
                TextButton(onClick = {
                    onClearLog()
                    confirmClear = false
                }) { Text("Clear log") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TrackingCard(
    state: TrackingState,
    nowMs: Long,
    notificationMayBeHidden: Boolean,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    InfoCard {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = trackingStateDescription(state, nowMs)
            },
        ) {
            when (state) {
                TrackingState.Idle -> {
                    Text("Tracking off", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Start tracking to log network switches, even with the screen off.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                is TrackingState.Tracking -> {
                    Text("Tracking on", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Started ${formatEventTime(state.startedAtEpochMs)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Stops automatically in ${formatCountdown(remainingMs(state.endsAtEpochMs, nowMs))}",
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        }
        if (notificationMayBeHidden && state is TrackingState.Tracking) {
            Text(
                "Notifications are off, so the tracking notification may be hidden. " +
                    "Tracking still runs; use Stop tracking here to end it.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onStart, enabled = startEnabled) { Text("Start tracking") }
            OutlinedButton(onClick = onStop, enabled = state is TrackingState.Tracking) { Text("Stop tracking") }
        }
    }
}

@Composable
private fun TimingInfoCard() {
    InfoCard {
        Text("How to read this log", style = MaterialTheme.typography.titleMedium)
        Text(
            "The gap is measured between Android's network-change reports. It shows time without a default network, not whether apps lost internet or for how long. " +
                "A changed IP address alone does not prove a handoff. " +
                "NetShift does not implement classic Mobile IP.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SessionHeader(header: LogItem.Header) {
    Text(
        sessionHeaderLabel(header),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = sessionHeaderLabel(header) },
    )
}

@Composable
private fun EventRow(event: HandoffEventEntity) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = eventDescription(event) },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(handoffTitle(event), style = MaterialTheme.typography.titleMedium)
        transportSummary(event)?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatEventTime(event.detectedAtEpochMs))
        Text(
            formatEventIpChange(event),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        gapLine(event.routeGapMs)?.let { Text(it) }
        Text(
            handoffStatusLabel(event.status),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        handoffStatusExplanation(event)?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
