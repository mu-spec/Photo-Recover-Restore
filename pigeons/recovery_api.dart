// Pigeon schema for All File Recovery & Restore — Phase 15A (contract v14).
// v14 changes (additive): exposes unresolved possible-output transactions for
// user review and a narrowly guarded explicit retry authorization action.
// v13 changes (additive): RestoreItemResultDto gains savedFileName from the
// destination provider's confirmed final display name; SAF legacy destinations
// remain content URIs and are still gated by exact restoration authorization.
// v12 changes (additive): DiagnosticsDto/ScanTerminatedDto gain
// performanceCounts (genuine Phase 9 instrumentation by stable key).
// v11 changes (additive): restoreOutcomeCounts + openExternalFile /
// shareRestoredFile / cancelRestoration host methods.
// Phase 4A (contract v6) history follows.
//
// v6 changes (additive, both generated sides regenerated together):
//  * New enum MediaAccessState (per-category video/audio access).
//  * HashVerificationState gains deferred (T-34 lazy hashing);
//    ExistingMediaRelationship gains unknown (comparison could not run).
//  * FileFormat gains amr/awb voice-note formats.
//  * CapabilitySnapshotDto / PermissionResultDto gain videoAccess +
//    audioAccess (independent per-category planes).
//  * RestoreItemResultDto gains hashVerificationState (deferred media is
//    verified at restore time before RESTORED is reported).
//  * SourceOutcomeDto gains deferredHashCount; DiagnosticsDto /
//    ScanTerminatedDto gain deferredHashCount + verifiedHashCount.
//  * RecoveryHostApi gains requestMediaAccess (category-scoped runtime
//    permissions), playAudio/stopAudioPlayback (genuine user-initiated
//    candidate playback); RecoveryEventApi gains onAudioPlaybackFinished.
//  * Video/audio E1 trash engines land (previously prepared configs).
//
// v4 changes (additive, both generated sides regenerated together):
//  * SourceOutcomeDto / DiagnosticsDto / ScanTerminatedDto gain Phase 3
//    file-walk accounting: survivingCopiesValidated,
//    thumbnailArtifactsValidated, hiddenArtifactsValidated,
//    identityDuplicatesSuppressed, activeMediaExcluded,
//    filteredIrrelevantCount, locationsInaccessible, directoriesInspected.
//    Phase 3 adds genuine hidden/cache/thumbnail survivor sources (E3/E4);
//    these counters keep their diagnostics auditable per source.
//
// v3 changes (both generated sides regenerated together, Pigeon 30.0.4):
//  * New enums: FileCategory, FileFormat, ScanScope, HashVerificationState.
//  * CandidateDto gains category, fileFormat, mimeType, durationMs,
//    pageCount, hashVerificationState, previewAvailable. Category-specific
//    facts stay nullable and are null unless genuinely measured.
//  * CapabilitySnapshotDto gains per-category access states, plus SAF and
//    removable-storage plane states (Phase 3A prepares the model; only the
//    photo engine is implemented, other categories report honestly).
//  * ScanRequestDto gains a scan scope (all/photo/video/audio/document/other).
//  * Diagnostics/termination gain per-category published+verified counts.
//  * duplicateCandidates is renamed identicalContentExtraCopies: identical
//    bytes are grouped for presentation only; distinct trashed items are
//    never rejected or discarded (FR-21).
//
// v2 changes (additive, both generated sides regenerated together):
//  * CandidateDto gains trashExpiresAtEpochMs (MediaStore DATE_EXPIRES).
//  * DiagnosticsDto gains Phase 2 accounting counters (records inspected,
//    verified deleted, rejected ordinary, duplicates, invalid/inaccessible,
//    published, restoration verified/failed).
//  * New CandidatePreviewDto + RecoveryHostApi.getCandidatePreview for the
//    genuine per-candidate preview pipeline (native returns a bounded,
//    correctly oriented preview file in app-private cache; no image bytes
//    cross the bridge).
//
// This file is the single source of truth for the Flutter <-> Kotlin contract.
// It contains declarations only (no method bodies). Generated code:
//   Dart:   lib/bridge/recovery_api.g.dart
//   Kotlin: android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryApi.g.kt
// Both sides MUST be generated with the exact Pigeon version 30.0.5 pinned in
// pubspec.yaml and locked in pubspec.lock. Regenerate after any edit here;
// never hand-edit the generated files.
//
// Design rules:
//  * No image bytes or unbounded candidate collections cross the bridge.
//    Candidates move in bounded batches and pages; unresolved-restore summaries
//    are capped by the durable journal's 1000-record capacity.
//  * Every versioned DTO carries contractVersion (see recoveryContractVersion).
//  * Sensitive filesystem paths are never sent for logging; locator URIs are
//    opaque authorised references used only for preview/restore in later phases.
import 'package:pigeon/pigeon.dart';

/// Regeneration (from the repository root; pubspec pins Pigeon 30.0.5):
///   flutter pub get --enforce-lockfile
///   dart run pigeon --input pigeons/recovery_api.dart
/// Outputs: lib/bridge/recovery_api.g.dart and
///   android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryApi.g.kt
@ConfigurePigeon(
  PigeonOptions(
    dartOut: 'lib/bridge/recovery_api.g.dart',
    kotlinOut: 'android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryApi.g.kt',
    kotlinOptions: KotlinOptions(
      package: 'app.photorecovery.photo_recovery.engine.bridge',
    ),
    dartPackageName: 'photo_recovery',
  ),
)

