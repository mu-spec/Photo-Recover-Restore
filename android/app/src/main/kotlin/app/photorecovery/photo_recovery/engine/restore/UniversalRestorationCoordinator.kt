package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStage
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The ONE authoritative restoration coordinator (Phase 8 + corrections
 * §2/§6/§7).
 *
 * Atomic in-flight reservation (§2): before any per-candidate work, the
 * coordinator claims each candidate id in a concurrent map. A second
 * simultaneous request for the same id never starts new work — it
 * awaits the reservation's outcome (outside any lock; no I/O is ever
 * performed under the reservation map). Different ids proceed
 * independently; identical content hashes never suppress independent
 * candidates. Reservations complete and are released on every outcome
 * (success, failure, cancellation); the restored-outcome ledger then
 * governs later repeats.
 *
 * Counting ownership (no double-counting): items finalized here are
 * recorded exactly once via [RestoreOutcomeCounters.recordOutcome];
 * trash-pipeline items are recorded by that pipeline. Journaled open/
 * share authorization (§6) resolves only exact ledger destinations or
 * COMPLETED journal records.
 */
class UniversalRestorationCoordinator(
    private val candidateStore: CandidateStore,
    private val trashService: MediaStoreTrashRestorationService,
    sourceOpener: ContentOpener,
    destinationOpener: ContentOpener,
    destinationWriter: RestoreDestinationWriter,
    private val contentValidators: (FileCategory) -> ContentValidator?,
    private val counters: RestoreOutcomeCounters,
    private val revalidator: CandidateRevalidator = DefaultCandidateRevalidator(),
    private val sdkInt: () -> Int = { android.os.Build.VERSION.SDK_INT },
    private val copyConcurrency: Int = DEFAULT_COPY_CONCURRENCY,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    transactionJournal: RestoreTransactionJournal =
        RestoreTransactionJournal.inMemory(),
    freshnessProbe: SourceFreshnessProbe? = null,
    private val trashedStateReader: TrashedStateReader? = null,
    private val restoreHasher: (String) -> String? = { null },
) : RestorationService {

    private val journal: RestoreTransactionJournal = transactionJournal

    private val copyRestorer = VerifiedCopyRestorer(
        sourceOpener = sourceOpener,
        destinationOpener = destinationOpener,
        destinationWriter = destinationWriter,
        contentValidators = { category -> contentValidators(category) },
        onCleanupFailure = { counters.recordCleanupFailure() },
        onStage = { candidateId, stage -> stagesByCandidateId[candidateId] = stage },
        journal = transactionJournal,
        freshnessProbe = freshnessProbe,
    )

    private val stagesByCandidateId = ConcurrentHashMap<String, RestorationStage>()

    /** Established RESTORED outcomes by "sessionId\ncandidateId". */
    private val restoredLedger = ConcurrentHashMap<String, RestoreItemResult>()

    /** Destination locator → validated MIME for open/share (§6). */
    private val restoredAccessMime =
        ConcurrentHashMap<String, String>()

    /** Atomic in-flight reservations by "sessionId\ncandidateId". */
    private val inFlight =
        ConcurrentHashMap<String, CompletableDeferred<RestoreItemResult>>()

    fun stageOf(candidateId: String): RestorationStage? =
        stagesByCandidateId[candidateId]

    fun activeStages(): Map<String, RestorationStage> =
        stagesByCandidateId.toMap()

    /** Exact-match authorization for open/share (§6): ledger first,
     * then COMPLETED journal records (survives process restart). */
    override fun accessRecord(locator: String): RestoredAccess? =
        RestoredAccessResolver.resolve(
            locator = locator,
            ledgerMimeByDestination = restoredAccessMime,
            journalRecords = journal.records(),
        )

    private class Claim(
        val deferred: CompletableDeferred<RestoreItemResult>,
    )

    override suspend fun restore(request: RestoreRequest): RestoreReport {
        // Immutable snapshot: deduped, request order preserved.
        val orderedIds = request.candidateIds.distinct()
        val results = ConcurrentHashMap<String, RestoreItemResult>()
        val trashIds = mutableListOf<String>()
        val copyJobs = mutableListOf<Pair<RecoveryCandidate, RestorationHandlerKind>>()
        val claimedCandidates = ConcurrentHashMap<String, RecoveryCandidate>()
        var cancelled = false

        // ---- Atomic reservation phase (§2): claim BEFORE any work. ----
        val myClaims = linkedMapOf<String, Claim>()
        val duplicates = linkedMapOf<String, CompletableDeferred<RestoreItemResult>>()
        for (candidateId in orderedIds) {
            val key = ledgerKey(request.sessionId, candidateId)
            restoredLedger[key]?.let { established ->
                results[candidateId] = established
                continue
            }
            val mine = CompletableDeferred<RestoreItemResult>()
            val existing = inFlight.putIfAbsent(key, mine)
            if (existing == null) {
                myClaims[candidateId] = Claim(mine)
            } else {
                duplicates[candidateId] = existing
            }
        }

        fun completeClaim(candidateId: String, item: RestoreItemResult) {
            val claim = myClaims[candidateId] ?: return
            claim.deferred.complete(item)
            inFlight.remove(
                ledgerKey(request.sessionId, candidateId),
                claim.deferred,
            )
        }

        fun finalizeMine(
            candidateId: String,
            item: RestoreItemResult,
            recordCounters: Boolean = true,
        ) {
            results[candidateId] = item
            stagesByCandidateId[candidateId] = item.stage
            if (recordCounters) counters.recordOutcome(item)
            if (item.status == RestorationStatus.RESTORED) {
                restoredLedger[ledgerKey(request.sessionId, candidateId)] = item
                val mime = claimedCandidates[candidateId]?.mimeType
                if (mime != null) {
                    item.destinationUri?.let { restoredAccessMime[it] = mime }
                }
            }
            completeClaim(candidateId, item)
        }

        try {
            // ---- Classification for claimed ids only. ----
            for (candidateId in myClaims.keys) {
                try {
                    val candidate = candidateStore.find(request.sessionId, candidateId)
                    if (candidate == null) {
                        finalizeMine(
                            candidateId,
                            RestoreItemResult(
                                candidateId = candidateId,
                                status = RestorationStatus.FAILED,
                                failureReason = FailureReason.STALE_CANDIDATE,
                                stage = RestorationStage.FAILED,
                            ),
                        )
                        continue
                    }
                    claimedCandidates[candidateId] = candidate
                    val rejection = revalidator.revalidate(candidate)
                    if (rejection != null) {
                        finalizeMine(
                            candidateId,
                            rejection.copy(
                                stage = if (rejection.status == RestorationStatus.FAILED) {
                                    RestorationStage.FAILED
                                } else {
                                    RestorationStage.PREPARING
                                },
                            ),
                        )
                        continue
                    }
                    if (candidate.encrypted) {
                        finalizeMine(
                            candidateId,
                            RestoreItemResult(
                                candidateId = candidateId,
                                status = RestorationStatus.FAILED,
                                failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                                stage = RestorationStage.FAILED,
                            ),
                        )
                        continue
                    }
                    when (val kind = RestorationHandlerRegistry.handlerFor(
                        candidate, sdkInt(),
                    )) {
                        null -> finalizeMine(
                            candidateId,
                            RestoreItemResult(
                                candidateId = candidateId,
                                status = RestorationStatus.FAILED,
                                failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                                stage = RestorationStage.FAILED,
                            ),
                        )
                        RestorationHandlerKind.MEDIASTORE_TRASH ->
                            trashIds += candidateId
                        else -> copyJobs += candidate to kind
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                    finalizeMine(candidateId, cancelledItem(candidateId))
                } catch (e: Exception) {
                    finalizeMine(
                        candidateId,
                        RestoreItemResult(
                            candidateId = candidateId,
                            status = RestorationStatus.FAILED,
                            failureReason = FailureReason.UNKNOWN,
                            stage = RestorationStage.FAILED,
                        ),
                    )
                }
            }

            // ---- A. Verified MediaStore trash (delegated subset). ----
            if (trashIds.isNotEmpty()) {
                try {
                    val report = trashService.restore(
                        RestoreRequest(request.sessionId, trashIds),
                    )
                    for (item in report.items) {
                        val enriched = item.copy(
                            restorationMethod = if (item.status == RestorationStatus.RESTORED) {
                                RestorationMethod.ORIGINAL_LOCATION
                            } else {
                                RestorationMethod.NONE
                            },
                            stage = when (item.status) {
                                RestorationStatus.RESTORED -> RestorationStage.COMPLETED
                                RestorationStatus.CANCELLED -> RestorationStage.CANCELLED
                                else -> RestorationStage.FAILED
                            },
                        )
                        // Counted by the trash pipeline itself.
                        finalizeMine(item.candidateId, enriched, recordCounters = false)
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                    // §7: an un-trash may have completed in the system
                    // despite our cancellation. Report the ACTUAL state:
                    // fresh IS_TRASHED read distinguishes restored-in-
                    // place from still-trashed. Never claim rollback of
                    // an irreversible completed operation.
                    for (candidateId in trashIds) {
                        if (results.containsKey(candidateId)) continue
                        val candidate = claimedCandidates[candidateId]
                        val locator = candidate?.locatorUri
                        val state = if (locator != null) {
                            try {
                                trashedStateReader?.readIsTrashed(locator)
                            } catch (e2: Exception) {
                                null
                            }
                        } else {
                            null
                        }
                        if (state == 0 && candidate != null) {
                            // §29: state change alone is never verified
                            // success. Continue integrity verification
                            // where feasible: category validation +
                            // complete hash vs the scan-time anchor when
                            // one exists; otherwise honest NOT_AVAILABLE.
                            val verified = verifyUntrashedAfterCancel(candidate)
                            finalizeMine(
                                candidateId,
                                RestoreItemResult(
                                    candidateId = candidateId,
                                    status = RestorationStatus.RESTORED,
                                    destinationUri = locator,
                                    hashVerificationState =
                                        if (verified) {
                                            HashVerificationState.VERIFIED
                                        } else {
                                            HashVerificationState.NOT_AVAILABLE
                                        },
                                    restorationMethod =
                                        RestorationMethod.ORIGINAL_LOCATION,
                                    stage = RestorationStage.COMPLETED,
                                ),
                            )
                        } else {
                            finalizeMine(candidateId, cancelledItem(candidateId))
                        }
                    }
                }
            }

            // ---- B–E. Verified copies / embedded extraction. ----
            if (copyJobs.isNotEmpty()) {
                val semaphore = Semaphore(copyConcurrency.coerceAtLeast(1))
                try {
                    coroutineScope {
                        copyJobs.map { (candidate, kind) ->
                            async {
                                val item = semaphore.withPermit {
                                    app.photorecovery.photo_recovery.engine.RecoveryResourceBudget.withPermit {
                                        try {
                                            copyRestorer.restore(candidate, kind)
                                        } catch (e: CancellationException) {
                                            cancelledItem(candidate.candidateId)
                                        }
                                    }
                                }
                                finalizeMine(candidate.candidateId, item)
                            }
                        }.awaitAll()
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                }
            }
        } finally {
            // Every claim completes exactly once, whatever happened above
            // (including cancellation of this whole request): duplicates
            // waiting on a reservation are always released.
            for ((candidateId, _) in myClaims) {
                if (!results.containsKey(candidateId)) {
                    val item = if (cancelled) {
                        cancelledItem(candidateId)
                    } else {
                        RestoreItemResult(
                            candidateId = candidateId,
                            status = RestorationStatus.FAILED,
                            failureReason = FailureReason.UNKNOWN,
                            stage = RestorationStage.FAILED,
                        )
                    }
                    finalizeMine(candidateId, item)
                }
            }
        }

        // ---- Duplicate requests: established outcome, no re-count. ----
        for ((candidateId, deferred) in duplicates) {
            results[candidateId] = try {
                deferred.await()
            } catch (e: CancellationException) {
                cancelledItem(candidateId)
            }
        }

        val ordered = orderedIds.mapNotNull { results[it] }
        return RestoreReport(ordered)
    }

    /**
     * Post-cancellation integrity check for an un-trash the system
     * completed despite cancellation (§29). True only when the exact
     * scan-time hash anchor still matches the live content (and the
     * category validator, when present, accepts it). A zero IS_TRASHED
     * alone never returns true.
     */
    private fun verifyUntrashedAfterCancel(
        candidate: RecoveryCandidate,
    ): Boolean {
        val locator = candidate.locatorUri ?: return false
        val scanSha = candidate.sha256 ?: return false
        val validator = contentValidators(candidate.category)
        if (validator != null) {
            val validation = try {
                validator.validate(locator)
            } catch (e: Exception) {
                null
            }
            if (validation == null || !validation.isValid) return false
            validation.sha256?.let { return it == scanSha }
        }
        val postSha = try {
            restoreHasher(locator)
        } catch (e: Exception) {
            null
        }
        return postSha != null && postSha == scanSha
    }

    private fun cancelledItem(candidateId: String): RestoreItemResult =
        RestoreItemResult(
            candidateId = candidateId,
            status = RestorationStatus.CANCELLED,
            failureReason = FailureReason.USER_CANCELLED,
            stage = RestorationStage.CANCELLED,
        )

    private fun ledgerKey(sessionId: String, candidateId: String): String =
        "$sessionId\n$candidateId"

    companion object {
        const val DEFAULT_COPY_CONCURRENCY = 2
    }
}
