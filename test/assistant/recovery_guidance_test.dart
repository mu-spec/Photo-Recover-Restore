import 'package:flutter_test/flutter_test.dart';
import 'package:photo_recovery/assistant/recovery_capability_evaluator.dart';
import 'package:photo_recovery/assistant/recovery_guidance_context.dart';
import 'package:photo_recovery/assistant/recovery_guidance_engine.dart';
import 'package:photo_recovery/assistant/recovery_guidance_models.dart';
import 'package:photo_recovery/domain/recovery_models.dart';

import '../support/fixtures.dart';

RecoveryGuidanceContext _context({
  bool known = true,
  bool loading = false,
  bool capabilityError = false,
  PhotoAccessState? photo = PhotoAccessState.fullAccess,
  MediaAccessState? video = MediaAccessState.denied,
  MediaAccessState? audio = MediaAccessState.denied,
  ScanScope? scope = ScanScope.photo,
  ScanTerminalState? terminal = ScanTerminalState.completed,
  FailureReason failure = FailureReason.none,
  String? detailCode,
  List<SourceCapability> sources = const [
    SourceCapability(
      sourceId: 'gallery',
      status: CapabilityStatus.available,
      plane: AccessPlane.mediaStore,
    ),
  ],
  List<SourceOutcome> outcomes = const [
    SourceOutcome(
      sessionId: 'session-current',
      sourceId: 'gallery',
      status: SourceScanStatus.completed,
      candidatesEmitted: 0,
      failureReason: FailureReason.none,
    ),
  ],
  GuidanceCandidateSummary candidates = GuidanceCandidateSummary.empty,
  int restorable = 0,
  bool scanInProgress = false,
  bool restoreInProgress = false,
  bool canContinue = false,
  int sdk = 34,
  bool trashSupported = true,
  GuidanceRestoreSummary restore = GuidanceRestoreSummary.empty,
  bool hasRestoreReport = false,
}) =>
    RecoveryGuidanceContext(
      sdkInt: sdk,
      capabilitiesKnown: known,
      capabilitiesLoading: loading,
      hasCapabilityError: capabilityError,
      photoAccess: photo,
      videoAccess: video,
      audioAccess: audio,
      sourceCapabilities: sources,
      mediaStoreTrashSupported: trashSupported,
      currentScope: scope,
      sessionId: 'session-current',
      scanInProgress: scanInProgress,
      restoreInProgress: restoreInProgress,
      scanTerminalState: terminal,
      scanFailureReason: failure,
      scanDetailCode: detailCode,
      sourceOutcomes: outcomes,
      candidates: candidates,
      restorableCandidateCount: restorable,
      restore: restore,
      hasRestoreReport: hasRestoreReport,
      canContinueIncomplete: canContinue,
    );

