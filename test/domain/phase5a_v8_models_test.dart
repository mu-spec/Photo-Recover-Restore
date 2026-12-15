import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 5A (contract v8) domain-mapping tests (prepared; owner's pass
/// executes): new RTF/OpenDocument formats round-trip, the candidate
/// `encrypted` flag flows DTO -> domain, and the encrypted/unsupported
/// counters reach diagnostics without fabrication.
void main() {
  group('Phase 5A v8 domain mapping', () {
    test('contract version is 8 and agrees with the bridge', () {
      expect(domain.recoveryContractVersion, 12); // Phase 9 (v12)
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });

    test('RTF and OpenDocument formats map to the domain', () {
      expect(bridge.FileFormat.rtf.toDomain(), domain.FileFormat.rtf);
      expect(bridge.FileFormat.odt.toDomain(), domain.FileFormat.odt);
      expect(bridge.FileFormat.ods.toDomain(), domain.FileFormat.ods);
      expect(bridge.FileFormat.odp.toDomain(), domain.FileFormat.odp);
    });

    test('candidate encrypted flag round-trips honestly', () {
      final encrypted = domain.RecoveryCandidate.fromDto(
        bridgeCandidateDto(
          category: bridge.FileCategory.document,
          fileFormat: bridge.FileFormat.pdf,
          encrypted: true,
          previewAvailable: false,
        ),
      );
      expect(encrypted.encrypted, isTrue);
      expect(encrypted.fileFormat, domain.FileFormat.pdf);

      final plain = domain.RecoveryCandidate.fromDto(
        bridgeCandidateDto(
          category: bridge.FileCategory.document,
          fileFormat: bridge.FileFormat.txt,
        ),
      );
      expect(plain.encrypted, isFalse);
    });

    test('diagnostics carry encrypted/unsupported counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          encryptedFileCount: 2,
          unsupportedFormatCount: 5,
        ),
      );
      expect(diagnostics.encryptedFileCount, 2);
      expect(diagnostics.unsupportedFormatCount, 5);
    });

    test('zero counters stay zero (no fabricated measurements)', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.encryptedFileCount, 0);
      expect(diagnostics.unsupportedFormatCount, 0);
    });
  });
}
