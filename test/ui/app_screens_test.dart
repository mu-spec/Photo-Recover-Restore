// Widget tests for the Phase 1 corrected UI: primary Recovery screen and
// Engineering Diagnostics destination.
//
// Coverage: premium structure at 320dp with 200% text scaling (no overflow
// exceptions), loading access state, scanning -> honest terminal UI (the
// no_sources_registered "under development" presentation with the Stop
// action removed), and technical content relocated to diagnostics.
import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:photo_recovery/bridge/recovery_service.dart';
import 'package:photo_recovery/domain/recovery_models.dart' as domain;
import 'package:photo_recovery/features/diagnostics/diagnostics_screen.dart';
import 'package:photo_recovery/features/recovery/recovery_screen.dart';
import 'package:photo_recovery/state/scan_controller.dart';
import 'package:photo_recovery/theme/app_theme.dart';

import '../support/fixtures.dart';

class _FakeHost implements RecoveryHost {
  domain.CapabilitySnapshot capabilitiesResult = domainSnapshot();
  Completer<domain.CapabilitySnapshot>? capabilitiesCompleter;
  domain.Diagnostics diagnosticsResult = domainDiagnostics(
    sessionId: 'session-1',
    state: domain.ScanTerminalState.running,
  );
  int _sessionCounter = 0;

  @override
  Future<domain.CapabilitySnapshot> getCapabilities() {
    final pending = capabilitiesCompleter;
    if (pending != null) return pending.future;
    return Future.value(capabilitiesResult);
  }

  @override
  Future<domain.PermissionResult> requestPhotoAccess() async =>
      const domain.PermissionResult(
        photoAccess: domain.PhotoAccessState.fullAccess,
        fullAccessGranted: true,
      );

  @override
  Future<domain.SafRequestOutcome> requestSafTreeAccess() async =>
      const domain.SafRequestOutcome(granted: false);

  @override
  Future<List<domain.SafGrant>> getSafGrants() async => const [];

  @override
  Future<List<domain.VolumeInfo>> getStorageVolumes() async =>
      capabilitiesResult.volumes;

  @override
  Future<String> startScan(domain.ScanRequest request) async {
    _sessionCounter++;
    return 'session-$_sessionCounter';
  }

  @override
  Future<void> cancelScan(String sessionId) async {}

  @override
  Future<domain.Diagnostics> getDiagnostics(String sessionId) async =>
      diagnosticsResult;

  @override
  Future<domain.CandidatePage> getCandidatesPage({
    required String sessionId,
    required int offset,
    required int limit,
    domain.SourceDomain? domainFilter,
  }) async =>
      domain.CandidatePage(
        sessionId: sessionId,
        totalMatching: 0,
        offset: offset,
        candidates: const [],
        hasMore: false,
      );

  @override
  Future<domain.RestoreReport> restoreCandidates(
    String sessionId,
    List<String> candidateIds,
  ) async =>
      const domain.RestoreReport(
        restoredCount: 0,
        failedCount: 0,
        skippedCount: 0,
        items: [],
      );
}

Widget _homeApp(ScanController controller) {
  return MaterialApp(
    theme: buildAppTheme(),
    home: RecoveryScreen(
      controller: controller,
      onOpenDiagnostics: () {},
    ),
  );
}

void main() {
  testWidgets(
    'home renders premium structure at 320dp with 200% text, no overflow',
    (tester) async {
      tester.view.physicalSize = const Size(320, 640);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final host = _FakeHost();
      final controller = ScanController(host: host);
      addTearDown(controller.dispose);
      await controller.refreshCapabilities();

      await tester.pumpWidget(
        MaterialApp(
          theme: buildAppTheme(),
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context).copyWith(
              textScaler: const TextScaler.linear(2.0),
            ),
            child: child ?? const SizedBox.shrink(),
          ),
          home: RecoveryScreen(
            controller: controller,
            onOpenDiagnostics: () {},
          ),
        ),
      );
      await tester.pump();

      expect(find.text('Photo Recovery'), findsOneWidget);
      expect(find.text('DEVICE ACCESS'), findsOneWidget);
      expect(find.text('Recover Photos'), findsOneWidget);
      expect(find.text('No scan yet'), findsOneWidget);
      expect(find.text('Full photo access'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('loading access state resolves to loaded state', (tester) async {
    final host = _FakeHost();
    final completer = Completer<domain.CapabilitySnapshot>();
    host.capabilitiesCompleter = completer;
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);

    final refresh = controller.refreshCapabilities();
    await tester.pumpWidget(_homeApp(controller));
    await tester.pump();
    expect(find.text('Checking device access…'), findsOneWidget);

    completer.complete(domainSnapshot());
    await refresh;
    await tester.pump();
    expect(find.text('Full photo access'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'scanning shows Stop scan; failed terminal replaces it honestly',
    (tester) async {
      tester.view.physicalSize = const Size(390, 844);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);

      final host = _FakeHost();
      final controller = ScanController(host: host);
      var disposed = false;
      void disposeOnce() {
        if (!disposed) {
          disposed = true;
          controller.dispose();
        }
      }

      addTearDown(disposeOnce);
      await controller.refreshCapabilities();
      await tester.pumpWidget(_homeApp(controller));
      await tester.pump();

      await tester.tap(find.text('Recover Photos'));
      await tester.pump();
      await tester.pump();
      expect(find.text('Scanning your device…'), findsOneWidget);
      expect(find.text('Stop scan'), findsOneWidget);

      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.failed,
          totalCandidates: 0,
          sources: [],
          failureReason: domain.FailureReason.sourceFailed,
          detailCode: 'no_sources_registered',
        ),
      );
      await tester.pump();
      await tester.pump();

      expect(find.text('Recovery is under development'), findsOneWidget);
      expect(find.text('Stop scan'), findsNothing);
      expect(find.text('Scanning your device…'), findsNothing);
      expect(tester.takeException(), isNull);
      disposeOnce();
    },
  );

  testWidgets('diagnostics screen shows technical rows', (tester) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final host = _FakeHost()
      ..capabilitiesResult = domainSnapshot(
        photoAccess: domain.PhotoAccessState.selectedAccess,
        sources: const [
          domain.SourceCapability(
            sourceId: kSourceId,
            status: domain.CapabilityStatus.limited,
            plane: domain.AccessPlane.mediaStore,
            reasonCode: 'selected_photos_access',
          ),
        ],
        volumes: const [
          domain.VolumeInfo(
            volumeId: 'primary',
            mediaStoreVolumeName: 'external_primary',
            label: 'Primary storage',
            isPrimary: true,
            isRemovable: false,
            isEmulated: true,
            state: domain.VolumeState.mounted,
            mediaStoreIndexed: true,
            fileSystemReadable: false,
            safGranted: false,
          ),
        ],
      );
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);
    await controller.refreshCapabilities();

    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        home: DiagnosticsScreen(controller: controller),
      ),
    );
    await tester.pump();

    expect(find.text('Engineering Diagnostics'), findsOneWidget);
    expect(find.text('Android API level'), findsOneWidget);
    expect(find.text('Bridge contract version'), findsOneWidget);
    expect(find.text('selectedAccess'), findsOneWidget);
    expect(find.text('34'), findsOneWidget);
    expect(find.text('primary'), findsWidgets);
    expect(find.text('limited'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
