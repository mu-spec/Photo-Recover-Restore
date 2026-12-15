import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 7 (contract v10) domain-mapping tests (prepared; owner's pass
/// executes): identity/reconciliation counters reach the domain
/// diagnostics with precise meanings, and default honestly to zero.
void main() {
  group('Phase 7 v10 domain mapping', () {
    test('contract version is 10 and agrees with the bridge', () {
      expect(domain.recoveryContractVersion, 12); // Phase 9 (v12)
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });

    test('diagnostics map reconciliation counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          rawDiscoveries: 40,
          validatedDiscoveries: 31,
          uniquePublishedCandidates: 28,
          repeatedPhysicalDiscoveriesSuppressed: 3,
          exactContentGroupCount: 2,
          identicalContentRetainedCopies: 3,
          categoryConflictsRejected: 1,
          sourceDomainConflicts: 1,
          unresolvedIdentityRelationships: 2,
          candidateUpdates: 1,
          restoreOutcomeCounts: const <String, int>{},
        ),
      );
      expect(diagnostics.rawDiscoveries, 40);
      expect(diagnostics.validatedDiscoveries, 31);
      expect(diagnostics.uniquePublishedCandidates, 28);
      expect(diagnostics.repeatedPhysicalDiscoveriesSuppressed, 3);
      expect(diagnostics.exactContentGroupCount, 2);
      expect(diagnostics.identicalContentRetainedCopies, 3);
      expect(diagnostics.categoryConflictsRejected, 1);
      expect(diagnostics.sourceDomainConflicts, 1);
      expect(diagnostics.unresolvedIdentityRelationships, 2);
      expect(diagnostics.candidateUpdates, 1);
    });

    test('diagnostics default reconciliation counters to zero', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.rawDiscoveries, 0);
      expect(diagnostics.validatedDiscoveries, 0);
      expect(diagnostics.uniquePublishedCandidates, 0);
      expect(diagnostics.repeatedPhysicalDiscoveriesSuppressed, 0);
      expect(diagnostics.exactContentGroupCount, 0);
      expect(diagnostics.identicalContentRetainedCopies, 0);
      expect(diagnostics.categoryConflictsRejected, 0);
      expect(diagnostics.sourceDomainConflicts, 0);
      expect(diagnostics.unresolvedIdentityRelationships, 0);
      expect(diagnostics.candidateUpdates, 0);
    });
  });
}
