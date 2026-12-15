// Phase 3A multi-file (contract v3) domain mapping tests.
//
// Covers: category/format/scope/hash-state mappings, nullable
// category-specific candidate facts (measured-or-null), per-category
// capability states, and presentation-only identical-content grouping
// (FR-21: distinct items are never merged or discarded).
import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

void main() {
  group('Phase 3A contract v3 mappings', () {
    test('candidate maps category, format and measured facts', () {
      final video = domain.RecoveryCandidate.fromDto(
        bridgeCandidateDto(
          category: bridge.FileCategory.video,
          fileFormat: bridge.FileFormat.mp4,
          mimeType: 'video/mp4',
          durationMs: 125000,
          hashVerificationState: bridge.HashVerificationState.notAvailable,
          previewAvailable: false,
    encrypted: false,
        ),
      );
      expect(video.category, domain.FileCategory.video);
      expect(video.fileFormat, domain.FileFormat.mp4);
      expect(video.mimeType, 'video/mp4');
      expect(video.durationMs, 125000);
      expect(video.pageCount, isNull);
      expect(
        video.hashVerificationState,
        domain.HashVerificationState.notAvailable,
      );
      expect(video.previewAvailable, isFalse);
    });

    test('document facts stay nullable unless measured', () {
      final doc = domain.RecoveryCandidate.fromDto(
        bridgeCandidateDto(
          category: bridge.FileCategory.document,
          fileFormat: bridge.FileFormat.pdf,
          mimeType: 'application/pdf',
          pageCount: 12,
          previewAvailable: true,
    encrypted: false,
        ),
      );
      expect(doc.category, domain.FileCategory.document);
      expect(doc.fileFormat, domain.FileFormat.pdf);
      expect(doc.pageCount, 12);
      expect(doc.durationMs, isNull);
    });

    test('photo candidate facts from the Phase 2 shape still map', () {
      final photo = domain.RecoveryCandidate.fromDto(bridgeCandidateDto());
      expect(photo.category, domain.FileCategory.photo);
      expect(photo.fileFormat, domain.FileFormat.jpeg);
      expect(photo.mimeType, 'image/jpeg');
      expect(photo.durationMs, isNull);
      expect(photo.pageCount, isNull);
      expect(photo.hashVerificationState, domain.HashVerificationState.verified);
      expect(photo.previewAvailable, isTrue);
      expect(photo.format, domain.ImageFormat.jpeg);
    });

    test('every FileFormat bridge value maps to a distinct domain value', () {
      final mapped = bridge.FileFormat.values
          .map((value) => value.toDomain())
          .toSet();
      expect(mapped.length, bridge.FileFormat.values.length);
      expect(mapped, containsAll(domain.FileFormat.values));
    });

    test('scan scope defaults to all and round-trips to the bridge', () {
      expect(const domain.ScanRequest().scope, domain.ScanScope.all);
      expect(
        const domain.ScanRequest().toDto().scope,
        bridge.ScanScope.all,
      );
      expect(
        const domain.ScanRequest(scope: domain.ScanScope.video).toDto().scope,
        bridge.ScanScope.video,
      );
      expect(
        const domain.ScanRequest(scope: domain.ScanScope.other).toDto().scope,
        bridge.ScanScope.other,
      );
    });

    test('capability snapshot maps per-category and plane states', () {
      final snapshot = domain.CapabilitySnapshot.fromDto(
        bridgeCapabilitiesDto(),
      );
      final byCategory = {
        for (final access in snapshot.categoryAccess) access.category: access,
      };
      expect(byCategory[domain.FileCategory.photo]?.status,
          domain.CapabilityStatus.available);
      expect(byCategory[domain.FileCategory.photo]?.engineImplemented, isTrue);
      expect(byCategory[domain.FileCategory.video]?.status,
          domain.CapabilityStatus.available);
      expect(
        byCategory[domain.FileCategory.video]?.engineImplemented,
        isTrue,
      );
      expect(byCategory[domain.FileCategory.video]?.reasonCode, isNull);
      expect(snapshot.videoAccess, domain.MediaAccessState.denied);
      expect(snapshot.audioAccess, domain.MediaAccessState.denied);
      expect(snapshot.safAccess.status, domain.CapabilityStatus.denied);
      expect(snapshot.safAccess.reasonCode, 'no_saf_grant');
      expect(snapshot.removableAccess.status, domain.CapabilityStatus.unmounted);
    });

    test('category counts map from diagnostics DTOs', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridge.DiagnosticsDto(
          sessionId: kSessionId,
          contractVersion: bridge.recoveryContractVersion,
          state: bridge.ScanTerminalState.completed,
          totalCandidates: 2,
          progressEventsDropped: 0,
          candidateBatchesDropped: 0,
          elapsedMs: 10,
          sources: const [],
          failureReason: bridge.FailureReason.none,
          recordsInspected: 5,
          verifiedDeletedCandidates: 2,
          rejectedOrdinaryPhotos: 0,
          identicalContentExtraCopies: 1,
          invalidOrInaccessibleCount: 0,
          publishedCandidates: 2,
          restorationVerifiedCount: 0,
          restorationFailedCount: 0,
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
          categoryCounts: [
            bridge.CategoryCountDto(
              category: bridge.FileCategory.photo,
              published: 2,
              verifiedDeleted: 2,
            ),
          ],
        ),
      );
      expect(diagnostics.categoryCounts, hasLength(1));
      expect(diagnostics.categoryCounts.single.category,
          domain.FileCategory.photo);
      expect(diagnostics.categoryCounts.single.published, 2);
      expect(diagnostics.categoryCounts.single.verifiedDeleted, 2);
      expect(diagnostics.identicalContentExtraCopies, 1);
    });
  });

  group('identical-content grouping (FR-21)', () {
    test('distinct items with identical hashes group but stay distinct', () {
      // Phase 7: grouping keys on the native canonical verified group
      // id (SHA-256 + measured size), never on the raw hash alone.
      final a = domainCandidate(
        candidateId: 'cand-a',
        sha256: 'b' * 64,
        exactDuplicateGroupId: 'sha256:${'b' * 64}:2000000',
      );
      final b = domainCandidate(
        candidateId: 'cand-b',
        sha256: 'b' * 64,
        exactDuplicateGroupId: 'sha256:${'b' * 64}:2000000',
      );
      final c = domainCandidate(candidateId: 'cand-c', sha256: 'c' * 64);

      final groups = domain.groupIdenticalContent([a, b, c]);

      expect(groups, hasLength(1));
      final members = groups['sha256:${'b' * 64}:2000000']!;
      expect(members.map((m) => m.candidateId), ['cand-a', 'cand-b']);
      // Identity and restorability are untouched by grouping.
      expect(members.every((m) => m.restorationEligibility ==
          domain.RestorationEligibility.eligible), isTrue);
    });

    test('same hash without verified group id is never grouped', () {
      // Phase 7 §8: identical SHA-256 strings with unverified/deferred
      // native state carry no group id and must not group.
      final a = domainCandidate(
        candidateId: 'cand-a',
        sha256: 'd' * 64,
        exactDuplicateGroupId: null,
        hashVerificationState: domain.HashVerificationState.unverified,
      );
      final b = domainCandidate(
        candidateId: 'cand-b',
        sha256: 'd' * 64,
        exactDuplicateGroupId: null,
        hashVerificationState: domain.HashVerificationState.deferred,
      );
      expect(domain.groupIdenticalContent([a, b]), isEmpty);
    });

    test('candidates without a hash are never grouped', () {
      domain.RecoveryCandidate withoutHash(String id) =>
          domain.RecoveryCandidate(
            candidateId: id,
            sessionId: kSessionId,
            sourceId: kSourceId,
            domain: domain.SourceDomain.galleryCamera,
            volumeId: 'primary',
            locatorKind: domain.LocatorKind.mediaStoreUri,
            locatorUri: 'content://media/external/images/media/9',
            format: domain.ImageFormat.jpeg,
            discoveredAtEpochMs: 1000,
            evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
            qualityClass: domain.QualityClass.fullSize,
            existingMediaRelationship:
                domain.ExistingMediaRelationship.none,
            validationStatus: domain.ValidationStatus.valid,
            accessibility: domain.CandidateAccessibility.accessible,
            restorationEligibility: domain.RestorationEligibility.eligible,
            restorationStatus: domain.RestorationStatus.notRestored,
            failureReason: domain.FailureReason.none,
            recoveryClass: domain.RecoveryClass.verifiedDeleted,
          );
      expect(
        domain.groupIdenticalContent([withoutHash('x'), withoutHash('y')]),
        isEmpty,
      );
    });
  });
}
