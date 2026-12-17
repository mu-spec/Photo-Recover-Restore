package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.capability.StorageCapabilityResolver
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CandidateBatchEvent
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.ScanScope
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanRequest
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.SourceCapability
import app.photorecovery.photo_recovery.engine.model.SourceFinishedEvent
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.sources.RecoverySource
import app.photorecovery.photo_recovery.engine.sources.RecoverySourceRegistry
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import app.photorecovery.photo_recovery.engine.sources.SourceScanContext
import app.photorecovery.photo_recovery.engine.sources.SourceSchedulingPriority
import app.photorecovery.photo_recovery.engine.validation.CandidateValidator
import app.photorecovery.photo_recovery.engine.validation.ClassificationContext
import app.photorecovery.photo_recovery.engine.validation.InvariantCandidateValidator
import app.photorecovery.photo_recovery.engine.validation.ValidationContext
import app.photorecovery.photo_recovery.engine.validation.ValidationOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecoveryCoordinator] behaviour: single-flight, exception isolation,
 * capability gating, cancellation, exactly-one terminal state, and the
 * honest FAILED outcomes for empty/unauthorised registries.
 *
 * A [StandardTestDispatcher] sharing the test scheduler makes execution
 * deterministic without real time or Android framework types.
 */
class RecoveryCoordinatorTest {

    // -- fakes ------------------------------------------------------------------

    private class FixedResolver(
        private val snapshot: CapabilitySnapshot,
    ) : StorageCapabilityResolver {
        override fun snapshot(): CapabilitySnapshot = snapshot
    }

    private class RecordingListener : ScanEventListener {
        val progress = mutableListOf<ScanProgressEvent>()
        val batches = mutableListOf<CandidateBatchEvent>()
        val finished = mutableListOf<SourceFinishedEvent>()
        val terminated = mutableListOf<ScanTerminatedEvent>()

        override suspend fun onProgress(event: ScanProgressEvent): Boolean {
            progress += event
            return true
        }

        override suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean {
            batches += event
            return true
        }

        override suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean {
            finished += event
            return true
        }

        override suspend fun onTerminated(event: ScanTerminatedEvent): Boolean {
            terminated += event
            return true
        }
    }

    private class ThrowingTerminatedListener : ScanEventListener {
        override suspend fun onProgress(event: ScanProgressEvent): Boolean = true
        override suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean = true
        override suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean = true
        override suspend fun onTerminated(event: ScanTerminatedEvent): Boolean =
            throw RuntimeException("listener boom")
    }

    private class EmittingSource(
        sourceId: String,
        private val templates: List<RecoveryCandidate>,
        category: FileCategory = FileCategory.PHOTO,
        private val completionDelayMs: Long = 0L,
    ) : RecoverySource {
        override val descriptor: SourceDescriptor = SourceDescriptor(
            sourceId = sourceId,
            plane = AccessPlane.MEDIA_STORE,
            category = category,
        )

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome {
            for (template in templates) {
                context.checkActive()
                emit(
                    template.copy(
                        sessionId = context.sessionId,
                        sourceId = descriptor.sourceId,
                    ),
                )
            }
            if (completionDelayMs > 0L) delay(completionDelayMs)
            context.emitProgress(
                itemsScanned = templates.size,
                candidatesFound = templates.size,
            )
            return SourceOutcome(
                sessionId = context.sessionId,
                sourceId = descriptor.sourceId,
                status = SourceScanStatus.COMPLETED,
                candidatesEmitted = templates.size,
            )
        }
    }

    private class ThrowingSource(sourceId: String) : RecoverySource {
        override val descriptor: SourceDescriptor =
            SourceDescriptor(sourceId = sourceId, plane = AccessPlane.MEDIA_STORE)

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome = throw RuntimeException("source boom")
    }

