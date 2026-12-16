package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.capability.SafGrant
import app.photorecovery.photo_recovery.engine.coordinator.CandidatePage
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryDiagnostics
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanRequest
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import app.photorecovery.photo_recovery.engine.model.SourceCapability
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.restore.RestoreItemResult
import app.photorecovery.photo_recovery.engine.restore.RestoreReport

import app.photorecovery.photo_recovery.engine.model.CategoryAccess
import app.photorecovery.photo_recovery.engine.model.CategoryCount
import app.photorecovery.photo_recovery.engine.model.FileCategory as NativeFileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat as NativeFileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState as NativeHashVerificationState
import app.photorecovery.photo_recovery.engine.model.PlaneAccess
import app.photorecovery.photo_recovery.engine.model.ScanScope as NativeScanScope
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState as NativePhotoAccessState
import app.photorecovery.photo_recovery.engine.model.MediaAccessState as NativeMediaAccessState
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus as NativeCapabilityStatus
import app.photorecovery.photo_recovery.engine.model.AccessPlane as NativeAccessPlane
import app.photorecovery.photo_recovery.engine.model.VolumeState as NativeVolumeState
import app.photorecovery.photo_recovery.engine.model.SourceDomain as NativeSourceDomain
import app.photorecovery.photo_recovery.engine.model.RecoveryClass as NativeRecoveryClass
import app.photorecovery.photo_recovery.engine.model.EvidenceTier as NativeEvidenceTier
import app.photorecovery.photo_recovery.engine.model.QualityClass as NativeQualityClass
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship as NativeExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.ValidationStatus as NativeValidationStatus
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility as NativeCandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility as NativeRestorationEligibility
import app.photorecovery.photo_recovery.engine.model.RestorationStatus as NativeRestorationStatus
import app.photorecovery.photo_recovery.engine.model.FailureReason as NativeFailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat as NativeImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind as NativeLocatorKind
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState as NativeScanTerminalState
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus as NativeSourceScanStatus

// Exhaustive enum translation (never ordinal-based): native model <-> Pigeon wire.

internal fun NativePhotoAccessState.toDto(): PhotoAccessState = when (this) {
    NativePhotoAccessState.LEGACY_FULL_ACCESS -> PhotoAccessState.LEGACY_FULL_ACCESS
    NativePhotoAccessState.FULL_ACCESS -> PhotoAccessState.FULL_ACCESS
    NativePhotoAccessState.SELECTED_ACCESS -> PhotoAccessState.SELECTED_ACCESS
    NativePhotoAccessState.DENIED -> PhotoAccessState.DENIED
    NativePhotoAccessState.UNSUPPORTED -> PhotoAccessState.UNSUPPORTED
}

internal fun NativeMediaAccessState.toDto(): MediaAccessState = when (this) {
    NativeMediaAccessState.LEGACY_FULL_ACCESS -> MediaAccessState.LEGACY_FULL_ACCESS
    NativeMediaAccessState.FULL_ACCESS -> MediaAccessState.FULL_ACCESS
    NativeMediaAccessState.SELECTED_ACCESS -> MediaAccessState.SELECTED_ACCESS
    NativeMediaAccessState.DENIED -> MediaAccessState.DENIED
    NativeMediaAccessState.UNSUPPORTED -> MediaAccessState.UNSUPPORTED
}

internal fun NativeCapabilityStatus.toDto(): CapabilityStatus = when (this) {
    NativeCapabilityStatus.AVAILABLE -> CapabilityStatus.AVAILABLE
    NativeCapabilityStatus.LIMITED -> CapabilityStatus.LIMITED
    NativeCapabilityStatus.DENIED -> CapabilityStatus.DENIED
    NativeCapabilityStatus.UNSUPPORTED -> CapabilityStatus.UNSUPPORTED
    NativeCapabilityStatus.INACCESSIBLE -> CapabilityStatus.INACCESSIBLE
    NativeCapabilityStatus.UNMOUNTED -> CapabilityStatus.UNMOUNTED
}

internal fun NativeAccessPlane.toDto(): AccessPlane = when (this) {
    NativeAccessPlane.MEDIA_STORE -> AccessPlane.MEDIA_STORE
    NativeAccessPlane.LEGACY_FILE_SYSTEM -> AccessPlane.LEGACY_FILE_SYSTEM
    NativeAccessPlane.SAF -> AccessPlane.SAF
    NativeAccessPlane.ALL_FILES_ACCESS -> AccessPlane.ALL_FILES_ACCESS
    NativeAccessPlane.USB_HOST_MASS_STORAGE -> AccessPlane.USB_HOST_MASS_STORAGE
}

