package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.EvidenceTier as NativeEvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason as NativeFailureReason
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState as NativePhotoAccessState
import app.photorecovery.photo_recovery.engine.model.RECOVERY_CONTRACT_VERSION
import app.photorecovery.photo_recovery.engine.model.RecoveryDiagnostics
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.RecoveryClass as NativeRecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility as NativeRestorationEligibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bridge-mapper contracts: exhaustive (non-ordinal) native↔DTO enum
 * translation — including Pigeon's mangled digit-led evidence-tier names —
 * candidate field preservation, and the versioned scan-request mapping.
 * Generated enum/DTO types live in this same package (engine.bridge).
 */
class DtoMapperTest {

    @Test
    fun contractVersionMatchesPigeonSchema() {
        assertEquals(14, RECOVERY_CONTRACT_VERSION)
        // The host start-scan guard follows the generated schema constant.
        assertEquals(RECOVERY_CONTRACT_VERSION.toLong(), recoveryContractVersion)
        assertEquals(
            recoveryContractVersion,
            RecoveryHostApiImpl.RECOVERY_CONTRACT_VERSION_DTO,
        )
    }

    @Test
    fun digitLedEvidenceTiersMapToGeneratedNames() {
        assertEquals(
            EvidenceTier.E1MEDIA_STORE_TRASHED,
            NativeEvidenceTier.E1_MEDIA_STORE_TRASHED.toDto(),
        )
        assertEquals(
            EvidenceTier.E2OEM_BIN,
            NativeEvidenceTier.E2_OEM_BIN.toDto(),
        )
        assertEquals(
            EvidenceTier.E3SURVIVING_COPY,
            NativeEvidenceTier.E3_SURVIVING_COPY.toDto(),
        )
        assertEquals(
            EvidenceTier.E4THUMBNAIL_QUALITY,
            NativeEvidenceTier.E4_THUMBNAIL_QUALITY.toDto(),
        )
        assertEquals(EvidenceTier.NONE, NativeEvidenceTier.NONE.toDto())
    }

    @Test
    fun photoAccessMappingIsExhaustiveAndDistinct() {
        val mapped = NativePhotoAccessState.entries.map { it.toDto() }
        assertEquals(NativePhotoAccessState.entries.size, mapped.toSet().size)
        assertEquals(PhotoAccessState.LEGACY_FULL_ACCESS, NativePhotoAccessState.LEGACY_FULL_ACCESS.toDto())
        assertEquals(PhotoAccessState.SELECTED_ACCESS, NativePhotoAccessState.SELECTED_ACCESS.toDto())
        assertEquals(PhotoAccessState.UNSUPPORTED, NativePhotoAccessState.UNSUPPORTED.toDto())
    }

    @Test
    fun failureReasonMappingCoversAllEntriesDistinctly() {
        val mapped = NativeFailureReason.entries.map { it.toDto() }
        assertEquals(NativeFailureReason.entries.size, mapped.toSet().size)
        assertEquals(
            FailureReason.RESTORATION_UNAVAILABLE,
            NativeFailureReason.RESTORATION_UNAVAILABLE.toDto(),
        )
        assertEquals(
            FailureReason.STALE_CANDIDATE,
            NativeFailureReason.STALE_CANDIDATE.toDto(),
        )
    }

    @Test
    fun candidateMappingPreservesIdentityEvidenceAndClass() {
        val native = TestFixtures.candidate(
            evidenceTier = NativeEvidenceTier.E1_MEDIA_STORE_TRASHED,
            recoveryClass = NativeRecoveryClass.VERIFIED_DELETED,
            restorationEligibility = NativeRestorationEligibility.ELIGIBLE_REDUNDANT,
        )
        val dto = native.toDto()
        assertEquals(native.candidateId, dto.candidateId)
        assertEquals(native.sessionId, dto.sessionId)
        assertEquals(native.sourceId, dto.sourceId)
        assertEquals(native.locatorUri, dto.locatorUri)
        assertEquals(native.widthPx?.toLong(), dto.widthPx)
        assertEquals(native.heightPx?.toLong(), dto.heightPx)
        assertEquals(native.sizeBytes, dto.sizeBytes)
        assertEquals(native.sha256, dto.sha256)
        assertEquals(EvidenceTier.E1MEDIA_STORE_TRASHED, dto.evidenceTier)
        assertEquals(RecoveryClass.VERIFIED_DELETED, dto.recoveryClass)
        assertEquals(RestorationEligibility.ELIGIBLE_REDUNDANT, dto.restorationEligibility)
    }

