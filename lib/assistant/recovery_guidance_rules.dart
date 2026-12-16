import '../domain/recovery_models.dart';
import 'recovery_capability_evaluator.dart';
import 'recovery_guidance_context.dart';
import 'recovery_guidance_models.dart';

/// Local, deterministic customer rules. Rules consume only the supplied
/// authoritative snapshot; they perform no I/O and start no recovery work.
class RecoveryGuidanceRules {
  const RecoveryGuidanceRules._();

  static List<RecoveryRecommendation> evaluate(RecoveryGuidanceContext context) {
    final candidates = <RecoveryRecommendation>[];
    final capability = RecoveryCapabilityEvaluator.evaluate(context);

    if (context.hasCapabilityError &&
        !context.scanInProgress &&
        !context.capabilitiesLoading) {
      candidates.add(const RecoveryRecommendation(
        ruleId: 'capability_refresh_failed',
        priority: GuidancePriority.authorization,
        tone: GuidanceTone.warning,
        icon: GuidanceIcon.access,
        title: 'Current access could not be confirmed',
        message:
            'The latest Android access check did not complete. Do not assume an earlier permission state is still current; refresh the reported device status.',
        action: RecoveryGuidanceAction(
          kind: GuidanceActionKind.refreshDeviceStatus,
          label: 'Refresh device status',
        ),
      ));
    }

    final restoreProblem = _restoreProblem(context.restore);
    if (restoreProblem != null) candidates.add(restoreProblem);

    final permission = _permissionGuidance(context, capability);
    if (permission != null) candidates.add(permission);

    final storage = _storageGuidance(context, capability);
    if (storage != null) candidates.add(storage);

    final coverage = _coverageGuidance(context, capability);
    if (coverage != null) candidates.add(coverage);

    final availableAction = _availableRecoveryGuidance(context);
    if (availableAction != null) candidates.add(availableAction);

    final candidateGuidance = _candidateGuidance(context);
    if (candidateGuidance != null) candidates.add(candidateGuidance);

    final empty = _emptyResultGuidance(context, capability);
    if (empty != null) candidates.add(empty);

    final success = _verifiedRestoreGuidance(context);
    if (success != null) candidates.add(success);

    final selected = _selectedAccessEducation(context, capability);
    if (selected != null) candidates.add(selected);

    final unavailable = _unavailableSourceGuidance(context, capability);
    if (unavailable != null) candidates.add(unavailable);

    return candidates;
  }

