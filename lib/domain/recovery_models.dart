// Typed Dart domain models for the recovery bridge.
//
// These types mirror `pigeons/recovery_api.dart` but are independent of the
// generated DTO classes: state/UI code depends only on this file (and
// `RecoveryService`), so Pigeon regeneration never ripples beyond the
// bridge. All DTO -> domain translation is exhaustive.
// Written in Phase 1 by deriving field-for-field from the generated DTOs in
// lib/bridge/recovery_api.g.dart. If the schema changes, regenerate the DTOs
// (command in pigeons/recovery_api.dart) and update the fromDto factories
// here to match — the bridge tests guard this mapping.
import '../bridge/recovery_api.g.dart' as bridge;

/// Bridge contract version (mirrors the schema constant).
const int recoveryContractVersion = bridge.recoveryContractVersion;

enum PhotoAccessState { legacyFullAccess, fullAccess, selectedAccess, denied, unsupported }

extension PhotoAccessStateDtoX on bridge.PhotoAccessState {
  PhotoAccessState toDomain() => switch (this) {
    bridge.PhotoAccessState.legacyFullAccess => PhotoAccessState.legacyFullAccess,
    bridge.PhotoAccessState.fullAccess => PhotoAccessState.fullAccess,
    bridge.PhotoAccessState.selectedAccess => PhotoAccessState.selectedAccess,
    bridge.PhotoAccessState.denied => PhotoAccessState.denied,
    bridge.PhotoAccessState.unsupported => PhotoAccessState.unsupported,
  };
}

enum CapabilityStatus { available, limited, denied, unsupported, inaccessible, unmounted }

extension CapabilityStatusDtoX on bridge.CapabilityStatus {
  CapabilityStatus toDomain() => switch (this) {
    bridge.CapabilityStatus.available => CapabilityStatus.available,
    bridge.CapabilityStatus.limited => CapabilityStatus.limited,
    bridge.CapabilityStatus.denied => CapabilityStatus.denied,
    bridge.CapabilityStatus.unsupported => CapabilityStatus.unsupported,
    bridge.CapabilityStatus.inaccessible => CapabilityStatus.inaccessible,
    bridge.CapabilityStatus.unmounted => CapabilityStatus.unmounted,
  };
}

enum AccessPlane { mediaStore, legacyFileSystem, saf, allFilesAccess, usbHostMassStorage }

extension AccessPlaneDtoX on bridge.AccessPlane {
  AccessPlane toDomain() => switch (this) {
    bridge.AccessPlane.mediaStore => AccessPlane.mediaStore,
    bridge.AccessPlane.legacyFileSystem => AccessPlane.legacyFileSystem,
    bridge.AccessPlane.saf => AccessPlane.saf,
    bridge.AccessPlane.allFilesAccess => AccessPlane.allFilesAccess,
    bridge.AccessPlane.usbHostMassStorage => AccessPlane.usbHostMassStorage,
  };
}

enum VolumeState { mounted, mountedReadOnly, unmounted, removed, checking, unknown }

extension VolumeStateDtoX on bridge.VolumeState {
  VolumeState toDomain() => switch (this) {
    bridge.VolumeState.mounted => VolumeState.mounted,
    bridge.VolumeState.mountedReadOnly => VolumeState.mountedReadOnly,
    bridge.VolumeState.unmounted => VolumeState.unmounted,
    bridge.VolumeState.removed => VolumeState.removed,
    bridge.VolumeState.checking => VolumeState.checking,
    bridge.VolumeState.unknown => VolumeState.unknown,
  };
}

enum SourceDomain { galleryCamera, downloadsSaved, screenshots, messagingShared, cacheThumbnails, sdCardOtherStorage, unknownSource }

extension SourceDomainDtoX on bridge.SourceDomain {
  SourceDomain toDomain() => switch (this) {
    bridge.SourceDomain.galleryCamera => SourceDomain.galleryCamera,
    bridge.SourceDomain.downloadsSaved => SourceDomain.downloadsSaved,
    bridge.SourceDomain.screenshots => SourceDomain.screenshots,
    bridge.SourceDomain.messagingShared => SourceDomain.messagingShared,
    bridge.SourceDomain.cacheThumbnails => SourceDomain.cacheThumbnails,
    bridge.SourceDomain.sdCardOtherStorage => SourceDomain.sdCardOtherStorage,
    bridge.SourceDomain.unknownSource => SourceDomain.unknownSource,
  };
}

