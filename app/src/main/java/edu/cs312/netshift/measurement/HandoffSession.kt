package edu.cs312.netshift.measurement

import edu.cs312.netshift.data.HandoffRepository
import edu.cs312.netshift.data.db.entity.HandoffEventEntity
import edu.cs312.netshift.model.NetworkSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The persistence a [HandoffSession] needs. Kept tiny so tests can use an in-memory fake. */
interface HandoffStore {
    suspend fun insert(event: HandoffEventEntity)
    suspend fun update(event: HandoffEventEntity)

    /** Safety net at session end: any row still PENDING for [sessionId] becomes SESSION_ENDED. */
    suspend fun closePendingForSession(sessionId: String)
}

fun HandoffRepository.asStore(): HandoffStore {
    val repository = this
    return object : HandoffStore {
        override suspend fun insert(event: HandoffEventEntity) = repository.insert(event)
        override suspend fun update(event: HandoffEventEntity) = repository.update(event)
        override suspend fun closePendingForSession(sessionId: String) {
            repository.closePendingForSession(sessionId)
        }
    }
}

enum class SessionEndReason { STOPPED, TIMEOUT, SOURCE_ENDED, FAILED }

/**
 * One handoff tracking session (no Android types). Everything that touches the [HandoffTracker]
 * (snapshots, the once-per-second settle tick, close) runs in a single coroutine, so the tracker is
 * never called concurrently.
 *
 * Ending (stop, timeout, source completion or failure) always runs [HandoffTracker.close], applies its
 * effects, then calls [HandoffStore.closePendingForSession] once as a safety net. Store exceptions are
 * logged and never stop collection. A session starts at most once.
 */
class HandoffSession(
    val sessionId: String,
    private val snapshots: Flow<NetworkSnapshot>,
    private val clock: MonotonicClock,
    private val store: HandoffStore,
    private val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    private val settleIntervalMs: Long = SETTLE_INTERVAL_MS,
    private val tracker: HandoffTracker = HandoffTracker(sessionId, clock),
    private val log: (String, Throwable) -> Unit = { _, _ -> },
) {
    private sealed interface Input {
        data class Snapshot(val value: NetworkSnapshot) : Input
        data object Tick : Input
        data object SourceEnded : Input
    }

    private val started = AtomicBoolean(false)
    @Volatile private var job: Job? = null
    private val ended = CompletableDeferred<SessionEndReason>()

    init {
        require(maxDurationMs > 0) { "maxDurationMs must be positive" }
        require(settleIntervalMs > 0) { "settleIntervalMs must be positive" }
    }

    /** Starts collecting in [scope]. Returns false (and does nothing) if this session was already started. */
    fun start(scope: CoroutineScope): Boolean {
        if (!started.compareAndSet(false, true)) return false
        // ATOMIC: a stop that arrives before the body first runs must still reach the finalizer.
        job = scope.launch(start = CoroutineStart.ATOMIC) { run() }
        return true
    }

    /** Ends the session and waits until its rows are closed. Safe to call any number of times. */
    suspend fun stop() {
        job?.cancelAndJoin()
    }

    /** Suspends until the session has fully finished. Only completes for a session that was started. */
    suspend fun awaitEnd(): SessionEndReason = ended.await()

    private suspend fun run() {
        var reason = SessionEndReason.STOPPED // cancellation means stop()
        try {
            reason = withTimeoutOrNull(maxDurationMs) { pump() } ?: SessionEndReason.TIMEOUT
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Handoff session $sessionId failed", e)
            reason = SessionEndReason.FAILED
        } finally {
            withContext(NonCancellable) { finish() }
            ended.complete(reason)
        }
    }

    /** Collects until the snapshot source completes. Cancelled by timeout or stop. */
    private suspend fun pump(): SessionEndReason {
        val inputs = merge(
            snapshots
                .map<NetworkSnapshot, Input> { Input.Snapshot(it) }
                .onCompletion { cause -> if (cause == null) emit(Input.SourceEnded) },
            ticker(),
        )
        inputs.first { handle(it) }
        return SessionEndReason.SOURCE_ENDED
    }

    private fun ticker(): Flow<Input> = flow {
        while (true) {
            delay(settleIntervalMs)
            emit(Input.Tick)
        }
    }

    /** Returns true when collection should end. */
    private suspend fun handle(input: Input): Boolean {
        when (input) {
            is Input.Snapshot -> apply(tracker.onSnapshot(input.value))
            Input.Tick -> apply(tracker.settle())
            Input.SourceEnded -> return true
        }
        return false
    }

    private suspend fun finish() {
        apply(tracker.close())
        safely("closing pending rows for session $sessionId") { store.closePendingForSession(sessionId) }
    }

    private suspend fun apply(effects: List<HandoffTracker.Effect>) {
        for (effect in effects) {
            safely("saving handoff row ${effect.event.id}") {
                when (effect) {
                    is HandoffTracker.Effect.Insert -> store.insert(effect.event)
                    is HandoffTracker.Effect.Update -> store.update(effect.event)
                }
            }
        }
    }

    private suspend fun safely(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Handoff session failed while $what", e)
        }
    }

    companion object {
        const val DEFAULT_MAX_DURATION_MS = 10 * 60 * 1000L
        const val SETTLE_INTERVAL_MS = 1_000L
    }
}