    @Test
    fun multiFileCandidateMappingPreservesCategoryFacts() {
        val native = TestFixtures.candidate(
            category = app.photorecovery.photo_recovery.engine.model.FileCategory.VIDEO,
            fileFormat = app.photorecovery.photo_recovery.engine.model.FileFormat.MP4,
            mimeType = "video/mp4",
            durationMs = 125_000L,
            pageCount = null,
            hashVerificationState =
                app.photorecovery.photo_recovery.engine.model.HashVerificationState.NOT_AVAILABLE,
            previewAvailable = false,
        ).copy(encrypted = true)
        val dto = native.toDto()
        assertEquals(FileCategory.VIDEO, dto.category)
        assertEquals(FileFormat.MP4, dto.fileFormat)
        assertEquals("video/mp4", dto.mimeType)
        assertEquals(125_000L, dto.durationMs)
        assertEquals(null, dto.pageCount)
        assertEquals(HashVerificationState.NOT_AVAILABLE, dto.hashVerificationState)
        assertEquals(false, dto.previewAvailable)
        assertEquals(true, dto.encrypted)
    }

    @Test
    fun fileFormatMappingCoversAllEntriesDistinctly() {
        val entries =
            app.photorecovery.photo_recovery.engine.model.FileFormat.entries
        val mapped = entries.map { it.toDto() }
        assertEquals(entries.size, mapped.toSet().size)
        assertEquals(
            FileFormat.THREE_GP,
            app.photorecovery.photo_recovery.engine.model.FileFormat.THREE_GP.toDto(),
        )
        assertEquals(
            FileFormat.SEVEN_ZIP,
            app.photorecovery.photo_recovery.engine.model.FileFormat.SEVEN_ZIP.toDto(),
        )
    }

    @Test
    fun embeddedCandidateMappingPreservesContainerFields() {
        val native = TestFixtures.candidate(
            locatorKind = app.photorecovery.photo_recovery.engine.model.LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "content://media/external/images/media/9",
            containerOffset = 128L,
            containerLength = 4096L,
        )
        val dto = native.toDto()
        assertEquals(LocatorKind.EMBEDDED_IN_CONTAINER, dto.locatorKind)
        assertEquals(native.hostLocatorUri, dto.hostLocatorUri)
        assertEquals(128L, dto.containerOffset)
        assertEquals(4096L, dto.containerLength)
    }

    @Test
    fun snapshotMappingPreservesContractAndAccess() {
        val snapshot = TestFixtures.snapshot(
            sdkInt = 34,
            photoAccess = NativePhotoAccessState.SELECTED_ACCESS,
        )
        val dto = snapshot.toDto()
        assertEquals(RECOVERY_CONTRACT_VERSION.toLong(), dto.contractVersion)
        assertEquals(34L, dto.sdkInt)
        assertEquals(PhotoAccessState.SELECTED_ACCESS, dto.photoAccess)
        assertEquals(true, dto.mediaStoreTrashSupported)
        assertEquals(false, dto.allFilesAccessGranted)
        assertEquals(1, dto.sources.size)
        assertTrue(dto.sources.first().sourceId == "src-a")
    }

    @Test
    fun snapshotMappingPreservesCategoryAccess() {
        val snapshot = TestFixtures.snapshot().copy(
            categoryAccess = listOf(
                app.photorecovery.photo_recovery.engine.model.CategoryAccess(
                    category = app.photorecovery.photo_recovery.engine.model.FileCategory.PHOTO,
                    status =
                        app.photorecovery.photo_recovery.engine.model.CapabilityStatus.AVAILABLE,
                    engineImplemented = true,
                ),
                app.photorecovery.photo_recovery.engine.model.CategoryAccess(
                    category = app.photorecovery.photo_recovery.engine.model.FileCategory.VIDEO,
                    status = app.photorecovery.photo_recovery.engine.model.CapabilityStatus.DENIED,
                    reasonCode = "video_access_denied",
                    engineImplemented = true,
                ),
            ),
            safAccess = app.photorecovery.photo_recovery.engine.model.PlaneAccess(
                app.photorecovery.photo_recovery.engine.model.CapabilityStatus.DENIED,
                "no_saf_grant",
            ),
            removableAccess = app.photorecovery.photo_recovery.engine.model.PlaneAccess(
                app.photorecovery.photo_recovery.engine.model.CapabilityStatus.UNMOUNTED,
                "no_removable_volume",
            ),
        )
        val dto = snapshot.toDto()
        assertEquals(2, dto.categoryAccess.size)
        assertEquals(FileCategory.PHOTO, dto.categoryAccess[0].category)
        assertEquals(true, dto.categoryAccess[0].engineImplemented)
        assertEquals(FileCategory.VIDEO, dto.categoryAccess[1].category)
        assertEquals(
            CapabilityStatus.DENIED,
            dto.categoryAccess[1].status,
        )
        assertEquals(true, dto.categoryAccess[1].engineImplemented)
        assertEquals(CapabilityStatus.DENIED, dto.safAccess.status)
        assertEquals(CapabilityStatus.UNMOUNTED, dto.removableAccess.status)
    }

