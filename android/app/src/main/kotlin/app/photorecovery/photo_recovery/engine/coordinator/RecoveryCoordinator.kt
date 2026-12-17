package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.capability.StorageCapabilityResolver
import app.photorecovery.photo_recovery.engine.model.CandidateBatchEvent
import app.photorecovery.photo_recovery.engine.model.CategoryCount
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.includes
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryDiagnostics
import app.photorecovery.photo_recovery.engine.model.RecoveryEvent
import app.photorecovery.photo_recovery.engine.model.ScanRequest
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.SourceFinishedEvent
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.sources.RecoverySource
import app.photorecovery.photo_recovery.engine.sources.RecoverySourceRegistry
import app.photorecovery.photo_recovery.engine.sources.SourceScanContext
import app.photorecovery.photo_recovery.engine.validation.CandidateClassifier
import app.photorecovery.photo_recovery.engine.validation.CandidateValidator
import app.photorecovery.photo_recovery.engine.validation.ClassificationContext
import app.photorecovery.photo_recovery.engine.validation.ConservativeCandidateClassifier
import app.photorecovery.photo_recovery.engine.validation.InvariantCandidateValidator
import app.photorecovery.photo_recovery.engine.validation.ValidationContext
import app.photorecovery.photo_recovery.engine.validation.ValidationOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Receives scan events from the coordinator. Each callback returns whether
 * delivery succeeded; false increments the corresponding dropped counter in
 * diagnostics. The candidate store remains the source of truth regardless.
 */
interface ScanEventListener {
    suspend fun onProgress(event: ScanProgressEvent): Boolean
    suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean
    suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean
    suspend fun onTerminated(event: ScanTerminatedEvent): Boolean
}

sealed interface StartScanResult {
    data class Started(val sessionId: String) : StartScanResult
    data class AlreadyRunning(val activeSessionId: String) : StartScanResult
}

/**
 * Unified scan orchestration (architecture §10).
 *
 * Guarantees:
 *  - single-flight: a second start while a scan runs is rejected with the
 *    active session id (never a second concurrent scan);
 *  - exception isolation: a throwing source fails alone; siblings complete;
 *  - capability revalidation immediately before each source starts (a
 *    permission/volume loss degrades that source to skipped, scan to PARTIAL);
 *  - exactly one terminal transition per session, always emitted;
 *  - empty registry / no authorised sources => FAILED with an explicit
 *    reason (recovery unavailable), never a fabricated COMPLETED scan;
 *  - bounded concurrency via semaphore (default 3, clamped 1..8) and bounded
 *    candidate batches (clamped 1..500);
 *  - stale-session safety: events carry sessionId; cancel/diagnostics/page
 *    calls for unknown or finished sessions fail typedly instead of guessing.
 *
 * All storage work runs on the injected [scope] (Dispatchers.IO in
 * production); the main thread is never touched.
 */