void main() {
  const engine = RecoveryGuidanceEngine();

  group('capability evaluation and independent access', () {
    test('does not turn unknown access into denied or unsupported advice', () {
      final context = _context(
        known: false,
        photo: null,
        sources: const [],
        terminal: ScanTerminalState.completed,
      );
      expect(engine.evaluate(context), isNull);
      expect(
        RecoveryCapabilityEvaluator.evaluate(context).accessForCurrentScope,
        GuidanceAccessReadiness.unknown,
      );
    });

    test('waits for capability refresh before presenting access advice', () {
      final context = _context(
        loading: true,
        capabilityError: true,
        photo: PhotoAccessState.denied,
        terminal: null,
      );
      expect(engine.evaluate(context), isNull);
    });

    test('surfaces a failed capability refresh only after loading ends', () {
      final recommendation = engine.evaluate(_context(
        capabilityError: true,
        terminal: null,
      ));
      expect(recommendation?.ruleId, 'capability_refresh_failed');
      expect(recommendation?.action?.kind,
          GuidanceActionKind.refreshDeviceStatus);
    });

    test('selected photo access offers only its real category action', () {
      final recommendation = engine.evaluate(_context(
        photo: PhotoAccessState.selectedAccess,
        terminal: null,
      ));
      expect(recommendation?.ruleId, 'photo_selected_access');
      expect(recommendation?.action?.kind, GuidanceActionKind.requestPhotoAccess);
      expect(
        engine.isActionAvailable(recommendation!.action!, _context(
          photo: PhotoAccessState.selectedAccess,
          terminal: null,
        )),
        isTrue,
      );
    });

    test('unsupported category is distinct from denied permission', () {
      final context = _context(
        photo: PhotoAccessState.unsupported,
        terminal: ScanTerminalState.failed,
      );
      expect(RecoveryCapabilityEvaluator.evaluate(context).accessForCurrentScope,
          GuidanceAccessReadiness.unsupported);
    });

    test('SDK model remains unknown outside Android 24 through 36', () {
      expect(androidStorageModelFor(23), AndroidStorageModel.unknown);
      expect(androidStorageModelFor(24), AndroidStorageModel.legacySharedStorage);
      expect(androidStorageModelFor(33), AndroidStorageModel.independentMediaPermissions);
      expect(androidStorageModelFor(36), AndroidStorageModel.selectedMediaMayBeAvailable);
      expect(androidStorageModelFor(37), AndroidStorageModel.unknown);
    });
  });

  group('scan coverage and empty results', () {
    test('offers continuation only for an explicit continuation point', () {
      final recommendation = engine.evaluate(_context(
        terminal: ScanTerminalState.partial,
        canContinue: true,
      ));
      expect(recommendation?.ruleId, 'incomplete_scan_continuable');
      expect(recommendation?.action?.kind,
          GuidanceActionKind.continueIncompleteScan);
      expect(engine.isActionAvailable(recommendation!.action!, _context(
        terminal: ScanTerminalState.partial,
        canContinue: false,
      )), isFalse);
    });

    test('does not claim empty results while sources are incomplete', () {
      final outcome = SourceOutcome(
        sessionId: 'session-current',
        sourceId: 'gallery',
        status: SourceScanStatus.failed,
        candidatesEmitted: 0,
        failureReason: FailureReason.ioError,
      );
      final recommendation = engine.evaluate(_context(
        terminal: ScanTerminalState.partial,
        outcomes: [outcome],
      ));
      expect(recommendation?.ruleId, 'scan_incomplete');
      expect(recommendation?.message, isNot(contains('No validated candidates')));
    });

    test('empty-result explanation is bounded to known accessible sources', () {
      final recommendation = engine.evaluate(_context(
        terminal: ScanTerminalState.completed,
        sdk: 35,
      ));
      expect(recommendation?.ruleId, 'empty_accessible_sources');
      expect(recommendation?.message, contains('selected-media access'));
      expect(recommendation?.message, contains('does not prove deleted files are permanently gone or recoverable'));
      expect(recommendation?.message, contains('backup service independently'));
    });

    test('does not infer empty coverage when no source outcome was reported', () {
      final recommendation = engine.evaluate(_context(outcomes: const []));
      expect(recommendation, isNull);
    });

    test('does not make empty-result claims before capability state is known', () {
      final recommendation = engine.evaluate(_context(
        known: false,
        photo: null,
        terminal: ScanTerminalState.completed,
      ));
      expect(recommendation, isNull);
    });

    test('unsupported scope is stated without implying a device-wide result', () {
      final recommendation = engine.evaluate(_context(
        terminal: ScanTerminalState.failed,
        detailCode: 'scan_scope_unsupported',
      ));
      expect(recommendation?.ruleId, 'unsupported_scan_scope');
      expect(recommendation?.message, contains('does not describe the rest of the device'));
    });
  });

  group('candidate evidence and restoration', () {
    test('incremental aggregate preserves independent exact-content items', () {
      final first = domainCandidate(
        candidateId: 'one',
        exactDuplicateGroupId: 'opaque-hash-key',
      );
      final second = domainCandidate(
        candidateId: 'two',
        exactDuplicateGroupId: 'opaque-hash-key',
      );
      final third = domainCandidate(candidateId: 'three');
      final summary = GuidanceCandidateSummary.fromCandidates([first]);
      final updated = summary.replace(next: second).replace(next: third);
      expect(updated.candidateCount, 3);
      expect(updated.exactContentGroupCount, 1);
      expect(updated.identicalContentRetainedCopies, 1);
      final removed = updated.replace(previous: second);
      // Removing one member removes the duplicate-group explanation, while
      // the other candidate remains an independent retained item.
      expect(removed.candidateCount, 2);
      expect(removed.exactContentGroupCount, 0);
      expect(removed.identicalContentRetainedCopies, 0);
    });

    test('duplicate explanation describes separate items, not restore groups', () {
      final summary = GuidanceCandidateSummary.fromCandidates([
        domainCandidate(candidateId: 'one', exactDuplicateGroupId: 'g'),
        domainCandidate(candidateId: 'two', exactDuplicateGroupId: 'g'),
      ]);
      final recommendation = engine.evaluate(_context(candidates: summary));
      expect(recommendation?.ruleId, 'identical_content_explanation');
      expect(recommendation?.message, contains('independently selectable'));
      expect(recommendation?.message, contains('no content group becomes a restore target'));
    });

    test('thumbnail guidance avoids claiming original dimensions or quality', () {
      final summary = GuidanceCandidateSummary.fromCandidates([
        domainCandidate(
          qualityClass: QualityClass.thumbnailSize,
          evidenceTier: EvidenceTier.e4ThumbnailQuality,
          recoveryClass: RecoveryClass.cachedOrThumbnail,
        ),
      ]);
      final recommendation = engine.evaluate(_context(candidates: summary));
      expect(recommendation?.ruleId, 'thumbnail_quality_explanation');
      expect(recommendation?.message, contains('Measured dimensions'));
      expect(recommendation?.message, isNot(contains('original dimensions')));
    });

    test('restore-in-progress suppresses a stale eligible-action card', () {
      final recommendation = engine.evaluate(_context(
        restorable: 1,
        restoreInProgress: true,
        candidates: GuidanceCandidateSummary.fromCandidates([domainCandidate()]),
      ));
      expect(recommendation?.ruleId, isNot('eligible_candidates_available'));
    });

    test('integrity failure outranks ordinary access advice', () {
      final restore = GuidanceRestoreSummary(
        restoredCount: 1,
        unverifiedCount: 1,
        failureCounts: const {FailureReason.hashMismatch: 1},
      );
      final recommendation = engine.evaluate(_context(
        photo: PhotoAccessState.denied,
        terminal: ScanTerminalState.completed,
        restore: restore,
        hasRestoreReport: true,
      ));
      expect(recommendation?.ruleId, 'restore_unverified');
      expect(recommendation?.priority, GuidancePriority.restorationProblem);
    });

    test('successful restore guidance requires every result verified', () {
      final verified = GuidanceRestoreSummary(restoredCount: 1, verifiedCount: 1);
      final unverified = GuidanceRestoreSummary(
        restoredCount: 1,
        verifiedCount: 0,
        unverifiedCount: 1,
      );
      expect(engine.evaluate(_context(
        restore: verified,
        hasRestoreReport: true,
      ))?.ruleId, 'restore_verified_success');
      expect(engine.evaluate(_context(
        restore: unverified,
        hasRestoreReport: true,
      ))?.ruleId, 'restore_unverified');
    });
  });

  group('priority and stale action safety', () {
    test('returns one highest-priority recommendation deterministically', () {
      final context = _context(
        photo: PhotoAccessState.denied,
        terminal: ScanTerminalState.failed,
        failure: FailureReason.permissionDenied,
      );
      final first = engine.evaluate(context);
      final second = engine.evaluate(context);
      expect(first, isNotNull);
      expect(first?.ruleId, second?.ruleId);
      expect(first?.priority, GuidancePriority.authorization);
    });

    test('permission action goes stale when access state changes', () {
      final limited = _context(
        photo: PhotoAccessState.selectedAccess,
        terminal: null,
      );
      final action = engine.evaluate(limited)!.action!;
      expect(engine.isActionAvailable(action, _context(
        photo: PhotoAccessState.fullAccess,
        terminal: null,
      )), isFalse);
    });

    test('continuation is inert after scan starts or session disappears', () {
      const action = RecoveryGuidanceAction(
        kind: GuidanceActionKind.continueIncompleteScan,
        label: 'Continue incomplete scan',
      );
      expect(engine.isActionAvailable(action, _context(
        terminal: ScanTerminalState.partial,
        canContinue: true,
        scanInProgress: true,
      )), isFalse);
      expect(engine.isActionAvailable(action, RecoveryGuidanceContext(
        capabilitiesKnown: true,
        scanTerminalState: ScanTerminalState.partial,
        canContinueIncomplete: true,
      )), isFalse);
    });
  });
}