enum RecoveryClass { verifiedDeleted, possibleSurvivingCopy, cachedOrThumbnail, existingMedia, invalidOrIrrelevant }

extension RecoveryClassDtoX on bridge.RecoveryClass {
  RecoveryClass toDomain() => switch (this) {
    bridge.RecoveryClass.verifiedDeleted => RecoveryClass.verifiedDeleted,
    bridge.RecoveryClass.possibleSurvivingCopy => RecoveryClass.possibleSurvivingCopy,
    bridge.RecoveryClass.cachedOrThumbnail => RecoveryClass.cachedOrThumbnail,
    bridge.RecoveryClass.existingMedia => RecoveryClass.existingMedia,
    bridge.RecoveryClass.invalidOrIrrelevant => RecoveryClass.invalidOrIrrelevant,
  };
}

enum EvidenceTier { e1MediaStoreTrashed, e2OemBin, e3SurvivingCopy, e4ThumbnailQuality, none }

extension EvidenceTierDtoX on bridge.EvidenceTier {
  EvidenceTier toDomain() => switch (this) {
    bridge.EvidenceTier.e1MediaStoreTrashed => EvidenceTier.e1MediaStoreTrashed,
    bridge.EvidenceTier.e2OemBin => EvidenceTier.e2OemBin,
    bridge.EvidenceTier.e3SurvivingCopy => EvidenceTier.e3SurvivingCopy,
    bridge.EvidenceTier.e4ThumbnailQuality => EvidenceTier.e4ThumbnailQuality,
    bridge.EvidenceTier.none => EvidenceTier.none,
  };
}

enum QualityClass { fullSize, thumbnailSize, unknown }

extension QualityClassDtoX on bridge.QualityClass {
  QualityClass toDomain() => switch (this) {
    bridge.QualityClass.fullSize => QualityClass.fullSize,
    bridge.QualityClass.thumbnailSize => QualityClass.thumbnailSize,
    bridge.QualityClass.unknown => QualityClass.unknown,
  };
}

enum ExistingMediaRelationship { none, identicalActiveCopyExists, isActiveMedia }

extension ExistingMediaRelationshipDtoX on bridge.ExistingMediaRelationship {
  ExistingMediaRelationship toDomain() => switch (this) {
    bridge.ExistingMediaRelationship.none => ExistingMediaRelationship.none,
    bridge.ExistingMediaRelationship.identicalActiveCopyExists => ExistingMediaRelationship.identicalActiveCopyExists,
    bridge.ExistingMediaRelationship.isActiveMedia => ExistingMediaRelationship.isActiveMedia,
  };
}

enum ValidationStatus { pending, valid, invalidStructure, decodeFailed, truncated, unsupportedFormat }

extension ValidationStatusDtoX on bridge.ValidationStatus {
  ValidationStatus toDomain() => switch (this) {
    bridge.ValidationStatus.pending => ValidationStatus.pending,
    bridge.ValidationStatus.valid => ValidationStatus.valid,
    bridge.ValidationStatus.invalidStructure => ValidationStatus.invalidStructure,
    bridge.ValidationStatus.decodeFailed => ValidationStatus.decodeFailed,
    bridge.ValidationStatus.truncated => ValidationStatus.truncated,
    bridge.ValidationStatus.unsupportedFormat => ValidationStatus.unsupportedFormat,
  };
}

enum CandidateAccessibility { accessible, inaccessible, permissionDenied, volumeUnmounted, sourceUnsupported }

