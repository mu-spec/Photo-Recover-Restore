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
}) {
  return domain.RecoveryCandidate(
    candidateId: candidateId,
    sessionId: sessionId,
    sourceId: sourceId,
    domain: domainValue,
    volumeId: 'primary',
    locatorKind: domain.LocatorKind.mediaStoreUri,
    locatorUri: 'content://media/external/images/media/1',
    format: domain.ImageFormat.jpeg,
    widthPx: 4000,
    heightPx: 3000,
    sizeBytes: 2000000,
    discoveredAtEpochMs: 1000,
    evidenceTier: evidenceTier,
    qualityClass: domain.QualityClass.fullSize,
    existingMediaRelationship: existingMediaRelationship,
    sha256: 'a' * 64,
    validationStatus: validationStatus,
    accessibility: domain.CandidateAccessibility.accessible,
    restorationEligibility: restorationEligibility,
    restorationStatus: domain.RestorationStatus.notRestored,
    failureReason: domain.FailureReason.none,
    recoveryClass: recoveryClass,
    displayName: displayName,
    trashExpiresAtEpochMs: trashExpiresAtEpochMs,
  );
}

domain.CapabilitySnapshot domainSnapshot({
  int contractVersion = 2,
  domain.PhotoAccessState photoAccess = domain.PhotoAccessState.fullAccess,
  List<domain.SourceCapability> sources = const [],
  List<domain.VolumeInfo> volumes = const [],
}) {
  return domain.CapabilitySnapshot(
    contractVersion: contractVersion,
    sdkInt: 34,
    photoAccess: photoAccess,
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
    contractVersion: 2,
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
  );
}

bridge.CapabilitySnapshotDto bridgeCapabilitiesDto({
  int contractVersion = 2,
  bridge.PhotoAccessState photoAccess = bridge.PhotoAccessState.selectedAccess,
}) {
  return bridge.CapabilitySnapshotDto(
    contractVersion: contractVersion,
    sdkInt: 34,
    photoAccess: photoAccess,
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
  );
}

bridge.DiagnosticsDto bridgeDiagnosticsDto({
  int contractVersion = 2,
  bridge.ScanTerminalState state = bridge.ScanTerminalState.failed,
  String? detailCode = 'no_sources_registered',
  int recordsInspected = 0,
  int verifiedDeletedCandidates = 0,
  int rejectedOrdinaryPhotos = 0,
  int duplicateCandidates = 0,
  int invalidOrInaccessibleCount = 0,
  int publishedCandidates = 0,
  int restorationVerifiedCount = 0,
  int restorationFailedCount = 0,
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
    duplicateCandidates: duplicateCandidates,
    invalidOrInaccessibleCount: invalidOrInaccessibleCount,
    publishedCandidates: publishedCandidates,
    restorationVerifiedCount: restorationVerifiedCount,
    restorationFailedCount: restorationFailedCount,
  );
}