const int recoveryContractVersion = 14;

// ---------------------------------------------------------------------------
// Enums (wire representation is owned by Pigeon; Dart mirrors these exactly)
// ---------------------------------------------------------------------------

enum PhotoAccessState {
  legacyFullAccess,
  fullAccess,
  selectedAccess,
  denied,
  unsupported,
}

/// Per-category media access for video/audio (Phase 4A). Evaluated
/// independently of photo access: a video grant never implies audio
/// access. Selected access exists for video only (API 34+ shared
/// visual-user-selected grant); audio is full-or-denied.
enum MediaAccessState {
  legacyFullAccess,
  fullAccess,
  selectedAccess,
  denied,
  unsupported,
}

enum CapabilityStatus {
  available,
  limited,
  denied,
  unsupported,
  inaccessible,
  unmounted,
}

/// Access planes must never be conflated (see ANDROID_COMPATIBILITY_AND_POLICY
/// §3.1). [allFilesAccess] and [usbHostMassStorage] are reserved for future,
/// separately-gated variants and are never granted by the baseline build.
enum AccessPlane {
  mediaStore,
  legacyFileSystem,
  saf,
  allFilesAccess,
  usbHostMassStorage,
}

enum VolumeState {
  mounted,
  mountedReadOnly,
  unmounted,
  removed,
  checking,
  unknown,
}

enum SourceDomain {
  galleryCamera,
  downloadsSaved,
  screenshots,
  messagingShared,
  backupShared,
  cacheThumbnails,
  sdCardOtherStorage,
  unknownSource,
}

/// The five locked recovery classes (PRD §8 / FR-08).
enum RecoveryClass {
  verifiedDeleted,
  possibleSurvivingCopy,
  cachedOrThumbnail,
  existingMedia,
  invalidOrIrrelevant,
}

enum EvidenceTier {
  e1MediaStoreTrashed,
  e2OemBin,
  e3SurvivingCopy,
  e4ThumbnailQuality,
  none,
}

enum QualityClass { fullSize, thumbnailSize, unknown }

enum ExistingMediaRelationship {
  none,
  identicalActiveCopyExists,
  isActiveMedia,
  /// The active-copy comparison could not run (deferred hash, exhausted
  /// budget, unreadable rows). Unknown stays unknown — never reported as
  /// "no copy in the gallery".
  unknown,
}

enum ValidationStatus {
  pending,
  valid,
  invalidStructure,
  decodeFailed,
  truncated,
  unsupportedFormat,
}

enum CandidateAccessibility {
  accessible,
  inaccessible,
  permissionDenied,
  volumeUnmounted,
  sourceUnsupported,
}

enum RestorationEligibility {
  eligible,
  eligibleRedundant,
  ineligible,
}

enum RestorationStatus { notRestored, restored, failed, skipped, cancelled }

enum FailureReason {
  none,
  permissionDenied,
  volumeUnmounted,
  sourceFailed,
  invalidImage,
  decodeFailed,
  ioError,
  staleCandidate,
  hashMismatch,
  userCancelled,
  restorationUnavailable,
  insufficientSpace,
  destinationUnavailable,
  sourceChanged,
  integrityVerificationFailed,
  unknown,
}

enum ImageFormat { jpeg, png, webp, heif, avif, gif, unknown }

enum LocatorKind {
  mediaStoreUri,
  filePath,
  safUri,
  embeddedInContainer,
  exifThumbnailOfHost,
}

enum ScanTerminalState { running, completed, partial, cancelled, failed }

/// Multi-file categories (Phase 3A). Photo is the only implemented category
/// in this build; the others exist so contracts are category-aware now and
/// engines can land per-category in Phases 4A/5A without another migration.
enum FileCategory { photo, video, audio, document, archive, other }

/// Validated format identity. UNKNOWN means no format was verified; OTHER is
/// a verified format outside the named set. Values are format *identities*,
/// not claims that a validator for them exists in this build.
enum FileFormat {
  unknown,
  jpeg,
  png,
  webp,
  heif,
  avif,
  gif,
  mp4,
  mov,
  mkv,
  avi,
  webm,
  threeGp,
  mp3,
  wav,
  aac,
  m4a,
  flac,
  ogg,
  amr,
  awb,
  pdf,
  doc,
  docx,
  xls,
  xlsx,
  ppt,
  pptx,
  txt,
  csv,
  rtf,
  odt,
  ods,
  odp,
  zip,
  rar,
  sevenZip,
  other,
}

/// Scan scope: unified (all) or one category family. There are no
/// Standard/Deep modes.
enum ScanScope { all, photo, video, audio, document, other }

/// Whether the candidate's content hash was verified against its bytes
/// during this scan (photo validation hashes genuinely; large-media policy
/// arrives with the video engine).
enum HashVerificationState { unverified, verified, mismatch, notAvailable, deferred }

enum SourceScanStatus {
  completed,
  failed,
  skippedNotAuthorised,
  skippedUnmounted,
  cancelled,
}

// ---------------------------------------------------------------------------
// DTOs
// ---------------------------------------------------------------------------