extension CandidateAccessibilityDtoX on bridge.CandidateAccessibility {
  CandidateAccessibility toDomain() => switch (this) {
    bridge.CandidateAccessibility.accessible => CandidateAccessibility.accessible,
    bridge.CandidateAccessibility.inaccessible => CandidateAccessibility.inaccessible,
    bridge.CandidateAccessibility.permissionDenied => CandidateAccessibility.permissionDenied,
    bridge.CandidateAccessibility.volumeUnmounted => CandidateAccessibility.volumeUnmounted,
    bridge.CandidateAccessibility.sourceUnsupported => CandidateAccessibility.sourceUnsupported,
  };
}

enum RestorationEligibility { eligible, eligibleRedundant, ineligible }

extension RestorationEligibilityDtoX on bridge.RestorationEligibility {
  RestorationEligibility toDomain() => switch (this) {
    bridge.RestorationEligibility.eligible => RestorationEligibility.eligible,
    bridge.RestorationEligibility.eligibleRedundant => RestorationEligibility.eligibleRedundant,
    bridge.RestorationEligibility.ineligible => RestorationEligibility.ineligible,
  };
}

enum RestorationStatus { notRestored, restored, failed, skipped }

extension RestorationStatusDtoX on bridge.RestorationStatus {
  RestorationStatus toDomain() => switch (this) {
    bridge.RestorationStatus.notRestored => RestorationStatus.notRestored,
    bridge.RestorationStatus.restored => RestorationStatus.restored,
    bridge.RestorationStatus.failed => RestorationStatus.failed,
    bridge.RestorationStatus.skipped => RestorationStatus.skipped,
  };
}

enum FailureReason { none, permissionDenied, volumeUnmounted, sourceFailed, invalidImage, decodeFailed, ioError, staleCandidate, hashMismatch, userCancelled, restorationUnavailable, unknown }

extension FailureReasonDtoX on bridge.FailureReason {
  FailureReason toDomain() => switch (this) {
    bridge.FailureReason.none => FailureReason.none,
    bridge.FailureReason.permissionDenied => FailureReason.permissionDenied,
    bridge.FailureReason.volumeUnmounted => FailureReason.volumeUnmounted,
    bridge.FailureReason.sourceFailed => FailureReason.sourceFailed,
    bridge.FailureReason.invalidImage => FailureReason.invalidImage,
    bridge.FailureReason.decodeFailed => FailureReason.decodeFailed,
    bridge.FailureReason.ioError => FailureReason.ioError,
    bridge.FailureReason.staleCandidate => FailureReason.staleCandidate,
    bridge.FailureReason.hashMismatch => FailureReason.hashMismatch,
    bridge.FailureReason.userCancelled => FailureReason.userCancelled,
    bridge.FailureReason.restorationUnavailable => FailureReason.restorationUnavailable,
    bridge.FailureReason.unknown => FailureReason.unknown,
  };
}

enum ImageFormat { jpeg, png, webp, heif, avif, gif, unknown }

extension ImageFormatDtoX on bridge.ImageFormat {
  ImageFormat toDomain() => switch (this) {
    bridge.ImageFormat.jpeg => ImageFormat.jpeg,
    bridge.ImageFormat.png => ImageFormat.png,
    bridge.ImageFormat.webp => ImageFormat.webp,
    bridge.ImageFormat.heif => ImageFormat.heif,
    bridge.ImageFormat.avif => ImageFormat.avif,
    bridge.ImageFormat.gif => ImageFormat.gif,
    bridge.ImageFormat.unknown => ImageFormat.unknown,
  };
}

enum LocatorKind { mediaStoreUri, filePath, safUri, embeddedInContainer, exifThumbnailOfHost }

extension LocatorKindDtoX on bridge.LocatorKind {
  LocatorKind toDomain() => switch (this) {
    bridge.LocatorKind.mediaStoreUri => LocatorKind.mediaStoreUri,
    bridge.LocatorKind.filePath => LocatorKind.filePath,
    bridge.LocatorKind.safUri => LocatorKind.safUri,
    bridge.LocatorKind.embeddedInContainer => LocatorKind.embeddedInContainer,
    bridge.LocatorKind.exifThumbnailOfHost => LocatorKind.exifThumbnailOfHost,
  };
}

enum ScanTerminalState { running, completed, partial, cancelled, failed }

