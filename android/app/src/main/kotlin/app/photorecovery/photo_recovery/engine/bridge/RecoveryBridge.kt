package app.photorecovery.photo_recovery.engine.bridge

import android.content.ClipData
import android.content.Intent
import android.net.Uri

import app.photorecovery.photo_recovery.engine.RecoveryEngine
import app.photorecovery.photo_recovery.engine.capability.PermissionStates
import app.photorecovery.photo_recovery.engine.capability.PhotoAccessDecider
import app.photorecovery.photo_recovery.engine.capability.SafRequestOutcome
import app.photorecovery.photo_recovery.engine.coordinator.ScanEventListener
import app.photorecovery.photo_recovery.engine.coordinator.StartScanResult
import app.photorecovery.photo_recovery.engine.model.CandidateBatchEvent
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.model.SourceFinishedEvent
import app.photorecovery.photo_recovery.engine.restore.RestoreRequest
import io.flutter.plugin.common.BinaryMessenger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Kotlin implementation of the Pigeon [RecoveryHostApi].
 *
 * Synchronous methods only read/compute DTOs or launch work on the engine's
 * IO scope; suspend methods (permission/SAF/restore) await user or store
 * outcomes. No image bytes and no complete collections cross this bridge:
 * candidates are pulled in pages, pushed only as bounded batches.
 */
private fun validOpaqueId(value: String): Boolean =
    value.isNotBlank() && value.length <= 512 && value.none { it.isISOControl() }

private fun safeConcreteMimeType(value: String): Boolean =
    value.length <= 127 && value.matches(
        Regex("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+"),
    ) && !value.contains('*')

