// Widget tests for the corrected multi-file UI: primary All File
// Recovery screen and Engineering Diagnostics destination.
//
// Coverage: premium structure at 320dp with 200% text scaling (no overflow
// exceptions), loading access state, per-category permission independence,
// Recover All Files + per-category scan-scope delegation through the real
// entries, scanning -> honest terminal UI (the no_sources_registered
// "under development" presentation with the Stop action removed),
// category-filtered results with per-category counts and restoration
// eligibility, and technical content relocated to diagnostics.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:ui' show CheckedState, SemanticsAction;

import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:photo_recovery/bridge/recovery_service.dart';
import 'package:photo_recovery/components/app_components.dart';
import 'package:photo_recovery/domain/recovery_models.dart' as domain;
import 'package:photo_recovery/features/diagnostics/diagnostics_screen.dart';
import 'package:photo_recovery/features/recovery/recovery_screen.dart';
import 'package:photo_recovery/features/settings/settings_screen.dart';
import 'package:photo_recovery/main.dart' show PhotoRecoveryApp;
import 'package:photo_recovery/state/scan_controller.dart';
import 'package:photo_recovery/theme/app_theme.dart';

import '../support/fixtures.dart';

class _FakeHost implements RecoveryHost {
  domain.CapabilitySnapshot capabilitiesResult = domainSnapshot();
  Completer<domain.CapabilitySnapshot>? capabilitiesCompleter;
  int capabilitiesRequestCount = 0;
  domain.Diagnostics diagnosticsResult = domainDiagnostics(
    sessionId: 'session-1',
    state: domain.ScanTerminalState.running,
  );
  domain.CandidatePage pageResult = const domain.CandidatePage(
    sessionId: 'session-1',
    totalMatching: 0,
    offset: 0,
    candidates: [],
    hasMore: false,
  );
  int _sessionCounter = 0;
  Completer<void>? cancelCompleter;
  domain.ScanRequest? lastRequest;
  domain.SafRequestOutcome safRequestResult =
      const domain.SafRequestOutcome(granted: false);
  int safRequestCount = 0;
  final List<List<domain.ScanScope>> requestedScopeCalls = [];
  List<domain.SafGrant> safGrantsResult = const [];
  domain.RestoreReport restoreReportResult = const domain.RestoreReport(
    restoredCount: 0,
    failedCount: 0,
    skippedCount: 0,
    items: [],
  );
  int restoreCalls = 0;
  List<domain.UnresolvedRestore> unresolvedRestoresResult = const [];
  bool failUnresolvedRestoreLoad = false;
  bool retryAuthorizationResult = true;
  final List<String> authorizedRetryTransactionIds = [];

  @override
  Future<domain.CapabilitySnapshot> getCapabilities() {
    capabilitiesRequestCount++;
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
  Future<domain.PermissionResult> requestMediaAccess(
    List<domain.ScanScope> scopes,
  ) async {
    requestedScopeCalls.add(List<domain.ScanScope>.unmodifiable(scopes));
    return const domain.PermissionResult(
      photoAccess: domain.PhotoAccessState.fullAccess,
      fullAccessGranted: true,
    );
  }

  @override
  Future<bool> playAudio(String sessionId, String candidateId) async => true;

  @override
  Future<bool> openExternalFile(String locator) async => true;

  @override
  Future<bool> shareRestoredFile(String locator) async => true;

  @override
  void cancelRestoration() {}

  @override
  void stopAudioPlayback() {}

  @override
  Future<domain.SafRequestOutcome> requestSafTreeAccess() async {
    safRequestCount++;
    return safRequestResult;
  }

  @override
  Future<List<domain.SafGrant>> getSafGrants() async => safGrantsResult;

  @override
  Future<List<domain.VolumeInfo>> getStorageVolumes() async =>
      capabilitiesResult.volumes;

  @override
  Future<String> startScan(domain.ScanRequest request) async {
    lastRequest = request;
    _sessionCounter++;
    return 'session-$_sessionCounter';
  }

  @override
  Future<void> cancelScan(String sessionId) {
    final pending = cancelCompleter;
    return pending != null ? pending.future : Future<void>.value();
  }

  @override
  Future<domain.Diagnostics> getDiagnostics(String sessionId) async =>
      diagnosticsResult;

  @override
  Future<domain.CandidatePage> getCandidatesPage({
    required String sessionId,
    required int offset,
    required int limit,
    domain.SourceDomain? domainFilter,
  }) async => pageResult;

  @override
  Future<domain.RestoreReport> restoreCandidates(
    String sessionId,
    List<String> candidateIds,
  ) async {
    restoreCalls++;
    return restoreReportResult;
  }

  @override
  Future<List<domain.UnresolvedRestore>> getUnresolvedRestores() async {
    if (failUnresolvedRestoreLoad) throw StateError('journal unavailable');
    return unresolvedRestoresResult;
  }

  @override
  Future<bool> authorizeRestoreRetryAfterReview(String transactionId) async {
    authorizedRetryTransactionIds.add(transactionId);
    return retryAuthorizationResult;
  }

  domain.CandidatePreview Function(String candidateId)? previewBuilder;

  @override
  Future<domain.CandidatePreview> getCandidatePreview(
    String sessionId,
    String candidateId, {
    int maxWidthPx = 512,
  }) async {
    final builder = previewBuilder;
    if (builder != null) return builder(candidateId);
    return domain.CandidatePreview(
      candidateId: candidateId,
      available: false,
      reasonCode: 'test_unavailable',
    );
  }
}

Widget _homeApp(ScanController controller) {
  return MaterialApp(
    theme: buildAppTheme(),
    home: RecoveryScreen(
      controller: controller,
      onOpenSettings: () {},
      onOpenDiagnostics: () {},
    ),
  );
}

void _setView(WidgetTester tester, Size size) {
  tester.view.physicalSize = size;
  tester.view.devicePixelRatio = 1.0;
  addTearDown(tester.view.reset);
}

/// App shell with an explicit text scale / motion preference, mirroring
/// the harness used by the original 320dp @ 200% test.
Widget _responsiveApp({
  required Widget home,
  required double textScale,
  bool disableAnimations = false,
}) {
  return MaterialApp(
    theme: buildAppTheme(),
    builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(
        textScaler: TextScaler.linear(textScale),
        disableAnimations: disableAnimations,
      ),
      child: child ?? const SizedBox.shrink(),
    ),
    home: home,
  );
}

final Expando<_FakeHost> _testHosts = Expando<_FakeHost>('screen test hosts');

Future<ScanController> _loadedController(_FakeHost host) async {
  final controller = ScanController(host: host);
  _testHosts[controller] = host;
  addTearDown(controller.dispose);
  await controller.refreshCapabilities();
  return controller;
}

void _emitCandidateBatch(
  ScanController controller,
  String sessionId,
  List<domain.RecoveryCandidate> candidates,
) {
  controller.onCandidateBatch(
    domain.CandidateBatchEvent(sessionId, candidates),
  );
  final host = _testHosts[controller];
  if (host == null) {
    throw StateError('Candidate event has no matching fake recovery host.');
  }
  // The native event stream and CandidateStore are two views of the same
  // retained records. Mirror emitted rows into the fake store so terminal
  // authoritative paging behaves like production instead of returning an
  // impossible empty inventory after publishing non-empty event batches.
  host.pageResult = domain.CandidatePage(
    sessionId: sessionId,
    totalMatching: candidates.length,
    offset: 0,
    candidates: List<domain.RecoveryCandidate>.unmodifiable(candidates),
    hasMore: false,
  );
}

/// Home and secondary screens are scrollable/lazy: content below the fold is not built
/// until scrolled into the cache extent, so tests scroll first and
/// assert afterwards. This never hides layout defects — every item
/// scrolled through is built and any overflow still fails the test via
/// `tester.takeException()`.
bool _isVerticalScrollable(Widget widget) =>
    widget is Scrollable &&
    (widget.axisDirection == AxisDirection.down ||
        widget.axisDirection == AxisDirection.up);

Finder _uniqueVerticalScrollable(Finder scope) {
  final scopes = scope.evaluate().toList();
  if (scopes.length != 1) {
    throw StateError(
      'Expected one active scroll scope; found ${scopes.length}.',
    );
  }
  final scopeElement = scopes.single;
  final verticalScrollable = find.byElementPredicate((element) {
    if (!_isVerticalScrollable(element.widget)) return false;
    var insideScope = false;
    element.visitAncestorElements((ancestor) {
      if (identical(ancestor, scopeElement)) {
        insideScope = true;
        return false;
      }
      return true;
    });
    return insideScope;
  });
  final matches = verticalScrollable.evaluate();
  if (matches.length != 1) {
    throw StateError(
      'Expected one vertical Scrollable within the requested screen scope; '
      'found ${matches.length}.',
    );
  }
  return verticalScrollable;
}

Finder _activeRouteScrollable() {
  // Resolve the active screen by an explicit root-scroll-view key rather than
  // Scaffold tree order. Inactive Navigator routes are skipped by these
  // finders, while each active route has exactly one marked root view.
  final rootViews = <Finder>[
    find.byKey(const ValueKey<String>('recovery-screen-scroll')),
    find.byKey(const ValueKey<String>('settings-screen-scroll')),
    find.byKey(const ValueKey<String>('diagnostics-screen-scroll')),
  ].where((finder) => finder.evaluate().length == 1).toList();
  if (rootViews.length != 1) {
    throw StateError(
      'Expected one active route root scroll view; found ${rootViews.length}.',
    );
  }
  final root = rootViews.single.evaluate().single;
  if (root.widget is! ScrollView) {
    throw StateError('The active route scroll key is not on a ScrollView.');
  }
  final ownedVerticalScrollables = find.byElementPredicate((element) {
    if (!_isVerticalScrollable(element.widget)) return false;
    Element? nearestScrollView;
    element.visitAncestorElements((ancestor) {
      if (ancestor.widget is ScrollView) {
        nearestScrollView = ancestor;
        return false;
      }
      return true;
    });
    return identical(nearestScrollView, root);
  });
  final matches = ownedVerticalScrollables.evaluate();
  if (matches.length != 1) {
    throw StateError(
      'Expected one vertical Scrollable owned by the active route root; '
      'found ${matches.length}.',
    );
  }
  return ownedVerticalScrollables;
}