extension ScanTerminalStateDtoX on bridge.ScanTerminalState {
  ScanTerminalState toDomain() => switch (this) {
    bridge.ScanTerminalState.running => ScanTerminalState.running,
    bridge.ScanTerminalState.completed => ScanTerminalState.completed,
    bridge.ScanTerminalState.partial => ScanTerminalState.partial,
    bridge.ScanTerminalState.cancelled => ScanTerminalState.cancelled,
    bridge.ScanTerminalState.failed => ScanTerminalState.failed,
  };
}

enum SourceScanStatus { completed, failed, skippedNotAuthorised, skippedUnmounted, cancelled }

extension SourceScanStatusDtoX on bridge.SourceScanStatus {
  SourceScanStatus toDomain() => switch (this) {
    bridge.SourceScanStatus.completed => SourceScanStatus.completed,
    bridge.SourceScanStatus.failed => SourceScanStatus.failed,
    bridge.SourceScanStatus.skippedNotAuthorised => SourceScanStatus.skippedNotAuthorised,
    bridge.SourceScanStatus.skippedUnmounted => SourceScanStatus.skippedUnmounted,
    bridge.SourceScanStatus.cancelled => SourceScanStatus.cancelled,
  };
}

class SourceCapability {
  const SourceCapability({
    required this.sourceId,
    required this.status,
    required this.plane,
    this.reasonCode,
  });

  factory SourceCapability.fromDto(bridge.SourceCapabilityDto dto) => SourceCapability(
        sourceId: dto.sourceId,
        status: dto.status.toDomain(),
        plane: dto.plane.toDomain(),
        reasonCode: dto.reasonCode,
      );

  final String sourceId;
  final CapabilityStatus status;
  final AccessPlane plane;
  final String? reasonCode;
}

class VolumeInfo {
  const VolumeInfo({
    required this.volumeId,
    this.mediaStoreVolumeName,
    required this.label,
    required this.isPrimary,
    required this.isRemovable,
    required this.isEmulated,
    required this.state,
    required this.mediaStoreIndexed,
    required this.fileSystemReadable,
    required this.safGranted,
  });

  factory VolumeInfo.fromDto(bridge.VolumeInfoDto dto) => VolumeInfo(
        volumeId: dto.volumeId,
        mediaStoreVolumeName: dto.mediaStoreVolumeName,
        label: dto.label,
        isPrimary: dto.isPrimary,
        isRemovable: dto.isRemovable,
        isEmulated: dto.isEmulated,
        state: dto.state.toDomain(),
        mediaStoreIndexed: dto.mediaStoreIndexed,
        fileSystemReadable: dto.fileSystemReadable,
        safGranted: dto.safGranted,
      );

  final String volumeId;
  final String? mediaStoreVolumeName;
  final String label;
  final bool isPrimary;
  final bool isRemovable;
  final bool isEmulated;
  final VolumeState state;
  final bool mediaStoreIndexed;
  final bool fileSystemReadable;
  final bool safGranted;
}

class CapabilitySnapshot {
  const CapabilitySnapshot({
    required this.contractVersion,
    required this.sdkInt,
    required this.photoAccess,
    required this.mediaStoreTrashSupported,
    required this.allFilesAccessGranted,
    required this.sources,
    required this.volumes,
  });

  factory CapabilitySnapshot.fromDto(bridge.CapabilitySnapshotDto dto) => CapabilitySnapshot(
        contractVersion: dto.contractVersion,
        sdkInt: dto.sdkInt,
        photoAccess: dto.photoAccess.toDomain(),
        mediaStoreTrashSupported: dto.mediaStoreTrashSupported,
        allFilesAccessGranted: dto.allFilesAccessGranted,
        sources: dto.sources.map(SourceCapability.fromDto).toList(),
        volumes: dto.volumes.map(VolumeInfo.fromDto).toList(),
      );

  final int contractVersion;
  final int sdkInt;
  final PhotoAccessState photoAccess;
  final bool mediaStoreTrashSupported;
  final bool allFilesAccessGranted;
  final List<SourceCapability> sources;
  final List<VolumeInfo> volumes;
}

