package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStage
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.util.concurrent.atomic.AtomicInteger

/**
 * Restoration contracts (architecture §8).
 *
 * Phase 1 implements the typed pipeline against the candidate store:
 * lookup -> revalidation -> eligibility. The byte-copying / un-trashing
 * mechanics land in Phase 2 (MediaStore trash) and Phase 8 (copy-restore);
 * until then an eligible candidate honestly reports
 * [FailureReason.RESTORATION_UNAVAILABLE] instead of pretending to restore.
 * The Phase 1 registry has no sources, so in practice Phase 1 restore calls
 * resolve to STALE_CANDIDATE for every id — which is the truthful outcome.
 */
interface RestorationService {
    suspend fun restore(request: RestoreRequest): RestoreReport

    /** Validated open/share authorization for a restored destination
     * (§6). Null unless [locator] exactly matches a successful
     * restoration outcome or COMPLETED journal record. */
    fun accessRecord(locator: String): RestoredAccess? = null
}

data class RestoreRequest(
    val sessionId: String,
    val candidateIds: List<String>,
)

data class RestoreItemResult(
    val candidateId: String,
    val status: RestorationStatus,
    val failureReason: FailureReason = FailureReason.NONE,
    val destinationUri: String? = null,
    /** Provider-confirmed filename actually saved by restoration. */
    val savedFileName: String? = null,
    /**
     * Hash verification state for this item (Phase 4A). RESTORED items
     * always carry VERIFIED — including T-34 deferred-hash media, whose
     * full SHA-256 was computed before un-trash and re-verified after.
     * Deferred-at-scan is never reported as verified without that work.
     */
    val hashVerificationState: HashVerificationState =
        HashVerificationState.UNVERIFIED,
    /** How restoration actually happened (Phase 8). NONE for failures,
     * skips and legacy constructions. */
    val restorationMethod: RestorationMethod = RestorationMethod.NONE,
    /** Terminal transaction stage for this item (Phase 8). */
    val stage: RestorationStage = RestorationStage.PREPARING,
    /** Bytes copied for this item (copy handlers); 0 for un-trash. */
    val bytesTransferred: Long = 0L,
)

/** Cumulative verified/failed restoration outcomes for diagnostics. */
data class RestoreStatsSnapshot(
    val verifiedCount: Int = 0,
    val failedCount: Int = 0,
    /** Verified byte-copy/embedded restorations (Phase 8). */
    val copiesVerifiedCount: Int = 0,
    val integrityFailureCount: Int = 0,
    val staleCandidateCount: Int = 0,
    val permissionDenialCount: Int = 0,
    val storageFailureCount: Int = 0,
    val cancelledCount: Int = 0,
    val skippedCount: Int = 0,
    val bytesCopied: Long = 0L,
    val bytesVerified: Long = 0L,
    val cleanupFailureCount: Int = 0,
)

/**
 * Thread-safe cumulative restoration outcome counters. Recorded only from
 * actually verified outcomes (restored-and-verified or failed), never from
 * a consent-dialog acceptance alone.
 */
class RestoreOutcomeCounters {

    private val verified = AtomicInteger(0)
    private val failed = AtomicInteger(0)
    private val copiesVerified = AtomicInteger(0)
    private val integrityFailures = AtomicInteger(0)
    private val staleCandidates = AtomicInteger(0)
    private val permissionDenials = AtomicInteger(0)
    private val storageFailures = AtomicInteger(0)
    private val cancelled = AtomicInteger(0)
    private val skipped = AtomicInteger(0)
    private val bytesCopied = java.util.concurrent.atomic.AtomicLong(0L)
    private val bytesVerified = java.util.concurrent.atomic.AtomicLong(0L)
    private val cleanupFailures = AtomicInteger(0)

    fun recordVerified() { verified.incrementAndGet() }
    fun recordFailed() { failed.incrementAndGet() }

    /** One finalized coordinator-owned outcome (Phase 8). Called exactly
     * once per item by the component that completed it — never in
     * addition to the trash pipeline's own verified/failed recording for
     * the same item. */
    fun recordOutcome(result: RestoreItemResult) {
        when (result.status) {
            RestorationStatus.RESTORED -> {
                recordVerified()
                if (result.restorationMethod != RestorationMethod.NONE &&
                    result.restorationMethod != RestorationMethod.ORIGINAL_LOCATION
                ) {
                    copiesVerified.incrementAndGet()
                }
                if (result.bytesTransferred > 0L) {
                    bytesCopied.addAndGet(result.bytesTransferred)
                    if (result.hashVerificationState ==
                        HashVerificationState.VERIFIED
                    ) {
                        bytesVerified.addAndGet(result.bytesTransferred)
                    }
                }
            }
            RestorationStatus.FAILED -> {
                recordFailed()
                when (result.failureReason) {
                    FailureReason.HASH_MISMATCH,
                    FailureReason.INTEGRITY_VERIFICATION_FAILED -> {
                        integrityFailures.incrementAndGet()
                    }
                    FailureReason.STALE_CANDIDATE,
                    FailureReason.SOURCE_CHANGED -> staleCandidates.incrementAndGet()
                    FailureReason.INSUFFICIENT_SPACE,
                    FailureReason.DESTINATION_UNAVAILABLE,
                    FailureReason.VOLUME_UNMOUNTED -> storageFailures.incrementAndGet()
                    FailureReason.PERMISSION_DENIED -> permissionDenials.incrementAndGet()
                    else -> Unit
                }
            }
            RestorationStatus.CANCELLED -> cancelled.incrementAndGet()
            RestorationStatus.SKIPPED -> {
                skipped.incrementAndGet()
                if (result.failureReason == FailureReason.PERMISSION_DENIED) {
                    permissionDenials.incrementAndGet()
                }
            }
            RestorationStatus.NOT_RESTORED -> Unit
        }
    }

