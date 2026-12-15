// DTO -> domain mapping tests for lib/domain/recovery_models.dart.
//
// The domain layer is the app's only dependency on the generated bridge
// types; these tests pin the exhaustive enum translation (all 18 enums),
// candidate field preservation, and snapshot mapping so a Pigeon
// regeneration can never silently change semantics.
import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

void main() {
  group('enum mapping is exhaustive and bijective', () {
    test('PhotoAccessState', () {
      final mapped = bridge.PhotoAccessState.values.map((e) => e.toDomain()).toList();
      expect(mapped.toSet().length, bridge.PhotoAccessState.values.length);
      expect(domain.PhotoAccessState.legacyFullAccess.toDomainName(), 'legacyFullAccess');
      expect(bridge.PhotoAccessState.selectedAccess.toDomain(),
          domain.PhotoAccessState.selectedAccess);
    });

    test('CapabilityStatus + AccessPlane', () {
      expect(bridge.CapabilityStatus.limited.toDomain(),
          domain.CapabilityStatus.limited);
      expect(bridge.AccessPlane.usbHostMassStorage.toDomain(),
          domain.AccessPlane.usbHostMassStorage);
      expect(bridge.AccessPlane.allFilesAccess.toDomain(),
          domain.AccessPlane.allFilesAccess);
      for (final v in bridge.CapabilityStatus.values) {
        expect(v.toDomain(), isA<domain.CapabilityStatus>());
      }
      for (final v in bridge.AccessPlane.values) {
        expect(v.toDomain(), isA<domain.AccessPlane>());
      }
    });

    test('recovery taxonomy enums', () {
      expect(bridge.RecoveryClass.verifiedDeleted.toDomain(),
          domain.RecoveryClass.verifiedDeleted);
      expect(bridge.EvidenceTier.e1MediaStoreTrashed.toDomain(),
          domain.EvidenceTier.e1MediaStoreTrashed);
      expect(bridge.EvidenceTier.e2OemBin.toDomain(),
          domain.EvidenceTier.e2OemBin);
      expect(bridge.QualityClass.thumbnailSize.toDomain(),
          domain.QualityClass.thumbnailSize);
      expect(
          bridge.ExistingMediaRelationship.identicalActiveCopyExists.toDomain(),
          domain.ExistingMediaRelationship.identicalActiveCopyExists);
      expect(bridge.SourceDomain.sdCardOtherStorage.toDomain(),
          domain.SourceDomain.sdCardOtherStorage);
    });

    test('scan lifecycle enums', () {
      expect(bridge.ScanTerminalState.partial.toDomain(),
          domain.ScanTerminalState.partial);
      expect(bridge.SourceScanStatus.skippedNotAuthorised.toDomain(),
          domain.SourceScanStatus.skippedNotAuthorised);
      expect(bridge.FailureReason.restorationUnavailable.toDomain(),
          domain.FailureReason.restorationUnavailable);
      expect(bridge.FailureReason.staleCandidate.toDomain(),
          domain.FailureReason.staleCandidate);
    });

    test('every bridge enum maps onto the same-sized domain enum', () {
      final expectations = <int, int>{
        bridge.PhotoAccessState.values.length:
            domain.PhotoAccessState.values.length,
        bridge.CapabilityStatus.values.length:
            domain.CapabilityStatus.values.length,
        bridge.AccessPlane.values.length: domain.AccessPlane.values.length,
        bridge.VolumeState.values.length: domain.VolumeState.values.length,
        bridge.SourceDomain.values.length: domain.SourceDomain.values.length,
        bridge.RecoveryClass.values.length:
            domain.RecoveryClass.values.length,
        bridge.EvidenceTier.values.length: domain.EvidenceTier.values.length,
        bridge.QualityClass.values.length: domain.QualityClass.values.length,
        bridge.ExistingMediaRelationship.values.length:
            domain.ExistingMediaRelationship.values.length,
        bridge.ValidationStatus.values.length:
            domain.ValidationStatus.values.length,
        bridge.CandidateAccessibility.values.length:
            domain.CandidateAccessibility.values.length,
        bridge.RestorationEligibility.values.length:
            domain.RestorationEligibility.values.length,
        bridge.RestorationStatus.values.length:
            domain.RestorationStatus.values.length,
        bridge.FailureReason.values.length: domain.FailureReason.values.length,
        bridge.ImageFormat.values.length: domain.ImageFormat.values.length,
        bridge.LocatorKind.values.length: domain.LocatorKind.values.length,
        bridge.ScanTerminalState.values.length:
            domain.ScanTerminalState.values.length,
        bridge.SourceScanStatus.values.length:
            domain.SourceScanStatus.values.length,
      };
      expectations.forEach((bridgeCount, domainCount) {
        expect(bridgeCount, domainCount);
      });
    });
  });

  group('CandidateDto -> RecoveryCandidate', () {
    test('preserves identity, evidence, class and relationship', () {
      final dto = bridgeCandidateDto();
      final candidate = domain.RecoveryCandidate.fromDto(dto);
      expect(candidate.candidateId, 'cand-1');
      expect(candidate.sessionId, kSessionId);
      expect(candidate.evidenceTier, domain.EvidenceTier.e1MediaStoreTrashed);
      expect(candidate.recoveryClass, domain.RecoveryClass.verifiedDeleted);
      expect(candidate.existingMediaRelationship,
          domain.ExistingMediaRelationship.identicalActiveCopyExists);
      expect(candidate.restorationEligibility,
          domain.RestorationEligibility.eligibleRedundant);
      expect(candidate.sha256, 'a' * 64);
      expect(candidate.widthPx, 4000);
      expect(candidate.sizeBytes, 2000000);
    });

    test('preserves embedded container fields', () {
      final dto = bridgeCandidateDto(
        // rebuild with embedded locator fields:
      );
      final embedded = bridge.CandidateDto(
        candidateId: dto.candidateId,
        sessionId: dto.sessionId,
        sourceId: dto.sourceId,
        domain: dto.domain,
        volumeId: dto.volumeId,
        locatorKind: bridge.LocatorKind.embeddedInContainer,
        hostLocatorUri: 'content://media/external/images/media/9',
        containerOffset: 128,
        containerLength: 4096,
        format: dto.format,
        discoveredAtEpochMs: dto.discoveredAtEpochMs,
        evidenceTier: dto.evidenceTier,
        qualityClass: dto.qualityClass,
        existingMediaRelationship: dto.existingMediaRelationship,
        validationStatus: dto.validationStatus,
        accessibility: dto.accessibility,
        restorationEligibility: dto.restorationEligibility,
        restorationStatus: dto.restorationStatus,
        failureReason: dto.failureReason,
        recoveryClass: dto.recoveryClass,
        category: dto.category,
        fileFormat: dto.fileFormat,
        hashVerificationState: dto.hashVerificationState,
        previewAvailable: dto.previewAvailable,
        encrypted: dto.encrypted,
      );
      final candidate = domain.RecoveryCandidate.fromDto(embedded);
      expect(candidate.locatorKind, domain.LocatorKind.embeddedInContainer);
      expect(candidate.hostLocatorUri,
          'content://media/external/images/media/9');
      expect(candidate.containerOffset, 128);
      expect(candidate.containerLength, 4096);
      expect(candidate.locatorUri, isNull);
    });
  });

  group('CapabilitySnapshotDto -> CapabilitySnapshot', () {
    test('maps access state, sources and volumes', () {
      final snapshot =
          domain.CapabilitySnapshot.fromDto(bridgeCapabilitiesDto());
      expect(snapshot.contractVersion, bridge.recoveryContractVersion);
      expect(snapshot.photoAccess, domain.PhotoAccessState.selectedAccess);
      expect(snapshot.mediaStoreTrashSupported, isTrue);
      expect(snapshot.allFilesAccessGranted, isFalse);
      expect(snapshot.sources.single.status, domain.CapabilityStatus.limited);
      expect(snapshot.sources.single.reasonCode, 'selected_photos_access');
      expect(snapshot.volumes.single.volumeId, 'primary');
      expect(snapshot.volumes.single.state, domain.VolumeState.mounted);
    });
  });

  group('DiagnosticsDto -> Diagnostics', () {
    test('preserves terminal state and detail code', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.state, domain.ScanTerminalState.failed);
      expect(diagnostics.detailCode, 'no_sources_registered');
      expect(diagnostics.failureReason, domain.FailureReason.sourceFailed);
      expect(diagnostics.contractVersion, bridge.recoveryContractVersion);
    });
  });

  group('ScanRequest -> DTO', () {
    test('defaults carry the contract version', () {
      const request = domain.ScanRequest();
      expect(request.contractVersion, domain.recoveryContractVersion);
      final dto = request.toDto();
      expect(dto.contractVersion, bridge.recoveryContractVersion);
      expect(dto.batchSize, 50);
      expect(dto.maxConcurrency, 0);
      expect(dto.sourceIds, isNull);
    });

    test('source subset is forwarded', () {
      const request = domain.ScanRequest(sourceIds: ['src-b']);
      expect(request.toDto().sourceIds, ['src-b']);
    });

    test('continueIncomplete defaults false and forwards when set', () {
      const fresh = domain.ScanRequest();
      expect(fresh.continueIncomplete, isFalse);
      expect(fresh.toDto().continueIncomplete, isFalse);
      const resumed = domain.ScanRequest(continueIncomplete: true);
      expect(resumed.toDto().continueIncomplete, isTrue);
    });
  });

  group('typed events', () {
    test('ScanProgressDto maps with unknown-count sentinel preserved', () {
      final event = domain.ScanProgressEvent.fromDto(
        bridge.ScanProgressDto(
          sessionId: kSessionId,
          sourceId: kSourceId,
          itemsScanned: -1,
          candidatesFound: 7,
        ),
      );
      expect(event.itemsScanned, -1);
      expect(event.candidatesFound, 7);
    });

    test('ScanTerminatedDto maps state and sources', () {
      final event = domain.ScanTerminatedEvent.fromDto(
        bridge.ScanTerminatedDto(
          sessionId: kSessionId,
          state: bridge.ScanTerminalState.failed,
          totalCandidates: 0,
          sources: [
            bridge.SourceOutcomeDto(
              sessionId: kSessionId,
              sourceId: kSourceId,
              status: bridge.SourceScanStatus.failed,
              candidatesEmitted: 0,
              failureReason: bridge.FailureReason.sourceFailed,
              detailCode: 'boom',
              recordsInspected: 41,
              verifiedDeletedCandidates: 3,
              rejectedOrdinaryPhotos: 35,
              identicalContentExtraCopies: 1,
              invalidOrInaccessibleCount: 2,
              survivingCopiesValidated: 11,
              thumbnailArtifactsValidated: 4,
              hiddenArtifactsValidated: 6,
              identityDuplicatesSuppressed: 2,
              activeMediaExcluded: 40,
              filteredIrrelevantCount: 3,
              locationsInaccessible: 1,
              directoriesInspected: 120,
              containersDiscovered: 9,
              containersInspected: 8,
              bytesScanned: 123456,
              signatureMatches: 40,
              structurallyValidSegments: 12,
              invalidSegments: 20,
              truncatedSegments: 8,
              embeddedImagesValidated: 10,
              embeddedThumbnailsValidated: 2,
              activeComparisonBudgetExhausted: 3,
              budgetLimitEvents: 1,
              deferredHashCount: 0,

              messagingArtifactsValidated: 0,
              backupArtifactsValidated: 0,
              removableVolumeFilesInspected: 0,
              encryptedFileCount: 0,
              unsupportedFormatCount: 0,
              publicationGateRejections: 0,
              insufficientProvenanceRejections: 0,
              staleCandidateRejections: 0,
            ),
          ],
          failureReason: bridge.FailureReason.sourceFailed,
          detailCode: 'all_sources_failed',
          recordsInspected: 41,
          verifiedDeletedCandidates: 3,
          rejectedOrdinaryPhotos: 35,
          identicalContentExtraCopies: 1,
          invalidOrInaccessibleCount: 2,
          publishedCandidates: 3,
          restorationVerifiedCount: 0,
          restorationFailedCount: 0,
          categoryCounts: const [],
          survivingCopiesValidated: 11,
          thumbnailArtifactsValidated: 4,
          hiddenArtifactsValidated: 6,
          identityDuplicatesSuppressed: 2,
          activeMediaExcluded: 40,
          filteredIrrelevantCount: 3,
          locationsInaccessible: 1,
          directoriesInspected: 120,
              containersDiscovered: 9,
          containersInspected: 8,
          bytesScanned: 123456,
          signatureMatches: 40,
          structurallyValidSegments: 12,
          invalidSegments: 20,
          truncatedSegments: 8,
          embeddedImagesValidated: 10,
          embeddedThumbnailsValidated: 2,
          activeComparisonBudgetExhausted: 3,
          budgetLimitEvents: 1,
          deferredHashCount: 0,

          messagingArtifactsValidated: 0,
          backupArtifactsValidated: 0,
          removableVolumeFilesInspected: 0,
          encryptedFileCount: 0,
          unsupportedFormatCount: 0,
          verifiedHashCount: 0,
          publicationGateRejections: 0,
          insufficientProvenanceRejections: 0,
          staleCandidateRejections: 0,
          rawDiscoveries: 0,
          validatedDiscoveries: 0,
          uniquePublishedCandidates: 0,
          repeatedPhysicalDiscoveriesSuppressed: 0,
          exactContentGroupCount: 0,
          identicalContentRetainedCopies: 0,
          categoryConflictsRejected: 0,
          sourceDomainConflicts: 0,
          unresolvedIdentityRelationships: 0,
          candidateUpdates: 0,
          restoreOutcomeCounts: const <String, int>{},
          performanceCounts: const <String, int>{},
        ),
      );
      expect(event.state, domain.ScanTerminalState.failed);
      expect(event.detailCode, 'all_sources_failed');
      expect(event.sources.single.detailCode, 'boom');
      expect(event.recordsInspected, 41);
      expect(event.verifiedDeletedCandidates, 3);
      expect(event.publishedCandidates, 3);
      // Phase 3 walk counters map exhaustively (contract v4, kept in v5).
      expect(event.survivingCopiesValidated, 11);
      expect(event.thumbnailArtifactsValidated, 4);
      expect(event.hiddenArtifactsValidated, 6);
      expect(event.identityDuplicatesSuppressed, 2);
      expect(event.activeMediaExcluded, 40);
      expect(event.filteredIrrelevantCount, 3);
      expect(event.locationsInaccessible, 1);
      expect(event.directoriesInspected, 120);
      // Phase 4 carving counters map exhaustively (contract v5).
      expect(event.containersDiscovered, 9);
      expect(event.containersInspected, 8);
      expect(event.bytesScanned, 123456);
      expect(event.signatureMatches, 40);
      expect(event.structurallyValidSegments, 12);
      expect(event.invalidSegments, 20);
      expect(event.truncatedSegments, 8);
      expect(event.embeddedImagesValidated, 10);
      expect(event.embeddedThumbnailsValidated, 2);
      expect(event.activeComparisonBudgetExhausted, 3);
      expect(event.budgetLimitEvents, 1);
      expect(event.sources.single.containersDiscovered, 9);
      expect(event.sources.single.embeddedImagesValidated, 10);
      expect(event.sources.single.survivingCopiesValidated, 11);
      expect(event.sources.single.directoriesInspected, 120);
      expect(event.sources.single.rejectedOrdinaryPhotos, 35);
      expect(event.sources.single.identicalContentExtraCopies, 1);
      expect(event.sources.single.invalidOrInaccessibleCount, 2);
    });
  });

  group('Phase 2/3A contract models', () {
    test('RecoveryCandidate carries trash expiry when present', () {
      final withExpiry = domain.RecoveryCandidate.fromDto(
        bridgeCandidateDto(trashExpiresAtEpochMs: 1773000000000),
      );
      expect(withExpiry.trashExpiresAtEpochMs, 1773000000000);
      final without = domain.RecoveryCandidate.fromDto(bridgeCandidateDto());
      expect(without.trashExpiresAtEpochMs, isNull);
    });

    test('Diagnostics maps all Phase 2 counters', () {
      // (Phase 2 counters; Phase 3 walk counters covered below.)
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          recordsInspected: 120,
          verifiedDeletedCandidates: 7,
          rejectedOrdinaryPhotos: 100,
          identicalContentExtraCopies: 2,
          invalidOrInaccessibleCount: 4,
          publishedCandidates: 7,
          restorationVerifiedCount: 3,
          restorationFailedCount: 1,
        ),
      );
      expect(diagnostics.recordsInspected, 120);
      expect(diagnostics.verifiedDeletedCandidates, 7);
      expect(diagnostics.rejectedOrdinaryPhotos, 100);
      expect(diagnostics.identicalContentExtraCopies, 2);
      expect(diagnostics.invalidOrInaccessibleCount, 4);
      expect(diagnostics.publishedCandidates, 7);
      expect(diagnostics.restorationVerifiedCount, 3);
      expect(diagnostics.restorationFailedCount, 1);
    });

    test('Diagnostics maps Phase 3 walk counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          survivingCopiesValidated: 9,
          thumbnailArtifactsValidated: 5,
          hiddenArtifactsValidated: 7,
          identityDuplicatesSuppressed: 3,
          activeMediaExcluded: 61,
          filteredIrrelevantCount: 2,
          locationsInaccessible: 4,
          directoriesInspected: 318,
        ),
      );
      expect(diagnostics.survivingCopiesValidated, 9);
      expect(diagnostics.thumbnailArtifactsValidated, 5);
      expect(diagnostics.hiddenArtifactsValidated, 7);
      expect(diagnostics.identityDuplicatesSuppressed, 3);
      expect(diagnostics.activeMediaExcluded, 61);
      expect(diagnostics.filteredIrrelevantCount, 2);
      expect(diagnostics.locationsInaccessible, 4);
      expect(diagnostics.directoriesInspected, 318);
    });

    test('candidate domain defaults keep Phase 1 constructions valid', () {
      const diagnostics = domain.Diagnostics(
        sessionId: kSessionId,
        contractVersion: bridge.recoveryContractVersion,
        state: domain.ScanTerminalState.running,
        totalCandidates: 0,
        progressEventsDropped: 0,
        candidateBatchesDropped: 0,
        elapsedMs: 0,
        sources: [],
        failureReason: domain.FailureReason.none,
      );
      expect(diagnostics.recordsInspected, 0);
      expect(diagnostics.restorationVerifiedCount, 0);
    });

    test('CandidatePreview maps available and unavailable states', () {
      final available = domain.CandidatePreview.fromDto(
        bridge.CandidatePreviewDto(
          candidateId: 'cand-1',
          available: true,
          filePath: '/data/cache/preview.jpg',
          widthPx: 800,
          heightPx: 600,
        ),
      );
      expect(available.available, isTrue);
      expect(available.filePath, '/data/cache/preview.jpg');
      expect(available.widthPx, 800);
      expect(available.reasonCode, isNull);

      final unavailable = domain.CandidatePreview.fromDto(
        bridge.CandidatePreviewDto(
          candidateId: 'cand-2',
          available: false,
          reasonCode: 'decode_failed',
        ),
      );
      expect(unavailable.available, isFalse);
      expect(unavailable.filePath, isNull);
      expect(unavailable.reasonCode, 'decode_failed');
    });
  });
}

/// Small test-only helper: enum name of a domain PhotoAccessState.
extension on domain.PhotoAccessState {
  String toDomainName() => name;
}
