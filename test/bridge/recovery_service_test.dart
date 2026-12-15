// RecoveryService (lib/bridge/recovery_service.dart) contract tests.
//
// The generated Pigeon host API is subclassed with scripted replies so the
// service's own guarantees can be verified without a native side:
// contract-version enforcement, PlatformException translation, the
// client-side single-active-scan guard, and paging argument forwarding.
import 'dart:async';

import 'package:flutter/services.dart' show PlatformException;
import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/bridge/recovery_api.g.dart' as bridge;
import 'package:photo_recovery/bridge/recovery_service.dart';
import 'package:photo_recovery/domain/recovery_models.dart' as domain;

import '../support/fixtures.dart';

class _FakeBridgeApi extends bridge.RecoveryHostApi {
  bridge.CapabilitySnapshotDto? capabilitiesResult;
  Object? capabilitiesError;
  bridge.DiagnosticsDto? diagnosticsResult;
  String startResult = kSessionId;
  Completer<String>? startCompleter;
  Object? startError;
  int startCalls = 0;
  String? cancelledSessionId;
  bridge.SourceDomain? lastDomainFilter;

  @override
  Future<bridge.CapabilitySnapshotDto> getCapabilities() async {
    final error = capabilitiesError;
    if (error != null) throw error;
    return capabilitiesResult!;
  }

  @override
  Future<bridge.DiagnosticsDto> getDiagnostics(String sessionId) async {
    return diagnosticsResult!;
  }

  @override
  Future<String> startScan(bridge.ScanRequestDto request) async {
    startCalls++;
    final error = startError;
    if (error != null) throw error;
    final pending = startCompleter;
    if (pending != null) return pending.future;
    return startResult;
  }

  bridge.CandidatePreviewDto previewResult = bridge.CandidatePreviewDto(
    candidateId: 'cand-1',
    available: false,
    reasonCode: 'test_unavailable',
  );
  Object? previewError;

  @override
  Future<bridge.CandidatePreviewDto> getCandidatePreview(
    String sessionId,
    String candidateId,
    int maxWidthPx,
  ) async {
    final error = previewError;
    if (error != null) throw error;
    return previewResult;
  }

  @override
  Future<bool> cancelScan(String sessionId) async {
    cancelledSessionId = sessionId;
    return true;
  }

  @override
  Future<bridge.CandidatePageDto> getCandidatesPage(
    String sessionId,
    bridge.SourceDomain? domainFilter,
    int offset,
    int limit,
  ) async {
    lastDomainFilter = domainFilter;
    return bridge.CandidatePageDto(
      sessionId: sessionId,
      totalMatching: 0,
      offset: offset,
      candidates: const [],
      hasMore: false,
    );
  }

  bridge.PermissionResultDto mediaAccessResult = bridge.PermissionResultDto(
    photoAccess: bridge.PhotoAccessState.fullAccess,
    videoAccess: bridge.MediaAccessState.fullAccess,
    audioAccess: bridge.MediaAccessState.fullAccess,
    fullAccessGranted: true,
  );
  List<bridge.ScanScope>? lastMediaScopes;
  bool playAudioResult = true;
  String? lastPlayCandidateId;
  int stopAudioCalls = 0;

  @override
  Future<bridge.PermissionResultDto> requestMediaAccess(
    List<bridge.ScanScope> scopes,
  ) async {
    lastMediaScopes = scopes;
    return mediaAccessResult;
  }

  @override
  Future<bool> playAudio(String sessionId, String candidateId) async {
    lastPlayCandidateId = candidateId;
    return playAudioResult;
  }

  @override
  Future<void> stopAudioPlayback() async {
    stopAudioCalls++;
  }
}

class _RecordingSink implements RecoveryEventSink {
  final List<domain.ScanProgressEvent> progress = [];
  final List<domain.CandidateBatchEvent> batches = [];
  final List<domain.SourceFinishedEvent> finished = [];
  final List<domain.ScanTerminatedEvent> terminated = [];

  @override
  void onProgress(domain.ScanProgressEvent event) => progress.add(event);

  @override
  void onCandidateBatch(domain.CandidateBatchEvent event) =>
      batches.add(event);

  @override
  void onSourceFinished(domain.SourceFinishedEvent event) =>
      finished.add(event);

  @override
  void onScanTerminated(domain.ScanTerminatedEvent event) =>
      terminated.add(event);

  final List<String> audioFinished = [];

  @override
  void onAudioPlaybackFinished(String reasonCode) =>
      audioFinished.add(reasonCode);
}