    fun recordCleanupFailure() { cleanupFailures.incrementAndGet() }

    /** Diagnostics outcome map (Phase 8 §27): stable keys, no double
     * counting — every finalized item contributed exactly once. */
    fun outcomeCounts(): Map<String, Long> = mapOf(
        "verified" to verified.get().toLong(),
        "failed" to failed.get().toLong(),
        "copies_verified" to copiesVerified.get().toLong(),
        "integrity_failures" to integrityFailures.get().toLong(),
        "stale_candidates" to staleCandidates.get().toLong(),
        "permission_denials" to permissionDenials.get().toLong(),
        "storage_failures" to storageFailures.get().toLong(),
        "cancelled" to cancelled.get().toLong(),
        "skipped" to skipped.get().toLong(),
        "bytes_copied" to bytesCopied.get(),
        "bytes_verified" to bytesVerified.get(),
        "cleanup_failures" to cleanupFailures.get().toLong(),
    )

    fun snapshot(): RestoreStatsSnapshot = RestoreStatsSnapshot(
        verifiedCount = verified.get(),
        failedCount = failed.get(),
        copiesVerifiedCount = copiesVerified.get(),
        integrityFailureCount = integrityFailures.get(),
        staleCandidateCount = staleCandidates.get(),
        permissionDenialCount = permissionDenials.get(),
        storageFailureCount = storageFailures.get(),
        cancelledCount = cancelled.get(),
        skippedCount = skipped.get(),
        bytesCopied = bytesCopied.get(),
        bytesVerified = bytesVerified.get(),
        cleanupFailureCount = cleanupFailures.get(),
    )
}

data class RestoreReport(
    val items: List<RestoreItemResult>,
) {
    val restoredCount: Int get() = items.count { it.status == RestorationStatus.RESTORED }
    val failedCount: Int get() = items.count { it.status == RestorationStatus.FAILED }
    val skippedCount: Int get() = items.count { it.status == RestorationStatus.SKIPPED }
    val cancelledCount: Int get() = items.count { it.status == RestorationStatus.CANCELLED }
}

/** Pre-restore revalidation: a candidate must still exist, still validate, still be eligible. */
interface CandidateRevalidator {
    fun revalidate(candidate: RecoveryCandidate): RestoreItemResult?
}

class DefaultCandidateRevalidator : CandidateRevalidator {

    override fun revalidate(candidate: RecoveryCandidate): RestoreItemResult? = when {
        candidate.validationStatus != ValidationStatus.VALID -> RestoreItemResult(
            candidateId = candidate.candidateId,
            status = RestorationStatus.FAILED,
            failureReason = if (candidate.failureReason != FailureReason.NONE) {
                candidate.failureReason
            } else {
                FailureReason.INVALID_IMAGE
            },
        )

        candidate.restorationEligibility == RestorationEligibility.INELIGIBLE ->
            RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.SKIPPED,
                failureReason = candidate.failureReason,
            )

        else -> null // eligible (incl. ELIGIBLE_REDUNDANT): proceed to service mechanics
    }
}

/**
 * Store-backed restoration pipeline (Phase 1). Later phases replace the
 * final mechanics step; lookup/revalidation/counting stay as-is.
 */
class StoreBackedRestorationService(
    private val candidateStore: CandidateStore,
    private val revalidator: CandidateRevalidator = DefaultCandidateRevalidator(),
) : RestorationService {

    override suspend fun restore(request: RestoreRequest): RestoreReport {
        val items = request.candidateIds.map { candidateId ->
            val candidate = candidateStore.find(request.sessionId, candidateId)
            when {
                candidate == null -> RestoreItemResult(
                    candidateId = candidateId,
                    status = RestorationStatus.FAILED,
                    failureReason = FailureReason.STALE_CANDIDATE,
                )
                else -> revalidator.revalidate(candidate) ?: RestoreItemResult(
                    candidateId = candidateId,
                    status = RestorationStatus.FAILED,
                    failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                )
            }
        }
        return RestoreReport(items = items)
    }
}
