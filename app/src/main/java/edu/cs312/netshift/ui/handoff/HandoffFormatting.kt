package edu.cs312.netshift.ui.handoff

import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.measurement.TrackingState
import edu.cs312.netshift.model.HandoffKind
import edu.cs312.netshift.model.HandoffStatus
import edu.cs312.netshift.model.NetworkTransport
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Pure formatting helpers for the Handoffs screen. No Android or Compose types, so they run in JVM unit tests.
 * Timing shown here comes from system connectivity callbacks, never from packet-level measurement.
 */

const val UNAVAILABLE_TEXT = "Unavailable"

/** Display name for a stored transport value; unknown or missing values fall back to a neutral label. */
fun transportLabel(stored: String?): String =
    NetworkTransport.entries.firstOrNull { it.name == stored }?.displayName ?: "Unknown network"

/** Readable event title from the kind plus transports, e.g. "Wi-Fi to Mobile data". */
fun handoffTitle(kind: String, fromTransport: String?, toTransport: String?): String = when (kind) {
    HandoffKind.HANDOFF ->
        if (isKnownTransport(fromTransport) && isKnownTransport(toTransport)) {
            "${transportLabel(fromTransport)} to ${transportLabel(toTransport)}"
        } else {
            "Network changed"
        }
    HandoffKind.DISCONNECT -> "Connection lost"
    HandoffKind.RECONNECT -> "Reconnected"
    HandoffKind.IP_CHANGE -> "Address changed"
    HandoffKind.NETWORK_CHANGE -> "Network changed"
    else -> "Network changed"
}

fun handoffTitle(event: HandoffEventEntity): String = handoffTitle(event.kind, event.fromTransport, event.toTransport)

private fun isKnownTransport(stored: String?) = NetworkTransport.entries.any { it.name == stored }

/** "Wi-Fi → Offline" style line, shown for events whose title does not already name both transports. */
fun transportSummary(event: HandoffEventEntity): String? =
    if (event.kind == HandoffKind.HANDOFF) null
    else "${transportLabel(event.fromTransport)} → ${transportLabel(event.toTransport)}"

fun handoffStatusLabel(status: String): String = when (status) {
    HandoffStatus.PENDING -> "Pending"
    HandoffStatus.UNVERIFIED -> "Unverified"
    HandoffStatus.SUPERSEDED -> "Superseded"
    HandoffStatus.SESSION_ENDED -> "Session ended"
    else -> "Unknown status"
}

fun formatIp(ip: String?): String = ip?.takeIf { it.isNotBlank() } ?: UNAVAILABLE_TEXT

fun formatIpChange(from: String?, to: String?): String = "${formatIp(from)} → ${formatIp(to)}"

/** Address-change rows show the complete sets; other events keep their concise primary-IP summary. */
fun formatEventIpChange(event: HandoffEventEntity): String {
    if (event.kind != HandoffKind.IP_CHANGE) return formatIpChange(event.fromPrimaryIp, event.toPrimaryIp)
    val before = parseIpAddresses(event.fromIpAddressesJson).ifEmpty { listOf(formatIp(event.fromPrimaryIp)) }
    val after = parseIpAddresses(event.toIpAddressesJson).ifEmpty { listOf(formatIp(event.toPrimaryIp)) }
    return "Before: ${before.joinToString(", ")}\nAfter: ${after.joinToString(", ")}"
}

private fun parseIpAddresses(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { index ->
            array.optString(index).takeIf { it.isNotBlank() && it != "null" }
        }
    }
        .getOrDefault(emptyList())
}

/**
 * Offline gap text, or null when there is nothing to show (null or not greater than zero).
 * This is the callback-observed route gap, not a packet-level outage.
 */
fun formatGap(routeGapMs: Long?): String? {
    val ms = routeGapMs ?: return null
    if (ms <= 0L) return null
    return when {
        ms < 1_000L -> "$ms ms"
        ms < 60_000L -> "${ms / 1_000}.${(ms % 1_000) / 100} s"
        else -> "${ms / 60_000} min ${(ms % 60_000) / 1_000} s"
    }
}

fun gapLine(routeGapMs: Long?): String? = formatGap(routeGapMs)?.let { "Time without a default network: $it" }