class SourceCapabilityDto {
  SourceCapabilityDto({required this.sourceId, required this.status, required this.plane, this.reasonCode});
  String sourceId;
  CapabilityStatus status;
  AccessPlane plane;
  String? reasonCode;
}

class VolumeInfoDto {
  VolumeInfoDto({required this.volumeId, this.mediaStoreVolumeName, required this.label, required this.isPrimary, required this.isRemovable, required this.isEmulated, required this.state, required this.mediaStoreIndexed, required this.fileSystemReadable, required this.safGranted});
  String volumeId;
  String? mediaStoreVolumeName;
  String label;
  bool isPrimary;
  bool isRemovable;
  bool isEmulated;
  VolumeState state;
  bool mediaStoreIndexed;
  bool fileSystemReadable;
  bool safGranted;
}

class CategoryAccessDto {
  CategoryAccessDto({required this.category, required this.status, this.reasonCode, required this.engineImplemented});
  FileCategory category;
  CapabilityStatus status;
  String? reasonCode;
  /// True only when a genuine recovery engine for this category is
  /// implemented in this build. False categories must never be presented
  /// as scannable.
  bool engineImplemented;
}

class PlaneAccessDto {
  PlaneAccessDto({required this.status, this.reasonCode});
  CapabilityStatus status;
  String? reasonCode;
}

class CategoryCountDto {
  CategoryCountDto({required this.category, required this.published, required this.verifiedDeleted});
  FileCategory category;
  int published;
  int verifiedDeleted;
}

class CapabilitySnapshotDto {
  CapabilitySnapshotDto({required this.contractVersion, required this.sdkInt, required this.photoAccess, required this.videoAccess, required this.audioAccess, required this.mediaStoreTrashSupported, required this.allFilesAccessGranted, required this.sources, required this.volumes, required this.categoryAccess, required this.safAccess, required this.removableAccess});
  int contractVersion;
  int sdkInt;
  PhotoAccessState photoAccess;
  /// Independent video access state (Phase 4A).
  MediaAccessState videoAccess;
  /// Independent audio access state (Phase 4A).
  MediaAccessState audioAccess;
  bool mediaStoreTrashSupported;
  bool allFilesAccessGranted;
  List<SourceCapabilityDto> sources;
  List<VolumeInfoDto> volumes;
  /// Independent per-category access states (Phase 3A preparation).
  List<CategoryAccessDto> categoryAccess;
  PlaneAccessDto safAccess;
  PlaneAccessDto removableAccess;
}

class PermissionResultDto {
  PermissionResultDto({required this.photoAccess, required this.videoAccess, required this.audioAccess, required this.fullAccessGranted});
  PhotoAccessState photoAccess;
  MediaAccessState videoAccess;
  MediaAccessState audioAccess;
  bool fullAccessGranted;
}

class SafGrantDto {
  SafGrantDto({required this.treeUri, this.volumeId});
  String treeUri;
  String? volumeId;
}

class SafRequestResultDto {
  SafRequestResultDto({required this.granted, this.grant, this.reasonCode});
  bool granted;
  SafGrantDto? grant;
  String? reasonCode;
}

class ScanRequestDto {
  ScanRequestDto({required this.contractVersion, this.sourceIds, required this.batchSize, required this.maxConcurrency, required this.scope, required this.continueIncomplete});
  int contractVersion;
  List<String>? sourceIds;
  int batchSize;
  int maxConcurrency;
  ScanScope scope;
  /// Phase 4: resume budget-truncated/cancelled walks from their saved
  /// traversal checkpoints instead of restarting coverage from zero.
  bool continueIncomplete;
}

class CandidateDto {
  CandidateDto({required this.candidateId, required this.sessionId, required this.sourceId, required this.domain, required this.volumeId, required this.locatorKind, this.locatorUri, this.hostLocatorUri, this.containerOffset, this.containerLength, required this.format, this.widthPx, this.heightPx, this.sizeBytes, this.capturedAtEpochMs, required this.discoveredAtEpochMs, required this.evidenceTier, required this.qualityClass, required this.existingMediaRelationship, this.sha256, this.perceptualHash, required this.validationStatus, required this.accessibility, required this.restorationEligibility, required this.restorationStatus, required this.failureReason, required this.recoveryClass, this.displayName, this.exactDuplicateGroupId, this.perceptualGroupId, required this.category, required this.fileFormat, this.mimeType, this.durationMs, this.pageCount, required this.hashVerificationState, required this.previewAvailable, required this.encrypted});
  String candidateId;
  String sessionId;
  String sourceId;
  SourceDomain domain;
  String volumeId;
  LocatorKind locatorKind;
  String? locatorUri;
  String? hostLocatorUri;
  int? containerOffset;
  int? containerLength;
  ImageFormat format;
  int? widthPx;
  int? heightPx;
  int? sizeBytes;
  int? capturedAtEpochMs;
  int discoveredAtEpochMs;
  EvidenceTier evidenceTier;
  QualityClass qualityClass;
  ExistingMediaRelationship existingMediaRelationship;
  String? sha256;
  String? perceptualHash;
  ValidationStatus validationStatus;
  CandidateAccessibility accessibility;
  RestorationEligibility restorationEligibility;
  RestorationStatus restorationStatus;
  FailureReason failureReason;
  RecoveryClass recoveryClass;
  String? displayName;
  String? exactDuplicateGroupId;
  String? perceptualGroupId;
  /// MediaStore DATE_EXPIRES (ms since epoch) for trashed items; null when
  /// the provider reports no expiry or for non-trash candidates.
  int? trashExpiresAtEpochMs;
  // Phase 3A multi-file facts. Category-specific fields are null unless
  // genuinely measured from the candidate's bytes/provider row.
  FileCategory category;
  FileFormat fileFormat;
  String? mimeType;
  int? durationMs;
  int? pageCount;
  HashVerificationState hashVerificationState;
  /// True when the genuine preview pipeline can produce a preview for this
  /// candidate (category/format supported), regardless of whether a
  /// preview file has been generated yet.
  bool previewAvailable;
  /// True when the validated structure declares encryption (Phase 5A).
  bool encrypted;
}

