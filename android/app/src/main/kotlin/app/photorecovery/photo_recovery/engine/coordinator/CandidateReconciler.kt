package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Event-style reconciliation counters for one scan session. Store-derived
 * totals (unique retained, exact-content groups, deferred-hash retained)
 * are computed by the coordinator from the authoritative
 * [CandidateStore] at snapshot time — never maintained here — so the
 * published numbers can never drift from the retained rows.
 */
data class ReconciliationSnapshot(
    val rawDiscoveries: Int = 0,
    val validatedDiscoveries: Int = 0,
    val repeatedPhysicalDiscoveriesSuppressed: Int = 0,
    val sourceDomainConflicts: Int = 0,
    val unresolvedIdentityRelationships: Int = 0,
    val candidateUpdates: Int = 0,
    val categoryConflictsRejected: Int = 0,
)

/** Outcome of presenting one gate-accepted candidate to the reconciler. */
sealed interface ReconciliationOutcome {
    /** Newly retained; deliver to the candidate batch. */
    data class Inserted(val candidate: RecoveryCandidate) : ReconciliationOutcome

    /** Same physical artifact, stronger evidence: retained row replaced
     * in place (same candidate id); deliver the update to the batch. */
    data class Updated(val candidate: RecoveryCandidate) : ReconciliationOutcome

    /** Proven repeat of a retained physical artifact; publish nothing. */
    data object SuppressedDuplicate : ReconciliationOutcome
}

/**
 * Phase 7 centralized candidate identity reconciliation — the single
 * authoritative pathway between [PublicationGate] acceptance and the
 * [CandidateStore]. Permanent identity semantics (also documented in
 * `docs/RECOVERY_ARCHITECTURE.md` §Candidate identity):
 *
 *  - **Candidate identity** — the stable id of one independently
 *    recoverable item (source-generated, preserved here across updates).
 *  - **Physical artifact identity** — proven sameness of the underlying
 *    file/byte-range across access paths (this reconciler's key).
 *    Suppression happens ONLY on proven physical sameness.
 *  - **Content identity** — verified SHA-256 + measured length equality.
 *    Establishes presentation grouping only; NEVER physical identity,
 *    never suppression, never evidence transfer.
 *  - **Presentation grouping** — `exactDuplicateGroupId` assignment for
 *    VERIFIED-hash candidates; members keep independent ids, locators,
 *    evidence and restorability.
 *
 * Cross-plane equivalence (e.g. a MediaStore content URI versus a raw
 * filesystem path for the same bytes) is NOT inferred from names,
 * hashes or metadata: such discoveries are retained independently and
 * verified-content-grouped. The walk plane's active-index URI mapping
 * remains the one index-backed equivalence proof, applied inside the
 * walk sources via [app.photorecovery.photo_recovery.engine.sources.WalkIdentityRegistry]
 * before emission.
 *
 * Thread safety: sources emit concurrently. All map/store mutation
 * happens under one short lock; locator canonicalization (the only
 * filesystem touch) happens BEFORE the lock, and no decoding, hashing
 * or provider I/O ever occurs here.
 */