class PermissionResult {
  const PermissionResult({
    required this.photoAccess,
    required this.fullAccessGranted,
  });

  factory PermissionResult.fromDto(bridge.PermissionResultDto dto) => PermissionResult(
        photoAccess: dto.photoAccess.toDomain(),
        fullAccessGranted: dto.fullAccessGranted,
      );

  final PhotoAccessState photoAccess;
  final bool fullAccessGranted;
}

class SafGrant {
  const SafGrant({
    required this.treeUri,
    this.volumeId,
  });

  factory SafGrant.fromDto(bridge.SafGrantDto dto) => SafGrant(
        treeUri: dto.treeUri,
        volumeId: dto.volumeId,
      );

  final String treeUri;
  final String? volumeId;
}

class SafRequestOutcome {
  const SafRequestOutcome({
    required this.granted,
    this.grant,
    this.reasonCode,
  });

  factory SafRequestOutcome.fromDto(bridge.SafRequestResultDto dto) => SafRequestOutcome(
        granted: dto.granted,
        grant: (dto.grant == null ? null : SafGrant.fromDto(dto.grant!)),
        reasonCode: dto.reasonCode,
      );

  final bool granted;
  final SafGrant? grant;
  final String? reasonCode;
}

class RecoveryCandidate {
  const RecoveryCandidate({
    required this.candidateId,
    required this.sessionId,
    required this.sourceId,
    required this.domain,
    required this.volumeId,
    required this.locatorKind,
    this.locatorUri,
    this.hostLocatorUri,
    this.containerOffset,
    this.containerLength,
    required this.format,
    this.widthPx,
    this.heightPx,
    this.sizeBytes,
    this.capturedAtEpochMs,
    required this.discoveredAtEpochMs,
    required this.evidenceTier,
    required this.qualityClass,
    required this.existingMediaRelationship,
    this.sha256,
    this.perceptualHash,
    required this.validationStatus,
    required this.accessibility,
    required this.restorationEligibility,
    required this.restorationStatus,
    required this.failureReason,
    required this.recoveryClass,
    this.displayName,
    this.exactDuplicateGroupId,
    this.perceptualGroupId,
    this.trashExpiresAtEpochMs,
  });

  factory RecoveryCandidate.fromDto(bridge.CandidateDto dto) => RecoveryCandidate(
        candidateId: dto.candidateId,
        sessionId: dto.sessionId,
        sourceId: dto.sourceId,
        domain: dto.domain.toDomain(),
        volumeId: dto.volumeId,
        locatorKind: dto.locatorKind.toDomain(),
        locatorUri: dto.locatorUri,
        hostLocatorUri: dto.hostLocatorUri,
        containerOffset: dto.containerOffset,
        containerLength: dto.containerLength,
        format: dto.format.toDomain(),
        widthPx: dto.widthPx,
        heightPx: dto.heightPx,
        sizeBytes: dto.sizeBytes,
        capturedAtEpochMs: dto.capturedAtEpochMs,
        discoveredAtEpochMs: dto.discoveredAtEpochMs,
        evidenceTier: dto.evidenceTier.toDomain(),
        qualityClass: dto.qualityClass.toDomain(),
        existingMediaRelationship: dto.existingMediaRelationship.toDomain(),
        sha256: dto.sha256,
        perceptualHash: dto.perceptualHash,
        validationStatus: dto.validationStatus.toDomain(),
        accessibility: dto.accessibility.toDomain(),
        restorationEligibility: dto.restorationEligibility.toDomain(),
        restorationStatus: dto.restorationStatus.toDomain(),
        failureReason: dto.failureReason.toDomain(),
        recoveryClass: dto.recoveryClass.toDomain(),
        displayName: dto.displayName,
        exactDuplicateGroupId: dto.exactDuplicateGroupId,
        perceptualGroupId: dto.perceptualGroupId,
        trashExpiresAtEpochMs: dto.trashExpiresAtEpochMs,
      );

