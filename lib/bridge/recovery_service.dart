// RecoveryService — the single Dart entry point to the native recovery engine.
//
// Wraps the generated Pigeon host API, owns the generated event callback
// registration, performs DTO -> domain conversion, and enforces client-side
// lifecycle guards (one active scan, session correlation, stale-event
// rejection). It contains no scan logic of its own: the Kotlin engine is the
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
}

/// Typed event surface emitted by the native coordinator.
/// Dart-side delivery only; native semantics live in Kotlin.
abstract interface class RecoveryEventSink {
  void onProgress(ScanProgressEvent event);
  void onCandidateBatch(CandidateBatchEvent event);
  void onSourceFinished(SourceFinishedEvent event);
  void onScanTerminated(ScanTerminatedEvent event);
}

/// Default [RecoveryHost] backed by the generated Pigeon API.
class RecoveryService implements RecoveryHost {
  RecoveryService({
    bridge.RecoveryHostApi? hostApi,
    RecoveryEventSink? sink,
    this.expectedContractVersion = recoveryContractVersion,
  })  : _hostApi = hostApi ?? bridge.RecoveryHostApi(),
        _sink = sink {
    _registerCallbacks();
  }

  final bridge.RecoveryHostApi _hostApi;

  /// Sink may be installed after construction (e.g. by the controller);
  /// events arriving with no sink installed are dropped by design — the
  /// store remains authoritative and can be re-read via paging/diagnostics.
  RecoveryEventSink? _sink;
  RecoveryEventSink? get sink => _sink;
  set sink(RecoveryEventSink? value) => _sink = value;

  /// Expected schema version. Capability calls verify the native side
  /// reports the same version; mismatch fails loudly instead of silently
  /// misinterpreting DTOs.
  final int expectedContractVersion;

  /// Session currently considered active by the client guard.
  String? _activeSessionId;
  String? get activeSessionId => _activeSessionId;

  void _registerCallbacks() {
    bridge.RecoveryEventApi.setUp(
      _RecoveryEventCallbackAdapter(
        onProgress: (dto) => _dispatchProgress(ScanProgressEvent.fromDto(dto)),
        onBatch: (dto) => _dispatchBatch(CandidateBatchEvent.fromDto(dto)),
        onFinished: (dto) =>
            _dispatchFinished(SourceFinishedEvent.fromDto(dto)),
        onTerminated: (dto) =>
            _dispatchTerminated(ScanTerminatedEvent.fromDto(dto)),
      ),
    );
  }

  // -- event dispatch with session guards ------------------------------------
  //
  // The native side already filters its outbound events to the active
  // session; these client guards are defence-in-depth so stale or foreign
  // events can never mutate UI state if the native side misbehaves.

  bool _isCurrent(String sessionId) =>
      _activeSessionId != null && _activeSessionId == sessionId;

  void _dispatchProgress(ScanProgressEvent event) {
    if (!_isCurrent(event.sessionId)) return;
    _sink?.onProgress(event);
  }

  void _dispatchBatch(CandidateBatchEvent event) {
    if (!_isCurrent(event.sessionId)) return;
    _sink?.onCandidateBatch(event);
  }

  void _dispatchFinished(SourceFinishedEvent event) {
    if (!_isCurrent(event.sessionId)) return;
    _sink?.onSourceFinished(event);
  }

  void _dispatchTerminated(ScanTerminatedEvent event) {
    if (!_isCurrent(event.sessionId)) return;
    _activeSessionId = null;
    _sink?.onScanTerminated(event);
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
          if (_activeSessionId != null) {
            throw const RecoveryBridgeException(
              'scan_already_active',
              'A scan session is already active on the client.',
            );
          }
          final sessionId = await _hostApi.startScan(request.toDto());
          // Only correlate events to this session from now on.
          _activeSessionId = sessionId;
          return sessionId;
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
}

/// Domain -> generated-DTO enum mapping (the DTO layer maps back via
/// `toDomain()` in recovery_models.dart).
extension SourceDomainBridgeX on SourceDomain {
  bridge.SourceDomain toBridge() => switch (this) {
        SourceDomain.galleryCamera => bridge.SourceDomain.galleryCamera,
        SourceDomain.downloadsSaved => bridge.SourceDomain.downloadsSaved,
        SourceDomain.screenshots => bridge.SourceDomain.screenshots,
        SourceDomain.messagingShared => bridge.SourceDomain.messagingShared,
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
  });

  final void Function(bridge.ScanProgressDto) onProgress;
  final void Function(bridge.CandidateBatchDto) onBatch;
  final void Function(bridge.SourceOutcomeDto) onFinished;
  final void Function(bridge.ScanTerminatedDto) onTerminated;

  @override
  void onScanProgress(bridge.ScanProgressDto dto) => onProgress(dto);

  @override
  void onCandidateBatch(bridge.CandidateBatchDto dto) => onBatch(dto);

  @override
  void onSourceFinished(bridge.SourceOutcomeDto dto) => onFinished(dto);

  @override
  void onScanTerminated(bridge.ScanTerminatedDto dto) => onTerminated(dto);
}
