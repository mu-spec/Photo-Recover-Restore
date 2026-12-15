package app.photorecovery.photo_recovery.engine

import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceCapability
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.VolumeState

/**
 * Shared builders for engine unit tests. Defaults always construct a *valid*
 * candidate/snapshot; invariant-violation tests override specific fields.
 */
object TestFixtures {

    val VALID_SHA256: String = "a".repeat(64)
    val OTHER_SHA256: String = "b".repeat(64)

    fun candidate(
        candidateId: String = "cand-1",
        sessionId: String = "session-1",
        sourceId: String = "src-a",
        domain: SourceDomain = SourceDomain.GALLERY_CAMERA,
        volumeId: String = "primary",
        locatorKind: LocatorKind = LocatorKind.MEDIA_STORE_URI,
        locatorUri: String? = "content://media/external/images/media/1",
        hostLocatorUri: String? = null,
        containerOffset: Long? = null,
        containerLength: Long? = null,
        format: ImageFormat = ImageFormat.JPEG,
        widthPx: Int? = 4000,
        heightPx: Int? = 3000,
        sizeBytes: Long? = 2_000_000L,
        capturedAtEpochMs: Long? = 1_700_000_000_000L,
        discoveredAtEpochMs: Long = 1_000L,
        evidenceTier: EvidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        qualityClass: QualityClass = QualityClass.FULL_SIZE,
        existingMediaRelationship: ExistingMediaRelationship =
            ExistingMediaRelationship.NONE,
        sha256: String? = VALID_SHA256,
        perceptualHash: String? = null,
        validationStatus: ValidationStatus = ValidationStatus.PENDING,
        accessibility: CandidateAccessibility = CandidateAccessibility.ACCESSIBLE,
        restorationEligibility: RestorationEligibility =
            RestorationEligibility.ELIGIBLE,
        failureReason: FailureReason = FailureReason.NONE,
        displayName: String? = "IMG_0001.jpg",
        exactDuplicateGroupId: String? = null,
        perceptualGroupId: String? = null,
        recoveryClass: RecoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
        trashExpiresAtEpochMs: Long? = null,
        category: FileCategory = FileCategory.PHOTO,
        fileFormat: FileFormat = FileFormat.UNKNOWN,
        mimeType: String? = null,
        durationMs: Long? = null,
        pageCount: Int? = null,
        hashVerificationState: HashVerificationState =
            HashVerificationState.UNVERIFIED,
        previewAvailable: Boolean = false,
    ): RecoveryCandidate = RecoveryCandidate(
        candidateId = candidateId,
        sessionId = sessionId,
        sourceId = sourceId,
        domain = domain,
        volumeId = volumeId,
        locatorKind = locatorKind,
        locatorUri = locatorUri,
        hostLocatorUri = hostLocatorUri,
        containerOffset = containerOffset,
        containerLength = containerLength,
        format = format,
        widthPx = widthPx,
        heightPx = heightPx,
        sizeBytes = sizeBytes,
        capturedAtEpochMs = capturedAtEpochMs,
        discoveredAtEpochMs = discoveredAtEpochMs,
        evidenceTier = evidenceTier,
        qualityClass = qualityClass,
        existingMediaRelationship = existingMediaRelationship,
        sha256 = sha256,
        perceptualHash = perceptualHash,
        validationStatus = validationStatus,
        accessibility = accessibility,
        restorationEligibility = restorationEligibility,
        failureReason = failureReason,
        displayName = displayName,
        exactDuplicateGroupId = exactDuplicateGroupId,
        perceptualGroupId = perceptualGroupId,
        recoveryClass = recoveryClass,
        trashExpiresAtEpochMs = trashExpiresAtEpochMs,
        category = category,
        fileFormat = fileFormat,
        mimeType = mimeType,
        durationMs = durationMs,
        pageCount = pageCount,
        hashVerificationState = hashVerificationState,
        previewAvailable = previewAvailable,
    )

    fun sourceCapability(
        sourceId: String = "src-a",
        status: CapabilityStatus = CapabilityStatus.AVAILABLE,
        plane: AccessPlane = AccessPlane.MEDIA_STORE,
        reasonCode: String? = null,
    ): SourceCapability = SourceCapability(
        sourceId = sourceId,
        status = status,
        plane = plane,
        reasonCode = reasonCode,
    )

    fun snapshot(
        sdkInt: Int = 34,
        photoAccess: PhotoAccessState = PhotoAccessState.FULL_ACCESS,
        videoAccess: MediaAccessState = MediaAccessState.DENIED,
        audioAccess: MediaAccessState = MediaAccessState.DENIED,
        mediaStoreTrashSupported: Boolean = true,
        allFilesAccessGranted: Boolean = false,
        sources: List<SourceCapability> = listOf(sourceCapability()),
        volumes: List<StorageVolumeInfo> = emptyList(),
    ): CapabilitySnapshot = CapabilitySnapshot(
        sdkInt = sdkInt,
        photoAccess = photoAccess,
        videoAccess = videoAccess,
        audioAccess = audioAccess,
        mediaStoreTrashSupported = mediaStoreTrashSupported,
        allFilesAccessGranted = allFilesAccessGranted,
        sources = sources,
        volumes = volumes,
    )

    fun volume(
        volumeId: String = "primary",
        label: String = "Primary storage",
        isPrimary: Boolean = true,
        isRemovable: Boolean = false,
        isEmulated: Boolean = true,
        state: VolumeState = VolumeState.MOUNTED,
        mediaStoreIndexed: Boolean = true,
        fileSystemReadable: Boolean = false,
        safGranted: Boolean = false,
    ): StorageVolumeInfo = StorageVolumeInfo(
        volumeId = volumeId,
        mediaStoreVolumeName = if (isPrimary) "external_primary" else volumeId,
        label = label,
        isPrimary = isPrimary,
        isRemovable = isRemovable,
        isEmulated = isEmulated,
        state = state,
        mediaStoreIndexed = mediaStoreIndexed,
        fileSystemReadable = fileSystemReadable,
        safGranted = safGranted,
    )
}