internal fun NativeVolumeState.toDto(): VolumeState = when (this) {
    NativeVolumeState.MOUNTED -> VolumeState.MOUNTED
    NativeVolumeState.MOUNTED_READ_ONLY -> VolumeState.MOUNTED_READ_ONLY
    NativeVolumeState.UNMOUNTED -> VolumeState.UNMOUNTED
    NativeVolumeState.REMOVED -> VolumeState.REMOVED
    NativeVolumeState.CHECKING -> VolumeState.CHECKING
    NativeVolumeState.UNKNOWN -> VolumeState.UNKNOWN
}

internal fun NativeSourceDomain.toDto(): SourceDomain = when (this) {
    NativeSourceDomain.GALLERY_CAMERA -> SourceDomain.GALLERY_CAMERA
    NativeSourceDomain.DOWNLOADS_SAVED -> SourceDomain.DOWNLOADS_SAVED
    NativeSourceDomain.SCREENSHOTS -> SourceDomain.SCREENSHOTS
    NativeSourceDomain.MESSAGING_SHARED -> SourceDomain.MESSAGING_SHARED
    NativeSourceDomain.BACKUP_SHARED -> SourceDomain.BACKUP_SHARED
    NativeSourceDomain.CACHE_THUMBNAILS -> SourceDomain.CACHE_THUMBNAILS
    NativeSourceDomain.SD_CARD_OTHER_STORAGE -> SourceDomain.SD_CARD_OTHER_STORAGE
    NativeSourceDomain.UNKNOWN_SOURCE -> SourceDomain.UNKNOWN_SOURCE
}

internal fun NativeRecoveryClass.toDto(): RecoveryClass = when (this) {
    NativeRecoveryClass.VERIFIED_DELETED -> RecoveryClass.VERIFIED_DELETED
    NativeRecoveryClass.POSSIBLE_SURVIVING_COPY -> RecoveryClass.POSSIBLE_SURVIVING_COPY
    NativeRecoveryClass.CACHED_OR_THUMBNAIL -> RecoveryClass.CACHED_OR_THUMBNAIL
    NativeRecoveryClass.EXISTING_MEDIA -> RecoveryClass.EXISTING_MEDIA
    NativeRecoveryClass.INVALID_OR_IRRELEVANT -> RecoveryClass.INVALID_OR_IRRELEVANT
}

internal fun NativeEvidenceTier.toDto(): EvidenceTier = when (this) {
    NativeEvidenceTier.E1_MEDIA_STORE_TRASHED -> EvidenceTier.E1MEDIA_STORE_TRASHED
    NativeEvidenceTier.E2_OEM_BIN -> EvidenceTier.E2OEM_BIN
    NativeEvidenceTier.E3_SURVIVING_COPY -> EvidenceTier.E3SURVIVING_COPY
    NativeEvidenceTier.E4_THUMBNAIL_QUALITY -> EvidenceTier.E4THUMBNAIL_QUALITY
    NativeEvidenceTier.NONE -> EvidenceTier.NONE
}

internal fun NativeQualityClass.toDto(): QualityClass = when (this) {
    NativeQualityClass.FULL_SIZE -> QualityClass.FULL_SIZE
    NativeQualityClass.THUMBNAIL_SIZE -> QualityClass.THUMBNAIL_SIZE
    NativeQualityClass.UNKNOWN -> QualityClass.UNKNOWN
}

internal fun NativeExistingMediaRelationship.toDto(): ExistingMediaRelationship = when (this) {
    NativeExistingMediaRelationship.NONE -> ExistingMediaRelationship.NONE
    NativeExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS -> ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS
    NativeExistingMediaRelationship.IS_ACTIVE_MEDIA -> ExistingMediaRelationship.IS_ACTIVE_MEDIA
    NativeExistingMediaRelationship.UNKNOWN -> ExistingMediaRelationship.UNKNOWN
}

internal fun NativeValidationStatus.toDto(): ValidationStatus = when (this) {
    NativeValidationStatus.PENDING -> ValidationStatus.PENDING
    NativeValidationStatus.VALID -> ValidationStatus.VALID
    NativeValidationStatus.INVALID_STRUCTURE -> ValidationStatus.INVALID_STRUCTURE
    NativeValidationStatus.DECODE_FAILED -> ValidationStatus.DECODE_FAILED
    NativeValidationStatus.TRUNCATED -> ValidationStatus.TRUNCATED
    NativeValidationStatus.UNSUPPORTED_FORMAT -> ValidationStatus.UNSUPPORTED_FORMAT
}

