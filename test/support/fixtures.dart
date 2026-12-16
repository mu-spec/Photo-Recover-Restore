// Shared builders for Phase 1 Dart tests.
//
// Domain builders keep controller tests free of DTO noise; bridge builders
// construct generated DTOs with valid defaults for mapping/service tests.
// (Not a *_test.dart file: imported, never run directly.)
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

const String kSessionId = 'session-1';
const String kSourceId = 'src-a';

domain.RecoveryCandidate domainCandidate({
  String candidateId = 'cand-1',
  String sessionId = kSessionId,
  String sourceId = kSourceId,
  String? sha256,
  domain.FileCategory category = domain.FileCategory.photo,
  domain.FileFormat fileFormat = domain.FileFormat.jpeg,
  domain.SourceDomain domainValue = domain.SourceDomain.galleryCamera,
  domain.RecoveryClass recoveryClass =
      domain.RecoveryClass.possibleSurvivingCopy,
  domain.EvidenceTier evidenceTier = domain.EvidenceTier.e3SurvivingCopy,
  domain.RestorationEligibility restorationEligibility =
      domain.RestorationEligibility.eligible,
  domain.ValidationStatus validationStatus = domain.ValidationStatus.valid,
  String? displayName,
  int? trashExpiresAtEpochMs,
  domain.ExistingMediaRelationship existingMediaRelationship =
      domain.ExistingMediaRelationship.none,
  domain.QualityClass qualityClass = domain.QualityClass.fullSize,
  int widthPx = 4000,
  int heightPx = 3000,
  domain.LocatorKind locatorKind = domain.LocatorKind.mediaStoreUri,
  String? locatorUri = 'content://media/external/images/media/1',
  String? hostLocatorUri,
  int? containerOffset,
  int? containerLength,
  int? durationMs,
  int? pageCount,
  bool encrypted = false,
  // Phase 7 (v10): native canonical verified-content group + hash state.
  String? exactDuplicateGroupId,
  domain.HashVerificationState hashVerificationState =
      domain.HashVerificationState.verified,
}) {
  return domain.RecoveryCandidate(
    candidateId: candidateId,
    sessionId: sessionId,
    sourceId: sourceId,
    domain: domainValue,
    volumeId: 'primary',
    locatorKind: locatorKind,
    locatorUri: locatorUri,
    hostLocatorUri: hostLocatorUri,
    containerOffset: containerOffset,
    containerLength: containerLength,
    format: domain.ImageFormat.jpeg,
    widthPx: widthPx,
    heightPx: heightPx,
    sizeBytes: 2000000,
    discoveredAtEpochMs: 1000,
    evidenceTier: evidenceTier,
    qualityClass: qualityClass,
    existingMediaRelationship: existingMediaRelationship,
    sha256: sha256 ?? 'a' * 64,
    validationStatus: validationStatus,
    accessibility: domain.CandidateAccessibility.accessible,
    restorationEligibility: restorationEligibility,
    restorationStatus: domain.RestorationStatus.notRestored,
    failureReason: domain.FailureReason.none,
    recoveryClass: recoveryClass,
    displayName: displayName,
    trashExpiresAtEpochMs: trashExpiresAtEpochMs,
    category: category,
    fileFormat: fileFormat,
    mimeType: fileFormat == domain.FileFormat.jpeg ? 'image/jpeg' : null,
    durationMs: durationMs,
    pageCount: pageCount,
    encrypted: encrypted,
    exactDuplicateGroupId: exactDuplicateGroupId ??
        ((sha256 != null &&
                hashVerificationState == domain.HashVerificationState.verified &&
                RegExp(r'^[0-9a-fA-F]{64}$').hasMatch(sha256))
            ? 'sha256:${sha256.toLowerCase()}:2000000'
            : null),
    hashVerificationState: hashVerificationState,
    previewAvailable: true,
  );
}

