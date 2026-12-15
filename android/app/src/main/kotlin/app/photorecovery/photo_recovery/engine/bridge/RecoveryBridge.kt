package app.photorecovery.photo_recovery.engine.bridge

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
class RecoveryHostApiImpl(
    private val engine: RecoveryEngine,
) : RecoveryHostApi {

    override fun getCapabilities(): CapabilitySnapshotDto =
        engine.capabilityResolver.snapshot().toDto()

    override suspend fun requestPhotoAccess(): PermissionResultDto {
        val states = engine.permissionManager.requestCategoryAccess(
            setOf(FileCategory.PHOTO),
        )
        return permissionResultDto(states)
    }

    override suspend fun requestMediaAccess(
        scopes: List<ScanScope>,
    ): PermissionResultDto {
        // Category-scoped request (Phase 4A): each media plane is asked
        // independently; DOCUMENT/OTHER scopes need no runtime permission
        // and contribute none. ALL asks for every media plane in one
        // in-context dialog.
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
        val states = engine.permissionManager.requestCategoryAccess(categories)
        return permissionResultDto(states)
    }

    override suspend fun playAudio(
        sessionId: String,
        candidateId: String,
    ): Boolean {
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
        val access = engine.restorationService.accessRecord(locator)
            ?: return false
        val uri = try {
            Uri.parse(locator)
        } catch (e: Exception) {
            return false
        }
        val mime = access.mimeType
            ?: try {
                activityContentResolver().getType(uri)
            } catch (e: Exception) {
                null
            }
            ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchIntent(intent)
    }

    override suspend fun shareRestoredFile(locator: String): Boolean {
        // Same authorization as open (§6), ACTION_SEND with a temporary
        // per-intent read grant and a user-chosen target via chooser.
        val access = engine.restorationService.accessRecord(locator)
            ?: return false
        val uri = try {
            Uri.parse(locator)
        } catch (e: Exception) {
            return false
        }
        val mime = access.mimeType
            ?: try {
                activityContentResolver().getType(uri)
            } catch (e: Exception) {
                null
            }
            ?: "*/*"
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchIntent(
            Intent.createChooser(intent, "Share recovered file"),
        )
    }

    private fun activityContentResolver() =
        engine.activityProvider()?.contentResolver
            ?: throw IllegalStateException("no_activity")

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

    override fun getStorageVolumes(): List<VolumeInfoDto> =
        engine.volumeProvider.listVolumes().map { it.toDto() }

    override suspend fun requestSafTreeAccess(): SafRequestResultDto {
        val outcome: SafRequestOutcome = engine.safGrantManager.requestTreeAccess()
        return SafRequestResultDto(
            granted = outcome.granted,
            grant = outcome.grant?.toDto(),
            reasonCode = outcome.reasonCode,
        )
    }

    override fun getSafGrants(): List<SafGrantDto> =
        engine.safGrantManager.listGrants().map { it.toDto() }

    override fun startScan(request: ScanRequestDto): String {
        if (request.contractVersion != RECOVERY_CONTRACT_VERSION_DTO) {
            throw FlutterError(
                CODE_INVALID_CONTRACT,
                "Unsupported bridge contract version",
                request.contractVersion,
            )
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
        engine.coordinator.cancel(sessionId)

    override fun getDiagnostics(sessionId: String): DiagnosticsDto {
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
        val candidate = engine.candidateStore.find(sessionId, candidateId)
            ?: return CandidatePreviewDto(
                candidateId = candidateId,
                available = false,
                reasonCode = "candidate_not_found",
            )
        return engine.previewGenerator.generate(candidate, maxWidthPx.toInt()).toDto()
    }

    override suspend fun restoreCandidates(request: RestoreRequestDto): RestoreReportDto {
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

    override fun cancelRestoration() {
        engine.cancelRestoration()
    }

    companion object {
        const val CODE_INVALID_CONTRACT = "invalid_contract"
        const val CODE_SCAN_ALREADY_RUNNING = "scan_already_running"
        const val CODE_SESSION_NOT_FOUND = "session_not_found"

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