internal fun NativeCandidateAccessibility.toDto(): CandidateAccessibility = when (this) {
    NativeCandidateAccessibility.ACCESSIBLE -> CandidateAccessibility.ACCESSIBLE
    NativeCandidateAccessibility.INACCESSIBLE -> CandidateAccessibility.INACCESSIBLE
    NativeCandidateAccessibility.PERMISSION_DENIED -> CandidateAccessibility.PERMISSION_DENIED
    NativeCandidateAccessibility.VOLUME_UNMOUNTED -> CandidateAccessibility.VOLUME_UNMOUNTED
    NativeCandidateAccessibility.SOURCE_UNSUPPORTED -> CandidateAccessibility.SOURCE_UNSUPPORTED
}

internal fun NativeRestorationEligibility.toDto(): RestorationEligibility = when (this) {
    NativeRestorationEligibility.ELIGIBLE -> RestorationEligibility.ELIGIBLE
    NativeRestorationEligibility.ELIGIBLE_REDUNDANT -> RestorationEligibility.ELIGIBLE_REDUNDANT
    NativeRestorationEligibility.INELIGIBLE -> RestorationEligibility.INELIGIBLE
}

internal fun NativeRestorationStatus.toDto(): RestorationStatus = when (this) {
    NativeRestorationStatus.NOT_RESTORED -> RestorationStatus.NOT_RESTORED
    NativeRestorationStatus.RESTORED -> RestorationStatus.RESTORED
    NativeRestorationStatus.FAILED -> RestorationStatus.FAILED
    NativeRestorationStatus.SKIPPED -> RestorationStatus.SKIPPED
    NativeRestorationStatus.CANCELLED -> RestorationStatus.CANCELLED
}

internal fun NativeFailureReason.toDto(): FailureReason = when (this) {
    NativeFailureReason.NONE -> FailureReason.NONE
    NativeFailureReason.PERMISSION_DENIED -> FailureReason.PERMISSION_DENIED
    NativeFailureReason.VOLUME_UNMOUNTED -> FailureReason.VOLUME_UNMOUNTED
    NativeFailureReason.SOURCE_FAILED -> FailureReason.SOURCE_FAILED
    NativeFailureReason.INVALID_IMAGE -> FailureReason.INVALID_IMAGE
    NativeFailureReason.DECODE_FAILED -> FailureReason.DECODE_FAILED
    NativeFailureReason.IO_ERROR -> FailureReason.IO_ERROR
    NativeFailureReason.STALE_CANDIDATE -> FailureReason.STALE_CANDIDATE
    NativeFailureReason.HASH_MISMATCH -> FailureReason.HASH_MISMATCH
    NativeFailureReason.USER_CANCELLED -> FailureReason.USER_CANCELLED
    NativeFailureReason.RESTORATION_UNAVAILABLE -> FailureReason.RESTORATION_UNAVAILABLE
    NativeFailureReason.INSUFFICIENT_SPACE -> FailureReason.INSUFFICIENT_SPACE
    NativeFailureReason.DESTINATION_UNAVAILABLE -> FailureReason.DESTINATION_UNAVAILABLE
    NativeFailureReason.SOURCE_CHANGED -> FailureReason.SOURCE_CHANGED
    NativeFailureReason.INTEGRITY_VERIFICATION_FAILED ->
        FailureReason.INTEGRITY_VERIFICATION_FAILED
    NativeFailureReason.UNKNOWN -> FailureReason.UNKNOWN
}

internal fun NativeImageFormat.toDto(): ImageFormat = when (this) {
    NativeImageFormat.JPEG -> ImageFormat.JPEG
    NativeImageFormat.PNG -> ImageFormat.PNG
    NativeImageFormat.WEBP -> ImageFormat.WEBP
    NativeImageFormat.HEIF -> ImageFormat.HEIF
    NativeImageFormat.AVIF -> ImageFormat.AVIF
    NativeImageFormat.GIF -> ImageFormat.GIF
    NativeImageFormat.UNKNOWN -> ImageFormat.UNKNOWN
}

internal fun NativeLocatorKind.toDto(): LocatorKind = when (this) {
    NativeLocatorKind.MEDIA_STORE_URI -> LocatorKind.MEDIA_STORE_URI
    NativeLocatorKind.FILE_PATH -> LocatorKind.FILE_PATH
    NativeLocatorKind.SAF_URI -> LocatorKind.SAF_URI
    NativeLocatorKind.EMBEDDED_IN_CONTAINER -> LocatorKind.EMBEDDED_IN_CONTAINER
    NativeLocatorKind.EXIF_THUMBNAIL_OF_HOST -> LocatorKind.EXIF_THUMBNAIL_OF_HOST
}

