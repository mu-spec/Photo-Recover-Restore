package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.EvidenceTier as NativeEvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason as NativeFailureReason
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState as NativePhotoAccessState
import app.photorecovery.photo_recovery.engine.model.RECOVERY_CONTRACT_VERSION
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
    fun contractVersionIsOne() {
        assertEquals(1, RECOVERY_CONTRACT_VERSION)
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
        assertEquals(native.widthPx, dto.widthPx)
        assertEquals(native.heightPx, dto.heightPx)
        assertEquals(native.sizeBytes, dto.sizeBytes)
        assertEquals(native.sha256, dto.sha256)
        assertEquals(EvidenceTier.E1MEDIA_STORE_TRASHED, dto.evidenceTier)
        assertEquals(RecoveryClass.VERIFIED_DELETED, dto.recoveryClass)
        assertEquals(RestorationEligibility.ELIGIBLE_REDUNDANT, dto.restorationEligibility)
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
        assertEquals(RECOVERY_CONTRACT_VERSION, dto.contractVersion)
        assertEquals(34, dto.sdkInt)
        assertEquals(PhotoAccessState.SELECTED_ACCESS, dto.photoAccess)
        assertEquals(true, dto.mediaStoreTrashSupported)
        assertEquals(false, dto.allFilesAccessGranted)
        assertEquals(1, dto.sources.size)
        assertTrue(dto.sources.first().sourceId == "src-a")
    }

    @Test
    fun scanRequestDtoMapsToNativeRequest() {
        val dto = ScanRequestDto(
            contractVersion = RECOVERY_CONTRACT_VERSION,
            sourceIds = listOf("src-a", "src-b"),
            batchSize = 25,
            maxConcurrency = 2,
        )
        val native = dto.toNative()
        assertEquals(RECOVERY_CONTRACT_VERSION, native.contractVersion)
        assertEquals(setOf("src-a", "src-b"), native.sourceIds)
        assertEquals(25, native.batchSize)
        assertEquals(2, native.maxConcurrency)
    }

    @Test
    fun scanRequestDtoNullSourcesMapToNull() {
        val dto = ScanRequestDto(
            contractVersion = RECOVERY_CONTRACT_VERSION,
            sourceIds = null,
            batchSize = 50,
            maxConcurrency = 0,
        )
        assertEquals(null, dto.toNative().sourceIds)
    }
}
