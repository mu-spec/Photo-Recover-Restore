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
    // Aggregated Phase 2 accounting at termination (mirrors
    // [RecoveryDiagnostics]). Restored by Phase 3: the coordinator and
    // bridge mapper have always carried these fields, but the model
    // declaration had lost them in the Phase 3A counter rename, which
    // left the committed source non-compiling.
    val recordsInspected: Int = 0,
    val verifiedDeletedCandidates: Int = 0,
    val rejectedOrdinaryPhotos: Int = 0,
    val identicalContentExtraCopies: Int = 0,
    val invalidOrInaccessibleCount: Int = 0,
    val publishedCandidates: Int = 0,
    val restorationVerifiedCount: Int = 0,
    val restorationFailedCount: Int = 0,
    /** Phase 8 restoration outcome accounting (stable keys; see
     * RestoreOutcomeCounters.outcomeCounts). Empty for pre-Phase-8
     * snapshots. */
    val restoreOutcomeCounts: Map<String, Long> = emptyMap(),
    /** Phase 9 genuine performance instrumentation (stable keys;
     * measured ms/counts only; absent key = unavailable). See
     * PerformanceMetrics. Never contains paths or candidate data. */
    val performanceCounts: Map<String, Long> = emptyMap(),
    // Phase 3 survivor/thumbnail walk accounting (aggregated).
    /** Valid E3 surviving copies published by file-walk sources. */
    val survivingCopiesValidated: Int = 0,
    /** Valid E4 thumbnail-class artifacts published by walk sources. */
    val thumbnailArtifactsValidated: Int = 0,
    /** Published artifacts found in hidden/temp/extensionless locations. */
    val hiddenArtifactsValidated: Int = 0,
    /** Same underlying item rediscovered via another plane/source. */
    val identityDuplicatesSuppressed: Int = 0,
    /** Files excluded because they are (or match) active gallery media. */
    val activeMediaExcluded: Int = 0,
    /** Valid images filtered as icons/stickers/tiny assets. */
    val filteredIrrelevantCount: Int = 0,
    /** Discovery locations that existed but could not be read. */
    val locationsInaccessible: Int = 0,
    /** Directories actually descended during bounded walks. */
    val directoriesInspected: Int = 0,

    // Phase 4 carving accounting (contract v5; zero for non-carving sources).
    /** Files with artifact provenance discovered as potential containers. */
    val containersDiscovered: Int = 0,
    /** Containers actually scanned in this session. */
    val containersInspected: Int = 0,
    /** Total container bytes read by signature scanners. */
    val bytesScanned: Long = 0L,
    /** Candidate signature starts attempted. */
    val signatureMatches: Int = 0,
    /** Segments passing structural parse (pre-decode gate). */
    val structurallyValidSegments: Int = 0,
    /** Signature starts rejected (malformed, undecodable, whole-file). */
    val invalidSegments: Int = 0,
    /** Segments truncated by container EOF or segment-size bounds. */
    val truncatedSegments: Int = 0,
    /** Full embedded images passing genuine content validation. */
    val embeddedImagesValidated: Int = 0,
    /** Embedded thumbnails passing genuine content validation. */
    val embeddedThumbnailsValidated: Int = 0,
    /** Candidates whose active-relationship check ran out of budget
     * (relationship honestly unknown, never assumed absent). */
    val activeComparisonBudgetExhausted: Int = 0,
    /** Times a resource budget limited coverage (reported, not silent). */
    val budgetLimitEvents: Int = 0,
    // Phase 4A hash-state accounting (contract v6; aggregated from
    // the retained candidates at termination).
    /** Published candidates whose hash was deferred by the T-34
     * lazy-hash policy (full hash verified at restore time). */
    val deferredHashCount: Int = 0,
    /** Published candidates with an in-scan verified SHA-256. */
    val verifiedHashCount: Int = 0,
    // Phase 5 aggregated shared/backup/removable accounting (contract v7).
    val messagingArtifactsValidated: Int = 0,
    val backupArtifactsValidated: Int = 0,
    val removableVolumeFilesInspected: Int = 0,
    // Phase 5A aggregated document/archive accounting (contract v8).
    val encryptedFileCount: Int = 0,
    val unsupportedFormatCount: Int = 0,
    // Phase 6 publication-gate accounting (contract v9). Precise
    // meanings: candidates an emitted source produced but the
    // centralized PublicationGate refused to publish. Sources count
    // their own pre-emission rejections in their lane counters; gate
    // counters count only post-classification refusals, so no event is
    // ever double-counted across layers.
    /** Emitted candidates rejected by the centralized publication gate. */
    val publicationGateRejections: Int = 0,
    /** Gate rejections: unauthorized/unbound source or scope, or evidence/class/hash/format incoherence. */
    val insufficientProvenanceRejections: Int = 0,
    /** Gate rejections: stale identity (session mismatch or hash mismatch). */
    val staleCandidateRejections: Int = 0,
    // Phase 7 identity/reconciliation accounting (contract v10).
    // Precise meanings (see CandidateReconciler + ARCHITECTURE §identity):
    /** Every candidate emission reaching the coordinator (pre-gate). */
    val rawDiscoveries: Int = 0,
    /** Candidates the publication gate accepted (pre-reconciliation). */
    val validatedDiscoveries: Int = 0,
    /** Authoritative distinct retained candidates (candidate-store size).
     * Always equals [publishedCandidates] and [totalCandidates]. */
    val uniquePublishedCandidates: Int = 0,
    /** Gate-accepted candidates suppressed as proven repeats of an
     * already-retained physical artifact (identity-level, never
     * content-hash based). Walk-plane registry suppressions are
     * counted separately in [identityDuplicatesSuppressed]. */
    val repeatedPhysicalDiscoveriesSuppressed: Int = 0,
    /** Distinct verified exact-content groups with 2+ retained members. */
    val exactContentGroupCount: Int = 0,
    /** Retained candidates beyond the first in each verified
     * exact-content group (store-derived; all remain independently
     * restorable). Distinct from per-source identicalContentExtraCopies
     * aggregations, which are source-reported. */
    val identicalContentRetainedCopies: Int = 0,
    /** Gate refusals because the candidate category was outside the
     * scan's permitted scope (category isolation, §14). */
    val categoryConflictsRejected: Int = 0,
    /** Same-physical-artifact reconciliations where retained and
     * incoming candidates asserted different source domains. */
    val sourceDomainConflicts: Int = 0,
    /** Retained candidates whose physical identity could not be
     * established from locator/host evidence (candidate-id fallback). */
    val unresolvedIdentityRelationships: Int = 0,
    /** Retained candidates replaced in place by a stronger-evidence
     * rediscovery of the same physical artifact (same candidate id). */
    val candidateUpdates: Int = 0,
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
    // Phase 3 file-walk accounting (all zero for sources that do not walk).
    /** Valid E3 surviving copies published by this source. */
    val survivingCopiesValidated: Int = 0,
    /** Valid E4 thumbnail-class artifacts published by this source. */
    val thumbnailArtifactsValidated: Int = 0,
    /** Published artifacts from hidden/temp/extensionless locations. */
    val hiddenArtifactsValidated: Int = 0,
    /** Same underlying item rediscovered via another plane/source. */
    val identityDuplicatesSuppressed: Int = 0,
    /** Files excluded because they are (or match) active gallery media. */
    val activeMediaExcluded: Int = 0,
    /** Valid images filtered as icons/stickers/tiny assets. */
    val filteredIrrelevantCount: Int = 0,
    /** Discovery locations that existed but could not be read. */
    val locationsInaccessible: Int = 0,
    /** Directories actually descended by bounded walks. */
    val directoriesInspected: Int = 0,

    // Phase 4 carving accounting (contract v5; zero for non-carving sources).
    /** Files with artifact provenance discovered as potential containers. */
    val containersDiscovered: Int = 0,
    /** Containers actually scanned in this session. */
    val containersInspected: Int = 0,
    /** Total container bytes read by signature scanners. */
    val bytesScanned: Long = 0L,
    /** Candidate signature starts attempted. */
    val signatureMatches: Int = 0,
    /** Segments passing structural parse (pre-decode gate). */
    val structurallyValidSegments: Int = 0,
    /** Signature starts rejected (malformed, undecodable, whole-file). */
    val invalidSegments: Int = 0,
    /** Segments truncated by container EOF or segment-size bounds. */
    val truncatedSegments: Int = 0,
    /** Full embedded images passing genuine content validation. */
    val embeddedImagesValidated: Int = 0,
    /** Embedded thumbnails passing genuine content validation. */
    val embeddedThumbnailsValidated: Int = 0,
    /** Candidates whose active-relationship check ran out of budget
     * (relationship honestly unknown, never assumed absent). */
    val activeComparisonBudgetExhausted: Int = 0,
    /** Times a resource budget limited coverage (reported, not silent). */
    val budgetLimitEvents: Int = 0,
    // Phase 4A lazy-hash accounting (contract v6; zero unless this
    // source published deferred-hash large media).
    /** Candidates published with a deferred (T-34) hash state. */
    val deferredHashCount: Int = 0,
    // Phase 5 shared/backup/removable accounting (contract v7; zero for
    // sources that do not walk shared storage).
    /** Validated artifacts published from messaging-shared locations. */
    val messagingArtifactsValidated: Int = 0,
    /** Validated artifacts published from user backup locations. */
    val backupArtifactsValidated: Int = 0,
    /** Files inspected on removable volumes during walks. */
    val removableVolumeFilesInspected: Int = 0,
    // Phase 5A document/archive accounting (contract v8).
    /** Files whose validated structure declares encryption. */
    val encryptedFileCount: Int = 0,
    /** Files rejected because no validator supports their format. */
    val unsupportedFormatCount: Int = 0,
    // Phase 6 publication-gate accounting (contract v9). Precise
    // meanings: candidates an emitted source produced but the
    // centralized PublicationGate refused to publish. Sources count
    // their own pre-emission rejections in their lane counters; gate
    // counters count only post-classification refusals, so no event is
    // ever double-counted across layers.
    /** Emitted candidates rejected by the centralized publication gate. */
    val publicationGateRejections: Int = 0,
    /** Gate rejections: unauthorized/unbound source or scope, or evidence/class/hash/format incoherence. */
    val insufficientProvenanceRejections: Int = 0,
    /** Gate rejections: stale identity (session mismatch or hash mismatch). */
    val staleCandidateRejections: Int = 0,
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
    /** Phase 8 restoration outcome accounting (stable keys; see
     * RestoreOutcomeCounters.outcomeCounts). Empty for pre-Phase-8
     * snapshots. */
    val restoreOutcomeCounts: Map<String, Long> = emptyMap(),
    /** Phase 9 genuine performance instrumentation (stable keys;
     * measured ms/counts only; absent key = unavailable). See
     * PerformanceMetrics. Restoration keys (restore_*) accumulate
     * across scans; scan keys reset per session. */
    val performanceCounts: Map<String, Long> = emptyMap(),
    // Phase 3 aggregated walk accounting (contract v4).
    val survivingCopiesValidated: Int = 0,
    val thumbnailArtifactsValidated: Int = 0,
    val hiddenArtifactsValidated: Int = 0,
    val identityDuplicatesSuppressed: Int = 0,
    val activeMediaExcluded: Int = 0,
    val filteredIrrelevantCount: Int = 0,
    val locationsInaccessible: Int = 0,
    val directoriesInspected: Int = 0,

    // Phase 4 carving accounting (contract v5; zero for non-carving sources).
    /** Files with artifact provenance discovered as potential containers. */
    val containersDiscovered: Int = 0,
    /** Containers actually scanned in this session. */
    val containersInspected: Int = 0,
    /** Total container bytes read by signature scanners. */
    val bytesScanned: Long = 0L,
    /** Candidate signature starts attempted. */
    val signatureMatches: Int = 0,
    /** Segments passing structural parse (pre-decode gate). */
    val structurallyValidSegments: Int = 0,
    /** Signature starts rejected (malformed, undecodable, whole-file). */
    val invalidSegments: Int = 0,
    /** Segments truncated by container EOF or segment-size bounds. */
    val truncatedSegments: Int = 0,
    /** Full embedded images passing genuine content validation. */
    val embeddedImagesValidated: Int = 0,
    /** Embedded thumbnails passing genuine content validation. */
    val embeddedThumbnailsValidated: Int = 0,
    /** Candidates whose active-relationship check ran out of budget
     * (relationship honestly unknown, never assumed absent). */
    val activeComparisonBudgetExhausted: Int = 0,
    /** Times a resource budget limited coverage (reported, not silent). */
    val budgetLimitEvents: Int = 0,
    // Phase 4A hash-state accounting (contract v6).
    /** Published candidates whose hash was deferred (T-34). */
    val deferredHashCount: Int = 0,
    /** Published candidates with an in-scan verified SHA-256. */
    val verifiedHashCount: Int = 0,
    // Phase 5 aggregated shared/backup/removable accounting (contract v7).
    val messagingArtifactsValidated: Int = 0,
    val backupArtifactsValidated: Int = 0,
    val removableVolumeFilesInspected: Int = 0,
    // Phase 5A aggregated document/archive accounting (contract v8).
    val encryptedFileCount: Int = 0,
    val unsupportedFormatCount: Int = 0,
    // Phase 6 publication-gate accounting (contract v9). Precise
    // meanings: candidates an emitted source produced but the
    // centralized PublicationGate refused to publish. Sources count
    // their own pre-emission rejections in their lane counters; gate
    // counters count only post-classification refusals, so no event is
    // ever double-counted across layers.
    /** Emitted candidates rejected by the centralized publication gate. */
    val publicationGateRejections: Int = 0,
    /** Gate rejections: unauthorized/unbound source or scope, or evidence/class/hash/format incoherence. */
    val insufficientProvenanceRejections: Int = 0,
    /** Gate rejections: stale identity (session mismatch or hash mismatch). */
    val staleCandidateRejections: Int = 0,
    // Phase 7 identity/reconciliation accounting (contract v10).
    // Precise meanings (see CandidateReconciler + ARCHITECTURE §identity):
    /** Every candidate emission reaching the coordinator (pre-gate). */
    val rawDiscoveries: Int = 0,
    /** Candidates the publication gate accepted (pre-reconciliation). */
    val validatedDiscoveries: Int = 0,
    /** Authoritative distinct retained candidates (candidate-store size).
     * Always equals [publishedCandidates] and [totalCandidates]. */
    val uniquePublishedCandidates: Int = 0,
    /** Gate-accepted candidates suppressed as proven repeats of an
     * already-retained physical artifact (identity-level, never
     * content-hash based). Walk-plane registry suppressions are
     * counted separately in [identityDuplicatesSuppressed]. */
    val repeatedPhysicalDiscoveriesSuppressed: Int = 0,
    /** Distinct verified exact-content groups with 2+ retained members. */
    val exactContentGroupCount: Int = 0,
    /** Retained candidates beyond the first in each verified
     * exact-content group (store-derived; all remain independently
     * restorable). Distinct from per-source identicalContentExtraCopies
     * aggregations, which are source-reported. */
    val identicalContentRetainedCopies: Int = 0,
    /** Gate refusals because the candidate category was outside the
     * scan's permitted scope (category isolation, §14). */
    val categoryConflictsRejected: Int = 0,
    /** Same-physical-artifact reconciliations where retained and
     * incoming candidates asserted different source domains. */
    val sourceDomainConflicts: Int = 0,
    /** Retained candidates whose physical identity could not be
     * established from locator/host evidence (candidate-id fallback). */
    val unresolvedIdentityRelationships: Int = 0,
    /** Retained candidates replaced in place by a stronger-evidence
     * rediscovery of the same physical artifact (same candidate id). */
    val candidateUpdates: Int = 0,
)
