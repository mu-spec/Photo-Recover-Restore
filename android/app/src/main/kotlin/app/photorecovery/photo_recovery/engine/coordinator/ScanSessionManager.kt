package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import java.util.UUID

/** Identity of one scan session. Ids are opaque; never log their content beyond routing. */
data class ScanSession(
    val sessionId: String,
    val startedAtEpochMs: Long,
)

/**
 * Single-flight session bookkeeping.
 *
 * Guarantees:
 *  - at most one RUNNING session at a time ([tryCreateSession] returns null
 *    while one is active — duplicate concurrent scans are prevented here,
 *    not by caller discipline);
 *  - exactly one terminal transition per session ([markTerminal] returns
 *    true only for the first caller; later calls are no-ops);
 *  - stale events for finished/unknown sessions are detectable via
 *    [isActive] / [isTerminal].
 *
 * Thread-safe via a single lock; deliberately independent of Android types
 * and coroutines dispatchers so it is JVM-testable.
 */
class ScanSessionManager(
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    private val lock = Any()

    @Volatile
    private var active: ScanSession? = null

    private val terminalStates = HashMap<String, ScanTerminalState>()

    fun tryCreateSession(): ScanSession? = synchronized(lock) {
        if (active != null) {
            null
        } else {
            val session = ScanSession(
                sessionId = idGenerator(),
                startedAtEpochMs = clockMs(),
            )
            active = session
            session
        }
    }

    fun activeSession(): ScanSession? = active

    fun activeSessionId(): String? = active?.sessionId

    fun isActive(sessionId: String): Boolean = active?.sessionId == sessionId

    fun isTerminal(sessionId: String): Boolean = synchronized(lock) {
        sessionId in terminalStates
    }

    fun terminalState(sessionId: String): ScanTerminalState? = synchronized(lock) {
        terminalStates[sessionId]
    }

    /**
     * Records the session's single terminal transition and frees the
     * single-flight slot. Returns false (no-op) for stale/duplicate calls.
     */
    fun markTerminal(sessionId: String, state: ScanTerminalState): Boolean {
        require(state != ScanTerminalState.RUNNING) { "terminal state must not be RUNNING" }
        return synchronized(lock) {
            if (active?.sessionId != sessionId || sessionId in terminalStates) {
                false
            } else {
                terminalStates[sessionId] = state
                active = null
                true
            }
        }
    }

    /** Forgets a terminal session id (e.g. before retaining only the latest session's data). */
    fun forget(sessionId: String) {
        synchronized(lock) {
            terminalStates.remove(sessionId)
            if (active?.sessionId == sessionId) active = null
        }
    }
}
