package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStage
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The ONE authoritative restoration coordinator (Phase 8, §1–§3).
 *
 * Every restoration — MediaStore un-trash, surviving-file copy, SAF
 * copy, thumbnail/cache copy, Files-trash copy-recovery, embedded
 * byte-range extraction — flows through this coordinator: immutable
 * selected-id snapshot, per-candidate session/locator/eligibility
 * revalidation, handler routing via [RestorationHandlerRegistry],
 * serialized system consent (inside the delegated trash pipeline),
 * bounded copy concurrency, duplicate protection, cancellation-safe
 * cleanup and single-owner outcome accounting. No source may bypass
 * these safeguards by writing files itself.
 *
 * Counting ownership (no double-counting, §27): items finalized here
 * (stale, ineligible, handler-less, copies, embedded, cancelled) are
 * recorded exactly once through [RestoreOutcomeCounters.recordOutcome].
 * Items delegated to the trash pipeline are recorded by that pipeline
 * (its verified/failed counters), and this coordinator only enriches
 * their method/stage labels. Already-restored ledger hits are returned
 * as established outcomes without re-copying or re-counting.
 */
class UniversalRestorationCoordinator(
    private val candidateStore: CandidateStore,
    private val trashService: MediaStoreTrashRestorationService,
    sourceOpener: ContentOpener,
    destinationOpener: ContentOpener,
    destinationWriter: RestoreDestinationWriter,
    contentValidators: (FileCategory) -> ContentValidator?,
    private val counters: RestoreOutcomeCounters,
    private val revalidator: CandidateRevalidator = DefaultCandidateRevalidator(),
    private val sdkInt: () -> Int = { android.os.Build.VERSION.SDK_INT },
    private val copyConcurrency: Int = DEFAULT_COPY_CONCURRENCY,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RestorationService {

    private val copyRestorer = VerifiedCopyRestorer(
        sourceOpener = sourceOpener,
        destinationOpener = destinationOpener,
        destinationWriter = destinationWriter,
        contentValidators = { category -> contentValidators(category) },
        onCleanupFailure = { counters.recordCleanupFailure() },
        onStage = { candidateId, stage -> stagesByCandidateId[candidateId] = stage },
    )

    /** Live transaction stages by candidate id (diagnostics only). */
    private val stagesByCandidateId = ConcurrentHashMap<String, RestorationStage>()

    /** Established RESTORED outcomes by "sessionId\ncandidateId":
     * repeated requests return the established result instead of
     * writing a duplicate copy (§17 duplicate protection). */
    private val restoredLedger = ConcurrentHashMap<String, RestoreItemResult>()

    fun stageOf(candidateId: String): RestorationStage? =
        stagesByCandidateId[candidateId]

    fun activeStages(): Map<String, RestorationStage> =
        stagesByCandidateId.toMap()

    override suspend fun restore(request: RestoreRequest): RestoreReport {
        // Immutable snapshot: deduped, request order preserved. Content
        // groups are never targets — only exact independent candidate ids.
        val orderedIds = request.candidateIds.distinct()
        val results = ConcurrentHashMap<String, RestoreItemResult>()
        val trashIds = mutableListOf<String>()
        val copyJobs = mutableListOf<Pair<RecoveryCandidate, RestorationHandlerKind>>()
        var cancelled = false

        // ---- Classification: ledger, freshness, eligibility, routing. ----
        for (candidateId in orderedIds) {
            val ledgerKey = ledgerKey(request.sessionId, candidateId)
            restoredLedger[ledgerKey]?.let { established ->
                results[candidateId] = established
                continue
            }
            val candidate = candidateStore.find(request.sessionId, candidateId)
            if (candidate == null) {
                results[candidateId] = record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.STALE_CANDIDATE,
                        stage = RestorationStage.FAILED,
                    ),
                )
                continue
            }
            val rejection = revalidator.revalidate(candidate)
            if (rejection != null) {
                results[candidateId] = record(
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
                // Encrypted candidates stay honestly ineligible absent a
                // safe explicit mechanism (§5) — never copied as if plain.
                results[candidateId] = record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                        stage = RestorationStage.FAILED,
                    ),
                )
                continue
            }
            val kind = RestorationHandlerRegistry.handlerFor(candidate, sdkInt())
            when {
                kind == null -> results[candidateId] = record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                        stage = RestorationStage.FAILED,
                    ),
                )
                kind == RestorationHandlerKind.MEDIASTORE_TRASH -> trashIds += candidateId
                else -> copyJobs += candidate to kind
            }
        }

        // ---- A. Verified MediaStore trash: delegate the whole subset
        // to the existing pipeline (serialized consent, hash anchors,
        // post-consent verification live there and stay untouched). ----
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
                    results[item.candidateId] = enriched
                    rememberIfRestored(request.sessionId, enriched)
                    // Counted by the trash pipeline itself — not recorded here.
                }
            } catch (e: CancellationException) {
                cancelled = true
                for (candidateId in trashIds) {
                    if (!results.containsKey(candidateId)) {
                        results[candidateId] = record(cancelledItem(candidateId))
                    }
                }
            }
        }

        // ---- B–E. Verified copies / embedded extraction: bounded
        // concurrency, independent per-item outcomes; one bad candidate
        // never aborts unrelated valid items. ----
        if (copyJobs.isNotEmpty()) {
            val semaphore = Semaphore(copyConcurrency.coerceAtLeast(1))
            try {
                coroutineScope {
                    copyJobs.map { (candidate, kind) ->
                        async {
                            val item = semaphore.withPermit {
                                try {
                                    copyRestorer.restore(candidate, kind)
                                } catch (e: CancellationException) {
                                    cancelledItem(candidate.candidateId)
                                }
                            }
                            results[candidate.candidateId] = record(item)
                            rememberIfRestored(request.sessionId, item)
                        }
                    }.awaitAll()
                }
            } catch (e: CancellationException) {
                cancelled = true
            }
        }

        // ---- Assemble in request order; every id gets exactly one
        // outcome, skipped/cancelled never counted as restored. ----
        val ordered = orderedIds.map { candidateId ->
            results[candidateId] ?: record(
                if (cancelled) {
                    cancelledItem(candidateId)
                } else {
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.UNKNOWN,
                        stage = RestorationStage.FAILED,
                    )
                },
            )
        }
        return RestoreReport(ordered)
    }

    private fun record(result: RestoreItemResult): RestoreItemResult {
        stagesByCandidateId[result.candidateId] = result.stage
        counters.recordOutcome(result)
        return result
    }

    private fun cancelledItem(candidateId: String): RestoreItemResult =
        RestoreItemResult(
            candidateId = candidateId,
            status = RestorationStatus.CANCELLED,
            failureReason = FailureReason.USER_CANCELLED,
            stage = RestorationStage.CANCELLED,
        )

    private fun rememberIfRestored(sessionId: String, item: RestoreItemResult) {
        if (item.status == RestorationStatus.RESTORED) {
            restoredLedger[ledgerKey(sessionId, item.candidateId)] = item
        }
    }

    private fun ledgerKey(sessionId: String, candidateId: String): String =
        "$sessionId\n$candidateId"

    companion object {
        const val DEFAULT_COPY_CONCURRENCY = 2
    }
}
