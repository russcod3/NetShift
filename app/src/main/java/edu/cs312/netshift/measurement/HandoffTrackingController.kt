package edu.cs312.netshift.measurement

import edu.cs312.netshift.model.NetworkSnapshot
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface TrackingState {
    data object Idle : TrackingState
    data class Tracking(
        val sessionId: String,
        val startedAtEpochMs: Long,
        val endsAtEpochMs: Long,
    ) : TrackingState
}

/**
 * App-wide owner of the single handoff tracking session. The service and the future UI both go through
 * this class. [observeNetwork] is called once per session and collected only while that session runs,
 * so the default-network callback is registered once and released when the session ends.
 */
class HandoffTrackingController(
    private val scope: CoroutineScope,
    private val observeNetwork: () -> Flow<NetworkSnapshot>,
    private val store: HandoffStore,
    private val clock: MonotonicClock,
    private val maxDurationMs: Long = HandoffSession.DEFAULT_MAX_DURATION_MS,
    private val newSessionId: () -> String = { UUID.randomUUID().toString() },
    private val log: (String, Throwable) -> Unit = { _, _ -> },
) {
    private val lock = Any()
    private var session: HandoffSession? = null
    private val _state = MutableStateFlow<TrackingState>(TrackingState.Idle)
    val state: StateFlow<TrackingState> = _state.asStateFlow()

    /** Starts a session. Returns false (no-op) while one is already active. Never blocks. */
    fun start(): Boolean = synchronized(lock) {
        if (session != null) return false
        val sessionId = newSessionId()
        val next = HandoffSession(
            sessionId = sessionId,
            snapshots = observeNetwork(),
            clock = clock,
            store = store,
            maxDurationMs = maxDurationMs,
            log = log,
        )
        val now = clock.wallMs()
        session = next
        _state.value = TrackingState.Tracking(sessionId, startedAtEpochMs = now, endsAtEpochMs = now + maxDurationMs)
        next.start(scope)
        scope.launch {
            next.awaitEnd()
            synchronized(lock) {
                if (session === next) {
                    session = null
                    _state.value = TrackingState.Idle
                }
            }
        }
        true
    }

    /** Asks the active session to end; the state becomes Idle once its rows are closed. No-op if idle. */
    fun stop() {
        val active = synchronized(lock) { session } ?: return
        scope.launch { active.stop() }
    }

    /** Like [stop] but suspends until the session has finished. */
    suspend fun stopAndAwait() {
        val active = synchronized(lock) { session } ?: return
        active.stop()
    }
}