class CandidateReconciler(
    private val store: CandidateStore,
    /** Injectable for tests; production resolves symlinks via the FS. */
    private val canonicalPath: (String) -> String = { uri ->
        try {
            File(uri).canonicalPath
        } catch (e: Exception) {
            uri
        }
    },
) {

    private val lock = Any()

    @Volatile
    private var sessionId: String? = null

    /** Physical key -> retained candidate (as stored). */
    private val retainedByPhysicalKey = HashMap<String, RecoveryCandidate>()

    private val rawDiscoveries = AtomicInteger(0)
    private val validatedDiscoveries = AtomicInteger(0)
    private val repeatedPhysicalDiscoveriesSuppressed = AtomicInteger(0)
    private val sourceDomainConflicts = AtomicInteger(0)
    private val unresolvedIdentityRelationships = AtomicInteger(0)
    private val candidateUpdates = AtomicInteger(0)
    private val categoryConflictsRejected = AtomicInteger(0)

    /** Resets all reconciliation state when the session changes. */
    fun beginSession(newSessionId: String) {
        synchronized(lock) {
            if (sessionId != newSessionId) {
                sessionId = newSessionId
                retainedByPhysicalKey.clear()
                rawDiscoveries.set(0)
                validatedDiscoveries.set(0)
                repeatedPhysicalDiscoveriesSuppressed.set(0)
                sourceDomainConflicts.set(0)
                unresolvedIdentityRelationships.set(0)
                candidateUpdates.set(0)
                categoryConflictsRejected.set(0)
            }
        }
    }

    /** Counts every emission reaching the coordinator (pre-gate). */
    fun recordRawDiscovery() {
        rawDiscoveries.incrementAndGet()
    }

    /** Counts a gate refusal caused by category outside scan scope. */
    fun recordCategoryConflict() {
        categoryConflictsRejected.incrementAndGet()
    }

    fun snapshot(): ReconciliationSnapshot = ReconciliationSnapshot(
        rawDiscoveries = rawDiscoveries.get(),
        validatedDiscoveries = validatedDiscoveries.get(),
        repeatedPhysicalDiscoveriesSuppressed =
            repeatedPhysicalDiscoveriesSuppressed.get(),
        sourceDomainConflicts = sourceDomainConflicts.get(),
        unresolvedIdentityRelationships = unresolvedIdentityRelationships.get(),
        candidateUpdates = candidateUpdates.get(),
        categoryConflictsRejected = categoryConflictsRejected.get(),
    )

    /**
     * Presents one gate-accepted candidate for identity reconciliation.
     * Assigns the canonical verified-content group id, suppresses proven
     * physical repeats, and merges stronger-evidence rediscoveries into
     * the retained row (same candidate id, same discovery order).
     */
    fun reconcile(candidate: RecoveryCandidate): ReconciliationOutcome {
        // Canonicalization (possible FS touch) strictly before the lock.
        val physicalKey = physicalKeyOf(candidate, canonicalPath)
        synchronized(lock) {
            val activeSession = sessionId ?: candidate.sessionId.also {
                sessionId = it
            }
            if (candidate.sessionId != activeSession) {
                // Stale-session presentation: the gate already refuses
                // these; never let one mutate this session's identity set.
                return ReconciliationOutcome.SuppressedDuplicate
            }
            validatedDiscoveries.incrementAndGet()
            val incoming = candidate.copy(
                exactDuplicateGroupId = contentGroupId(candidate),
            )

            if (physicalKey == null) {
                // No provable physical identity: fall back to the
                // candidate's own stable id within this session. Counted
                // as unresolved only when actually retained — never
                // silently treated as proven, never double-counted.
                val existing = store.find(activeSession, incoming.candidateId)
                if (existing == null) {
                    return if (store.add(incoming)) {
                        unresolvedIdentityRelationships.incrementAndGet()
                        ReconciliationOutcome.Inserted(incoming)
                    } else {
                        ReconciliationOutcome.SuppressedDuplicate
                    }
                }
                return merge(existing, incoming, physicalKey = null)
            }

            val retained = retainedByPhysicalKey[physicalKey]
            if (retained == null) {
                if (store.add(incoming)) {
                    retainedByPhysicalKey[physicalKey] = incoming
                    return ReconciliationOutcome.Inserted(incoming)
                }
                // Same candidate id already retained under a different
                // key (source id collision): reconcile by id, and do
                // not register the new key against the merged row.
                val existing = store.find(activeSession, incoming.candidateId)
                    ?: return ReconciliationOutcome.SuppressedDuplicate
                return merge(existing, incoming, physicalKey = null)
            }
            return merge(retained, incoming, physicalKey)
        }
    }

    private fun merge(
        retained: RecoveryCandidate,
        incoming: RecoveryCandidate,
        physicalKey: String?,
    ): ReconciliationOutcome {
        if (incoming.domain != retained.domain) {
            sourceDomainConflicts.incrementAndGet()
        }
        if (evidenceStrength(incoming) <= evidenceStrength(retained)) {
            repeatedPhysicalDiscoveriesSuppressed.incrementAndGet()
            return ReconciliationOutcome.SuppressedDuplicate
        }
        // Stronger evidence for the SAME physical artifact: replace the
        // retained row in place, preserving candidate identity and
        // discovery order. The incoming locator/evidence wins because
        // physical sameness is proven — this is the only circumstance
        // in which evidence moves between discoveries, and it never
        // crosses to a different artifact (§16).
        val updated = incoming.copy(
            candidateId = retained.candidateId,
            sessionId = retained.sessionId,
            discoveredAtEpochMs = retained.discoveredAtEpochMs,
            exactDuplicateGroupId = contentGroupId(incoming),
        )
        if (!store.replace(updated)) {
            repeatedPhysicalDiscoveriesSuppressed.incrementAndGet()
            return ReconciliationOutcome.SuppressedDuplicate
        }
        if (physicalKey != null) {
            retainedByPhysicalKey[physicalKey] = updated
        }
        candidateUpdates.incrementAndGet()
        return ReconciliationOutcome.Updated(updated)
    }

    companion object {

        /**
         * Proven physical-artifact key for a candidate, or null when no
         * reliable locator/host evidence exists. Names are provider-
         * namespaced: a MediaStore URI, an SAF document URI, a canonical
         * file path and an embedded host+range can never collide.
         * Content hashes are deliberately NOT part of any key:
         * identical bytes in two trash rows are two artifacts.
         */
        fun physicalKeyOf(
            candidate: RecoveryCandidate,
            canonicalPath: (String) -> String,
        ): String? {
            val volume = candidate.volumeId
            return when (candidate.locatorKind) {
                LocatorKind.MEDIA_STORE_URI, LocatorKind.SAF_URI ->
                    candidate.locatorUri?.takeIf { it.isNotBlank() }?.let {
                        "uri:$volume:$it"
                    }

                LocatorKind.FILE_PATH ->
                    candidate.locatorUri?.takeIf { it.isNotBlank() }?.let {
                        "path:$volume:${canonicalPath(it)}"
                    }

                LocatorKind.EMBEDDED_IN_CONTAINER -> {
                    val host = candidate.hostLocatorUri
                        ?.takeIf { it.isNotBlank() } ?: return null
                    val offset = candidate.containerOffset ?: return null
                    val length = candidate.containerLength ?: return null
                    "emb:$volume:$host@$offset:$length"
                }

                LocatorKind.EXIF_THUMBNAIL_OF_HOST -> {
                    val host = candidate.hostLocatorUri
                        ?.takeIf { it.isNotBlank() } ?: return null
                    val offset = candidate.containerOffset
                        ?.takeIf { it >= 0L } ?: return null
                    val length = candidate.containerLength
                        ?.takeIf { it > 0L } ?: return null
                    "exif:$volume:$host@$offset:$length"
                }
            }
        }

        /**
         * Canonical verified exact-content group id, or null when the
         * candidate has no complete verified content identity. Requires
         * a VERIFIED full SHA-256 and a measured positive length —
         * deferred, unverified, missing or size-only evidence never
         * groups (§8/§9).
         */
        fun contentGroupId(candidate: RecoveryCandidate): String? {
            if (candidate.hashVerificationState != HashVerificationState.VERIFIED) {
                return null
            }
            val sha = candidate.sha256?.lowercase() ?: return null
            if (sha.length != 64 || !sha.all { it in '0'..'9' || it in 'a'..'f' }) {
                return null
            }
            val size = candidate.sizeBytes?.takeIf { it > 0L } ?: return null
            return "sha256:$sha:$size"
        }

        /**
         * Lexicographic evidence-strength tuple for same-artifact merge
         * decisions: tier, then class, then validation outcome, then
         * hash state, then restoration eligibility. Only ever compared
         * between discoveries of one proven physical artifact.
         */
        internal fun evidenceStrength(candidate: RecoveryCandidate): Int {
            val tier = when (candidate.evidenceTier) {
                EvidenceTier.E1_MEDIA_STORE_TRASHED -> 4
                EvidenceTier.E2_OEM_BIN -> 3
                EvidenceTier.E3_SURVIVING_COPY -> 2
                EvidenceTier.E4_THUMBNAIL_QUALITY -> 1
                EvidenceTier.NONE -> 0
            }
            val recoveryClass = when (candidate.recoveryClass) {
                RecoveryClass.VERIFIED_DELETED -> 3
                RecoveryClass.POSSIBLE_SURVIVING_COPY -> 2
                RecoveryClass.CACHED_OR_THUMBNAIL -> 1
                RecoveryClass.EXISTING_MEDIA,
                RecoveryClass.INVALID_OR_IRRELEVANT -> 0
            }
            val validation = when (candidate.validationStatus) {
                ValidationStatus.VALID -> 2
                ValidationStatus.UNSUPPORTED_FORMAT -> 1
                else -> 0
            }
            val hash = when (candidate.hashVerificationState) {
                HashVerificationState.VERIFIED -> 3
                HashVerificationState.DEFERRED -> 2
                HashVerificationState.UNVERIFIED,
                HashVerificationState.NOT_AVAILABLE -> 1

                HashVerificationState.MISMATCH -> 0
            }
            val eligibility = when (candidate.restorationEligibility) {
                RestorationEligibility.ELIGIBLE -> 2
                RestorationEligibility.ELIGIBLE_REDUNDANT -> 1
                RestorationEligibility.INELIGIBLE -> 0
            }
            return tier * 10000 + recoveryClass * 1000 + validation * 100 +
                hash * 10 + eligibility
        }
    }
}