fun handoffStatusExplanation(event: HandoffEventEntity): String? =
    if (event.status == HandoffStatus.SESSION_ENDED && event.kind == HandoffKind.DISCONNECT) {
        "Tracking ended before a return network was recorded."
    } else null

/** Remaining time as m:ss, rounded up to whole seconds and never negative. */
fun formatCountdown(remainingMs: Long): String {
    val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1_000L
    return "${totalSeconds / 60}:${(totalSeconds % 60).toString().padStart(2, '0')}"
}

fun remainingMs(endsAtEpochMs: Long, nowEpochMs: Long): Long = (endsAtEpochMs - nowEpochMs).coerceAtLeast(0L)

/** Timestamp with seconds, so changes a few seconds apart stay distinguishable. */
fun formatEventTime(
    epochMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = DateTimeFormatter.ofPattern("MMM d, h:mm:ss a", locale).withZone(zone).format(Instant.ofEpochMilli(epochMs))

/** One row of the log list: a session header or an event. Newest first. */
sealed interface LogItem {
    val key: String

    data class Header(
        val sessionId: String,
        /** Real start time, known only for the session that is tracking right now. */
        val startedAtEpochMs: Long?,
        /** Time of the newest event in this run of rows; used when the start time was not stored. */
        val firstShownEventAtEpochMs: Long,
    ) : LogItem {
        override val key: String get() = "header:$sessionId:$firstShownEventAtEpochMs"
    }

    data class Event(val event: HandoffEventEntity) : LogItem {
        override val key: String get() = "event:${event.id}"
    }
}

/**
 * Inserts a header before each run of events that share a sessionId. Input must already be newest first.
 * Runs are consecutive, so two sessions never merge under one header.
 */
fun buildLogItems(events: List<HandoffEventEntity>, tracking: TrackingState): List<LogItem> {
    val items = mutableListOf<LogItem>()
    val active = tracking as? TrackingState.Tracking
    var index = 0
    while (index < events.size) {
        val sessionId = events[index].sessionId
        var end = index
        while (end < events.size && events[end].sessionId == sessionId) end++
        val run = events.subList(index, end)
        // The run is newest first, so its oldest event is last.
        val oldestInRun = run.minOf { it.detectedAtEpochMs }
        items += LogItem.Header(
            sessionId = sessionId,
            startedAtEpochMs = active?.takeIf { it.sessionId == sessionId }?.startedAtEpochMs,
            firstShownEventAtEpochMs = oldestInRun,
        )
        run.forEach { items += LogItem.Event(it) }
        index = end
    }
    return items
}

/** Header text. The store does not keep session start times, so ended sessions are labelled by their first event. */
fun sessionHeaderLabel(header: LogItem.Header, format: (Long) -> String = ::formatEventTime): String =
    if (header.startedAtEpochMs != null) "Session started ${format(header.startedAtEpochMs)}"
    else "Session · first change ${format(header.firstShownEventAtEpochMs)}"

/** Spoken description for one event row. */
fun eventDescription(event: HandoffEventEntity, format: (Long) -> String = ::formatEventTime): String = buildString {
    append(handoffTitle(event)).append(". ")
    append(format(event.detectedAtEpochMs)).append(". ")
    if (event.kind == HandoffKind.IP_CHANGE) {
        append("IP address lists changed. ${formatEventIpChange(event)}. ")
    } else {
        append("IP address before ${formatIp(event.fromPrimaryIp)}, after ${formatIp(event.toPrimaryIp)}. ")
    }
    gapLine(event.routeGapMs)?.let { append(it).append(". ") }
    handoffStatusExplanation(event)?.let { append(it).append(". ") }
    append("Status: ").append(handoffStatusLabel(event.status))
}

fun trackingStateDescription(
    state: TrackingState,
    nowEpochMs: Long,
    format: (Long) -> String = ::formatEventTime,
): String = when (state) {
    TrackingState.Idle -> "Tracking is off."
    is TrackingState.Tracking ->
        "Tracking is on. Started ${format(state.startedAtEpochMs)}. " +
            "Stops automatically in ${formatCountdown(remainingMs(state.endsAtEpochMs, nowEpochMs))}."
}