domain.CapabilitySnapshot domainSnapshot({
  int contractVersion = bridge.recoveryContractVersion,
  domain.PhotoAccessState photoAccess = domain.PhotoAccessState.fullAccess,
  domain.MediaAccessState videoAccess = domain.MediaAccessState.denied,
  domain.MediaAccessState audioAccess = domain.MediaAccessState.denied,
  List<domain.SourceCapability> sources = const [],
  List<domain.VolumeInfo> volumes = const [],
  List<domain.CategoryAccess> categoryAccess = const [],
}) {
  return domain.CapabilitySnapshot(
    contractVersion: contractVersion,
    sdkInt: 34,
    photoAccess: photoAccess,
    videoAccess: videoAccess,
    audioAccess: audioAccess,
    categoryAccess: categoryAccess,
    mediaStoreTrashSupported: true,
    allFilesAccessGranted: false,
    sources: sources,
    volumes: volumes,
  );
}

domain.Diagnostics domainDiagnostics({
  String sessionId = kSessionId,
  domain.ScanTerminalState state = domain.ScanTerminalState.running,
  int totalCandidates = 0,
  domain.FailureReason failureReason = domain.FailureReason.none,
  String? detailCode,
  List<domain.SourceOutcome> sources = const [],
}) {
  return domain.Diagnostics(
    sessionId: sessionId,
    contractVersion: bridge.recoveryContractVersion,
    state: state,
    totalCandidates: totalCandidates,
    progressEventsDropped: 0,
    candidateBatchesDropped: 0,
    elapsedMs: 12,
    sources: sources,
    failureReason: failureReason,
    detailCode: detailCode,
  );
}

bridge.CandidateDto bridgeCandidateDto({
  String candidateId = 'cand-1',
  String sessionId = kSessionId,
  bridge.EvidenceTier evidenceTier = bridge.EvidenceTier.e1MediaStoreTrashed,
  bridge.RecoveryClass recoveryClass = bridge.RecoveryClass.verifiedDeleted,
  bridge.SourceDomain domainValue = bridge.SourceDomain.galleryCamera,
  String? sha256,
  int? trashExpiresAtEpochMs,
  bridge.FileCategory category = bridge.FileCategory.photo,
  bridge.FileFormat fileFormat = bridge.FileFormat.jpeg,
  String? mimeType = 'image/jpeg',
  int? durationMs,
  int? pageCount,
  bridge.HashVerificationState hashVerificationState =
      bridge.HashVerificationState.verified,
  bool previewAvailable = true,
  bool encrypted = false,
}) {
  return bridge.CandidateDto(
    candidateId: candidateId,
    sessionId: sessionId,
    sourceId: kSourceId,
    domain: domainValue,
    volumeId: 'primary',
    locatorKind: bridge.LocatorKind.mediaStoreUri,
    locatorUri: 'content://media/external/images/media/1',
    format: bridge.ImageFormat.jpeg,
    widthPx: 4000,
    heightPx: 3000,
    sizeBytes: 2000000,
    discoveredAtEpochMs: 1000,
    evidenceTier: evidenceTier,
    qualityClass: bridge.QualityClass.fullSize,
    existingMediaRelationship:
        bridge.ExistingMediaRelationship.identicalActiveCopyExists,
    sha256: sha256 ?? 'a' * 64,
    validationStatus: bridge.ValidationStatus.valid,
    accessibility: bridge.CandidateAccessibility.accessible,
    restorationEligibility: bridge.RestorationEligibility.eligibleRedundant,
    restorationStatus: bridge.RestorationStatus.notRestored,
    failureReason: bridge.FailureReason.none,
    recoveryClass: recoveryClass,
    trashExpiresAtEpochMs: trashExpiresAtEpochMs,
    category: category,
    fileFormat: fileFormat,
    mimeType: mimeType,
    durationMs: durationMs,
    pageCount: pageCount,
    hashVerificationState: hashVerificationState,
    previewAvailable: previewAvailable,
    encrypted: encrypted,
  );
}

