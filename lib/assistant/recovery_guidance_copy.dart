import '../domain/recovery_models.dart';

/// Canonical, customer-safe evidence and outcome wording shared by details,
/// candidate rows and the contextual Recovery Assistant.
class RecoveryGuidanceCopy {
  const RecoveryGuidanceCopy._();

  static String evidenceFor(RecoveryCandidate candidate) {
    final kind = _kind(candidate.category);
    final base = switch (candidate.evidenceTier) {
      EvidenceTier.e1MediaStoreTrashed =>
        candidate.recoveryClass == RecoveryClass.verifiedDeleted
            ? 'Confirmed in accessible system trash. Android reports this exact $kind as trashed; restore may require its system consent.'
            : 'The item has a system-trash marker, but deletion classification is not confirmed. Review its evidence before restoring.',
      EvidenceTier.e2OemBin =>
        'A source reported trash-bin evidence for this $kind. This app does not claim access to manufacturer-only recycle bins; review the source and item eligibility.',
      EvidenceTier.e3SurvivingCopy =>
        'A valid surviving copy of a $kind is accessible. That does not prove it is the original deleted file.',
      EvidenceTier.e4ThumbnailQuality => _thumbnailCopy(candidate, kind),
      EvidenceTier.none => _classCopy(candidate, kind),
    };
    if (candidate.encrypted) {
      return '$base The file is encrypted, so its contents could not be fully validated here.';
    }
    if (candidate.locatorKind == LocatorKind.embeddedInContainer) {
      return 'A validated image is embedded in another accessible file. It is a separate extracted artifact, not proof that the containing file or original image was restored.';
    }
    if (candidate.existingMediaRelationship == ExistingMediaRelationship.unknown) {
      return '$base An identical active copy could not be confirmed either way.';
    }
    return base;
  }

  static String _thumbnailCopy(RecoveryCandidate candidate, String kind) =>
      candidate.qualityClass == QualityClass.thumbnailSize ||
              candidate.locatorKind == LocatorKind.exifThumbnailOfHost
          ? 'A smaller thumbnail copy of a $kind is accessible. It may contain less detail than the original; enlarging it cannot recreate missing image information.'
          : 'A cache or thumbnail artifact is accessible at its measured size. It is not confirmed as the original deleted $kind.';

  static String _classCopy(RecoveryCandidate candidate, String kind) =>
      switch (candidate.recoveryClass) {
        RecoveryClass.verifiedDeleted =>
          'The item summary does not include a recognized deletion-evidence source for this $kind. Review the source and eligibility before relying on a deleted classification.',
        RecoveryClass.possibleSurvivingCopy =>
          'A valid surviving copy of a $kind is accessible. Deletion of the original was not confirmed.',
        RecoveryClass.cachedOrThumbnail =>
          _thumbnailCopy(candidate, kind),
        RecoveryClass.existingMedia =>
          'This item is related to media that remains present; it is not presented as a deleted original.',
        RecoveryClass.invalidOrIrrelevant =>
          'The available evidence does not establish a usable deleted original.',
      };

  static String restorationMethod(RestorationMethod method) => switch (method) {
        RestorationMethod.originalLocation =>
          'The exact item was returned to its original location.',
        RestorationMethod.recoveredCopy =>
          'A verified recovered copy was saved; the source item was left unchanged.',
        RestorationMethod.thumbnailCopy =>
          'A thumbnail copy was saved. It may be lower quality than the original.',
        RestorationMethod.cacheCopy =>
          'A cached copy was saved. It is not confirmed as the original file.',
        RestorationMethod.embeddedExtraction =>
          'A validated embedded image was saved as a separate extracted file.',
        RestorationMethod.none =>
          'The restoration method was not reported; review the item-level outcome.',
      };

  static String restoredOutcome(
    FileCategory? category,
    RestorationMethod method,
  ) => switch (method) {
        RestorationMethod.originalLocation => switch (category) {
            FileCategory.video => 'Restored to its original video location',
            FileCategory.audio => 'Restored to its original audio location',
            FileCategory.document => 'Restored to its original document location',
            FileCategory.archive => 'Restored to its original archive location',
            _ => 'Restored to its original location',
          },
        RestorationMethod.recoveredCopy => 'Recovered copy saved',
        RestorationMethod.thumbnailCopy => 'Recovered thumbnail copy saved',
        RestorationMethod.cacheCopy => 'Recovered cache copy saved',
        RestorationMethod.embeddedExtraction => 'Embedded image saved as a separate copy',
        RestorationMethod.none => 'Restored; method not reported',
      };

  static String failure(FailureReason reason) => switch (reason) {
        FailureReason.none => 'the reason was not supplied',
        FailureReason.permissionDenied => 'Android did not authorize the operation',
        FailureReason.volumeUnmounted => 'the storage was unavailable',
        FailureReason.sourceFailed => 'the source could not complete the operation',
        FailureReason.invalidImage || FailureReason.decodeFailed =>
          'the item could not be read or validated',
        FailureReason.ioError => 'a storage operation failed',
        FailureReason.staleCandidate || FailureReason.sourceChanged =>
          'the source changed or is no longer accessible',
        FailureReason.hashMismatch || FailureReason.integrityVerificationFailed =>
          'integrity verification failed',
        FailureReason.userCancelled => 'the operation was cancelled',
        FailureReason.restorationUnavailable => 'no supported restore handler is available',
        FailureReason.insufficientSpace => 'there was not enough destination space',
        FailureReason.destinationUnavailable => 'the destination was unavailable',
        FailureReason.unknown => 'the operation failed for an unknown reason',
      };

  static String eligibility(RecoveryCandidate candidate) {
    if (candidate.accessibility == CandidateAccessibility.permissionDenied) {
      return 'Unavailable — access is not authorized';
    }
    if (candidate.accessibility == CandidateAccessibility.volumeUnmounted) {
      return 'Unavailable — storage is not connected';
    }
    if (candidate.encrypted) return 'Encrypted — contents are not fully validated';
    if (candidate.locatorKind == LocatorKind.embeddedInContainer) {
      return 'Embedded copy — not eligible for restoration';
    }
    if (candidate.qualityClass == QualityClass.thumbnailSize) {
      return 'Reduced-size thumbnail — original quality is not available';
    }
    if (candidate.restorationEligibility == RestorationEligibility.ineligible) {
      return 'Not eligible for restoration';
    }
    return 'Restore unavailable for this source';
  }

  static String _kind(FileCategory category) => switch (category) {
        FileCategory.photo => 'photo',
        FileCategory.video => 'video',
        FileCategory.audio => 'audio file',
        FileCategory.document => 'document',
        FileCategory.archive => 'ZIP archive',
        FileCategory.other => 'file',
      };
}
