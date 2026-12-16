// RecoveryService — the single Dart entry point to the native recovery engine.
//
// Wraps the generated Pigeon host API, owns the generated event callback
// registration, performs DTO -> domain conversion, and enforces client-side
// lifecycle guards (one active scan, session correlation, stale-event
// rejection). Native events that arrive while a startScan call is still in
// flight (session id not yet known to Dart) are buffered and replayed in
// arrival order once the session is established, so a fast-terminal scan
// can never be lost to the startup race. It contains no scan logic of its own: the Kotlin engine is the
// sole authority for scanning. This service is the seam the Phase 1 UI
// controller and later phases/tests depend on instead of the generated DTOs.
import 'package:flutter/services.dart' show PlatformException;

import '../bridge/recovery_api.g.dart' as bridge;
import '../domain/recovery_models.dart';

/// Raised for bridge-level failures (native errors, contract mismatch,
/// malformed replies). [code] mirrors the native FlutterError code when one
/// exists, otherwise a stable Dart-side code.
class RecoveryBridgeException implements Exception {
  const RecoveryBridgeException(this.code, this.message, [this.cause]);

  final String code;
  final String message;
  final Object? cause;

  @override
  String toString() => 'RecoveryBridgeException($code): $message';
}

/// Functional boundary over the native host API. Production code uses
/// [RecoveryService]; tests substitute a fake implementing this interface.
abstract interface class RecoveryHost {
  Future<CapabilitySnapshot> getCapabilities();
  Future<PermissionResult> requestPhotoAccess();
  /// Category-scoped permission request (Phase 4A): photo/video/audio
  /// planes are requested independently in one in-context dialog.
  Future<PermissionResult> requestMediaAccess(List<ScanScope> scopes);
  /// Genuine user-initiated playback of one audio candidate. True only
  /// when playback actually started; finish events arrive via
  /// [RecoveryEventSink.onAudioPlaybackFinished].
  Future<bool> playAudio(String sessionId, String candidateId);
  /// Phase 8 (§26): opens a restored file locator in the user's viewer
  /// app. True only when a viewer genuinely launched.
  Future<bool> openExternalFile(String locator);
  /// Share a validated restored file (§6, same authorization).
  Future<bool> shareRestoredFile(String locator);
  /// Cancel the in-flight restoration, if any (§7).
  void cancelRestoration();
  /// Stops any in-flight candidate playback.
  void stopAudioPlayback();
  Future<SafRequestOutcome> requestSafTreeAccess();
  Future<List<SafGrant>> getSafGrants();
  Future<List<VolumeInfo>> getStorageVolumes();
  Future<String> startScan(ScanRequest request);
  Future<void> cancelScan(String sessionId);
  Future<Diagnostics> getDiagnostics(String sessionId);
  Future<CandidatePage> getCandidatesPage({
    required String sessionId,
    required int offset,
    required int limit,
    SourceDomain? domainFilter,
  });
  Future<RestoreReport> restoreCandidates(
    String sessionId,
    List<String> candidateIds,
  );
  Future<List<UnresolvedRestore>> getUnresolvedRestores();
  Future<bool> authorizeRestoreRetryAfterReview(String transactionId);

  /// Genuine bounded preview for one candidate (app-private cache JPEG
  /// path), or an honest unavailable result. Never a substitute image.
  Future<CandidatePreview> getCandidatePreview(
    String sessionId,
    String candidateId, {
    int maxWidthPx = 512,
  });
}

/// Typed event surface emitted by the native coordinator.
/// Dart-side delivery only; native semantics live in Kotlin.
abstract interface class RecoveryEventSink {
  void onProgress(ScanProgressEvent event);
  void onCandidateBatch(CandidateBatchEvent event);
  void onSourceFinished(SourceFinishedEvent event);
  void onScanTerminated(ScanTerminatedEvent event);

  /// Audio playback finished (completed / stopped / unavailable / error).
  void onAudioPlaybackFinished(String reasonCode);
}

/// Default [RecoveryHost] backed by the generated Pigeon API.
class RecoveryService implements RecoveryHost {
  RecoveryService({
    bridge.RecoveryHostApi? hostApi,
    this.sink,
    this.expectedContractVersion = recoveryContractVersion,
  }) : _hostApi = hostApi ?? bridge.RecoveryHostApi() {
    _registerCallbacks();
  }

  final bridge.RecoveryHostApi _hostApi;