  static RecoveryRecommendation? _restoreProblem(GuidanceRestoreSummary restore) {
    if (restore.unverifiedCount > 0) {
      return const RecoveryRecommendation(
        ruleId: 'restore_unverified',
        priority: GuidancePriority.restorationProblem,
        tone: GuidanceTone.error,
        icon: GuidanceIcon.restore,
        title: 'Integrity is not confirmed',
        message:
            'At least one restore result was not integrity-verified. Do not treat it as a confirmed restored original; review the item-level outcome before relying on it.',
      );
    }

    final failures = restore.failureCounts;
    const criticalOrder = <FailureReason>[
      FailureReason.hashMismatch,
      FailureReason.integrityVerificationFailed,
      FailureReason.sourceChanged,
      FailureReason.staleCandidate,
      FailureReason.permissionDenied,
      FailureReason.volumeUnmounted,
      FailureReason.insufficientSpace,
      FailureReason.destinationUnavailable,
      FailureReason.restorationUnavailable,
      FailureReason.ioError,
      FailureReason.decodeFailed,
      FailureReason.invalidImage,
      FailureReason.sourceFailed,
      FailureReason.unknown,
      FailureReason.userCancelled,
      FailureReason.none,
    ];
    final reason = criticalOrder.cast<FailureReason?>().firstWhere(
      (value) => value != null && (failures[value] ?? 0) > 0,
      orElse: () => null,
    );
    if (reason == null) {
      if (restore.failedCount > 0 || restore.skippedCount > 0) {
        return const RecoveryRecommendation(
          ruleId: 'restore_outcomes_need_review',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.restore,
          title: 'Some restore items need review',
          message:
              'At least one item was not reported as successfully restored. Check its item-level result; do not assume an unreported outcome is a success.',
        );
      }
      if (restore.cancelledCount > 0) {
        return const RecoveryRecommendation(
          ruleId: 'restore_cancelled',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.restore,
          title: 'Restore was cancelled',
          message:
              'Only items reported as completed and integrity-verified count as restored. Check each item’s outcome before trying anything again.',
        );
      }
      return null;
    }

    final count = failures[reason] ?? 0;
    final plural = count == 1 ? 'item' : 'items';
    return switch (reason) {
      FailureReason.hashMismatch || FailureReason.integrityVerificationFailed =>
        RecoveryRecommendation(
          ruleId: 'restore_integrity_failure',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.error,
          icon: GuidanceIcon.restore,
          title: 'A saved copy failed verification',
          message:
              '$count $plural did not pass integrity verification. It is not confirmed as a valid restored copy; do not rely on it as a successful recovery.',
        ),
      FailureReason.sourceChanged || FailureReason.staleCandidate =>
        RecoveryRecommendation(
          ruleId: 'restore_source_changed',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.error,
          icon: GuidanceIcon.restore,
          title: 'The source changed or is no longer available',
          message:
              '$count $plural could not be restored from the state that was validated. A retry may not be safe unless the item is scanned and eligible again.',
        ),
      FailureReason.permissionDenied => RecoveryRecommendation(
          ruleId: 'restore_permission_denied',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.access,
          title: 'Android did not authorize the restore',
          message:
              '$count $plural were not confirmed as restored. The system may ask for consent again when you explicitly retry an eligible item.',
        ),
      FailureReason.volumeUnmounted => RecoveryRecommendation(
          ruleId: 'restore_volume_unavailable',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.storage,
          title: 'Storage was unavailable during restore',
          message:
              '$count $plural were not confirmed as restored. Reconnect the relevant storage, refresh its reported state, then review eligibility before retrying.',
          action: const RecoveryGuidanceAction(
            kind: GuidanceActionKind.refreshDeviceStatus,
            label: 'Refresh device status',
          ),
        ),
      FailureReason.insufficientSpace => RecoveryRecommendation(
          ruleId: 'restore_insufficient_space',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.storage,
          title: 'There was not enough destination space',
          message:
              '$count $plural were not confirmed as restored. Check available space before any retry; the app will not delete data, clear caches or format storage for you.',
        ),
      FailureReason.destinationUnavailable => RecoveryRecommendation(
          ruleId: 'restore_destination_unavailable',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.warning,
          icon: GuidanceIcon.storage,
          title: 'The restore destination was unavailable',
          message:
              '$count $plural were not confirmed as saved. Reconnect or authorize the relevant destination, then review the item result before retrying.',
          action: const RecoveryGuidanceAction(
            kind: GuidanceActionKind.refreshDeviceStatus,
            label: 'Refresh device status',
          ),
        ),
      FailureReason.userCancelled => RecoveryRecommendation(
          ruleId: 'restore_consent_cancelled',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.info,
          icon: GuidanceIcon.restore,
          title: 'Restore consent was not completed',
          message:
              'The affected $plural were not reported as restored. Other items retain their own independent outcomes.',
        ),
      _ => RecoveryRecommendation(
          ruleId: 'restore_operation_failed',
          priority: GuidancePriority.restorationProblem,
          tone: GuidanceTone.error,
          icon: GuidanceIcon.restore,
          title: 'Some restore operations did not complete',
          message:
              '$count $plural were not confirmed as restored. Review the item-level reason; a failed result is not a success.',
        ),
    };
  }

