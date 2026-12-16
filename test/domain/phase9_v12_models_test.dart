import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 9 (contract v12) domain-mapping tests (prepared; the owner's
/// consolidated verification pass executes): genuine measured
/// performance instrumentation reaches the domain unchanged by stable
/// key, and absent metrics stay absent (never estimated as zero data).
void main() {
  group('Phase 9 v12 performance mapping', () {
    test('contract version remains v14 and agrees with the bridge', () {
      expect(domain.recoveryContractVersion, 14);
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });

    test('diagnostics performance counts map by stable key', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          performanceCounts: const <String, int>{
            'first_candidate_ms': 812,
            'first_batch_ms': 840,
            'preview_coalesced': 17,
          },
        ),
      );
      expect(diagnostics.contractVersion, 14);
      expect(diagnostics.contractVersion, bridge.recoveryContractVersion);
      expect(diagnostics.performanceCounts['first_candidate_ms'], 812);
      expect(diagnostics.performanceCounts['first_batch_ms'], 840);
      expect(diagnostics.performanceCounts['preview_coalesced'], 17);
      // Unmeasured metrics are absent, not zero-filled estimates.
      expect(diagnostics.performanceCounts.containsKey('restore_copy_ms'),
          isFalse);
    });

    test('empty performance counts stay empty', () {
      final diagnostics =
          domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.performanceCounts, isEmpty);
    });
  });
}