    @Test
    fun scanRequestDtoMapsToNativeRequest() {
        val dto = ScanRequestDto(
            contractVersion = RECOVERY_CONTRACT_VERSION.toLong(),
            sourceIds = listOf("src-a", "src-b"),
            batchSize = 25L,
            maxConcurrency = 2L,
            scope = ScanScope.VIDEO,
            continueIncomplete = true,
        )
        val native = dto.toNative()
        assertEquals(RECOVERY_CONTRACT_VERSION, native.contractVersion)
        assertEquals(setOf("src-a", "src-b"), native.sourceIds)
        assertEquals(25, native.batchSize)
        assertEquals(2, native.maxConcurrency)
        assertEquals(
            app.photorecovery.photo_recovery.engine.model.ScanScope.VIDEO,
            native.scope,
        )
        assertEquals(true, native.continueIncomplete)
    }

    @Test
    fun scanRequestDtoNullSourcesMapToNull() {
        val dto = ScanRequestDto(
            contractVersion = RECOVERY_CONTRACT_VERSION.toLong(),
            sourceIds = null,
            batchSize = 50L,
            maxConcurrency = 0L,
            scope = ScanScope.ALL,
            continueIncomplete = false,
        )
        assertEquals(null, dto.toNative().sourceIds)
        assertEquals(false, dto.toNative().continueIncomplete)
        assertEquals(
            app.photorecovery.photo_recovery.engine.model.ScanScope.ALL,
            dto.toNative().scope,
        )
    }

    @Test
    fun publicationGateCountersMapToOutcomeDto() {
        // Contract v9 (Phase 6): gate refusals are attributed to the
        // emitting source with precise meanings.
        val dto = SourceOutcome(
            sessionId = "session-1",
            sourceId = "src-a",
            status = SourceScanStatus.COMPLETED,
            publicationGateRejections = 5,
            insufficientProvenanceRejections = 2,
            staleCandidateRejections = 3,
        ).toDto()
        assertEquals(5L, dto.publicationGateRejections)
        assertEquals(2L, dto.insufficientProvenanceRejections)
        assertEquals(3L, dto.staleCandidateRejections)
    }

    @Test
    fun publicationGateCountersMapToDiagnosticsDto() {
        val dto = RecoveryDiagnostics(
            sessionId = "session-1",
            state = ScanTerminalState.COMPLETED,
            startedAtEpochMs = 1_000L,
            publicationGateRejections = 4,
            insufficientProvenanceRejections = 1,
            staleCandidateRejections = 1,
        ).toDto()
        assertEquals(4L, dto.publicationGateRejections)
        assertEquals(1L, dto.insufficientProvenanceRejections)
        assertEquals(1L, dto.staleCandidateRejections)
    }

    @Test
    fun phase7ReconciliationCountersMapToDiagnosticsDto() {
        // Contract v10 (Phase 7): session identity/reconciliation
        // accounting maps through with precise meanings.
        val dto = RecoveryDiagnostics(
            sessionId = "session-1",
            state = ScanTerminalState.COMPLETED,
            startedAtEpochMs = 1_000L,
            rawDiscoveries = 40,
            validatedDiscoveries = 31,
            uniquePublishedCandidates = 28,
            repeatedPhysicalDiscoveriesSuppressed = 3,
            exactContentGroupCount = 2,
            identicalContentRetainedCopies = 3,
            categoryConflictsRejected = 1,
            sourceDomainConflicts = 1,
            unresolvedIdentityRelationships = 2,
            candidateUpdates = 1,
        ).toDto()
        assertEquals(40L, dto.rawDiscoveries)
        assertEquals(31L, dto.validatedDiscoveries)
        assertEquals(28L, dto.uniquePublishedCandidates)
        assertEquals(3L, dto.repeatedPhysicalDiscoveriesSuppressed)
        assertEquals(2L, dto.exactContentGroupCount)
        assertEquals(3L, dto.identicalContentRetainedCopies)
        assertEquals(1L, dto.categoryConflictsRejected)
        assertEquals(1L, dto.sourceDomainConflicts)
        assertEquals(2L, dto.unresolvedIdentityRelationships)
        assertEquals(1L, dto.candidateUpdates)
    }
}