internal fun NativeScanTerminalState.toDto(): ScanTerminalState = when (this) {
    NativeScanTerminalState.RUNNING -> ScanTerminalState.RUNNING
    NativeScanTerminalState.COMPLETED -> ScanTerminalState.COMPLETED
    NativeScanTerminalState.PARTIAL -> ScanTerminalState.PARTIAL
    NativeScanTerminalState.CANCELLED -> ScanTerminalState.CANCELLED
    NativeScanTerminalState.FAILED -> ScanTerminalState.FAILED
}

internal fun NativeFileCategory.toDto(): FileCategory = when (this) {
    NativeFileCategory.PHOTO -> FileCategory.PHOTO
    NativeFileCategory.VIDEO -> FileCategory.VIDEO
    NativeFileCategory.AUDIO -> FileCategory.AUDIO
    NativeFileCategory.DOCUMENT -> FileCategory.DOCUMENT
    NativeFileCategory.ARCHIVE -> FileCategory.ARCHIVE
    NativeFileCategory.OTHER -> FileCategory.OTHER
}

internal fun NativeFileFormat.toDto(): FileFormat = when (this) {
    NativeFileFormat.UNKNOWN -> FileFormat.UNKNOWN
    NativeFileFormat.JPEG -> FileFormat.JPEG
    NativeFileFormat.PNG -> FileFormat.PNG
    NativeFileFormat.WEBP -> FileFormat.WEBP
    NativeFileFormat.HEIF -> FileFormat.HEIF
    NativeFileFormat.AVIF -> FileFormat.AVIF
    NativeFileFormat.GIF -> FileFormat.GIF
    NativeFileFormat.MP4 -> FileFormat.MP4
    NativeFileFormat.MOV -> FileFormat.MOV
    NativeFileFormat.MKV -> FileFormat.MKV
    NativeFileFormat.AVI -> FileFormat.AVI
    NativeFileFormat.WEBM -> FileFormat.WEBM
    NativeFileFormat.THREE_GP -> FileFormat.THREE_GP
    NativeFileFormat.MP3 -> FileFormat.MP3
    NativeFileFormat.WAV -> FileFormat.WAV
    NativeFileFormat.AAC -> FileFormat.AAC
    NativeFileFormat.M4A -> FileFormat.M4A
    NativeFileFormat.FLAC -> FileFormat.FLAC
    NativeFileFormat.OGG -> FileFormat.OGG
    NativeFileFormat.AMR -> FileFormat.AMR
    NativeFileFormat.AWB -> FileFormat.AWB
    NativeFileFormat.PDF -> FileFormat.PDF
    NativeFileFormat.DOC -> FileFormat.DOC
    NativeFileFormat.DOCX -> FileFormat.DOCX
    NativeFileFormat.XLS -> FileFormat.XLS
    NativeFileFormat.XLSX -> FileFormat.XLSX
    NativeFileFormat.PPT -> FileFormat.PPT
    NativeFileFormat.PPTX -> FileFormat.PPTX
    NativeFileFormat.TXT -> FileFormat.TXT
    NativeFileFormat.CSV -> FileFormat.CSV
    NativeFileFormat.RTF -> FileFormat.RTF
    NativeFileFormat.ODT -> FileFormat.ODT
    NativeFileFormat.ODS -> FileFormat.ODS
    NativeFileFormat.ODP -> FileFormat.ODP
    NativeFileFormat.ZIP -> FileFormat.ZIP
    NativeFileFormat.RAR -> FileFormat.RAR
    NativeFileFormat.SEVEN_ZIP -> FileFormat.SEVEN_ZIP
    NativeFileFormat.OTHER -> FileFormat.OTHER
}

internal fun NativeScanScope.toDto(): ScanScope = when (this) {
    NativeScanScope.ALL -> ScanScope.ALL
    NativeScanScope.PHOTO -> ScanScope.PHOTO
    NativeScanScope.VIDEO -> ScanScope.VIDEO
    NativeScanScope.AUDIO -> ScanScope.AUDIO
    NativeScanScope.DOCUMENT -> ScanScope.DOCUMENT
    NativeScanScope.OTHER -> ScanScope.OTHER
}

internal fun ScanScope.fromDto(): NativeScanScope = when (this) {
    ScanScope.ALL -> NativeScanScope.ALL
    ScanScope.PHOTO -> NativeScanScope.PHOTO
    ScanScope.VIDEO -> NativeScanScope.VIDEO
    ScanScope.AUDIO -> NativeScanScope.AUDIO
    ScanScope.DOCUMENT -> NativeScanScope.DOCUMENT
    ScanScope.OTHER -> NativeScanScope.OTHER
}