  static RecoveryRecommendation? _permissionGuidance(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (context.scanInProgress ||
        context.capabilitiesLoading ||
        context.hasCapabilityError ||
        !context.capabilitiesKnown ||
        capability.noSourcesRegistered) {
      return null;
    }
    final skippedForAccess =
        context.scanDetailCode == 'no_sources_authorised' ||
            context.scanFailureReason == FailureReason.permissionDenied ||
            context.sourceOutcomes.any(
              (outcome) => outcome.status == SourceScanStatus.skippedNotAuthorised,
            );
    final terminal = context.scanTerminalState;
    final selected = capability.accessForCurrentScope == GuidanceAccessReadiness.selected;
    final denied = capability.accessForCurrentScope == GuidanceAccessReadiness.denied;
    final unsupported = capability.accessForCurrentScope == GuidanceAccessReadiness.unsupported;
    if (!skippedForAccess && !denied && !unsupported && !selected) return null;

    final scope = context.currentScope;
    if (scope == ScanScope.photo &&
        (context.photoAccess == PhotoAccessState.denied ||
            context.photoAccess == PhotoAccessState.selectedAccess)) {
      final selectedOnly = context.photoAccess == PhotoAccessState.selectedAccess;
      return RecoveryRecommendation(
        ruleId: selectedOnly ? 'photo_selected_access' : 'photo_access_missing',
        priority: GuidancePriority.authorization,
        tone: selectedOnly ? GuidanceTone.warning : GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: selectedOnly ? 'Only selected photos were available' : 'Photo access is not enabled',
        message: selectedOnly
            ? 'This scan could inspect only the photos you selected. Changing that selection may show other accessible items, but it cannot reveal protected app-private storage or determine whether permanently deleted files remain recoverable.'
            : 'Photo recovery could not inspect the library without permission. Other authorized categories remain independent.',
        action: const RecoveryGuidanceAction(
          kind: GuidanceActionKind.requestPhotoAccess,
          label: 'Review photo access',
          scope: ScanScope.photo,
        ),
      );
    }
    if (scope == ScanScope.video &&
        (context.videoAccess == MediaAccessState.denied ||
            context.videoAccess == MediaAccessState.selectedAccess)) {
      final selectedOnly = context.videoAccess == MediaAccessState.selectedAccess;
      return RecoveryRecommendation(
        ruleId: selectedOnly ? 'video_selected_access' : 'video_access_missing',
        priority: GuidancePriority.authorization,
        tone: selectedOnly ? GuidanceTone.warning : GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: selectedOnly ? 'Only selected videos were available' : 'Video access is not enabled',
        message: selectedOnly
            ? 'This scan was limited to your selected videos. Changing the selection may broaden the accessible set; it does not guarantee more results.'
            : 'Video recovery needs its own authorization. Photo, audio and folder access are separate.',
        action: const RecoveryGuidanceAction(
          kind: GuidanceActionKind.requestVideoAccess,
          label: 'Review video access',
          scope: ScanScope.video,
        ),
      );
    }
    if (scope == ScanScope.audio &&
        (context.audioAccess == MediaAccessState.denied ||
            context.audioAccess == MediaAccessState.selectedAccess)) {
      final selectedOnly = context.audioAccess == MediaAccessState.selectedAccess;
      return RecoveryRecommendation(
        ruleId: selectedOnly ? 'audio_selected_access' : 'audio_access_missing',
        priority: GuidancePriority.authorization,
        tone: selectedOnly ? GuidanceTone.warning : GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: selectedOnly ? 'Audio access was limited' : 'Audio access is not enabled',
        message: selectedOnly
            ? 'The scan used only audio the app was authorized to inspect.'
            : 'Audio recovery needs its own authorization; it does not require photo access.',
        action: const RecoveryGuidanceAction(
          kind: GuidanceActionKind.requestAudioAccess,
          label: 'Review audio access',
          scope: ScanScope.audio,
        ),
      );
    }
    if ((scope == ScanScope.document || scope == ScanScope.other) &&
        !capability.hasFolderGrant &&
        capability.accessForCurrentScope != GuidanceAccessReadiness.full &&
        capability.accessForCurrentScope != GuidanceAccessReadiness.limited) {
      return const RecoveryRecommendation(
        ruleId: 'folder_access_missing',
        priority: GuidancePriority.authorization,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: 'A selected folder is needed for this search',
        message:
            'Documents and ZIP archive searches are limited to supported files in a folder you authorize. Other permitted recovery categories remain available.',
        action: RecoveryGuidanceAction(
          kind: GuidanceActionKind.selectFolder,
          label: 'Select a folder',
        ),
      );
    }
    if (scope == ScanScope.all && selected) {
      return const RecoveryRecommendation(
        ruleId: 'all_scan_selected_media',
        priority: GuidancePriority.authorization,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: 'Some media access is limited to your selection',
        message:
            'The scan can inspect only the photos or videos selected in Android. Audio, other media and authorized folders use separate access routes.',
        action: RecoveryGuidanceAction(
          kind: GuidanceActionKind.openSettings,
          label: 'Review access',
        ),
      );
    }
    if (skippedForAccess || (scope == ScanScope.all && denied)) {
      return const RecoveryRecommendation(
        ruleId: 'some_sources_not_authorized',
        priority: GuidancePriority.authorization,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.access,
        title: 'Some sources could not be accessed',
        message:
            'Results include only sources this app was authorized to inspect. Access for photos, videos, audio and selected folders is independent; permission does not guarantee recoverable files.',
        action: RecoveryGuidanceAction(
          kind: GuidanceActionKind.openSettings,
          label: 'Review access',
        ),
      );
    }
    if (unsupported && terminal != null) {
      return const RecoveryRecommendation(
        ruleId: 'scope_unsupported',
        priority: GuidancePriority.authorization,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.info,
        title: 'This access route is unavailable',
        message:
            'Android does not report this access route as supported here. Other supported categories may still be searched.',
      );
    }
    return null;
  }