    /** Source reporting Phase 3 walk counters (contract v4). */
    private class WalkCountingSource(
        sourceId: String,
        private val templates: List<RecoveryCandidate>,
    ) : RecoverySource {
        override val descriptor: SourceDescriptor =
            SourceDescriptor(sourceId = sourceId, plane = AccessPlane.LEGACY_FILE_SYSTEM)

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome {
            for (template in templates) {
                context.checkActive()
                emit(
                    template.copy(
                        sessionId = context.sessionId,
                        sourceId = descriptor.sourceId,
                    ),
                )
            }
            return SourceOutcome(
                sessionId = context.sessionId,
                sourceId = descriptor.sourceId,
                status = SourceScanStatus.COMPLETED,
                candidatesEmitted = templates.size,
                recordsInspected = 57,
                survivingCopiesValidated = templates.size,
                thumbnailArtifactsValidated = 3,
                hiddenArtifactsValidated = 2,
                identityDuplicatesSuppressed = 1,
                activeMediaExcluded = 40,
                filteredIrrelevantCount = 5,
                locationsInaccessible = 2,
                directoriesInspected = 42,
            )
        }
    }

    /** Source reporting Phase 4 carving counters (contract v5). */
    private class CarvingCountingSource(
        sourceId: String,
        private val templates: List<RecoveryCandidate>,
    ) : RecoverySource {
        override val descriptor: SourceDescriptor = SourceDescriptor(
            sourceId = sourceId,
            plane = AccessPlane.MEDIA_STORE,
        )

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome {
            for (template in templates) {
                context.checkActive()
                emit(
                    template.copy(
                        sessionId = context.sessionId,
                        sourceId = descriptor.sourceId,
                    ),
                )
            }
            return SourceOutcome(
                sessionId = context.sessionId,
                sourceId = descriptor.sourceId,
                status = SourceScanStatus.COMPLETED,
                candidatesEmitted = templates.size,
                recordsInspected = 12,
                containersDiscovered = 9,
                containersInspected = 8,
                bytesScanned = 123456,
                signatureMatches = 40,
                structurallyValidSegments = 12,
                invalidSegments = 20,
                truncatedSegments = 8,
                embeddedImagesValidated = 10,
                embeddedThumbnailsValidated = 2,
                activeComparisonBudgetExhausted = 3,
                budgetLimitEvents = 1,
            )
        }
    }

    /** Phase 9 (§6): records scan-start order to prove tier scheduling. */
    private class PriorityRecordingSource(
        sourceId: String,
        priority: SourceSchedulingPriority,
        private val started: MutableList<String>,
    ) : RecoverySource {
        override val descriptor: SourceDescriptor = SourceDescriptor(
            sourceId = sourceId,
            plane = AccessPlane.MEDIA_STORE,
            priority = priority,
        )

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome {
            started += descriptor.sourceId
            return SourceOutcome(
                sessionId = context.sessionId,
                sourceId = descriptor.sourceId,
                status = SourceScanStatus.COMPLETED,
            )
        }
    }

    /** Phase 9 (§13): delegation validator counting real computations. */
    private class CountingValidator : CandidateValidator {
        var calls = 0
        private val delegate = InvariantCandidateValidator()

        override fun validate(
            candidate: RecoveryCandidate,
            context: ValidationContext,
        ): ValidationOutcome {
            calls++
            return delegate.validate(candidate, context)
        }
    }

    private class HangingSource(sourceId: String) : RecoverySource {
        override val descriptor: SourceDescriptor =
            SourceDescriptor(sourceId = sourceId, plane = AccessPlane.MEDIA_STORE)

        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome {
            while (true) {
                context.checkActive()
                delay(10)
            }
        }
    }

    // -- harness ------------------------------------------------------------------