bridge.CapabilitySnapshotDto bridgeCapabilitiesDto({
  int contractVersion = bridge.recoveryContractVersion,
  bridge.PhotoAccessState photoAccess = bridge.PhotoAccessState.selectedAccess,
  bridge.MediaAccessState videoAccess = bridge.MediaAccessState.denied,
  bridge.MediaAccessState audioAccess = bridge.MediaAccessState.denied,
}) {
  return bridge.CapabilitySnapshotDto(
    contractVersion: contractVersion,
    sdkInt: 34,
    photoAccess: photoAccess,
    videoAccess: videoAccess,
    audioAccess: audioAccess,
    mediaStoreTrashSupported: true,
    allFilesAccessGranted: false,
    sources: [
      bridge.SourceCapabilityDto(
        sourceId: kSourceId,
        status: bridge.CapabilityStatus.limited,
        plane: bridge.AccessPlane.mediaStore,
        reasonCode: 'selected_photos_access',
      ),
    ],
    volumes: [
      bridge.VolumeInfoDto(
        volumeId: 'primary',
        mediaStoreVolumeName: 'external_primary',
        label: 'Primary storage',
        isPrimary: true,
        isRemovable: false,
        isEmulated: true,
        state: bridge.VolumeState.mounted,
        mediaStoreIndexed: true,
        fileSystemReadable: false,
        safGranted: false,
      ),
    ],
    categoryAccess: [
      bridge.CategoryAccessDto(
        category: bridge.FileCategory.photo,
        status: bridge.CapabilityStatus.available,
        engineImplemented: true,
      ),
      bridge.CategoryAccessDto(
        category: bridge.FileCategory.video,
        status: bridge.CapabilityStatus.available,
        engineImplemented: true,
      ),
    ],
    safAccess: bridge.PlaneAccessDto(
      status: bridge.CapabilityStatus.denied,
      reasonCode: 'no_saf_grant',
    ),
    removableAccess: bridge.PlaneAccessDto(
      status: bridge.CapabilityStatus.unmounted,
      reasonCode: 'no_removable_volume',
    ),
  );
}

