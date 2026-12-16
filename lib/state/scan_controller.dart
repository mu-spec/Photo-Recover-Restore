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
//
// Startup races are handled at two levels (service + here): events arriving
// before the session id is known are buffered and replayed in order. On top
// of that, diagnostics reconciliation runs immediately after a session is
// established and then periodically while scanning, so even a completely
// lost terminal event is recovered authoritatively instead of leaving the
// UI in a perpetual Running/Cancelling state.
import 'dart:async';

import 'package:flutter/foundation.dart';

import '../assistant/recovery_guidance_context.dart';
import '../bridge/recovery_service.dart';
import '../domain/recovery_models.dart';

enum ScanPhase {
  idle,
  starting,
  running,
  cancelling,
  terminated,
}

/// Presentation-only ordering over genuine retained candidates.
enum CandidateSort { discovery, name, size, date, category }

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
  bool _capabilitiesFresh = false;
  bool get capabilitiesFresh => _capabilitiesFresh;
  CapabilitySnapshot? get capabilities => _capabilitiesFresh ? _capabilities : null;

  List<VolumeInfo> get volumes =>
      capabilities?.volumes ?? const <VolumeInfo>[];

  List<SourceCapability> get sources =>
      capabilities?.sources ?? const <SourceCapability>[];

  PhotoAccessState? get photoAccess => capabilities?.photoAccess;

  /// Independent video access state (Phase 4A); null until freshly loaded.
  MediaAccessState? get videoAccess => capabilities?.videoAccess;

  /// Independent audio access state (Phase 4A); null until freshly loaded.
  MediaAccessState? get audioAccess => capabilities?.audioAccess;

  bool get anySourceAvailable =>
      sources.any((s) => s.status == CapabilityStatus.available);

  List<SafGrant> _safGrants = const <SafGrant>[];
  bool _safGrantsFresh = false;
  bool get safGrantsFresh => _safGrantsFresh;
  List<SafGrant> get safGrants =>
      _safGrantsFresh ? _safGrants : const <SafGrant>[];

  bool _capabilitiesLoading = false;
  bool get capabilitiesLoading => _capabilitiesLoading;
  bool _capabilityRefreshFailed = false;
  bool get hasCapabilityError => _capabilityRefreshFailed;
  int _capabilityRefreshGeneration = 0;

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

  /// True while [startScan] awaits the native session id. Sink events that
  /// arrive in this window are buffered and replayed in arrival order once
  /// the id is assigned.
  bool _awaitingSessionId = false;

  final List<RecoveryEvent> _startupEvents = <RecoveryEvent>[];

  static const int _maxStartupEvents = 256;

  /// Periodic diagnostics reconciliation while a scan is active.
  Timer? _reconcileTimer;

  /// Shared in-flight reconciliation. Manual refreshes await the same
  /// authoritative read instead of returning while an automatic tick is busy.
  Future<void>? _reconcileFuture;
  String? _reconcileFutureSessionId;

  /// A new scan invalidates any terminal sweep from an older session before
  /// that sweep can replace the newly-cleared candidate list.
  int _candidateGeneration = 0;
  final Map<String, Future<void>> _terminalStoreReconciliations =
      <String, Future<void>>{};

  /// Next authoritative-store offset polled while live (notifications can
  /// be dropped); terminal reconciliation performs a complete sweep.
  int _storeReconcileOffset = 0;

  bool _disposed = false;

  static const Duration reconcileInterval = Duration(seconds: 1);

  /// Native error codes meaning the session no longer exists natively
  /// (expired/unknown), as opposed to a genuinely running scan.
  static const Set<String> _unknownSessionCodes = <String>{
    'session_not_found',
    'unknown_session',
    'session_expired',
  };

  final List<RecoveryCandidate> _candidates = <RecoveryCandidate>[];
  GuidanceCandidateSummary? _guidanceCandidateSummaryCache;

  GuidanceCandidateSummary get guidanceCandidateSummary =>
      _guidanceCandidateSummaryCache ??=
          GuidanceCandidateSummary.fromCandidates(_candidates);

  void _adjustGuidanceCandidateSummary({
    RecoveryCandidate? previous,
    RecoveryCandidate? next,
  }) {
    final cached = _guidanceCandidateSummaryCache;
    if (cached == null) return;
    _guidanceCandidateSummaryCache = cached.replace(previous: previous, next: next);
  }

  RecoveryGuidanceContext get recoveryGuidanceContext {
    final capabilities = this.capabilities;
    final sessionId = _sessionId ?? _lastSessionId;
    final restoreIsCurrent = !_restoreInFlight &&
        sessionId != null &&
        sessionId == _restoreReportSessionId &&
        _guidanceRestoreSummary != null;
    return RecoveryGuidanceContext(
      sdkInt: capabilities?.sdkInt,
      capabilitiesKnown: capabilities != null,
      capabilitiesLoading: _capabilitiesLoading,
      hasCapabilityError: _capabilityRefreshFailed,
      photoAccess: capabilities?.photoAccess,
      videoAccess: capabilities?.videoAccess,
      audioAccess: capabilities?.audioAccess,
      categoryAccess: capabilities?.categoryAccess ?? const <CategoryAccess>[],
      sourceCapabilities: capabilities?.sources ?? const <SourceCapability>[],
      volumes: capabilities?.volumes ?? const <VolumeInfo>[],
      safAccess: capabilities?.safAccess,
      safGrantCount: safGrants.length,
      removableAccess: capabilities?.removableAccess,
      mediaStoreTrashSupported: capabilities?.mediaStoreTrashSupported,
      currentScope: _lastScanScope,
      sessionId: sessionId,
      scanInProgress: isScanning,
      restoreInProgress: _restoreInFlight,
      scanTerminalState: _terminal?.state,
      scanFailureReason: _terminal?.failureReason,
      scanDetailCode: _terminal?.detailCode,
      sourceOutcomes: List<SourceOutcome>.unmodifiable(_outcomesBySource.values),
      candidates: guidanceCandidateSummary,
      repeatedPhysicalDiscoveriesSuppressed:
          _terminal?.repeatedPhysicalDiscoveriesSuppressed ?? 0,
      restorableCandidateCount: restorableCandidates.length,
      restore: restoreIsCurrent
          ? _guidanceRestoreSummary!
          : GuidanceRestoreSummary.empty,
      hasRestoreReport: restoreIsCurrent,
      canContinueIncomplete: canContinueIncomplete,
    );
  }

  List<RecoveryCandidate>? _candidateSnapshotCache;
  List<RecoveryCandidate> get candidates => _candidateSnapshotCache ??=
      List<RecoveryCandidate>.unmodifiable(_candidates);

  /// Results filters are presentation-only and never change the authoritative
  /// candidate store or stable candidate identity. Selection is deliberately
  /// retained when these values change.
  FileCategory? _categoryFilter;
  FileCategory? get categoryFilter => _categoryFilter;

  SourceDomain? _sourceFilter;
  SourceDomain? get sourceFilter => _sourceFilter;

  String _candidateQuery = '';
  String get candidateQuery => _candidateQuery;

  CandidateSort _candidateSort = CandidateSort.discovery;
  CandidateSort get candidateSort => _candidateSort;

  List<RecoveryCandidate>? _visibleCandidatesCache;
  List<SourceDomain>? _availableDomainsCache;
  Map<FileCategory, int>? _categoryCountsCache;
  Map<SourceDomain, int>? _domainCountsCache;
  List<RecoveryCandidate>? _restorableCandidatesCache;
  Set<String>? _restorableCandidateIdsCache;
  List<RecoveryCandidate>? _selectedRestorableCache;
  void _invalidateSelectionViews() => _selectedRestorableCache = null;
  void _invalidateVisibleCandidates() {
    _candidateSnapshotCache = null;
    _visibleCandidatesCache = null;
    _availableDomainsCache = null;
    _categoryCountsCache = null;
    _domainCountsCache = null;
    _restorableCandidatesCache = null;
    _restorableCandidateIdsCache = null;
    _selectedRestorableCache = null;
  }

  void _ensureCandidateCounts() {
    if (_categoryCountsCache != null && _domainCountsCache != null) return;
    final categories = <FileCategory, int>{};
    final domains = <SourceDomain, int>{};
    for (final candidate in _candidates) {
      categories.update(candidate.category, (count) => count + 1, ifAbsent: () => 1);
      domains.update(candidate.domain, (count) => count + 1, ifAbsent: () => 1);
    }
    _categoryCountsCache = Map<FileCategory, int>.unmodifiable(categories);
    _domainCountsCache = Map<SourceDomain, int>.unmodifiable(domains);
  }

  List<SourceDomain> get availableSourceDomains {
    final cached = _availableDomainsCache;
    if (cached != null) return cached;
    _ensureCandidateCounts();
    final domains = _domainCountsCache!.keys.toList()
      ..sort((a, b) => a.index.compareTo(b.index));
    return _availableDomainsCache = List<SourceDomain>.unmodifiable(domains);
  }

  void setCategoryFilter(FileCategory? filter) {
    if (_disposed || _categoryFilter == filter) return;
    _categoryFilter = filter;
    _invalidateVisibleCandidates();
    notifyListeners();
  }

  void setSourceFilter(SourceDomain? filter) {
    if (_disposed || _sourceFilter == filter) return;
    _sourceFilter = filter;
    _invalidateVisibleCandidates();
    notifyListeners();
  }

  void setCandidateQuery(String query) {
    if (_disposed || _candidateQuery == query) return;
    _candidateQuery = query;
    _invalidateVisibleCandidates();
    notifyListeners();
  }

  void setCandidateSort(CandidateSort sort) {
    if (_disposed || _candidateSort == sort) return;
    _candidateSort = sort;
    _invalidateVisibleCandidates();
    notifyListeners();
  }

  /// Filter and sort over the entire authoritative candidate collection, not
  /// the currently built sliver page. The immutable view is cached until a
  /// candidate or filter changes, avoiding a fresh full-list copy on each
  /// progress-only rebuild.
  List<RecoveryCandidate> get visibleCandidates {
    final cached = _visibleCandidatesCache;
    if (cached != null) return cached;
    final category = _categoryFilter;
    final source = _sourceFilter;
    final query = _candidateQuery.trim().toLowerCase();
    final matches = <RecoveryCandidate>[];
    for (final candidate in _candidates) {
      if (category != null && candidate.category != category) continue;
      if (source != null && candidate.domain != source) continue;
      if (query.isNotEmpty) {
        final searchable = <String>[
          candidate.displayName ?? candidate.candidateId,
          candidate.fileFormat.name,
          candidate.mimeType ?? '',
        ].join(' ').toLowerCase();
        if (!searchable.contains(query)) continue;
      }
      matches.add(candidate);
    }
    if (_candidateSort != CandidateSort.discovery) {
      matches.sort(_compareCandidateOrder);
    }
    return _visibleCandidatesCache = List<RecoveryCandidate>.unmodifiable(matches);
  }

  /// Distinct retained candidates in one category; it is never a group count.
  int candidateCountFor(FileCategory category) {
    _ensureCandidateCounts();
    return _categoryCountsCache![category] ?? 0;
  }

  int candidateCountForDomain(SourceDomain domain) {
    _ensureCandidateCounts();
    return _domainCountsCache![domain] ?? 0;
  }

  int _compareCandidateOrder(RecoveryCandidate a, RecoveryCandidate b) {
    final comparison = switch (_candidateSort) {
      CandidateSort.discovery => 0,
      CandidateSort.name => (a.displayName ?? a.candidateId)
          .toLowerCase().compareTo((b.displayName ?? b.candidateId).toLowerCase()),
      CandidateSort.size => _compareKnownFirstDescending(a.sizeBytes, b.sizeBytes),
      CandidateSort.date => _compareKnownFirstDescending(
          a.capturedAtEpochMs, b.capturedAtEpochMs),
      CandidateSort.category => a.category.name.compareTo(b.category.name),
    };
    if (comparison != 0) return comparison;
    return (_candidateIndex[a.candidateId] ?? 0)
        .compareTo(_candidateIndex[b.candidateId] ?? 0);
  }

  int _compareKnownFirstDescending(int? a, int? b) {
    if (a == null) return b == null ? 0 : 1;
    if (b == null) return -1;
    return b.compareTo(a);
  }

  /// Selects every restorable candidate in the current filtered view.
  void selectAllVisibleRestorable() {
    if (_disposed) return;
    for (final c in visibleCandidates) {
      if (c.restorationEligibility != RestorationEligibility.ineligible &&
          restoreResultFor(c.candidateId)?.status !=
              RestorationStatus.restored) {
        _selectedCandidateIds.add(c.candidateId);
      }
    }
    _invalidateSelectionViews();
    notifyListeners();
  }

  final Set<String> _candidateIds = <String>{};

  /// Position of each retained candidate (Phase 7 upsert index):
  /// evidence updates replace the row in place — batch redeliveries and
  /// stronger-evidence updates never duplicate rows, lose selection
  /// (selection is id-keyed), or reorder the list.
  final Map<String, int> _candidateIndex = <String, int>{};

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

  ScanScope? _lastScanScope;
  ScanScope? get lastScanScope => _lastScanScope;

  /// Continuation is available only for an explicit engine checkpoint; a
  /// partial label or non-zero elapsed time is not enough.
  bool get canContinueIncomplete {
    final terminal = _terminal;
    if (terminal == null || isScanning) return false;
    if (terminal.detailCode == 'walk_budget_reached') return true;
    return terminal.sources.any(
      (outcome) => outcome.detailCode == 'walk_budget_reached',
    );
  }

  Diagnostics? _lastDiagnostics;
  Diagnostics? get lastDiagnostics => _lastDiagnostics;

  RestoreReport? _lastRestoreReport;
  RestoreReport? get lastRestoreReport => _lastRestoreReport;
  List<UnresolvedRestore> _unresolvedRestores = const <UnresolvedRestore>[];
  List<UnresolvedRestore> get unresolvedRestores => _unresolvedRestores;
  bool _restoreReviewsLoading = false;
  bool get restoreReviewsLoading => _restoreReviewsLoading;
  bool _restoreReviewsLoaded = false;
  bool get restoreReviewsLoaded => _restoreReviewsLoaded;
  String? _restoreReviewError;
  String? get restoreReviewError => _restoreReviewError;
  GuidanceRestoreSummary? _guidanceRestoreSummary;
  String? _restoreReportSessionId;

  bool _restoreInFlight = false;
  bool get restoreInFlight => _restoreInFlight;

  // -- Phase 2: selection, previews, restore outcomes ---------------------------

  final Set<String> _selectedCandidateIds = <String>{};
  Set<String> get selectedCandidateIds =>
      Set<String>.unmodifiable(_selectedCandidateIds);

  bool isSelected(String candidateId) =>
      _selectedCandidateIds.contains(candidateId);

  /// Presentation-only identical-content groups (FR-21): distinct items
  /// sharing a SHA-256, grouped for display. Every member remains
  /// individually listed, selected and restorable; totals elsewhere
  /// always count distinct candidates, never groups.
  Map<String, List<RecoveryCandidate>> get identicalContentGroups =>
      groupIdenticalContent(_candidates);

  List<RecoveryCandidate> get selectedCandidates => _candidates
      .where((c) => _selectedCandidateIds.contains(c.candidateId))
      .toList();

  /// Selected candidates that native restoration may still attempt
  /// (eligible and not already verified-restored in this session).
  List<RecoveryCandidate> get selectedRestorable =>
      _selectedRestorableCache ??= List<RecoveryCandidate>.unmodifiable(
        _candidates.where(
          (candidate) =>
              _selectedCandidateIds.contains(candidate.candidateId) &&
              canRestoreCandidate(candidate),
        ),
      );

  /// Candidates eligible for (re)selection-driven restore, cached until the
  /// retained candidate set or its genuine restoration outcomes change.
  List<RecoveryCandidate> get restorableCandidates =>
      _restorableCandidatesCache ??= List<RecoveryCandidate>.unmodifiable(
        _candidates.where(
          (candidate) =>
              candidate.restorationEligibility !=
                  RestorationEligibility.ineligible &&
              restoreResultFor(candidate.candidateId)?.status !=
                  RestorationStatus.restored,
        ),
      );

  Set<String> get restorableCandidateIds =>
      _restorableCandidateIdsCache ??= Set<String>.unmodifiable(
        restorableCandidates.map((candidate) => candidate.candidateId),
      );

  bool canRestoreCandidate(RecoveryCandidate candidate) =>
      candidate.restorationEligibility != RestorationEligibility.ineligible &&
      restoreResultFor(candidate.candidateId)?.status !=
          RestorationStatus.restored;

  void toggleSelection(String candidateId) {
    if (_disposed) return;
    if (!_selectedCandidateIds.remove(candidateId)) {
      _selectedCandidateIds.add(candidateId);
    }
    _invalidateSelectionViews();
    notifyListeners();
  }

  void selectAllRestorable() {
    if (_disposed) return;
    for (final c in restorableCandidates) {
      _selectedCandidateIds.add(c.candidateId);
    }
    _invalidateSelectionViews();
    notifyListeners();
  }

  void clearSelection() {
    if (_disposed || _selectedCandidateIds.isEmpty) return;
    _selectedCandidateIds.clear();
    _invalidateSelectionViews();
    notifyListeners();
  }

  final Map<String, RestoreItemResult> _restoreResultsById =
      <String, RestoreItemResult>{};
  Map<String, RestoreItemResult> get restoreResultsById =>
      Map<String, RestoreItemResult>.unmodifiable(_restoreResultsById);

  RestoreItemResult? restoreResultFor(String candidateId) =>
      _restoreResultsById[candidateId];

  final Map<String, CandidatePreview> _previews = <String, CandidatePreview>{};
  final Map<String, Future<CandidatePreview>> _previewInFlight =
      <String, Future<CandidatePreview>>{};

  Map<String, CandidatePreview> get previews =>
      Map<String, CandidatePreview>.unmodifiable(_previews);

  CandidatePreview? cachedPreview(String candidateId, {int maxWidthPx = 512}) =>
      _previews['$candidateId@$maxWidthPx'];

  /// Loads (or returns the cached/in-flight) genuine preview for a
  /// candidate. Bridge failures resolve to an honest unavailable preview,
  /// never a substitute image. Safe to call from lazy list tiles.
  Future<CandidatePreview> previewFor(
    String candidateId, {
    int maxWidthPx = 512,
  }) {
    final key = '$candidateId@$maxWidthPx';
    final cached = _previews[key];
    if (cached != null) return Future<CandidatePreview>.value(cached);
    final inFlight = _previewInFlight[key];
    if (inFlight != null) return inFlight;
    final sessionId = _sessionId ?? _lastSessionId;
    if (sessionId == null) {
      return Future<CandidatePreview>.value(
        CandidatePreview(
          candidateId: candidateId,
          available: false,
          reasonCode: 'no_session',
        ),
      );
    }
    late final Future<CandidatePreview> future;
    future = _loadPreview(key, sessionId, candidateId, maxWidthPx)
        .whenComplete(() {
      if (identical(_previewInFlight[key], future)) {
        _previewInFlight.remove(key);
      }
    });
    _previewInFlight[key] = future;
    return future;
  }

  Future<CandidatePreview> _loadPreview(
    String key,
    String sessionId,
    String candidateId,
    int maxWidthPx,
  ) async {
    CandidatePreview preview;
    try {
      preview = await _host.getCandidatePreview(
        sessionId,
        candidateId,
        maxWidthPx: maxWidthPx,
      );
    } catch (_) {
      // Honest unavailable state — never a fabricated/substitute image.
      preview = CandidatePreview(
        candidateId: candidateId,
        available: false,
        reasonCode: 'preview_failed',
      );
    }
    if (!_disposed) {
      _previews[key] = preview;
      notifyListeners();
    }
    return preview;
  }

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
    final generation = ++_capabilityRefreshGeneration;
    _capabilitiesLoading = true;
    _capabilityRefreshFailed = false;
    _capabilitiesFresh = false;
    _safGrantsFresh = false;
    _clearError();
    notifyListeners();
    try {
      final capabilities = await _host.getCapabilities().timeout(
        const Duration(seconds: 10),
        onTimeout: () => throw TimeoutException('getCapabilities timed out'),
      );
      if (generation != _capabilityRefreshGeneration || _disposed) return;
      _capabilities = capabilities;
      _capabilitiesFresh = true;
      notifyListeners();

      final grants = await _host.getSafGrants().timeout(
        const Duration(seconds: 8),
        onTimeout: () => throw TimeoutException('getSafGrants timed out'),
      );
      if (generation == _capabilityRefreshGeneration && !_disposed) {
        _safGrants = grants;
        _safGrantsFresh = true;
      }
    } catch (e) {
      if (generation == _capabilityRefreshGeneration && !_disposed) {
        _capabilityRefreshFailed = true;
        _recordError(e);
      }
    } finally {
      if (generation == _capabilityRefreshGeneration && !_disposed) {
        _capabilitiesLoading = false;
        notifyListeners();
      }
    }
  }

  Future<void> requestPhotoAccess() async {
    _clearError();
    Object? requestFailure;
    try {
      await _host.requestPhotoAccess().timeout(
        const Duration(seconds: 130),
        onTimeout: () => throw TimeoutException('requestPhotoAccess timed out'),
      );
    } catch (error) {
      requestFailure = error;
    }
    await refreshCapabilities();
    _restoreActionFailure(requestFailure);
  }

  /// Requests the runtime permissions the given scopes need (Phase 4A):
  /// photo/video/audio planes are asked independently in one in-context
  /// dialog. Capabilities always refresh from the OS afterwards.
  Future<void> requestAccessForScopes(List<ScanScope> scopes) async {
    _clearError();
    Object? requestFailure;
    try {
      await _host.requestMediaAccess(scopes).timeout(
        const Duration(seconds: 130),
        onTimeout: () => throw TimeoutException('requestMediaAccess timed out'),
      );
    } catch (error) {
      requestFailure = error;
    }
    await refreshCapabilities();
    _restoreActionFailure(requestFailure);
  }

  void _restoreActionFailure(Object? error) {
    if (error == null || _disposed) return;
    // Keep a failed post-action status read visible: it is the authoritative
    // reason access remains unverified. The bridge logs the earlier request
    // outcome separately with its operation code and exception type.
    if (_capabilityRefreshFailed) return;
    _recordError(error);
    notifyListeners();
  }

  /// Convenience for a single-category scan entry point.
  Future<void> requestAccessForScope(ScanScope scope) =>
      requestAccessForScopes(<ScanScope>[scope]);

  // -- audio playback (Phase 4A; user-initiated only) ---------------------------

  String? _playingCandidateId;
  String? _audioStartingCandidateId;
  int _audioRequestGeneration = 0;

  /// Candidate currently playing, or null. Playback starts only from an
  /// explicit Play action and stops on sheet close / replacement /
  /// finish events / dispose — never autoplay.
  String? get playingCandidateId => _playingCandidateId;
  bool get isAudioPlaying => _playingCandidateId != null;
  bool isPlayingCandidate(String candidateId) =>
      _playingCandidateId == candidateId;
  bool isStartingAudioCandidate(String candidateId) =>
      _audioStartingCandidateId == candidateId;

  /// Plays one audio candidate's own bytes. Returns true only when the
  /// native player actually started playback.
  Future<bool> playAudioFor(String candidateId) async {
    if (_disposed || _audioStartingCandidateId != null) return false;
    final sessionId = _sessionId ?? _lastSessionId;
    if (sessionId == null) return false;
    final requestGeneration = ++_audioRequestGeneration;
    _clearError();
    _audioStartingCandidateId = candidateId;
    notifyListeners();
    try {
      final started = await _host.playAudio(sessionId, candidateId);
      final currentSessionId = _sessionId ?? _lastSessionId;
      if (_disposed ||
          requestGeneration != _audioRequestGeneration ||
          currentSessionId != sessionId) {
        if (started) {
          try {
            _host.stopAudioPlayback();
          } catch (_) {
            // Best effort: never let stale playback outlive its session.
          }
        }
        return false;
      }
      if (!started) {
        clearAudioPlaying();
        return false;
      }
      _playingCandidateId = candidateId;
      return true;
    } catch (e) {
      if (!_disposed) _recordError(e);
      clearAudioPlaying();
      return false;
    } finally {
      if (!_disposed && requestGeneration == _audioRequestGeneration) {
        _audioStartingCandidateId = null;
        notifyListeners();
      }
    }
  }

  /// Explicit stop (details-sheet close, revoke, replacement).
  void stopAudioPlayback() {
    if (_playingCandidateId == null && _audioStartingCandidateId == null) return;
    _audioRequestGeneration++;
    clearAudioPlaying();
    _audioStartingCandidateId = null;
    try {
      _host.stopAudioPlayback();
    } catch (_) {
      // Native stop is best-effort; local state is already cleared.
    }
    notifyListeners();
  }

  void clearAudioPlaying() {
    _playingCandidateId = null;
    _audioStartingCandidateId = null;
  }

  @override
  void onAudioPlaybackFinished(String reasonCode) {
    if (_disposed || _playingCandidateId == null) return;
    _audioRequestGeneration++;
    _playingCandidateId = null;
    notifyListeners();
  }

  Future<void> requestSafAccess() async {
    _clearError();
    Object? requestFailure;
    try {
      await _host.requestSafTreeAccess().timeout(
        const Duration(seconds: 130),
        onTimeout: () => throw TimeoutException('requestSafTreeAccess timed out'),
      );
    } catch (error) {
      requestFailure = error;
    }
    await refreshCapabilities();
    _restoreActionFailure(requestFailure);
  }

  bool _volumesLoading = false;
  bool get volumesLoading => _volumesLoading;
  int _volumeRefreshGeneration = 0;

  Future<void> refreshVolumes() async {
    final generation = ++_volumeRefreshGeneration;
    _clearError();
    _volumesLoading = true;
    notifyListeners();
    try {
      final fresh = await _host.getStorageVolumes().timeout(
        const Duration(seconds: 10),
        onTimeout: () => throw TimeoutException('getStorageVolumes timed out'),
      );
      if (_disposed || generation != _volumeRefreshGeneration) return;
      final previous = _capabilities;
      if (previous == null || !_capabilitiesFresh) return;
      // Capabilities remain the snapshot of record; volumes refresh replaces
      // the embedded list so the UI never shows a stale mount state after an
      // explicit refresh. Device volume identity is stable across calls.
      _capabilities = CapabilitySnapshot(
        contractVersion: previous.contractVersion,
        sdkInt: previous.sdkInt,
        photoAccess: previous.photoAccess,
        videoAccess: previous.videoAccess,
        audioAccess: previous.audioAccess,
        mediaStoreTrashSupported: previous.mediaStoreTrashSupported,
        allFilesAccessGranted: previous.allFilesAccessGranted,
        sources: previous.sources,
        volumes: fresh,
        categoryAccess: previous.categoryAccess,
        safAccess: previous.safAccess,
        removableAccess: previous.removableAccess,
      );
    } catch (error) {
      if (generation == _volumeRefreshGeneration && !_disposed) {
        _recordError(error);
      }
    } finally {
      if (generation == _volumeRefreshGeneration) {
        _volumesLoading = false;
        if (!_disposed) notifyListeners();
      }
    }
  }

  // -- scan actions --------------------------------------------------------------

  Future<bool> startScan({
    List<String>? sourceIds,
    ScanScope scope = ScanScope.all,
    bool continueIncomplete = false,
  }) async {
    if (_disposed || isScanning) {
      // Client-side duplicate prevention (native side enforces it too).
      // A prior terminal session may still be completing its paged sweep;
      // generation checks keep that read from mutating this new session.
      return false;
    }
    _candidateGeneration++;
    _clearError();
    final previousScope = _lastScanScope;
    final requestedScope = continueIncomplete ? (_lastScanScope ?? scope) : scope;
    _lastScanScope = requestedScope;
    stopAudioPlayback();
    _categoryFilter = null;
    _sourceFilter = null;
    _candidateQuery = '';
    _candidateSort = CandidateSort.discovery;
    _invalidateVisibleCandidates();
    _candidates.clear();
    if (_guidanceCandidateSummaryCache != null) {
      _guidanceCandidateSummaryCache = GuidanceCandidateSummary.empty;
    }
    _candidateIds.clear();
    _candidateIndex.clear();
    _storeReconcileOffset = 0;
    _progressBySource.clear();
    _outcomesBySource.clear();
    if (!continueIncomplete) {
      _selectedCandidateIds.clear();
      _restoreResultsById.clear();
    }
    _previews.clear();
    _previewInFlight.clear();
    _terminal = null;
    _guidanceRestoreSummary = null;
    _restoreReportSessionId = null;
    _startupEvents.clear();
    _phase = ScanPhase.starting;
    _awaitingSessionId = true;
    notifyListeners();
    try {
      final id = await _host.startScan(
        ScanRequest(
          sourceIds: sourceIds,
          scope: requestedScope,
          continueIncomplete: continueIncomplete,
        ),
      );
      _sessionId = id;
      _lastSessionId = id;
      _awaitingSessionId = false;
      _phase = ScanPhase.running;
      // Apply anything that arrived during the startup window, in order.
      // A replayed terminal event finalizes the scan right here.
      _replayStartupEvents(id);
      if (_phase == ScanPhase.running && !_disposed) {
        // Authoritative backstop: check native state immediately, then
        // keep reconciling periodically until termination. This recovers
        // even a terminal event lost at any layer.
        _startReconciliation();
        unawaited(_reconcileTick());
      }
      notifyListeners();
      return true;
    } catch (e) {
      _awaitingSessionId = false;
      _startupEvents.clear();
      _recordError(e);
      _phase = ScanPhase.idle;
      _lastScanScope = previousScope;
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
      // The terminal event (or the next reconciliation tick) finalizes
      // the phase; reconciliation is also running periodically, so the
      // Cancelling state is always bounded by authoritative native state.
      unawaited(_reconcileTick());
    } catch (e) {
      _recordError(e);
      // If cancellation itself failed, reconciliation against diagnostics
      // is the authority on whether the native session ended.
      notifyListeners();
    }
  }

  /// Reconciles controller state against authoritative native diagnostics.
  /// Used when an event may have been missed (engine process death, stream
  /// drop) and by the diagnostics screen's refresh action. Automatic
  /// reconciliation (immediate + periodic) uses the same path internally.
  Future<void> reconcileDiagnostics() async {
    if (_disposed) return;
    final id = _sessionId ?? _lastSessionId;
    if (id == null) return;
    _clearError();
    await _runReconciliation(id);
  }

  Future<void> _reconcileTick() async {
    if (_disposed) return;
    final id = _sessionId;
    if (id == null) return;
    await _runReconciliation(id);
  }

  Future<void> _runReconciliation(String sessionId) async {
    // A tap on Refresh while the automatic startup/timer read is already in
    // flight must wait for that read to settle. If it belongs to an older
    // session, let it finish and then reconcile the requested session.
    while (!_disposed) {
      final pending = _reconcileFuture;
      if (pending != null) {
        final pendingSessionId = _reconcileFutureSessionId;
        await pending;
        if (pendingSessionId == sessionId) return;
        continue;
      }
      _reconcileFutureSessionId = sessionId;
      final task = _reconcileSession(sessionId);
      _reconcileFuture = task;
      try {
        await task;
      } finally {
        if (identical(_reconcileFuture, task)) {
          _reconcileFuture = null;
          _reconcileFutureSessionId = null;
        }
      }
      return;
    }
  }

  Future<void> _reconcileSession(String id) async {
    try {
      final diag = await _host.getDiagnostics(id);
      if (_disposed || !_isCurrentSession(id)) return;
      _lastDiagnostics = diag;
      for (final outcome in diag.sources) {
        _outcomesBySource[outcome.sourceId] = outcome;
      }
      await _reconcileCandidateStore(
        id,
        fullSweep: diag.state != ScanTerminalState.running,
      );
      if (_disposed || !_isCurrentSession(id)) return;
      if (diag.state != ScanTerminalState.running) {
        _finalizeFromDiagnostics(diag);
      }
      notifyListeners();
    } on RecoveryBridgeException catch (e) {
      if (_disposed) return;
      if (_isUnknownSessionError(e) && _isCurrentSession(id)) {
        // Native side no longer knows this session (expired after engine
        // restart/teardown): that is an authoritative FAILED end, never a
        // perpetually running scan. It is surfaced honestly as such.
        _finalizeUnknownSession(id);
        notifyListeners();
      } else if (!_isUnknownSessionError(e) || _isCurrentSession(id)) {
        _recordError(e);
        notifyListeners();
      }
      // Unknown-session errors for an already-terminated last session are
      // expected on manual refresh after native expiry: stay silent.
    } catch (e) {
      if (_disposed) return;
      _recordError(e);
      notifyListeners();
    }
  }

  bool _isUnknownSessionError(RecoveryBridgeException e) =>
      _unknownSessionCodes.contains(e.code);

  void _startReconciliation() {
    _reconcileTimer ??= Timer.periodic(
      reconcileInterval,
      (_) => unawaited(_reconcileTick()),
    );
  }

  void _stopReconciliation() {
    _reconcileTimer?.cancel();
    _reconcileTimer = null;
  }

  void _finalizeFromDiagnostics(Diagnostics diag) {
    _terminal = ScanTerminatedEvent(
      diag.sessionId,
      state: diag.state,
      totalCandidates: diag.totalCandidates,
      sources: diag.sources,
      failureReason: diag.failureReason,
      detailCode: diag.detailCode,
      recordsInspected: diag.recordsInspected,
      verifiedDeletedCandidates: diag.verifiedDeletedCandidates,
      rejectedOrdinaryPhotos: diag.rejectedOrdinaryPhotos,
      identicalContentExtraCopies: diag.identicalContentExtraCopies,
      invalidOrInaccessibleCount: diag.invalidOrInaccessibleCount,
      publishedCandidates: diag.publishedCandidates,
      restorationVerifiedCount: diag.restorationVerifiedCount,
      restorationFailedCount: diag.restorationFailedCount,
      survivingCopiesValidated: diag.survivingCopiesValidated,
      thumbnailArtifactsValidated: diag.thumbnailArtifactsValidated,
      hiddenArtifactsValidated: diag.hiddenArtifactsValidated,
      identityDuplicatesSuppressed: diag.identityDuplicatesSuppressed,
      activeMediaExcluded: diag.activeMediaExcluded,
      filteredIrrelevantCount: diag.filteredIrrelevantCount,
      locationsInaccessible: diag.locationsInaccessible,
      directoriesInspected: diag.directoriesInspected,
      containersDiscovered: diag.containersDiscovered,
      containersInspected: diag.containersInspected,
      bytesScanned: diag.bytesScanned,
      signatureMatches: diag.signatureMatches,
      structurallyValidSegments: diag.structurallyValidSegments,
      invalidSegments: diag.invalidSegments,
      truncatedSegments: diag.truncatedSegments,
      embeddedImagesValidated: diag.embeddedImagesValidated,
      embeddedThumbnailsValidated: diag.embeddedThumbnailsValidated,
      activeComparisonBudgetExhausted: diag.activeComparisonBudgetExhausted,
      budgetLimitEvents: diag.budgetLimitEvents,
      categoryCounts: diag.categoryCounts,
    );
    _lastSessionId = diag.sessionId;
    _sessionId = null;
    _phase = ScanPhase.terminated;
    _stopReconciliation();
  }

  void _finalizeUnknownSession(String sessionId) {
    _terminal = ScanTerminatedEvent(
      sessionId,
      state: ScanTerminalState.failed,
      totalCandidates: _candidates.length,
      sources: _outcomesBySource.values.toList(),
      failureReason: FailureReason.unknown,
      detailCode: 'session_unknown',
    );
    _lastSessionId = sessionId;
    _sessionId = null;
    _phase = ScanPhase.terminated;
    _stopReconciliation();
  }

  Future<void> _reconcileCandidateStore(
    String id, {
    required bool fullSweep,
    int? expectedGeneration,
  }) async {
    var offset = fullSweep ? 0 : _storeReconcileOffset;
    final accumulated = <RecoveryCandidate>[];
    var pages = 0;
    var total = 0;
    while (true) {
      final page = await _host.getCandidatesPage(
        sessionId: id,
        offset: offset,
        limit: 200,
      );
      final stillOwned = _isCurrentSession(id) ||
          (fullSweep && _sessionId == null && _lastSessionId == id);
      final generationIsCurrent =
          expectedGeneration == null || expectedGeneration == _candidateGeneration;
      if (_disposed || !stillOwned || !generationIsCurrent) return;
      total = page.totalMatching;
      if (fullSweep) {
        accumulated.addAll(page.candidates);
      } else {
        _mergeAuthoritativeCandidates(page.candidates);
      }
      offset += page.candidates.length;
      pages++;
      if (!page.hasMore || (!fullSweep && pages >= 4)) break;
    }
    if (fullSweep) {
      // The native CandidateStore is authoritative at termination, including
      // updates lost with a dropped batch event. Preserve selection IDs.
      _candidates
        ..clear()
        ..addAll(accumulated);
      if (_guidanceCandidateSummaryCache != null) {
        _guidanceCandidateSummaryCache =
            GuidanceCandidateSummary.fromCandidates(accumulated);
      }
      _invalidateVisibleCandidates();
      _candidateIds
        ..clear()
        ..addAll(accumulated.map((candidate) => candidate.candidateId));
      _candidateIndex
        ..clear()
        ..addEntries(List.generate(
          accumulated.length,
          (index) => MapEntry(accumulated[index].candidateId, index),
        ));
      _invalidateVisibleCandidates();
    } else {
      _storeReconcileOffset = offset > total ? 0 : offset;
    }
  }

  bool _mergeAuthoritativeCandidates(List<RecoveryCandidate> incoming) {
    var changed = false;
    for (final candidate in incoming) {
      final existingIndex = _candidateIndex[candidate.candidateId];
      if (existingIndex != null) {
        final previous = _candidates[existingIndex];
        if (previous != candidate) {
          _candidates[existingIndex] = candidate;
          _adjustGuidanceCandidateSummary(previous: previous, next: candidate);
          changed = true;
        }
      } else if (_candidateIds.add(candidate.candidateId)) {
        _candidateIndex[candidate.candidateId] = _candidates.length;
        _candidates.add(candidate);
        _adjustGuidanceCandidateSummary(next: candidate);
        changed = true;
      }
    }
    if (changed) _invalidateVisibleCandidates();
    return changed;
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
      final changed = _mergeAuthoritativeCandidates(page.candidates);
      if (changed) notifyListeners();
    } catch (e) {
      _recordError(e);
      notifyListeners();
    }
  }

  /// Restores the given candidates through the native system-trash
  /// consent flow and records verified per-item outcomes. Items already
  /// verified-restored in this session are never re-requested.
  Future<void> restoreCandidateIds(List<String> candidateIds) async {
    if (_restoreInFlight || isScanning || _disposed) return;
    final seen = <String>{};
    final ids = <String>[];
    for (final id in candidateIds) {
      if (!seen.add(id)) continue;
      if (restoreResultFor(id)?.status == RestorationStatus.restored) {
        continue;
      }
      ids.add(id);
    }
    if (ids.isEmpty) return;
    final sessionId = _sessionId ?? _lastSessionId;
    if (sessionId == null) return;
    _clearError();
    _restoreInFlight = true;
    notifyListeners();
    try {
      final report = await _host.restoreCandidates(sessionId, ids);
      _lastRestoreReport = report;
      _guidanceRestoreSummary = GuidanceRestoreSummary.fromReport(report);
      _restoreReportSessionId = sessionId;
      for (final item in report.items) {
        _restoreResultsById[item.candidateId] = item;
      }
      // Restored items leave the selection; failed/skipped stay for review.
      _selectedCandidateIds.removeWhere(
        (id) =>
            _restoreResultsById[id]?.status == RestorationStatus.restored,
      );
      _invalidateVisibleCandidates();
    } catch (e) {
      _recordError(e);
    } finally {
      _restoreInFlight = false;
      if (!_disposed) notifyListeners();
    }
  }

  /// Loads durable possible-output records for customer review. This is a
  /// read-only operation; no destination is searched, modified, or removed.
  Future<void> loadUnresolvedRestoreReviews() async {
    if (_restoreReviewsLoading || _disposed) return;
    _restoreReviewsLoading = true;
    _restoreReviewError = null;
    notifyListeners();
    try {
      _unresolvedRestores = await _host.getUnresolvedRestores();
      _restoreReviewsLoaded = true;
    } catch (e) {
      _restoreReviewError = 'Could not load interrupted restore records. Try again.';
    } finally {
      _restoreReviewsLoading = false;
      if (!_disposed) notifyListeners();
    }
  }

  /// Explicitly releases one transaction's retry gate after the user has
  /// reviewed the possible-output warning. Never retries restoration itself.
  Future<bool> authorizeRestoreRetryAfterReview(String transactionId) async {
    if (_disposed) return false;
    try {
      final authorized = await _host.authorizeRestoreRetryAfterReview(transactionId);
      if (authorized) await loadUnresolvedRestoreReviews();
      return authorized;
    } catch (_) {
      _restoreReviewError = 'Could not save the review decision. No retry was started.';
      if (!_disposed) notifyListeners();
      return false;
    }
  }

  /// Opens a restored file in the user's viewer app (Phase 8 §26).
  /// Honest false when no viewer/activity can handle the locator.
  Future<bool> openRestoredFile(String locator) =>
      _host.openExternalFile(locator);

  /// Shares a validated restored file with a user-chosen app (§6).
  Future<bool> shareRestoredFile(String locator) =>
      _host.shareRestoredFile(locator);

  /// Cancels the in-flight restoration (§7). Finalized successes are
  /// preserved; committed system operations keep actual outcomes.
  void cancelRestore() => _host.cancelRestoration();

  /// Restores currently listed eligible (not already restored) candidates.
  Future<void> restoreListedCandidates() => restoreCandidateIds(
        _candidates
            .where(
              (c) =>
                  c.restorationEligibility !=
                      RestorationEligibility.ineligible &&
                  restoreResultFor(c.candidateId)?.status !=
                      RestorationStatus.restored,
            )
            .map((c) => c.candidateId)
            .toList(),
      );

  // -- RecoveryEventSink ----------------------------------------------------------

  void _bufferStartupEvent(RecoveryEvent event) {
    if (_startupEvents.length >= _maxStartupEvents) {
      final evictIndex =
          _startupEvents.indexWhere((e) => e is! ScanTerminatedEvent);
      if (evictIndex < 0) return;
      _startupEvents.removeAt(evictIndex);
    }
    _startupEvents.add(event);
  }

  void _replayStartupEvents(String sessionId) {
    if (_startupEvents.isEmpty) return;
    final buffered = List<RecoveryEvent>.from(_startupEvents);
    _startupEvents.clear();
    for (final event in buffered) {
      if (event.sessionId != sessionId) continue;
      switch (event) {
        case ScanProgressEvent e:
          onProgress(e);
        case CandidateBatchEvent e:
          onCandidateBatch(e);
        case SourceFinishedEvent e:
          onSourceFinished(e);
        case ScanTerminatedEvent e:
          onScanTerminated(e);
      }
    }
  }

  @override
  void onProgress(ScanProgressEvent event) {
    if (_disposed) return;
    if (_awaitingSessionId) {
      _bufferStartupEvent(event);
      return;
    }
    if (!_isCurrentSession(event.sessionId)) return;
    _progressBySource[event.sourceId] = SourceProgress(
      itemsScanned: event.itemsScanned,
      candidatesFound: event.candidatesFound,
    );
    notifyListeners();
  }

  @override
  void onCandidateBatch(CandidateBatchEvent event) {
    if (_disposed) return;
    if (_awaitingSessionId) {
      _bufferStartupEvent(event);
      return;
    }
    if (!_isCurrentSession(event.sessionId)) return;
    var changed = false;
    for (final candidate in event.candidates) {
      final existingIndex = _candidateIndex[candidate.candidateId];
      if (existingIndex != null) {
        // Phase 7: same retained identity re-delivered (transport
        // replay or a stronger-evidence update from the native
        // reconciler). Replace in place: no duplicate row, selection
        // and order preserved.
        final previous = _candidates[existingIndex];
        if (previous != candidate) {
          _candidates[existingIndex] = candidate;
          _adjustGuidanceCandidateSummary(previous: previous, next: candidate);
          changed = true;
        }
      } else if (_candidateIds.add(candidate.candidateId)) {
        _candidateIndex[candidate.candidateId] = _candidates.length;
        _candidates.add(candidate);
        _adjustGuidanceCandidateSummary(next: candidate);
        changed = true;
      }
    }
    if (changed) {
      _invalidateVisibleCandidates();
      notifyListeners();
    }
  }

  @override
  void onSourceFinished(SourceFinishedEvent event) {
    if (_disposed) return;
    if (_awaitingSessionId) {
      _bufferStartupEvent(event);
      return;
    }
    if (!_isCurrentSession(event.sessionId)) return;
    _outcomesBySource[event.outcome.sourceId] = event.outcome;
    notifyListeners();
  }

  Future<void> _reconcileTerminalCandidates(String sessionId) {
    final existing = _terminalStoreReconciliations[sessionId];
    if (existing != null) return existing;
    final generation = _candidateGeneration;
    late final Future<void> reconciliation;
    reconciliation = _runTerminalCandidateReconciliation(
      sessionId,
      generation,
    ).whenComplete(() {
      if (identical(_terminalStoreReconciliations[sessionId], reconciliation)) {
        _terminalStoreReconciliations.remove(sessionId);
      }
    });
    _terminalStoreReconciliations[sessionId] = reconciliation;
    return reconciliation;
  }

  Future<void> _runTerminalCandidateReconciliation(
    String sessionId,
    int generation,
  ) async {
    Object? lastError;
    for (var attempt = 0; attempt < 3; attempt++) {
      try {
        await _reconcileCandidateStore(
          sessionId,
          fullSweep: true,
          expectedGeneration: generation,
        );
        if (_disposed ||
            generation != _candidateGeneration ||
            _lastSessionId != sessionId ||
            _sessionId != null) {
          return;
        }
        notifyListeners();
        return;
      } catch (e) {
        if (_disposed || generation != _candidateGeneration) return;
        lastError = e;
        if (attempt < 2) {
          await Future<void>.delayed(const Duration(milliseconds: 250));
        }
      }
    }
    if (!_disposed &&
        generation == _candidateGeneration &&
        _lastSessionId == sessionId &&
        lastError != null) {
      _recordError(lastError);
      notifyListeners();
    }
  }

  @override
  void onScanTerminated(ScanTerminatedEvent event) {
    if (_disposed) return;
    if (_awaitingSessionId) {
      _bufferStartupEvent(event);
      return;
    }
    if (!_isCurrentSession(event.sessionId)) return;
    _terminal = event;
    for (final outcome in event.sources) {
      _outcomesBySource[outcome.sourceId] = outcome;
    }
    _lastSessionId = event.sessionId;
    _sessionId = null;
    _phase = ScanPhase.terminated;
    _stopReconciliation();
    notifyListeners();
    // Terminal batch notifications can also be dropped. Pull the entire
    // authoritative paged store after every terminal event.
    unawaited(_reconcileTerminalCandidates(event.sessionId));
  }

  @override
  void dispose() {
    _disposed = true;
    _playingCandidateId = null;
    try {
      _host.stopAudioPlayback();
    } catch (_) {
      // Best-effort: the native player also stops with the engine.
    }
    _stopReconciliation();
    _previews.clear();
    _previewInFlight.clear();
    _selectedCandidateIds.clear();
    _startupEvents.clear();
    final h = _host;
    if (h is RecoveryService && h.sink == this) {
      h.sink = null;
    }
    super.dispose();
  }
}