class CandidatePreviewDto {
  CandidatePreviewDto({required this.candidateId, required this.available, this.filePath, this.widthPx, this.heightPx, this.reasonCode});
  String candidateId;
  /// True only when a genuine preview of this candidate was produced.
  bool available;
  /// App-private cache file containing the bounded JPEG preview. Null when
  /// [available] is false. Never a stock/decorative substitute.
  String? filePath;
  int? widthPx;
  int? heightPx;
  /// Machine-readable reason when unavailable (not_found, inaccessible,
  /// decode_failed, permission_denied, ...). No paths or photo content.
  String? reasonCode;
}

class ScanProgressDto {
  ScanProgressDto({required this.sessionId, required this.sourceId, required this.itemsScanned, required this.candidatesFound, this.messageCode});
  String sessionId;
  String sourceId;
  int itemsScanned;
  int candidatesFound;
  String? messageCode;
}

class CandidateBatchDto {
  CandidateBatchDto({required this.sessionId, required this.candidates});
  String sessionId;
  List<CandidateDto> candidates;
}

class SourceOutcomeDto {
  SourceOutcomeDto({required this.sessionId, required this.sourceId, required this.status, required this.candidatesEmitted, required this.failureReason, this.detailCode, required this.recordsInspected, required this.verifiedDeletedCandidates, required this.rejectedOrdinaryPhotos, required this.identicalContentExtraCopies, required this.invalidOrInaccessibleCount, required this.survivingCopiesValidated, required this.thumbnailArtifactsValidated, required this.hiddenArtifactsValidated, required this.identityDuplicatesSuppressed, required this.activeMediaExcluded, required this.filteredIrrelevantCount, required this.locationsInaccessible, required this.directoriesInspected, required this.containersDiscovered, required this.containersInspected, required this.bytesScanned, required this.signatureMatches, required this.structurallyValidSegments, required this.invalidSegments, required this.truncatedSegments, required this.embeddedImagesValidated, required this.embeddedThumbnailsValidated, required this.activeComparisonBudgetExhausted, required this.budgetLimitEvents, required this.deferredHashCount, required this.messagingArtifactsValidated, required this.backupArtifactsValidated, required this.removableVolumeFilesInspected, required this.encryptedFileCount, required this.unsupportedFormatCount, required this.publicationGateRejections, required this.insufficientProvenanceRejections, required this.staleCandidateRejections});
  String sessionId;
  String sourceId;
  SourceScanStatus status;
  int candidatesEmitted;
  FailureReason failureReason;
  String? detailCode;
  // Phase 2 per-source accounting (genuinely reported by the source).
  int recordsInspected;
  int verifiedDeletedCandidates;
  int rejectedOrdinaryPhotos;
  /// Published candidates beyond the first in each identical-content
  /// (same SHA-256) group. Presentation grouping only: every distinct
  /// item was published and stays individually restorable (FR-21).
  int identicalContentExtraCopies;
  int invalidOrInaccessibleCount;
  // Phase 3 file-walk accounting (genuinely reported by walk sources;
  // zero for sources that do not walk files).
  /// Valid E3 surviving copies published by this source.
  int survivingCopiesValidated;
  /// Valid E4 thumbnail-class artifacts published by this source.
  int thumbnailArtifactsValidated;
  /// Published artifacts found in hidden/temp/extensionless locations.
  int hiddenArtifactsValidated;
  /// Same underlying item rediscovered via another plane/source and
  /// suppressed (identity-level; distinct identical-byte items are kept).
  int identityDuplicatesSuppressed;
  /// Files excluded because they are, or byte-match, active gallery media.
  int activeMediaExcluded;
  /// Valid images filtered as icons/stickers/tiny assets.
  int filteredIrrelevantCount;
  /// Discovery locations that existed but could not be read.
  int locationsInaccessible;
  /// Directories actually descended by bounded walks.
  int directoriesInspected;
  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for all other sources/sessions).
  /// Artifact-provenance containers presented to the carving source.
  int containersDiscovered;
  /// Containers actually opened and signature-scanned.
  int containersInspected;
  /// Container bytes read by the streaming signature scanner.
  int bytesScanned;
  /// Signature offsets structurally attempted.
  int signatureMatches;
  /// Segments passing full structural parsing.
  int structurallyValidSegments;
  /// Segments rejected as malformed/self-contradictory.
  int invalidSegments;
  /// Segments cut short by container EOF or segment bounds.
  int truncatedSegments;
  /// Embedded segments passing structural parse + decode validation.
  int embeddedImagesValidated;
  /// Genuine embedded EXIF thumbnails passing decode validation.
  int embeddedThumbnailsValidated;
  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  int activeComparisonBudgetExhausted;
  /// Hard budget stops (container bytes, attempts, traversal) hit.
  int budgetLimitEvents;
  // Phase 4A lazy-hash accounting (genuinely reported by this source).
  /// Candidates published with a deferred (T-34) hash state — full
  /// hash verified at restore time, never presented as verified.
  int deferredHashCount;
  // Phase 5 shared/backup/removable accounting (genuinely reported by
  // walk sources; zero for sources that do not walk shared storage).
  int messagingArtifactsValidated;
  int backupArtifactsValidated;
  int removableVolumeFilesInspected;
  // Phase 5A document/archive accounting.
  int encryptedFileCount;
  int unsupportedFormatCount;
  /// Phase 6 (v9): emitted candidates rejected by the centralized
  /// publication gate for this source/session.
  int publicationGateRejections;
  int insufficientProvenanceRejections;
  int staleCandidateRejections;

}