  final String candidateId;
  final String sessionId;
  final String sourceId;
  final SourceDomain domain;
  final String volumeId;
  final LocatorKind locatorKind;
  final String? locatorUri;
  final String? hostLocatorUri;
  final int? containerOffset;
  final int? containerLength;
  final ImageFormat format;
  final int? widthPx;
  final int? heightPx;
  final int? sizeBytes;
  final int? capturedAtEpochMs;
  final int discoveredAtEpochMs;
  final EvidenceTier evidenceTier;
  final QualityClass qualityClass;
  final ExistingMediaRelationship existingMediaRelationship;
  final String? sha256;
  final String? perceptualHash;
  final ValidationStatus validationStatus;
  final CandidateAccessibility accessibility;
  final RestorationEligibility restorationEligibility;
  final RestorationStatus restorationStatus;
  final FailureReason failureReason;
  final RecoveryClass recoveryClass;
  final String? displayName;
  final String? exactDuplicateGroupId;
  final String? perceptualGroupId;

  /// MediaStore DATE_EXPIRES for trashed items (epoch ms); null otherwise.
  final int? trashExpiresAtEpochMs;
}

class SourceOutcome {
  const SourceOutcome({
    required this.sessionId,
    required this.sourceId,
    required this.status,
    required this.candidatesEmitted,
    required this.failureReason,
    this.detailCode,
    this.recordsInspected = 0,
    this.verifiedDeletedCandidates = 0,
    this.rejectedOrdinaryPhotos = 0,
    this.duplicateCandidates = 0,
    this.invalidOrInaccessibleCount = 0,
  });

  factory SourceOutcome.fromDto(bridge.SourceOutcomeDto dto) => SourceOutcome(
        sessionId: dto.sessionId,
        sourceId: dto.sourceId,
        status: dto.status.toDomain(),
        candidatesEmitted: dto.candidatesEmitted,
        failureReason: dto.failureReason.toDomain(),
        detailCode: dto.detailCode,
        recordsInspected: dto.recordsInspected,
        verifiedDeletedCandidates: dto.verifiedDeletedCandidates,
        rejectedOrdinaryPhotos: dto.rejectedOrdinaryPhotos,
        duplicateCandidates: dto.duplicateCandidates,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
      );

  final String sessionId;
  final String sourceId;
  final SourceScanStatus status;
  final int candidatesEmitted;
  final FailureReason failureReason;
  final String? detailCode;

  /// Phase 2 per-source accounting (genuinely reported by the source).
  final int recordsInspected;
  final int verifiedDeletedCandidates;
  final int rejectedOrdinaryPhotos;
  final int duplicateCandidates;
  final int invalidOrInaccessibleCount;
}

class Diagnostics {
  const Diagnostics({
    required this.sessionId,
    required this.contractVersion,
    required this.state,
    required this.totalCandidates,
    required this.progressEventsDropped,
    required this.candidateBatchesDropped,
    required this.elapsedMs,
    required this.sources,
    required this.failureReason,
    this.detailCode,
    this.recordsInspected = 0,
    this.verifiedDeletedCandidates = 0,
    this.rejectedOrdinaryPhotos = 0,
    this.duplicateCandidates = 0,
    this.invalidOrInaccessibleCount = 0,
    this.publishedCandidates = 0,
    this.restorationVerifiedCount = 0,
    this.restorationFailedCount = 0,
  });

  factory Diagnostics.fromDto(bridge.DiagnosticsDto dto) => Diagnostics(
        sessionId: dto.sessionId,
        contractVersion: dto.contractVersion,
        state: dto.state.toDomain(),
        totalCandidates: dto.totalCandidates,
        progressEventsDropped: dto.progressEventsDropped,
        candidateBatchesDropped: dto.candidateBatchesDropped,
        elapsedMs: dto.elapsedMs,
        sources: dto.sources.map(SourceOutcome.fromDto).toList(),
        failureReason: dto.failureReason.toDomain(),
        detailCode: dto.detailCode,
        recordsInspected: dto.recordsInspected,
        verifiedDeletedCandidates: dto.verifiedDeletedCandidates,
        rejectedOrdinaryPhotos: dto.rejectedOrdinaryPhotos,
        duplicateCandidates: dto.duplicateCandidates,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
        publishedCandidates: dto.publishedCandidates,
        restorationVerifiedCount: dto.restorationVerifiedCount,
        restorationFailedCount: dto.restorationFailedCount,
      );