    private class Harness(
        scheduler: TestCoroutineScheduler,
        snapshot: CapabilitySnapshot,
        classificationContextProvider: () -> ClassificationContext =
            { ClassificationContext() },
        onScanStarting: () -> Unit = {},
        validator: CandidateValidator = InvariantCandidateValidator(),
    ) {
        val registry = RecoverySourceRegistry()
        val store = CandidateStore()
        val listener = RecordingListener()

        private var sessionCounter = 0
        val sessions = ScanSessionManager(
            idGenerator = { "session-${++sessionCounter}" },
            clockMs = { 1000L },
        )

        val coordinator: RecoveryCoordinator = RecoveryCoordinator(
            registry = registry,
            sessionManager = sessions,
            candidateStore = store,
            capabilityResolver = FixedResolver(snapshot),
            validator = validator,
            scope = CoroutineScope(StandardTestDispatcher(scheduler) + SupervisorJob()),
            classificationContextProvider = classificationContextProvider,
            onScanStarting = onScanStarting,
        ).apply { eventListener = listener }
    }

    private fun availableSnapshot(vararg sourceIds: String): CapabilitySnapshot =
        TestFixtures.snapshot(
            sources = sourceIds.map { id ->
                SourceCapability(
                    sourceId = id,
                    status = CapabilityStatus.AVAILABLE,
                    plane = AccessPlane.MEDIA_STORE,
                )
            },
        )

    private fun templates(count: Int): List<RecoveryCandidate> =
        (1..count).map { i ->
            TestFixtures.candidate(
                candidateId = "cand-$i",
                discoveredAtEpochMs = i * 1000L,
                // Phase 7: distinct items carry distinct row locators —
                // the reconciler suppresses proven repeats of one row.
                locatorUri = "content://media/external/images/media/$i",
            )
        }

    private fun assertStarted(result: StartScanResult): String {
        assertTrue("expected Started, was $result", result is StartScanResult.Started)
        return (result as StartScanResult.Started).sessionId
    }

    // -- tests --------------------------------------------------------------------

    @Test
    fun emptyRegistryReportsFailedNotFabricatedSuccess() = runTest {
        val harness = Harness(testScheduler, availableSnapshot())
        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        assertEquals(1, harness.listener.terminated.size)
        val terminal = harness.listener.terminated.single()
        assertEquals(sessionId, terminal.sessionId)
        assertEquals(ScanTerminalState.FAILED, terminal.state)
        assertEquals(FailureReason.SOURCE_FAILED, terminal.failureReason)
        assertEquals(
            RecoveryCoordinator.DETAIL_NO_SOURCES_REGISTERED,
            terminal.detailCode,
        )
        assertEquals(0, terminal.totalCandidates)
        assertEquals(
            ScanTerminalState.FAILED,
            harness.coordinator.diagnostics(sessionId)?.state,
        )
    }

    @Test
    fun registeredButUnauthorisedSourcesFailHonestly() = runTest {
        val snapshot = TestFixtures.snapshot(
            sources = listOf(
                SourceCapability(
                    sourceId = "src-a",
                    status = CapabilityStatus.DENIED,
                    plane = AccessPlane.MEDIA_STORE,
                    reasonCode = "photo_access_denied",
                ),
            ),
        )
        val harness = Harness(testScheduler, snapshot)
        harness.registry.register(EmittingSource("src-a", templates(1)))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(sessionId, terminal.sessionId)
        assertEquals(ScanTerminalState.FAILED, terminal.state)
        assertEquals(
            RecoveryCoordinator.DETAIL_NO_SOURCES_AUTHORISED,
            terminal.detailCode,
        )
        assertEquals(0, harness.store.count(sessionId))
    }

    @Test
    fun duplicateStartRejectedWhileScanRunning() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a"))
        harness.registry.register(HangingSource("src-a"))

        val first = harness.coordinator.start(ScanRequest())
        val firstId = assertStarted(first)
        val second = harness.coordinator.start(ScanRequest())
        assertTrue(second is StartScanResult.AlreadyRunning)
        assertEquals(
            firstId,
            (second as StartScanResult.AlreadyRunning).activeSessionId,
        )

