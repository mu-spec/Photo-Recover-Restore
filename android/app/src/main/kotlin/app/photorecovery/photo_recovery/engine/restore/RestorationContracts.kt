package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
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
    /**
     * Hash verification state for this item (Phase 4A). RESTORED items
     * always carry VERIFIED — including T-34 deferred-hash media, whose
     * full SHA-256 was computed before un-trash and re-verified after.
     * Deferred-at-scan is never reported as verified without that work.
     */
    val hashVerificationState: HashVerificationState =
        HashVerificationState.UNVERIFIED,
)

/** Cumulative verified/failed restoration outcomes for diagnostics. */
data class RestoreStatsSnapshot(
    val verifiedCount: Int = 0,
    val failedCount: Int = 0,
)

/**
 * Thread-safe cumulative restoration outcome counters. Recorded only from
 * actually verified outcomes (restored-and-verified or failed), never from
 * a consent-dialog acceptance alone.
 */
class RestoreOutcomeCounters {

    private val verified = AtomicInteger(0)
    private val failed = AtomicInteger(0)

    fun recordVerified() { verified.incrementAndGet() }
    fun recordFailed() { failed.incrementAndGet() }

    fun snapshot(): RestoreStatsSnapshot = RestoreStatsSnapshot(
        verifiedCount = verified.get(),
        failedCount = failed.get(),
    )
}

data class RestoreReport(
    val items: List<RestoreItemResult>,
) {
    val restoredCount: Int get() = items.count { it.status == RestorationStatus.RESTORED }
    val failedCount: Int get() = items.count { it.status == RestorationStatus.FAILED }
    val skippedCount: Int get() = items.count { it.status == RestorationStatus.SKIPPED }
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