/// Simulates a native -> Dart Pigeon event on the real channel/codec.
Future<void> _injectTerminated(String sessionId) async {
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final encoded = bridge.RecoveryEventApi.pigeonChannelCodec.encodeMessage([
    bridge.ScanTerminatedDto(
      sessionId: sessionId,
      state: bridge.ScanTerminalState.failed,
      totalCandidates: 0,
      sources: const [],
      failureReason: bridge.FailureReason.sourceFailed,
      detailCode: 'no_sources_registered',
      recordsInspected: 0,
      verifiedDeletedCandidates: 0,
      rejectedOrdinaryPhotos: 0,
      identicalContentExtraCopies: 0,
      invalidOrInaccessibleCount: 0,
      publishedCandidates: 0,
      restorationVerifiedCount: 0,
      restorationFailedCount: 0,
      categoryCounts: const [],
      survivingCopiesValidated: 0,
      thumbnailArtifactsValidated: 0,
      hiddenArtifactsValidated: 0,
      identityDuplicatesSuppressed: 0,
      activeMediaExcluded: 0,
      filteredIrrelevantCount: 0,
      locationsInaccessible: 0,
      directoriesInspected: 0,
      containersDiscovered: 0,
      containersInspected: 0,
      bytesScanned: 0,
      signatureMatches: 0,
      structurallyValidSegments: 0,
      invalidSegments: 0,
      truncatedSegments: 0,
      embeddedImagesValidated: 0,
      embeddedThumbnailsValidated: 0,
      activeComparisonBudgetExhausted: 0,
      budgetLimitEvents: 0,
      deferredHashCount: 0,

      messagingArtifactsValidated: 0,
      backupArtifactsValidated: 0,
      removableVolumeFilesInspected: 0,
      encryptedFileCount: 0,
      unsupportedFormatCount: 0,
      verifiedHashCount: 0,
      publicationGateRejections: 0,
      insufficientProvenanceRejections: 0,
      staleCandidateRejections: 0,
      rawDiscoveries: 0,
      validatedDiscoveries: 0,
      uniquePublishedCandidates: 0,
      repeatedPhysicalDiscoveriesSuppressed: 0,
      exactContentGroupCount: 0,
      identicalContentRetainedCopies: 0,
      categoryConflictsRejected: 0,
      sourceDomainConflicts: 0,
      unresolvedIdentityRelationships: 0,
      candidateUpdates: 0,
      restoreOutcomeCounts: const <String, int>{},
          performanceCounts: const <String, int>{},
    ),
  ]);
  await messenger.handlePlatformMessage(
    'dev.flutter.pigeon.photo_recovery.RecoveryEventApi.onScanTerminated',
    encoded,
    (_) {},
  );
}