  /// Event sink. May be installed after construction (e.g. by the
  /// controller); events arriving while it is null are dropped by design —
  /// the native candidate store remains authoritative and can be re-read
  /// via paging/diagnostics.
  RecoveryEventSink? sink;

  /// Expected schema version. Capability calls verify the native side
  /// reports the same version; mismatch fails loudly instead of silently
  /// misinterpreting DTOs.
  final int expectedContractVersion;

  /// Session currently considered active by the client guard.
  String? _activeSessionId;
  String? get activeSessionId => _activeSessionId;

  /// True between the native startScan call and its reply. Events arriving
  /// in this window cannot yet be correlated to a session id, so they are
  /// buffered (bounded) and replayed once the id is known.
  bool _startInFlight = false;

  final List<RecoveryEvent> _earlyEvents = <RecoveryEvent>[];

  /// Upper bound for the startup buffer. Terminal events are retained
  /// preferentially when the buffer fills.
  static const int _maxEarlyEvents = 256;

  void _registerCallbacks() {
    bridge.RecoveryEventApi.setUp(
      _RecoveryEventCallbackAdapter(
        onProgress: (dto) => _dispatchProgress(ScanProgressEvent.fromDto(dto)),
        onBatch: (dto) => _dispatchBatch(CandidateBatchEvent.fromDto(dto)),
        onFinished: (dto) =>
            _dispatchFinished(SourceFinishedEvent.fromDto(dto)),
        onTerminated: (dto) =>
            _dispatchTerminated(ScanTerminatedEvent.fromDto(dto)),
        onAudioFinished: _dispatchAudioFinished,
      ),
    );
  }

  // -- event dispatch with session guards ------------------------------------
  //
  // The native side already filters its outbound events to the active
  // session; these client guards are defence-in-depth so stale or foreign
  // events can never mutate UI state if the native side misbehaves.
  //
  // Startup race: a scan can terminate natively before the Dart startScan
  // future resolves with the session id. While a start is in flight,
  // unmatched events are buffered and replayed in arrival order as soon as
  // the session id is established; events for other sessions are discarded
  // at replay. Once a terminal event has been delivered, the active-session
  // guard is released and any later events for that session are stale.

  bool _isCurrent(String sessionId) =>
      _activeSessionId != null && _activeSessionId == sessionId;

  void _bufferEarlyEvent(RecoveryEvent event) {
    if (_earlyEvents.length >= _maxEarlyEvents) {
      // Prefer retaining terminal events: evict the oldest non-terminal.
      final evictIndex =
          _earlyEvents.indexWhere((e) => e is! ScanTerminatedEvent);
      if (evictIndex < 0) return;
      _earlyEvents.removeAt(evictIndex);
    }
    _earlyEvents.add(event);
  }

  void _replayEarlyEvents(String sessionId) {
    if (_earlyEvents.isEmpty) return;
    final buffered = List<RecoveryEvent>.from(_earlyEvents);
    _earlyEvents.clear();
    for (final event in buffered) {
      if (event.sessionId != sessionId) continue;
      switch (event) {
        case ScanProgressEvent e:
          _dispatchProgress(e);
        case CandidateBatchEvent e:
          _dispatchBatch(e);
        case SourceFinishedEvent e:
          _dispatchFinished(e);
        case ScanTerminatedEvent e:
          _dispatchTerminated(e);
      }
    }
  }

  void _dispatchProgress(ScanProgressEvent event) {
    if (_isCurrent(event.sessionId)) {
      sink?.onProgress(event);
    } else if (_startInFlight) {
      _bufferEarlyEvent(event);
    }
  }

  void _dispatchBatch(CandidateBatchEvent event) {
    if (_isCurrent(event.sessionId)) {
      sink?.onCandidateBatch(event);
    } else if (_startInFlight) {
      _bufferEarlyEvent(event);
    }
  }

  void _dispatchFinished(SourceFinishedEvent event) {
    if (_isCurrent(event.sessionId)) {
      sink?.onSourceFinished(event);
    } else if (_startInFlight) {
      _bufferEarlyEvent(event);
    }
  }

  void _dispatchTerminated(ScanTerminatedEvent event) {
    if (_isCurrent(event.sessionId)) {
      _activeSessionId = null;
      sink?.onScanTerminated(event);
    } else if (_startInFlight) {
      _bufferEarlyEvent(event);
    }
  }