  static RecoveryRecommendation? _storageGuidance(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (context.scanInProgress || context.capabilitiesLoading) return null;
    final removable = context.volumes.any(
      (volume) =>
          volume.isRemovable &&
          (volume.state == VolumeState.removed ||
              volume.state == VolumeState.unmounted),
    );
    final sourceVolumeUnavailable =
        context.scanFailureReason == FailureReason.volumeUnmounted ||
            context.sourceOutcomes.any(
              (outcome) =>
                  outcome.status == SourceScanStatus.skippedUnmounted ||
                  outcome.failureReason == FailureReason.volumeUnmounted,
            );
    final inaccessibleLocations = context.sourceOutcomes.any(
      (outcome) => outcome.detailCode == 'locations_inaccessible' ||
          outcome.detailCode == 'partial_location_inaccessible' ||
          outcome.detailCode == 'volume_permission_denied' ||
          outcome.detailCode == 'partial_volume_failure',
    );
    if (!removable &&
        !sourceVolumeUnavailable &&
        !inaccessibleLocations &&
        !capability.removableVolumeProblem) {
      return null;
    }
    final volumeUnavailable = capability.removableVolumeProblem || removable;
    return RecoveryRecommendation(
      ruleId: volumeUnavailable
          ? 'removable_storage_unavailable'
          : 'source_locations_inaccessible',
      priority: GuidancePriority.inaccessibleStorage,
      tone: GuidanceTone.warning,
      icon: GuidanceIcon.storage,
      title: volumeUnavailable
          ? 'Removable storage is unavailable'
          : 'Some storage locations could not be opened',
      message: volumeUnavailable
          ? 'This device reported removable storage as disconnected or unmounted. Reconnect it and refresh status before scanning that location. Do not format or repair it as a recovery step.'
          : sourceVolumeUnavailable
              ? 'A recovery source reported a volume as unavailable, but the scan did not establish whether it was removable. Refresh the reported status; reconnect a removable volume if applicable.'
              : 'A source could not open one or more authorized locations. Current results do not cover those locations; refresh device status and review the relevant access.',
      action: const RecoveryGuidanceAction(
        kind: GuidanceActionKind.refreshDeviceStatus,
        label: 'Refresh device status',
      ),
    );
  }

