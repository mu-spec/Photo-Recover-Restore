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
 * Each call is a suspending platform-channel round trip; failures return
 * false so the coordinator counts the drop. No candidate data is logged.
 */
class RecoveryEventBridge(
    binaryMessenger: BinaryMessenger,
) : ScanEventListener {

    private val flutterApi = RecoveryEventApi(binaryMessenger)

    override suspend fun onProgress(event: ScanProgressEvent): Boolean =
        try {
            flutterApi.onScanProgress(event.toDto())
            true
        } catch (e: Throwable) {
            false
        }

    override suspend fun onCandidateBatch(event: CandidateBatchEvent): Boolean =
        try {
            flutterApi.onCandidateBatch(
                CandidateBatchDto(
                    sessionId = event.sessionId,
                    candidates = event.candidates.map { it.toDto() },
                ),
            )
            true
        } catch (e: Throwable) {
            false
        }

    override suspend fun onSourceFinished(event: SourceFinishedEvent): Boolean =
        try {
            flutterApi.onSourceFinished(event.outcome.toDto())
            true
        } catch (e: Throwable) {
            false
        }

    override suspend fun onTerminated(event: ScanTerminatedEvent): Boolean =
        try {
            flutterApi.onScanTerminated(event.toDto())
            true
        } catch (e: Throwable) {
            false
        }
}