class ScanTerminatedDto {
  ScanTerminatedDto({required this.sessionId, required this.state, required this.totalCandidates, required this.sources, required this.failureReason, this.detailCode, required this.recordsInspected, required this.verifiedDeletedCandidates, required this.rejectedOrdinaryPhotos, required this.identicalContentExtraCopies, required this.invalidOrInaccessibleCount, required this.publishedCandidates, required this.restorationVerifiedCount, required this.restorationFailedCount, required this.categoryCounts, required this.survivingCopiesValidated, required this.thumbnailArtifactsValidated, required this.hiddenArtifactsValidated, required this.identityDuplicatesSuppressed, required this.activeMediaExcluded, required this.filteredIrrelevantCount, required this.locationsInaccessible, required this.directoriesInspected, required this.containersDiscovered, required this.containersInspected, required this.bytesScanned, required this.signatureMatches, required this.structurallyValidSegments, required this.invalidSegments, required this.truncatedSegments, required this.embeddedImagesValidated, required this.embeddedThumbnailsValidated, required this.activeComparisonBudgetExhausted, required this.budgetLimitEvents, required this.deferredHashCount, required this.verifiedHashCount, required this.messagingArtifactsValidated, required this.backupArtifactsValidated, required this.removableVolumeFilesInspected, required this.encryptedFileCount, required this.unsupportedFormatCount, required this.publicationGateRejections, required this.insufficientProvenanceRejections, required this.staleCandidateRejections, required this.rawDiscoveries, required this.validatedDiscoveries, required this.uniquePublishedCandidates, required this.repeatedPhysicalDiscoveriesSuppressed, required this.exactContentGroupCount, required this.identicalContentRetainedCopies, required this.categoryConflictsRejected, required this.sourceDomainConflicts, required this.unresolvedIdentityRelationships, required this.candidateUpdates, required this.restoreOutcomeCounts, required this.performanceCounts});
  String sessionId;
  ScanTerminalState state;
  int totalCandidates;
  List<SourceOutcomeDto> sources;
  FailureReason failureReason;
  String? detailCode;
  // Phase 2 aggregated accounting at termination (mirrors DiagnosticsDto).
  int recordsInspected;
  int verifiedDeletedCandidates;
  int rejectedOrdinaryPhotos;
  int identicalContentExtraCopies;
  int invalidOrInaccessibleCount;
  int publishedCandidates;
  int restorationVerifiedCount;
  int restorationFailedCount;
  /// Per-category published/verified-deleted counts (Phase 3A; categories
  /// without an implemented engine are absent — they were not scanned).
  List<CategoryCountDto> categoryCounts;
  // Phase 3 aggregated walk accounting (mirrors DiagnosticsDto).
  int survivingCopiesValidated;
  int thumbnailArtifactsValidated;
  int hiddenArtifactsValidated;
  int identityDuplicatesSuppressed;
  int activeMediaExcluded;
  int filteredIrrelevantCount;
  int locationsInaccessible;
  int directoriesInspected;
  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for all other sources/sessions).
  /// Artifact-provenance containers presented to the carving source.
  int containersDiscovered;
  /// Containers actually opened and signature-scanned.
  int containersInspected;
  /// Container bytes read by the streaming signature scanner.
  int bytesScanned;
  /// Signature offsets structurally attempted.
  int signatureMatches;
  /// Segments passing full structural parsing.
  int structurallyValidSegments;
  /// Segments rejected as malformed/self-contradictory.
  int invalidSegments;
  /// Segments cut short by container EOF or segment bounds.
  int truncatedSegments;
  /// Embedded segments passing structural parse + decode validation.
  int embeddedImagesValidated;
  /// Genuine embedded EXIF thumbnails passing decode validation.
  int embeddedThumbnailsValidated;
  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  int activeComparisonBudgetExhausted;
  /// Hard budget stops (container bytes, attempts, traversal) hit.
  int budgetLimitEvents;
  // Phase 4A hash-state accounting (aggregated from retained candidates).
  int deferredHashCount;
  int verifiedHashCount;
  // Phase 5 aggregated shared/backup/removable accounting.
  int messagingArtifactsValidated;
  int backupArtifactsValidated;
  int removableVolumeFilesInspected;
  // Phase 5A aggregated document/archive accounting.
  int encryptedFileCount;
  int unsupportedFormatCount;
  /// Phase 6 (v9): emitted candidates rejected by the centralized
  /// publication gate for this source/session.
  int publicationGateRejections;
  int insufficientProvenanceRejections;
  int staleCandidateRejections;
  /// Phase 7 (v10) identity/reconciliation accounting.
  /// Every candidate emission reaching the coordinator (pre-gate).
  int rawDiscoveries;
  /// Candidates the publication gate accepted (pre-reconciliation).
  int validatedDiscoveries;
  /// Authoritative distinct retained candidates (store size).
  int uniquePublishedCandidates;
  /// Proven physical repeats suppressed by the reconciler.
  int repeatedPhysicalDiscoveriesSuppressed;
  /// Distinct verified exact-content groups with 2+ retained members.
  int exactContentGroupCount;
  /// Retained candidates beyond the first in each verified content group.
  int identicalContentRetainedCopies;
  /// Gate refusals for category outside the scan scope.
  int categoryConflictsRejected;
  /// Same-artifact reconciliations with differing domain assertions.
  int sourceDomainConflicts;
  /// Retained candidates without provable physical identity.
  int unresolvedIdentityRelationships;
  /// Retained rows replaced in place by stronger-evidence rediscovery.
  int candidateUpdates;
  /// Phase 8 restoration outcome counts (stable keys, e.g.
  /// copies_verified, integrity_failures, stale_candidates,
  /// permission_denials, storage_failures, cancelled, skipped,
  /// bytes_copied, bytes_verified, cleanup_failures).
  Map<String, int> restoreOutcomeCounts;
  /// Phase 9 (v12) genuine performance instrumentation (measured
  /// milliseconds/counts by stable key; absent = unavailable).
  Map<String, int> performanceCounts;

}

