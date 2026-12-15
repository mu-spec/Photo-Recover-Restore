// Phase 4A contract v6 domain mapping tests.
//
// Covers: independent video/audio media-access states, AMR/AWB file
// formats, DEFERRED hash verification (T-34 lazy hashing — never
// silently presented as verified), UNKNOWN existing-media
// relationship, and the deferred/verified hash counters on outcomes,
// diagnostics and terminal events.
import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

void main() {
  group('Phase 4A contract v6 mappings', () {
    test('permission result maps video and audio access independently', () {
      final result = domain.PermissionResult.fromDto(
        bridge.PermissionResultDto(
          photoAccess: bridge.PhotoAccessState.fullAccess,
          videoAccess: bridge.MediaAccessState.selectedAccess,
          audioAccess: bridge.MediaAccessState.legacyFullAccess,
          fullAccessGranted: true,
        ),
      );
      expect(result.photoAccess, domain.PhotoAccessState.fullAccess);
      expect(result.videoAccess, domain.MediaAccessState.selectedAccess);
      expect(result.audioAccess, domain.MediaAccessState.legacyFullAccess);

      final denied = domain.PermissionResult.fromDto(
        bridge.PermissionResultDto(
          photoAccess: bridge.PhotoAccessState.denied,
          videoAccess: bridge.MediaAccessState.denied,
          audioAccess: bridge.MediaAccessState.unsupported,
          fullAccessGranted: false,
        ),
      );
      expect(denied.videoAccess, domain.MediaAccessState.denied);
      expect(denied.audioAccess, domain.MediaAccessState.unsupported);
    });

    test('capability snapshot carries per-category media access', () {
      final snapshot = domain.CapabilitySnapshot.fromDto(
        bridgeCapabilitiesDto(
          videoAccess: bridge.MediaAccessState.selectedAccess,
          audioAccess: bridge.MediaAccessState.fullAccess,
        ),
      );
      expect(snapshot.videoAccess, domain.MediaAccessState.selectedAccess);
      expect(snapshot.audioAccess, domain.MediaAccessState.fullAccess);

      // Unset planes stay honestly denied, never upgraded by defaults.
      final defaults = domain.CapabilitySnapshot.fromDto(
        bridgeCapabilitiesDto(),
      );
      expect(defaults.videoAccess, domain.MediaAccessState.denied);
      expect(defaults.audioAccess, domain.MediaAccessState.denied);
    });

    test('deferred audio candidate maps hash state, format and duration', () {
      final dto = bridgeCandidateDto(
        category: bridge.FileCategory.audio,
        fileFormat: bridge.FileFormat.amr,
        durationMs: 42000,
        hashVerificationState: bridge.HashVerificationState.deferred,
      );
      dto.existingMediaRelationship =
          bridge.ExistingMediaRelationship.unknown;

      final candidate = domain.RecoveryCandidate.fromDto(dto);
      expect(candidate.category, domain.FileCategory.audio);
      expect(candidate.fileFormat, domain.FileFormat.amr);
      expect(candidate.durationMs, 42000);
      expect(
        candidate.hashVerificationState,
        domain.HashVerificationState.deferred,
      );
      expect(
        candidate.existingMediaRelationship,
        domain.ExistingMediaRelationship.unknown,
      );
    });

    test('AWB format maps through', () {
      final dto = bridgeCandidateDto(
        category: bridge.FileCategory.audio,
        fileFormat: bridge.FileFormat.awb,
        hashVerificationState: bridge.HashVerificationState.verified,
      );
      expect(
        domain.RecoveryCandidate.fromDto(dto).fileFormat,
        domain.FileFormat.awb,
      );
    });

    test('diagnostics map deferred and verified hash counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(deferredHashCount: 3, verifiedHashCount: 11),
      );
      expect(diagnostics.deferredHashCount, 3);
      expect(diagnostics.verifiedHashCount, 11);
    });

    test('source outcome maps deferred hash count only', () {
      final outcome = domain.SourceOutcome.fromDto(
        bridge.SourceOutcomeDto(
          sessionId: kSessionId,
          sourceId: 'mediastore_trash_audio',
          status: bridge.SourceScanStatus.completed,
          candidatesEmitted: 2,
          failureReason: bridge.FailureReason.none,
          detailCode: null,
          recordsInspected: 9,
          verifiedDeletedCandidates: 2,
          rejectedOrdinaryPhotos: 0,
          identicalContentExtraCopies: 0,
          invalidOrInaccessibleCount: 0,
          survivingCopiesValidated: 0,
          thumbnailArtifactsValidated: 0,
          hiddenArtifactsValidated: 0,
          identityDuplicatesSuppressed: 0,
          activeMediaExcluded: 0,
          filteredIrrelevantCount: 0,
          locationsInaccessible: 0,
          directoriesInspected: 0,
          containersDiscovered: 0,
          containersInspected: 0,
          bytesScanned: 0,
          signatureMatches: 0,
          structurallyValidSegments: 0,
          invalidSegments: 0,
          truncatedSegments: 0,
          embeddedImagesValidated: 0,
          embeddedThumbnailsValidated: 0,
          activeComparisonBudgetExhausted: 0,
          budgetLimitEvents: 0,
          deferredHashCount: 4,

          messagingArtifactsValidated: 0,
          backupArtifactsValidated: 0,
          removableVolumeFilesInspected: 0,
          encryptedFileCount: 0,
          unsupportedFormatCount: 0,
          publicationGateRejections: 7,
          insufficientProvenanceRejections: 2,
          staleCandidateRejections: 1,
        ),
      );
      expect(outcome.deferredHashCount, 4);
      expect(outcome.publicationGateRejections, 7);
      expect(outcome.insufficientProvenanceRejections, 2);
      expect(outcome.staleCandidateRejections, 1);
    });
  });
}
