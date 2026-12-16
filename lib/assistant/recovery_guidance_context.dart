import '../domain/recovery_models.dart';

/// Privacy-safe, aggregate candidate facts consumed by the offline assistant.
/// Candidate IDs, names, URIs, content hashes, contents and preview bytes are
/// not exposed in this summary; opaque group keys remain transient in memory
/// solely to keep duplicate counts correct during incremental updates.
class GuidanceCandidateSummary {
  const GuidanceCandidateSummary({
    this.candidateCount = 0,
    this.verifiedTrashCount = 0,
    this.survivingCopyCount = 0,
    this.cacheCopyCount = 0,
    this.thumbnailCount = 0,
    this.embeddedImageCount = 0,
    this.encryptedCount = 0,
    this.unknownRelationshipCount = 0,
    this.byCategory = const <FileCategory, int>{},
    this.exactContentGroupCount = 0,
    this.identicalContentRetainedCopies = 0,
    Map<String, int>? exactGroupSizes = const <String, int>{},
  }) : _exactGroupSizes = exactGroupSizes ?? const <String, int>{};

  final int candidateCount;
  final int verifiedTrashCount;
  final int survivingCopyCount;
  final int cacheCopyCount;
  final int thumbnailCount;
  final int embeddedImageCount;
  final int encryptedCount;
  final int unknownRelationshipCount;
  final Map<FileCategory, int> byCategory;
  final int exactContentGroupCount;
  final int identicalContentRetainedCopies;
  // Transient opaque IDs are kept only to incrementally maintain exact counts.
  // They are neither exposed nor persisted in diagnostics or guidance records.
  final Map<String, int> _exactGroupSizes;

  static const empty = GuidanceCandidateSummary();

  factory GuidanceCandidateSummary.fromCandidates(
    Iterable<RecoveryCandidate> candidates,
  ) {
    var total = 0;
    var trash = 0;
    var surviving = 0;
    var cache = 0;
    var thumbnails = 0;
    var embedded = 0;
    var encrypted = 0;
    var unknownRelationship = 0;
    final categories = <FileCategory, int>{};
    final groupSizes = <String, int>{};
    for (final candidate in candidates) {
      total++;
      categories.update(candidate.category, (n) => n + 1, ifAbsent: () => 1);
      if (candidate.evidenceTier == EvidenceTier.e1MediaStoreTrashed) trash++;
      if (candidate.recoveryClass == RecoveryClass.possibleSurvivingCopy ||
          candidate.evidenceTier == EvidenceTier.e3SurvivingCopy) {
        surviving++;
      }
      final thumbnail = candidate.qualityClass == QualityClass.thumbnailSize ||
          candidate.evidenceTier == EvidenceTier.e4ThumbnailQuality ||
          candidate.locatorKind == LocatorKind.exifThumbnailOfHost;
      if (thumbnail) {
        thumbnails++;
      } else if (candidate.recoveryClass == RecoveryClass.cachedOrThumbnail) {
        cache++;
      }
      if (candidate.locatorKind == LocatorKind.embeddedInContainer) embedded++;
      if (candidate.encrypted) encrypted++;
      if (candidate.existingMediaRelationship == ExistingMediaRelationship.unknown) {
        unknownRelationship++;
      }
      _adjustGroup(groupSizes, candidate, 1);
    }
    final duplicates = _duplicateCounts(groupSizes);
    return GuidanceCandidateSummary(
      candidateCount: total,
      verifiedTrashCount: trash,
      survivingCopyCount: surviving,
      cacheCopyCount: cache,
      thumbnailCount: thumbnails,
      embeddedImageCount: embedded,
      encryptedCount: encrypted,
      unknownRelationshipCount: unknownRelationship,
      byCategory: Map<FileCategory, int>.unmodifiable(categories),
      exactContentGroupCount: duplicates.$1,
      identicalContentRetainedCopies: duplicates.$2,
      exactGroupSizes: Map<String, int>.unmodifiable(groupSizes),
    );
  }