internal fun NativeHashVerificationState.toDto(): HashVerificationState =
    when (this) {
        NativeHashVerificationState.UNVERIFIED -> HashVerificationState.UNVERIFIED
        NativeHashVerificationState.VERIFIED -> HashVerificationState.VERIFIED
        NativeHashVerificationState.MISMATCH -> HashVerificationState.MISMATCH
        NativeHashVerificationState.NOT_AVAILABLE ->
            HashVerificationState.NOT_AVAILABLE
        NativeHashVerificationState.DEFERRED -> HashVerificationState.DEFERRED
    }

internal fun NativeSourceScanStatus.toDto(): SourceScanStatus = when (this) {
    NativeSourceScanStatus.COMPLETED -> SourceScanStatus.COMPLETED
    NativeSourceScanStatus.FAILED -> SourceScanStatus.FAILED
    NativeSourceScanStatus.SKIPPED_NOT_AUTHORISED -> SourceScanStatus.SKIPPED_NOT_AUTHORISED
    NativeSourceScanStatus.SKIPPED_UNMOUNTED -> SourceScanStatus.SKIPPED_UNMOUNTED
    NativeSourceScanStatus.CANCELLED -> SourceScanStatus.CANCELLED
}

internal fun RecoveryCandidate.toDto(): CandidateDto = CandidateDto(
    candidateId = candidateId,
    sessionId = sessionId,
    sourceId = sourceId,
    domain = domain.toDto(),
    volumeId = volumeId,
    locatorKind = locatorKind.toDto(),
    locatorUri = locatorUri,
    hostLocatorUri = hostLocatorUri,
    containerOffset = containerOffset,
    containerLength = containerLength,
    format = format.toDto(),
    widthPx = widthPx?.toLong(),
    heightPx = heightPx?.toLong(),
    sizeBytes = sizeBytes,
    capturedAtEpochMs = capturedAtEpochMs,
    discoveredAtEpochMs = discoveredAtEpochMs,
    evidenceTier = evidenceTier.toDto(),
    qualityClass = qualityClass.toDto(),
    existingMediaRelationship = existingMediaRelationship.toDto(),
    sha256 = sha256,
    perceptualHash = perceptualHash,
    validationStatus = validationStatus.toDto(),
    accessibility = accessibility.toDto(),
    restorationEligibility = restorationEligibility.toDto(),
    restorationStatus = restorationStatus.toDto(),
    failureReason = failureReason.toDto(),
    recoveryClass = recoveryClass.toDto(),
    displayName = displayName,
    exactDuplicateGroupId = exactDuplicateGroupId,
    perceptualGroupId = perceptualGroupId,
    trashExpiresAtEpochMs = trashExpiresAtEpochMs,
    category = category.toDto(),
    fileFormat = fileFormat.toDto(),
    mimeType = mimeType,
    durationMs = durationMs,
    pageCount = pageCount?.toLong(),
    hashVerificationState = hashVerificationState.toDto(),
    previewAvailable = previewAvailable,
    encrypted = encrypted,
)

internal fun StorageVolumeInfo.toDto(): VolumeInfoDto = VolumeInfoDto(
    volumeId = volumeId,
    mediaStoreVolumeName = mediaStoreVolumeName,
    label = label,
    isPrimary = isPrimary,
    isRemovable = isRemovable,
    isEmulated = isEmulated,
    state = state.toDto(),
    mediaStoreIndexed = mediaStoreIndexed,
    fileSystemReadable = fileSystemReadable,
    safGranted = safGranted,
)

internal fun SourceCapability.toDto(): SourceCapabilityDto = SourceCapabilityDto(
    sourceId = sourceId,
    status = status.toDto(),
    plane = plane.toDto(),
    reasonCode = reasonCode,
)

internal fun CategoryAccess.toDto(): CategoryAccessDto = CategoryAccessDto(
    category = category.toDto(),
    status = status.toDto(),
    reasonCode = reasonCode,
    engineImplemented = engineImplemented,
)

internal fun PlaneAccess.toDto(): PlaneAccessDto = PlaneAccessDto(
    status = status.toDto(),
    reasonCode = reasonCode,
)

internal fun CategoryCount.toDto(): CategoryCountDto = CategoryCountDto(
    category = category.toDto(),
    published = published.toLong(),
    verifiedDeleted = verifiedDeleted.toLong(),
)