class DiagnosticsDto {
  DiagnosticsDto({required this.sessionId, required this.contractVersion, required this.state, required this.totalCandidates, required this.progressEventsDropped, required this.candidateBatchesDropped, required this.elapsedMs, required this.sources, required this.failureReason, this.detailCode, required this.recordsInspected, required this.verifiedDeletedCandidates, required this.rejectedOrdinaryPhotos, required this.identicalContentExtraCopies, required this.invalidOrInaccessibleCount, required this.publishedCandidates, required this.restorationVerifiedCount, required this.restorationFailedCount, required this.categoryCounts, required this.survivingCopiesValidated, required this.thumbnailArtifactsValidated, required this.hiddenArtifactsValidated, required this.identityDuplicatesSuppressed, required this.activeMediaExcluded, required this.filteredIrrelevantCount, required this.locationsInaccessible, required this.directoriesInspected, required this.containersDiscovered, required this.containersInspected, required this.bytesScanned, required this.signatureMatches, required this.structurallyValidSegments, required this.invalidSegments, required this.truncatedSegments, required this.embeddedImagesValidated, required this.embeddedThumbnailsValidated, required this.activeComparisonBudgetExhausted, required this.budgetLimitEvents, required this.deferredHashCount, required this.verifiedHashCount, required this.messagingArtifactsValidated, required this.backupArtifactsValidated, required this.removableVolumeFilesInspected, required this.encryptedFileCount, required this.unsupportedFormatCount, required this.publicationGateRejections, required this.insufficientProvenanceRejections, required this.staleCandidateRejections, required this.rawDiscoveries, required this.validatedDiscoveries, required this.uniquePublishedCandidates, required this.repeatedPhysicalDiscoveriesSuppressed, required this.exactContentGroupCount, required this.identicalContentRetainedCopies, required this.categoryConflictsRejected, required this.sourceDomainConflicts, required this.unresolvedIdentityRelationships, required this.candidateUpdates, required this.restoreOutcomeCounts, required this.performanceCounts});
  String sessionId;
  int contractVersion;
  ScanTerminalState state;
  int totalCandidates;
  int progressEventsDropped;
  int candidateBatchesDropped;
  int elapsedMs;
  List<SourceOutcomeDto> sources;
  FailureReason failureReason;
  String? detailCode;
  /// Phase 2 accounting (all zero for sessions without a reporting source).
  int recordsInspected;
  int verifiedDeletedCandidates;
  int rejectedOrdinaryPhotos;
  int identicalContentExtraCopies;
  int invalidOrInaccessibleCount;
  int publishedCandidates;
  int restorationVerifiedCount;
  int restorationFailedCount;
  /// Per-category published/verified-deleted counts (Phase 3A; categories
  /// without an implemented engine are absent — they were not scanned).
  List<CategoryCountDto> categoryCounts;
  // Phase 3 aggregated walk accounting across source outcomes.
  /// Valid E3 surviving copies published in this session.
  int survivingCopiesValidated;
  /// Valid E4 thumbnail-class artifacts published in this session.
  int thumbnailArtifactsValidated;
  /// Published artifacts from hidden/temp/extensionless locations.
  int hiddenArtifactsValidated;
  /// Same-item rediscoveries suppressed across planes/sources.
  int identityDuplicatesSuppressed;
  /// Files excluded as (or byte-matching) active gallery media.
  int activeMediaExcluded;
  /// Valid images filtered as icons/stickers/tiny assets.
  int filteredIrrelevantCount;
  /// Discovery locations that existed but could not be read.
  int locationsInaccessible;
  /// Directories descended by bounded walks.
  int directoriesInspected;
  // Phase 4 binary-carving accounting (genuinely reported by the carving
  // source; zero for all other sources/sessions).
  /// Artifact-provenance containers presented to the carving source.
  int containersDiscovered;
  /// Containers actually opened and signature-scanned.
  int containersInspected;
  /// Container bytes read by the streaming signature scanner.
  int bytesScanned;
  /// Signature offsets structurally attempted.
  int signatureMatches;
  /// Segments passing full structural parsing.
  int structurallyValidSegments;
  /// Segments rejected as malformed/self-contradictory.
  int invalidSegments;
  /// Segments cut short by container EOF or segment bounds.
  int truncatedSegments;
  /// Embedded segments passing structural parse + decode validation.
  int embeddedImagesValidated;
  /// Genuine embedded EXIF thumbnails passing decode validation.
  int embeddedThumbnailsValidated;
  /// Candidates whose active-relationship check could not run because
  /// the bounded comparison budget was exhausted (unknown, disclosed).
  int activeComparisonBudgetExhausted;
  /// Hard budget stops (container bytes, attempts, traversal) hit.
  int budgetLimitEvents;
  // Phase 4A hash-state accounting (aggregated from retained candidates).
  int deferredHashCount;
  int verifiedHashCount;
  // Phase 5 aggregated shared/backup/removable accounting.
  int messagingArtifactsValidated;
  int backupArtifactsValidated;
  int removableVolumeFilesInspected;
  // Phase 5A aggregated document/archive accounting.
  int encryptedFileCount;
  int unsupportedFormatCount;
  /// Phase 6 (v9): emitted candidates rejected by the centralized
  /// publication gate for this source/session.
  int publicationGateRejections;
  int insufficientProvenanceRejections;
  int staleCandidateRejections;
  /// Phase 7 (v10) identity/reconciliation accounting.
  /// Every candidate emission reaching the coordinator (pre-gate).
  int rawDiscoveries;
  /// Candidates the publication gate accepted (pre-reconciliation).
  int validatedDiscoveries;
  /// Authoritative distinct retained candidates (store size).
  int uniquePublishedCandidates;
  /// Proven physical repeats suppressed by the reconciler.
  int repeatedPhysicalDiscoveriesSuppressed;
  /// Distinct verified exact-content groups with 2+ retained members.
  int exactContentGroupCount;
  /// Retained candidates beyond the first in each verified content group.
  int identicalContentRetainedCopies;
  /// Gate refusals for category outside the scan scope.
  int categoryConflictsRejected;
  /// Same-artifact reconciliations with differing domain assertions.
  int sourceDomainConflicts;
  /// Retained candidates without provable physical identity.
  int unresolvedIdentityRelationships;
  /// Retained rows replaced in place by stronger-evidence rediscovery.
  int candidateUpdates;
  /// Phase 8 restoration outcome counts (stable keys, e.g.
  /// copies_verified, integrity_failures, stale_candidates,
  /// permission_denials, storage_failures, cancelled, skipped,
  /// bytes_copied, bytes_verified, cleanup_failures).
  Map<String, int> restoreOutcomeCounts;
  /// Phase 9 (v12) genuine performance instrumentation (measured
  /// milliseconds/counts by stable key; absent = unavailable).
  Map<String, int> performanceCounts;

}