  static RecoveryRecommendation? _coverageGuidance(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (context.scanInProgress || !context.hasScanResult) return null;
    final terminal = context.scanTerminalState;
    final sourceFailed = context.sourceOutcomes.any(
      (outcome) => outcome.status == SourceScanStatus.failed,
    );
    final skipped = context.sourceOutcomes.any(
      (outcome) => outcome.status == SourceScanStatus.skippedUnmounted ||
          outcome.status == SourceScanStatus.skippedNotAuthorised ||
          outcome.status == SourceScanStatus.cancelled,
    );
    final partial = terminal == ScanTerminalState.partial || sourceFailed || skipped;
    if (!partial && terminal != ScanTerminalState.cancelled && terminal != ScanTerminalState.failed) {
      return null;
    }
    if (context.canContinueIncomplete) {
      return const RecoveryRecommendation(
        ruleId: 'incomplete_scan_continuable',
        priority: GuidancePriority.incompleteCoverage,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.continueScan,
        title: 'This scan has a genuine continuation point',
        message:
            'Continue resumes the existing authorized scan scope where its safety budget stopped. It is not a deeper scan and may not produce more results.',
        action: RecoveryGuidanceAction(
          kind: GuidanceActionKind.continueIncompleteScan,
          label: 'Continue incomplete scan',
        ),
      );
    }
    if (terminal == ScanTerminalState.cancelled) {
      return const RecoveryRecommendation(
        ruleId: 'scan_cancelled',
        priority: GuidancePriority.incompleteCoverage,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.info,
        title: 'The scan was stopped early',
        message:
            'Any results shown come only from work completed before you stopped it. No additional coverage is assumed.',
      );
    }
    if (terminal == ScanTerminalState.failed &&
        context.scanDetailCode == 'scan_scope_unsupported') {
      return const RecoveryRecommendation(
        ruleId: 'unsupported_scan_scope',
        priority: GuidancePriority.incompleteCoverage,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.info,
        title: 'This category is not supported here',
        message:
            'No files were searched for this scope. Choose one of the categories the app identifies as supported; this result does not describe the rest of the device.',
      );
    }
    if (terminal == ScanTerminalState.failed && context.scanDetailCode == 'no_sources_registered') {
      return const RecoveryRecommendation(
        ruleId: 'no_sources_registered',
        priority: GuidancePriority.incompleteCoverage,
        tone: GuidanceTone.warning,
        icon: GuidanceIcon.info,
        title: 'No recovery source was available to run',
        message:
            'No recovery source was registered for this scan, so no search completed. This is not evidence that no files remain; access changes cannot make an unregistered source available.',
      );
    }
    if (terminal == ScanTerminalState.failed || partial) {
      return RecoveryRecommendation(
        ruleId: 'scan_incomplete',
        priority: GuidancePriority.incompleteCoverage,
        tone: GuidanceTone.warning,
        icon: GuidanceIcon.info,
        title: 'Coverage was incomplete',
        message: sourceFailed
            ? 'At least one recovery source could not finish. Results show only validated items found by the sources that completed; a retry is not guaranteed to add results.'
            : 'At least one source was not fully checked. Results shown so far do not describe every location on this device.',
        action: sourceFailed && context.currentScope != null
            ? RecoveryGuidanceAction(
                kind: GuidanceActionKind.retryCurrentScope,
                label: 'Retry this category',
                scope: context.currentScope,
              )
            : const RecoveryGuidanceAction(
                kind: GuidanceActionKind.openSettings,
                label: 'Review access',
              ),
      );
    }
    return null;
  }

  static RecoveryRecommendation? _availableRecoveryGuidance(
    RecoveryGuidanceContext context,
  ) {
    if (!context.hasScanResult ||
        context.restoreInProgress ||
        context.restorableCandidateCount <= 0) {
      return null;
    }
    final count = context.restorableCandidateCount;
    return RecoveryRecommendation(
      ruleId: 'eligible_candidates_available',
      priority: GuidancePriority.availableRecoveryAction,
      tone: GuidanceTone.info,
      icon: GuidanceIcon.restore,
      title: count == 1 ? 'One item is eligible to restore' : '$count items are eligible to restore',
      message:
          'Review each item’s evidence and select only the candidates you want. Android may request consent; the item-level outcome determines whether the result was verified.',
    );
  }