  void _dispatchAudioFinished(String reasonCode) {
    // Single native player: no session correlation needed. The sink
    // (controller) clears its playing state on any finish reason.
    sink?.onAudioPlaybackFinished(reasonCode);
  }

  // -- error translation ------------------------------------------------------

  RecoveryBridgeException _translate(Object error, String operation) {
    if (error is RecoveryBridgeException) return error;
    if (error is PlatformException) {
      return RecoveryBridgeException(
        error.code,
        '$operation failed natively: ${error.message ?? error.code}',
        error,
      );
    }
    return RecoveryBridgeException(
      'bridge_unavailable',
      '$operation failed: $error',
      error,
    );
  }

  Future<T> _guard<T>(String operation, Future<T> Function() body) async {
    try {
      return await body();
    } on RecoveryBridgeException {
      rethrow;
    } catch (e) {
      throw _translate(e, operation);
    }
  }

  void _verifyContract(int actual, String operation) {
    if (actual != expectedContractVersion) {
      throw RecoveryBridgeException(
        'contract_mismatch',
        '$operation: expected contract v$expectedContractVersion, '
            'native reported v$actual',
      );
    }
  }

  // -- RecoveryHost implementation -------------------------------------------

  @override
  Future<CapabilitySnapshot> getCapabilities() => _guard(
        'getCapabilities',
        () async {
          final dto = await _hostApi.getCapabilities();
          _verifyContract(dto.contractVersion, 'getCapabilities');
          return CapabilitySnapshot.fromDto(dto);
        },
      );

  @override
  Future<PermissionResult> requestPhotoAccess() => _guard(
        'requestPhotoAccess',
        () async => PermissionResult.fromDto(
          await _hostApi.requestPhotoAccess(),
        ),
      );

  @override
  Future<PermissionResult> requestMediaAccess(List<ScanScope> scopes) =>
      _guard(
        'requestMediaAccess',
        () async => PermissionResult.fromDto(
          await _hostApi.requestMediaAccess(
            scopes.map((s) => s.toBridge()).toList(),
          ),
        ),
      );

  @override
  Future<bool> playAudio(String sessionId, String candidateId) => _guard(
        'playAudio',
        () => _hostApi.playAudio(sessionId, candidateId),
      );

  @override
  Future<bool> openExternalFile(String locator) => _guard(
        'openExternalFile',
        () => _hostApi.openExternalFile(locator),
      );

  @override
  Future<bool> shareRestoredFile(String locator) => _guard(
        'shareRestoredFile',
        () => _hostApi.shareRestoredFile(locator),
      );

  @override
  void cancelRestoration() {
    try {
      _hostApi.cancelRestoration();
    } catch (e) {
      throw _translate(e, 'cancelRestoration');
    }
  }

  @override
  void stopAudioPlayback() {
    try {
      _hostApi.stopAudioPlayback();
    } catch (e) {
      throw _translate(e, 'stopAudioPlayback');
    }
  }

  @override
  Future<SafRequestOutcome> requestSafTreeAccess() => _guard(
        'requestSafTreeAccess',
        () async =>
            SafRequestOutcome.fromDto(await _hostApi.requestSafTreeAccess()),
      );

  @override
  Future<List<SafGrant>> getSafGrants() => _guard(
        'getSafGrants',
        () async => (await _hostApi.getSafGrants())
            .map(SafGrant.fromDto)
            .toList(),
      );

  @override
  Future<List<VolumeInfo>> getStorageVolumes() => _guard(
        'getStorageVolumes',
        () async => (await _hostApi.getStorageVolumes())
            .map(VolumeInfo.fromDto)
            .toList(),
      );

  @override
  Future<String> startScan(ScanRequest request) => _guard(
        'startScan',
        () async {
          if (_activeSessionId != null || _startInFlight) {
            throw const RecoveryBridgeException(
              'scan_already_active',
              'A scan session is already active on the client.',
            );
          }
          _startInFlight = true;
          try {
            final sessionId = await _hostApi.startScan(request.toDto());
            // Correlate events to this session, then replay anything that
            // arrived during the startup window (in arrival order). A
            // replayed terminal event releases the guard again immediately.
            _activeSessionId = sessionId;
            _startInFlight = false;
            _replayEarlyEvents(sessionId);
            return sessionId;
          } catch (e) {
            _startInFlight = false;
            _earlyEvents.clear();
            rethrow;
          }
        },
      );