class CandidatePageDto {
  CandidatePageDto({required this.sessionId, required this.totalMatching, required this.offset, required this.candidates, required this.hasMore});
  String sessionId;
  int totalMatching;
  int offset;
  List<CandidateDto> candidates;
  bool hasMore;
}

class RestoreRequestDto {
  RestoreRequestDto({required this.sessionId, required this.candidateIds});
  String sessionId;
  List<String> candidateIds;
}

class RestoreItemResultDto {
  RestoreItemResultDto({required this.candidateId, required this.status, required this.failureReason, this.destinationUri, required this.hashVerificationState, required this.restorationMethod, required this.stage, required this.bytesTransferred});
  String candidateId;
  RestorationStatus status;
  FailureReason failureReason;
  String? destinationUri;
  String? savedFileName;
  /// Hash state for this item. RESTORED always VERIFIED (deferred-hash
  /// media is fully hashed + re-verified at restore time, Phase 4A).
  HashVerificationState hashVerificationState;
  /// Phase 8 honest routing: originalLocation | recoveredCopy |
  /// thumbnailCopy | cacheCopy | embeddedExtraction | none.
  String restorationMethod;
  /// Phase 8 terminal transaction stage name (completed|failed|...).
  String stage;
  /// Phase 8 bytes actually copied for this item (0 for un-trash).
  int bytesTransferred;
}

class RestoreReportDto {
  RestoreReportDto({required this.restoredCount, required this.failedCount, required this.skippedCount, required this.items});
  int restoredCount;
  int failedCount;
  int skippedCount;
  List<RestoreItemResultDto> items;
}