class RecoveryCoordinator(
    private val registry: RecoverySourceRegistry,
    private val sessionManager: ScanSessionManager,
    private val candidateStore: CandidateStore,
    private val capabilityResolver: StorageCapabilityResolver,
    private val validator: CandidateValidator = InvariantCandidateValidator(),
    private val restoreCounters: app.photorecovery.photo_recovery.engine.restore.RestoreOutcomeCounters? = null,
    private val classifier: CandidateClassifier = ConservativeCandidateClassifier(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Active-media facts for classification (Phase 3). The production
     * provider is backed by the shared per-scan active index; the default
     * keeps Phase 1/2 unit harnesses behaviour-identical. */
    private val classificationContextProvider: () -> ClassificationContext =
        { ClassificationContext() },
    /** Runs once per scan before any source starts (Phase 3: invalidates
     * the shared active-media index so each scan re-derives it). */
    private val onScanStarting: () -> Unit = {},
    /** Phase 7 centralized identity reconciliation. Injected in tests;
     * production owns one instance bound to the candidate store. */
    candidateReconciler: CandidateReconciler? = null,
    /** Phase 8: genuine copy/embedded restoration handlers are wired. */
    private val copyRestorationAvailable: Boolean = false,
) {
    private val reconciler: CandidateReconciler =
        candidateReconciler ?: CandidateReconciler(candidateStore)

    @Volatile
    var eventListener: ScanEventListener? = null

    private val controllers = ConcurrentHashMap<String, CancellationController>()

    private val diagnosticsBySession = ConcurrentHashMap<String, RecoveryDiagnostics>()

    /** Derived store aggregates cached by [CandidateStore.version] (§18);
     * diagnostics reads on a live scan no longer rescan every candidate. */
    private data class StoreAggregates(
        val groupCount: Int,
        val retainedCopies: Int,
        val deferredHashCount: Int,
        val verifiedHashCount: Int,
        val categoryCounts: List<CategoryCount>,
    )

    @Volatile
    private var aggregatesVersion: Long = -1L

    @Volatile
    private var aggregatesSessionId: String? = null

    @Volatile
    private var aggregatesCache: StoreAggregates? = null

    private val aggregatesLock = Any()

    private fun validateCurrent(
        candidate: RecoveryCandidate,
        sessionId: String,
    ): ValidationOutcome {
        // A URI/path plus size/mtime is not a content freshness proof,
        // and authorization can be revoked mid-session. Never reuse a
        // prior validation result without re-reading current evidence.
        PerformanceMetrics.increment("invariant_validation_runs")
        PerformanceMetrics.increment("validation_cache_bypasses")
        val startedNs = System.nanoTime()
        val outcome = validator.validate(candidate, ValidationContext(sessionId))
        PerformanceMetrics.recordDurationMs(
            "invariant_validation_ms", System.nanoTime() - startedNs,
        )
        return outcome
    }

    private fun aggregatesFor(sessionId: String): StoreAggregates =
        synchronized(aggregatesLock) {
            val versionBefore = candidateStore.version()
            val cached = aggregatesCache
            if (cached != null && aggregatesSessionId == sessionId &&
                aggregatesVersion == versionBefore
            ) {
                return@synchronized cached
            }

            // Snapshot candidates between matching store-version reads. A
            // source can flush another batch concurrently with live
            // diagnostics; do not cache hash/category totals from a mixed
            // view (e.g. rows present before their version increment).
            val candidates = candidateStore.candidates(sessionId)
            val snapshotVersion = candidateStore.version()
            if (snapshotVersion != versionBefore) {
                return@synchronized aggregatesFor(sessionId)
            }
            val counts = HashMap<String, Int>()
            val byCategory = LinkedHashMap<FileCategory, MutableList<RecoveryCandidate>>()
            var deferred = 0
            var verified = 0
            for (candidate in candidates) {
                candidate.exactDuplicateGroupId?.let { groupId ->
                    counts[groupId] = (counts[groupId] ?: 0) + 1
                }
                byCategory.getOrPut(candidate.category) { mutableListOf() } += candidate
                when (candidate.hashVerificationState) {
                    HashVerificationState.DEFERRED -> deferred++
                    HashVerificationState.VERIFIED -> verified++
                    else -> Unit
                }
            }
            var groups = 0
            var extraCopies = 0
            for (size in counts.values) {
                if (size >= 2) {
                    groups++
                    extraCopies += size - 1
                }
            }
            val aggregates = StoreAggregates(
                groupCount = groups,
                retainedCopies = extraCopies,
                deferredHashCount = deferred,
                verifiedHashCount = verified,
                categoryCounts = byCategory.map { (category, items) ->
                    CategoryCount(
                        category = category,
                        published = items.size,
                        verifiedDeleted = items.count {
                            it.recoveryClass ==
                                app.photorecovery.photo_recovery.engine.model.RecoveryClass.VERIFIED_DELETED
                        },
                    )
                }.sortedBy { it.category.ordinal },
            )
            if (candidateStore.version() != snapshotVersion) {
                return@synchronized aggregatesFor(sessionId)
            }
            aggregatesCache = aggregates
            aggregatesSessionId = sessionId
            aggregatesVersion = snapshotVersion
            aggregates
        }

    fun start(request: ScanRequest): StartScanResult {
        val session = sessionManager.tryCreateSession()
            ?: return StartScanResult.AlreadyRunning(
                sessionManager.activeSessionId() ?: "unknown",
            )
        candidateStore.retainOnly(session.sessionId)
        PerformanceMetrics.resetSession()
        reconciler.beginSession(session.sessionId)
        diagnosticsBySession.keys.filter { it != session.sessionId }
            .forEach { diagnosticsBySession.remove(it) }
        val controller = CancellationController()
        controllers[session.sessionId] = controller
        // Create the RUNNING diagnostics entry synchronously at start, so
        // getDiagnostics() for a genuinely active scan always returns a
        // RUNNING snapshot — never "unknown session" merely because no
        // terminal diagnostics exist yet. finishSession overwrites this
        // entry with the terminal record. (Dropped-event counters are
        // local to runScan and land with the terminal overwrite.)
        diagnosticsBySession[session.sessionId] = RecoveryDiagnostics(
            sessionId = session.sessionId,
            state = ScanTerminalState.RUNNING,
            startedAtEpochMs = session.startedAtEpochMs,
        )
        // ATOMIC guarantees the coroutine enters runScan even if cancel() is
        // called before a queued dispatcher starts it. Otherwise its body
        // (and finally-based session/terminal cleanup) would never run.
        val job = scope.launch(start = CoroutineStart.ATOMIC) {
            runScan(session, request, controller)
        }
        controller.attachJob(job)
        return StartScanResult.Started(session.sessionId)
    }

    fun cancel(sessionId: String): Boolean {
        if (!sessionManager.isActive(sessionId)) return false
        val controller = controllers[sessionId] ?: return false
        PerformanceMetrics.cancellationRequested()
        controller.cancel()
        return true
    }

    fun isActive(sessionId: String): Boolean = sessionManager.isActive(sessionId)

    fun diagnostics(sessionId: String): RecoveryDiagnostics? {
        val stored = diagnosticsBySession[sessionId] ?: return null
        if (!sessionManager.isActive(sessionId)) return stored
        // Live values for an active scan; unknown/expired sessions (no
        // entry at all) still return null -> typed session_not_found.
        val elapsedMs = maxOf(
            0L,
            System.currentTimeMillis() - stored.startedAtEpochMs,
        )
        val restoreSnapshot = restoreCounters?.snapshot()
        val recon = reconciler.snapshot()
        val aggregates = aggregatesFor(sessionId)
        val (groupCount, retainedCopies) =
            aggregates.groupCount to aggregates.retainedCopies
        val retainedCount = candidateStore.count(sessionId)
        return stored.copy(
            elapsedMs = elapsedMs,
            totalCandidates = retainedCount,
            publishedCandidates = retainedCount,
            uniquePublishedCandidates = retainedCount,
            restorationVerifiedCount = restoreSnapshot?.verifiedCount ?: 0,
            restorationFailedCount = restoreSnapshot?.failedCount ?: 0,
            restoreOutcomeCounts = restoreCounters?.outcomeCounts()
                ?: emptyMap(),
            rawDiscoveries = recon.rawDiscoveries,
            validatedDiscoveries = recon.validatedDiscoveries,
            repeatedPhysicalDiscoveriesSuppressed =
                recon.repeatedPhysicalDiscoveriesSuppressed,
            exactContentGroupCount = groupCount,
            identicalContentRetainedCopies = retainedCopies,
            categoryConflictsRejected = recon.categoryConflictsRejected,
            sourceDomainConflicts = recon.sourceDomainConflicts,
            unresolvedIdentityRelationships =
                recon.unresolvedIdentityRelationships,
            candidateUpdates = recon.candidateUpdates,
            performanceCounts = run {
                PerformanceMetrics.recordMaximum(
                    "heavy_operations_high_water",
                    app.photorecovery.photo_recovery.engine.RecoveryResourceBudget.highWaterMark.toLong(),
                )
                PerformanceMetrics.snapshot()
            },
        )
    }

    fun candidatesPage(
        sessionId: String,
        domainFilter: SourceDomain?,
        offset: Int,
        limit: Int,
    ): CandidatePage = candidateStore.page(sessionId, domainFilter, offset, limit)

    /** Cancels any active scan. Called on engine teardown; terminal events fire synchronously-ish via the scope. */
    fun shutdown() {
        sessionManager.activeSessionId()?.let { cancel(it) }
        controllers.clear()
    }

    private suspend fun runScan(
        session: ScanSession,
        request: ScanRequest,
        controller: CancellationController,
    ) {
        val startedNanos = System.nanoTime()
        val batchSize = request.batchSize.coerceIn(1, 500)
        val maxConcurrency = if (request.maxConcurrency <= 0) {
            DEFAULT_CONCURRENCY
        } else {
            request.maxConcurrency.coerceIn(1, 8)
        }
        val droppedProgress = AtomicLong(0)
        val droppedBatches = AtomicLong(0)
        val outcomes = ConcurrentHashMap<String, SourceOutcome>()
        var terminalState = ScanTerminalState.FAILED
        var failureReason = FailureReason.UNKNOWN
        var detailCode: String? = null

        try {
            controller.checkActive()
            val initialSnapshot = capabilityResolver.snapshot()
            val authorised = registry.authorisedFrom(
                initialSnapshot, request.sourceIds, request.scope,
            )
            PerformanceMetrics.scanInitializationFinished()
            when {
                registry.isEmpty -> {
                    failureReason = FailureReason.SOURCE_FAILED
                    detailCode = DETAIL_NO_SOURCES_REGISTERED
                }
                request.scope != app.photorecovery.photo_recovery.engine.model.ScanScope.ALL &&
                    registry.descriptorsForScope(request.scope).isEmpty() -> {
                    // No implemented source exists for this category family
                    // in this build (e.g. video-only before Phase 4A).
                    // Report honestly as failed/unsupported — never as a
                    // successful empty scan.
                    failureReason = FailureReason.UNKNOWN
                    detailCode = DETAIL_SCAN_SCOPE_UNSUPPORTED
                }
                authorised.isEmpty() -> {
                    failureReason = FailureReason.PERMISSION_DENIED
                    detailCode = DETAIL_NO_SOURCES_AUTHORISED
                }
                else -> {
                    onScanStarting()
                    // Phase 9 (§6): launch in scheduling-tier order
                    // (stable within a tier: registration order kept).
                    // The bounded semaphore admits FIFO, so every tier
                    // is eventually admitted — priority orders starts,
                    // it never excludes or starves a source.
                    val scheduled = authorised.sortedBy {
                        it.descriptor.priority.ordinal
                    }
                    val semaphore = Semaphore(maxConcurrency)
                    coroutineScope {
                        scheduled.map { source ->
                            async {
                                semaphore.withPermit {
                                    app.photorecovery.photo_recovery.engine.RecoveryResourceBudget.withPermit {
                                    val outcome = runSource(
                                        source = source,
                                        session = session,
                                        controller = controller,
                                        batchSize = batchSize,
                                        droppedProgress = droppedProgress,
                                        droppedBatches = droppedBatches,
                                        continueIncomplete = request.continueIncomplete,
                                        scanScope = request.scope,
                                        permittedCategories =
                                            FileCategory.values()
                                                .filter { request.scope.includes(it) }
                                                .toSet(),
                                    )
                                    outcomes[source.descriptor.sourceId] = outcome
                                    deliverSourceFinished(session.sessionId, outcome)
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                    val completed = outcomes.values.count {
                        it.status == SourceScanStatus.COMPLETED
                    }
                    when {
                        controller.isCancelled -> {
                            terminalState = ScanTerminalState.CANCELLED
                            failureReason = FailureReason.USER_CANCELLED
                        }
                        completed == authorised.size -> {
                            terminalState = ScanTerminalState.COMPLETED
                            failureReason = FailureReason.NONE
                        }
                        completed > 0 -> {
                            terminalState = ScanTerminalState.PARTIAL
                            failureReason = FailureReason.SOURCE_FAILED
                        }
                        else -> {
                            terminalState = ScanTerminalState.FAILED
                            failureReason = FailureReason.SOURCE_FAILED
                            detailCode = DETAIL_ALL_SOURCES_FAILED
                        }
                    }
                }
            }
            if (controller.isCancelled && terminalState == ScanTerminalState.FAILED &&
                detailCode == null
            ) {
                terminalState = ScanTerminalState.CANCELLED
                failureReason = FailureReason.USER_CANCELLED
            }
        } catch (e: CancellationException) {
            terminalState = ScanTerminalState.CANCELLED
            failureReason = FailureReason.USER_CANCELLED
            detailCode = null
        } catch (e: Throwable) {
            terminalState = ScanTerminalState.FAILED
            failureReason = FailureReason.UNKNOWN
            detailCode = e.javaClass.simpleName
        } finally {
            finishSession(
                session = session,
                state = terminalState,
                failureReason = failureReason,
                detailCode = detailCode,
                startedNanos = startedNanos,
                droppedProgress = droppedProgress.get(),
                droppedBatches = droppedBatches.get(),
                outcomes = outcomes,
            )
            controllers.remove(session.sessionId)
        }
    }

    private suspend fun runSource(
        source: RecoverySource,
        session: ScanSession,
        controller: CancellationController,
        batchSize: Int,
        droppedProgress: AtomicLong,
        droppedBatches: AtomicLong,
        continueIncomplete: Boolean = false,
        scanScope: app.photorecovery.photo_recovery.engine.model.ScanScope,
        permittedCategories: Set<FileCategory>,
    ): SourceOutcome {
        val sourceId = source.descriptor.sourceId
        // Revalidate capability immediately before starting this source: a
        // permission or volume change since scheduling degrades honestly.
        val freshSnapshot = try {
            capabilityResolver.snapshot()
        } catch (e: Exception) {
            return skippedOutcome(session.sessionId, sourceId, "capability_check_failed")
        }
        val capability = freshSnapshot.sources.firstOrNull { it.sourceId == sourceId }
        if (capability == null ||
            (capability.status != CapabilityStatus.AVAILABLE &&
                capability.status != CapabilityStatus.LIMITED)
        ) {
            return skippedOutcome(
                sessionId = session.sessionId,
                sourceId = sourceId,
                detailCode = capability?.reasonCode ?: "source_not_authorised",
            )
        }

        val emitted = AtomicInteger(0)
        // Phase 6 centralized publication-gate accounting (contract v9).
        val gateRejections = AtomicInteger(0)
        val insufficientProvenanceRejections = AtomicInteger(0)
        val staleCandidateRejections = AtomicInteger(0)
        val pendingBatch = mutableListOf<RecoveryCandidate>()
        val batchLock = Any()
        val batchFlushMutex = Mutex()

        suspend fun flushBatch() = batchFlushMutex.withLock {
            val batch = synchronized(batchLock) {
                if (pendingBatch.isEmpty()) return@withLock
                val copy = pendingBatch.toList()
                pendingBatch.clear()
                copy
            }
            PerformanceMetrics.firstBatch()
            PerformanceMetrics.increment("candidate_batch_count")
            PerformanceMetrics.increment("candidate_batch_items", batch.size.toLong())
            val delivered = deliver(
                CandidateBatchEvent(session.sessionId, batch),
            )
            if (!delivered) droppedBatches.incrementAndGet()
        }

        val context = SourceScanContext(
            sessionId = session.sessionId,
            capabilities = freshSnapshot,
            cancelledProvider = { controller.isCancelled },
            activeChecker = { controller.checkActive() },
            progressEmitter = { itemsScanned, candidatesFound, messageCode ->
                val delivered = deliver(
                    ScanProgressEvent(
                        sessionId = session.sessionId,
                        sourceId = sourceId,
                        itemsScanned = itemsScanned,
                        candidatesFound = candidatesFound,
                        messageCode = messageCode,
                    ),
                )
                if (!delivered) droppedProgress.incrementAndGet()
            },
            continueIncomplete = continueIncomplete,
            scanScope = scanScope,
        )

        // Phase 6 integrity corrections (§1): publication decisions are
        // bound to the registered emitting source and this scan's
        // permitted category scope — see PublicationGate.
        val gateContext = PublicationContext(
            sessionId = session.sessionId,
            emittingSourceId = sourceId,
            registeredSourceIds = registry.descriptors().map { it.sourceId }.toSet(),
            permittedCategories = permittedCategories,
            copyRestorationAvailable = copyRestorationAvailable,
        )

        PerformanceMetrics.sourceStarted()
        val sourceStartedNs = System.nanoTime()
        return try {
            val outcome = coroutineScope {
                val flushTicker = launch {
                    while (isActive) {
                        delay(BATCH_TIME_FLUSH_MS)
                        flushBatch()
                    }
                }
                try {
                    source.scan(context) { rawCandidate ->
                controller.checkActive()
                reconciler.recordRawDiscovery()
                val validation = validateCurrent(rawCandidate, session.sessionId)
                val validated = if (validation.status == rawCandidate.validationStatus &&
                    validation.failureReason == rawCandidate.failureReason
                ) {
                    rawCandidate
                } else {
                    rawCandidate.copy(
                        validationStatus = validation.status,
                        failureReason = validation.failureReason,
                    )
                }
                val classificationStartedNs = System.nanoTime()
                val classified = classifier.classify(
                    validated,
                    classificationContextProvider(),
                )
                PerformanceMetrics.increment("candidate_classification_runs")
                PerformanceMetrics.recordDurationMs(
                    "candidate_classification_ms",
                    System.nanoTime() - classificationStartedNs,
                )
                // Phase 6 centralized publication gate: no source claim
                // reaches the candidate store or customer-facing batches
                // unless it passes common anti-fake coherence rules.
                // Rejections are counted precisely (never double-counted
                // against the sources' own pre-emission lane counters).
                val gateStartedNs = System.nanoTime()
                val verdict = PublicationGate.evaluate(classified, gateContext)
                PerformanceMetrics.increment("publication_gate_runs")
                PerformanceMetrics.recordDurationMs(
                    "publication_gate_ms", System.nanoTime() - gateStartedNs,
                )
                when (verdict) {
                    is PublicationVerdict.Accepted -> {
                        // Phase 7: gate acceptance authorizes the claim;
                        // the reconciler owns identity — proven physical
                        // repeats are suppressed here (never batched,
                        // never counted as emitted), stronger-evidence
                        // rediscoveries update the retained row in place.
                        val reconciliationStartedNs = System.nanoTime()
                        val reconciliation = reconciler.reconcile(verdict.candidate)
                        PerformanceMetrics.increment("candidate_reconciliation_runs")
                        PerformanceMetrics.recordDurationMs(
                            "candidate_reconciliation_ms",
                            System.nanoTime() - reconciliationStartedNs,
                        )
                        val toDeliver = when (val outcome = reconciliation) {
                            is ReconciliationOutcome.Inserted -> outcome.candidate
                            is ReconciliationOutcome.Updated -> outcome.candidate
                            ReconciliationOutcome.SuppressedDuplicate -> null
                        }
                        if (toDeliver != null) {
                            PerformanceMetrics.firstCandidate()
                            emitted.incrementAndGet()
                            val shouldFlush = synchronized(batchLock) {
                                pendingBatch += toDeliver
                                pendingBatch.size >= batchSize
                            }
                            if (shouldFlush) flushBatch()
                        }
                    }
                    is PublicationVerdict.Rejected -> {
                        gateRejections.incrementAndGet()
                        when (verdict.reason) {
                            PublicationRejection.INSUFFICIENT_PROVENANCE -> {
                                insufficientProvenanceRejections.incrementAndGet()
                                // Category isolation (§14): an
                                // insufficient-provenance refusal caused
                                // by category outside scan scope is
                                // accounted separately and precisely.
                                if (classified.category !in permittedCategories) {
                                    reconciler.recordCategoryConflict()
                                }
                            }
                            PublicationRejection.STALE_CANDIDATE ->
                                staleCandidateRejections.incrementAndGet()
                            else -> Unit
                        }
                    }
                }
                    }
                } finally {
                    flushTicker.cancelAndJoin()
                }
            }
            flushBatch()
            PerformanceMetrics.recordDurationMs(
                "source:" + sourceId + "_ms", System.nanoTime() - sourceStartedNs,
            )
            PerformanceMetrics.sourceFinished()
            outcome.copy(
                sessionId = session.sessionId,
                candidatesEmitted = emitted.get(),
                publicationGateRejections = gateRejections.get(),
                insufficientProvenanceRejections =
                    insufficientProvenanceRejections.get(),
                staleCandidateRejections = staleCandidateRejections.get(),
            )
        } catch (e: CancellationException) {
            PerformanceMetrics.sourceFinished()
            PerformanceMetrics.increment("source_cancelled")
            flushBatchQuietly(pendingBatch, batchLock, session, droppedBatches)
            SourceOutcome(
                sessionId = session.sessionId,
                sourceId = sourceId,
                status = SourceScanStatus.CANCELLED,
                candidatesEmitted = emitted.get(),
                failureReason = FailureReason.USER_CANCELLED,
            )
        } catch (e: Throwable) {
            PerformanceMetrics.recordDurationMs(
                "source:" + sourceId + "_ms", System.nanoTime() - sourceStartedNs,
            )
            PerformanceMetrics.sourceFinished()
            PerformanceMetrics.increment("source_failed")
            flushBatchQuietly(pendingBatch, batchLock, session, droppedBatches)
            SourceOutcome(
                sessionId = session.sessionId,
                sourceId = sourceId,
                status = SourceScanStatus.FAILED,
                candidatesEmitted = emitted.get(),
                failureReason = FailureReason.SOURCE_FAILED,
                // Class name only: exception messages may contain paths/metadata.
                detailCode = e.javaClass.simpleName,
            )
        }
    }

    private fun skippedOutcome(
        sessionId: String,
        sourceId: String,
        detailCode: String,
    ): SourceOutcome = SourceOutcome(
        sessionId = sessionId,
        sourceId = sourceId,
        status = SourceScanStatus.SKIPPED_NOT_AUTHORISED,
        failureReason = FailureReason.PERMISSION_DENIED,
        detailCode = detailCode,
    )

    private suspend fun flushBatchQuietly(
        pendingBatch: MutableList<RecoveryCandidate>,
        batchLock: Any,
        session: ScanSession,
        droppedBatches: AtomicLong,
    ) {
        try {
            val batch = synchronized(batchLock) {
                val copy = pendingBatch.toList()
                pendingBatch.clear()
                copy
            }
            if (batch.isNotEmpty()) {
                // NonCancellable: cleanup notification must not be aborted
                // just because the coroutine itself was cancelled.
                val delivered = withContext(NonCancellable) {
                    deliver(CandidateBatchEvent(session.sessionId, batch))
                }
                if (!delivered) droppedBatches.incrementAndGet()
            }
        } catch (e: CancellationException) {
            // Cancellation during cleanup: store already holds the candidates;
            // a lost notification is counted, never hidden, by the caller path.
        }
    }

    private suspend fun deliverSourceFinished(sessionId: String, outcome: SourceOutcome) {
        deliver(SourceFinishedEvent(sessionId, outcome))
    }

    private suspend fun deliver(event: RecoveryEvent): Boolean {
        val startedNs = System.nanoTime()
        val eventKind = when (event) {
            is ScanProgressEvent -> "progress"
            is CandidateBatchEvent -> "candidate_batch"
            is SourceFinishedEvent -> "source_finished"
            is ScanTerminatedEvent -> "terminal"
        }
        val listener = eventListener
        val delivered = try {
            if (listener == null) {
                false
            } else {
                when (event) {
                    is ScanProgressEvent -> listener.onProgress(event)
                    is CandidateBatchEvent -> listener.onCandidateBatch(event)
                    is SourceFinishedEvent -> listener.onSourceFinished(event)
                    is ScanTerminatedEvent -> listener.onTerminated(event)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A broken listener must never break the scan; count as dropped.
            false
        } finally {
            PerformanceMetrics.increment("event_delivery_${eventKind}_runs")
            PerformanceMetrics.recordDurationMs(
                "event_delivery_${eventKind}_ms", System.nanoTime() - startedNs,
            )
        }
        if (!delivered) PerformanceMetrics.increment("event_delivery_dropped")
        return delivered
    }

    private suspend fun finishSession(
        session: ScanSession,
        state: ScanTerminalState,
        failureReason: FailureReason,
        detailCode: String?,
        startedNanos: Long,
        droppedProgress: Long,
        droppedBatches: Long,
        outcomes: ConcurrentHashMap<String, SourceOutcome>,
    ) {
        val orderedOutcomes = outcomes.values.sortedBy { it.sourceId }
        PerformanceMetrics.scanFinished(startedNanos)
        val elapsedMs = (System.nanoTime() - startedNanos) / 1_000_000L
        val diagnostics = RecoveryDiagnostics(
            sessionId = session.sessionId,
            state = state,
            startedAtEpochMs = session.startedAtEpochMs,
            finishedAtEpochMs = session.startedAtEpochMs + elapsedMs,
            elapsedMs = elapsedMs,
            totalCandidates = candidateStore.count(session.sessionId),
            progressEventsDropped = droppedProgress,
            candidateBatchesDropped = droppedBatches,
            sources = orderedOutcomes,
            failureReason = failureReason,
            detailCode = detailCode,
            recordsInspected = orderedOutcomes.sumOf { it.recordsInspected },
            verifiedDeletedCandidates = orderedOutcomes.sumOf { it.verifiedDeletedCandidates },
            rejectedOrdinaryPhotos = orderedOutcomes.sumOf { it.rejectedOrdinaryPhotos },
            identicalContentExtraCopies =
                orderedOutcomes.sumOf { it.identicalContentExtraCopies },
            invalidOrInaccessibleCount = orderedOutcomes.sumOf { it.invalidOrInaccessibleCount },
            survivingCopiesValidated =
                orderedOutcomes.sumOf { it.survivingCopiesValidated },
            thumbnailArtifactsValidated =
                orderedOutcomes.sumOf { it.thumbnailArtifactsValidated },
            hiddenArtifactsValidated =
                orderedOutcomes.sumOf { it.hiddenArtifactsValidated },
            identityDuplicatesSuppressed =
                orderedOutcomes.sumOf { it.identityDuplicatesSuppressed },
            activeMediaExcluded =
                orderedOutcomes.sumOf { it.activeMediaExcluded },
            filteredIrrelevantCount =
                orderedOutcomes.sumOf { it.filteredIrrelevantCount },
            locationsInaccessible =
                orderedOutcomes.sumOf { it.locationsInaccessible },
            directoriesInspected =
                orderedOutcomes.sumOf { it.directoriesInspected },
            containersDiscovered =
                orderedOutcomes.sumOf { it.containersDiscovered },
            containersInspected =
                orderedOutcomes.sumOf { it.containersInspected },
            bytesScanned = orderedOutcomes.sumOf { it.bytesScanned },
            signatureMatches = orderedOutcomes.sumOf { it.signatureMatches },
            structurallyValidSegments =
                orderedOutcomes.sumOf { it.structurallyValidSegments },
            invalidSegments = orderedOutcomes.sumOf { it.invalidSegments },
            truncatedSegments = orderedOutcomes.sumOf { it.truncatedSegments },
            embeddedImagesValidated =
                orderedOutcomes.sumOf { it.embeddedImagesValidated },
            embeddedThumbnailsValidated =
                orderedOutcomes.sumOf { it.embeddedThumbnailsValidated },
            activeComparisonBudgetExhausted =
                orderedOutcomes.sumOf { it.activeComparisonBudgetExhausted },
            budgetLimitEvents = orderedOutcomes.sumOf { it.budgetLimitEvents },
            messagingArtifactsValidated =
                orderedOutcomes.sumOf { it.messagingArtifactsValidated },
            backupArtifactsValidated =
                orderedOutcomes.sumOf { it.backupArtifactsValidated },
            removableVolumeFilesInspected =
                orderedOutcomes.sumOf { it.removableVolumeFilesInspected },
            // Authoritative retained count (Phase 7): the store is the
            // truth — source-emitted sums include evidence updates and
            // would drift from the retained rows.
            publishedCandidates = candidateStore.count(session.sessionId),
            uniquePublishedCandidates = candidateStore.count(session.sessionId),
            rawDiscoveries = reconciler.snapshot().rawDiscoveries,
            validatedDiscoveries = reconciler.snapshot().validatedDiscoveries,
            repeatedPhysicalDiscoveriesSuppressed =
                reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed,
            exactContentGroupCount =
                aggregatesFor(session.sessionId).groupCount,
            identicalContentRetainedCopies =
                aggregatesFor(session.sessionId).retainedCopies,
            categoryConflictsRejected =
                reconciler.snapshot().categoryConflictsRejected,
            sourceDomainConflicts = reconciler.snapshot().sourceDomainConflicts,
            unresolvedIdentityRelationships =
                reconciler.snapshot().unresolvedIdentityRelationships,
            candidateUpdates = reconciler.snapshot().candidateUpdates,
            categoryCounts = aggregatesFor(session.sessionId).categoryCounts,
            deferredHashCount = aggregatesFor(session.sessionId).deferredHashCount,
            verifiedHashCount = aggregatesFor(session.sessionId).verifiedHashCount,
            restorationVerifiedCount = restoreCounters?.snapshot()?.verifiedCount ?: 0,
            restorationFailedCount = restoreCounters?.snapshot()?.failedCount ?: 0,
            restoreOutcomeCounts = restoreCounters?.outcomeCounts()
                ?: emptyMap(),
            // Phase 5A document/archive accounting (encrypted structures
            // identified honestly; unsupported-format rejections).
            encryptedFileCount = orderedOutcomes.sumOf { it.encryptedFileCount },
            unsupportedFormatCount =
                orderedOutcomes.sumOf { it.unsupportedFormatCount },
            // Phase 6 gate accounting aggregated from source outcomes.
            publicationGateRejections =
                orderedOutcomes.sumOf { it.publicationGateRejections },
            insufficientProvenanceRejections =
                orderedOutcomes.sumOf { it.insufficientProvenanceRejections },
            staleCandidateRejections =
                orderedOutcomes.sumOf { it.staleCandidateRejections },
            performanceCounts = run {
                PerformanceMetrics.recordMaximum(
                    "heavy_operations_high_water",
                    app.photorecovery.photo_recovery.engine.RecoveryResourceBudget.highWaterMark.toLong(),
                )
                PerformanceMetrics.snapshot()
            },
        )
        diagnosticsBySession[session.sessionId] = diagnostics
        // Exactly-one terminal transition; stale duplicate finishes are no-ops.
        sessionManager.markTerminal(session.sessionId, state)
        // Cancellation-safe emission: finishSession runs from runScan's
        // finally, possibly inside an already-cancelled coroutine. Without
        // NonCancellable a suspending listener could abort before delivery.
        // Diagnostics above are already recorded either way; the Dart side
        // reconciles against them as a backstop if delivery still fails.
        withContext(NonCancellable) {
            deliver(
                ScanTerminatedEvent(
                    sessionId = session.sessionId,
                    state = state,
                    totalCandidates = diagnostics.totalCandidates,
                    sources = orderedOutcomes,
                    failureReason = failureReason,
                    detailCode = detailCode,
                    recordsInspected = diagnostics.recordsInspected,
                    verifiedDeletedCandidates = diagnostics.verifiedDeletedCandidates,
                    rejectedOrdinaryPhotos = diagnostics.rejectedOrdinaryPhotos,
                    identicalContentExtraCopies =
                        diagnostics.identicalContentExtraCopies,
                    invalidOrInaccessibleCount = diagnostics.invalidOrInaccessibleCount,
                    publishedCandidates = diagnostics.publishedCandidates,
                    restorationVerifiedCount = diagnostics.restorationVerifiedCount,
                    restorationFailedCount = diagnostics.restorationFailedCount,
                    categoryCounts = diagnostics.categoryCounts,
                    survivingCopiesValidated = diagnostics.survivingCopiesValidated,
                    thumbnailArtifactsValidated = diagnostics.thumbnailArtifactsValidated,
                    hiddenArtifactsValidated = diagnostics.hiddenArtifactsValidated,
                    identityDuplicatesSuppressed = diagnostics.identityDuplicatesSuppressed,
                    activeMediaExcluded = diagnostics.activeMediaExcluded,
                    filteredIrrelevantCount = diagnostics.filteredIrrelevantCount,
                    locationsInaccessible = diagnostics.locationsInaccessible,
                    directoriesInspected = diagnostics.directoriesInspected,
                    containersDiscovered = diagnostics.containersDiscovered,
                    containersInspected = diagnostics.containersInspected,
                    bytesScanned = diagnostics.bytesScanned,
                    signatureMatches = diagnostics.signatureMatches,
                    structurallyValidSegments =
                        diagnostics.structurallyValidSegments,
                    invalidSegments = diagnostics.invalidSegments,
                    truncatedSegments = diagnostics.truncatedSegments,
                    embeddedImagesValidated =
                        diagnostics.embeddedImagesValidated,
                    embeddedThumbnailsValidated =
                        diagnostics.embeddedThumbnailsValidated,
                    activeComparisonBudgetExhausted =
                        diagnostics.activeComparisonBudgetExhausted,
                    budgetLimitEvents = diagnostics.budgetLimitEvents,
                    messagingArtifactsValidated =
                        diagnostics.messagingArtifactsValidated,
                    backupArtifactsValidated = diagnostics.backupArtifactsValidated,
                    removableVolumeFilesInspected =
                        diagnostics.removableVolumeFilesInspected,
                    deferredHashCount = diagnostics.deferredHashCount,
                    verifiedHashCount = diagnostics.verifiedHashCount,
                    encryptedFileCount = diagnostics.encryptedFileCount,
                    unsupportedFormatCount = diagnostics.unsupportedFormatCount,
                    publicationGateRejections = diagnostics.publicationGateRejections,
                    insufficientProvenanceRejections =
                        diagnostics.insufficientProvenanceRejections,
                    staleCandidateRejections = diagnostics.staleCandidateRejections,
                    rawDiscoveries = diagnostics.rawDiscoveries,
                    validatedDiscoveries = diagnostics.validatedDiscoveries,
                    uniquePublishedCandidates =
                        diagnostics.uniquePublishedCandidates,
                    repeatedPhysicalDiscoveriesSuppressed =
                        diagnostics.repeatedPhysicalDiscoveriesSuppressed,
                    exactContentGroupCount = diagnostics.exactContentGroupCount,
                    identicalContentRetainedCopies =
                        diagnostics.identicalContentRetainedCopies,
                    categoryConflictsRejected =
                        diagnostics.categoryConflictsRejected,
                    sourceDomainConflicts = diagnostics.sourceDomainConflicts,
                    unresolvedIdentityRelationships =
                        diagnostics.unresolvedIdentityRelationships,
                    candidateUpdates = diagnostics.candidateUpdates,
                    performanceCounts = diagnostics.performanceCounts,
                ),
            )
        }
    }

    companion object {
        private const val BATCH_TIME_FLUSH_MS = 100L

        const val DEFAULT_CONCURRENCY = 3
        const val DETAIL_NO_SOURCES_REGISTERED = "no_sources_registered"
        const val DETAIL_NO_SOURCES_AUTHORISED = "no_sources_authorised"
        const val DETAIL_ALL_SOURCES_FAILED = "all_sources_failed"
        const val DETAIL_SCAN_SCOPE_UNSUPPORTED = "scan_scope_unsupported"
    }
}
