// ScanController — app-side scan lifecycle state machine for Phase 1.
//
// Owns capability state (separate from scan execution state), the active
// session correlation, progressive candidate accumulation, per-source
// accounting, and terminal reconciliation. It contains no scanning logic:
// all discovery/validation/restoration happens in the Kotlin engine. This
// controller is the single state object the verification UI (and later
// production UI) binds to.
//
// Lifecycle is deliberately strict:
//  * at most one active session at a time (duplicate starts are rejected
//    client-side AND natively),
//  * a session ends exactly once (terminal event OR diagnostics
//    reconciliation proving a terminal native state),
//  * stale events for other sessions are ignored,
//  * bridge failures surface as typed error state, never silent success.
import 'package:flutter/foundation.dart';

import '../bridge/recovery_service.dart';
import '../domain/recovery_models.dart';

enum ScanPhase {
  idle,
  starting,
  running,
  cancelling,
  terminated,
}

class SourceProgress {
  const SourceProgress({
    required this.itemsScanned,
    required this.candidatesFound,
  });

  final int itemsScanned;
  final int candidatesFound;
}

class ScanController extends ChangeNotifier implements RecoveryEventSink {
  ScanController({RecoveryHost? host}) : _ownService = host == null {
    _host = host ?? RecoveryService();
    final h = _host;
    if (h is RecoveryService) {
      h.sink = this;
    }
  }

  final bool _ownService;
  late final RecoveryHost _host;

  /// Exposed for owner-verification diagnostics and tests.
  RecoveryHost get host => _host;
  bool get ownsService => _ownService;

  // -- capability state (independent of scan execution) -----------------------

  CapabilitySnapshot? _capabilities;
  CapabilitySnapshot? get capabilities => _capabilities;

  List<VolumeInfo> get volumes =>
      _capabilities?.volumes ?? const <VolumeInfo>[];

  List<SourceCapability> get sources =>
      _capabilities?.sources ?? const <SourceCapability>[];

  PhotoAccessState? get photoAccess => _capabilities?.photoAccess;

  bool get anySourceAvailable =>
      sources.any((s) => s.status == CapabilityStatus.available);

  List<SafGrant> _safGrants = const <SafGrant>[];
  List<SafGrant> get safGrants => _safGrants;

  bool _capabilitiesLoading = false;
  bool get capabilitiesLoading => _capabilitiesLoading;

  // -- scan state --------------------------------------------------------------

  ScanPhase _phase = ScanPhase.idle;
  ScanPhase get phase => _phase;

  bool get isScanning =>
      _phase == ScanPhase.starting ||
      _phase == ScanPhase.running ||
      _phase == ScanPhase.cancelling;

  String? _sessionId;
  String? get sessionId => _sessionId;

  String? _lastSessionId;
  String? get lastSessionId => _lastSessionId;

  final List<RecoveryCandidate> _candidates = <RecoveryCandidate>[];
  List<RecoveryCandidate> get candidates =>
      List<RecoveryCandidate>.unmodifiable(_candidates);

  final Set<String> _candidateIds = <String>{};

  final Map<String, SourceProgress> _progressBySource =
      <String, SourceProgress>{};
  Map<String, SourceProgress> get progressBySource =>
      Map<String, SourceProgress>.unmodifiable(_progressBySource);

  final Map<String, SourceOutcome> _outcomesBySource =
      <String, SourceOutcome>{};
  Map<String, SourceOutcome> get outcomesBySource =>
      Map<String, SourceOutcome>.unmodifiable(_outcomesBySource);

  ScanTerminatedEvent? _terminal;
  ScanTerminatedEvent? get terminal => _terminal;

  Diagnostics? _lastDiagnostics;
  Diagnostics? get lastDiagnostics => _lastDiagnostics;

  RestoreReport? _lastRestoreReport;
  RestoreReport? get lastRestoreReport => _lastRestoreReport;

  bool _restoreInFlight = false;
  bool get restoreInFlight => _restoreInFlight;

