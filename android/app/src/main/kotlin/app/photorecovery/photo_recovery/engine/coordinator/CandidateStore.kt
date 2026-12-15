package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/** One page of a deterministic candidate query. */
data class CandidatePage(
    val sessionId: String,
    val totalMatching: Int,
    val offset: Int,
    val candidates: List<RecoveryCandidate>,
) {
    val hasMore: Boolean
        get() = offset + candidates.size < totalMatching
}

/**
 * In-memory, thread-safe candidate store — the source of truth behind the
 * bridge. Events are notifications; this store is what `getCandidatesPage`
 * reads, so dropped event deliveries can never lose candidates.
 *
 * Phase 9 (§18): identity lookup/insert/update are O(1) via per-session
 * indexes (a candidateId→candidate map plus a position map), replacing
 * the previous linear scans that made mass insertion quadratic. A
 * monotonic [version] lets derived aggregates (grouping metrics, hash
 * accounting) be cached until the next mutation instead of rescanning
 * the whole store per diagnostics build.
 *
 * Retains only the most recent scan session in memory (see
 * [retainOnly]); photo bytes are never stored here.
 */
class CandidateStore {

    private class SessionState {
        val list = CopyOnWriteArrayList<RecoveryCandidate>()
        val byId = ConcurrentHashMap<String, RecoveryCandidate>()
        val positions = ConcurrentHashMap<String, Int>()
        val lock = Any()

        /** Phase 9 (§18): sorted snapshot cached by store version, so
         * repeated page() calls during UI paging/filtering do not
         * re-sort the whole session per page. Holds references only. */
        @Volatile var sortedCache: List<RecoveryCandidate>? = null

        @Volatile var sortedCacheVersion: Long = -1L
    }

    private val sessions = ConcurrentHashMap<String, SessionState>()
    private val mutationVersion = AtomicLong(0L)

    /** Monotonic mutation counter for derived-aggregate caching. */
    fun version(): Long = mutationVersion.get()

    /**
     * Adds [candidate] with identity-based suppression: an exact replay
     * (same session + candidateId) is ignored, but distinct items are
     * never suppressed — two trashed files with identical bytes have
     * different URI-derived identities and both are retained (FR-21).
     * Returns true when the candidate was newly stored.
     */
    fun add(candidate: RecoveryCandidate): Boolean {
        val metricStartedNs = System.nanoTime()
        try {
            val state = sessions.computeIfAbsent(candidate.sessionId) { SessionState() }
            synchronized(state.lock) {
                if (state.byId.containsKey(candidate.candidateId)) return false
                state.positions[candidate.candidateId] = state.list.size
                state.list.add(candidate)
                state.byId[candidate.candidateId] = candidate
                mutationVersion.incrementAndGet()
                return true
            }

        } finally {
            PerformanceMetrics.recordDurationMs("candidate_store_add_ms", System.nanoTime() - metricStartedNs)
        }
    }

    /**
     * Replaces the retained candidate with the same session + candidateId
     * in place (position preserved), for Phase 7 evidence updates.
     * Returns false when no such candidate is retained.
     */
    fun replace(candidate: RecoveryCandidate): Boolean {
        val metricStartedNs = System.nanoTime()
        try {
            val state = sessions[candidate.sessionId] ?: return false
            synchronized(state.lock) {
                val index = state.positions[candidate.candidateId] ?: return false
                if (index < 0 || index >= state.list.size) return false
                state.list[index] = candidate
                state.byId[candidate.candidateId] = candidate
                mutationVersion.incrementAndGet()
                return true
            }

        } finally {
            PerformanceMetrics.recordDurationMs("candidate_store_replace_ms", System.nanoTime() - metricStartedNs)
        }
    }

    /** Immutable snapshot of one session's candidates (scan start order). */
    fun candidates(sessionId: String): List<RecoveryCandidate> =
        sessions[sessionId]?.list?.toList() ?: emptyList()

    fun count(sessionId: String): Int = sessions[sessionId]?.list?.size ?: 0

    /** O(1) indexed identity lookup (Phase 9 §18). */
    fun find(sessionId: String, candidateId: String): RecoveryCandidate? =
        sessions[sessionId]?.byId?.get(candidateId)

    /**
     * Deterministic page: filtered by [domainFilter] when non-null, ordered
     * by (discoveredAtEpochMs, candidateId) so pagination is stable while a
     * scan is still appending (newer items sort after the read window).
     */
    fun page(
        sessionId: String,
        domainFilter: SourceDomain?,
        offset: Int,
        limit: Int,
    ): CandidatePage {
        val metricStartedNs = System.nanoTime()
        try {
            val safeOffset = offset.coerceAtLeast(0)
            val safeLimit = limit.coerceIn(1, MAX_PAGE_SIZE)
            val state = sessions[sessionId]
            val sorted = sortedAll(state).let { all ->
                if (domainFilter == null) {
                    all
                } else {
                    all.filter { it.domain == domainFilter }
                }
            }
            val slice = if (safeOffset >= sorted.size) {
                emptyList()
            } else {
                sorted.subList(safeOffset, minOf(safeOffset + safeLimit, sorted.size)).toList()
            }
            return CandidatePage(
                sessionId = sessionId,
                totalMatching = sorted.size,
                offset = safeOffset,
                candidates = slice,
            )

        } finally {
            PerformanceMetrics.recordDurationMs("candidate_store_page_ms", System.nanoTime() - metricStartedNs)
        }
    }

    /**
     * Deterministically ordered snapshot (discoveredAt, candidateId),
     * reusing the cached ordering while the store version is unchanged.
     * The snapshot is taken outside [SessionState.lock] (copy-on-write
     * list) and published only if no mutation intervened.
     */
    private fun sortedAll(state: SessionState?): List<RecoveryCandidate> {
        if (state == null) return emptyList()
        val versionNow = mutationVersion.get()
        state.sortedCache?.let { cached ->
            if (state.sortedCacheVersion == versionNow) return cached
        }
        val sorted = state.list.toList().sortedWith(
            compareBy<RecoveryCandidate> { it.discoveredAtEpochMs }.thenBy { it.candidateId },
        )
        if (mutationVersion.get() == versionNow) {
            state.sortedCache = sorted
            state.sortedCacheVersion = versionNow
        }
        return sorted
    }

    /** Drops every session except [sessionId] (called when a new scan starts). */
    fun retainOnly(sessionId: String) {
        val removed = sessions.keys.filter { it != sessionId }
        if (removed.isNotEmpty()) {
            removed.forEach { sessions.remove(it) }
            mutationVersion.incrementAndGet()
        }
    }

    fun clear(sessionId: String) {
        if (sessions.remove(sessionId) != null) mutationVersion.incrementAndGet()
    }

    fun clearAll() {
        if (sessions.isNotEmpty()) {
            sessions.clear()
            mutationVersion.incrementAndGet()
        }
    }

    companion object {
        const val MAX_PAGE_SIZE = 500
    }
}