internal fun CapabilitySnapshot.toDto(): CapabilitySnapshotDto = CapabilitySnapshotDto(
    contractVersion = contractVersion.toLong(),
    sdkInt = sdkInt.toLong(),
    photoAccess = photoAccess.toDto(),
    videoAccess = videoAccess.toDto(),
    audioAccess = audioAccess.toDto(),
    mediaStoreTrashSupported = mediaStoreTrashSupported,
    allFilesAccessGranted = allFilesAccessGranted,
    sources = sources.map { it.toDto() },
    volumes = volumes.map { it.toDto() },
    categoryAccess = categoryAccess.map { it.toDto() },
    safAccess = safAccess.toDto(),
    removableAccess = removableAccess.toDto(),
)

internal fun SourceOutcome.toDto(): SourceOutcomeDto = SourceOutcomeDto(
    sessionId = sessionId,
    sourceId = sourceId,
    status = status.toDto(),
    candidatesEmitted = candidatesEmitted.toLong(),
    failureReason = failureReason.toDto(),
    detailCode = detailCode,
    recordsInspected = recordsInspected.toLong(),
    verifiedDeletedCandidates = verifiedDeletedCandidates.toLong(),
    rejectedOrdinaryPhotos = rejectedOrdinaryPhotos.toLong(),
    identicalContentExtraCopies = identicalContentExtraCopies.toLong(),
    invalidOrInaccessibleCount = invalidOrInaccessibleCount.toLong(),
        survivingCopiesValidated = survivingCopiesValidated.toLong(),
        thumbnailArtifactsValidated = thumbnailArtifactsValidated.toLong(),
        hiddenArtifactsValidated = hiddenArtifactsValidated.toLong(),
        identityDuplicatesSuppressed = identityDuplicatesSuppressed.toLong(),
        activeMediaExcluded = activeMediaExcluded.toLong(),
        filteredIrrelevantCount = filteredIrrelevantCount.toLong(),
        locationsInaccessible = locationsInaccessible.toLong(),
        directoriesInspected = directoriesInspected.toLong(),
        containersDiscovered = containersDiscovered.toLong(),
        containersInspected = containersInspected.toLong(),
        bytesScanned = bytesScanned,
        signatureMatches = signatureMatches.toLong(),
        structurallyValidSegments = structurallyValidSegments.toLong(),
        invalidSegments = invalidSegments.toLong(),
        truncatedSegments = truncatedSegments.toLong(),
        embeddedImagesValidated = embeddedImagesValidated.toLong(),
        embeddedThumbnailsValidated = embeddedThumbnailsValidated.toLong(),
        activeComparisonBudgetExhausted = activeComparisonBudgetExhausted.toLong(),
        budgetLimitEvents = budgetLimitEvents.toLong(),
        deferredHashCount = deferredHashCount.toLong(),
        messagingArtifactsValidated = messagingArtifactsValidated.toLong(),
        backupArtifactsValidated = backupArtifactsValidated.toLong(),
        removableVolumeFilesInspected = removableVolumeFilesInspected.toLong(),
        encryptedFileCount = encryptedFileCount.toLong(),
        publicationGateRejections = publicationGateRejections.toLong(),
        insufficientProvenanceRejections = insufficientProvenanceRejections.toLong(),
        staleCandidateRejections = staleCandidateRejections.toLong(),
        unsupportedFormatCount = unsupportedFormatCount.toLong(),

)

internal fun ScanProgressEvent.toDto(): ScanProgressDto = ScanProgressDto(
    sessionId = sessionId,
    sourceId = sourceId,
    itemsScanned = itemsScanned.toLong(),
    candidatesFound = candidatesFound.toLong(),
    messageCode = messageCode,
)