  GuidanceCandidateSummary replace({
    RecoveryCandidate? previous,
    RecoveryCandidate? next,
  }) {
    var total = candidateCount;
    var trash = verifiedTrashCount;
    var surviving = survivingCopyCount;
    var cache = cacheCopyCount;
    var thumbnails = thumbnailCount;
    var embedded = embeddedImageCount;
    var encrypted = encryptedCount;
    var unknownRelationship = unknownRelationshipCount;
    final categories = Map<FileCategory, int>.of(byCategory);
    final groupSizes = Map<String, int>.of(_exactGroupSizes);

    void apply(RecoveryCandidate candidate, int delta) {
      total += delta;
      final categoryCount = (categories[candidate.category] ?? 0) + delta;
      if (categoryCount <= 0) {
        categories.remove(candidate.category);
      } else {
        categories[candidate.category] = categoryCount;
      }
      if (candidate.evidenceTier == EvidenceTier.e1MediaStoreTrashed) trash += delta;
      if (candidate.recoveryClass == RecoveryClass.possibleSurvivingCopy ||
          candidate.evidenceTier == EvidenceTier.e3SurvivingCopy) {
        surviving += delta;
      }
      final thumbnail = candidate.qualityClass == QualityClass.thumbnailSize ||
          candidate.evidenceTier == EvidenceTier.e4ThumbnailQuality ||
          candidate.locatorKind == LocatorKind.exifThumbnailOfHost;
      if (thumbnail) {
        thumbnails += delta;
      } else if (candidate.recoveryClass == RecoveryClass.cachedOrThumbnail) {
        cache += delta;
      }
      if (candidate.locatorKind == LocatorKind.embeddedInContainer) embedded += delta;
      if (candidate.encrypted) encrypted += delta;
      if (candidate.existingMediaRelationship == ExistingMediaRelationship.unknown) {
        unknownRelationship += delta;
      }
      _adjustGroup(groupSizes, candidate, delta);
    }

    if (previous != null) apply(previous, -1);
    if (next != null) apply(next, 1);
    final duplicates = _duplicateCounts(groupSizes);
    return GuidanceCandidateSummary(
      candidateCount: total,
      verifiedTrashCount: trash,
      survivingCopyCount: surviving,
      cacheCopyCount: cache,
      thumbnailCount: thumbnails,
      embeddedImageCount: embedded,
      encryptedCount: encrypted,
      unknownRelationshipCount: unknownRelationship,
      byCategory: Map<FileCategory, int>.unmodifiable(categories),
      exactContentGroupCount: duplicates.$1,
      identicalContentRetainedCopies: duplicates.$2,
      exactGroupSizes: Map<String, int>.unmodifiable(groupSizes),
    );
  }

  static void _adjustGroup(
    Map<String, int> groupSizes,
    RecoveryCandidate candidate,
    int delta,
  ) {
    final groupId = candidate.exactDuplicateGroupId;
    if (groupId == null || groupId.isEmpty) return;
    final count = (groupSizes[groupId] ?? 0) + delta;
    if (count <= 0) {
      groupSizes.remove(groupId);
    } else {
      groupSizes[groupId] = count;
    }
  }

  static (int, int) _duplicateCounts(Map<String, int> groupSizes) {
    var groups = 0;
    var retainedCopies = 0;
    for (final count in groupSizes.values) {
      if (count > 1) {
        groups++;
        retainedCopies += count - 1;
      }
    }
    return (groups, retainedCopies);
  }
}

/// Redacted aggregate restoration facts. It deliberately contains no
/// candidate IDs, destinations, paths, filenames or native error details.
class GuidanceRestoreSummary {
  const GuidanceRestoreSummary({
    this.restoredCount = 0,
    this.verifiedCount = 0,
    this.unverifiedCount = 0,
    this.failedCount = 0,
    this.skippedCount = 0,
    this.cancelledCount = 0,
    this.failureCounts = const <FailureReason, int>{},
  });