/// Scrolls the currently active screen's marked root view until [finder] is
/// visible, building lazy children along the way. Use -1 for earlier content
/// when a route resumes at a lower saved scroll position.
Future<void> _scrollToFinder(
  WidgetTester tester,
  Finder finder, {
  int direction = 1,
}) async {
  if (direction != 1 && direction != -1) {
    throw ArgumentError.value(direction, 'direction', 'Must be 1 or -1.');
  }
  await tester.scrollUntilVisible(
    finder,
    120.0 * direction,
    scrollable: _activeRouteScrollable(),
    maxScrolls: 200,
  );
  await tester.pump();
}

Future<void> _scrollToText(
  WidgetTester tester,
  String text, {
  int direction = 1,
}) =>
    _scrollToFinder(tester, find.text(text), direction: direction);

Future<void> _tapClearCandidateSearch(
  WidgetTester tester,
  ScanController controller,
) async {
  final clearButton =
      find.byKey(const ValueKey<String>('candidate-search-clear'));
  await tester.ensureVisible(clearButton);
  await tester.pumpAndSettle();
  // Place the field away from the viewport edge/app chrome, then prove the
  // actual IconButton (not its RawTooltip wrapper) is hit-testable.
  await tester.drag(_activeRouteScrollable(), const Offset(0, 96));
  await tester.pumpAndSettle();
  expect(clearButton.hitTestable(), findsOneWidget);
  await tester.tap(clearButton);
  await tester.pumpAndSettle();
  expect(
    tester.widget<TextField>(find.byType(TextField)).controller?.text,
    isEmpty,
  );
  expect(controller.candidateQuery, isEmpty);
}

Future<void> _openCandidateDetails(
  WidgetTester tester, {
  required String candidateId,
  required String accessibleLabel,
}) async {
  final semantics = tester.ensureSemantics();
  try {
    await tester.pump();
    final action = find.byKey(
      ValueKey<String>('candidate-details-$candidateId'),
    );
    await _scrollToFinder(tester, action);
    final data = tester.getSemantics(action).getSemanticsData();
    expect(data.label, accessibleLabel);
    expect(data.hasAction(SemanticsAction.tap), isTrue);
    await tester.tap(action);
    await tester.pumpAndSettle();
    final detailsTitle = accessibleLabel.substring(
      accessibleLabel.indexOf(': ') + 2,
    );
    final sheet = find.byType(BottomSheet);
    expect(sheet, findsOneWidget);
    expect(
      find.descendant(of: sheet, matching: find.text(detailsTitle)),
      findsOneWidget,
    );
  } finally {
    semantics.dispose();
  }
}

Future<void> _expectSelectionSemantics(
  WidgetTester tester, {
  required String candidateId,
  required String accessibleLabel,
  required bool selected,
}) async {
  final semantics = tester.ensureSemantics();
  try {
    await tester.pump();
    final action = find.byKey(
      ValueKey<String>('candidate-selection-$candidateId'),
    );
    await _scrollToFinder(tester, action);
    final data = tester.getSemantics(action).getSemanticsData();
    expect(data.label, accessibleLabel);
    expect(
      data.flagsCollection.isChecked,
      selected ? CheckedState.isTrue : CheckedState.isFalse,
    );
    expect(data.hasAction(SemanticsAction.tap), isTrue);
    expect(find.bySemanticsLabel(accessibleLabel), findsOneWidget);
  } finally {
    semantics.dispose();
  }
}

Future<void> _expectNoSelectionSemantics(
  WidgetTester tester,
  String accessibleLabel,
) async {
  final semantics = tester.ensureSemantics();
  try {
    await tester.pump();
    expect(find.bySemanticsLabel(accessibleLabel), findsNothing);
  } finally {
    semantics.dispose();
  }
}

Future<void> _scrollActiveDetailsSheetTo(
  WidgetTester tester,
  String text,
) async {
  final bottomSheets = find.byType(BottomSheet);
  if (bottomSheets.evaluate().length != 1) {
    throw StateError(
      'Expected exactly one active candidate-details bottom sheet.',
    );
  }
  final sheetScrollable = _uniqueVerticalScrollable(bottomSheets.first);
  await tester.scrollUntilVisible(
    find.textContaining(text),
    120,
    scrollable: sheetScrollable,
    maxScrolls: 200,
  );
  await tester.pump();
}

/// Scrolls upward until [finder] is hittable. For widgets above the
/// current viewport (e.g. filter chips after scrolling down to the
/// last result row): lazily built list children may not exist yet,
/// so ensureVisible alone would fail on an unbuilt widget — the
/// negative-delta scroll constructs them on the way.
Future<void> _scrollUpToFinder(WidgetTester tester, Finder finder) async {
  await tester.scrollUntilVisible(
    finder,
    -120,
    scrollable: _activeRouteScrollable(),
    maxScrolls: 200,
  );
  await tester.pump();
}