  /// Last bridge error (code + message), null when healthy.
  String? _errorCode;
  String? get errorCode => _errorCode;
  String? get errorMessage => _errorMessage;
  String? _errorMessage;

  bool get hasError => _errorCode != null;

  void _clearError() {
    _errorCode = null;
    _errorMessage = null;
  }

  void _recordError(Object error) {
    if (error is RecoveryBridgeException) {
      _errorCode = error.code;
      _errorMessage = error.message;
    } else {
      _errorCode = 'unknown';
      _errorMessage = error.toString();
    }
  }

  bool _isCurrentSession(String id) =>
      _sessionId != null && _sessionId == id;

  // -- capability actions -------------------------------------------------------

  Future<void> refreshCapabilities() async {
    _capabilitiesLoading = true;
    _clearError();
    notifyListeners();
    try {
      _capabilities = await _host.getCapabilities();
      _safGrants = await _host.getSafGrants();
    } catch (e) {
      _recordError(e);
    } finally {
      _capabilitiesLoading = false;
      notifyListeners();
    }
  }

  Future<void> requestPhotoAccess() async {
    _clearError();
    try {
      await _host.requestPhotoAccess();
    } catch (e) {
      _recordError(e);
    }
    await refreshCapabilities();
  }

  Future<void> requestSafAccess() async {
    _clearError();
    try {
      await _host.requestSafTreeAccess();
    } catch (e) {
      _recordError(e);
    }
    await refreshCapabilities();
  }

  Future<void> refreshVolumes() async {
    _clearError();
    try {
      final fresh = await _host.getStorageVolumes();
      if (_capabilities == null) {
        notifyListeners();
        return;
      }
      // Capabilities remain the snapshot of record; volumes refresh replaces
      // the embedded list so the UI never shows a stale mount state after an
      // explicit refresh. Device volume identity is stable across calls.
      _capabilities = CapabilitySnapshot(
        contractVersion: _capabilities!.contractVersion,
        sdkInt: _capabilities!.sdkInt,
        photoAccess: _capabilities!.photoAccess,
        mediaStoreTrashSupported: _capabilities!.mediaStoreTrashSupported,
        allFilesAccessGranted: _capabilities!.allFilesAccessGranted,
        sources: _capabilities!.sources,
        volumes: fresh,
      );
    } catch (e) {
      _recordError(e);
    }
    notifyListeners();
  }

  // -- scan actions --------------------------------------------------------------

  Future<bool> startScan({List<String>? sourceIds}) async {
    if (isScanning) {
      // Client-side duplicate prevention (native side enforces it too).
      return false;
    }
    _clearError();
    _candidates.clear();
    _candidateIds.clear();
    _progressBySource.clear();
    _outcomesBySource.clear();
    _terminal = null;
    _phase = ScanPhase.starting;
    notifyListeners();
    try {
      final id = await _host.startScan(
        ScanRequest(sourceIds: sourceIds),
      );
      _sessionId = id;
      _lastSessionId = id;
      _phase = ScanPhase.running;
      notifyListeners();
      return true;
    } catch (e) {
      _recordError(e);
      _phase = ScanPhase.idle;
      notifyListeners();
      return false;
    }
  }

  Future<void> cancelScan() async {
    final id = _sessionId;
    if (id == null || !isScanning) return;
    _phase = ScanPhase.cancelling;
    notifyListeners();
    try {
      await _host.cancelScan(id);
      // The terminal event (or reconcileDiagnostics) finalizes the phase.
    } catch (e) {
      _recordError(e);
      // If cancellation itself failed, reconciliation against diagnostics
      // is the authority on whether the native session ended.
      notifyListeners();
    }
  }

  /// Reconciles controller state against authoritative native diagnostics.
  /// Used when an event may have been missed (engine process death, stream
  /// drop) and by the owner-verification screen's refresh action.
  Future<void> reconcileDiagnostics() async {
    final id = _sessionId ?? _lastSessionId;
    if (id == null) return;
    _clearError();
    try {
      final diag = await _host.getDiagnostics(id);
      _lastDiagnostics = diag;
      for (final outcome in diag.sources) {
        _outcomesBySource[outcome.sourceId] = outcome;
      }
      if (diag.state != ScanTerminalState.running && _isCurrentSession(id)) {
        _finalizeFromDiagnostics(diag);
      }
      notifyListeners();
    } catch (e) {
      _recordError(e);
      notifyListeners();
    }
  }

