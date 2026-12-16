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

/// Per-category media access state for video/audio (Phase 4A). Mirrors
/// [PhotoAccessState]'s matrix but is evaluated independently per
/// category; selected access exists for video only.
enum MediaAccessState { legacyFullAccess, fullAccess, selectedAccess, denied, unsupported }

extension MediaAccessStateDtoX on bridge.MediaAccessState {
  MediaAccessState toDomain() => switch (this) {
    bridge.MediaAccessState.legacyFullAccess => MediaAccessState.legacyFullAccess,
    bridge.MediaAccessState.fullAccess => MediaAccessState.fullAccess,
    bridge.MediaAccessState.selectedAccess => MediaAccessState.selectedAccess,
    bridge.MediaAccessState.denied => MediaAccessState.denied,
    bridge.MediaAccessState.unsupported => MediaAccessState.unsupported,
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

enum SourceDomain { galleryCamera, downloadsSaved, screenshots, messagingShared, backupShared, cacheThumbnails, sdCardOtherStorage, unknownSource }

extension SourceDomainDtoX on bridge.SourceDomain {
  SourceDomain toDomain() => switch (this) {
    bridge.SourceDomain.galleryCamera => SourceDomain.galleryCamera,
    bridge.SourceDomain.downloadsSaved => SourceDomain.downloadsSaved,
    bridge.SourceDomain.screenshots => SourceDomain.screenshots,
    bridge.SourceDomain.messagingShared => SourceDomain.messagingShared,
    bridge.SourceDomain.backupShared => SourceDomain.backupShared,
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

enum ExistingMediaRelationship { none, identicalActiveCopyExists, isActiveMedia, unknown }

extension ExistingMediaRelationshipDtoX on bridge.ExistingMediaRelationship {
  ExistingMediaRelationship toDomain() => switch (this) {
    bridge.ExistingMediaRelationship.none => ExistingMediaRelationship.none,
    bridge.ExistingMediaRelationship.identicalActiveCopyExists => ExistingMediaRelationship.identicalActiveCopyExists,
    bridge.ExistingMediaRelationship.isActiveMedia => ExistingMediaRelationship.isActiveMedia,
    bridge.ExistingMediaRelationship.unknown => ExistingMediaRelationship.unknown,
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

enum RestorationStatus { notRestored, restored, failed, skipped, cancelled }

extension RestorationStatusDtoX on bridge.RestorationStatus {
  RestorationStatus toDomain() => switch (this) {
    bridge.RestorationStatus.notRestored => RestorationStatus.notRestored,
    bridge.RestorationStatus.restored => RestorationStatus.restored,
    bridge.RestorationStatus.failed => RestorationStatus.failed,
    bridge.RestorationStatus.skipped => RestorationStatus.skipped,
    bridge.RestorationStatus.cancelled => RestorationStatus.cancelled,
  };
}

enum FailureReason { none, permissionDenied, volumeUnmounted, sourceFailed, invalidImage, decodeFailed, ioError, staleCandidate, hashMismatch, userCancelled, restorationUnavailable, insufficientSpace, destinationUnavailable, sourceChanged, integrityVerificationFailed, unknown }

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
    bridge.FailureReason.insufficientSpace => FailureReason.insufficientSpace,
    bridge.FailureReason.destinationUnavailable =>
      FailureReason.destinationUnavailable,
    bridge.FailureReason.sourceChanged => FailureReason.sourceChanged,
    bridge.FailureReason.integrityVerificationFailed =>
      FailureReason.integrityVerificationFailed,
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

enum FileCategory { photo, video, audio, document, archive, other }

extension FileCategoryDtoX on bridge.FileCategory {
  FileCategory toDomain() => switch (this) {
    bridge.FileCategory.photo => FileCategory.photo,
    bridge.FileCategory.video => FileCategory.video,
    bridge.FileCategory.audio => FileCategory.audio,
    bridge.FileCategory.document => FileCategory.document,
    bridge.FileCategory.archive => FileCategory.archive,
    bridge.FileCategory.other => FileCategory.other,
  };
}

enum FileFormat { unknown, jpeg, png, webp, heif, avif, gif, mp4, mov, mkv, avi, webm, threeGp, mp3, wav, aac, m4a, flac, ogg, amr, awb, pdf, doc, docx, xls, xlsx, ppt, pptx, txt, csv, rtf, odt, ods, odp, zip, rar, sevenZip, other }

extension FileFormatDtoX on bridge.FileFormat {
  FileFormat toDomain() => switch (this) {
    bridge.FileFormat.unknown => FileFormat.unknown,
    bridge.FileFormat.jpeg => FileFormat.jpeg,
    bridge.FileFormat.png => FileFormat.png,
    bridge.FileFormat.webp => FileFormat.webp,
    bridge.FileFormat.heif => FileFormat.heif,
    bridge.FileFormat.avif => FileFormat.avif,
    bridge.FileFormat.gif => FileFormat.gif,
    bridge.FileFormat.mp4 => FileFormat.mp4,
    bridge.FileFormat.mov => FileFormat.mov,
    bridge.FileFormat.mkv => FileFormat.mkv,
    bridge.FileFormat.avi => FileFormat.avi,
    bridge.FileFormat.webm => FileFormat.webm,
    bridge.FileFormat.threeGp => FileFormat.threeGp,
    bridge.FileFormat.mp3 => FileFormat.mp3,
    bridge.FileFormat.wav => FileFormat.wav,
    bridge.FileFormat.aac => FileFormat.aac,
    bridge.FileFormat.m4a => FileFormat.m4a,
    bridge.FileFormat.flac => FileFormat.flac,
    bridge.FileFormat.ogg => FileFormat.ogg,
    bridge.FileFormat.amr => FileFormat.amr,
    bridge.FileFormat.awb => FileFormat.awb,
    bridge.FileFormat.pdf => FileFormat.pdf,
    bridge.FileFormat.doc => FileFormat.doc,
    bridge.FileFormat.docx => FileFormat.docx,
    bridge.FileFormat.xls => FileFormat.xls,
    bridge.FileFormat.xlsx => FileFormat.xlsx,
    bridge.FileFormat.ppt => FileFormat.ppt,
    bridge.FileFormat.pptx => FileFormat.pptx,
    bridge.FileFormat.txt => FileFormat.txt,
    bridge.FileFormat.csv => FileFormat.csv,
    bridge.FileFormat.rtf => FileFormat.rtf,
    bridge.FileFormat.odt => FileFormat.odt,
    bridge.FileFormat.ods => FileFormat.ods,
    bridge.FileFormat.odp => FileFormat.odp,
    bridge.FileFormat.zip => FileFormat.zip,
    bridge.FileFormat.rar => FileFormat.rar,
    bridge.FileFormat.sevenZip => FileFormat.sevenZip,
    bridge.FileFormat.other => FileFormat.other,
  };
}

enum ScanScope { all, photo, video, audio, document, other }

extension ScanScopeDtoX on bridge.ScanScope {
  ScanScope toDomain() => switch (this) {
    bridge.ScanScope.all => ScanScope.all,
    bridge.ScanScope.photo => ScanScope.photo,
    bridge.ScanScope.video => ScanScope.video,
    bridge.ScanScope.audio => ScanScope.audio,
    bridge.ScanScope.document => ScanScope.document,
    bridge.ScanScope.other => ScanScope.other,
  };
}

enum HashVerificationState { unverified, verified, mismatch, notAvailable, deferred }

/// Domain -> generated-DTO scan-scope mapping (used by [ScanRequest.toDto]).
extension ScanScopeBridgeX on ScanScope {
  bridge.ScanScope toBridge() => switch (this) {
        ScanScope.all => bridge.ScanScope.all,
        ScanScope.photo => bridge.ScanScope.photo,
        ScanScope.video => bridge.ScanScope.video,
        ScanScope.audio => bridge.ScanScope.audio,
        ScanScope.document => bridge.ScanScope.document,
        ScanScope.other => bridge.ScanScope.other,
      };
}

extension HashVerificationStateDtoX on bridge.HashVerificationState {
  HashVerificationState toDomain() => switch (this) {
    bridge.HashVerificationState.unverified => HashVerificationState.unverified,
    bridge.HashVerificationState.verified => HashVerificationState.verified,
    bridge.HashVerificationState.mismatch => HashVerificationState.mismatch,
    bridge.HashVerificationState.notAvailable => HashVerificationState.notAvailable,
    bridge.HashVerificationState.deferred => HashVerificationState.deferred,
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

/// Independent per-category access state (Phase 3A preparation).
/// [engineImplemented] is false for categories without a genuine engine
/// in this build — such categories must never be presented as scannable.
class CategoryAccess {
  const CategoryAccess({
    required this.category,
    required this.status,
    this.reasonCode,
    required this.engineImplemented,
  });

  factory CategoryAccess.fromDto(bridge.CategoryAccessDto dto) => CategoryAccess(
        category: dto.category.toDomain(),
        status: dto.status.toDomain(),
        reasonCode: dto.reasonCode,
        engineImplemented: dto.engineImplemented,
      );

  final FileCategory category;
  final CapabilityStatus status;
  final String? reasonCode;
  final bool engineImplemented;
}

/// Access state for a non-category plane (SAF locations, removable storage).
class PlaneAccess {
  const PlaneAccess({required this.status, this.reasonCode});

  factory PlaneAccess.fromDto(bridge.PlaneAccessDto dto) => PlaneAccess(
        status: dto.status.toDomain(),
        reasonCode: dto.reasonCode,
      );

  final CapabilityStatus status;
  final String? reasonCode;
}

/// Genuine per-category accounting from the retained candidate store.
class CategoryCount {
  const CategoryCount({
    required this.category,
    required this.published,
    required this.verifiedDeleted,
  });

  factory CategoryCount.fromDto(bridge.CategoryCountDto dto) => CategoryCount(
        category: dto.category.toDomain(),
        published: dto.published,
        verifiedDeleted: dto.verifiedDeleted,
      );

  final FileCategory category;
  final int published;
  final int verifiedDeleted;
}

class CapabilitySnapshot {
  const CapabilitySnapshot({
    required this.contractVersion,
    required this.sdkInt,
    required this.photoAccess,
    this.videoAccess = MediaAccessState.denied,
    this.audioAccess = MediaAccessState.denied,
    required this.mediaStoreTrashSupported,
    required this.allFilesAccessGranted,
    required this.sources,
    required this.volumes,
    this.categoryAccess = const <CategoryAccess>[],
    this.safAccess = const PlaneAccess(status: CapabilityStatus.denied, reasonCode: 'no_saf_grant'),
    this.removableAccess = const PlaneAccess(status: CapabilityStatus.unmounted, reasonCode: 'no_removable_volume'),
  });

  factory CapabilitySnapshot.fromDto(bridge.CapabilitySnapshotDto dto) => CapabilitySnapshot(
        contractVersion: dto.contractVersion,
        sdkInt: dto.sdkInt,
        photoAccess: dto.photoAccess.toDomain(),
        videoAccess: dto.videoAccess.toDomain(),
        audioAccess: dto.audioAccess.toDomain(),
        mediaStoreTrashSupported: dto.mediaStoreTrashSupported,
        allFilesAccessGranted: dto.allFilesAccessGranted,
        sources: dto.sources.map(SourceCapability.fromDto).toList(),
        volumes: dto.volumes.map(VolumeInfo.fromDto).toList(),
        categoryAccess: dto.categoryAccess.map(CategoryAccess.fromDto).toList(),
        safAccess: PlaneAccess.fromDto(dto.safAccess),
        removableAccess: PlaneAccess.fromDto(dto.removableAccess),
      );

  final int contractVersion;
  final int sdkInt;
  final PhotoAccessState photoAccess;
  /// Independent video access state (Phase 4A).
  final MediaAccessState videoAccess;
  /// Independent audio access state (Phase 4A).
  final MediaAccessState audioAccess;
  final bool mediaStoreTrashSupported;
  final bool allFilesAccessGranted;
  final List<SourceCapability> sources;
  final List<VolumeInfo> volumes;

  /// Independent per-category states; absent/empty in older fixtures.
  final List<CategoryAccess> categoryAccess;
  final PlaneAccess safAccess;
  final PlaneAccess removableAccess;
}

class PermissionResult {
  const PermissionResult({
    required this.photoAccess,
    this.videoAccess = MediaAccessState.denied,
    this.audioAccess = MediaAccessState.denied,
    required this.fullAccessGranted,
  });

  factory PermissionResult.fromDto(bridge.PermissionResultDto dto) => PermissionResult(
        photoAccess: dto.photoAccess.toDomain(),
        videoAccess: dto.videoAccess.toDomain(),
        audioAccess: dto.audioAccess.toDomain(),
        fullAccessGranted: dto.fullAccessGranted,
      );

  final PhotoAccessState photoAccess;
  final MediaAccessState videoAccess;
  final MediaAccessState audioAccess;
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
    this.category = FileCategory.photo,
    this.fileFormat = FileFormat.unknown,
    this.mimeType,
    this.durationMs,
    this.pageCount,
    this.hashVerificationState = HashVerificationState.unverified,
    this.previewAvailable = false,
    this.encrypted = false,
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
        category: dto.category.toDomain(),
        fileFormat: dto.fileFormat.toDomain(),
        mimeType: dto.mimeType,
        durationMs: dto.durationMs,
        pageCount: dto.pageCount,
        hashVerificationState: dto.hashVerificationState.toDomain(),
        previewAvailable: dto.previewAvailable,
        encrypted: dto.encrypted,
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

  /// Phase 3A multi-file facts. Category-specific fields are null unless
  /// genuinely measured; nothing here is inferred from a filename.
  final FileCategory category;
  final FileFormat fileFormat;
  final String? mimeType;
  final int? durationMs;
  final int? pageCount;
  final HashVerificationState hashVerificationState;
  final bool previewAvailable;
  /// Validated structure declares encryption (Phase 5A).
  final bool encrypted;
}

/// Presentation-only grouping of distinct candidates by verified
/// identical content (FR-21, Phase 7 §8). The key is the native
/// canonical exact-content group id (complete SHA-256 + measured
/// length, assigned only for VERIFIED hashes): candidates with
/// deferred, unverified, missing or size-only evidence carry no group
/// id and are never grouped. Returns only groups of 2+ members in
/// first-seen order. Grouping never merges identities: every member
/// keeps its own candidateId, evidence and restorability, and
/// consumers must count distinct items — not groups — as
/// recovered/restorable totals.
Map<String, List<RecoveryCandidate>> groupIdenticalContent(
  Iterable<RecoveryCandidate> candidates,
) {
  final byGroup = <String, List<RecoveryCandidate>>{};
  for (final candidate in candidates) {
    final groupId = candidate.exactDuplicateGroupId;
    if (groupId == null || groupId.isEmpty) continue;
    byGroup.putIfAbsent(groupId, () => <RecoveryCandidate>[]).add(candidate);
  }
  byGroup.removeWhere((_, members) => members.length < 2);
  return byGroup;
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
    this.identicalContentExtraCopies = 0,
    this.invalidOrInaccessibleCount = 0,
    // Phase 3 file-walk accounting (walk sources only; zero elsewhere).
    this.survivingCopiesValidated = 0,
    this.thumbnailArtifactsValidated = 0,
    this.hiddenArtifactsValidated = 0,
    this.identityDuplicatesSuppressed = 0,
    this.activeMediaExcluded = 0,
    this.filteredIrrelevantCount = 0,
    this.locationsInaccessible = 0,
    this.directoriesInspected = 0,
    // Phase 4 binary-carving accounting (carving source only; zero elsewhere).
    this.containersDiscovered = 0,
    this.containersInspected = 0,
    this.bytesScanned = 0,
    this.signatureMatches = 0,
    this.structurallyValidSegments = 0,
    this.invalidSegments = 0,
    this.truncatedSegments = 0,
    this.embeddedImagesValidated = 0,
    this.embeddedThumbnailsValidated = 0,
    this.activeComparisonBudgetExhausted = 0,
    this.budgetLimitEvents = 0,
    // Phase 4A lazy-hash accounting (trash sources only; zero elsewhere).
    this.deferredHashCount = 0,
    // Phase 5 shared/backup/removable accounting (walk sources only).
    this.messagingArtifactsValidated = 0,
    this.backupArtifactsValidated = 0,
    this.removableVolumeFilesInspected = 0,
    // Phase 5A document/archive accounting.
    this.encryptedFileCount = 0,
    this.unsupportedFormatCount = 0,
    this.publicationGateRejections = 0,
    this.insufficientProvenanceRejections = 0,
    this.staleCandidateRejections = 0,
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
        identicalContentExtraCopies: dto.identicalContentExtraCopies,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
        survivingCopiesValidated: dto.survivingCopiesValidated,
        thumbnailArtifactsValidated: dto.thumbnailArtifactsValidated,
        hiddenArtifactsValidated: dto.hiddenArtifactsValidated,
        identityDuplicatesSuppressed: dto.identityDuplicatesSuppressed,
        activeMediaExcluded: dto.activeMediaExcluded,
        filteredIrrelevantCount: dto.filteredIrrelevantCount,
        locationsInaccessible: dto.locationsInaccessible,
        directoriesInspected: dto.directoriesInspected,
        containersDiscovered: dto.containersDiscovered,
        containersInspected: dto.containersInspected,
        bytesScanned: dto.bytesScanned,
        signatureMatches: dto.signatureMatches,
        structurallyValidSegments: dto.structurallyValidSegments,
        invalidSegments: dto.invalidSegments,
        truncatedSegments: dto.truncatedSegments,
        embeddedImagesValidated: dto.embeddedImagesValidated,
        embeddedThumbnailsValidated: dto.embeddedThumbnailsValidated,
        activeComparisonBudgetExhausted: dto.activeComparisonBudgetExhausted,
        budgetLimitEvents: dto.budgetLimitEvents,
        deferredHashCount: dto.deferredHashCount,
        messagingArtifactsValidated: dto.messagingArtifactsValidated,
        backupArtifactsValidated: dto.backupArtifactsValidated,
        removableVolumeFilesInspected: dto.removableVolumeFilesInspected,
        encryptedFileCount: dto.encryptedFileCount,
        unsupportedFormatCount: dto.unsupportedFormatCount,
        publicationGateRejections: dto.publicationGateRejections,
        insufficientProvenanceRejections:
            dto.insufficientProvenanceRejections,
        staleCandidateRejections: dto.staleCandidateRejections,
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
  final int identicalContentExtraCopies;
  final int invalidOrInaccessibleCount;
  /// Valid E3 surviving copies published (Phase 3 walk sources only;
  /// zero for non-file sources).
  final int survivingCopiesValidated;

  /// Valid E4 thumbnail-class artifacts published (Phase 3).
  final int thumbnailArtifactsValidated;

  /// Published artifacts from hidden/temp/extensionless locations.
  final int hiddenArtifactsValidated;

  /// Same-item rediscoveries suppressed by walk identity checks.
  final int identityDuplicatesSuppressed;

  /// Files excluded because they are (or byte-match) active gallery media.
  final int activeMediaExcluded;

  /// Valid images filtered as icons/stickers/tiny assets.
  final int filteredIrrelevantCount;

  /// Discovery locations that existed but could not be read.
  final int locationsInaccessible;

  /// Directories actually descended by bounded walks.
  final int directoriesInspected;

  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for sources/sessions that do not carve).
  /// Artifact-provenance containers presented to the carving source.
  final int containersDiscovered;

  /// Containers actually opened and signature-scanned.
  final int containersInspected;

  /// Container bytes read by the streaming signature scanner.
  final int bytesScanned;

  /// Signature offsets structurally attempted.
  final int signatureMatches;

  /// Segments passing full structural parsing.
  final int structurallyValidSegments;

  /// Segments rejected as malformed/self-contradictory.
  final int invalidSegments;

  /// Segments cut short by container EOF or segment bounds.
  final int truncatedSegments;

  /// Embedded segments passing structural parse + decode validation.
  final int embeddedImagesValidated;

  /// Genuine embedded EXIF thumbnails passing decode validation.
  final int embeddedThumbnailsValidated;

  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  final int activeComparisonBudgetExhausted;

  /// Hard budget stops (container bytes, attempts, traversal) hit.
  final int budgetLimitEvents;
  /// Candidates published with a deferred (T-34) hash by this source.
  final int deferredHashCount;
  /// Validated artifacts published from messaging-shared locations
  /// (Phase 5; zero for non-walk sources).
  final int messagingArtifactsValidated;
  /// Legacy diagnostics counter. Phase 9 correction disables generic
  /// backup provenance, so production should not publish these candidates.
  final int backupArtifactsValidated;
  /// Files inspected on removable volumes during walks (Phase 5).
  final int removableVolumeFilesInspected;
  /// Files whose validated structure declares encryption (Phase 5A).
  final int encryptedFileCount;
  /// Files rejected as unsupported formats (Phase 5A).
  final int unsupportedFormatCount;

  /// Candidates the emitting source produced but the centralized
  /// Phase 6 publication gate refused to publish (contract v9).
  final int publicationGateRejections;

  /// Gate rejections for incoherent evidence/class/hash/format claims.
  final int insufficientProvenanceRejections;

  /// Gate rejections for stale identity (session/hash mismatch).
  final int staleCandidateRejections;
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
    this.identicalContentExtraCopies = 0,
    this.invalidOrInaccessibleCount = 0,
    this.publishedCandidates = 0,
    this.restorationVerifiedCount = 0,
    this.restorationFailedCount = 0,
    // Phase 8 restoration outcome counts (stable keys; empty pre-v11).
    this.restoreOutcomeCounts = const <String, int>{},
    // Phase 9 (v12) genuine performance instrumentation by stable key
    // (measured ms/counts only; absent key = unavailable, never estimated).
    this.performanceCounts = const <String, int>{},
    // Phase 3 aggregated walk accounting (walk sources only; zero elsewhere).
    this.survivingCopiesValidated = 0,
    this.thumbnailArtifactsValidated = 0,
    this.hiddenArtifactsValidated = 0,
    this.identityDuplicatesSuppressed = 0,
    this.activeMediaExcluded = 0,
    this.filteredIrrelevantCount = 0,
    this.locationsInaccessible = 0,
    this.directoriesInspected = 0,
    // Phase 4 binary-carving accounting (carving source only; zero elsewhere).
    this.containersDiscovered = 0,
    this.containersInspected = 0,
    this.bytesScanned = 0,
    this.signatureMatches = 0,
    this.structurallyValidSegments = 0,
    this.invalidSegments = 0,
    this.truncatedSegments = 0,
    this.embeddedImagesValidated = 0,
    this.embeddedThumbnailsValidated = 0,
    this.activeComparisonBudgetExhausted = 0,
    this.budgetLimitEvents = 0,
    // Phase 4A hash-state accounting.
    this.deferredHashCount = 0,
    this.verifiedHashCount = 0,
    // Phase 5 aggregated shared/backup/removable accounting.
    this.messagingArtifactsValidated = 0,
    this.backupArtifactsValidated = 0,
    this.removableVolumeFilesInspected = 0,
    // Phase 5A aggregated document/archive accounting.
    this.encryptedFileCount = 0,
    this.unsupportedFormatCount = 0,
    this.publicationGateRejections = 0,
    this.insufficientProvenanceRejections = 0,
    this.staleCandidateRejections = 0,
    // Phase 7 (v10) identity/reconciliation accounting.
    this.rawDiscoveries = 0,
    this.validatedDiscoveries = 0,
    this.uniquePublishedCandidates = 0,
    this.repeatedPhysicalDiscoveriesSuppressed = 0,
    this.exactContentGroupCount = 0,
    this.identicalContentRetainedCopies = 0,
    this.categoryConflictsRejected = 0,
    this.sourceDomainConflicts = 0,
    this.unresolvedIdentityRelationships = 0,
    this.candidateUpdates = 0,
    this.categoryCounts = const <CategoryCount>[],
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
        identicalContentExtraCopies: dto.identicalContentExtraCopies,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
        publishedCandidates: dto.publishedCandidates,
        restorationVerifiedCount: dto.restorationVerifiedCount,
        restorationFailedCount: dto.restorationFailedCount,
        restoreOutcomeCounts: dto.restoreOutcomeCounts,
        performanceCounts: dto.performanceCounts,
        survivingCopiesValidated: dto.survivingCopiesValidated,
        thumbnailArtifactsValidated: dto.thumbnailArtifactsValidated,
        hiddenArtifactsValidated: dto.hiddenArtifactsValidated,
        identityDuplicatesSuppressed: dto.identityDuplicatesSuppressed,
        activeMediaExcluded: dto.activeMediaExcluded,
        filteredIrrelevantCount: dto.filteredIrrelevantCount,
        locationsInaccessible: dto.locationsInaccessible,
        directoriesInspected: dto.directoriesInspected,
        containersDiscovered: dto.containersDiscovered,
        containersInspected: dto.containersInspected,
        bytesScanned: dto.bytesScanned,
        signatureMatches: dto.signatureMatches,
        structurallyValidSegments: dto.structurallyValidSegments,
        invalidSegments: dto.invalidSegments,
        truncatedSegments: dto.truncatedSegments,
        embeddedImagesValidated: dto.embeddedImagesValidated,
        embeddedThumbnailsValidated: dto.embeddedThumbnailsValidated,
        activeComparisonBudgetExhausted: dto.activeComparisonBudgetExhausted,
        budgetLimitEvents: dto.budgetLimitEvents,
        deferredHashCount: dto.deferredHashCount,
        verifiedHashCount: dto.verifiedHashCount,
        messagingArtifactsValidated: dto.messagingArtifactsValidated,
        backupArtifactsValidated: dto.backupArtifactsValidated,
        removableVolumeFilesInspected: dto.removableVolumeFilesInspected,
        encryptedFileCount: dto.encryptedFileCount,
        unsupportedFormatCount: dto.unsupportedFormatCount,
        publicationGateRejections: dto.publicationGateRejections,
        insufficientProvenanceRejections:
            dto.insufficientProvenanceRejections,
        staleCandidateRejections: dto.staleCandidateRejections,
        rawDiscoveries: dto.rawDiscoveries,
        validatedDiscoveries: dto.validatedDiscoveries,
        uniquePublishedCandidates: dto.uniquePublishedCandidates,
        repeatedPhysicalDiscoveriesSuppressed:
            dto.repeatedPhysicalDiscoveriesSuppressed,
        exactContentGroupCount: dto.exactContentGroupCount,
        identicalContentRetainedCopies: dto.identicalContentRetainedCopies,
        categoryConflictsRejected: dto.categoryConflictsRejected,
        sourceDomainConflicts: dto.sourceDomainConflicts,
        unresolvedIdentityRelationships:
            dto.unresolvedIdentityRelationships,
        candidateUpdates: dto.candidateUpdates,
        categoryCounts: dto.categoryCounts.map(CategoryCount.fromDto).toList(),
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
  final int identicalContentExtraCopies;
  final int invalidOrInaccessibleCount;
  final int publishedCandidates;
  final int restorationVerifiedCount;
  final int restorationFailedCount;

  /// Phase 8 restoration outcome counts by stable key (e.g.
  /// copies_verified, integrity_failures, stale_candidates,
  /// permission_denials, storage_failures, cancelled, skipped,
  /// bytes_copied, bytes_verified, cleanup_failures).
  final Map<String, int> restoreOutcomeCounts;

  /// Phase 9 (v12) measured performance instrumentation (stable keys;
  /// see Diagnostics.performanceCounts). Empty for pre-v12 snapshots.
  final Map<String, int> performanceCounts;

  /// Valid E3 surviving copies published (Phase 3 walk sources only;
  /// zero for non-file sources).
  final int survivingCopiesValidated;

  /// Valid E4 thumbnail-class artifacts published (Phase 3).
  final int thumbnailArtifactsValidated;

  /// Published artifacts from hidden/temp/extensionless locations.
  final int hiddenArtifactsValidated;

  /// Same-item rediscoveries suppressed by walk identity checks.
  final int identityDuplicatesSuppressed;

  /// Files excluded because they are (or byte-match) active gallery media.
  final int activeMediaExcluded;

  /// Valid images filtered as icons/stickers/tiny assets.
  final int filteredIrrelevantCount;

  /// Discovery locations that existed but could not be read.
  final int locationsInaccessible;

  /// Directories actually descended by bounded walks.
  final int directoriesInspected;

  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for sources/sessions that do not carve).
  /// Artifact-provenance containers presented to the carving source.
  final int containersDiscovered;

  /// Containers actually opened and signature-scanned.
  final int containersInspected;

  /// Container bytes read by the streaming signature scanner.
  final int bytesScanned;

  /// Signature offsets structurally attempted.
  final int signatureMatches;

  /// Segments passing full structural parsing.
  final int structurallyValidSegments;

  /// Segments rejected as malformed/self-contradictory.
  final int invalidSegments;

  /// Segments cut short by container EOF or segment bounds.
  final int truncatedSegments;

  /// Embedded segments passing structural parse + decode validation.
  final int embeddedImagesValidated;

  /// Genuine embedded EXIF thumbnails passing decode validation.
  final int embeddedThumbnailsValidated;

  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  final int activeComparisonBudgetExhausted;

  /// Hard budget stops (container bytes, attempts, traversal) hit.
  final int budgetLimitEvents;
  /// Published candidates with a deferred (T-34) hash.
  final int deferredHashCount;
  /// Published candidates with an in-scan verified SHA-256.
  final int verifiedHashCount;
  /// Validated artifacts published from messaging-shared locations
  /// (Phase 5; zero for non-walk sources).
  final int messagingArtifactsValidated;
  /// Legacy diagnostics counter. Phase 9 correction disables generic
  /// backup provenance, so production should not publish these candidates.
  final int backupArtifactsValidated;
  /// Files inspected on removable volumes during walks (Phase 5).
  final int removableVolumeFilesInspected;
  /// Files whose validated structure declares encryption (Phase 5A).
  final int encryptedFileCount;
  /// Files rejected as unsupported formats (Phase 5A).
  final int unsupportedFormatCount;

  /// Candidates the emitting source produced but the centralized
  /// Phase 6 publication gate refused to publish (contract v9).
  final int publicationGateRejections;

  /// Gate rejections for incoherent evidence/class/hash/format claims.
  final int insufficientProvenanceRejections;

  /// Gate rejections for stale identity (session/hash mismatch).
  final int staleCandidateRejections;

  /// Phase 7 (contract v10) identity/reconciliation accounting.
  /// Every candidate emission reaching the coordinator (pre-gate).
  final int rawDiscoveries;

  /// Candidates the publication gate accepted (pre-reconciliation).
  final int validatedDiscoveries;

  /// Authoritative distinct retained candidates (store size).
  final int uniquePublishedCandidates;

  /// Proven physical repeats suppressed by the reconciler.
  final int repeatedPhysicalDiscoveriesSuppressed;

  /// Distinct verified exact-content groups with 2+ retained members.
  final int exactContentGroupCount;

  /// Retained candidates beyond the first in each verified group.
  final int identicalContentRetainedCopies;

  /// Gate refusals for category outside the scan scope.
  final int categoryConflictsRejected;

  /// Same-artifact reconciliations with differing domain assertions.
  final int sourceDomainConflicts;

  /// Retained candidates without provable physical identity.
  final int unresolvedIdentityRelationships;

  /// Retained rows replaced in place by stronger-evidence rediscovery.
  final int candidateUpdates;

  /// Per-category counts (terminal only; empty while running).
  final List<CategoryCount> categoryCounts;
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

/// How a restoration actually happened (Phase 8). Honest routing:
/// originalLocation means the exact item was un-trashed in place;
/// the copy values mean a NEW verified file was saved elsewhere and
/// the source was left untouched. Copies are never presented as
/// original-location restorations.
enum RestorationMethod {
  none,
  originalLocation,
  recoveredCopy,
  thumbnailCopy,
  cacheCopy,
  embeddedExtraction,
}

/// Wire-name mapping with forward-compatible fallback to [none].
RestorationMethod restorationMethodFromWire(String? wire) =>
    switch (wire) {
      'originalLocation' => RestorationMethod.originalLocation,
      'recoveredCopy' => RestorationMethod.recoveredCopy,
      'thumbnailCopy' => RestorationMethod.thumbnailCopy,
      'cacheCopy' => RestorationMethod.cacheCopy,
      'embeddedExtraction' => RestorationMethod.embeddedExtraction,
      _ => RestorationMethod.none,
    };

class RestoreItemResult {
  const RestoreItemResult({
    required this.candidateId,
    required this.status,
    required this.failureReason,
    this.destinationUri,
    this.savedFileName,
    this.hashVerificationState = HashVerificationState.unverified,
    this.restorationMethod = RestorationMethod.none,
    this.stage = '',
    this.bytesTransferred = 0,
  });

  factory RestoreItemResult.fromDto(bridge.RestoreItemResultDto dto) => RestoreItemResult(
        candidateId: dto.candidateId,
        status: dto.status.toDomain(),
        failureReason: dto.failureReason.toDomain(),
        destinationUri: dto.destinationUri,
        savedFileName: dto.savedFileName,
        hashVerificationState: dto.hashVerificationState.toDomain(),
        restorationMethod: restorationMethodFromWire(dto.restorationMethod),
        stage: dto.stage,
        bytesTransferred: dto.bytesTransferred,
      );

  final String candidateId;
  final RestorationStatus status;
  final FailureReason failureReason;
  final String? destinationUri;
  /// Provider-confirmed filename actually created by restoration.
  final String? savedFileName;
  /// Hash state for this item; RESTORED is always verified (Phase 4A:
  /// deferred media is fully hashed at restore time before reporting).
  final HashVerificationState hashVerificationState;
  /// How restoration actually happened (Phase 8); none until restored.
  final RestorationMethod restorationMethod;
  /// Terminal transaction stage name (Phase 8), e.g. 'completed'.
  final String stage;
  /// Bytes copied for this item (Phase 8; 0 for un-trash).
  final int bytesTransferred;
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

  /// Phase 8: items cancelled before completion (never counted restored).
  int get cancelledCount => items
      .where((i) => i.status == RestorationStatus.cancelled)
      .length;
}

/// Durable transaction requiring user review because an output may exist but
/// the app cannot safely identify or clean it. The bridge deliberately omits
/// raw provider URIs and filesystem paths.
class UnresolvedRestore {
  const UnresolvedRestore({
    required this.transactionId,
    required this.requestedFileName,
    required this.state,
    required this.updatedAtEpochMs,
    required this.mayHaveOutput,
    this.selectedFolderLabel,
    required this.retryAvailable,
  });

  factory UnresolvedRestore.fromDto(bridge.UnresolvedRestoreDto dto) =>
      UnresolvedRestore(
        transactionId: dto.transactionId,
        requestedFileName: dto.requestedFileName,
        state: dto.state,
        updatedAtEpochMs: dto.updatedAtEpochMs,
        mayHaveOutput: dto.mayHaveOutput,
        selectedFolderLabel: dto.selectedFolderLabel,
        retryAvailable: dto.retryAvailable,
      );

  final String transactionId;
  final String requestedFileName;
  final String state;
  final int updatedAtEpochMs;
  final bool mayHaveOutput;
  final String? selectedFolderLabel;
  final bool retryAvailable;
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
    this.scope = ScanScope.all,
    this.continueIncomplete = false,
  });

  bridge.ScanRequestDto toDto() => bridge.ScanRequestDto(
        contractVersion: contractVersion,
        sourceIds: sourceIds,
        batchSize: batchSize,
        maxConcurrency: maxConcurrency,
        scope: scope.toBridge(),
        continueIncomplete: continueIncomplete,
      );

  final int contractVersion;
  final List<String>? sourceIds;
  final int batchSize;
  final int maxConcurrency;

  /// Phase 4: resume incomplete (budget-truncated/cancelled) walks from
  /// saved traversal checkpoints instead of restarting coverage.
  final bool continueIncomplete;

  /// Unified (all) or single-category-family scan. Default all preserves
  /// the existing photo flow (only the photo engine is implemented).
  final ScanScope scope;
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
    this.identicalContentExtraCopies = 0,
    this.invalidOrInaccessibleCount = 0,
    this.publishedCandidates = 0,
    this.restorationVerifiedCount = 0,
    this.restorationFailedCount = 0,
    // Phase 8 restoration outcome counts (stable keys; empty pre-v11).
    this.restoreOutcomeCounts = const <String, int>{},
    // Phase 9 (v12) genuine performance instrumentation by stable key
    // (measured ms/counts only; absent key = unavailable, never estimated).
    this.performanceCounts = const <String, int>{},
    // Phase 3 aggregated walk accounting (walk sources only; zero elsewhere).
    this.survivingCopiesValidated = 0,
    this.thumbnailArtifactsValidated = 0,
    this.hiddenArtifactsValidated = 0,
    this.identityDuplicatesSuppressed = 0,
    this.activeMediaExcluded = 0,
    this.filteredIrrelevantCount = 0,
    this.locationsInaccessible = 0,
    this.directoriesInspected = 0,
    // Phase 4 binary-carving accounting (carving source only; zero elsewhere).
    this.containersDiscovered = 0,
    this.containersInspected = 0,
    this.bytesScanned = 0,
    this.signatureMatches = 0,
    this.structurallyValidSegments = 0,
    this.invalidSegments = 0,
    this.truncatedSegments = 0,
    this.embeddedImagesValidated = 0,
    this.embeddedThumbnailsValidated = 0,
    this.activeComparisonBudgetExhausted = 0,
    this.budgetLimitEvents = 0,
    // Phase 4A hash-state accounting.
    this.deferredHashCount = 0,
    this.verifiedHashCount = 0,
    // Phase 5 aggregated shared/backup/removable accounting.
    this.messagingArtifactsValidated = 0,
    this.backupArtifactsValidated = 0,
    this.removableVolumeFilesInspected = 0,
    // Phase 5A aggregated document/archive accounting.
    this.encryptedFileCount = 0,
    this.unsupportedFormatCount = 0,
    this.publicationGateRejections = 0,
    this.insufficientProvenanceRejections = 0,
    this.staleCandidateRejections = 0,
    // Phase 7 (v10) identity/reconciliation accounting.
    this.rawDiscoveries = 0,
    this.validatedDiscoveries = 0,
    this.uniquePublishedCandidates = 0,
    this.repeatedPhysicalDiscoveriesSuppressed = 0,
    this.exactContentGroupCount = 0,
    this.identicalContentRetainedCopies = 0,
    this.categoryConflictsRejected = 0,
    this.sourceDomainConflicts = 0,
    this.unresolvedIdentityRelationships = 0,
    this.candidateUpdates = 0,
    this.categoryCounts = const <CategoryCount>[],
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
        identicalContentExtraCopies: dto.identicalContentExtraCopies,
        invalidOrInaccessibleCount: dto.invalidOrInaccessibleCount,
        publishedCandidates: dto.publishedCandidates,
        restorationVerifiedCount: dto.restorationVerifiedCount,
        restorationFailedCount: dto.restorationFailedCount,
        restoreOutcomeCounts: dto.restoreOutcomeCounts,
        performanceCounts: dto.performanceCounts,
        survivingCopiesValidated: dto.survivingCopiesValidated,
        thumbnailArtifactsValidated: dto.thumbnailArtifactsValidated,
        hiddenArtifactsValidated: dto.hiddenArtifactsValidated,
        identityDuplicatesSuppressed: dto.identityDuplicatesSuppressed,
        activeMediaExcluded: dto.activeMediaExcluded,
        filteredIrrelevantCount: dto.filteredIrrelevantCount,
        locationsInaccessible: dto.locationsInaccessible,
        directoriesInspected: dto.directoriesInspected,
        containersDiscovered: dto.containersDiscovered,
        containersInspected: dto.containersInspected,
        bytesScanned: dto.bytesScanned,
        signatureMatches: dto.signatureMatches,
        structurallyValidSegments: dto.structurallyValidSegments,
        invalidSegments: dto.invalidSegments,
        truncatedSegments: dto.truncatedSegments,
        embeddedImagesValidated: dto.embeddedImagesValidated,
        embeddedThumbnailsValidated: dto.embeddedThumbnailsValidated,
        activeComparisonBudgetExhausted: dto.activeComparisonBudgetExhausted,
        budgetLimitEvents: dto.budgetLimitEvents,
        deferredHashCount: dto.deferredHashCount,
        verifiedHashCount: dto.verifiedHashCount,
        messagingArtifactsValidated: dto.messagingArtifactsValidated,
        backupArtifactsValidated: dto.backupArtifactsValidated,
        removableVolumeFilesInspected: dto.removableVolumeFilesInspected,
        encryptedFileCount: dto.encryptedFileCount,
        unsupportedFormatCount: dto.unsupportedFormatCount,
        publicationGateRejections: dto.publicationGateRejections,
        insufficientProvenanceRejections:
            dto.insufficientProvenanceRejections,
        staleCandidateRejections: dto.staleCandidateRejections,
        rawDiscoveries: dto.rawDiscoveries,
        validatedDiscoveries: dto.validatedDiscoveries,
        uniquePublishedCandidates: dto.uniquePublishedCandidates,
        repeatedPhysicalDiscoveriesSuppressed:
            dto.repeatedPhysicalDiscoveriesSuppressed,
        exactContentGroupCount: dto.exactContentGroupCount,
        identicalContentRetainedCopies: dto.identicalContentRetainedCopies,
        categoryConflictsRejected: dto.categoryConflictsRejected,
        sourceDomainConflicts: dto.sourceDomainConflicts,
        unresolvedIdentityRelationships:
            dto.unresolvedIdentityRelationships,
        candidateUpdates: dto.candidateUpdates,
        categoryCounts: dto.categoryCounts.map(CategoryCount.fromDto).toList(),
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
  final int identicalContentExtraCopies;
  final int invalidOrInaccessibleCount;
  final int publishedCandidates;
  final int restorationVerifiedCount;
  final int restorationFailedCount;

  /// Phase 8 restoration outcome counts by stable key (e.g.
  /// copies_verified, integrity_failures, stale_candidates,
  /// permission_denials, storage_failures, cancelled, skipped,
  /// bytes_copied, bytes_verified, cleanup_failures).
  final Map<String, int> restoreOutcomeCounts;

  /// Phase 9 (v12) measured performance instrumentation (stable keys;
  /// see Diagnostics.performanceCounts). Empty for pre-v12 snapshots.
  final Map<String, int> performanceCounts;

  /// Valid E3 surviving copies published (Phase 3 walk sources only;
  /// zero for non-file sources).
  final int survivingCopiesValidated;

  /// Valid E4 thumbnail-class artifacts published (Phase 3).
  final int thumbnailArtifactsValidated;

  /// Published artifacts from hidden/temp/extensionless locations.
  final int hiddenArtifactsValidated;

  /// Same-item rediscoveries suppressed by walk identity checks.
  final int identityDuplicatesSuppressed;

  /// Files excluded because they are (or byte-match) active gallery media.
  final int activeMediaExcluded;

  /// Valid images filtered as icons/stickers/tiny assets.
  final int filteredIrrelevantCount;

  /// Discovery locations that existed but could not be read.
  final int locationsInaccessible;

  /// Directories actually descended by bounded walks.
  final int directoriesInspected;

  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for sources/sessions that do not carve).
  /// Artifact-provenance containers presented to the carving source.
  final int containersDiscovered;

  /// Containers actually opened and signature-scanned.
  final int containersInspected;

  /// Container bytes read by the streaming signature scanner.
  final int bytesScanned;

  /// Signature offsets structurally attempted.
  final int signatureMatches;

  /// Segments passing full structural parsing.
  final int structurallyValidSegments;

  /// Segments rejected as malformed/self-contradictory.
  final int invalidSegments;

  /// Segments cut short by container EOF or segment bounds.
  final int truncatedSegments;

  /// Embedded segments passing structural parse + decode validation.
  final int embeddedImagesValidated;

  /// Genuine embedded EXIF thumbnails passing decode validation.
  final int embeddedThumbnailsValidated;

  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  final int activeComparisonBudgetExhausted;

  /// Hard budget stops (container bytes, attempts, traversal) hit.
  final int budgetLimitEvents;
  final int deferredHashCount;
  final int verifiedHashCount;
  /// Validated artifacts published from messaging-shared locations
  /// (Phase 5; zero for non-walk sources).
  final int messagingArtifactsValidated;
  /// Legacy diagnostics counter. Phase 9 correction disables generic
  /// backup provenance, so production should not publish these candidates.
  final int backupArtifactsValidated;
  /// Files inspected on removable volumes during walks (Phase 5).
  final int removableVolumeFilesInspected;
  /// Files whose validated structure declares encryption (Phase 5A).
  final int encryptedFileCount;
  /// Files rejected as unsupported formats (Phase 5A).
  final int unsupportedFormatCount;

  /// Candidates the emitting source produced but the centralized
  /// Phase 6 publication gate refused to publish (contract v9).
  final int publicationGateRejections;

  /// Gate rejections for incoherent evidence/class/hash/format claims.
  final int insufficientProvenanceRejections;

  /// Gate rejections for stale identity (session/hash mismatch).
  final int staleCandidateRejections;

  /// Phase 7 (contract v10) identity/reconciliation accounting.
  /// Every candidate emission reaching the coordinator (pre-gate).
  final int rawDiscoveries;

  /// Candidates the publication gate accepted (pre-reconciliation).
  final int validatedDiscoveries;

  /// Authoritative distinct retained candidates (store size).
  final int uniquePublishedCandidates;

  /// Proven physical repeats suppressed by the reconciler.
  final int repeatedPhysicalDiscoveriesSuppressed;

  /// Distinct verified exact-content groups with 2+ retained members.
  final int exactContentGroupCount;

  /// Retained candidates beyond the first in each verified group.
  final int identicalContentRetainedCopies;

  /// Gate refusals for category outside the scan scope.
  final int categoryConflictsRejected;

  /// Same-artifact reconciliations with differing domain assertions.
  final int sourceDomainConflicts;

  /// Retained candidates without provable physical identity.
  final int unresolvedIdentityRelationships;

  /// Retained rows replaced in place by stronger-evidence rediscovery.
  final int candidateUpdates;

  /// Per-category counts at termination (mirrors Diagnostics).
  final List<CategoryCount> categoryCounts;
}
