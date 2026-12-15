package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship as NativeExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason as NativeFailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat as NativeFileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState as NativeHashVerificationState
import app.photorecovery.photo_recovery.engine.model.MediaAccessState as NativeMediaAccessState
import app.photorecovery.photo_recovery.engine.model.RecoveryDiagnostics
import app.photorecovery.photo_recovery.engine.model.RestorationStatus as NativeRestorationStatus
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.restore.RestoreItemResult
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Contract v6 mapper additions (Phase 4A): per-category media access,
 * AMR/AWB formats, DEFERRED hash state, UNKNOWN active-copy
 * relationship, deferred/verified hash counters, and the restore-item
 * hash state. Generated enum/DTO types live in this same package.
 */
class DtoMapperV6Test {

    @Test
    fun mediaAccessStatesMapExhaustively() {
        assertEquals(
            MediaAccessState.LEGACY_FULL_ACCESS,
            NativeMediaAccessState.LEGACY_FULL_ACCESS.toDto(),
        )
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            NativeMediaAccessState.FULL_ACCESS.toDto(),
        )
        assertEquals(
            MediaAccessState.SELECTED_ACCESS,
            NativeMediaAccessState.SELECTED_ACCESS.toDto(),
        )
        assertEquals(
            MediaAccessState.DENIED,
            NativeMediaAccessState.DENIED.toDto(),
        )
        assertEquals(
            MediaAccessState.UNSUPPORTED,
            NativeMediaAccessState.UNSUPPORTED.toDto(),
        )
    }

    @Test
    fun hashVerificationStatesMapExhaustively() {
        assertEquals(
            HashVerificationState.UNVERIFIED,
            NativeHashVerificationState.UNVERIFIED.toDto(),
        )
        assertEquals(
            HashVerificationState.VERIFIED,
            NativeHashVerificationState.VERIFIED.toDto(),
        )
        assertEquals(
            HashVerificationState.MISMATCH,
            NativeHashVerificationState.MISMATCH.toDto(),
        )
        assertEquals(
            HashVerificationState.NOT_AVAILABLE,
            NativeHashVerificationState.NOT_AVAILABLE.toDto(),
        )
        assertEquals(
            HashVerificationState.DEFERRED,
            NativeHashVerificationState.DEFERRED.toDto(),
        )
    }

    @Test
    fun unknownRelationshipMapsToGeneratedUnknown() {
        assertEquals(
            ExistingMediaRelationship.UNKNOWN,
            NativeExistingMediaRelationship.UNKNOWN.toDto(),
        )
        assertEquals(
            ExistingMediaRelationship.NONE,
            NativeExistingMediaRelationship.NONE.toDto(),
        )
        assertEquals(
            ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS,
            NativeExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS.toDto(),
        )
        assertEquals(
            ExistingMediaRelationship.IS_ACTIVE_MEDIA,
            NativeExistingMediaRelationship.IS_ACTIVE_MEDIA.toDto(),
        )
    }

    @Test
    fun sourceOutcomeDeferredHashCountMaps() {
        val outcome = SourceOutcome(
            sessionId = "session-1",
            sourceId = "mediastore_trash_video",
            status = SourceScanStatus.COMPLETED,
            candidatesEmitted = 4,
            deferredHashCount = 7,
        )
        assertEquals(7L, outcome.toDto().deferredHashCount)
    }

    @Test
    fun terminatedAndDiagnosticsHashCountersMap() {
        val terminated = ScanTerminatedEvent(
            sessionId = "session-1",
            state = ScanTerminalState.COMPLETED,
            totalCandidates = 3,
            sources = emptyList(),
            deferredHashCount = 2,
            verifiedHashCount = 5,
        )
        val terminatedDto = terminated.toDto()
        assertEquals(2L, terminatedDto.deferredHashCount)
        assertEquals(5L, terminatedDto.verifiedHashCount)

        val diagnostics = RecoveryDiagnostics(
            sessionId = "session-1",
            state = ScanTerminalState.COMPLETED,
            startedAtEpochMs = 1_000L,
            deferredHashCount = 2,
            verifiedHashCount = 5,
        )
        val diagnosticsDto = diagnostics.toDto()
        assertEquals(2L, diagnosticsDto.deferredHashCount)
        assertEquals(5L, diagnosticsDto.verifiedHashCount)
    }

    @Test
    fun restoreItemHashStateMaps() {
        val restored = RestoreItemResult(
            candidateId = "cand-1",
            status = NativeRestorationStatus.RESTORED,
            failureReason = NativeFailureReason.NONE,
            hashVerificationState = NativeHashVerificationState.VERIFIED,
        )
        assertEquals(
            HashVerificationState.VERIFIED,
            restored.toDto().hashVerificationState,
        )

        val deferredFailed = RestoreItemResult(
            candidateId = "cand-2",
            status = NativeRestorationStatus.FAILED,
            failureReason = NativeFailureReason.HASH_MISMATCH,
            hashVerificationState = NativeHashVerificationState.MISMATCH,
        )
        assertEquals(
            HashVerificationState.MISMATCH,
            deferredFailed.toDto().hashVerificationState,
        )
    }

    @Test
    fun candidateFormatsAndDeferredStateMap() {
        val amr = TestFixtures.candidate(
            candidateId = "audio-amr",
            category = FileCategory.AUDIO,
            fileFormat = NativeFileFormat.AMR,
            sha256 = null,
            hashVerificationState = NativeHashVerificationState.DEFERRED,
        )
        val amrDto = amr.toDto()
        assertEquals(FileFormat.AMR, amrDto.fileFormat)
        assertEquals(HashVerificationState.DEFERRED, amrDto.hashVerificationState)
        assertEquals(null, amrDto.sha256)

        val awb = TestFixtures.candidate(
            candidateId = "audio-awb",
            category = FileCategory.AUDIO,
            fileFormat = NativeFileFormat.AWB,
            sha256 = TestFixtures.VALID_SHA256,
            hashVerificationState = NativeHashVerificationState.VERIFIED,
        )
        assertEquals(FileFormat.AWB, awb.toDto().fileFormat)
    }

    @Test
    fun capabilitySnapshotCarriesVideoAudioAccess() {
        val snapshot = TestFixtures.snapshot(
            videoAccess = NativeMediaAccessState.SELECTED_ACCESS,
            audioAccess = NativeMediaAccessState.FULL_ACCESS,
        )
        val dto = snapshot.toDto()
        assertEquals(MediaAccessState.SELECTED_ACCESS, dto.videoAccess)
        assertEquals(MediaAccessState.FULL_ACCESS, dto.audioAccess)
    }
}