  final int restoredCount;
  final int verifiedCount;
  final int unverifiedCount;
  final int failedCount;
  final int skippedCount;
  final int cancelledCount;
  final Map<FailureReason, int> failureCounts;

  static const empty = GuidanceRestoreSummary();

  factory GuidanceRestoreSummary.fromReport(RestoreReport report) {
    var verified = 0;
    var unverified = 0;
    final failures = <FailureReason, int>{};
    for (final item in report.items) {
      if (item.status == RestorationStatus.restored) {
        if (item.hashVerificationState == HashVerificationState.verified) {
          verified++;
        } else {
          unverified++;
        }
      }
      if (item.status == RestorationStatus.failed ||
          item.status == RestorationStatus.skipped) {
        failures.update(item.failureReason, (n) => n + 1, ifAbsent: () => 1);
      }
    }
    final actualUnverified =
        (report.restoredCount - verified).clamp(0, report.restoredCount).toInt();
    return GuidanceRestoreSummary(
      restoredCount: report.restoredCount,
      verifiedCount: verified,
      unverifiedCount: actualUnverified > unverified ? actualUnverified : unverified,
      failedCount: report.failedCount,
      skippedCount: report.skippedCount,
      cancelledCount: report.cancelledCount,
      failureCounts: Map<FailureReason, int>.unmodifiable(failures),
    );
  }
}

/// Immutable authoritative input for deterministic local guidance.
/// Missing fields mean unknown—not false, denied or unsupported.
class RecoveryGuidanceContext {
  const RecoveryGuidanceContext({
    this.sdkInt,
    this.capabilitiesKnown = false,
    this.capabilitiesLoading = false,
    this.hasCapabilityError = false,
    this.photoAccess,
    this.videoAccess,
    this.audioAccess,
    this.categoryAccess = const <CategoryAccess>[],
    this.sourceCapabilities = const <SourceCapability>[],
    this.volumes = const <VolumeInfo>[],
    this.safAccess,
    this.safGrantCount = 0,
    this.removableAccess,
    this.mediaStoreTrashSupported,
    this.currentScope,
    this.sessionId,
    this.scanInProgress = false,
    this.restoreInProgress = false,
    this.scanTerminalState,
    this.scanFailureReason,
    this.scanDetailCode,
    this.sourceOutcomes = const <SourceOutcome>[],
    this.candidates = GuidanceCandidateSummary.empty,
    this.repeatedPhysicalDiscoveriesSuppressed = 0,
    this.restorableCandidateCount = 0,
    this.restore = GuidanceRestoreSummary.empty,
    this.hasRestoreReport = false,
    this.canContinueIncomplete = false,
  });

  final int? sdkInt;
  final bool capabilitiesKnown;
  final bool capabilitiesLoading;
  final bool hasCapabilityError;
  final PhotoAccessState? photoAccess;
  final MediaAccessState? videoAccess;
  final MediaAccessState? audioAccess;
  final List<CategoryAccess> categoryAccess;
  final List<SourceCapability> sourceCapabilities;
  final List<VolumeInfo> volumes;
  final PlaneAccess? safAccess;
  final int safGrantCount;
  final PlaneAccess? removableAccess;
  final bool? mediaStoreTrashSupported;
  final ScanScope? currentScope;
  /// Internal correlation only. Never surfaced in customer copy or logs.
  final String? sessionId;
  final bool scanInProgress;
  final bool restoreInProgress;
  final ScanTerminalState? scanTerminalState;
  final FailureReason? scanFailureReason;
  /// Kept for deterministic recognition of known native conditions only;
  /// never displayed or copied into customer-facing guidance.
  final String? scanDetailCode;
  final List<SourceOutcome> sourceOutcomes;
  final GuidanceCandidateSummary candidates;
  final int repeatedPhysicalDiscoveriesSuppressed;
  final int restorableCandidateCount;
  final GuidanceRestoreSummary restore;
  final bool hasRestoreReport;
  final bool canContinueIncomplete;

  bool get hasScanResult => scanTerminalState != null;
}