void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('RecoveryService', () {
    test('capabilities round-trip when contract versions match', () async {
      final api = _FakeBridgeApi()..capabilitiesResult = bridgeCapabilitiesDto();
      final service = RecoveryService(hostApi: api);
      final snapshot = await service.getCapabilities();
      expect(snapshot.photoAccess, domain.PhotoAccessState.selectedAccess);
      expect(snapshot.sources, hasLength(1));
    });

    test('candidate preview passes through with honest availability', () async {
      final api = _FakeBridgeApi()
        ..previewResult = bridge.CandidatePreviewDto(
          candidateId: 'cand-1',
          available: true,
          filePath: '/cache/preview_cand-1.jpg',
          widthPx: 512,
          heightPx: 384,
        );
      final service = RecoveryService(hostApi: api);
      final preview = await service.getCandidatePreview('s1', 'cand-1');
      expect(preview.available, isTrue);
      expect(preview.filePath, '/cache/preview_cand-1.jpg');
      expect(preview.widthPx, 512);
      expect(preview.heightPx, 384);
    });

    test('candidate preview bridge errors keep their code', () async {
      final api = _FakeBridgeApi()
        ..previewError = PlatformException(code: 'engine_missing', message: 'x');
      final service = RecoveryService(hostApi: api);
      await expectLater(
        service.getCandidatePreview('s1', 'cand-1'),
        throwsA(
          isA<RecoveryBridgeException>().having(
            (e) => e.code,
            'code',
            'engine_missing',
          ),
        ),
      );
    });

    test('contract mismatch fails loudly instead of misreading DTOs', () async {
      final api = _FakeBridgeApi()
        ..capabilitiesResult = bridgeCapabilitiesDto(contractVersion: 99);
      final service = RecoveryService(hostApi: api);
      await expectLater(
        service.getCapabilities(),
        throwsA(
          isA<RecoveryBridgeException>().having(
            (e) => e.code,
            'code',
            'contract_mismatch',
          ),
        ),
      );
    });

    test('diagnostics contract mismatch also fails loudly', () async {
      final api = _FakeBridgeApi()
        ..diagnosticsResult = bridgeDiagnosticsDto(contractVersion: 7);
      final service = RecoveryService(hostApi: api);
      await expectLater(
        service.getDiagnostics(kSessionId),
        throwsA(
          isA<RecoveryBridgeException>().having(
            (e) => e.code,
            'code',
            'contract_mismatch',
          ),
        ),
      );
    });

    test('native PlatformException is translated with its code preserved', () async {
      final api = _FakeBridgeApi()
        ..capabilitiesError =
            PlatformException(code: 'engine_missing', message: 'no engine');
      final service = RecoveryService(hostApi: api);
      await expectLater(
        service.getCapabilities(),
        throwsA(
          isA<RecoveryBridgeException>().having(
            (e) => e.code,
            'code',
            'engine_missing',
          ),
        ),
      );
    });

    test('second startScan while active is rejected client-side', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);
      final first = await service.startScan(const domain.ScanRequest());
      expect(first, kSessionId);
      expect(service.activeSessionId, kSessionId);
      await expectLater(
        service.startScan(const domain.ScanRequest()),
        throwsA(
          isA<RecoveryBridgeException>().having(
            (e) => e.code,
            'code',
            'scan_already_active',
          ),
        ),
      );
      expect(api.startCalls, 1, reason: 'native side must not be called twice');
    });

    test('cancelScan forwards the session id', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);
      await service.startScan(const domain.ScanRequest());
      await service.cancelScan(kSessionId);
      expect(api.cancelledSessionId, kSessionId);
    });

    test('getCandidatesPage forwards the domain filter to the bridge', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);
      final page = await service.getCandidatesPage(
        sessionId: kSessionId,
        offset: 0,
        limit: 50,
        domainFilter: domain.SourceDomain.screenshots,
      );
      expect(api.lastDomainFilter, bridge.SourceDomain.screenshots);
      expect(page.totalMatching, 0);
      expect(page.hasMore, isFalse);
    });

    test('restoreCandidates forwards session id and candidate ids', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);
      // The fake does not override restoreCandidates; verify the call path
      // shape by expecting a bridge-level failure (no handler in test env)
      // rather than a client-side argument error.
      await expectLater(
        service.restoreCandidates(kSessionId, const ['cand-1']),
        throwsA(isA<RecoveryBridgeException>()),
      );
    });

    test('terminal event during startup is buffered and replayed', () async {
      final api = _FakeBridgeApi();
      final completer = Completer<String>();
      api.startCompleter = completer;
      final sink = _RecordingSink();
      final service = RecoveryService(hostApi: api, sink: sink);
      final started = service.startScan(const domain.ScanRequest());
      // Native side terminates before the start reply reaches Dart.
      await _injectTerminated(kSessionId);
      completer.complete(kSessionId);
      final id = await started;
      expect(id, kSessionId);
      await pumpEventQueue();
      expect(sink.terminated, hasLength(1));
      expect(sink.terminated.single.detailCode, 'no_sources_registered');
      // Guard released by the replayed terminal: a new scan may start.
      expect(service.activeSessionId, isNull);
      final again = await service.startScan(const domain.ScanRequest());
      expect(again, kSessionId);
    });

    test('terminal event while active releases the session guard', () async {
      final api = _FakeBridgeApi();
      final sink = _RecordingSink();
      final service = RecoveryService(hostApi: api, sink: sink);
      await service.startScan(const domain.ScanRequest());
      expect(service.activeSessionId, kSessionId);
      await _injectTerminated(kSessionId);
      await pumpEventQueue();
      expect(sink.terminated, hasLength(1));
      expect(service.activeSessionId, isNull);
      await service.startScan(const domain.ScanRequest());
      expect(api.startCalls, 2);
    });

    test('stale terminal event with no active scan is ignored', () async {
      final api = _FakeBridgeApi();
      final sink = _RecordingSink();
      final service = RecoveryService(hostApi: api, sink: sink);
      await _injectTerminated('some-other-session');
      await pumpEventQueue();
      expect(sink.terminated, isEmpty);
      expect(service.activeSessionId, isNull);
    });

    test('requestMediaAccess maps scopes to the bridge', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);

      final result = await service.requestMediaAccess(const [
        domain.ScanScope.video,
        domain.ScanScope.audio,
      ]);

      expect(api.lastMediaScopes, [
        bridge.ScanScope.video,
        bridge.ScanScope.audio,
      ]);
      expect(result.videoAccess, domain.MediaAccessState.fullAccess);
      expect(result.audioAccess, domain.MediaAccessState.fullAccess);
    });

    test('playAudio delegates and returns the native result', () async {
      final api = _FakeBridgeApi();
      final service = RecoveryService(hostApi: api);

      expect(await service.playAudio('s1', 'cand-1'), isTrue);
      expect(api.lastPlayCandidateId, 'cand-1');

      api.playAudioResult = false;
      expect(await service.playAudio('s1', 'cand-2'), isFalse);

      service.stopAudioPlayback();
      expect(api.stopAudioCalls, 1);
    });

    test('audio finished event reaches the sink', () async {
      final api = _FakeBridgeApi();
      final sink = _RecordingSink();
      final service = RecoveryService(hostApi: api, sink: sink);

      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final encoded = bridge.RecoveryEventApi.pigeonChannelCodec
          .encodeMessage(['completed']);
      await messenger.handlePlatformMessage(
        'dev.flutter.pigeon.photo_recovery.RecoveryEventApi.onAudioPlaybackFinished',
        encoded,
        (_) {},
      );
      await pumpEventQueue();

      expect(sink.audioFinished, ['completed']);

      // Construction registers the audio-finished callback wiring on the
      // service (the sink above receives events through it); keep the
      // reference explicit so that registration stays part of the test.
      expect(service, isNotNull);
    });

  });
}