        assertTrue(harness.coordinator.cancel(firstId))
        testScheduler.advanceUntilIdle()
        assertEquals(1, harness.listener.terminated.size)
    }

    @Test
    fun sourceFailureIsIsolatedAndScanIsPartial() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a", "src-b"))
        harness.registry.register(EmittingSource("src-a", templates(2)))
        harness.registry.register(ThrowingSource("src-b"))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.PARTIAL, terminal.state)
        assertEquals(2, terminal.totalCandidates)
        val outcomesById = terminal.sources.associateBy { it.sourceId }
        assertEquals(
            SourceScanStatus.COMPLETED,
            outcomesById["src-a"]?.status,
        )
        assertEquals(2, outcomesById["src-a"]?.candidatesEmitted)
        assertEquals(SourceScanStatus.FAILED, outcomesById["src-b"]?.status)
        assertEquals(
            FailureReason.SOURCE_FAILED,
            outcomesById["src-b"]?.failureReason,
        )
        assertEquals(2, harness.store.count(sessionId))
    }

    @Test
    fun allSourcesFailingFailsTheScan() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a", "src-b"))
        harness.registry.register(ThrowingSource("src-a"))
        harness.registry.register(ThrowingSource("src-b"))

        assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.FAILED, terminal.state)
        assertEquals(
            RecoveryCoordinator.DETAIL_ALL_SOURCES_FAILED,
            terminal.detailCode,
        )
    }

    @Test
    fun cancellationTerminatesExactlyOnceAsCancelled() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a"))
        harness.registry.register(HangingSource("src-a"))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.runCurrent()
        assertTrue(harness.listener.terminated.isEmpty())

        assertTrue(harness.coordinator.cancel(sessionId))
        testScheduler.advanceUntilIdle()

        assertEquals(
            "exactly one terminal event",
            1,
            harness.listener.terminated.size,
        )
        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.CANCELLED, terminal.state)
        assertEquals(FailureReason.USER_CANCELLED, terminal.failureReason)
        assertEquals(
            ScanTerminalState.CANCELLED,
            harness.coordinator.diagnostics(sessionId)?.state,
        )
        // Cancelling a finished/unknown session is a typed no-op.
        assertEquals(false, harness.coordinator.cancel(sessionId))
        assertEquals(false, harness.coordinator.cancel("no-such-session"))
    }

    @Test
    fun successfulScanCompletesAndPublishesCandidates() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a"))
        harness.registry.register(EmittingSource("src-a", templates(3)))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(3, terminal.totalCandidates)
        val batched = harness.listener.batches.flatMap { it.candidates }
        assertEquals(3, batched.size)
        assertEquals(setOf("cand-1", "cand-2", "cand-3"), batched.map { it.candidateId }.toSet())
        assertEquals(3, harness.store.count(sessionId))
        assertEquals(
            SourceScanStatus.COMPLETED,
            harness.listener.finished.single().outcome.status,
        )
    }

    @Test
    fun requestedSourceSubsetLimitsExecution() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a", "src-b"))
        harness.registry.register(EmittingSource("src-a", templates(1)))
        harness.registry.register(EmittingSource("src-b", templates(1)))

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(sourceIds = setOf("src-b"))),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(1, terminal.totalCandidates)
        assertEquals(listOf("src-b"), terminal.sources.map { it.sourceId })
        assertEquals(1, harness.store.count(sessionId))
    }

    @Test
    fun terminalListenerFailureStillRecordsDiagnostics() = runTest {
        // Even if event delivery throws, the terminal transition and
        // diagnostics must be recorded (emission is cancellation-safe and
        // failure-isolated) so Dart-side reconciliation can recover.
        val harness = Harness(testScheduler, availableSnapshot())
        harness.coordinator.eventListener = ThrowingTerminatedListener()

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        assertEquals(
            ScanTerminalState.FAILED,
            harness.coordinator.diagnostics(sessionId)?.state,
        )
        assertEquals(
            "no_sources_registered",
            harness.coordinator.diagnostics(sessionId)?.detailCode,
        )
        assertTrue(harness.sessions.isTerminal(sessionId))
    }

    @Test
    fun diagnosticsReportRunningWhileScanIsActive() = runTest {
        // Regression: getDiagnostics during a genuinely active scan must
        // return a RUNNING snapshot — never null/session_not_found merely
        // because terminal diagnostics have not been created yet. (The
        // Dart reconciliation must never misclassify a running scan.)
        val harness = Harness(testScheduler, availableSnapshot("src-a"))
        harness.registry.register(HangingSource("src-a"))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.runCurrent()

        val running = harness.coordinator.diagnostics(sessionId)
        assertNotNull(running)
        assertEquals(ScanTerminalState.RUNNING, running?.state)
        assertEquals(sessionId, running?.sessionId)

        assertTrue(harness.coordinator.cancel(sessionId))
        testScheduler.advanceUntilIdle()
        assertEquals(
            ScanTerminalState.CANCELLED,
            harness.coordinator.diagnostics(sessionId)?.state,
        )
    }

    @Test
    fun diagnosticsForUnknownSessionIsNull() {
        // Genuinely unknown/expired sessions still resolve to null, which
        // the bridge maps to the typed session_not_found error.
        val harness = Harness(
            kotlinx.coroutines.test.TestCoroutineScheduler(),
            availableSnapshot(),
        )
        assertNull(harness.coordinator.diagnostics("no-such-session"))
        assertNull(harness.coordinator.diagnostics(""))
    }
    // -- Phase 3A scan scopes + category counts -----------------------------------

    @Test
    fun unsupportedScopeFailsHonestlyWithoutScanning() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a"))
        harness.registry.register(EmittingSource("src-a", templates(2)))

        val sessionId = assertStarted(
            harness.coordinator.start(
                ScanRequest(scope = ScanScope.VIDEO),
            ),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.FAILED, terminal.state)
        assertEquals(
            RecoveryCoordinator.DETAIL_SCAN_SCOPE_UNSUPPORTED,
            terminal.detailCode,
        )
        assertEquals(0, harness.store.count(sessionId))
        assertEquals(0, harness.listener.finished.size)
    }

    @Test
    fun photoScopeRunsOnlyPhotoSources() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-a", "src-v"))
        harness.registry.register(EmittingSource("src-a", templates(1)))
        harness.registry.register(
            EmittingSource("src-v", templates(1), FileCategory.VIDEO),
        )

        val sessionId = assertStarted(
            harness.coordinator.start(
                ScanRequest(scope = ScanScope.PHOTO),
            ),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(1, harness.store.count(sessionId))
        assertEquals(listOf("src-a"), terminal.sources.map { it.sourceId })
    }

    @Test
    fun categoryCountsCountDistinctIdenticalItemsIndividually() = runTest {
        // E1 is source-bound: use the registered MediaStore trash source,
        // not a generic source that cannot attest deletion evidence.
        val trashSourceId = "mediastore_trash"
        val harness = Harness(testScheduler, availableSnapshot(trashSourceId))
        val sha = "b".repeat(64)
        harness.registry.register(
            EmittingSource(
                trashSourceId,
                listOf(
                    TestFixtures.candidate(
                        candidateId = "trash-1",
                        locatorUri = "content://media/external/images/media/101",
                        sha256 = sha,
                        evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                        recoveryClass = RecoveryClass.VERIFIED_DELETED,
                    ),
                    TestFixtures.candidate(
                        candidateId = "trash-2",
                        locatorUri = "content://media/external/images/media/102",
                        sha256 = sha,
                        evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                        recoveryClass = RecoveryClass.VERIFIED_DELETED,
                    ),
                ),
            ),
        )

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        // Both distinct trashed items are stored (FR-21) and counted as
        // two published photo items — grouping never consumes one.
        assertEquals(2, harness.store.count(sessionId))
        val terminal = harness.listener.terminated.single()
        assertEquals(1, terminal.categoryCounts.size)
        assertEquals(FileCategory.PHOTO, terminal.categoryCounts[0].category)
        assertEquals(2, terminal.categoryCounts[0].published)
        assertEquals(2, terminal.categoryCounts[0].verifiedDeleted)
        val diagnostics = harness.coordinator.diagnostics(sessionId)
        assertEquals(2, diagnostics?.categoryCounts?.single()?.published)
    }

    // -- Phase 3 walk integration ------------------------------------------------

    @Test
    fun walkCountersAggregateIntoDiagnosticsAndTerminated() = runTest {
        val harness = Harness(
            testScheduler,
            availableSnapshot("hidden_survivor_walk_images"),
        )
        harness.registry.register(
            WalkCountingSource("hidden_survivor_walk_images", templates(1)),
        )

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(1, terminal.survivingCopiesValidated)
        assertEquals(3, terminal.thumbnailArtifactsValidated)
        assertEquals(2, terminal.hiddenArtifactsValidated)
        assertEquals(1, terminal.identityDuplicatesSuppressed)
        assertEquals(40, terminal.activeMediaExcluded)
        assertEquals(5, terminal.filteredIrrelevantCount)
        assertEquals(2, terminal.locationsInaccessible)
        assertEquals(42, terminal.directoriesInspected)
        assertEquals(57, terminal.recordsInspected)

        val diagnostics = harness.coordinator.diagnostics(sessionId)
        assertNotNull(diagnostics)
        assertEquals(42, diagnostics!!.directoriesInspected)
        assertEquals(40, diagnostics.activeMediaExcluded)
    }

    @Test
    fun carvingCountersAggregateIntoDiagnosticsAndTerminated() = runTest {
        val harness = Harness(
            testScheduler,
            availableSnapshot("binary_artifact_carving_images"),
        )
        harness.registry.register(
            CarvingCountingSource("binary_artifact_carving_images", templates(2)),
        )

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(continueIncomplete = true)),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(9, terminal.containersDiscovered)
        assertEquals(8, terminal.containersInspected)
        assertEquals(123456L, terminal.bytesScanned)
        assertEquals(40, terminal.signatureMatches)
        assertEquals(12, terminal.structurallyValidSegments)
        assertEquals(20, terminal.invalidSegments)
        assertEquals(8, terminal.truncatedSegments)
        assertEquals(10, terminal.embeddedImagesValidated)
        assertEquals(2, terminal.embeddedThumbnailsValidated)
        assertEquals(3, terminal.activeComparisonBudgetExhausted)
        assertEquals(1, terminal.budgetLimitEvents)

        val diagnostics = harness.coordinator.diagnostics(sessionId)
        assertNotNull(diagnostics)
        assertEquals(9, diagnostics!!.containersDiscovered)
        assertEquals(123456L, diagnostics.bytesScanned)
        assertEquals(10, diagnostics.embeddedImagesValidated)
        assertEquals(2, diagnostics.embeddedThumbnailsValidated)
        assertEquals(1, diagnostics.budgetLimitEvents)
    }

    @Test
    fun classificationContextBackstopMarksActiveLocatorExisting() = runTest {
        // Phase 3: the coordinator supplies the shared active index to the
        // classifier. An E3 walk candidate whose locator is active gallery
        // media must be demoted to EXISTING_MEDIA by the backstop even if
        // the source missed it.
        val candidate = TestFixtures.candidate(
            candidateId = "walk-1",
            locatorUri = "content://media/external/images/media/99",
        )
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-a"),
            classificationContextProvider = {
                ClassificationContext(
                    activeLocatorUris = setOf(
                        "content://media/external/images/media/99",
                    ),
                )
            },
        )
        harness.registry.register(EmittingSource("src-a", listOf(candidate)))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        // Phase 6: classifier labelling alone no longer publishes. The
        // centralized publication gate refuses EXISTING_MEDIA before
        // the candidate store and counts the refusal precisely on the
        // source outcome.
        assertEquals(0, harness.store.candidates(sessionId).size)
        val terminal = harness.listener.terminated.single()
        assertEquals(1, terminal.sources.single().publicationGateRejections)
    }

    @Test
    fun onScanStartingRunsOncePerScan() = runTest {
        var starts = 0
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-a"),
            onScanStarting = { starts++ },
        )
        harness.registry.register(EmittingSource("src-a", templates(1)))

        assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()
        assertEquals(1, starts)

        assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()
        assertEquals(2, starts)
    }

    @Test
    fun consecutiveScansDoNotLeakCandidates() = runTest {
        // Phase 3 consecutive-scan safety: a second scan starts from an
        // empty store (retainOnly) and re-derives everything.
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-a"),
        )
        harness.registry.register(EmittingSource("src-a", templates(2)))

        val first = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()
        assertEquals(2, harness.store.count(first))

        val second = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()
        assertEquals(2, harness.store.count(second))
        assertEquals(0, harness.store.count(first))
    }

    // -- Phase 4A: media categories + T-34 hash accounting --------------------

    private fun mediaCandidate(
        id: String,
        deferred: Boolean,
    ): RecoveryCandidate = TestFixtures.candidate(
        candidateId = id,
        locatorUri = "content://media/external/video/media/$id",
        category = FileCategory.VIDEO,
        fileFormat = FileFormat.MP4,
        validationStatus = ValidationStatus.VALID,
        sha256 = if (deferred) null else TestFixtures.VALID_SHA256,
        hashVerificationState = if (deferred) {
            HashVerificationState.DEFERRED
        } else {
            HashVerificationState.VERIFIED
        },
    )

    @Test
    fun deferredAndVerifiedHashCountsAggregateIntoDiagnosticsAndTerminal() = runTest {
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-video", "src-video-verified"),
        )
        harness.registry.register(
            EmittingSource(
                "src-video",
                listOf(mediaCandidate("vid-deferred", deferred = true)),
                category = FileCategory.VIDEO,
            ),
        )
        harness.registry.register(
            EmittingSource(
                "src-video-verified",
                listOf(mediaCandidate("vid-verified", deferred = false)),
                category = FileCategory.VIDEO,
            ),
        )

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(scope = ScanScope.VIDEO)),
        )
        testScheduler.advanceUntilIdle()

        assertEquals(2, harness.store.count(sessionId))
        val retainedHashStates = harness.store.candidates(sessionId)
            .associate { it.candidateId to it.hashVerificationState }
        assertEquals(
            mapOf(
                "vid-deferred" to HashVerificationState.DEFERRED,
                "vid-verified" to HashVerificationState.VERIFIED,
            ),
            retainedHashStates,
        )
        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(1, terminal.deferredHashCount)
        assertEquals(1, terminal.verifiedHashCount)
        val diagnostics = harness.coordinator.diagnostics(sessionId)
        assertNotNull(diagnostics)
        assertEquals(1, diagnostics!!.deferredHashCount)
        assertEquals(1, diagnostics.verifiedHashCount)
    }

    @Test
    fun videoScopeRunsOnlyVideoSources() = runTest {
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-photo", "src-video"),
        )
        harness.registry.register(EmittingSource("src-photo", templates(1)))
        harness.registry.register(
            EmittingSource(
                "src-video",
                listOf(mediaCandidate("vid-1", deferred = false)),
                category = FileCategory.VIDEO,
            ),
        )

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(scope = ScanScope.VIDEO)),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.COMPLETED, terminal.state)
        assertEquals(1, harness.store.count(sessionId))
        assertEquals(
            FileCategory.VIDEO,
            harness.store.candidates(sessionId).single().category,
        )
        assertEquals(1, terminal.categoryCounts.size)
        assertEquals(FileCategory.VIDEO, terminal.categoryCounts[0].category)
        assertEquals(1, terminal.categoryCounts[0].published)
    }

    @Test
    fun videoScopeWithoutVideoSourceFailsScanScopeUnsupported() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-photo"))
        harness.registry.register(EmittingSource("src-photo", templates(1)))

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(scope = ScanScope.VIDEO)),
        )
        testScheduler.advanceUntilIdle()

        val terminal = harness.listener.terminated.single()
        assertEquals(ScanTerminalState.FAILED, terminal.state)
        assertEquals("scan_scope_unsupported", terminal.detailCode)
        assertEquals(0, harness.store.count(sessionId))
    }

    // -- Phase 9 scheduling + validation reuse (§6/§13) -----------------------

    @Test
    fun sourcesStartInSchedulingTierOrderAtConcurrencyOne() = runTest {
        val started = mutableListOf<String>()
        val ids = listOf(
            "src-trash", "src-known", "src-cache",
            "src-messaging", "src-walk", "src-carving",
        )
        val harness = Harness(testScheduler, availableSnapshot(*ids.toTypedArray()))
        // Registration order is deliberately REVERSE tier order: launch
        // order must follow scheduling tiers, not registration.
        harness.registry.register(
            PriorityRecordingSource(
                "src-carving", SourceSchedulingPriority.BINARY_CARVING, started,
            ),
        )
        harness.registry.register(
            PriorityRecordingSource(
                "src-walk", SourceSchedulingPriority.BROADER_WALKS, started,
            ),
        )
        harness.registry.register(
            PriorityRecordingSource(
                "src-messaging", SourceSchedulingPriority.MESSAGING_AND_BACKUP, started,
            ),
        )
        harness.registry.register(
            PriorityRecordingSource(
                "src-cache", SourceSchedulingPriority.CACHE_AND_THUMBNAILS, started,
            ),
        )
        harness.registry.register(
            PriorityRecordingSource(
                "src-known", SourceSchedulingPriority.KNOWN_ARTIFACT_LOCATIONS, started,
            ),
        )
        harness.registry.register(
            PriorityRecordingSource(
                "src-trash", SourceSchedulingPriority.MEDIASTORE_TRASH, started,
            ),
        )

        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(maxConcurrency = 1)),
        )
        testScheduler.advanceUntilIdle()

        assertEquals(
            listOf(
                "src-trash", "src-known", "src-cache",
                "src-messaging", "src-walk", "src-carving",
            ),
            started,
        )
        assertEquals(
            ScanTerminalState.COMPLETED,
            harness.coordinator.diagnostics(sessionId)?.state,
        )
    }

    @Test
    fun repeatEmissionOfSameLocatorRevalidatesCurrentEvidence() = runTest {
        val counting = CountingValidator()
        val harness = Harness(
            testScheduler,
            availableSnapshot("src-a"),
            validator = counting,
        )
        val template = templates(1).single()
        harness.registry.register(EmittingSource("src-a", listOf(template, template)))

        val sessionId = assertStarted(harness.coordinator.start(ScanRequest()))
        testScheduler.advanceUntilIdle()

        // Same locator/name/size is not content freshness evidence.
        // Validate current bytes for both emissions, then deterministic
        // reconciliation retains exactly one identity.
        assertEquals(2, counting.calls)
        assertEquals(1, harness.store.count(sessionId))
        assertEquals(
            2L,
            harness.coordinator.diagnostics(sessionId)
                ?.performanceCounts?.get("invariant_validation_runs"),
        )
        assertEquals(
            2L,
            harness.coordinator.diagnostics(sessionId)
                ?.performanceCounts?.get("validation_cache_bypasses"),
        )
    }
    @Test
    fun lowVolumeCandidateFlushesByTimerBeforeSourceCompletion() = runTest {
        val harness = Harness(testScheduler, availableSnapshot("src-slow"))
        harness.registry.register(
            EmittingSource(
                "src-slow",
                templates(1),
                completionDelayMs = 300L,
            ),
        )
        val sessionId = assertStarted(
            harness.coordinator.start(ScanRequest(batchSize = 500, maxConcurrency = 1)),
        )

        testScheduler.runCurrent()
        assertTrue(harness.listener.batches.isEmpty())
        testScheduler.advanceTimeBy(100L)
        testScheduler.runCurrent()

        assertEquals(1, harness.listener.batches.size)
        assertEquals(1, harness.listener.batches.single().candidates.size)
        assertTrue("source should still be running", harness.listener.terminated.isEmpty())

        testScheduler.advanceUntilIdle()
        assertEquals(1, harness.listener.terminated.size)
        assertEquals(sessionId, harness.listener.terminated.single().sessionId)
    }

}