  final String sessionId;
  final int contractVersion;
  final ScanTerminalState state;
  final int totalCandidates;
  final int progressEventsDropped;
  final int candidateBatchesDropped;
  final int elapsedMs;
  final List<SourceOutcome> sources;
  final FailureReason failureReason;
  final String? detailCode;

  /// Phase 2 accounting (all zero for sessions without a reporting source;
  /// restoration counters merge live from the restore outcome log).
  final int recordsInspected;
  final int verifiedDeletedCandidates;
  final int rejectedOrdinaryPhotos;
  final int duplicateCandidates;
  final int invalidOrInaccessibleCount;
  final int publishedCandidates;
  final int restorationVerifiedCount;
  final int restorationFailedCount;
}

class CandidatePage {
  const CandidatePage({
    required this.sessionId,
    required this.totalMatching,
    required this.offset,
    required this.candidates,
    required this.hasMore,
  });

  factory CandidatePage.fromDto(bridge.CandidatePageDto dto) => CandidatePage(
        sessionId: dto.sessionId,
        totalMatching: dto.totalMatching,
        offset: dto.offset,
        candidates: dto.candidates.map(RecoveryCandidate.fromDto).toList(),
        hasMore: dto.hasMore,
      );

  final String sessionId;
  final int totalMatching;
  final int offset;
  final List<RecoveryCandidate> candidates;
  final bool hasMore;
}

class RestoreRequest {
  const RestoreRequest({
    required this.sessionId,
    required this.candidateIds,
  });

  factory RestoreRequest.fromDto(bridge.RestoreRequestDto dto) => RestoreRequest(
        sessionId: dto.sessionId,
        candidateIds: dto.candidateIds,
      );

  final String sessionId;
  final List<String> candidateIds;
}

class RestoreItemResult {
  const RestoreItemResult({
    required this.candidateId,
    required this.status,
    required this.failureReason,
    this.destinationUri,
  });

  factory RestoreItemResult.fromDto(bridge.RestoreItemResultDto dto) => RestoreItemResult(
        candidateId: dto.candidateId,
        status: dto.status.toDomain(),
        failureReason: dto.failureReason.toDomain(),
        destinationUri: dto.destinationUri,
      );

  final String candidateId;
  final RestorationStatus status;
  final FailureReason failureReason;
  final String? destinationUri;
}

class RestoreReport {
  const RestoreReport({
    required this.restoredCount,
    required this.failedCount,
    required this.skippedCount,
    required this.items,
  });

  factory RestoreReport.fromDto(bridge.RestoreReportDto dto) => RestoreReport(
        restoredCount: dto.restoredCount,
        failedCount: dto.failedCount,
        skippedCount: dto.skippedCount,
        items: dto.items.map(RestoreItemResult.fromDto).toList(),
      );

  final int restoredCount;
  final int failedCount;
  final int skippedCount;
  final List<RestoreItemResult> items;
}

/// Genuine preview of one candidate: a bounded JPEG of the candidate's own
/// bytes in app-private cache, or an honest unavailable reason. Never a
/// stock/decorative substitute.
class CandidatePreview {
  const CandidatePreview({
    required this.candidateId,
    required this.available,
    this.filePath,
    this.widthPx,
    this.heightPx,
    this.reasonCode,
  });

  factory CandidatePreview.fromDto(bridge.CandidatePreviewDto dto) =>
      CandidatePreview(
        candidateId: dto.candidateId,
        available: dto.available,
        filePath: dto.filePath,
        widthPx: dto.widthPx,
        heightPx: dto.heightPx,
        reasonCode: dto.reasonCode,
      );

  final String candidateId;
  final bool available;
  final String? filePath;
  final int? widthPx;
  final int? heightPx;
  final String? reasonCode;
}


class ScanRequest {
  const ScanRequest({
    this.contractVersion = recoveryContractVersion,
    this.sourceIds,
    this.batchSize = 50,
    this.maxConcurrency = 0,
  });