bridge.DiagnosticsDto bridgeDiagnosticsDto({
  int contractVersion = bridge.recoveryContractVersion,
  bridge.ScanTerminalState state = bridge.ScanTerminalState.failed,
  String? detailCode = 'no_sources_registered',
  int recordsInspected = 0,
  int verifiedDeletedCandidates = 0,
  int rejectedOrdinaryPhotos = 0,
  int identicalContentExtraCopies = 0,
  int invalidOrInaccessibleCount = 0,
  int publishedCandidates = 0,
  int restorationVerifiedCount = 0,
  int restorationFailedCount = 0,
  // Phase 3 walk counters (contract v4).
  int survivingCopiesValidated = 0,
  int thumbnailArtifactsValidated = 0,
  int hiddenArtifactsValidated = 0,
  int identityDuplicatesSuppressed = 0,
  int activeMediaExcluded = 0,
  int filteredIrrelevantCount = 0,
  int locationsInaccessible = 0,
  int directoriesInspected = 0,
  // Phase 4 carving counters (contract v5).
  int containersDiscovered = 0,
  int containersInspected = 0,
  int bytesScanned = 0,
  int signatureMatches = 0,
  int structurallyValidSegments = 0,
  int invalidSegments = 0,
  int truncatedSegments = 0,
  int embeddedImagesValidated = 0,
  int embeddedThumbnailsValidated = 0,
  int activeComparisonBudgetExhausted = 0,
  int budgetLimitEvents = 0,
  int deferredHashCount = 0,
  int verifiedHashCount = 0,
  // Phase 5 counters (contract v7).
  int messagingArtifactsValidated = 0,
  int backupArtifactsValidated = 0,
  int removableVolumeFilesInspected = 0,
  int encryptedFileCount = 0,
  int unsupportedFormatCount = 0,
  // Phase 6 publication-gate counters (contract v9).
  int publicationGateRejections = 0,
  int insufficientProvenanceRejections = 0,
  int staleCandidateRejections = 0,
  // Phase 7 reconciliation counters (contract v10).
  int rawDiscoveries = 0,
  int validatedDiscoveries = 0,
  int uniquePublishedCandidates = 0,
  int repeatedPhysicalDiscoveriesSuppressed = 0,
  int exactContentGroupCount = 0,
  int identicalContentRetainedCopies = 0,
  int categoryConflictsRejected = 0,
  int sourceDomainConflicts = 0,
  int unresolvedIdentityRelationships = 0,
  int candidateUpdates = 0,
  // Phase 8 restoration outcome counts (contract v11).
  Map<String, int> restoreOutcomeCounts = const <String, int>{},
  // Phase 9 performance counts (contract v12).
  Map<String, int> performanceCounts = const <String, int>{},
}) {
  return bridge.DiagnosticsDto(
    sessionId: kSessionId,
    contractVersion: contractVersion,
    state: state,
    totalCandidates: 0,
    progressEventsDropped: 0,
    candidateBatchesDropped: 0,
    elapsedMs: 3,
    sources: const [],
    failureReason: bridge.FailureReason.sourceFailed,
    detailCode: detailCode,
    recordsInspected: recordsInspected,
    verifiedDeletedCandidates: verifiedDeletedCandidates,
    rejectedOrdinaryPhotos: rejectedOrdinaryPhotos,
    identicalContentExtraCopies: identicalContentExtraCopies,
    invalidOrInaccessibleCount: invalidOrInaccessibleCount,
    publishedCandidates: publishedCandidates,
    restorationVerifiedCount: restorationVerifiedCount,
    restorationFailedCount: restorationFailedCount,
    categoryCounts: const [],
    survivingCopiesValidated: survivingCopiesValidated,
    thumbnailArtifactsValidated: thumbnailArtifactsValidated,
    hiddenArtifactsValidated: hiddenArtifactsValidated,
    identityDuplicatesSuppressed: identityDuplicatesSuppressed,
    activeMediaExcluded: activeMediaExcluded,
    filteredIrrelevantCount: filteredIrrelevantCount,
    locationsInaccessible: locationsInaccessible,
    directoriesInspected: directoriesInspected,
    containersDiscovered: containersDiscovered,
    containersInspected: containersInspected,
    bytesScanned: bytesScanned,
    signatureMatches: signatureMatches,
    structurallyValidSegments: structurallyValidSegments,
    invalidSegments: invalidSegments,
    truncatedSegments: truncatedSegments,
    embeddedImagesValidated: embeddedImagesValidated,
    embeddedThumbnailsValidated: embeddedThumbnailsValidated,
    activeComparisonBudgetExhausted: activeComparisonBudgetExhausted,
    budgetLimitEvents: budgetLimitEvents,
    deferredHashCount: deferredHashCount,

    messagingArtifactsValidated: messagingArtifactsValidated,
    backupArtifactsValidated: backupArtifactsValidated,
    removableVolumeFilesInspected: removableVolumeFilesInspected,
    encryptedFileCount: encryptedFileCount,
    unsupportedFormatCount: unsupportedFormatCount,
    publicationGateRejections: publicationGateRejections,
    insufficientProvenanceRejections: insufficientProvenanceRejections,
    staleCandidateRejections: staleCandidateRejections,
    rawDiscoveries: rawDiscoveries,
    validatedDiscoveries: validatedDiscoveries,
    uniquePublishedCandidates: uniquePublishedCandidates,
    repeatedPhysicalDiscoveriesSuppressed:
        repeatedPhysicalDiscoveriesSuppressed,
    exactContentGroupCount: exactContentGroupCount,
    identicalContentRetainedCopies: identicalContentRetainedCopies,
    categoryConflictsRejected: categoryConflictsRejected,
    sourceDomainConflicts: sourceDomainConflicts,
    unresolvedIdentityRelationships: unresolvedIdentityRelationships,
    candidateUpdates: candidateUpdates,
    restoreOutcomeCounts: restoreOutcomeCounts,
    performanceCounts: performanceCounts,
    verifiedHashCount: verifiedHashCount,
  );
}
