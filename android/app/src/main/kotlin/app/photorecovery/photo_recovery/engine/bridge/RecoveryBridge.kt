package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.RecoveryEngine
import app.photorecovery.photo_recovery.engine.capability.PhotoAccessDecider
import app.photorecovery.photo_recovery.engine.capability.SafRequestOutcome
import app.photorecovery.photo_recovery.engine.coordinator.ScanEventListener
import app.photorecovery.photo_recovery.engine.coordinator.StartScanResult
import app.photorecovery.photo_recovery.engine.model.CandidateBatchEvent
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.model.SourceFinishedEvent
import app.photorecovery.photo_recovery.engine.restore.RestoreRequest
import android.os.Handler
import android.os.Looper
import io.flutter.plugin.common.BinaryMessenger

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
        val state = engine.permissionManager.requestPhotoAccess()
        return PermissionResultDto(
            photoAccess = state.toDto(),
            fullAccessGranted = PhotoAccessDecider.hasFullAccess(state),
        )
    }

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

    override suspend fun restoreCandidates(request: RestoreRequestDto): RestoreReportDto {
        val report = engine.restorationService.restore(
            RestoreRequest(
                sessionId = request.sessionId,
                candidateIds = request.candidateIds,
            ),
        )
        return report.toDto()
    }

    companion object {
        const val CODE_INVALID_CONTRACT = "invalid_contract"
        const val CODE_SCAN_ALREADY_RUNNING = "scan_already_running"
        const val CODE_SESSION_NOT_FOUND = "session_not_found"

        // Mirrors RECOVERY_CONTRACT_VERSION in the model package; kept local
        // so the bridge never depends on wire-payload ordering.
        const val RECOVERY_CONTRACT_VERSION_DTO = 1L
    }
}

/**
 * Engine -> Dart typed event delivery via the generated [RecoveryEventApi].
 *
 * The coordinator calls listeners from background IO threads; platform-channel
 * sends must happen on the Android main thread. Delivery therefore maps the
 * DTO on the caller thread, then *posts* the actual send to the main thread
 * and returns whether the post was accepted — it never blocks the scan on
 * the UI thread. A single main-thread queue preserves event ordering. If a
 * posted send still fails (e.g. engine torn down mid-delivery), the failure
 * is swallowed here (a broken bridge must never crash the engine); the Dart
 * side reconciles terminal state from diagnostics, so no scan can be left
 * "running" by a lost event. No candidate data is logged.
 *
 * [mainThreadPoster] is injectable for JVM tests; production uses a
 * [Handler] bound to the main looper.
 */
class RecoveryEventBridge(
    binaryMessenger: BinaryMessenger,
    private val mainThreadPoster: ((Runnable) -> Boolean)? = null,
) : ScanEventListener {

    private val flutterApi = RecoveryEventApi(binaryMessenger)

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    override suspend fun onProgress(event: ScanProgressEvent): Boolean {
        val dto = event.toDto()
        return postToMain { flutterApi.onScanProgress(dto) }
    }

    override suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean {
        val dto = CandidateBatchDto(
            sessionId = event.sessionId,
            candidates = event.candidates.map { it.toDto() },
        )
        return postToMain { flutterApi.onCandidateBatch(dto) }
    }

    override suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean {
        val dto = event.outcome.toDto()
        return postToMain { flutterApi.onSourceFinished(dto) }
    }

    override suspend fun onTerminated(event: ScanTerminatedEvent): Boolean {
        val dto = event.toDto()
        return postToMain { flutterApi.onScanTerminated(dto) }
    }

    private fun postToMain(action: () -> Unit): Boolean = try {
        val poster = mainThreadPoster
        val runnable = Runnable {
            try {
                action()
            } catch (e: Throwable) {
                // Lost delivery: counted/reconciled Dart-side via diagnostics.
            }
        }
        if (poster != null) poster(runnable) else mainHandler.post(runnable)
    } catch (e: Throwable) {
        false
    }
}