/// Review-only summary; never exposes the raw SAF URI or a guessed output URI.
class UnresolvedRestoreDto {
  UnresolvedRestoreDto({
    required this.transactionId,
    required this.requestedFileName,
    required this.state,
    required this.updatedAtEpochMs,
    required this.mayHaveOutput,
    this.selectedFolderLabel,
    required this.retryAvailable,
  });
  String transactionId;
  String requestedFileName;
  String state;
  int updatedAtEpochMs;
  bool mayHaveOutput;
  String? selectedFolderLabel;
  bool retryAvailable;
}

// ---------------------------------------------------------------------------
// APIs
// ---------------------------------------------------------------------------

/// Commands implemented in Kotlin, called from Dart. Potentially blocking
/// device-status reads are asynchronous and run on the native IO dispatcher;
/// synchronous signatures are limited to immediate state/command operations.
@HostApi()
abstract class RecoveryHostApi {
  @async
  CapabilitySnapshotDto getCapabilities();

  /// Version-aware runtime permission request (in-context). Suspends until the
  /// user answers the system dialog, then returns the recomputed state.
  @async
  PermissionResultDto requestPhotoAccess();

  /// Category-scoped runtime permission request (Phase 4A): asks for the
  /// media permissions the given scopes need (photo/video/audio planes
  /// independently; API 34+ includes the shared selected-media grant for
  /// photo/video). Suspends until the user answers, then returns the
  /// recomputed per-category states.
  @async
  PermissionResultDto requestMediaAccess(List<ScanScope> scopes);

  /// Genuine user-initiated playback of one audio candidate's own bytes
  /// (Phase 4A). Returns true only when playback actually started;
  /// completion/stop/unavailability arrive via onAudioPlaybackFinished.
  /// Never autoplay: this is only called from an explicit Play action.
  @async
  bool playAudio(String sessionId, String candidateId);

  /// Stops any in-flight candidate playback and releases the player.
  void stopAudioPlayback();

  /// Phase 8 (§26): opens a restored file's locator in the user's
  /// chosen viewer app (ACTION_VIEW with a read grant, content URIs
  /// only). Returns true only when a viewer was genuinely launched;
  /// false when no activity/viewer is legitimately available. Never
  /// auto-executes and never exposes filesystem paths of other apps.
  @async
  bool openExternalFile(String locator);

  /// Phase 8 corrections (§6): user-initiated share of a validated
  /// restored file (same authorization as openExternalFile). True only
  /// when the share sheet genuinely launched.
  @async
  bool shareRestoredFile(String locator);

  /// Phase 8 corrections (§7): cancels the in-flight restoration, if
  /// any. Committed operations keep their actual outcomes; in-flight
  /// owned outputs are cleaned up by the coordinator.
  void cancelRestoration();

  @async
  List<VolumeInfoDto> getStorageVolumes();

  /// Launches the system SAF tree picker. Suspends until the user picks a
  /// folder or cancels. Baseline build has no other SAF entry point.
  @async
  SafRequestResultDto requestSafTreeAccess();

  @async
  List<SafGrantDto> getSafGrants();

  /// Starts a scan and returns its unique session id immediately. Returns an
  /// error (code `scan_already_running`) when a scan is already active.
  String startScan(ScanRequestDto request);

  /// True when the session was active and cancellation was requested.
  bool cancelScan(String sessionId);

  DiagnosticsDto getDiagnostics(String sessionId);

  /// Paginated, domain-filtered access to the retained candidate store.
  CandidatePageDto getCandidatesPage(
    String sessionId,
    SourceDomain? domainFilter,
    int offset,
    int limit,
  );

  /// Restoration contract (Phase 1: typed pipeline against the candidate
  /// store; byte-copying/un-trash mechanics land in Phases 2 and 8).
  @async
  RestoreReportDto restoreCandidates(RestoreRequestDto request);

  /// Lists durable transactions that may have created an output but cannot
  /// be safely reconciled. Returns summaries only, without raw URIs/paths.
  @async
  List<UnresolvedRestoreDto> getUnresolvedRestores();

  /// Records the user's explicit acknowledgment that a prior output may
  /// already exist. This never removes or searches for files; it only permits
  /// a separately initiated retry for this transaction's candidate.
  @async
  bool authorizeRestoreRetryAfterReview(String transactionId);

  /// Genuine preview for one validated candidate: loads the actual image
  /// through authorised native access, generates a bounded correctly
  /// oriented JPEG in app-private cache (lazy, cached, off the UI thread),
  /// and returns its file path + dimensions. Unavailable/corrupt content
  /// returns available=false with a reasonCode — never a substitute image.
  @async
  CandidatePreviewDto getCandidatePreview(
    String sessionId,
    String candidateId,
    int maxWidthPx,
  );
}

/// Typed scan-event stream implemented in Dart, called from Kotlin.
/// Events are notifications; the native candidate store is the source of
/// truth (the Dart side pulls pages), so a dropped progress event can never
/// lose candidates.
@FlutterApi()
abstract class RecoveryEventApi {
  void onScanProgress(ScanProgressDto event);
  void onCandidateBatch(CandidateBatchDto event);
  void onSourceFinished(SourceOutcomeDto event);
  void onScanTerminated(ScanTerminatedDto event);

  /// Audio playback finished (Phase 4A): reasonCode is one of
  /// completed / stopped / unavailable / error (machine-readable, never
  /// a path). The UI clears its playing state on any of these.
  void onAudioPlaybackFinished(String reasonCode);
}
