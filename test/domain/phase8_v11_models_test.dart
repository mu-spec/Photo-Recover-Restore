import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 8 (contract v11) domain-mapping tests (prepared; owner's
/// consolidated verification pass executes): restoration method/stage
/// honesty reaches the domain, cancelled is a distinct non-success
/// outcome, and outcome accounting maps without double-counting.
void main() {
  group('Phase 8 v11 restoration mapping', () {
    test('contract version is 11 and agrees with the bridge', () {
      expect(domain.recoveryContractVersion, 12); // Phase 9 (v12)
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });

    bridge.RestoreItemResultDto dtoFor({
      required bridge.RestorationStatus status,
      required bridge.FailureReason failureReason,
      String? destinationUri,
      String restorationMethod = 'none',
      String stage = 'failed',
      int bytesTransferred = 0,
    }) =>
        bridge.RestoreItemResultDto(
          candidateId: 'cand-1',
          status: status,
          failureReason: failureReason,
          destinationUri: destinationUri,
          hashVerificationState: bridge.HashVerificationState.verified,
          restorationMethod: restorationMethod,
          stage: stage,
          bytesTransferred: bytesTransferred,
        );

    test('original-location restore maps method and destination', () {
      final item = domain.RestoreItemResult.fromDto(dtoFor(
        status: bridge.RestorationStatus.restored,
        failureReason: bridge.FailureReason.none,
        destinationUri: 'content://media/external/images/media/7',
        restorationMethod: 'originalLocation',
        stage: 'completed',
      ));
      expect(item.status, domain.RestorationStatus.restored);
      expect(item.restorationMethod, domain.RestorationMethod.originalLocation);
      expect(item.stage, 'completed');
      expect(item.bytesTransferred, 0);
      expect(item.destinationUri, contains('media/7'));
    });

    test('recovered copy maps bytes and copy method', () {
      final item = domain.RestoreItemResult.fromDto(dtoFor(
        status: bridge.RestorationStatus.restored,
        failureReason: bridge.FailureReason.none,
        destinationUri: 'content://media/external/images/media/99',
        restorationMethod: 'recoveredCopy',
        stage: 'completed',
        bytesTransferred: 12345,
      ));
      expect(item.restorationMethod, domain.RestorationMethod.recoveredCopy);
      expect(item.bytesTransferred, 12345);
    });

    test('embedded extraction is labelled distinctly from copies', () {
      final item = domain.RestoreItemResult.fromDto(dtoFor(
        status: bridge.RestorationStatus.restored,
        failureReason: bridge.FailureReason.none,
        restorationMethod: 'embeddedExtraction',
        stage: 'completed',
        bytesTransferred: 640,
      ));
      expect(
        item.restorationMethod,
        domain.RestorationMethod.embeddedExtraction,
      );
    });

    test('cancelled is never restored and counts separately', () {
      final report = domain.RestoreReport.fromDto(
        bridge.RestoreReportDto(
          restoredCount: 1,
          failedCount: 0,
          skippedCount: 0,
          items: [
            dtoFor(
              status: bridge.RestorationStatus.restored,
              failureReason: bridge.FailureReason.none,
              restorationMethod: 'recoveredCopy',
              stage: 'completed',
            ),
            dtoFor(status: bridge.RestorationStatus.cancelled,
                failureReason: bridge.FailureReason.userCancelled,
                stage: 'cancelled'),
          ],
        ),
      );
      expect(report.restoredCount, 1);
      expect(report.cancelledCount, 1);
      expect(report.failedCount, 0);
      expect(
        report.items.last.status,
        domain.RestorationStatus.cancelled,
      );
    });

    test('new failure reasons map to domain words', () {
      final cases = <bridge.FailureReason, domain.FailureReason>{
        bridge.FailureReason.insufficientSpace:
            domain.FailureReason.insufficientSpace,
        bridge.FailureReason.destinationUnavailable:
            domain.FailureReason.destinationUnavailable,
        bridge.FailureReason.sourceChanged:
            domain.FailureReason.sourceChanged,
        bridge.FailureReason.integrityVerificationFailed:
            domain.FailureReason.integrityVerificationFailed,
      };
      for (final entry in cases.entries) {
        expect(entry.key.toDomain(), entry.value);
      }
    });

    test('unknown wire method falls back to none honestly', () {
      expect(
        domain.restorationMethodFromWire('someFutureMethod'),
        domain.RestorationMethod.none,
      );
      expect(domain.restorationMethodFromWire(null), domain.RestorationMethod.none);
    });

    test('diagnostics map restoration outcome counts', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          restoreOutcomeCounts: const {
            'copies_verified': 3,
            'integrity_failures': 1,
            'stale_candidates': 2,
            'storage_failures': 1,
            'cancelled': 1,
            'bytes_copied': 9000,
            'bytes_verified': 9000,
          },
        ),
      );
      expect(diagnostics.restoreOutcomeCounts['copies_verified'], 3);
      expect(diagnostics.restoreOutcomeCounts['integrity_failures'], 1);
      expect(diagnostics.restoreOutcomeCounts['stale_candidates'], 2);
      expect(diagnostics.restoreOutcomeCounts['bytes_verified'], 9000);
    });

    test('diagnostics default outcome counts are empty, never fake', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.restoreOutcomeCounts, isEmpty);
    });
  });
}