/// Pumps the home screen at a given width/scale, starts a scan via the
/// real primary action, and returns the controller.
///
/// By default the dominant Recover All Files action is used and the
/// fake host must receive ScanScope.all. Tests whose scenario is
/// photo-only scanning pass `photoOnly: true`: the real Photos
/// category entry (now further down the expanded multi-file layout,
/// so scroll first) is tapped and ScanScope.photo is verified with
/// the fake host instead. The scan always starts through the real
/// widget interaction — controller state is never manipulated to
/// simulate it.
Future<ScanController> _startHomeScan(
  WidgetTester tester, {
  required double width,
  required double textScale,
  bool disableAnimations = false,
  _FakeHost? host,
  bool photoOnly = false,
}) async {
  _setView(tester, Size(width, 640));
  final fakeHost = host ?? _FakeHost();
  final controller = await _loadedController(fakeHost);
  await tester.pumpWidget(
    _responsiveApp(
      textScale: textScale,
      disableAnimations: disableAnimations,
      home: RecoveryScreen(controller: controller, onOpenSettings: () {}, onOpenDiagnostics: () {}),
    ),
  );
  await tester.pump();
  if (photoOnly) {
    await _scrollToText(tester, 'Photos');
    await tester.tap(find.text('Photos'));
  } else {
    await _scrollToText(tester, 'Recover All Files');
    await tester.tap(find.text('Recover All Files'));
  }
  await tester.pump();
  await tester.pump();
  expect(
    fakeHost.lastRequest?.scope,
    photoOnly ? domain.ScanScope.photo : domain.ScanScope.all,
  );
  return controller;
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
            onOpenSettings: () {},
            onOpenDiagnostics: () {},
          ),
        ),
      );
      await tester.pump();

      expect(find.text('All File Recovery'), findsOneWidget);
      // At 200% scaling the dominant all-files action must remain present;
      // permission details and category actions remain reachable by scroll.
      expect(find.text('Recover All Files'), findsOneWidget);
      expect(find.byIcon(Icons.settings_outlined), findsOneWidget);
      expect(find.byType(Image), findsWidgets);
      expect(
        find.text('Files stay on this device · no account · you choose what to restore'),
        findsOneWidget,
      );
      await _scrollToText(tester, 'DEVICE ACCESS');
      expect(find.text('Photo access enabled'), findsOneWidget);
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
    await _scrollToText(tester, 'Checking photo access…');
    expect(find.text('Checking photo access…'), findsOneWidget);

    completer.complete(domainSnapshot());
    await refresh;
    await tester.pump();
    expect(find.text('Photo access enabled'), findsOneWidget);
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

      await _scrollToText(tester, 'Recover All Files');
      await tester.tap(find.text('Recover All Files'));
      await tester.pump();
      await tester.pump();
      // The scanning block now sits below all five category entries in
      // the longer multi-file layout: scroll it into view first.
      await _scrollToText(tester, 'Scanning your device…');
      expect(find.text('Scanning your device…'), findsOneWidget);
      expect(find.byType(ScanProgressBar), findsOneWidget);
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

      await _scrollToText(tester, 'Recovery is under development');
      expect(find.text('Recovery is under development'), findsOneWidget);
      expect(
        find.text('Recovery features are not available in this build yet.'),
        findsOneWidget,
      );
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
    // Below the fold in the lazy ListView: scroll, then assert.
    await _scrollToText(tester, 'limited');
    expect(find.text('limited'), findsOneWidget);
    await _scrollToText(tester, 'Primary storage');
    expect(find.text('Primary storage'), findsOneWidget);
    expect(find.text('primary'), findsWidgets);
    expect(tester.takeException(), isNull);
  });

  testWidgets('diagnostics shows v4 identical-content and category rows',
      (tester) async {
    tester.view.physicalSize = const Size(360, 1200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final host = _FakeHost()
      ..diagnosticsResult = const domain.Diagnostics(
        sessionId: 'session-1',
        contractVersion: 5,
        state: domain.ScanTerminalState.completed,
        totalCandidates: 2,
        progressEventsDropped: 0,
        candidateBatchesDropped: 0,
        elapsedMs: 42,
        sources: [],
        failureReason: domain.FailureReason.none,
        recordsInspected: 9,
        verifiedDeletedCandidates: 2,
        rejectedOrdinaryPhotos: 5,
        identicalContentExtraCopies: 1,
        invalidOrInaccessibleCount: 2,
        publishedCandidates: 2,
        restorationVerifiedCount: 0,
        restorationFailedCount: 0,
        categoryCounts: [
          domain.CategoryCount(
            category: domain.FileCategory.photo,
            published: 2,
            verifiedDeleted: 2,
          ),
        ],
      );
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);
    await controller.startScan();
    await controller.reconcileDiagnostics();

    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        home: DiagnosticsScreen(controller: controller),
      ),
    );
    await tester.pump();

    await _scrollToText(
      tester,
      'Identical-content copies (grouped, kept)',
    );
    expect(
      find.text('Identical-content copies (grouped, kept)'),
      findsOneWidget,
    );
    await _scrollToText(tester, 'Published (photo)');
    expect(find.text('Published (photo)'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  // -- responsive matrix: home screen -----------------------------------------
  // Widths 320/360/390/430dp phones plus an 800dp tablet, at 100%, 150%
  // and 200% text scaling. Each test scrolls the whole lazy list so every
  // section is built, and any RenderFlex overflow fails takeException.
  for (final width in <double>[320, 360, 390, 430, 800]) {
    for (final scale in <double>[1.0, 1.5, 2.0]) {
      testWidgets(
        'home responsive ${width.toInt()}dp @ ${(scale * 100).toInt()}% text',
        (tester) async {
          _setView(tester, Size(width, width >= 800 ? 1000 : 640));
          final controller = await _loadedController(_FakeHost());
          await tester.pumpWidget(
            _responsiveApp(
              textScale: scale,
              home: RecoveryScreen(
                controller: controller,
                onOpenSettings: () {},
                onOpenDiagnostics: () {},
              ),
            ),
          );
          await tester.pump();

          expect(find.text('All File Recovery'), findsOneWidget);
          await _scrollToText(tester, 'Recover All Files');
          expect(find.text('Recover All Files'), findsOneWidget);
          // Primary action keeps a >=48dp touch target at every size.
          expect(
            tester
                .getSize(
                  find.widgetWithText(ElevatedButton, 'Recover All Files'),
                )
                .height,
            greaterThanOrEqualTo(48),
          );
          // Scroll to the very bottom so all lazily-built sections render.
          await _scrollToText(
            tester,
            'Files stay on this device · no account · you choose what to restore',
          );
          expect(tester.takeException(), isNull);
        },
      );
    }
  }

  // -- responsive matrix: diagnostics with long values -------------------------
  for (final width in <double>[320, 430, 800]) {
    for (final scale in <double>[1.0, 2.0]) {
      testWidgets(
        'diagnostics responsive ${width.toInt()}dp @ ${(scale * 100).toInt()}% long values',
        (tester) async {
          _setView(tester, Size(width, width >= 800 ? 1000 : 640));
          final host = _FakeHost()
            ..capabilitiesResult = domainSnapshot(
              photoAccess: domain.PhotoAccessState.selectedAccess,
              sources: const [
                domain.SourceCapability(
                  sourceId:
                      'source-with-a-very-long-identifier-for-diagnostics',
                  status: domain.CapabilityStatus.limited,
                  plane: domain.AccessPlane.mediaStore,
                  reasonCode:
                      'selected-photos-access-for-diagnostic-regression-coverage',
                ),
              ],
              volumes: const [
                domain.VolumeInfo(
                  volumeId:
                      'volume-identifier-0123456789-abcdef-0123456789',
                  mediaStoreVolumeName:
                      'external-primary-volume-name-for-diagnostics',
                  label:
                      'Primary storage with a very long descriptive label for narrow layouts',
                  isPrimary: true,
                  isRemovable: false,
                  isEmulated: true,
                  state: domain.VolumeState.mountedReadOnly,
                  mediaStoreIndexed: true,
                  fileSystemReadable: false,
                  safGranted: false,
                ),
              ],
            );
          final controller = await _loadedController(host);
          await tester.pumpWidget(
            _responsiveApp(
              textScale: scale,
              home: DiagnosticsScreen(controller: controller),
            ),
          );
          await tester.pump();

          expect(find.text('Engineering Diagnostics'), findsOneWidget);
          await _scrollToText(
            tester,
            'source-with-a-very-long-identifier-for-diagnostics',
          );
          expect(
            find.text(
              'source-with-a-very-long-identifier-for-diagnostics',
            ),
            findsOneWidget,
          );
          await _scrollToText(
            tester,
            'Primary storage with a very long descriptive label for narrow layouts',
          );
          expect(
            find.text(
              'Primary storage with a very long descriptive label for narrow layouts',
            ),
            findsOneWidget,
          );
          await _scrollToText(
            tester,
            'volume-identifier-0123456789-abcdef-0123456789',
          );
          expect(
            find.text('volume-identifier-0123456789-abcdef-0123456789'),
            findsOneWidget,
          );
          await _scrollToText(
            tester,
            'No candidates in the current/last session.',
          );
          expect(tester.takeException(), isNull);
        },
      );
    }
  }

  // -- every button variant at an extreme size/scale ---------------------------
  testWidgets(
    'all button variants wrap at 320dp/200% and keep 48dp targets',
    (tester) async {
      _setView(tester, const Size(320, 640));
      await tester.pumpWidget(
        _responsiveApp(
          textScale: 2.0,
          home: Scaffold(
            body: SingleChildScrollView(
              padding: const EdgeInsets.all(20),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  PrimaryButton(
                    label: 'Recover Photos from this device now',
                    icon: Icons.search_outlined,
                    onPressed: () {},
                  ),
                  const SizedBox(height: 12),
                  SecondaryButton(
                    label: 'Request photo access for recovery',
                    icon: Icons.lock_open_outlined,
                    onPressed: () {},
                  ),
                  const SizedBox(height: 12),
                  const Align(
                    alignment: Alignment.centerLeft,
                    child: TextActionButton(
                      label: 'Grant folder access to continue',
                      icon: Icons.folder_open_outlined,
                      onPressed: null,
                    ),
                  ),
                  const SizedBox(height: 12),
                  const PrimaryButton(label: 'Working', busy: true),
                ],
              ),
            ),
          ),
        ),
      );
      await tester.pump();

      expect(find.text('Recover Photos from this device now'), findsOneWidget);
      expect(find.text('Request photo access for recovery'), findsOneWidget);
      expect(find.text('Grant folder access to continue'), findsOneWidget);
      expect(
        tester
            .getSize(
              find.widgetWithText(
                ElevatedButton,
                'Recover Photos from this device now',
              ),
            )
            .height,
        greaterThanOrEqualTo(48),
      );
      expect(
        tester
            .getSize(
              find.widgetWithText(
                OutlinedButton,
                'Request photo access for recovery',
              ),
            )
            .height,
        greaterThanOrEqualTo(48),
      );
      expect(
        tester
            .getSize(
              find.widgetWithText(
                TextButton,
                'Grant folder access to continue',
              ),
            )
            .height,
        greaterThanOrEqualTo(48),
      );
      // Busy primary keeps a live, explicit state label beside its spinner.
      expect(find.byType(CircularProgressIndicator), findsOneWidget);
      expect(find.text('Starting…'), findsOneWidget);
      expect(find.text('Working'), findsNothing);
      expect(tester.takeException(), isNull);
    },
  );

  // -- permission state ---------------------------------------------------------
  testWidgets('denied permission state offers Allow photo access', (
    tester,
  ) async {
    _setView(tester, const Size(360, 800));
    final host = _FakeHost()
      ..capabilitiesResult = domainSnapshot(
        photoAccess: domain.PhotoAccessState.denied,
      );
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.5,
        home: RecoveryScreen(
          controller: controller,
          onOpenSettings: () {},
          onOpenDiagnostics: () {},
        ),
      ),
    );
    await tester.pump();

    await _scrollToText(tester, 'Photo access denied');
    expect(find.text('Photo access denied'), findsOneWidget);
    await _scrollToText(tester, 'Allow photo access');
    expect(find.text('Allow photo access'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('legacy access uses customer wording at home', (tester) async {
    _setView(tester, const Size(360, 800));
    final host = _FakeHost()
      ..capabilitiesResult = domainSnapshot(
        photoAccess: domain.PhotoAccessState.legacyFullAccess,
      );
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: RecoveryScreen(
          controller: controller,
          onOpenSettings: () {},
          onOpenDiagnostics: () {},
        ),
      ),
    );
    await tester.pump();

    await _scrollToText(tester, 'Photo access enabled');
    expect(find.text('Photo access enabled'), findsOneWidget);
    expect(find.text('Ready to search accessible photos.'), findsOneWidget);
    expect(find.textContaining('Legacy'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  // -- terminal states at narrow width / large text ------------------------------
  testWidgets('completed terminal panel at 320dp/150%', (tester) async {
    final controller = await _startHomeScan(
      tester,
      width: 320,
      textScale: 1.5,
    );
    await _scrollToText(tester, 'Scanning your device…');
    expect(find.text('Scanning your device…'), findsOneWidget);

    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 2,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pump();
    await tester.pump();

    await _scrollToText(tester, 'Search complete');
    expect(find.text('Search complete'), findsOneWidget);
    expect(find.textContaining('2 files found'), findsOneWidget);
    expect(find.text('Stop scan'), findsNothing);
    await _scrollToText(tester, 'View diagnostics');
    expect(find.text('View diagnostics'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('cancelled terminal panel at 320dp/200%', (tester) async {
    final controller = await _startHomeScan(
      tester,
      width: 320,
      textScale: 2.0,
    );

    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.cancelled,
        totalCandidates: 0,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pump();
    await tester.pump();

    await _scrollToText(tester, 'Scan cancelled');
    expect(find.text('Scan cancelled'), findsOneWidget);
    expect(find.text('Stop scan'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('under-development terminal at 320dp/200%', (tester) async {
    final controller = await _startHomeScan(
      tester,
      width: 320,
      textScale: 2.0,
    );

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

    await _scrollToText(tester, 'Recovery is under development');
    expect(find.text('Recovery is under development'), findsOneWidget);
    expect(find.text('Stop scan'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  // -- cancelling phase ------------------------------------------------------------
  testWidgets('cancelling phase shows Cancelling state', (tester) async {
    final host = _FakeHost()..cancelCompleter = Completer<void>();
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.5,
      host: host,
    );
    await _scrollToText(tester, 'Scanning your device…');
    expect(find.text('Scanning your device…'), findsOneWidget);

    await _scrollToText(tester, 'Stop scan');
    await tester.tap(find.text('Stop scan'));
    await tester.pump();

    expect(find.text('Cancelling…'), findsOneWidget);
    expect(controller.phase, ScanPhase.cancelling);
    host.cancelCompleter!.complete();
    await tester.pump();
    expect(tester.takeException(), isNull);
  });

  // -- reduced motion ------------------------------------------------------------------
  testWidgets('reduced motion: static progress, no animation', (
    tester,
  ) async {
    await _startHomeScan(
      tester,
      width: 390,
      textScale: 2.0,
      disableAnimations: true,
    );

    await _scrollToText(tester, 'Scanning your device…');
    expect(find.text('Scanning your device…'), findsOneWidget);
    expect(find.byType(ScanProgressBar), findsOneWidget);
    expect(find.byType(LinearProgressIndicator), findsNothing);
    expect(find.byType(CircularProgressIndicator), findsNothing);
    expect(tester.takeException(), isNull);
  });
  // -- real application-root navigation and bridge entry points -------------
  testWidgets(
    'application root opens Settings and Diagnostics and returns with back navigation',
    (tester) async {
      _setView(tester, const Size(390, 844));
      final host = _FakeHost();
      await tester.pumpWidget(PhotoRecoveryApp(host: host));
      await tester.pumpAndSettle();

      expect(find.text('All File Recovery'), findsOneWidget);
      await tester.tap(find.byTooltip('Settings'));
      await tester.pumpAndSettle();
      expect(find.text('Settings'), findsOneWidget);

      await _scrollToText(tester, 'Engineering diagnostics');
      await tester.tap(find.text('Engineering diagnostics'));
      await tester.pumpAndSettle();
      expect(find.text('Engineering Diagnostics'), findsOneWidget);

      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.text('Settings'), findsOneWidget);

      // The diagnostics route was scrolled near the bottom of Settings and
      // the lazy ListView may not have built this earlier row. Scroll the
      // Settings route root upward so the target is materialized before tap.
      final grantFolderAction = find.text('Grant folder access');
      await _scrollToText(tester, 'Grant folder access', direction: -1);
      await tester.tap(grantFolderAction);
      await tester.pumpAndSettle();
      expect(host.safRequestCount, 1);

      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.text('All File Recovery'), findsOneWidget);

      await _scrollToText(tester, 'Allow video access');
      await tester.tap(find.text('Allow video access'));
      await tester.pumpAndSettle();
      expect(host.requestedScopeCalls.last, <domain.ScanScope>[domain.ScanScope.video]);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'application root ends a stalled access check in an explicit unverified state',
    (tester) async {
      _setView(tester, const Size(320, 780));
      final host = _FakeHost()
        ..capabilitiesCompleter = Completer<domain.CapabilitySnapshot>();
      await tester.pumpWidget(PhotoRecoveryApp(host: host));
      await tester.pump();
      // The root starts a single asynchronous capability read in its
      // post-frame callback. The access section is a later lazy sliver, so
      // scroll the active Recovery route to build it before asserting.
      expect(host.capabilitiesRequestCount, greaterThanOrEqualTo(1));
      await _scrollToText(tester, 'Checking photo access…');
      expect(find.text('Checking photo access…'), findsOneWidget);

      // The controller's capability-read bound is ten seconds; exceed it and
      // scroll the updated sliver into the viewport before checking terminal UI.
      await tester.pump(const Duration(seconds: 11));
      await tester.pumpAndSettle();
      await _scrollToText(tester, 'Photo access status unverified');
      expect(find.text('Checking photo access…'), findsNothing);
      expect(find.text('Photo access status unverified'), findsOneWidget);
      expect(find.text('Couldn’t verify current access'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  // -- settings destination (advanced controls moved off Home) ------------------
  testWidgets('home settings gear invokes the settings callback', (
    tester,
  ) async {
    _setView(tester, const Size(390, 844));
    final controller = await _loadedController(_FakeHost());
    var opened = false;
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: RecoveryScreen(
          controller: controller,
          onOpenSettings: () => opened = true,
          onOpenDiagnostics: () {},
        ),
      ),
    );
    await tester.pump();

    await tester.tap(find.byIcon(Icons.settings_outlined));
    await tester.pump();
    expect(opened, isTrue);
    expect(tester.takeException(), isNull);
  });

  testWidgets('settings offers folder access, refresh and diagnostics route', (
    tester,
  ) async {
    _setView(tester, const Size(390, 844));
    final controller = await _loadedController(_FakeHost());
    var diagnosticsOpened = false;
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: SettingsScreen(
          controller: controller,
          onOpenDiagnostics: () => diagnosticsOpened = true,
        ),
      ),
    );
    await tester.pump();

    expect(find.text('Settings'), findsOneWidget);
    expect(find.text('Grant folder access'), findsOneWidget);
    // Device-status actions are below the first viewport in the lazy list.
    await _scrollToText(tester, 'Refresh status');
    expect(find.text('Refresh status'), findsOneWidget);
    // The Settings row label is sentence-case in the production UI
    // ("Engineering diagnostics"); the Diagnostics screen's own title
    // is capitalised differently and is asserted elsewhere.
    await _scrollToText(tester, 'Engineering diagnostics');
    expect(find.text('Engineering diagnostics'), findsOneWidget);

    await tester.tap(find.text('Engineering diagnostics'));
    await tester.pump();
    expect(diagnosticsOpened, isTrue);
    expect(tester.takeException(), isNull);
  });

  domain.UnresolvedRestore interruptedReview({
    String transactionId = 'txn-ui-1',
    bool retryAvailable = true,
  }) =>
      domain.UnresolvedRestore(
        transactionId: transactionId,
        requestedFileName: 'photo-from-restore.jpg',
        state: 'review_required',
        updatedAtEpochMs: 0,
        mayHaveOutput: true,
        selectedFolderLabel: 'Pictures',
        retryAvailable: retryAvailable,
      );

  testWidgets('restore review empty state appears only after successful check', (
    tester,
  ) async {
    _setView(tester, const Size(320, 760));
    final host = _FakeHost();
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: SettingsScreen(controller: controller, onOpenDiagnostics: () {}),
      ),
    );
    await _scrollToText(tester, 'Check interrupted restores');
    expect(find.text('No unresolved restore outputs currently require review.'), findsNothing);
    await tester.tap(find.text('Check interrupted restores'));
    await tester.pumpAndSettle();
    expect(find.text('No unresolved restore outputs currently require review.'), findsOneWidget);
    expect(host.restoreCalls, 0);
    expect(tester.takeException(), isNull);
  });

  testWidgets('journal failure reports error and retry can load reviews', (
    tester,
  ) async {
    _setView(tester, const Size(390, 844));
    final host = _FakeHost()
      ..failUnresolvedRestoreLoad = true;
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: SettingsScreen(controller: controller, onOpenDiagnostics: () {}),
      ),
    );
    await _scrollToText(tester, 'Check interrupted restores');
    await tester.tap(find.text('Check interrupted restores'));
    await tester.pumpAndSettle();
    expect(find.text('Couldn’t load restore review'), findsOneWidget);
    expect(find.text('No unresolved restore outputs currently require review.'), findsNothing);

    host
      ..failUnresolvedRestoreLoad = false
      ..unresolvedRestoresResult = [interruptedReview()];
    await tester.tap(find.text('Try again'));
    await tester.pumpAndSettle();
    expect(find.text('photo-from-restore.jpg'), findsOneWidget);
    expect(host.restoreCalls, 0);
    expect(tester.takeException(), isNull);
  });

  testWidgets('review card is honest and retry requires confirmation; authorization does not restore', (
    tester,
  ) async {
    final semantics = tester.ensureSemantics();
    _setView(tester, const Size(390, 844));
    final host = _FakeHost()
      ..unresolvedRestoresResult = [interruptedReview()];
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: SettingsScreen(controller: controller, onOpenDiagnostics: () {}),
      ),
    );
    await _scrollToText(tester, 'Check interrupted restores');
    await tester.tap(find.text('Check interrupted restores'));
    await tester.pumpAndSettle();
    await _scrollToText(tester, 'Review and allow another attempt');
    expect(find.textContaining('requested filename is only a hint'), findsOneWidget);
    expect(find.textContaining('A file may already exist here.'), findsOneWidget);
    expect(tester.getSemantics(find.text('Review and allow another attempt')), isNotNull);

    await tester.tap(find.text('Review and allow another attempt'));
    await tester.pumpAndSettle();
    expect(find.text('Allow another restore attempt?'), findsOneWidget);
    expect(find.textContaining('may leave a duplicate'), findsOneWidget);
    expect(find.textContaining('cannot safely identify or remove it'), findsOneWidget);
    expect(host.authorizedRetryTransactionIds, isEmpty);

    await tester.tap(find.text('I understand — allow retry'));
    await tester.pumpAndSettle();
    expect(host.authorizedRetryTransactionIds, ['txn-ui-1']);
    expect(host.restoreCalls, 0, reason: 'authorization is not a restore action');
    expect(find.textContaining('No restore was started; choose Restore separately.'), findsOneWidget);
    expect(tester.takeException(), isNull);
    semantics.dispose();
  });

  testWidgets('cancelled or stale retry confirmation never authorizes', (
    tester,
  ) async {
    _setView(tester, const Size(390, 844));
    final host = _FakeHost()
      ..unresolvedRestoresResult = [interruptedReview()]
      ..retryAuthorizationResult = false;
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 1.0,
        home: SettingsScreen(controller: controller, onOpenDiagnostics: () {}),
      ),
    );
    await _scrollToText(tester, 'Check interrupted restores');
    await tester.tap(find.text('Check interrupted restores'));
    await tester.pumpAndSettle();
    await _scrollToText(tester, 'Review and allow another attempt');
    await tester.tap(find.text('Review and allow another attempt'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Not now'));
    await tester.pumpAndSettle();
    expect(host.authorizedRetryTransactionIds, isEmpty);
    expect(host.restoreCalls, 0);

    await tester.tap(find.text('Review and allow another attempt'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('I understand — allow retry'));
    await tester.pumpAndSettle();
    expect(host.authorizedRetryTransactionIds, ['txn-ui-1']);
    expect(host.restoreCalls, 0);
    expect(find.textContaining('Could not save that review decision.'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('interrupted restore review fits 320dp at 200% text scale', (
    tester,
  ) async {
    _setView(tester, const Size(320, 760));
    final host = _FakeHost()
      ..unresolvedRestoresResult = [interruptedReview()];
    final controller = await _loadedController(host);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: 2.0,
        home: SettingsScreen(controller: controller, onOpenDiagnostics: () {}),
      ),
    );
    await _scrollToText(tester, 'Check interrupted restores');
    await tester.tap(find.text('Check interrupted restores'));
    await tester.pumpAndSettle();
    await _scrollToText(tester, 'Review and allow another attempt');
    expect(tester.takeException(), isNull);
    await tester.tap(find.text('Review and allow another attempt'));
    await tester.pumpAndSettle();
    expect(find.text('I understand — allow retry'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  // -- Phase 2 results: previews, selection, restore ---------------------------

  Future<void> seedVerifiedCandidate(
    WidgetTester tester,
    ScanController controller,
  ) async {
    _emitCandidateBatch(controller, 'session-1', [
      domainCandidate(
        candidateId: 'cand-1',
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
        displayName: 'IMG_2048.jpg',
        trashExpiresAtEpochMs:
            DateTime(2026, 3, 12).millisecondsSinceEpoch,
        existingMediaRelationship:
            domain.ExistingMediaRelationship.identicalActiveCopyExists,
      ),
    ]);
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('results show expiry, identical-copy note and selection', (
    tester,
  ) async {
    // Photo-only scenario: starts via the real Photos category entry.
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedVerifiedCandidate(tester, controller);

    await _scrollToText(tester, 'FOUND FILES');
    expect(find.text('IMG_2048.jpg'), findsWidgets);
    expect(find.text('Confirmed in Trash'), findsOneWidget);
    await _scrollToText(tester, 'IMG_2048.jpg');
    expect(
      find.textContaining('In trash until 12 Mar 2026'),
      findsOneWidget,
    );
    expect(find.text('A copy is still in your gallery'), findsOneWidget);
    // Genuine preview is unavailable in tests: honest broken-image tile,
    // never a substitute photo.
    expect(find.byIcon(Icons.broken_image_outlined), findsWidgets);

    await _expectSelectionSemantics(
      tester,
      candidateId: 'cand-1',
      accessibleLabel: 'Select IMG_2048.jpg for restore',
      selected: false,
    );
    await tester.tap(
      find.byKey(const ValueKey<String>('candidate-selection-cand-1')),
    );
    await tester.pump();
    expect(controller.isSelected('cand-1'), isTrue);
    await _expectSelectionSemantics(
      tester,
      candidateId: 'cand-1',
      accessibleLabel: 'Deselect IMG_2048.jpg',
      selected: true,
    );
    // The semantic check above scrolls to the card; this selection summary
    // is in the results header, so navigate upward to it before asserting.
    await _scrollUpToFinder(tester, find.text('1 selected across results'));
    expect(find.text('1 selected across results'), findsOneWidget);
    await _scrollToText(tester, 'Restore 1 selected');
    expect(find.text('Restore 1 selected'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('photo details sheet shows facts and unavailable preview', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedVerifiedCandidate(tester, controller);

    await _openCandidateDetails(
      tester,
      candidateId: 'cand-1',
      accessibleLabel: 'View photo details: IMG_2048.jpg',
    );

    expect(find.text('Preview unavailable'), findsWidgets);
    expect(
      find.textContaining('Confirmed in accessible system trash'),
      findsOneWidget,
    );
    expect(find.text('4000×3000'), findsWidgets);
    expect(find.textContaining('In trash until 12 Mar 2026'), findsWidgets);
    expect(tester.takeException(), isNull);

    await tester.tap(find.text('Close'));
    await tester.pumpAndSettle();
    expect(find.text('Close'), findsNothing);
  });

  testWidgets('completed scan with zero results says so plainly', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
    );
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 0,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pump();
    await tester.pump();

    await _scrollToText(tester, 'Search complete');
    expect(
      find.text(
        'No validated recovery candidates were found in the sources this scan could access.',
      ),
      findsOneWidget,
    );
    expect(tester.takeException(), isNull);
  });

  // -- Phase 3 walk presentation: honest E3/E4 labelling ------------------------

  Future<void> seedWalkCandidate(
    WidgetTester tester,
    ScanController controller, {
    required String candidateId,
    required String displayName,
    required domain.RecoveryClass recoveryClass,
    required domain.EvidenceTier evidenceTier,
    required domain.QualityClass qualityClass,
    int widthPx = 4000,
    int heightPx = 3000,
    domain.LocatorKind locatorKind = domain.LocatorKind.mediaStoreUri,
    String? locatorUri = 'content://media/external/images/media/1',
    String? hostLocatorUri,
    int? containerOffset,
    int? containerLength,
  }) async {
    _emitCandidateBatch(controller, 'session-1', [
      domainCandidate(
        candidateId: candidateId,
        displayName: displayName,
        recoveryClass: recoveryClass,
        evidenceTier: evidenceTier,
        qualityClass: qualityClass,
        widthPx: widthPx,
        heightPx: heightPx,
        locatorKind: locatorKind,
        locatorUri: locatorUri,
        hostLocatorUri: hostLocatorUri,
        containerOffset: containerOffset,
        containerLength: containerLength,
        // Walk-surfaced copies have no restoration handler in this
        // build (Phase 8): they must never be offered for restore.
        restorationEligibility: domain.RestorationEligibility.ineligible,
      ),
    ]);
    controller.onScanTerminated(
      domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        sources: const [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pumpAndSettle();
  }

  testWidgets('surviving copy badge and details never claim deletion', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedWalkCandidate(
      tester,
      controller,
      candidateId: 'walk-e3',
      displayName: 'hidden.jpg',
      recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
      evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
      qualityClass: domain.QualityClass.fullSize,
    );

    await _scrollToText(tester, 'FOUND FILES');
    expect(find.text('Copy found'), findsOneWidget);
    // No restore affordance for walk-surfaced copies.
    await _expectNoSelectionSemantics(
      tester,
      'Select hidden.jpg for restore',
    );

    await _openCandidateDetails(
      tester,
      candidateId: 'walk-e3',
      accessibleLabel: 'View photo details: hidden.jpg',
    );
    await _scrollActiveDetailsSheetTo(
      tester,
      'does not prove it is the original deleted file',
    );
    expect(
      find.textContaining('does not prove it is the original deleted file'),
      findsWidgets,
    );
    expect(
      find.textContaining('Confirmed in accessible system trash'),
      findsNothing,
    );
    expect(tester.takeException(), isNull);
  });

  testWidgets('thumbnail-size cache copy is labelled a thumbnail', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedWalkCandidate(
      tester,
      controller,
      candidateId: 'walk-e4t',
      displayName: '1700000001',
      recoveryClass: domain.RecoveryClass.cachedOrThumbnail,
      evidenceTier: domain.EvidenceTier.e4ThumbnailQuality,
      qualityClass: domain.QualityClass.thumbnailSize,
      widthPx: 320,
      heightPx: 240,
    );

    await _scrollToText(tester, 'FOUND FILES');
    expect(find.text('Thumbnail copy'), findsOneWidget);
    await _scrollToFinder(tester, find.textContaining('320×240'));
    expect(find.textContaining('320×240'), findsWidgets);
    expect(find.textContaining('4000×3000'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('full-size cache copy is not labelled a thumbnail', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedWalkCandidate(
      tester,
      controller,
      candidateId: 'walk-e4f',
      displayName: 'cachefull.jpg',
      recoveryClass: domain.RecoveryClass.cachedOrThumbnail,
      evidenceTier: domain.EvidenceTier.e4ThumbnailQuality,
      qualityClass: domain.QualityClass.fullSize,
    );

    await _scrollToText(tester, 'FOUND FILES');
    expect(find.text('Cache copy'), findsOneWidget);
    expect(find.text('Thumbnail copy'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('empty result wording covers storage search when walks ran', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
    );
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 0,
        sources: [
          domain.SourceOutcome(
            sessionId: 'session-1',
            sourceId: 'hidden_survivor_walk_images',
            status: domain.SourceScanStatus.completed,
            candidatesEmitted: 0,
            failureReason: domain.FailureReason.none,
            directoriesInspected: 12,
          ),
        ],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pump();
    await tester.pump();

    await _scrollToText(tester, 'Search complete');
    expect(
      find.textContaining(
        'No validated recovery candidates were found in the sources this scan could access',
      ),
      findsOneWidget,
    );
    expect(tester.takeException(), isNull);
  });

  testWidgets('diagnostics shows Phase 3 walk rows when counters ran', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 1200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final host = _FakeHost()
      ..diagnosticsResult = const domain.Diagnostics(
        sessionId: 'session-1',
        contractVersion: 5,
        state: domain.ScanTerminalState.completed,
        totalCandidates: 3,
        progressEventsDropped: 0,
        candidateBatchesDropped: 0,
        elapsedMs: 42,
        sources: [],
        failureReason: domain.FailureReason.none,
        recordsInspected: 900,
        publishedCandidates: 3,
        survivingCopiesValidated: 2,
        thumbnailArtifactsValidated: 1,
        hiddenArtifactsValidated: 1,
        identityDuplicatesSuppressed: 4,
        activeMediaExcluded: 61,
        filteredIrrelevantCount: 3,
        locationsInaccessible: 2,
        directoriesInspected: 318,
      );
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);
    await controller.startScan();
    await controller.reconcileDiagnostics();

    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        home: DiagnosticsScreen(controller: controller),
      ),
    );
    await tester.pump();

    await _scrollToText(tester, 'Surviving copies validated (E3)');
    expect(find.text('Surviving copies validated (E3)'), findsOneWidget);
    await _scrollToText(tester, 'Thumbnail artifacts validated (E4)');
    expect(
      find.text('Thumbnail artifacts validated (E4)'),
      findsOneWidget,
    );
    await _scrollToText(tester, 'Active media excluded');
    expect(find.text('Active media excluded'), findsOneWidget);
    await _scrollToText(tester, 'Directories inspected');
    expect(find.text('Directories inspected'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  // -- Phase 4 carving presentation ---------------------------------------------

  testWidgets('diagnostics shows Phase 4 carving rows when counters ran', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 1200);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final host = _FakeHost()
      ..diagnosticsResult = const domain.Diagnostics(
        sessionId: 'session-1',
        contractVersion: 5,
        state: domain.ScanTerminalState.completed,
        totalCandidates: 10,
        progressEventsDropped: 0,
        candidateBatchesDropped: 0,
        elapsedMs: 9000,
        sources: [],
        failureReason: domain.FailureReason.none,
        recordsInspected: 40,
        publishedCandidates: 10,
        containersDiscovered: 12,
        containersInspected: 11,
        bytesScanned: 987654,
        signatureMatches: 40,
        structurallyValidSegments: 12,
        invalidSegments: 20,
        truncatedSegments: 8,
        embeddedImagesValidated: 10,
        embeddedThumbnailsValidated: 2,
        activeComparisonBudgetExhausted: 3,
        budgetLimitEvents: 1,
      );
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);
    await controller.startScan();
    await controller.reconcileDiagnostics();

    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        home: DiagnosticsScreen(controller: controller),
      ),
    );
    await tester.pump();

    await _scrollToText(tester, 'Containers discovered (carving)');
    expect(find.text('Containers discovered (carving)'), findsOneWidget);
    await _scrollToText(tester, 'Container bytes scanned');
    expect(find.text('Container bytes scanned'), findsOneWidget);
    expect(find.text('987654'), findsOneWidget);
    await _scrollToText(tester, 'Embedded images validated');
    expect(find.text('Embedded images validated'), findsOneWidget);
    await _scrollToText(tester, 'Embedded EXIF thumbnails validated');
    expect(
      find.text('Embedded EXIF thumbnails validated'),
      findsOneWidget,
    );
    await _scrollToText(tester, 'Budget limits hit');
    expect(find.text('Budget limits hit'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('diagnostics hides carving rows when no carving ran', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 2400);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);

    final host = _FakeHost()
      ..diagnosticsResult = const domain.Diagnostics(
        sessionId: 'session-1',
        contractVersion: 5,
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        progressEventsDropped: 0,
        candidateBatchesDropped: 0,
        elapsedMs: 42,
        sources: [],
        failureReason: domain.FailureReason.none,
        recordsInspected: 9,
        publishedCandidates: 1,
      );
    final controller = ScanController(host: host);
    addTearDown(controller.dispose);
    await controller.startScan();
    await controller.reconcileDiagnostics();

    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        home: DiagnosticsScreen(controller: controller),
      ),
    );
    await tester.pump();

    expect(find.text('Containers discovered (carving)'), findsNothing);
    expect(find.text('Embedded images validated'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('embedded carved copy is labelled Embedded without offsets', (
    tester,
  ) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      photoOnly: true,
    );
    await seedWalkCandidate(
      tester,
      controller,
      candidateId: 'carve-e3',
      displayName: 'gallery3d.db',
      recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
      evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
      qualityClass: domain.QualityClass.fullSize,
      locatorKind: domain.LocatorKind.embeddedInContainer,
      locatorUri: null,
      hostLocatorUri: 'content://media/external/images/media/99',
      containerOffset: 424242,
      containerLength: 12345,
    );

    await _scrollToText(tester, 'FOUND FILES');
    expect(find.text('Copy found'), findsOneWidget);
    expect(find.textContaining('Embedded'), findsWidgets);
    // Byte offsets are diagnostics-only; they never reach the results UI.
    expect(find.textContaining('424242'), findsNothing);

    await _openCandidateDetails(
      tester,
      candidateId: 'carve-e3',
      accessibleLabel: 'View photo details: gallery3d.db',
    );
    expect(find.text('Inside another file'), findsOneWidget);
    expect(find.textContaining('424242'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('continue incomplete scan is offered only after budget limits', (
    tester,
  ) async {
    final host = _FakeHost();
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      host: host,
    );
    // A clean completion offers no continuation.
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.partial,
        totalCandidates: 0,
        sources: [
          domain.SourceOutcome(
            sessionId: 'session-1',
            sourceId: 'binary_artifact_carving_images',
            status: domain.SourceScanStatus.completed,
            candidatesEmitted: 0,
            failureReason: domain.FailureReason.none,
            detailCode: 'walk_budget_reached',
            budgetLimitEvents: 2,
          ),
        ],
        failureReason: domain.FailureReason.none,
        budgetLimitEvents: 2,
      ),
    );
    await tester.pump();
    await tester.pump();

    await _scrollToText(tester, 'Continue incomplete scan');
    expect(find.text('Continue incomplete scan'), findsOneWidget);
    await tester.tap(find.text('Continue incomplete scan'));
    await tester.pump();
    expect(host.lastRequest?.continueIncomplete, isTrue);
    expect(tester.takeException(), isNull);
  });

  // -- multi-file home: Recover All Files + per-category scope delegation ----
  // Each entry must reach the host with its own ScanScope. Every scan
  // starts through the real widget interaction (scroll + tap), never
  // by driving controller state directly.

  testWidgets('Recover All Files primary action requests ScanScope.all', (
    tester,
  ) async {
    _setView(tester, const Size(390, 844));
    final host = _FakeHost();
    final controller = await _loadedController(host);
    await tester.pumpWidget(_homeApp(controller));
    await tester.pump();

    await _scrollToText(tester, 'Recover All Files');
    await tester.tap(find.text('Recover All Files'));
    await tester.pump();
    await tester.pump();

    expect(host.lastRequest?.scope, domain.ScanScope.all);
    expect(tester.takeException(), isNull);
  });

  for (final entry in <(String, domain.ScanScope)>[
    ('Photos', domain.ScanScope.photo),
    ('Videos', domain.ScanScope.video),
    ('Audio', domain.ScanScope.audio),
    ('Documents', domain.ScanScope.document),
    ('ZIP archives', domain.ScanScope.other),
  ]) {
    final (label, scope) = entry;
    testWidgets('$label entry requests its own scan scope', (tester) async {
      _setView(tester, const Size(390, 844));
      final host = _FakeHost();
      if (scope == domain.ScanScope.document || scope == domain.ScanScope.other) {
        host
          ..safRequestResult = const domain.SafRequestOutcome(granted: true)
          ..safGrantsResult = const [
            domain.SafGrant(treeUri: 'content://tree/authorized', volumeId: 'primary'),
          ];
      }
      final controller = await _loadedController(host);
      await tester.pumpWidget(_homeApp(controller));
      await tester.pump();

      await _scrollToText(tester, label);
      await tester.tap(find.text(label));
      await tester.pump();
      await tester.pump();

      expect(host.lastRequest?.scope, scope);
      expect(tester.takeException(), isNull);
    });
  }

  testWidgets(
    'denying ZIP folder access does not disable the independent Photos scan',
    (tester) async {
      _setView(tester, const Size(390, 844));
      final host = _FakeHost();
      final controller = await _loadedController(host);
      await tester.pumpWidget(_homeApp(controller));
      await tester.pump();

      await _scrollToText(tester, 'ZIP archives');
      await tester.tap(find.text('ZIP archives'));
      await tester.pump();
      await tester.pump();
      expect(host.safRequestCount, 1);
      expect(host.lastRequest, isNull);
      expect(
        find.textContaining('No folder was authorized'),
        findsOneWidget,
      );

      await _scrollToText(tester, 'Photos');
      await tester.tap(find.text('Photos'));
      await tester.pump();
      await tester.pump();
      expect(host.lastRequest?.scope, domain.ScanScope.photo);
      expect(tester.takeException(), isNull);
    },
  );

  // -- multi-file home: independent per-category permission handling ---------
  testWidgets(
    'video/audio access states are independent of photo access',
    (tester) async {
      _setView(tester, const Size(360, 800));
      final host = _FakeHost()
        ..capabilitiesResult = domainSnapshot(
          photoAccess: domain.PhotoAccessState.fullAccess,
          videoAccess: domain.MediaAccessState.denied,
          audioAccess: domain.MediaAccessState.fullAccess,
        );
      final controller = await _loadedController(host);
      await tester.pumpWidget(
        _responsiveApp(
          textScale: 1.0,
          home: RecoveryScreen(
            controller: controller,
            onOpenSettings: () {},
            onOpenDiagnostics: () {},
          ),
        ),
      );
      await tester.pump();

      // Photo and audio rows report their own grants; only the denied
      // video plane offers its own Allow action. A photo grant never
      // implies video/audio access and vice versa.
      await _scrollToText(tester, 'Photo access enabled');
      expect(find.text('Photo access enabled'), findsOneWidget);
      await _scrollToText(tester, 'Video access denied');
      expect(find.text('Video access denied'), findsOneWidget);
      await _scrollToText(tester, 'Allow video access');
      expect(find.text('Allow video access'), findsOneWidget);
      await _scrollToText(tester, 'Audio access enabled');
      expect(find.text('Audio access enabled'), findsOneWidget);
      expect(find.text('Allow audio access'), findsNothing);
      // This snapshot carries no SAF grants or supported legacy shared
      // storage access, so the summary offers the current folder guidance.
      await _scrollToText(tester, 'Documents & archives');
      expect(find.text('Documents & archives'), findsOneWidget);
      expect(
        find.text(
          'Grant a folder in Settings to search supported documents and ZIP archives.',
        ),
        findsOneWidget,
      );
      await _scrollToText(tester, 'Grant folders');
      expect(find.text('Grant folders'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  // -- multi-file results: category filters, counts, eligibility -------------
  testWidgets(
    'results filter by category with counts and per-category eligibility',
    (tester) async {
      final controller = await _startHomeScan(
        tester,
        width: 390,
        textScale: 1.0,
      );

      // One restorable trashed photo (E1) and one ineligible surviving
      // document copy (E3): presentation keeps them honestly apart.
      _emitCandidateBatch(controller, 'session-1', [
        domainCandidate(
          candidateId: 'photo-1',
          evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
          recoveryClass: domain.RecoveryClass.verifiedDeleted,
          displayName: 'IMG_2048.jpg',
        ),
        domainCandidate(
          candidateId: 'doc-1',
          displayName: 'report.pdf',
          category: domain.FileCategory.document,
          fileFormat: domain.FileFormat.pdf,
          pageCount: 7,
          evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
          recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
          restorationEligibility:
              domain.RestorationEligibility.ineligible,
        ),
      ]);
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 2,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      await tester.pumpAndSettle();

      await _scrollToText(tester, 'FOUND FILES');
      // Honest per-category counts on the filter chips.
      expect(find.text('All · 2'), findsOneWidget);
      expect(find.text('Photos · 1'), findsOneWidget);
      expect(find.text('Documents · 1'), findsOneWidget);
      // The photo row is selectable for restore; the surviving
      // document copy is not (no restore handler in this build).
      await _scrollToText(tester, 'IMG_2048.jpg');
      await _expectSelectionSemantics(
        tester,
        candidateId: 'photo-1',
        accessibleLabel: 'Select IMG_2048.jpg for restore',
        selected: false,
      );
      await _scrollToText(tester, 'report.pdf');
      expect(find.textContaining('PDF document'), findsWidgets);
      expect(find.textContaining('7 pages'), findsWidgets);
      await _expectNoSelectionSemantics(
        tester,
        'Select report.pdf for restore',
      );

      // Filtering to Documents hides the photo — and with it the only
      // restorable candidate, so no restore action is offered.
      await _scrollUpToFinder(tester, find.text('Documents · 1'));
      await tester.tap(find.text('Documents · 1'));
      await tester.pump();
      await tester.pump();
      expect(find.text('report.pdf'), findsWidgets);
      expect(find.text('IMG_2048.jpg'), findsNothing);
      expect(find.textContaining('Restore'), findsNothing);

      // Filtering back to Photos restores the photo and its action.
      await _scrollUpToFinder(tester, find.text('Photos · 1'));
      await tester.tap(find.text('Photos · 1'));
      await tester.pump();
      await tester.pump();
      expect(find.text('IMG_2048.jpg'), findsWidgets);
      await _scrollToText(tester, 'Restore 1 file');
      expect(find.text('Restore 1 file'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets(
    'search and source filters work over results; selection survives filter changes',
    (tester) async {
      final controller = await _startHomeScan(
        tester,
        width: 390,
        textScale: 1.0,
      );
      _emitCandidateBatch(controller, 'session-1', [
        domainCandidate(
          candidateId: 'photo-z',
          displayName: 'zeta.jpg',
          category: domain.FileCategory.photo,
          domainValue: domain.SourceDomain.galleryCamera,
          recoveryClass: domain.RecoveryClass.verifiedDeleted,
          evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        ),
        domainCandidate(
          candidateId: 'photo-a',
          displayName: 'alpha.png',
          category: domain.FileCategory.photo,
          domainValue: domain.SourceDomain.screenshots,
          recoveryClass: domain.RecoveryClass.verifiedDeleted,
          evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        ),
        domainCandidate(
          candidateId: 'audio-1',
          displayName: 'voice-note.mp3',
          category: domain.FileCategory.audio,
          fileFormat: domain.FileFormat.mp3,
          domainValue: domain.SourceDomain.downloadsSaved,
          restorationEligibility: domain.RestorationEligibility.ineligible,
        ),
      ]);
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 3,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      await tester.pumpAndSettle();

      await _scrollToText(tester, 'Search names or formats');
      await tester.enterText(find.byType(TextField), 'voice-note');
      await tester.pump();
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['audio-1']);
      expect(find.text('voice-note.mp3'), findsWidgets);

      await _tapClearCandidateSearch(tester, controller);
      expect(
        controller.visibleCandidates.map((x) => x.candidateId).toList(),
        ['photo-z', 'photo-a', 'audio-1'],
      );
      await _scrollUpToFinder(tester, find.text('Photos · 2'));
      await tester.tap(find.text('Photos · 2'));
      await tester.pump();
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['photo-z', 'photo-a']);

      await _expectSelectionSemantics(
        tester,
        candidateId: 'photo-z',
        accessibleLabel: 'Select zeta.jpg for restore',
        selected: false,
      );
      await tester.tap(
        find.byKey(const ValueKey<String>('candidate-selection-photo-z')),
      );
      await tester.pump();
      expect(controller.isSelected('photo-z'), isTrue);
      await _expectSelectionSemantics(
        tester,
        candidateId: 'photo-z',
        accessibleLabel: 'Deselect zeta.jpg',
        selected: true,
      );

      // Selection survives moving away from Photos and back to the same
      // category, then remains selected while a search hides its row.
      await _scrollUpToFinder(tester, find.text('All · 3'));
      await tester.tap(find.text('All · 3'));
      await tester.pump();
      expect(controller.isSelected('photo-z'), isTrue);
      expect(
        controller.selectedRestorable.map((x) => x.candidateId).toList(),
        ['photo-z'],
      );
      await _scrollUpToFinder(tester, find.text('Photos · 2'));
      await tester.tap(find.text('Photos · 2'));
      await tester.pump();
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['photo-z', 'photo-a']);
      await _expectSelectionSemantics(
        tester,
        candidateId: 'photo-z',
        accessibleLabel: 'Deselect zeta.jpg',
        selected: true,
      );

      await _scrollUpToFinder(tester, find.byType(TextField));
      await tester.enterText(find.byType(TextField), 'alpha');
      await tester.pump();
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['photo-a']);
      expect(controller.selectedRestorable.map((x) => x.candidateId).toList(), ['photo-z']);
      await _tapClearCandidateSearch(tester, controller);
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['photo-z', 'photo-a']);
      expect(controller.selectedRestorable.map((x) => x.candidateId).toList(), ['photo-z']);

      await _scrollUpToFinder(tester, find.text('Screenshots · 1'));
      await tester.tap(find.text('Screenshots · 1'));
      await tester.pump();
      expect(controller.visibleCandidates.map((x) => x.candidateId).toList(), ['photo-a']);
      expect(controller.selectedRestorable.map((x) => x.candidateId).toList(), ['photo-z']);
      expect(find.text('Restore 1 selected'), findsOneWidget);
      expect(find.text('1 selected across results'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('continuation retains stable candidate selection ids', (tester) async {
    final host = _FakeHost();
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
      host: host,
    );
    final firstSession = controller.sessionId!;
    _emitCandidateBatch(controller, firstSession, [
      domainCandidate(candidateId: 'continue-selected', sessionId: firstSession),
    ]);
    controller.toggleSelection('continue-selected');
    controller.onScanTerminated(
      domain.ScanTerminatedEvent(
        firstSession,
        state: domain.ScanTerminalState.partial,
        totalCandidates: 1,
        sources: const [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pump();

    await controller.startScan(continueIncomplete: true);
    final nextSession = controller.sessionId!;
    _emitCandidateBatch(controller, nextSession, [
      domainCandidate(candidateId: 'continue-selected', sessionId: nextSession),
    ]);
    expect(controller.isSelected('continue-selected'), isTrue);
    expect(controller.selectedRestorable.single.candidateId, 'continue-selected');
    expect(tester.takeException(), isNull);
  });

  testWidgets('mixed restore report never presents unconditional success', (tester) async {
    _setView(tester, const Size(390, 844));
    final host = _FakeHost()
      ..restoreReportResult = const domain.RestoreReport(
        restoredCount: 1,
        failedCount: 1,
        skippedCount: 0,
        items: [
          domain.RestoreItemResult(
            candidateId: 'restore-good',
            status: domain.RestorationStatus.restored,
            failureReason: domain.FailureReason.none,
            hashVerificationState: domain.HashVerificationState.unverified,
            destinationUri: 'content://media/external/file/1',
          ),
          domain.RestoreItemResult(
            candidateId: 'restore-failed',
            status: domain.RestorationStatus.failed,
            failureReason: domain.FailureReason.ioError,
          ),
        ],
      );
    final controller = await _loadedController(host);
    await tester.pumpWidget(_homeApp(controller));
    await tester.pump();
    await _scrollToText(tester, 'Recover All Files');
    await tester.tap(find.text('Recover All Files'));
    await tester.pump();
    await tester.pump();
    _emitCandidateBatch(controller, 'session-1', [
      domainCandidate(
        candidateId: 'restore-good',
        displayName: 'restored.jpg',
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
      ),
      domainCandidate(
        candidateId: 'restore-failed',
        displayName: 'failed.jpg',
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        locatorUri: 'content://media/external/images/media/2',
      ),
    ]);
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 2,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pumpAndSettle();
    await _scrollToText(tester, 'Select all in this view');
    await tester.tap(find.text('Select all in this view'));
    await tester.pump();
    await _scrollToText(tester, 'Restore 2 selected');
    await tester.tap(find.text('Restore 2 selected'));
    await tester.pump();
    await tester.pump();
    await _scrollToText(tester, 'Restored state changed; integrity not verified');
    expect(find.text('Restored state changed; integrity not verified'), findsOneWidget);
    expect(find.text('Unverified 1'), findsOneWidget);
    expect(find.text('Failed 1'), findsOneWidget);
    expect(find.text('All restored items verified'), findsNothing);
    expect(find.textContaining('integrity not verified'), findsWidgets);
    expect(tester.takeException(), isNull);
  });

  testWidgets('audio playback controls reflect native lifecycle and stop on close', (tester) async {
    final controller = await _startHomeScan(
      tester,
      width: 390,
      textScale: 1.0,
    );
    _emitCandidateBatch(controller, 'session-1', [
      domainCandidate(
        candidateId: 'audio-play',
        displayName: 'voice-note.mp3',
        category: domain.FileCategory.audio,
        fileFormat: domain.FileFormat.mp3,
        durationMs: 9200,
      ),
    ]);
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pumpAndSettle();
    await _openCandidateDetails(
      tester,
      candidateId: 'audio-play',
      accessibleLabel: 'View audio details: voice-note.mp3',
    );
    expect(find.text('Measured duration 0:09'), findsOneWidget);
    await tester.tap(find.text('Play audio'));
    await tester.pump();
    await tester.pump();
    expect(controller.isPlayingCandidate('audio-play'), isTrue);
    expect(find.text('Stop playback'), findsOneWidget);
    await tester.tap(find.text('Stop playback'));
    await tester.pump();
    expect(controller.isPlayingCandidate('audio-play'), isFalse);
    await tester.tap(find.text('Close'));
    await tester.pumpAndSettle();
    expect(controller.isPlayingCandidate('audio-play'), isFalse);
    expect(tester.takeException(), isNull);
  });

  // -- candidate details sheet: bounded, scrollable, reachable ----------------
  // Regression coverage for the Correction Round 3 sheet fix: the sheet
  // body must scroll inside the correct bottom-sheet scrollable, Close
  // stays pinned and reachable before any scrolling, previews are
  // height-bounded, and unavailable-preview wording follows actual
  // restoration eligibility. Verified at every phone width and text
  // scale without enlarging the test viewport to hide defects.

  Future<void> scrollSheetTo(WidgetTester tester, String text) =>
      _scrollActiveDetailsSheetTo(tester, text);

  Future<void> seedSingleCandidate(
    WidgetTester tester,
    ScanController controller,
    domain.RecoveryCandidate candidate,
  ) async {
    _emitCandidateBatch(controller, 'session-1', [candidate]);
    controller.onScanTerminated(
      const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        sources: [],
        failureReason: domain.FailureReason.none,
      ),
    );
    await tester.pumpAndSettle();
  }

  Future<ScanController> sheetHost(
    WidgetTester tester, {
    required double width,
    required double scale,
    _FakeHost? host,
  }) async {
    _setView(tester, Size(width, 640));
    final fakeHost = host ?? _FakeHost();
    final controller = await _loadedController(fakeHost);
    await tester.pumpWidget(
      _responsiveApp(
        textScale: scale,
        home: RecoveryScreen(
          controller: controller,
          onOpenSettings: () {},
          onOpenDiagnostics: () {},
        ),
      ),
    );
    await tester.pump();
    // Start a real scan through the primary action so the controller
    // holds a session. Seeded batches/terminals are dropped unless
    // their session is current (ScanController._isCurrentSession),
    // which is why this helper must never seed before a scan starts. A
    // previous image-preview fixture can leave the reused viewport deep
    // in its lazy list, so first scroll upward to the real top anchor,
    // then down to this primary action.
    await _scrollUpToFinder(tester, find.text('All File Recovery'));
    await _scrollToText(tester, 'Recover All Files');
    await tester.tap(find.text('Recover All Files'));
    await tester.pump();
    await tester.pump();
    expect(fakeHost.lastRequest?.scope, domain.ScanScope.all);
    return controller;
  }

  testWidgets(
    'details sheet stays overflow-free and reachable across sizes/scales',
    (tester) async {
      for (final width in <double>[320, 360, 390]) {
        for (final scale in <double>[1.0, 1.5, 2.0]) {
          final controller = await sheetHost(
            tester,
            width: width,
            scale: scale,
          );
          await seedSingleCandidate(
            tester,
            controller,
            domainCandidate(
              candidateId: 'matrix-1',
              evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
              recoveryClass: domain.RecoveryClass.verifiedDeleted,
              displayName:
                  'IMG_2048_an_extremely_long_filename_from '
                  'some long burst sequence name 0001.jpg',
              trashExpiresAtEpochMs:
                  DateTime(2026, 3, 12).millisecondsSinceEpoch,
              existingMediaRelationship:
                  domain.ExistingMediaRelationship.identicalActiveCopyExists,
            ),
          );

          await _scrollToFinder(
            tester,
            find.textContaining('IMG_2048_an_extremely_long'),
          );
          await tester.tap(
            find.bySemanticsLabel(
              'View photo details: IMG_2048_an_extremely_long_filename_from '
              'some long burst sequence name 0001.jpg',
            ),
          );
          await tester.pumpAndSettle();

          // Close is pinned in the header: reachable immediately at
          // every size/scale, before any sheet scrolling. Eligible E1
          // wording is grounded in engine restoration eligibility.
          expect(find.text('Close'), findsOneWidget);
          expect(
            find.textContaining('can still be restored'),
            findsWidgets,
          );
          // Evidence and the restore action remain reachable by
          // scrolling the sheet body (correct bottom-sheet scrollable),
          // in top-to-bottom content order.
          await scrollSheetTo(tester, 'Confirmed in accessible system trash');
          expect(
            find.textContaining('Confirmed in accessible system trash'),
            findsWidgets,
          );
          await scrollSheetTo(tester, 'Restore this file');
          expect(find.text('Restore this file'), findsOneWidget);
          expect(tester.takeException(), isNull);

          await tester.tap(find.text('Close'));
          await tester.pumpAndSettle();
          expect(find.text('Close'), findsNothing);
        }
      }
    },
  );

  testWidgets(
    'embedded carved details stay reachable and honest at 320dp/200%',
    (tester) async {
      final controller = await sheetHost(tester, width: 320, scale: 2.0);
      await seedSingleCandidate(
        tester,
        controller,
        domainCandidate(
          candidateId: 'carve-1',
          displayName: 'camera_cache_container.db',
          recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
          evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
          qualityClass: domain.QualityClass.fullSize,
          locatorKind: domain.LocatorKind.embeddedInContainer,
          locatorUri: null,
          hostLocatorUri: 'content://media/external/images/media/99',
          containerOffset: 424242,
          containerLength: 12345,
          restorationEligibility: domain.RestorationEligibility.ineligible,
        ),
      );

      await _openCandidateDetails(
        tester,
        candidateId: 'carve-1',
        accessibleLabel: 'View photo details: camera_cache_container.db',
      );

      // Unavailable-preview wording follows ineligibility: shown
      // exactly as found, never described as preserved/restorable.
      expect(
        find.textContaining('cannot be restored from here'),
        findsWidgets,
      );
      expect(find.textContaining('can still be restored'), findsNothing);
      expect(find.textContaining('424242'), findsNothing);
      await scrollSheetTo(tester, 'Inside another file');
      expect(find.text('Inside another file'), findsOneWidget);
      await scrollSheetTo(tester, 'Not restorable from this copy');
      expect(find.text('Not restorable from this copy'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('document details show ineligible wording and pages fact', (
    tester,
  ) async {
    final controller = await sheetHost(tester, width: 360, scale: 1.5);
    await seedSingleCandidate(
      tester,
      controller,
      domainCandidate(
        candidateId: 'doc-1',
        displayName: 'report.pdf',
        category: domain.FileCategory.document,
        fileFormat: domain.FileFormat.pdf,
        pageCount: 7,
        evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
        recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
        restorationEligibility: domain.RestorationEligibility.ineligible,
      ),
    );

    await _openCandidateDetails(
      tester,
      candidateId: 'doc-1',
      accessibleLabel: 'View document details: report.pdf',
    );

    expect(find.textContaining('PDF document'), findsWidgets);
    expect(
      find.textContaining('cannot be restored from here'),
      findsWidgets,
    );
    expect(find.textContaining('can still be restored'), findsNothing);
    await scrollSheetTo(tester, 'PAGES');
    expect(find.text('PAGES'), findsOneWidget);
    expect(find.text('7'), findsOneWidget);
    await scrollSheetTo(tester, 'Not restorable from this copy');
    expect(find.text('Not restorable from this copy'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('archive details show ineligible wording at 390dp', (
    tester,
  ) async {
    final controller = await sheetHost(tester, width: 390, scale: 1.0);
    await seedSingleCandidate(
      tester,
      controller,
      domainCandidate(
        candidateId: 'zip-1',
        displayName: 'backup_2024.zip',
        category: domain.FileCategory.archive,
        fileFormat: domain.FileFormat.zip,
        evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
        recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
        restorationEligibility: domain.RestorationEligibility.ineligible,
      ),
    );

    await _openCandidateDetails(
      tester,
      candidateId: 'zip-1',
      accessibleLabel: 'View archive details: backup_2024.zip',
    );

    expect(
      find.textContaining('cannot be restored from here'),
      findsWidgets,
    );
    expect(find.textContaining('can still be restored'), findsNothing);
    await scrollSheetTo(tester, 'Not restorable from this copy');
    expect(find.text('Not restorable from this copy'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('audio details hero stays reachable at 320dp/200%', (
    tester,
  ) async {
    final controller = await sheetHost(tester, width: 320, scale: 2.0);
    await seedSingleCandidate(
      tester,
      controller,
      domainCandidate(
        candidateId: 'audio-1',
        displayName: 'tone.mp3',
        category: domain.FileCategory.audio,
        fileFormat: domain.FileFormat.mp3,
        durationMs: 61000,
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
      ),
    );

    await _openCandidateDetails(
      tester,
      candidateId: 'audio-1',
      accessibleLabel: 'View audio details: tone.mp3',
    );

    expect(
      find.bySemanticsLabel('Audio preview for tone.mp3'),
      findsOneWidget,
    );
    expect(find.text('Play audio'), findsOneWidget);
    await scrollSheetTo(tester, 'Restore this file');
    expect(find.text('Restore this file'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  // Real generated PNG fixtures (solid emerald) in both orientations so
  // Image.file genuinely decodes; the sheet must bound preview height
  // to 45% of the 640dp test viewport while preserving aspect ratio.
  const landscapePngBase64 =
      'iVBORw0KGgoAAAANSUhEUgAAAPAAAAB4CAIAAABD1OhwAAABXElEQVR4nO3SUQkAIBTAwBfFhGYyqiUEYRxcgH1s1tmQMd8L4CFDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphibF0KQYmhRDk2JoUgxNiqFJMTQphiblAosLvr1eSIlZAAAAAElFTkSuQmCC';
  const portraitPngBase64 =
      'iVBORw0KGgoAAAANSUhEUgAAAHgAAADwCAIAAABE5TcwAAABtklEQVR4nO3QAQkAIADAMKOY0ExGtYXCHTzA2Zh76ULj+cEngQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnQr0KBbgQbdCjToVqBBtwINuhVo0K1Ag24FGnSrA0I2vr2VoDtfAAAAAElFTkSuQmCC';

  testWidgets(
    'image preview is height-bounded at 320dp/200% (portrait+landscape)',
    (tester) async {
      final dir = Directory.systemTemp.createTempSync('preview_fixture_');
      addTearDown(() => dir.deleteSync(recursive: true));
      final portraitPath = '${dir.path}/portrait.png';
      final landscapePath = '${dir.path}/landscape.png';
      File(portraitPath).writeAsBytesSync(base64Decode(portraitPngBase64));
      File(landscapePath).writeAsBytesSync(base64Decode(landscapePngBase64));

      for (final fixture in <(String, String, int, int)>[
        ('portrait', portraitPath, 120, 240),
        ('landscape', landscapePath, 240, 120),
      ]) {
        final (name, path, w, h) = fixture;
        final host = _FakeHost()
          ..previewBuilder = (candidateId) => domain.CandidatePreview(
                candidateId: candidateId,
                available: true,
                filePath: path,
                widthPx: w,
                heightPx: h,
              );
        final controller = await sheetHost(
          tester,
          width: 320,
          scale: 2.0,
          host: host,
        );
        await seedSingleCandidate(
          tester,
          controller,
          domainCandidate(
            candidateId: 'img-$name',
            displayName: 'IMG_$name.jpg',
            evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
            recoveryClass: domain.RecoveryClass.verifiedDeleted,
          ),
        );

        await _openCandidateDetails(
          tester,
          candidateId: 'img-$name',
          accessibleLabel: 'View photo details: IMG_$name.jpg',
        );

        final imageFinder = find.descendant(
          of: find.byType(SingleChildScrollView),
          matching: find.byType(Image),
        );
        expect(imageFinder, findsOneWidget);
        // Preview height is capped at 45% of the 640dp viewport.
        expect(
          tester.getSize(imageFinder).height,
          lessThanOrEqualTo(288),
        );
        expect(tester.takeException(), isNull);

        await tester.tap(find.text('Close'));
        await tester.pumpAndSettle();
        expect(find.text('Close'), findsNothing);
      }
    },
  );

}