  void _finalizeFromDiagnostics(Diagnostics diag) {
    _terminal = ScanTerminatedEvent(
      diag.sessionId,
      state: diag.state,
      totalCandidates: diag.totalCandidates,
      sources: diag.sources,
      failureReason: diag.failureReason,
      detailCode: diag.detailCode,
    );
    _lastSessionId = diag.sessionId;
    _sessionId = null;
    _phase = ScanPhase.terminated;
  }

  /// Loads one deterministic page of candidates for the active/last session
  /// and merges it into the accumulated list (deduplicated by candidate id).
  Future<void> loadCandidatePage({
    required int offset,
    required int limit,
  }) async {
    final id = _sessionId ?? _lastSessionId;
    if (id == null) return;
    try {
      final page = await _host.getCandidatesPage(
        sessionId: id,
        offset: offset,
        limit: limit,
      );
      var changed = false;
      for (final candidate in page.candidates) {
        if (_candidateIds.add(candidate.candidateId)) {
          _candidates.add(candidate);
          changed = true;
        }
      }
      if (changed) notifyListeners();
    } catch (e) {
      _recordError(e);
      notifyListeners();
    }
  }

  /// Exercises the restoration contract for currently listed eligible
  /// candidates. In Phase 1 the native side has no restoration engines, so
  /// an honest per-item RESTORATION_UNAVAILABLE report is expected; later
  /// phases fill in real implementations behind the same contract.
  Future<void> restoreListedCandidates() async {
    if (_restoreInFlight || isScanning) return;
    final ids = _candidates
        .where(
          (c) => c.restorationEligibility != RestorationEligibility.ineligible,
        )
        .map((c) => c.candidateId)
        .toList();
    if (ids.isEmpty) return;
    final sessionId = _sessionId ?? _lastSessionId;
    if (sessionId == null) return;
    _clearError();
    _restoreInFlight = true;
    notifyListeners();
    try {
      _lastRestoreReport = await _host.restoreCandidates(sessionId, ids);
    } catch (e) {
      _recordError(e);
    } finally {
      _restoreInFlight = false;
      notifyListeners();
    }
  }

  // -- RecoveryEventSink ----------------------------------------------------------

  @override
  void onProgress(ScanProgressEvent event) {
    if (!_isCurrentSession(event.sessionId)) return;
    _progressBySource[event.sourceId] = SourceProgress(
      itemsScanned: event.itemsScanned,
      candidatesFound: event.candidatesFound,
    );
    notifyListeners();
  }

  @override
  void onCandidateBatch(CandidateBatchEvent event) {
    if (!_isCurrentSession(event.sessionId)) return;
    var changed = false;
    for (final candidate in event.candidates) {
      if (_candidateIds.add(candidate.candidateId)) {
        _candidates.add(candidate);
        changed = true;
      }
    }
    if (changed) notifyListeners();
  }

  @override
  void onSourceFinished(SourceFinishedEvent event) {
    if (!_isCurrentSession(event.sessionId)) return;
    _outcomesBySource[event.outcome.sourceId] = event.outcome;
    notifyListeners();
  }

  @override
  void onScanTerminated(ScanTerminatedEvent event) {
    if (!_isCurrentSession(event.sessionId)) return;
    _terminal = event;
    for (final outcome in event.sources) {
      _outcomesBySource[outcome.sourceId] = outcome;
    }
    _lastSessionId = event.sessionId;
    _sessionId = null;
    _phase = ScanPhase.terminated;
    notifyListeners();
  }

  @override
  void dispose() {
    final h = _host;
    if (h is RecoveryService && h.sink == this) {
      h.sink = null;
    }
    super.dispose();
  }
}