  static RecoveryRecommendation? _candidateGuidance(RecoveryGuidanceContext context) {
    if (!context.hasScanResult || context.candidates.candidateCount == 0) return null;
    final facts = context.candidates;
    if (facts.exactContentGroupCount > 0) {
      return RecoveryRecommendation(
        ruleId: 'identical_content_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'Some separate files have identical verified content',
        message: context.repeatedPhysicalDiscoveriesSuppressed > 0
            ? 'The engine suppresses repeated discoveries of one physical artifact. These remaining candidates are separate items with identical verified bytes; each stays independently selectable and restorable. Nothing is grouped for restore or automatically deleted.'
            : 'These are separate candidate items with identical verified bytes. Each stays independently selectable and restorable; no content group becomes a restore target or triggers automatic deletion.',
      );
    }
    if (context.repeatedPhysicalDiscoveriesSuppressed > 0) {
      return const RecoveryRecommendation(
        ruleId: 'repeated_discovery_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'Repeated physical discoveries are de-duplicated',
        message:
            'The result count represents retained candidate identities, not repeated sightings. Distinct files with identical content remain separate items.',
      );
    }
    if (facts.thumbnailCount > 0) {
      return RecoveryRecommendation(
        ruleId: 'thumbnail_quality_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: facts.thumbnailCount == 1 ? 'A thumbnail was found' : 'Thumbnails were found',
        message:
            'A thumbnail is a genuine smaller image copy, not the original. Measured dimensions appear on its details; enlarging it cannot restore missing detail.',
      );
    }
    if (facts.cacheCopyCount > 0 || facts.survivingCopyCount > 0 || facts.embeddedImageCount > 0) {
      return const RecoveryRecommendation(
        ruleId: 'copy_evidence_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'A found copy is not proof of a deleted original',
        message:
            'Surviving, cached or embedded content is shown as the artifact actually found. Review its evidence and restore eligibility; it may differ from the original file.',
      );
    }
    if (facts.encryptedCount > 0) {
      return const RecoveryRecommendation(
        ruleId: 'encrypted_identified_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'An encrypted file was identified',
        message:
            'Its format is recognized, but encrypted contents could not be fully validated here. Follow the item’s eligibility state; no contents are inferred.',
      );
    }
    if (facts.unknownRelationshipCount > 0) {
      return const RecoveryRecommendation(
        ruleId: 'unknown_relationship_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'An identical active copy could not be confirmed',
        message:
            'Available evidence does not establish whether another active file contains the same content. Each candidate remains an independent item.',
      );
    }
    if (facts.verifiedTrashCount > 0) {
      return RecoveryRecommendation(
        ruleId: 'verified_trash_explanation',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.evidence,
        title: 'A system-trash item is available to review',
        message: context.restorableCandidateCount > 0
            ? 'The source reported an exact item in accessible system trash. Select an eligible result to request Android’s actual restore consent.'
            : 'The source reported an exact item in accessible system trash. Review its item-level eligibility before expecting a restore action.',
      );
    }
    return null;
  }

