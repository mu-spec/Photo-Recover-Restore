// ScanController (lib/state/scan_controller.dart) lifecycle tests.
//
// A scripted FakeHost stands in for the native engine; events are fed to
// the controller through its RecoveryEventSink surface — exactly the path
// RecoveryService uses in production. Coverage: capability separation,
// single-flight start, duplicate prevention, batch accumulation/dedupe,
// stale-session rejection, per-source accounting, exactly-once terminal
// finalisation, diagnostics reconciliation, honest FAILED surfacing, and
// restore argument shaping.
import 'dart:async';

import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_service.dart';
import 'package:photo_recovery/domain/recovery_models.dart' as domain;
import 'package:photo_recovery/state/scan_controller.dart';

import '../support/fixtures.dart';

class _FakeHost implements RecoveryHost {
  domain.CapabilitySnapshot capabilitiesResult = domainSnapshot();
  final capabilityRefreshes = <Completer<domain.CapabilitySnapshot>>[];
  List<domain.SafGrant> safGrantsResult = const [];
  Object? startError;
  int startCalls = 0;
  int _sessionCounter = 0;
  String? cancelledSessionId;
  Completer<String>? startCompleter;
  Object? diagnosticsError;
  domain.Diagnostics diagnosticsResult = domainDiagnostics(
    sessionId: kSessionId,
    state: domain.ScanTerminalState.running,
  );
  domain.CandidatePage pageResult = const domain.CandidatePage(
    sessionId: kSessionId,
    totalMatching: 0,
    offset: 0,
    candidates: [],
    hasMore: false,
  );
  domain.RestoreReport restoreResult = const domain.RestoreReport(
    restoredCount: 0,
    failedCount: 0,
    skippedCount: 0,
    items: [],
  );
  String? lastRestoreSessionId;
  List<String>? lastRestoreIds;
  int restoreCalls = 0;
  List<domain.UnresolvedRestore> unresolvedRestoreResults =
      const <domain.UnresolvedRestore>[];
  bool retryAuthorizationResult = false;
  final List<String> authorizedRetryTransactionIds = <String>[];

  @override
  Future<domain.CapabilitySnapshot> getCapabilities() async {
    if (capabilityRefreshes.isNotEmpty) {
      return capabilityRefreshes.removeAt(0).future;
    }
    return capabilitiesResult;
  }

  @override
  Future<domain.PermissionResult> requestPhotoAccess() async =>
      const domain.PermissionResult(
        photoAccess: domain.PhotoAccessState.fullAccess,
        fullAccessGranted: true,
      );

  List<domain.ScanScope>? lastMediaAccessScopes;

  @override
  Future<domain.PermissionResult> requestMediaAccess(
    List<domain.ScanScope> scopes,
  ) async {
    lastMediaAccessScopes = scopes;
    return const domain.PermissionResult(
      photoAccess: domain.PhotoAccessState.fullAccess,
      fullAccessGranted: true,
    );
  }

  bool playAudioResult = true;
  String? lastPlaySessionId;
  String? lastPlayCandidateId;
  int stopAudioCalls = 0;

  bool openExternalFileResult = true;
  final openedLocators = <String>[];

  @override
  Future<bool> openExternalFile(String locator) async {
    openedLocators.add(locator);
    return openExternalFileResult;
  }

  int cancelRestorationCalls = 0;

  @override
  Future<bool> shareRestoredFile(String locator) async => true;

  @override
  void cancelRestoration() {
    cancelRestorationCalls++;
  }

  @override
  Future<bool> playAudio(String sessionId, String candidateId) async {
    lastPlaySessionId = sessionId;
    lastPlayCandidateId = candidateId;
    return playAudioResult;
  }

  @override
  void stopAudioPlayback() {
    stopAudioCalls++;
  }

  @override
  Future<domain.SafRequestOutcome> requestSafTreeAccess() async =>
      const domain.SafRequestOutcome(granted: false);

  @override
  Future<List<domain.SafGrant>> getSafGrants() async => safGrantsResult;

  @override
  Future<List<domain.VolumeInfo>> getStorageVolumes() async =>
      capabilitiesResult.volumes;

  domain.ScanRequest? lastScanRequest;

