package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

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
 * Phase 1 retains only the most recent scan session in memory (see
 * [retainOnly]); persistence is a later-phase concern. Photo bytes are never
 * stored here, only validated candidate records.
 */
class CandidateStore {

    private val sessions = ConcurrentHashMap<String, CopyOnWriteArrayList<RecoveryCandidate>>()

    /**
     * Adds [candidate] with identity-based suppression: an exact replay
     * (same session + candidateId) is ignored, but distinct items are
     * never suppressed — two trashed files with identical bytes have
     * different URI-derived identities and both are retained (FR-21).
     * Returns true when the candidate was newly stored.
     */
    fun add(candidate: RecoveryCandidate): Boolean {
        val sessionCandidates =
            sessions.computeIfAbsent(candidate.sessionId) { CopyOnWriteArrayList() }
        synchronized(sessionCandidates) {
            if (sessionCandidates.any { it.candidateId == candidate.candidateId }) {
                return false
            }
            sessionCandidates.add(candidate)
            return true
        }
    }

    /**
     * Replaces the retained candidate with the same session + candidateId
     * in place (position preserved), for Phase 7 evidence updates: a
     * stronger rediscovery of the same physical artifact updates the
     * retained row instead of appending a duplicate. Returns false when
     * no such candidate is retained.
     */
    fun replace(candidate: RecoveryCandidate): Boolean {
        val sessionCandidates = sessions[candidate.sessionId] ?: return false
        synchronized(sessionCandidates) {
            val index = sessionCandidates.indexOfFirst {
                it.candidateId == candidate.candidateId
            }
            if (index < 0) return false
            sessionCandidates[index] = candidate
            return true
        }
    }

    /** Immutable snapshot of one session's candidates (scan start order). */
    fun candidates(sessionId: String): List<RecoveryCandidate> =
        sessions[sessionId]?.toList() ?: emptyList()

    fun count(sessionId: String): Int = sessions[sessionId]?.size ?: 0

    fun find(sessionId: String, candidateId: String): RecoveryCandidate? =
        sessions[sessionId]?.firstOrNull { it.candidateId == candidateId }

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
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, MAX_PAGE_SIZE)
        val all = sessions[sessionId].orEmpty()
        val filtered = if (domainFilter == null) {
            all
        } else {
            all.filter { it.domain == domainFilter }
        }
        val sorted = filtered.sortedWith(
            compareBy<RecoveryCandidate> { it.discoveredAtEpochMs }.thenBy { it.candidateId },
        )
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
    }

    /** Drops every session except [sessionId] (called when a new scan starts). */
    fun retainOnly(sessionId: String) {
        sessions.keys.filter { it != sessionId }.forEach { sessions.remove(it) }
    }

    fun clear(sessionId: String) {
        sessions.remove(sessionId)
    }

    fun clearAll() {
        sessions.clear()
    }

    companion object {
        const val MAX_PAGE_SIZE = 500
    }
}