  static RecoveryRecommendation? _emptyResultGuidance(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (!context.hasScanResult ||
        !context.capabilitiesKnown ||
        context.capabilitiesLoading ||
        context.hasCapabilityError ||
        context.scanTerminalState != ScanTerminalState.completed ||
        context.hasRestoreReport ||
        context.scanInProgress ||
        context.candidates.candidateCount != 0 ||
        context.sourceOutcomes.isEmpty ||
        context.sourceOutcomes.any((outcome) =>
            outcome.status != SourceScanStatus.completed)) {
      return null;
    }
    if (capability.noSourcesRegistered) return null;
    final trashUnavailable = context.mediaStoreTrashSupported == false ||
        context.sourceOutcomes.any(
          (outcome) => const <String>{
            'trash_api_unavailable',
            'document_trash_api_unavailable',
            'document_trash_unsupported',
            'document_trash_partial_unsupported',
            'no_queryable_volumes',
            'collection_not_implemented',
          }.contains(outcome.detailCode),
        );
    if (trashUnavailable) {
      return const RecoveryRecommendation(
        ruleId: 'empty_system_trash_unavailable',
        priority: GuidancePriority.resultExplanation,
        tone: GuidanceTone.info,
        icon: GuidanceIcon.info,
        title: 'No validated files were found in checked sources',
        message:
            'The supported system-trash route was unavailable to this scan. Other completed accessible sources returned no candidates; this does not prove that no files remain in protected app-private locations, manufacturer-only bins or cloud/private backups.',
      );
    }
    final storageModel = androidStorageModelFor(context.sdkInt);
    final boundary = switch (storageModel) {
      AndroidStorageModel.legacySharedStorage =>
        'Android exposes only shared locations this app can actually read. ',
      AndroidStorageModel.scopedStorage =>
        'Android scoped-storage rules limit which locations an app can inspect. ',
      AndroidStorageModel.independentMediaPermissions =>
        'Photos, videos and audio use separate authorization on this Android version. ',
      AndroidStorageModel.selectedMediaMayBeAvailable =>
        'Android may provide selected-media access; only the access state reported for this device was used. ',
      AndroidStorageModel.unknown => '',
    };
    return RecoveryRecommendation(
      ruleId: 'empty_accessible_sources',
      priority: GuidancePriority.resultExplanation,
      tone: GuidanceTone.info,
      icon: GuidanceIcon.info,
      title: 'No validated candidates were found in checked sources',
      message:
          '${boundary}A completed scan does not prove deleted files are permanently gone or recoverable. This app cannot inspect protected app-private storage, manufacturer-only recycle bins or cloud/private backups. If relevant, check the original Gallery or Files app and your backup service independently.'
    );
  }

  static RecoveryRecommendation? _verifiedRestoreGuidance(RecoveryGuidanceContext context) {
    if (!context.hasRestoreReport || context.restore.restoredCount == 0 ||
        context.restore.unverifiedCount > 0 || context.restore.failedCount > 0 ||
        context.restore.skippedCount > 0 || context.restore.cancelledCount > 0 ||
        context.restore.verifiedCount != context.restore.restoredCount) {
      return null;
    }
    return RecoveryRecommendation(
      ruleId: 'restore_verified_success',
      priority: GuidancePriority.resultExplanation,
      tone: GuidanceTone.success,
      icon: GuidanceIcon.success,
      title: context.restore.restoredCount == 1
          ? 'One item was restored and verified'
          : '${context.restore.restoredCount} items were restored and verified',
      message:
          'The item-level result shows whether each file returned to its original location or was saved as a recovered copy. Open or share only where those secure actions are shown.',
    );
  }

  static RecoveryRecommendation? _selectedAccessEducation(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (context.scanInProgress ||
        context.capabilitiesLoading ||
        context.hasCapabilityError ||
        context.hasScanResult ||
        !capability.selectedMediaScope) {
      return null;
    }
    return const RecoveryRecommendation(
      ruleId: 'selected_media_before_scan',
      priority: GuidancePriority.authorization,
      tone: GuidanceTone.info,
      icon: GuidanceIcon.access,
      title: 'This scan will be limited to selected media',
      message:
          'Only the photos or videos you selected are accessible to this category scan. Other categories remain independent, and changing access does not guarantee recoverable files.',
      action: RecoveryGuidanceAction(
        kind: GuidanceActionKind.openSettings,
        label: 'Review access',
      ),
    );
  }

  static RecoveryRecommendation? _unavailableSourceGuidance(
    RecoveryGuidanceContext context,
    RecoveryCapabilityAssessment capability,
  ) {
    if (!context.hasScanResult ||
        !context.capabilitiesKnown ||
        context.capabilitiesLoading ||
        context.hasCapabilityError ||
        capability.hasUsableSource ||
        capability.noSourcesRegistered ||
        context.candidates.candidateCount > 0 || context.scanInProgress) {
      return null;
    }
    return const RecoveryRecommendation(
      ruleId: 'no_authorized_sources',
      priority: GuidancePriority.authorization,
      tone: GuidanceTone.warning,
      icon: GuidanceIcon.access,
      title: 'No source reported access for this scan',
      message:
          'The scan found no authorized recovery source to inspect. This does not establish that no files remain. Review access or choose another supported category.',
      action: RecoveryGuidanceAction(
        kind: GuidanceActionKind.openSettings,
        label: 'Review access',
      ),
    );
  }
}