  @override
  Future<String> startScan(domain.ScanRequest request) async {
    lastScanRequest = request;
    startCalls++;
    final error = startError;
    if (error != null) throw error;
    final pending = startCompleter;
    if (pending != null) return pending.future;
    _sessionCounter++;
    return 'session-$_sessionCounter';
  }

  @override
  Future<void> cancelScan(String sessionId) async {
    cancelledSessionId = sessionId;
  }

  @override
  Future<domain.Diagnostics> getDiagnostics(String sessionId) async {
    final error = diagnosticsError;
    if (error != null) throw error;
    return diagnosticsResult;
  }

  @override
  Future<domain.CandidatePage> getCandidatesPage({
    required String sessionId,
    required int offset,
    required int limit,
    domain.SourceDomain? domainFilter,
  }) async =>
      pageResult;

  @override
  Future<domain.RestoreReport> restoreCandidates(
    String sessionId,
    List<String> candidateIds,
  ) async {
    restoreCalls++;
    lastRestoreSessionId = sessionId;
    lastRestoreIds = candidateIds;
    return restoreResult;
  }

  @override
  Future<List<domain.UnresolvedRestore>> getUnresolvedRestores() async =>
      unresolvedRestoreResults;

  @override
  Future<bool> authorizeRestoreRetryAfterReview(String transactionId) async {
    authorizedRetryTransactionIds.add(transactionId);
    return retryAuthorizationResult;
  }

  domain.CandidatePreview Function(String candidateId)? previewBuilder;
  Object? previewError;
  int previewCalls = 0;

  @override
  Future<domain.CandidatePreview> getCandidatePreview(
    String sessionId,
    String candidateId, {
    int maxWidthPx = 512,
  }) async {
    previewCalls++;
    final error = previewError;
    if (error != null) throw error;
    final builder = previewBuilder;
    if (builder != null) return builder(candidateId);
    return domain.CandidatePreview(
      candidateId: candidateId,
      available: false,
      reasonCode: 'test_unavailable',
    );
  }
}

domain.SourceOutcome _outcome(
  String sourceId,
  domain.SourceScanStatus status, {
  int emitted = 0,
  domain.FailureReason failure = domain.FailureReason.none,
}) =>
    domain.SourceOutcome(
      sessionId: kSessionId,
      sourceId: sourceId,
      status: status,
      candidatesEmitted: emitted,
      failureReason: failure,
    );