internal fun ScanTerminatedEvent.toDto(): ScanTerminatedDto = ScanTerminatedDto(
    sessionId = sessionId,
    state = state.toDto(),
    totalCandidates = totalCandidates.toLong(),
    sources = sources.map { it.toDto() },
    failureReason = failureReason.toDto(),
    detailCode = detailCode,
    recordsInspected = recordsInspected.toLong(),
    verifiedDeletedCandidates = verifiedDeletedCandidates.toLong(),
    rejectedOrdinaryPhotos = rejectedOrdinaryPhotos.toLong(),
    identicalContentExtraCopies = identicalContentExtraCopies.toLong(),
    invalidOrInaccessibleCount = invalidOrInaccessibleCount.toLong(),
    publishedCandidates = publishedCandidates.toLong(),
    restorationVerifiedCount = restorationVerifiedCount.toLong(),
    restorationFailedCount = restorationFailedCount.toLong(),
    restoreOutcomeCounts = restoreOutcomeCounts.toMutableMap(),
    performanceCounts = performanceCounts.toMutableMap(),
    categoryCounts = categoryCounts.map { it.toDto() },
        survivingCopiesValidated = survivingCopiesValidated.toLong(),
        thumbnailArtifactsValidated = thumbnailArtifactsValidated.toLong(),
        hiddenArtifactsValidated = hiddenArtifactsValidated.toLong(),
        identityDuplicatesSuppressed = identityDuplicatesSuppressed.toLong(),
        activeMediaExcluded = activeMediaExcluded.toLong(),
        filteredIrrelevantCount = filteredIrrelevantCount.toLong(),
        locationsInaccessible = locationsInaccessible.toLong(),
        directoriesInspected = directoriesInspected.toLong(),
        containersDiscovered = containersDiscovered.toLong(),
        containersInspected = containersInspected.toLong(),
        bytesScanned = bytesScanned,
        signatureMatches = signatureMatches.toLong(),
        structurallyValidSegments = structurallyValidSegments.toLong(),
        invalidSegments = invalidSegments.toLong(),
        truncatedSegments = truncatedSegments.toLong(),
        embeddedImagesValidated = embeddedImagesValidated.toLong(),
        embeddedThumbnailsValidated = embeddedThumbnailsValidated.toLong(),
        activeComparisonBudgetExhausted = activeComparisonBudgetExhausted.toLong(),
        budgetLimitEvents = budgetLimitEvents.toLong(),
        deferredHashCount = deferredHashCount.toLong(),
        verifiedHashCount = verifiedHashCount.toLong(),
        messagingArtifactsValidated = messagingArtifactsValidated.toLong(),
        backupArtifactsValidated = backupArtifactsValidated.toLong(),
        removableVolumeFilesInspected = removableVolumeFilesInspected.toLong(),
        encryptedFileCount = encryptedFileCount.toLong(),
        publicationGateRejections = publicationGateRejections.toLong(),
        insufficientProvenanceRejections = insufficientProvenanceRejections.toLong(),
        staleCandidateRejections = staleCandidateRejections.toLong(),
        unsupportedFormatCount = unsupportedFormatCount.toLong(),
        rawDiscoveries = rawDiscoveries.toLong(),
        validatedDiscoveries = validatedDiscoveries.toLong(),
        uniquePublishedCandidates = uniquePublishedCandidates.toLong(),
        repeatedPhysicalDiscoveriesSuppressed =
            repeatedPhysicalDiscoveriesSuppressed.toLong(),
        exactContentGroupCount = exactContentGroupCount.toLong(),
        identicalContentRetainedCopies =
            identicalContentRetainedCopies.toLong(),
        categoryConflictsRejected = categoryConflictsRejected.toLong(),
        sourceDomainConflicts = sourceDomainConflicts.toLong(),
        unresolvedIdentityRelationships =
            unresolvedIdentityRelationships.toLong(),
        candidateUpdates = candidateUpdates.toLong(),

)

