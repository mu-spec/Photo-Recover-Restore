import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/bridge/recovery_service.dart' as service;
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

/// Phase 5 (contract v7) domain-mapping tests (prepared; owner's pass
/// executes): the backup-shared domain round-trips honestly and the new
/// shared/backup/removable counters flow DTO -> domain -> diagnostics
/// without fabrication.
void main() {
  group('Phase 5 v7 domain mapping', () {
    test('backupShared wire value maps to the backup domain', () {
      expect(
        bridge.SourceDomain.backupShared.toDomain(),
        domain.SourceDomain.backupShared,
      );
      expect(
        service.SourceDomainBridgeX(domain.SourceDomain.backupShared).toBridge(),
        bridge.SourceDomain.backupShared,
      );
    });

    test('diagnostics carry messaging/backup/removable counters', () {
      final diagnostics = domain.Diagnostics.fromDto(
        bridgeDiagnosticsDto(
          messagingArtifactsValidated: 4,
          backupArtifactsValidated: 2,
          removableVolumeFilesInspected: 37,
          encryptedFileCount: 0,
          unsupportedFormatCount: 0,
        ),
      );
      expect(diagnostics.messagingArtifactsValidated, 4);
      expect(diagnostics.backupArtifactsValidated, 2);
      expect(diagnostics.removableVolumeFilesInspected, 37);
    });

    test('zero counters stay zero (no fabricated measurements)', () {
      final diagnostics = domain.Diagnostics.fromDto(bridgeDiagnosticsDto());
      expect(diagnostics.messagingArtifactsValidated, 0);
      expect(diagnostics.backupArtifactsValidated, 0);
      expect(diagnostics.removableVolumeFilesInspected, 0);
    });

    test('contract version is the current bridge version', () {
      // Phase 5A advanced the bridge to v8; this Phase 5 assertion now
      // checks agreement with the live bridge rather than the literal.
      expect(domain.recoveryContractVersion, 12); // Phase 9 (v12)
      expect(domain.recoveryContractVersion, bridge.recoveryContractVersion);
    });
  });
}
