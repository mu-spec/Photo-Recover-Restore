package app.photorecovery.photo_recovery.engine.model

/**
 * Typed scan events flowing engine -> bridge -> Dart.
 *
 * Events are notifications only. The native candidate store is the source of
 * truth (Dart pulls pages via getCandidatesPage), so a dropped progress event
 * can never lose a candidate; dropped deliveries are counted in diagnostics.
 */
sealed interface RecoveryEvent {
    val sessionId: String
}

data class ScanProgressEvent(
    override val sessionId: String,
    val sourceId: String,
    /** -1 when the source cannot know its total. Never a fabricated percent. */
    val itemsScanned: Int = -1,
    val candidatesFound: Int = 0,
    val messageCode: String? = null,
) : RecoveryEvent

data class CandidateBatchEvent(
    override val sessionId: String,
    val candidates: List<RecoveryCandidate>,
) : RecoveryEvent

data class SourceFinishedEvent(
    override val sessionId: String,
    val outcome: SourceOutcome,
) : RecoveryEvent

data class ScanTerminatedEvent(
    override val sessionId: String,
    val state: ScanTerminalState,
    val totalCandidates: Int,
    val sources: List<SourceOutcome>,
    val failureReason: FailureReason = FailureReason.NONE,
    val detailCode: String? = null,
    /** Per-category published/verified-deleted counts (Phase 3A). */
    val categoryCounts: List<CategoryCount> = emptyList(),
) : RecoveryEvent

/** Genuine per-category accounting derived from the retained candidate
 * store at scan termination (distinct items, never grouped counts). */
data class CategoryCount(
    val category: FileCategory,
    val published: Int,
    val verifiedDeleted: Int,
)

/** Per-source accounting. Every authorised source ends a scan with exactly one outcome. */
data class SourceOutcome(
    val sessionId: String,
    val sourceId: String,
    val status: SourceScanStatus,
    val candidatesEmitted: Int = 0,
    val failureReason: FailureReason = FailureReason.NONE,
    /** Machine-readable detail (e.g. exception simple class name). Never contains paths/metadata. */
    val detailCode: String? = null,
    // Phase 2 accounting reported by the source (published count is
    // [candidatesEmitted], finalised by the coordinator).
    val recordsInspected: Int = 0,
    val verifiedDeletedCandidates: Int = 0,
    val rejectedOrdinaryPhotos: Int = 0,
    /** Published candidates beyond the first in each identical-content
     * group. These were published and remain individually restorable —
     * the counter describes presentation grouping, never rejection. */
    val identicalContentExtraCopies: Int = 0,
    val invalidOrInaccessibleCount: Int = 0,
)

/** Immutable per-session diagnostics snapshot (on-device only). */
data class RecoveryDiagnostics(
    val sessionId: String,
    val contractVersion: Int = RECOVERY_CONTRACT_VERSION,
    val state: ScanTerminalState,
    val startedAtEpochMs: Long,
    val finishedAtEpochMs: Long? = null,
    val elapsedMs: Long = 0L,
    val totalCandidates: Int = 0,
    val progressEventsDropped: Long = 0L,
    val candidateBatchesDropped: Long = 0L,
    val sources: List<SourceOutcome> = emptyList(),
    val failureReason: FailureReason = FailureReason.NONE,
    val detailCode: String? = null,
    // Aggregated Phase 2 counters across source outcomes at finish time.
    // Restoration counters are merged live from the restore outcome log.
    val recordsInspected: Int = 0,
    val verifiedDeletedCandidates: Int = 0,
    val rejectedOrdinaryPhotos: Int = 0,
    /** Published candidates beyond the first in each identical-content
     * group. These were published and remain individually restorable —
     * the counter describes presentation grouping, never rejection. */
    val identicalContentExtraCopies: Int = 0,
    val invalidOrInaccessibleCount: Int = 0,
    val publishedCandidates: Int = 0,
    /** Per-category counts (terminal diagnostics; empty while running). */
    val categoryCounts: List<CategoryCount> = emptyList(),
    val restorationVerifiedCount: Int = 0,
    val restorationFailedCount: Int = 0,
)