void main() {
  group('capability state is separate from scan state', () {
    test('older capability refresh cannot overwrite a newer snapshot', () async {
      final host = _FakeHost();
      final older = Completer<domain.CapabilitySnapshot>();
      final newer = Completer<domain.CapabilitySnapshot>();
      host.capabilityRefreshes
        ..add(older)
        ..add(newer);
      final controller = ScanController(host: host);

      final firstRequest = controller.refreshCapabilities();
      final secondRequest = controller.refreshCapabilities();
      newer.complete(domainSnapshot(photoAccess: domain.PhotoAccessState.denied));
      await secondRequest;
      older.complete(domainSnapshot(photoAccess: domain.PhotoAccessState.fullAccess));
      await firstRequest;

      expect(controller.photoAccess, domain.PhotoAccessState.denied);
      expect(controller.capabilitiesLoading, isFalse);
      controller.dispose();
    });

    test('refreshCapabilities populates sources and SAF grants', () async {
      final host = _FakeHost()
        ..capabilitiesResult = domainSnapshot(
          sources: const [
            domain.SourceCapability(
              sourceId: kSourceId,
              status: domain.CapabilityStatus.available,
              plane: domain.AccessPlane.mediaStore,
            ),
          ],
        )
        ..safGrantsResult = const [
          domain.SafGrant(treeUri: 'content://tree/1', volumeId: 'primary'),
        ];
      final controller = ScanController(host: host);
      await controller.refreshCapabilities();
      expect(controller.photoAccess, domain.PhotoAccessState.fullAccess);
      expect(controller.sources, hasLength(1));
      expect(controller.anySourceAvailable, isTrue);
      expect(controller.safGrants.single.treeUri, 'content://tree/1');
      expect(controller.phase, ScanPhase.idle);
      controller.dispose();
    });
  });

  group('scan lifecycle', () {
    test('startScan transitions idle -> starting -> running', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      final phases = <ScanPhase>[];
      controller.addListener(() => phases.add(controller.phase));
      final started = await controller.startScan();
      expect(started, isTrue);
      expect(controller.phase, ScanPhase.running);
      expect(controller.sessionId, 'session-1');
      expect(host.startCalls, 1);
      expect(phases, contains(ScanPhase.starting));
      controller.dispose();
    });

    test('continueIncomplete is forwarded to the host request', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      expect(await controller.startScan(continueIncomplete: true), isTrue);
      expect(host.lastScanRequest?.continueIncomplete, isTrue);
      controller.dispose();

      final host2 = _FakeHost();
      final controller2 = ScanController(host: host2);
      expect(await controller2.startScan(), isTrue);
      expect(host2.lastScanRequest?.continueIncomplete, isFalse);
      controller2.dispose();
    });

    test('duplicate start is rejected client-side', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      expect(await controller.startScan(), isTrue);
      expect(await controller.startScan(), isFalse);
      expect(host.startCalls, 1);
      controller.dispose();
    });

    test('bridge error on start surfaces and returns to idle', () async {
      final host = _FakeHost()
        ..startError = const RecoveryBridgeException(
          'scan_already_active',
          'native already running',
        );
      final controller = ScanController(host: host);
      expect(await controller.startScan(), isFalse);
      expect(controller.phase, ScanPhase.idle);
      expect(controller.hasError, isTrue);
      expect(controller.errorCode, 'scan_already_active');
      controller.dispose();
    });

    test('candidate batches accumulate and deduplicate by id', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      final c1 = domainCandidate(candidateId: 'cand-1');
      final c2 = domainCandidate(candidateId: 'cand-2');
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [c1, c2]),
      );
      // Redelivered batch (at-least-once transport) must not duplicate.
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [c1, c2]),
      );
      expect(controller.candidates.map((c) => c.candidateId),
          ['cand-1', 'cand-2']);
      controller.dispose();
    });

    test('evidence update replaces row in place and preserves selection', () async {
      // Phase 7 (§20/§22): a stronger-evidence rediscovery arrives with
      // the SAME candidate id — the row updates in place, selection
      // survives, order and counts stay exact.
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      final v1 = domainCandidate(
        candidateId: 'cand-1',
        restorationEligibility: domain.RestorationEligibility.ineligible,
      );
      final c2 = domainCandidate(candidateId: 'cand-2');
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [v1, c2]),
      );
      controller.toggleSelection('cand-1');
      final v2 = domainCandidate(
        candidateId: 'cand-1',
        restorationEligibility: domain.RestorationEligibility.eligible,
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
      );
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [v2]),
      );
      expect(controller.candidates.map((c) => c.candidateId),
          ['cand-1', 'cand-2']);
      expect(controller.candidates.first.restorationEligibility,
          domain.RestorationEligibility.eligible);
      expect(controller.candidates.first.evidenceTier,
          domain.EvidenceTier.e1MediaStoreTrashed);
      expect(controller.isSelected('cand-1'), isTrue);
      expect(controller.candidateCountFor(domain.FileCategory.photo), 2);
      controller.dispose();
    });

    test('progress and source-finished events are recorded per source', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onProgress(
        const domain.ScanProgressEvent(
          'session-1',
          sourceId: kSourceId,
          itemsScanned: 42,
          candidatesFound: 3,
        ),
      );
      controller.onSourceFinished(
        domain.SourceFinishedEvent(
          'session-1',
          _outcome(kSourceId, domain.SourceScanStatus.completed, emitted: 3),
        ),
      );
      expect(controller.progressBySource[kSourceId]?.itemsScanned, 42);
      expect(controller.progressBySource[kSourceId]?.candidatesFound, 3);
      expect(controller.outcomesBySource[kSourceId]?.candidatesEmitted, 3);
      controller.dispose();
    });

    test('stale-session events are ignored', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onProgress(
        const domain.ScanProgressEvent(
          'session-OTHER',
          sourceId: kSourceId,
          itemsScanned: 999,
          candidatesFound: 999,
        ),
      );
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-OTHER', [
          domainCandidate(sessionId: 'session-OTHER'),
        ]),
      );
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-OTHER',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 5,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      expect(controller.progressBySource, isEmpty);
      expect(controller.candidates, isEmpty);
      expect(controller.phase, ScanPhase.running);
      expect(controller.terminal, isNull);
      controller.dispose();
    });

    test('terminal event finalizes exactly once and frees the slot', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();
      const terminal = domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 2,
        sources: [],
        failureReason: domain.FailureReason.none,
      );
      controller.onScanTerminated(terminal);
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.sessionId, isNull);
      expect(controller.lastSessionId, 'session-1');
      // A duplicate/late terminal for the same session is ignored.
      controller.onScanTerminated(terminal);
      expect(controller.terminal?.state, domain.ScanTerminalState.completed);
      // A new scan may start afterwards.
      expect(await controller.startScan(), isTrue);
      expect(controller.sessionId, 'session-2');
      controller.dispose();
    });

    test('empty-registry FAILED terminal is surfaced honestly', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onScanTerminated(
        domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.failed,
          totalCandidates: 0,
          sources: const [],
          failureReason: domain.FailureReason.sourceFailed,
          detailCode: 'no_sources_registered',
        ),
      );
      expect(controller.terminal?.state, domain.ScanTerminalState.failed);
      expect(controller.terminal?.detailCode, 'no_sources_registered');
      expect(controller.candidates, isEmpty);
      controller.dispose();
    });

    test('cancel sets cancelling then terminal cancelled finalizes', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();
      await controller.cancelScan();
      expect(controller.phase, ScanPhase.cancelling);
      expect(host.cancelledSessionId, 'session-1');
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.cancelled,
          totalCandidates: 0,
          sources: [],
          failureReason: domain.FailureReason.userCancelled,
        ),
      );
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.terminal?.state, domain.ScanTerminalState.cancelled);
      controller.dispose();
    });

    test('reconcileDiagnostics finalizes when the terminal event was missed', () async {
      final host = _FakeHost()
        ..diagnosticsResult = domainDiagnostics(
          sessionId: 'session-1',
          state: domain.ScanTerminalState.failed,
          failureReason: domain.FailureReason.sourceFailed,
          detailCode: 'no_sources_registered',
        );
      final controller = ScanController(host: host);
      await controller.startScan();
      await controller.reconcileDiagnostics();
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.terminal?.detailCode, 'no_sources_registered');
      expect(controller.sessionId, isNull);
      controller.dispose();
    });

    test('terminal reconciliation fetches authoritative pages after a dropped batch', () async {
      final host = _FakeHost()
        ..diagnosticsResult = domainDiagnostics(
          sessionId: 'session-1',
          state: domain.ScanTerminalState.completed,
        )
        ..pageResult = domain.CandidatePage(
          sessionId: 'session-1',
          totalMatching: 2,
          offset: 0,
          candidates: [
            domainCandidate(candidateId: 'missed-1'),
            domainCandidate(candidateId: 'missed-2'),
          ],
          hasMore: false,
        );
      final controller = ScanController(host: host);
      await controller.startScan();

      // Neither result notification reached the controller.
      await controller.reconcileDiagnostics();

      expect(controller.phase, ScanPhase.terminated);
      expect(controller.candidates.map((c) => c.candidateId),
          ['missed-1', 'missed-2']);
      controller.dispose();
    });

    test('reconcileDiagnostics while running does not finalize', () async {
      final host = _FakeHost()
        ..diagnosticsResult = domainDiagnostics(
          sessionId: 'session-1',
          state: domain.ScanTerminalState.running,
        );
      final controller = ScanController(host: host);
      await controller.startScan();
      await controller.reconcileDiagnostics();
      expect(controller.phase, ScanPhase.running);
      expect(controller.lastDiagnostics?.state,
          domain.ScanTerminalState.running);
      controller.dispose();
    });

    test('loadCandidatePage merges without duplicating listed candidates', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-1'),
        ]),
      );
      host.pageResult = domain.CandidatePage(
        sessionId: 'session-1',
        totalMatching: 3,
        offset: 0,
        candidates: [
          domainCandidate(candidateId: 'cand-1'),
          domainCandidate(candidateId: 'cand-2'),
          domainCandidate(candidateId: 'cand-3'),
        ],
        hasMore: false,
      );
      await controller.loadCandidatePage(offset: 0, limit: 50);
      expect(controller.candidates.map((c) => c.candidateId),
          ['cand-1', 'cand-2', 'cand-3']);
      controller.dispose();
    });
  });

  group('startup races and reconciliation', () {
    test('terminal event triggers full authoritative store reconciliation', () async {
      final host = _FakeHost()
        ..pageResult = domain.CandidatePage(
          sessionId: 'session-1',
          totalMatching: 1,
          offset: 0,
          candidates: [domainCandidate(candidateId: 'lost-batch')],
          hasMore: false,
        );
      final controller = ScanController(host: host);
      await controller.startScan();
      controller.onScanTerminated(const domain.ScanTerminatedEvent(
        'session-1',
        state: domain.ScanTerminalState.completed,
        totalCandidates: 1,
        sources: [],
        failureReason: domain.FailureReason.none,
      ));
      await Future<void>.delayed(Duration.zero);
      expect(controller.candidates.map((c) => c.candidateId), ['lost-batch']);
      controller.dispose();
    });

    test('terminal event arriving during startup finalizes the scan', () async {
      final host = _FakeHost();
      final completer = Completer<String>();
      host.startCompleter = completer;
      final controller = ScanController(host: host);
      final started = controller.startScan();
      // Empty-registry native scan terminates before Dart learns the id.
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
      completer.complete('session-1');
      expect(await started, isTrue);
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.sessionId, isNull);
      expect(controller.terminal?.detailCode, 'no_sources_registered');
      controller.dispose();
    });

    test('events arriving during startup are replayed in order', () async {
      final host = _FakeHost();
      final completer = Completer<String>();
      host.startCompleter = completer;
      final controller = ScanController(host: host);
      final started = controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-early'),
        ]),
      );
      controller.onProgress(
        const domain.ScanProgressEvent(
          'session-1',
          sourceId: kSourceId,
          itemsScanned: 5,
          candidatesFound: 1,
        ),
      );
      completer.complete('session-1');
      expect(await started, isTrue);
      expect(controller.phase, ScanPhase.running);
      expect(controller.candidates.map((c) => c.candidateId), ['cand-early']);
      expect(controller.progressBySource[kSourceId]?.itemsScanned, 5);
      controller.dispose();
    });

    test('immediate reconciliation finalizes a missed terminal event', () async {
      final host = _FakeHost()
        ..diagnosticsResult = domainDiagnostics(
          sessionId: 'session-1',
          state: domain.ScanTerminalState.failed,
          failureReason: domain.FailureReason.sourceFailed,
          detailCode: 'no_sources_registered',
        );
      final controller = ScanController(host: host);
      expect(await controller.startScan(), isTrue);
      await pumpEventQueue();
      await pumpEventQueue();
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.terminal?.state, domain.ScanTerminalState.failed);
      expect(controller.terminal?.detailCode, 'no_sources_registered');
      controller.dispose();
    });

    test('unknown-session diagnostics finalize as FAILED, never endless', () async {
      final host = _FakeHost()
        ..diagnosticsError = const RecoveryBridgeException(
          'session_not_found',
          'Unknown or expired scan session',
        );
      final controller = ScanController(host: host);
      expect(await controller.startScan(), isTrue);
      await pumpEventQueue();
      await pumpEventQueue();
      expect(controller.phase, ScanPhase.terminated);
      expect(controller.terminal?.state, domain.ScanTerminalState.failed);
      expect(controller.terminal?.detailCode, 'session_unknown');
      controller.dispose();
    });

    test('disposed controller ignores late events without throwing', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.dispose();
      controller.onProgress(
        const domain.ScanProgressEvent(
          'session-1',
          sourceId: kSourceId,
          itemsScanned: 1,
          candidatesFound: 1,
        ),
      );
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-late'),
        ]),
      );
      expect(controller.candidates, isEmpty);
    });

    test('consecutive scans work and clear prior candidates', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-first'),
        ]),
      );
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 1,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      expect(await controller.startScan(), isTrue);
      expect(controller.sessionId, 'session-2');
      expect(controller.candidates, isEmpty);
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-2',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 0,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      expect(controller.phase, ScanPhase.terminated);
      controller.dispose();
    });
  });

  group('restore contract shaping', () {
    test('only eligible candidates are sent, with the session id', () async {
      final host = _FakeHost()
        ..restoreResult = const domain.RestoreReport(
          restoredCount: 0,
          failedCount: 2,
          skippedCount: 0,
          items: [],
        );
      final controller = ScanController(host: host);
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-eligible'),
          domainCandidate(
            candidateId: 'cand-redundant',
            restorationEligibility:
                domain.RestorationEligibility.eligibleRedundant,
          ),
          domainCandidate(
            candidateId: 'cand-ineligible',
            restorationEligibility:
                domain.RestorationEligibility.ineligible,
          ),
        ]),
      );
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.partial,
          totalCandidates: 3,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      await controller.restoreListedCandidates();
      expect(host.restoreCalls, 1);
      expect(host.lastRestoreSessionId, 'session-1');
      expect(host.lastRestoreIds, ['cand-eligible', 'cand-redundant']);
      expect(controller.lastRestoreReport?.failedCount, 2);
      controller.dispose();
    });

    test('no eligible candidates means no bridge call', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(
            candidateId: 'cand-existing',
            restorationEligibility:
                domain.RestorationEligibility.ineligible,
            recoveryClass: domain.RecoveryClass.existingMedia,
          ),
        ]),
      );
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 1,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );
      await controller.restoreListedCandidates();
      expect(host.restoreCalls, 0);
      controller.dispose();
    });
  });

  group('Phase 2 previews, selection and restore outcomes', () {
    test('previewFor without a session is honestly unavailable', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      final preview = await controller.previewFor('cand-1');
      expect(preview.available, isFalse);
      expect(preview.reasonCode, 'no_session');
      expect(host.previewCalls, 0);
      controller.dispose();
    });

    test('previewFor caches and deduplicates in-flight requests', () async {
      final host = _FakeHost()
        ..previewBuilder = (id) => domain.CandidatePreview(
              candidateId: id,
              available: true,
              filePath: '/cache/$id.jpg',
              widthPx: 512,
              heightPx: 384,
            );
      final controller = ScanController(host: host);
      await controller.startScan();

      final first = await controller.previewFor('cand-1');
      final second = await controller.previewFor('cand-1');

      expect(first.available, isTrue);
      expect(second.filePath, '/cache/cand-1.jpg');
      expect(host.previewCalls, 1);
      expect(controller.cachedPreview('cand-1')?.available, isTrue);
      controller.dispose();
    });

    test('preview bridge failures resolve to unavailable, never throw', () async {
      final host = _FakeHost()
        ..previewError =
            const RecoveryBridgeException('engine_missing', 'no engine');
      final controller = ScanController(host: host);
      await controller.startScan();

      final preview = await controller.previewFor('cand-1');

      expect(preview.available, isFalse);
      expect(preview.reasonCode, 'preview_failed');
      expect(controller.cachedPreview('cand-1')?.reasonCode, 'preview_failed');
      controller.dispose();
    });

    test('selection toggles, select-all and clear', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-1'),
          domainCandidate(candidateId: 'cand-2'),
        ]),
      );

      controller.toggleSelection('cand-1');
      expect(controller.isSelected('cand-1'), isTrue);
      expect(controller.selectedCandidates.map((c) => c.candidateId), ['cand-1']);

      controller.selectAllRestorable();
      expect(controller.selectedCandidateIds, {'cand-1', 'cand-2'});

      controller.toggleSelection('cand-1');
      expect(controller.isSelected('cand-1'), isFalse);

      controller.clearSelection();
      expect(controller.selectedCandidateIds, isEmpty);
      controller.dispose();
    });

    test('restore outcomes are recorded and restored items are not re-requested',
        () async {
      final host = _FakeHost()
        ..restoreResult = const domain.RestoreReport(
          restoredCount: 1,
          failedCount: 1,
          skippedCount: 0,
          items: [
            domain.RestoreItemResult(
              candidateId: 'cand-1',
              status: domain.RestorationStatus.restored,
              failureReason: domain.FailureReason.none,
              destinationUri: 'content://media/external/images/media/1',
            ),
            domain.RestoreItemResult(
              candidateId: 'cand-2',
              status: domain.RestorationStatus.failed,
              failureReason: domain.FailureReason.ioError,
            ),
          ],
        );
      final controller = ScanController(host: host);
      await controller.startScan();
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [
          domainCandidate(candidateId: 'cand-1'),
          domainCandidate(candidateId: 'cand-2'),
        ]),
      );
      controller.onScanTerminated(
        const domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 2,
          sources: [],
          failureReason: domain.FailureReason.none,
        ),
      );

      await controller.restoreCandidateIds(['cand-1', 'cand-2']);

      expect(host.restoreCalls, 1);
      expect(host.lastRestoreIds, ['cand-1', 'cand-2']);
      expect(
        controller.restoreResultFor('cand-1')?.status,
        domain.RestorationStatus.restored,
      );
      expect(
        controller.restoreResultFor('cand-2')?.status,
        domain.RestorationStatus.failed,
      );
      // A verified-restored item must never be requested again.
      await controller.restoreCandidateIds(['cand-1']);
      expect(host.restoreCalls, 1);
      controller.dispose();
    });

    test('restore review is read-only and retry requires explicit authorization', () async {
      const review = domain.UnresolvedRestore(
        transactionId: 'txn-1',
        requestedFileName: 'photo.jpg',
        state: 'creating_destination',
        updatedAtEpochMs: 1000,
        mayHaveOutput: true,
        selectedFolderLabel: 'Pictures',
        retryAvailable: true,
      );
      final host = _FakeHost()
        ..unresolvedRestoreResults = const [review]
        ..retryAuthorizationResult = true;
      final controller = ScanController(host: host);

      await controller.loadUnresolvedRestoreReviews();
      expect(controller.restoreReviewsLoaded, isTrue);
      expect(controller.unresolvedRestores, [review]);
      expect(host.restoreCalls, 0);

      final authorized = await controller.authorizeRestoreRetryAfterReview('txn-1');
      expect(authorized, isTrue);
      expect(host.authorizedRetryTransactionIds, ['txn-1']);
      expect(host.restoreCalls, 0, reason: 'authorization must not start a retry');
      controller.dispose();
    });

    test('diagnostics reconciliation flows Phase 2 counters into terminal', () async {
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
          recordsInspected: 57,
          verifiedDeletedCandidates: 3,
          rejectedOrdinaryPhotos: 50,
          identicalContentExtraCopies: 1,
          invalidOrInaccessibleCount: 2,
          publishedCandidates: 3,
          restorationVerifiedCount: 0,
          restorationFailedCount: 0,
        );
      final controller = ScanController(host: host);
      await controller.startScan();

      await controller.reconcileDiagnostics();

      expect(controller.phase, ScanPhase.terminated);
      expect(controller.terminal?.recordsInspected, 57);
      expect(controller.terminal?.verifiedDeletedCandidates, 3);
      expect(controller.terminal?.publishedCandidates, 3);
      expect(controller.lastDiagnostics?.rejectedOrdinaryPhotos, 50);
      controller.dispose();
    });
  });

  group('Phase 3A multi-file scanning', () {
    test('startScan forwards the requested scope to the host', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);

      expect(await controller.startScan(), isTrue);
      expect(host.lastScanRequest?.scope, domain.ScanScope.all);

      controller.dispose();
    });

    test('category scope is passed through unchanged', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);

      expect(
        await controller.startScan(scope: domain.ScanScope.video),
        isTrue,
      );
      expect(host.lastScanRequest?.scope, domain.ScanScope.video);

      controller.dispose();
    });

    test('identical-content groups keep distinct items restorable', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      final a = domainCandidate(candidateId: 'dup-1', sha256: 'd' * 64);
      final b = domainCandidate(candidateId: 'dup-2', sha256: 'd' * 64);
      final c = domainCandidate(candidateId: 'solo-1', sha256: 'e' * 64);
      controller.onCandidateBatch(
        domain.CandidateBatchEvent('session-1', [a, b, c]),
      );

      // All three distinct items are listed; grouping is presentation only.
      expect(controller.candidates, hasLength(3));
      final groups = controller.identicalContentGroups;
      expect(groups, hasLength(1));
      expect(
        groups.values.single.map((m) => m.candidateId),
        ['dup-1', 'dup-2'],
      );
      expect(controller.restorableCandidates, hasLength(3));

      controller.dispose();
    });

    test('consecutive scans with different scopes stay independent', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);

      expect(await controller.startScan(scope: domain.ScanScope.photo), isTrue);
      controller.onScanTerminated(
        domain.ScanTerminatedEvent(
          'session-1',
          state: domain.ScanTerminalState.completed,
          totalCandidates: 0,
          sources: const [],
          failureReason: domain.FailureReason.none,
        ),
      );
      expect(await controller.startScan(scope: domain.ScanScope.all), isTrue);
      expect(host.lastScanRequest?.scope, domain.ScanScope.all);
      expect(host.startCalls, 2);

      controller.dispose();
    });

    test('category filter narrows visible candidates with honest counts',
        () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onCandidateBatch(domain.CandidateBatchEvent('session-1', [
        domainCandidate(candidateId: 'photo-1'),
        domainCandidate(
          candidateId: 'video-1',
          category: domain.FileCategory.video,
          fileFormat: domain.FileFormat.mp4,
        ),
        domainCandidate(
          candidateId: 'audio-1',
          category: domain.FileCategory.audio,
          fileFormat: domain.FileFormat.mp3,
        ),
      ]));

      expect(controller.candidateCountFor(domain.FileCategory.photo), 1);
      expect(controller.candidateCountFor(domain.FileCategory.video), 1);
      expect(controller.candidateCountFor(domain.FileCategory.audio), 1);
      expect(controller.candidateCountFor(domain.FileCategory.document), 0);

      controller.setCategoryFilter(domain.FileCategory.video);
      expect(controller.visibleCandidates.map((c) => c.candidateId),
          ['video-1']);

      controller.setCategoryFilter(null);
      expect(controller.visibleCandidates, hasLength(3));

      controller.dispose();
    });

    test('select all visible respects the category filter', () async {
      final controller = ScanController(host: _FakeHost());
      await controller.startScan();
      controller.onCandidateBatch(domain.CandidateBatchEvent('session-1', [
        domainCandidate(candidateId: 'photo-1'),
        domainCandidate(
          candidateId: 'audio-1',
          category: domain.FileCategory.audio,
          fileFormat: domain.FileFormat.mp3,
        ),
        domainCandidate(
          candidateId: 'audio-2',
          category: domain.FileCategory.audio,
          fileFormat: domain.FileFormat.flac,
        ),
      ]));

      controller.setCategoryFilter(domain.FileCategory.audio);
      controller.selectAllVisibleRestorable();
      expect(controller.selectedCandidateIds, {'audio-1', 'audio-2'});

      controller.dispose();
    });

    test('audio playback starts only on success and clears on finish',
        () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();

      expect(await controller.playAudioFor('audio-1'), isTrue);
      expect(host.lastPlaySessionId, 'session-1');
      expect(host.lastPlayCandidateId, 'audio-1');
      expect(controller.isPlayingCandidate('audio-1'), isTrue);

      controller.onAudioPlaybackFinished('completed');
      expect(controller.isAudioPlaying, isFalse);

      controller.dispose();
    });

    test('failed audio playback never reports playing', () async {
      final host = _FakeHost()..playAudioResult = false;
      final controller = ScanController(host: host);
      await controller.startScan();

      expect(await controller.playAudioFor('audio-1'), isFalse);
      expect(controller.isAudioPlaying, isFalse);

      controller.dispose();
    });

    test('explicit stop clears playback and delegates to host', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);
      await controller.startScan();
      await controller.playAudioFor('audio-1');

      controller.stopAudioPlayback();
      expect(controller.isAudioPlaying, isFalse);
      expect(host.stopAudioCalls, greaterThan(0));

      controller.dispose();
    });

    test('category access request delegates scopes to host', () async {
      final host = _FakeHost();
      final controller = ScanController(host: host);

      await controller.requestAccessForScopes(const [
        domain.ScanScope.video,
        domain.ScanScope.audio,
      ]);
      expect(host.lastMediaAccessScopes, [
        domain.ScanScope.video,
        domain.ScanScope.audio,
      ]);

      controller.dispose();
    });
  });
}