class RecoveryHostApiImpl(
    private val engine: RecoveryEngine,
) : RecoveryHostApi {

    override suspend fun getCapabilities(): CapabilitySnapshotDto =
        BridgeOperationDiagnostics.measureSuspend("getCapabilities") {
            withContext(Dispatchers.IO) {
                engine.capabilityResolver.snapshot().toDto()
            }
        }

    override suspend fun requestPhotoAccess(): PermissionResultDto =
        BridgeOperationDiagnostics.measureSuspend("requestPhotoAccess") {
            val states = kotlinx.coroutines.withTimeoutOrNull(PERMISSION_RESULT_TIMEOUT_MS) {
                engine.permissionManager.requestCategoryAccess(setOf(FileCategory.PHOTO))
            } ?: throw FlutterError(
                CODE_PERMISSION_RESULT_TIMEOUT,
                "Timed out waiting for the Android permission result",
                null,
            )
            permissionResultDto(states)
        }

    override suspend fun requestMediaAccess(
        scopes: List<ScanScope>,
    ): PermissionResultDto = BridgeOperationDiagnostics.measureSuspend("requestMediaAccess") {
        // Category-scoped request (Phase 4A): each media plane is asked
        // independently; DOCUMENT/OTHER scopes need no runtime permission
        // and contribute none. ALL asks for every media plane in one
        // in-context dialog.
        if (scopes.size > ScanScope.values().size) {
            throw FlutterError(CODE_INVALID_REQUEST, "Too many scan scopes", null)
        }
        val categories = scopes.flatMap { scope ->
            when (scope) {
                ScanScope.ALL -> listOf(
                    FileCategory.PHOTO,
                    FileCategory.VIDEO,
                    FileCategory.AUDIO,
                )
                ScanScope.PHOTO -> listOf(FileCategory.PHOTO)
                ScanScope.VIDEO -> listOf(FileCategory.VIDEO)
                ScanScope.AUDIO -> listOf(FileCategory.AUDIO)
                ScanScope.DOCUMENT, ScanScope.OTHER -> emptyList()
            }
        }.toSet()
        val states = kotlinx.coroutines.withTimeoutOrNull(PERMISSION_RESULT_TIMEOUT_MS) {
            engine.permissionManager.requestCategoryAccess(categories)
        } ?: throw FlutterError(
            CODE_PERMISSION_RESULT_TIMEOUT,
            "Timed out waiting for the Android permission result",
            null,
        )
        permissionResultDto(states)
    }

    override suspend fun playAudio(
        sessionId: String,
        candidateId: String,
    ): Boolean {
        if (!validOpaqueId(sessionId) || !validOpaqueId(candidateId)) return false
        val candidate = engine.candidateStore.find(sessionId, candidateId)
            ?: return false
        if (candidate.category != FileCategory.AUDIO) return false
        val locator = candidate.locatorUri ?: candidate.hostLocatorUri
            ?: return false
        // MediaPlayer prepare/setDataSource is blocking work; keep it off
        // the caller's thread. True only when playback genuinely started.
        return withContext(Dispatchers.IO) {
            engine.audioPlayer.play(locator)
        }
    }

    override fun stopAudioPlayback() {
        engine.audioPlayer.stop()
    }

    override suspend fun openExternalFile(locator: String): Boolean {
        // Phase 8 corrections (§6): the bridge is NOT an unrestricted
        // file-opening proxy. The locator must exactly match a
        // successful restoration outcome (coordinator ledger) or a
        // COMPLETED journal record; arbitrary, stale, failed or
        // merely similar locators are rejected. Content URIs only,
        // validated MIME, single-intent temporary read grant, never
        // automatic execution.
        if (locator.length > 4096) return false
        val access = try {
            engine.restorationService.accessRecord(locator)
        } catch (_: Exception) {
            null
        } ?: return false
        val activity = engine.activityProvider() ?: return false
        val uri = try {
            Uri.parse(locator).takeIf { it.scheme == "content" } ?: return false
        } catch (e: Exception) {
            return false
        }
        val mime = access.mimeType
            ?: try { activity.contentResolver.getType(uri) } catch (_: Exception) { null }
            ?: return false
        if (!safeConcreteMimeType(mime)) return false
        val intent = try {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                clipData = ClipData.newUri(activity.contentResolver, "Recovered file", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Exception) {
            return false
        }
        return launchIntent(intent)
    }

    override suspend fun shareRestoredFile(locator: String): Boolean {
        // Same authorization as open (§6), ACTION_SEND with a temporary
        // per-intent read grant and a user-chosen target via chooser.
        if (locator.length > 4096) return false
        val access = try {
            engine.restorationService.accessRecord(locator)
        } catch (_: Exception) {
            null
        } ?: return false
        val activity = engine.activityProvider() ?: return false
        val uri = try {
            Uri.parse(locator).takeIf { it.scheme == "content" } ?: return false
        } catch (e: Exception) {
            return false
        }
        val mime = access.mimeType
            ?: try { activity.contentResolver.getType(uri) } catch (_: Exception) { null }
            ?: return false
        if (!safeConcreteMimeType(mime)) return false
        val intent = try {
            Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(activity.contentResolver, "Recovered file", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (_: Exception) {
            return false
        }
        val chooser = try {
            Intent.createChooser(intent, "Share recovered file")
        } catch (_: Exception) {
            return false
        }
        return launchIntent(chooser)
    }

    private suspend fun launchIntent(intent: Intent): Boolean {
        val activity = engine.activityProvider() ?: return false
        return withContext(Dispatchers.Main.immediate) {
            try {
                activity.startActivity(intent)
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    private fun permissionResultDto(states: PermissionStates): PermissionResultDto =
        PermissionResultDto(
            photoAccess = states.photo.toDto(),
            videoAccess = states.video.toDto(),
            audioAccess = states.audio.toDto(),
            fullAccessGranted = PhotoAccessDecider.hasFullAccess(states.photo),
        )

    override suspend fun getStorageVolumes(): List<VolumeInfoDto> =
        BridgeOperationDiagnostics.measureSuspend("getStorageVolumes") {
            withContext(Dispatchers.IO) {
                engine.volumeProvider.listVolumes().map { it.toDto() }
            }
        }

    override suspend fun requestSafTreeAccess(): SafRequestResultDto =
        BridgeOperationDiagnostics.measureSuspend("requestSafTreeAccess") {
            val outcome: SafRequestOutcome = kotlinx.coroutines.withTimeoutOrNull(
                SAF_PICKER_TIMEOUT_MS,
            ) { engine.safGrantManager.requestTreeAccess() } ?: SafRequestOutcome(
                granted = false,
                reasonCode = "picker_timeout",
            )
            SafRequestResultDto(
                granted = outcome.granted,
                grant = outcome.grant?.toDto(),
                reasonCode = outcome.reasonCode,
            )
        }

    override suspend fun getSafGrants(): List<SafGrantDto> =
        BridgeOperationDiagnostics.measureSuspend("getSafGrants") {
            withContext(Dispatchers.IO) {
                engine.safGrantManager.listGrants().map { it.toDto() }
            }
        }

    override fun startScan(request: ScanRequestDto): String {
        if (request.contractVersion != RECOVERY_CONTRACT_VERSION_DTO) {
            throw FlutterError(
                CODE_INVALID_CONTRACT,
                "Unsupported bridge contract version",
                request.contractVersion,
            )
        }
        if ((request.sourceIds?.size ?: 0) > 128 ||
            request.sourceIds.orEmpty().any { !validOpaqueId(it) } ||
            request.batchSize !in 1L..500L ||
            request.maxConcurrency !in 0L..8L
        ) {
            throw FlutterError(CODE_INVALID_REQUEST, "Invalid scan request bounds", null)
        }
        return when (val result = engine.coordinator.start(request.toNative())) {
            is StartScanResult.Started -> result.sessionId
            is StartScanResult.AlreadyRunning -> throw FlutterError(
                CODE_SCAN_ALREADY_RUNNING,
                "A scan is already running",
                result.activeSessionId,
            )
        }
    }

    override fun cancelScan(sessionId: String): Boolean =
        validOpaqueId(sessionId) && engine.coordinator.cancel(sessionId)

    override fun getDiagnostics(sessionId: String): DiagnosticsDto {
        if (!validOpaqueId(sessionId)) {
            throw FlutterError(CODE_SESSION_NOT_FOUND, "Unknown or expired scan session", null)
        }
        val diagnostics = engine.coordinator.diagnostics(sessionId)
            ?: throw FlutterError(
                CODE_SESSION_NOT_FOUND,
                "Unknown or expired scan session",
                null,
            )
        return diagnostics.toDto()
    }

    override fun getCandidatesPage(
        sessionId: String,
        domainFilter: SourceDomain?,
        offset: Long,
        limit: Long,
    ): CandidatePageDto {
        if (!validOpaqueId(sessionId)) {
            return CandidatePageDto(
                sessionId = sessionId.take(256),
                totalMatching = 0L,
                offset = offset.coerceAtLeast(0L),
                candidates = emptyList(),
                hasMore = false,
            )
        }
        val page = engine.coordinator.candidatesPage(
            sessionId = sessionId,
            domainFilter = domainFilter?.let { dtoDomain ->
                // Exhaustive wire -> native translation (same names/order).
                app.photorecovery.photo_recovery.engine.model.SourceDomain.values()
                    .first { it.name == dtoDomain.name }
            },
            offset = offset.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
            limit = limit.coerceIn(1L, 500L).toInt(),
        )
        return page.toDto()
    }

    override suspend fun getCandidatePreview(
        sessionId: String,
        candidateId: String,
        maxWidthPx: Long,
    ): CandidatePreviewDto {
        if (!validOpaqueId(sessionId) || !validOpaqueId(candidateId)) {
            return CandidatePreviewDto(
                candidateId = candidateId.take(256),
                available = false,
                reasonCode = "candidate_not_found",
            )
        }
        val candidate = engine.candidateStore.find(sessionId, candidateId)
            ?: return CandidatePreviewDto(
                candidateId = candidateId,
                available = false,
                reasonCode = "candidate_not_found",
            )
        return engine.previewGenerator.generate(
            candidate,
            maxWidthPx.coerceIn(1L, 4096L).toInt(),
        ).toDto()
    }

    override suspend fun restoreCandidates(request: RestoreRequestDto): RestoreReportDto {
        if (!validOpaqueId(request.sessionId) || request.candidateIds.size > 500 ||
            request.candidateIds.any { !validOpaqueId(it) }) {
            throw FlutterError(CODE_INVALID_REQUEST, "Invalid restoration request", null)
        }
        // Launched in the engine scope so cancelRestoration() can cancel
        // coordinator work mid-flight (§7). The coordinator converts
        // cancellation into per-item CANCELLED outcomes and returns a
        // report; only if cancellation prevents that return do we
        // synthesize an all-cancelled report here.
        val deferred = engine.launchRestore {
            engine.restorationService.restore(
                RestoreRequest(
                    sessionId = request.sessionId,
                    candidateIds = request.candidateIds,
                ),
            )
        }
        return try {
            deferred.await().toDto()
        } catch (e: kotlinx.coroutines.CancellationException) {
            app.photorecovery.photo_recovery.engine.restore.RestoreReport(
                items = request.candidateIds.distinct().map { candidateId ->
                    app.photorecovery.photo_recovery.engine.restore.RestoreItemResult(
                        candidateId = candidateId,
                        status = app.photorecovery.photo_recovery.engine.model
                            .RestorationStatus.CANCELLED,
                        failureReason = app.photorecovery.photo_recovery.engine.model
                            .FailureReason.USER_CANCELLED,
                        stage = app.photorecovery.photo_recovery.engine.model
                            .RestorationStage.CANCELLED,
                    )
                },
            ).toDto()
        }
    }

    override suspend fun getUnresolvedRestores(): List<UnresolvedRestoreDto> =
        withContext(Dispatchers.IO) {
        val reconciliation = engine.awaitStartupReconciliation()
        if (reconciliation == null || reconciliation.journalPersistenceFailed) {
            throw FlutterError(
                CODE_RESTORE_JOURNAL_UNAVAILABLE,
                "Restore review is temporarily unavailable",
                null,
            )
        }
        val records = try {
            engine.restoreTransactionJournal.records()
        } catch (_: Exception) {
            throw FlutterError(
                CODE_RESTORE_JOURNAL_UNAVAILABLE,
                "Restore review is temporarily unavailable",
                null,
            )
        }
        records.asSequence()
            .filter { record ->
                !record.isTerminal && (
                    record.state == app.photorecovery.photo_recovery.engine.restore.TxnState.REVIEW_REQUIRED ||
                        (record.cleanupFailed && record.state in setOf(
                            app.photorecovery.photo_recovery.engine.restore.TxnState.CREATING_DESTINATION,
                            app.photorecovery.photo_recovery.engine.restore.TxnState.WRITING,
                            app.photorecovery.photo_recovery.engine.restore.TxnState.VERIFIED,
                            app.photorecovery.photo_recovery.engine.restore.TxnState.PUBLISHING,
                            app.photorecovery.photo_recovery.engine.restore.TxnState.PUBLISHED,
                        ))
                    )
            }
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_RESTORE_REVIEWS)
            .map { record ->
                UnresolvedRestoreDto(
                    transactionId = record.txnId,
                    requestedFileName = record.finalDisplayName
                        .filterNot { it.isISOControl() }
                        .take(255)
                        .ifBlank { "Name unavailable" },
                    state = record.state.name.lowercase(),
                    updatedAtEpochMs = record.updatedAtMs,
                    mayHaveOutput = true,
                    selectedFolderLabel = safeSelectedFolderLabel(record.destinationParentUri),
                    retryAvailable = record.state in setOf(
                        app.photorecovery.photo_recovery.engine.restore.TxnState.REVIEW_REQUIRED,
                        app.photorecovery.photo_recovery.engine.restore.TxnState.CREATING_DESTINATION,
                        app.photorecovery.photo_recovery.engine.restore.TxnState.WRITING,
                        app.photorecovery.photo_recovery.engine.restore.TxnState.VERIFIED,
                        app.photorecovery.photo_recovery.engine.restore.TxnState.PUBLISHING,
                        app.photorecovery.photo_recovery.engine.restore.TxnState.PUBLISHED,
                    ),
                )
            }
            .toList()
    }

    override suspend fun authorizeRestoreRetryAfterReview(transactionId: String): Boolean {
        if (!validOpaqueId(transactionId)) return false
        return withContext(Dispatchers.IO) {
            try {
                engine.restoreTransactionJournal.authorizeRetryAfterReview(transactionId)
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun safeSelectedFolderLabel(parentUri: String?): String? =
        engine.selectedRestoreFolderLabel(parentUri)

    override fun cancelRestoration() {
        engine.cancelRestoration()
    }

    companion object {
        const val CODE_INVALID_CONTRACT = "invalid_contract"
        const val CODE_INVALID_REQUEST = "invalid_request"
        const val CODE_SCAN_ALREADY_RUNNING = "scan_already_running"
        const val CODE_SESSION_NOT_FOUND = "session_not_found"
        const val CODE_RESTORE_JOURNAL_UNAVAILABLE = "restore_journal_unavailable"
        const val CODE_PERMISSION_RESULT_TIMEOUT = "permission_result_timeout"
        private const val PERMISSION_RESULT_TIMEOUT_MS = 120_000L
        private const val SAF_PICKER_TIMEOUT_MS = 120_000L
        // RestoreTransactionJournal itself is bounded to 1000 records.
        private const val MAX_RESTORE_REVIEWS = 1000

        // Follows the generated schema constant (v4 in Phase 3). The
        // previously hard-coded 1L value had drifted from the schema and
        // would have rejected every modern startScan request; Phase 3
        // binds it to the generated constant so it cannot drift again.
        val RECOVERY_CONTRACT_VERSION_DTO: Long = recoveryContractVersion
    }
}

/**
 * Engine -> Dart typed event delivery via the generated [RecoveryEventApi].
 *
 * The coordinator calls listeners from background IO threads; platform
 * channels must be used on the Android main thread and the generated event
 * methods are *suspend* functions that complete only when Dart
 * acknowledges the message. Delivery therefore:
 *  1. maps the DTO on the caller (IO) thread — no DTO/storage work is ever
 *     done on the main thread;
 *  2. serialises sends through [deliveryMutex], preserving event ordering
 *     and session correlation even when concurrent sources emit at once;
 *  3. switches with `withContext(mainDispatcher)`
 *     ([Dispatchers.Main.immediate] in production) and calls the suspend
 *     send there;
 *  4. waits for the actual acknowledgement, bounded by
 *     [deliveryTimeoutMs].
 *
 * Structured dispatch only: no fire-and-forget posts, no unowned jobs.
 * Returns true only when the acknowledgement was received. A timeout or a
 * throwing send/ack returns false (the coordinator counts dropped progress
 * batches; terminal diagnostics are recorded independently of delivery and
 * the Dart side reconciles against them, so a lost acknowledgement can
 * never leave a scan in "running"/"cancelling" forever). Caller
 * cancellation is propagated, not swallowed — the single exception is the
 * delivery timeout's own [TimeoutCancellationException], which is a lost
 * delivery (false), not a cancelled scan. No candidate data is logged.
 *
 * [mainDispatcher] and [deliveryTimeoutMs] are injectable for deterministic
 * JVM tests; production defaults are the Android main dispatcher and
 * [DEFAULT_DELIVERY_TIMEOUT_MS].
 */
class RecoveryEventBridge(
    binaryMessenger: BinaryMessenger,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val deliveryTimeoutMs: Long = DEFAULT_DELIVERY_TIMEOUT_MS,
) : ScanEventListener {

    private val flutterApi = RecoveryEventApi(binaryMessenger)

    /**
     * Bridge-owned scope for fire-and-forget audio-finish dispatch.
     * MediaPlayer callbacks arrive on player threads outside any scan
     * coroutine, so they launch here; the bridge instance lives for the
     * app/process lifetime (created once in MainActivity), and each
     * delivery still serialises through [deliveryMutex] on the main
     * dispatcher with its ack timeout.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val deliveryMutex = Mutex()

    override suspend fun onProgress(event: ScanProgressEvent): Boolean {
        val dto = event.toDto()
        return deliverOnMain { flutterApi.onScanProgress(dto) }
    }

    override suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean {
        val dto = CandidateBatchDto(
            sessionId = event.sessionId,
            candidates = event.candidates.map { it.toDto() },
        )
        return deliverOnMain { flutterApi.onCandidateBatch(dto) }
    }

    override suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean {
        val dto = event.outcome.toDto()
        return deliverOnMain { flutterApi.onSourceFinished(dto) }
    }

    override suspend fun onTerminated(event: ScanTerminatedEvent): Boolean {
        val dto = event.toDto()
        return deliverOnMain { flutterApi.onScanTerminated(dto) }
    }

    /** Phase 4A audio playback completion notification. */
    suspend fun notifyAudioPlaybackFinished(reasonCode: String): Boolean =
        deliverOnMain { flutterApi.onAudioPlaybackFinished(reasonCode) }

    /**
     * Fire-and-forget dispatch for playback callbacks that originate
     * outside a coroutine (MediaPlayer listener threads). Delivery still
     * goes through the serialised main-thread path with its ack timeout;
     * a lost notification only risks a stale Play label, which the next
     * explicit user action (Play/Stop/close) reconciles.
     */
    fun dispatchAudioPlaybackFinished(reasonCode: String) {
        scope.launch { notifyAudioPlaybackFinished(reasonCode) }
    }

    /**
     * Runs [action] (a suspending platform-channel send) on the main
     * dispatcher and reports its *actual* outcome: true only if the
     * acknowledgement arrived within [deliveryTimeoutMs]. Serialised by
     * [deliveryMutex] so concurrent emitters cannot interleave sends.
     */
    private suspend fun deliverOnMain(action: suspend () -> Unit): Boolean =
        deliveryMutex.withLock {
            try {
                withTimeout(deliveryTimeoutMs) {
                    withContext(mainDispatcher) { action() }
                }
                true
            } catch (e: TimeoutCancellationException) {
                // No Dart acknowledgement in time: lost delivery. The
                // diagnostics record (written before terminal delivery)
                // and Dart reconciliation remain authoritative.
                false
            } catch (e: CancellationException) {
                // The calling scan/coroutine was cancelled: propagate so
                // structured cancellation and cleanup keep working.
                throw e
            } catch (e: Throwable) {
                // Broken bridge (engine gone, error ack): never crash the
                // scan; the coordinator counts the drop and reconciliation
                // recovers terminal state.
                false
            }
        }

    companion object {
        /**
         * Bounded wait for a Dart acknowledgement. Normal loopback acks
         * arrive in milliseconds; 2s is far above that, yet still finite —
         * a missing ack can delay a terminal send by at most this long
         * while diagnostics reconciliation proceeds independently.
         */
        const val DEFAULT_DELIVERY_TIMEOUT_MS: Long = 2_000L
    }
}