internal fun RecoveryDiagnostics.toDto(): DiagnosticsDto = DiagnosticsDto(
    sessionId = sessionId,
    contractVersion = contractVersion.toLong(),
    state = state.toDto(),
    totalCandidates = totalCandidates.toLong(),
    progressEventsDropped = progressEventsDropped,
    candidateBatchesDropped = candidateBatchesDropped,
    elapsedMs = elapsedMs,
    sources = sources.map { it.toDto() },
    failureReason = failureReason.toDto(),
    detailCode = detailCode,
    recordsInspected = recordsInspected.toLong(),
    verifiedDeletedCandidates = verifiedDeletedCandidates.toLong(),
    rejectedOrdinaryPhotos = rejectedOrdinaryPhotos.toLong(),
    identicalContentExtraCopies = identicalContentExtraCopies.toLong(),
    invalidOrInaccessibleCount = invalidOrInaccessibleCount.toLong(),
    publishedCandidates = publishedCandidates.toLong(),
    restorationVerifiedCount = restorationVerifiedCount.toLong(),
    restorationFailedCount = restorationFailedCount.toLong(),
    restoreOutcomeCounts = restoreOutcomeCounts.toMutableMap(),
    performanceCounts = performanceCounts.toMutableMap(),
    categoryCounts = categoryCounts.map { it.toDto() },
        survivingCopiesValidated = survivingCopiesValidated.toLong(),
        thumbnailArtifactsValidated = thumbnailArtifactsValidated.toLong(),
        hiddenArtifactsValidated = hiddenArtifactsValidated.toLong(),
        identityDuplicatesSuppressed = identityDuplicatesSuppressed.toLong(),
        activeMediaExcluded = activeMediaExcluded.toLong(),
        filteredIrrelevantCount = filteredIrrelevantCount.toLong(),
        locationsInaccessible = locationsInaccessible.toLong(),
        directoriesInspected = directoriesInspected.toLong(),
        containersDiscovered = containersDiscovered.toLong(),
        containersInspected = containersInspected.toLong(),
        bytesScanned = bytesScanned,
        signatureMatches = signatureMatches.toLong(),
        structurallyValidSegments = structurallyValidSegments.toLong(),
        invalidSegments = invalidSegments.toLong(),
        truncatedSegments = truncatedSegments.toLong(),
        embeddedImagesValidated = embeddedImagesValidated.toLong(),
        embeddedThumbnailsValidated = embeddedThumbnailsValidated.toLong(),
        activeComparisonBudgetExhausted = activeComparisonBudgetExhausted.toLong(),
        budgetLimitEvents = budgetLimitEvents.toLong(),
        deferredHashCount = deferredHashCount.toLong(),
        verifiedHashCount = verifiedHashCount.toLong(),
        messagingArtifactsValidated = messagingArtifactsValidated.toLong(),
        backupArtifactsValidated = backupArtifactsValidated.toLong(),
        removableVolumeFilesInspected = removableVolumeFilesInspected.toLong(),
        encryptedFileCount = encryptedFileCount.toLong(),
        publicationGateRejections = publicationGateRejections.toLong(),
        insufficientProvenanceRejections = insufficientProvenanceRejections.toLong(),
        staleCandidateRejections = staleCandidateRejections.toLong(),
        unsupportedFormatCount = unsupportedFormatCount.toLong(),
        rawDiscoveries = rawDiscoveries.toLong(),
        validatedDiscoveries = validatedDiscoveries.toLong(),
        uniquePublishedCandidates = uniquePublishedCandidates.toLong(),
        repeatedPhysicalDiscoveriesSuppressed =
            repeatedPhysicalDiscoveriesSuppressed.toLong(),
        exactContentGroupCount = exactContentGroupCount.toLong(),
        identicalContentRetainedCopies =
            identicalContentRetainedCopies.toLong(),
        categoryConflictsRejected = categoryConflictsRejected.toLong(),
        sourceDomainConflicts = sourceDomainConflicts.toLong(),
        unresolvedIdentityRelationships =
            unresolvedIdentityRelationships.toLong(),
        candidateUpdates = candidateUpdates.toLong(),

)

internal fun CandidatePage.toDto(): CandidatePageDto = CandidatePageDto(
    sessionId = sessionId,
    totalMatching = totalMatching.toLong(),
    offset = offset.toLong(),
    candidates = candidates.map { it.toDto() },
    hasMore = hasMore,
)

internal fun SafGrant.toDto(): SafGrantDto = SafGrantDto(
    treeUri = treeUri,
    volumeId = volumeId,
)

internal fun RestoreItemResult.toDto(): RestoreItemResultDto = RestoreItemResultDto(
    candidateId = candidateId,
    status = status.toDto(),
    failureReason = failureReason.toDto(),
    destinationUri = destinationUri,
    savedFileName = savedFileName,
    hashVerificationState = hashVerificationState.toDto(),
    restorationMethod = when (restorationMethod) {
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.NONE ->
            "none"
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.ORIGINAL_LOCATION ->
            "originalLocation"
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.RECOVERED_COPY ->
            "recoveredCopy"
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.THUMBNAIL_COPY ->
            "thumbnailCopy"
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.CACHE_COPY ->
            "cacheCopy"
        app.photorecovery.photo_recovery.engine.model.RestorationMethod.EMBEDDED_EXTRACTION ->
            "embeddedExtraction"
    },
    stage = stage.name.lowercase(),
    bytesTransferred = bytesTransferred,
)

internal fun RestoreReport.toDto(): RestoreReportDto = RestoreReportDto(
    restoredCount = restoredCount.toLong(),
    failedCount = failedCount.toLong(),
    skippedCount = skippedCount.toLong(),
    items = items.map { it.toDto() },
)

internal fun app.photorecovery.photo_recovery.engine.preview.PreviewOutcome.toDto(): CandidatePreviewDto =
    CandidatePreviewDto(
        candidateId = candidateId,
        available = available,
        filePath = filePath,
        widthPx = widthPx?.toLong(),
        heightPx = heightPx?.toLong(),
        reasonCode = reasonCode,
    )

internal fun ScanRequestDto.toNative(): ScanRequest = ScanRequest(
    contractVersion = contractVersion.toInt(),
    sourceIds = sourceIds?.toSet(),
    batchSize = batchSize.toInt(),
    maxConcurrency = maxConcurrency.toInt(),
    scope = scope.fromDto(),
    continueIncomplete = continueIncomplete,
)