  bridge.ScanRequestDto toDto() => bridge.ScanRequestDto(
        contractVersion: contractVersion,
        sourceIds: sourceIds,
        batchSize: batchSize,
        maxConcurrency: maxConcurrency,
      );

  final int contractVersion;
  final List<String>? sourceIds;
  final int batchSize;
  final int maxConcurrency;
}

/// Typed scan events (Dart side of the Pigeon FlutterApi stream).
sealed class RecoveryEvent {
  const RecoveryEvent(this.sessionId);

  final String sessionId;
}

class ScanProgressEvent extends RecoveryEvent {
  const ScanProgressEvent(
    super.sessionId, {
    required this.sourceId,
    required this.itemsScanned,
    required this.candidatesFound,
    this.messageCode,
  });

  factory ScanProgressEvent.fromDto(bridge.ScanProgressDto dto) =>
      ScanProgressEvent(
        dto.sessionId,
        sourceId: dto.sourceId,
        itemsScanned: dto.itemsScanned,
        candidatesFound: dto.candidatesFound,
        messageCode: dto.messageCode,
      );

  final String sourceId;

  /// -1 when unknown. Never a fabricated percentage.
  final int itemsScanned;
  final int candidatesFound;
  final String? messageCode;
}

class CandidateBatchEvent extends RecoveryEvent {
  const CandidateBatchEvent(super.sessionId, this.candidates);

  factory CandidateBatchEvent.fromDto(bridge.CandidateBatchDto dto) =>
      CandidateBatchEvent(
        dto.sessionId,
        dto.candidates.map(RecoveryCandidate.fromDto).toList(),
      );

  final List<RecoveryCandidate> candidates;
}

class SourceFinishedEvent extends RecoveryEvent {
  const SourceFinishedEvent(super.sessionId, this.outcome);

  factory SourceFinishedEvent.fromDto(bridge.SourceOutcomeDto dto) =>
      SourceFinishedEvent(dto.sessionId, SourceOutcome.fromDto(dto));

  final SourceOutcome outcome;
}

class ScanTerminatedEvent extends RecoveryEvent {
  const ScanTerminatedEvent(
    super.sessionId, {
    required this.state,
    required this.totalCandidates,
    required this.sources,
    required this.failureReason,
    this.detailCode,
    this.recordsInspected = 0,
    this.verifiedDeletedCandidates = 0,
    this.rejectedOrdinaryPhotos = 0,
    this.duplicateCandidates = 0,
    this.invalidOrInaccessibleCount = 0,
    this.publishedCandidates = 0,
    this.restorationVerifiedCount = 0,
    this.restorationFailedCount = 0,
  });

  factory ScanTerminatedEvent.fromDto(bridge.ScanTerminatedDto dto) =>
      ScanTerminatedEvent(
        dto.sessionId,
        state: dto.state.toDomain(),
        totalCandidates: dto.totalCandidates,
        sources: dto.sources.map(SourceOutcome.fromDto).toList(),
        failureReason: dto.failureReason.toDomain(),
        detailCode: dto.detailCode,
        recordsInspected: dto.recordsInspected,
        verifiedDeletedCandidates: dto.verifiedDeletedCandidates,
        rejectedOrdinaryPhotos: dto.rejectedOrdinaryPhotos,
        duplicateCandidates: dto.duplicateCandidates,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
        publishedCandidates: dto.publishedCandidates,
        restorationVerifiedCount: dto.restorationVerifiedCount,
        restorationFailedCount: dto.restorationFailedCount,
      );

  final ScanTerminalState state;
  final int totalCandidates;
  final List<SourceOutcome> sources;
  final FailureReason failureReason;
  final String? detailCode;

  /// Aggregated Phase 2 accounting at termination (mirrors Diagnostics).
  final int recordsInspected;
  final int verifiedDeletedCandidates;
  final int rejectedOrdinaryPhotos;
  final int duplicateCandidates;
  final int invalidOrInaccessibleCount;
  final int publishedCandidates;
  final int restorationVerifiedCount;
  final int restorationFailedCount;
}
