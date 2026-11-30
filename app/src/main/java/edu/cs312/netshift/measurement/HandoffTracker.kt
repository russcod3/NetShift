package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.model.HandoffKind
import edu.cs312.netshift.model.HandoffStatus
import edu.cs312.netshift.model.HandoffTimingQuality
import edu.cs312.netshift.model.NetworkSnapshot
import edu.cs312.netshift.model.NetworkTransport
import java.util.UUID

/**
 * Pure default-route transition state machine for one tracking session (no Android types, no I/O).
 *
 * Feed it the ordered snapshots from the default-network observer; it returns the database rows to
 * insert or update. The caller must serialize calls (one consumer). Create a new tracker per session:
 * the first complete snapshot is only a baseline, so a restart never invents a transition.
 *
 * Timing is callback-only: [HandoffEventEntity.routeGapMs] is the observed absence of any default
 * network, and no probe-based interruption time is claimed (observedInterruptionMs stays null).
 */
class HandoffTracker(
    val sessionId: String,
    private val clock: MonotonicClock,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val encodeIps: (List<String>) -> String = { MeasurementJson.stringList(it) },
) {
    sealed interface Effect {
        val event: HandoffEventEntity
        data class Insert(override val event: HandoffEventEntity) : Effect
        data class Update(override val event: HandoffEventEntity) : Effect
    }

    private data class Route(
        val handle: Long?,
        val transport: NetworkTransport,
        val ips: List<String>,
        val validated: Boolean,
    )

    /** A switch row whose new addresses have not arrived yet. */
    private class Awaiting(val event: HandoffEventEntity, val arrivedElapsedMs: Long)

    private var current: Route? = null
    private var openDisconnect: HandoffEventEntity? = null
    private var awaiting: Awaiting? = null
    private var closed = false

    /** Handles one default-network snapshot. Incomplete snapshots (unknown transport/unavailable) are ignored. */
    fun onSnapshot(snapshot: NetworkSnapshot): List<Effect> {
        if (closed || snapshot.unavailableReason != null) return emptyList()
        return when (snapshot.transport) {
            NetworkTransport.UNKNOWN -> emptyList()
            NetworkTransport.NONE -> onLost()
            else -> onRoute(
                Route(snapshot.networkHandle, snapshot.transport, snapshot.ipAddresses, snapshot.isValidated),
            )
        }
    }

    /**
     * Call periodically (about once per second). A switch whose new addresses did not arrive within
     * [IP_WAIT_MS] is finalized with those fields left unavailable rather than guessed.
     */
    fun settle(): List<Effect> {
        val waiting = awaiting ?: return emptyList()
        if (elapsedMs() - waiting.arrivedElapsedMs < IP_WAIT_MS) return emptyList()
        awaiting = null
        return listOf(Effect.Update(waiting.event.copy(status = HandoffStatus.UNVERIFIED, completedAtEpochMs = clock.wallMs())))
    }

    /** Ends the session: open rows are closed without fabricating a recovery time or a new IP. */
    fun close(): List<Effect> {
        if (closed) return emptyList()
        closed = true
        val effects = mutableListOf<Effect>()
        val wall = clock.wallMs()
        awaiting?.let {
            effects += Effect.Update(it.event.copy(status = HandoffStatus.UNVERIFIED, completedAtEpochMs = wall))
        }
        openDisconnect?.let {
            effects += Effect.Update(it.copy(status = HandoffStatus.SESSION_ENDED, completedAtEpochMs = wall))
        }
        awaiting = null
        openDisconnect = null
        current = null
        return effects
    }

    private fun onLost(): List<Effect> {
        val route = current ?: return emptyList() // offline at start, or a duplicate loss
        val effects = mutableListOf<Effect>()
        awaiting?.let {
            effects += Effect.Update(it.event.copy(status = HandoffStatus.UNVERIFIED, completedAtEpochMs = clock.wallMs()))
            awaiting = null
        }
        val event = HandoffEventEntity(
            id = newId(),
            sessionId = sessionId,
            kind = HandoffKind.DISCONNECT,
            status = HandoffStatus.PENDING,
            detectedAtEpochMs = clock.wallMs(),
            detectedElapsedMs = elapsedMs(),
            fromTransport = route.transport.name,
            toTransport = NetworkTransport.NONE.name,
            fromNetworkHandle = route.handle,
            fromIpAddressesJson = ipsJson(route),
            fromPrimaryIp = route.ips.firstOrNull(),
            fromValidated = route.validated,
            timingQuality = HandoffTimingQuality.CALLBACK_ONLY,
        )
        openDisconnect = event
        current = null
        effects += Effect.Insert(event)
        return effects
    }

    private fun onRoute(route: Route): List<Effect> {
        val effects = mutableListOf<Effect>()
        val gap = openDisconnect
        val previous = current
        val wall = clock.wallMs()
        val elapsed = elapsedMs()

        when {
            // A default network returned after an offline gap: complete the same row.
            gap != null -> {
                openDisconnect = null
                val done = route.ips.isNotEmpty()
                val event = gap.copy(
                    kind = kindFor(gap.fromTransport, route.transport, afterGap = true),
                    status = if (done) HandoffStatus.UNVERIFIED else HandoffStatus.PENDING,
                    toAvailableAtEpochMs = wall,
                    completedAtEpochMs = if (done) wall else null,
                    toTransport = route.transport.name,
                    toNetworkHandle = route.handle,
                    toIpAddressesJson = ipsJson(route),
                    toPrimaryIp = route.ips.firstOrNull(),
                    toValidated = route.validated,
                    routeGapMs = (elapsed - gap.detectedElapsedMs).coerceAtLeast(0),
                )
                effects += Effect.Update(event)
                if (!done) awaiting = Awaiting(event, elapsed)
                current = route
            }

            // First complete snapshot of the session: baseline only, never a transition.
            previous == null -> current = route

            // New default handle while the old one was still default (overlap): direct switch.
            isNewRoute(previous, route) -> {
                supersedeAwaiting(effects, wall)
                val done = route.ips.isNotEmpty()
                val event = HandoffEventEntity(
                    id = newId(),
                    sessionId = sessionId,
                    kind = kindFor(previous.transport.name, route.transport, afterGap = false),
                    status = if (done) HandoffStatus.UNVERIFIED else HandoffStatus.PENDING,
                    detectedAtEpochMs = wall,
                    detectedElapsedMs = elapsed,
                    toAvailableAtEpochMs = wall,
                    completedAtEpochMs = if (done) wall else null,
                    fromTransport = previous.transport.name,
                    toTransport = route.transport.name,
                    fromNetworkHandle = previous.handle,
                    toNetworkHandle = route.handle,
                    fromIpAddressesJson = ipsJson(previous),
                    toIpAddressesJson = ipsJson(route),
                    fromPrimaryIp = previous.ips.firstOrNull(),
                    toPrimaryIp = route.ips.firstOrNull(),
                    fromValidated = previous.validated,
                    toValidated = route.validated,
                    routeGapMs = 0, // observed by callbacks: the new default arrived before the old one was lost
                    timingQuality = HandoffTimingQuality.CALLBACK_ONLY,
                )
                effects += Effect.Insert(event)
                if (!done) awaiting = Awaiting(event, elapsed)
                current = route
            }

            // Same default handle: late addresses for a pending switch, or an address-set change.
            else -> {
                current = route
                val waiting = awaiting
                if (waiting != null && waiting.event.toNetworkHandle == route.handle) {
                    if (route.ips.isNotEmpty()) {
                        awaiting = null
                        effects += Effect.Update(
                            waiting.event.copy(
                                status = HandoffStatus.UNVERIFIED,
                                completedAtEpochMs = wall,
                                toIpAddressesJson = ipsJson(route),
                                toPrimaryIp = route.ips.firstOrNull(),
                                toValidated = route.validated,
                            ),
                        )
                    }
                } else if (previous.ips.isNotEmpty() && route.ips.isNotEmpty() &&
                    previous.ips.toSet() != route.ips.toSet()
                ) {
                    effects += Effect.Insert(
                        HandoffEventEntity(
                            id = newId(),
                            sessionId = sessionId,
                            kind = HandoffKind.IP_CHANGE,
                            status = HandoffStatus.UNVERIFIED,
                            detectedAtEpochMs = wall,
                            detectedElapsedMs = elapsed,
                            completedAtEpochMs = wall,
                            fromTransport = previous.transport.name,
                            toTransport = route.transport.name,
                            fromNetworkHandle = previous.handle,
                            toNetworkHandle = route.handle,
                            fromIpAddressesJson = ipsJson(previous),
                            toIpAddressesJson = ipsJson(route),
                            fromPrimaryIp = previous.ips.firstOrNull(),
                            toPrimaryIp = route.ips.firstOrNull(),
                            fromValidated = previous.validated,
                            toValidated = route.validated,
                            timingQuality = HandoffTimingQuality.CALLBACK_ONLY,
                        ),
                    )
                }
            }
        }
        return effects
    }

    private fun supersedeAwaiting(effects: MutableList<Effect>, wall: Long) {
        val waiting = awaiting ?: return
        awaiting = null
        effects += Effect.Update(waiting.event.copy(status = HandoffStatus.SUPERSEDED, completedAtEpochMs = wall))
    }

    private fun isNewRoute(previous: Route, route: Route): Boolean =
        route.handle != previous.handle || (route.handle == null && route.transport != previous.transport)

    private fun kindFor(from: String, to: NetworkTransport, afterGap: Boolean): String {
        val wifiCell = setOf(NetworkTransport.WIFI.name, NetworkTransport.CELLULAR.name)
        return when {
            from != to.name && from in wifiCell && to.name in wifiCell -> HandoffKind.HANDOFF
            afterGap && from == to.name -> HandoffKind.RECONNECT
            else -> HandoffKind.NETWORK_CHANGE
        }
    }

    private fun ipsJson(route: Route): String? = route.ips.takeIf { it.isNotEmpty() }?.let(encodeIps)

    private fun elapsedMs(): Long = clock.nowNs() / 1_000_000

    companion object {
        /** How long a switch waits for the new network's addresses before they are recorded as unavailable. */
        const val IP_WAIT_MS = 3_000L
    }
}
