import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 6 (contract v9) domain-mapping tests (prepared; owner's pass
/// executes): the centralized publication-gate counters reach the
/// domain diagnostics honestly — total refusals plus the precise
/// insufficient-provenance and stale subsets — without disturbing any
/// earlier counter mapping.
void main() {
  group('Phase 6 v9 domain mapping', () {
    test('contract version is 10 and agrees with the bridge', () {
      // Phase 7 raised the bridge to v10 (reconciliation counters).
      expect(domain.recoveryContractVersion, 12); // Phase 9 (v12)
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });

    test('diagnostics map publication-gate counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          publicationGateRejections: 4,
          insufficientProvenanceRejections: 2,
          staleCandidateRejections: 1,
        ),
      );
      expect(diagnostics.publicationGateRejections, 4);
      expect(diagnostics.insufficientProvenanceRejections, 2);
      expect(diagnostics.staleCandidateRejections, 1);
    });

    test('diagnostics default gate counters to zero', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.publicationGateRejections, 0);
      expect(diagnostics.insufficientProvenanceRejections, 0);
      expect(diagnostics.staleCandidateRejections, 0);
    });

    test('source outcome maps publication-gate counters', () {
      final outcome = domain.SourceOutcome.fromDto(
        bridge.SourceOutcomeDto(
          sessionId: kSessionId,
          sourceId: 'walk_hidden_survivors',
          status: bridge.SourceScanStatus.completed,
          candidatesEmitted: 3,
          failureReason: bridge.FailureReason.none,
          detailCode: null,
          recordsInspected: 40,
          verifiedDeletedCandidates: 0,
          rejectedOrdinaryPhotos: 9,
          identicalContentExtraCopies: 0,
          invalidOrInaccessibleCount: 2,
          survivingCopiesValidated: 3,
          thumbnailArtifactsValidated: 0,
          hiddenArtifactsValidated: 1,
          identityDuplicatesSuppressed: 0,
          activeMediaExcluded: 7,
          filteredIrrelevantCount: 0,
          locationsInaccessible: 0,
          directoriesInspected: 12,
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
          deferredHashCount: 0,
          messagingArtifactsValidated: 0,
          backupArtifactsValidated: 0,
          removableVolumeFilesInspected: 0,
          encryptedFileCount: 0,
          unsupportedFormatCount: 0,
          publicationGateRejections: 6,
          insufficientProvenanceRejections: 4,
          staleCandidateRejections: 2,
        ),
      );
      expect(outcome.publicationGateRejections, 6);
      expect(outcome.insufficientProvenanceRejections, 4);
      expect(outcome.staleCandidateRejections, 2);
      // Earlier counters keep their exact meanings alongside v9.
      expect(outcome.survivingCopiesValidated, 3);
      expect(outcome.rejectedOrdinaryPhotos, 9);
    });
  });
}