  @override
  Future<void> cancelScan(String sessionId) => _guard(
        'cancelScan',
        () async {
          await _hostApi.cancelScan(sessionId);
          // The terminal event clears _activeSessionId; if the native side
          // never emits it (e.g. engine died), the guard is released by the
          // diagnostics reconciliation path in the controller.
        },
      );

  @override
  Future<Diagnostics> getDiagnostics(String sessionId) => _guard(
        'getDiagnostics',
        () async {
          final dto = await _hostApi.getDiagnostics(sessionId);
          _verifyContract(dto.contractVersion, 'getDiagnostics');
          return Diagnostics.fromDto(dto);
        },
      );

  @override
  Future<CandidatePage> getCandidatesPage({
    required String sessionId,
    required int offset,
    required int limit,
    SourceDomain? domainFilter,
  }) =>
      _guard(
        'getCandidatesPage',
        () async => CandidatePage.fromDto(
          await _hostApi.getCandidatesPage(
            sessionId,
            domainFilter?.toBridge(),
            offset,
            limit,
          ),
        ),
      );

  @override
  Future<RestoreReport> restoreCandidates(
    String sessionId,
    List<String> candidateIds,
  ) =>
      _guard(
        'restoreCandidates',
        () async => RestoreReport.fromDto(
          await _hostApi.restoreCandidates(
            bridge.RestoreRequestDto(
              sessionId: sessionId,
              candidateIds: candidateIds,
            ),
          ),
        ),
      );

  @override
  Future<List<UnresolvedRestore>> getUnresolvedRestores() =>
      _guard(
        'getUnresolvedRestores',
        () async => (await _hostApi.getUnresolvedRestores())
            .map(UnresolvedRestore.fromDto)
            .toList(growable: false),
      );

  @override
  Future<bool> authorizeRestoreRetryAfterReview(String transactionId) =>
      _guard(
        'authorizeRestoreRetryAfterReview',
        () => _hostApi.authorizeRestoreRetryAfterReview(transactionId),
      );

  @override
  Future<CandidatePreview> getCandidatePreview(
    String sessionId,
    String candidateId, {
    int maxWidthPx = 512,
  }) =>
      _guard(
        'getCandidatePreview',
        () async => CandidatePreview.fromDto(
          await _hostApi.getCandidatePreview(
            sessionId,
            candidateId,
            maxWidthPx,
          ),
        ),
      );
}

/// Domain -> generated-DTO enum mapping (the DTO layer maps back via
/// `toDomain()` in recovery_models.dart).
extension SourceDomainBridgeX on SourceDomain {
  bridge.SourceDomain toBridge() => switch (this) {
        SourceDomain.galleryCamera => bridge.SourceDomain.galleryCamera,
        SourceDomain.downloadsSaved => bridge.SourceDomain.downloadsSaved,
        SourceDomain.screenshots => bridge.SourceDomain.screenshots,
        SourceDomain.messagingShared => bridge.SourceDomain.messagingShared,
        SourceDomain.backupShared => bridge.SourceDomain.backupShared,
        SourceDomain.cacheThumbnails => bridge.SourceDomain.cacheThumbnails,
        SourceDomain.sdCardOtherStorage =>
          bridge.SourceDomain.sdCardOtherStorage,
        SourceDomain.unknownSource => bridge.SourceDomain.unknownSource,
      };
}


/// Adapter from the generated FlutterApi callbacks to typed dispatch.
class _RecoveryEventCallbackAdapter implements bridge.RecoveryEventApi {
  _RecoveryEventCallbackAdapter({
    required this.onProgress,
    required this.onBatch,
    required this.onFinished,
    required this.onTerminated,
    required this.onAudioFinished,
  });

  final void Function(bridge.ScanProgressDto) onProgress;
  final void Function(bridge.CandidateBatchDto) onBatch;
  final void Function(bridge.SourceOutcomeDto) onFinished;
  final void Function(bridge.ScanTerminatedDto) onTerminated;
  final void Function(String) onAudioFinished;

  @override
  void onScanProgress(bridge.ScanProgressDto dto) => onProgress(dto);

  @override
  void onCandidateBatch(bridge.CandidateBatchDto dto) => onBatch(dto);

  @override
  void onSourceFinished(bridge.SourceOutcomeDto dto) => onFinished(dto);

  @override
  void onScanTerminated(bridge.ScanTerminatedDto dto) => onTerminated(dto);

  @override
  void onAudioPlaybackFinished(String reasonCode) =>
      onAudioFinished(reasonCode);
}
