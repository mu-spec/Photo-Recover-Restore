// Primary customer experience: photographic hero, compact device-access
// status, one prominent Recover Photos action, honest scan lifecycle, and
// found-photo candidates.
//
// Advanced controls (folder-scoped SAF grants, manual refresh, storage
// details) live in Settings; engineering detail (API levels, volume ids,
// session ids, raw codes) lives in the separate Engineering Diagnostics
// destination reached from Settings — never on this surface.
//
// Results are genuine and labelled by evidence: Phase 2 rows are photos
// verified in the MediaStore system trash (IS_TRASHED evidence, restorable
// through the Android system confirmation with post-restore verification);
// Phase 3 rows are surviving copies (E3) or cache/thumbnail artifacts (E4)
// found by bounded file walks — labelled "Copy found" / "Thumbnail copy" /
// "Cache copy", never as confirmed deletions, and offered no restore action
// until a safe handler exists (Phase 8). Every row shows a real preview of
// its own bytes when readable. On Android versions without a system trash
// the scan honestly reports that limitation instead of inventing results.
// No fake progress, counts, previews, or success is ever shown.
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../components/app_components.dart';
import '../../domain/recovery_models.dart';
import '../../state/scan_controller.dart';
import '../../theme/app_theme.dart';
import '../../theme/design_tokens.dart';

class RecoveryScreen extends StatelessWidget {
  const RecoveryScreen({
    super.key,
    required this.controller,
    required this.onOpenSettings,
    required this.onOpenDiagnostics,
  });

  final ScanController controller;

  /// Header Settings entry (folder access, refresh, diagnostics route).
  final VoidCallback onOpenSettings;

  /// Contextual diagnostics route (e.g. terminal "View diagnostics").
  final VoidCallback onOpenDiagnostics;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: AnnotatedRegion<SystemUiOverlayStyle>(
        value: AppSystemBars.overlay,
        child: SafeArea(
          child: ListenableBuilder(
            listenable: controller,
            builder: (context, _) => _buildBody(context),
          ),
        ),
      ),
    );
  }

  Widget _buildBody(BuildContext context) {
    final c = controller;
    return Center(
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: AppSpacing.maxContentWidth),
        child: ListView(
          padding: const EdgeInsets.fromLTRB(
            AppSpacing.screenMargin,
            12,
            AppSpacing.screenMargin,
            24,
          ),
          children: [
            AppHeader(
              title: 'Photo Recovery',
              subtitle: 'Recover your deleted photos',
              onSettings: onOpenSettings,
            ),
            const SizedBox(height: 16),
            _heroArtwork(),
            const SizedBox(height: 20),
            if (c.hasError) ...[
              ErrorBanner(
                title: 'Couldn’t refresh device status',
                message:
                    'The recovery engine didn’t respond as expected. '
                    'Try again, or check Settings for diagnostics.',
                onRetry: c.refreshCapabilities,
              ),
              const SizedBox(height: 18),
            ],
            _accessSection(c),
            const SizedBox(height: 20),
            _scanSection(c),
            if (c.phase == ScanPhase.idle && c.terminal == null) ...[
              const SizedBox(height: 16),
              const EmptyState(
                icon: Icons.photo_library_outlined,
                title: 'No scan yet',
                message:
                    'Recoverable photos will appear here, '
                    'labelled exactly as found.',
              ),
            ],
            if (c.phase == ScanPhase.terminated && c.terminal != null) ...[
              const SizedBox(height: AppSpacing.blockGap),
              _terminalPanel(c),
            ],
            if (c.candidates.isNotEmpty) ...[
              const SizedBox(height: 20),
              _candidatesSection(context, c),
            ],
            const SizedBox(height: 14),
            const Text(
              'Offline only · Your photos never leave this device',
              style: AppText.caption,
              textAlign: TextAlign.center,
            ),
          ],
        ),
      ),
    );
  }

  // -- hero artwork -------------------------------------------------------------------

  /// Premium photographic hero: one professionally produced composite
  /// (see assets/hero/SOURCES.md for provenance and production notes) —
  /// graded, overlapping framed prints over a misty valley with the
  /// emerald recovery badge integrated into the main frame's corner.
  /// A single bundled image, so the framing, shadows and colour balance
  /// stay exactly as produced at every screen width. Purely decorative —
  /// excluded from semantics so screen readers go straight to the access
  /// status and the primary action.
  Widget _heroArtwork() {
    return Semantics(
      excludeSemantics: true,
      child: ClipRRect(
        borderRadius: AppRadius.largeBorder,
        child: AspectRatio(
          aspectRatio: 1600 / 833,
          child: Image.asset('assets/hero/hero_artwork.jpg', fit: BoxFit.cover),
        ),
      ),
    );
  }

  // -- device access --------------------------------------------------------------

  Widget _accessSection(ScanController c) {
    final access = _accessPresentation(c.photoAccess, c.capabilities != null);
    final showAllow = c.photoAccess == PhotoAccessState.denied ||
        c.photoAccess == PhotoAccessState.selectedAccess;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SectionHeader('Photo access'),
        const SizedBox(height: AppSpacing.tightGap),
        SurfacePanel(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 36,
                    height: 36,
                    decoration: BoxDecoration(
                      color: AppColors.surfaceRaised,
                      borderRadius: AppRadius.smallBorder,
                    ),
                    child: Icon(access.icon, size: 19, color: access.color),
                  ),
                  const SizedBox(width: 11),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(access.title, style: AppText.body),
                        const SizedBox(height: 1),
                        Text(access.meaning, style: AppText.secondary),
                      ],
                    ),
                  ),
                ],
              ),
              // Only the in-context permission request belongs here;
              // folder grants, refresh and storage details live in
              // Settings / Engineering Diagnostics.
              if (showAllow) ...[
                const SizedBox(height: 10),
                Align(
                  alignment: Alignment.centerLeft,
                  child: SecondaryButton(
                    label: 'Allow photo access',
                    icon: Icons.lock_open_outlined,
                    onPressed: c.requestPhotoAccess,
                  ),
                ),
              ],
            ],
          ),
        ),
      ],
    );
  }

  ({String title, String meaning, Color color, IconData icon})
      _accessPresentation(PhotoAccessState? state, bool loaded) {
    if (!loaded || state == null) {
      return (
        title: 'Checking photo access…',
        meaning: 'Reading the permissions granted to this app.',
        color: AppColors.neutral,
        icon: Icons.shield_outlined,
      );
    }
    return switch (state) {
      // Customer wording only — Android-specific terminology (legacy
      // grants, API levels) stays inside Engineering Diagnostics. States
      // describe photo access as granted, never as unrestricted device
      // storage access.
      PhotoAccessState.fullAccess => (
          title: 'Photo access enabled',
          meaning:
              'Full photo library access is on. '
              'Ready to search accessible photos.',
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      PhotoAccessState.legacyFullAccess => (
          title: 'Photo access enabled',
          meaning: 'Ready to search accessible photos.',
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      PhotoAccessState.selectedAccess => (
          title: 'Selected photos only',
          meaning: 'Only the photos you chose can be searched.',
          color: AppColors.warning,
          icon: Icons.photo_outlined,
        ),
      PhotoAccessState.denied => (
          title: 'Photo access denied',
          meaning: 'Recovery can’t search photos until access is allowed.',
          color: AppColors.error,
          icon: Icons.lock_outlined,
        ),
      PhotoAccessState.unsupported => (
          title: 'Photo access unavailable',
          meaning: 'Photo access isn’t available on this Android version.',
          color: AppColors.neutral,
          icon: Icons.info_outline,
        ),
    };
  }

  // -- scan ---------------------------------------------------------------------------

  Widget _scanSection(ScanController c) {
    final scanning = c.isScanning;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        PrimaryButton(
          label: 'Recover Photos',
          icon: Icons.search_outlined,
          busy: c.phase == ScanPhase.starting,
          onPressed: scanning ? null : () => c.startScan(),
        ),
        if (!scanning && _incompleteCoverage(c)) ...[
          const SizedBox(height: 10),
          SecondaryButton(
            label: 'Continue incomplete scan',
            icon: Icons.playlist_play_outlined,
            onPressed: () => c.startScan(continueIncomplete: true),
          ),
          const SizedBox(height: 6),
          const Text(
            'The last scan hit its safety limits before checking '
            'everything. Continuing resumes where it stopped instead '
            'of starting over.',
            style: AppText.secondary,
          ),
        ],
        if (scanning) ...[
          const SizedBox(height: 16),
          const Center(child: ScanProgressBar(active: true)),
          const SizedBox(height: 12),
          Center(
            child: Text(
              _phaseLine(c),
              style: AppText.bodySmall,
              textAlign: TextAlign.center,
            ),
          ),
          if (c.progressBySource.isNotEmpty) ...[
            const SizedBox(height: 8),
            for (final entry in c.progressBySource.entries.toList()
              ..sort((a, b) => a.key.compareTo(b.key)))
              Padding(
                padding: const EdgeInsets.only(bottom: 3),
                child: Row(
                  children: [
                    Container(
                      width: 6,
                      height: 6,
                      decoration: const BoxDecoration(
                        color: AppColors.accent,
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        '${entry.key} — '
                        '${entry.value.itemsScanned < 0 ? 'items unknown' : '${entry.value.itemsScanned} items'}'
                        ' · ${entry.value.candidatesFound} found',
                        style: AppText.numeric,
                      ),
                    ),
                  ],
                ),
              ),
          ],
          const SizedBox(height: 14),
          SizedBox(
            width: double.infinity,
            child: SecondaryButton(
              label: 'Stop scan',
              icon: Icons.cancel_outlined,
              color: AppColors.error,
              onPressed:
                  (c.phase == ScanPhase.running || c.phase == ScanPhase.starting)
                      ? c.cancelScan
                      : null,
            ),
          ),
        ],
      ],
    );
  }

  String _phaseLine(ScanController c) => switch (c.phase) {
        ScanPhase.starting => 'Starting scan…',
        ScanPhase.running => 'Scanning your device…',
        ScanPhase.cancelling => 'Cancelling…',
        _ => '',
      };

  Widget _terminalPanel(ScanController c) {
    final terminal = c.terminal!;
    final state = terminal.state;
    final isUnderDevelopment =
        state == ScanTerminalState.failed &&
            terminal.detailCode == 'no_sources_registered';
    if (isUnderDevelopment) {
      // Compact informational state for this build: plain hairline
      // surface, one honest sentence, no technical explanation and no
      // diagnostics control. Failure codes and scan details remain in
      // Engineering Diagnostics. This never implies recovery succeeded.
      return SurfacePanel(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              width: 36,
              height: 36,
              decoration: BoxDecoration(
                color: AppColors.surfaceRaised,
                borderRadius: AppRadius.smallBorder,
              ),
              child: const Icon(
                Icons.info_outline,
                size: 19,
                color: AppColors.textSecondary,
              ),
            ),
            const SizedBox(width: 11),
            const Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text('Recovery is under development', style: AppText.body),
                  SizedBox(height: 2),
                  Text(
                    'Recovery features are not available in this build yet.',
                    style: AppText.secondary,
                  ),
                ],
              ),
            ),
          ],
        ),
      );
    }
    if (state == ScanTerminalState.failed &&
        terminal.detailCode == 'no_sources_authorised') {
      // No authorised recovery source on this device. In Phase 2 that is
      // the Android < 11 case: the MediaStore system trash this build can
      // legitimately un-delete does not exist there. Stated plainly, with
      // no claim that the device can never recover photos by other means.
      return SurfacePanel(
        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              width: 36,
              height: 36,
              decoration: BoxDecoration(
                color: AppColors.surfaceRaised,
                borderRadius: AppRadius.smallBorder,
              ),
              child: const Icon(
                Icons.info_outline,
                size: 19,
                color: AppColors.textSecondary,
              ),
            ),
            const SizedBox(width: 11),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text('System trash isn’t available here', style: AppText.body),
                  const SizedBox(height: 2),
                  const Text(
                    'This Android version has no system photo trash to '
                    'restore from. Deleted photos in the trash can be '
                    'recovered on Android 11 and newer. Surviving-copy '
                    'and thumbnail search needs legacy storage access '
                    '(Android 12 or older) or a folder granted in '
                    'Settings.',
                    style: AppText.secondary,
                  ),
                  const SizedBox(height: 2),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextActionButton(
                      label: 'View diagnostics',
                      icon: Icons.tune_outlined,
                      onPressed: onOpenDiagnostics,
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      );
    }
    final color = terminalStateColor(state);
    final (title, body, icon) = switch (state) {
      ScanTerminalState.completed => (
          'Search complete',
          terminal.totalCandidates == 0
              ? (terminal.sources.any((s) => _walkSourceIds.contains(s.sourceId))
                  ? 'No deleted photos were found in the system trash, and '
                      'no surviving or thumbnail copies were found in '
                      'accessible storage.'
                  : 'No deleted photos were found in the system trash.')
              : '${terminal.totalCandidates} ${_photoWord(terminal.totalCandidates)} found. '
                  'Review the labelled results below.',
          Icons.check_circle_outline,
        ),
      ScanTerminalState.partial => (
          'Finished — with gaps',
          'Some areas couldn’t be searched. '
              '${terminal.totalCandidates} ${_photoWord(terminal.totalCandidates)} found; '
              'details are in Engineering diagnostics.',
          Icons.info_outline,
        ),
      ScanTerminalState.cancelled => (
          'Scan cancelled',
          c.candidates.isEmpty
              ? 'The scan was stopped before it finished.'
              : 'Stopped early — anything found so far is listed below.',
          Icons.cancel_outlined,
        ),
      ScanTerminalState.failed => (
          'Scan didn’t complete',
          'The scan stopped before finishing.',
          Icons.error_outline,
        ),
      ScanTerminalState.running => ('', '', Icons.info_outline),
    };
    return SurfacePanel(
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Icon(icon, size: 21, color: color),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(title, style: AppText.body),
                const SizedBox(height: 3),
                Text(body, style: AppText.secondary),
                const SizedBox(height: 2),
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextActionButton(
                    label: 'View diagnostics',
                    icon: Icons.tune_outlined,
                    onPressed: onOpenDiagnostics,
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  String _photoWord(int count) => count == 1 ? 'photo' : 'photos';

  // -- candidates ----------------------------------------------------------------------

  Widget _candidatesSection(BuildContext context, ScanController c) {
    final restorableCount = c.restorableCandidates.length;
    final selectedCount = c.selectedRestorable.length;
    final report = c.lastRestoreReport;
    final restoreCount = selectedCount > 0 ? selectedCount : restorableCount;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        SectionHeader(
          'Found photos',
          trailing: StatusPill(
            label: '${c.candidates.length} found',
            color: AppColors.accent,
            maxWidth: 140,
          ),
        ),
        if (restorableCount > 0 && !c.isScanning) ...[
          const SizedBox(height: AppSpacing.tightGap),
          Wrap(
            spacing: 12,
            runSpacing: 6,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              TextActionButton(
                label: 'Select all',
                icon: Icons.check_circle_outline,
                onPressed: c.selectAllRestorable,
              ),
              if (selectedCount > 0)
                Text(
                  '$selectedCount selected',
                  style: AppText.caption,
                ),
            ],
          ),
        ],
        const SizedBox(height: AppSpacing.tightGap),
        SurfacePanel(
          padding: EdgeInsets.zero,
          child: Column(
            children: [
              for (var i = 0; i < c.candidates.length; i++) ...[
                if (i > 0) hairlineDivider,
                _candidateRow(context, c, c.candidates[i]),
              ],
            ],
          ),
        ),
        if (restoreCount > 0 && !c.isScanning) ...[
          const SizedBox(height: AppSpacing.blockGap),
          SecondaryButton(
            label: c.restoreInFlight
                ? 'Restoring…'
                : selectedCount > 0
                    ? 'Restore $selectedCount ${_photoWord(selectedCount)} selected'
                    : 'Restore $restorableCount ${_photoWord(restorableCount)}',
            icon: Icons.restore_outlined,
            onPressed: c.restoreInFlight
                ? null
                : () {
                    if (selectedCount > 0) {
                      c.restoreCandidateIds(
                        c.selectedRestorable
                            .map((x) => x.candidateId)
                            .toList(),
                      );
                    } else {
                      c.restoreListedCandidates();
                    }
                  },
          ),
        ],
        if (report != null) ...[
          const SizedBox(height: 10),
          Text(
            'Last restore: ${report.restoredCount} restored · '
            '${report.failedCount} failed · ${report.skippedCount} skipped',
            style: AppText.secondary,
          ),
        ],
      ],
    );
  }

  Widget _candidateRow(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final (classLabel, classColor) = _classPresentationFor(candidate);
    final meta = [
      _domainLabel(candidate.domain),
      if (candidate.locatorKind == LocatorKind.embeddedInContainer)
        'Embedded',
      _formatLabel(candidate.format),
      if (candidate.sizeBytes != null) _sizeLabel(candidate.sizeBytes!),
      if (candidate.widthPx != null)
        '${candidate.widthPx}×${candidate.heightPx}',
    ].join(' · ');
    final restoreOutcome = c.restoreResultFor(candidate.candidateId);
    final isRestored = restoreOutcome?.status == RestorationStatus.restored;
    final restorable = c.restorableCandidates
        .any((x) => x.candidateId == candidate.candidateId);
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _previewThumb(context, c, candidate),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(displayTitle, style: AppText.bodySmall),
                const SizedBox(height: 1),
                Text(meta, style: AppText.caption),
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.identicalActiveCopyExists) ...[
                  const SizedBox(height: 2),
                  Text(
                    'A copy is still in your gallery',
                    style: AppText.caption.copyWith(color: AppColors.accent),
                  ),
                ],
                if (candidate.trashExpiresAtEpochMs != null) ...[
                  const SizedBox(height: 2),
                  Text(
                    'In trash until ${_expiryLabel(candidate.trashExpiresAtEpochMs!)}',
                    style: AppText.caption.copyWith(
                      color: AppColors.gold.withValues(alpha: 0.85),
                    ),
                  ),
                ],
                if (restoreOutcome != null) ...[
                  const SizedBox(height: 3),
                  _restoreOutcomeLine(restoreOutcome),
                ],
              ],
            ),
          ),
          const SizedBox(width: 10),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              StatusPill(
                label: classLabel,
                color: classColor,
                maxWidth: 150,
              ),
              const SizedBox(height: 6),
              if (isRestored)
                const Icon(
                  Icons.check_circle_outline,
                  size: 20,
                  color: AppColors.success,
                )
              else if (restorable)
                _selectionToggle(c, candidate, displayTitle),
            ],
          ),
        ],
      ),
    );
  }

  /// Genuine preview: the candidate's own bytes, bounded by the native
  /// generator. Loading and unavailable states are honest tiles — never a
  /// stock or decorative substitute image.
  Widget _previewThumb(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    return Semantics(
      button: true,
      label: 'View photo details: $displayTitle',
      child: InkWell(
        borderRadius: AppRadius.smallBorder,
        onTap: () => _showCandidateDetails(context, c, candidate),
        child: Container(
          width: 56,
          height: 56,
          decoration: BoxDecoration(
            color: AppColors.surfaceRaised,
            borderRadius: AppRadius.smallBorder,
          ),
          child: ClipRRect(
            borderRadius: AppRadius.smallBorder,
            child: FutureBuilder<CandidatePreview>(
              future: c.previewFor(candidate.candidateId),
              builder: (context, snapshot) {
                final preview = snapshot.data;
                if (preview != null &&
                    preview.available &&
                    preview.filePath != null) {
                  return Image.file(
                    File(preview.filePath!),
                    width: 56,
                    height: 56,
                    fit: BoxFit.cover,
                    errorBuilder: (context, error, stackTrace) =>
                        _unavailablePreviewIcon(),
                  );
                }
                if (snapshot.connectionState == ConnectionState.waiting &&
                    preview == null) {
                  return const Center(
                    child: SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    ),
                  );
                }
                return _unavailablePreviewIcon();
              },
            ),
          ),
        ),
      ),
    );
  }

  Widget _unavailablePreviewIcon() {
    return const Center(
      child: Icon(
        Icons.broken_image_outlined,
        size: 22,
        color: AppColors.textMuted,
      ),
    );
  }

  Widget _selectionToggle(
    ScanController c,
    RecoveryCandidate candidate,
    String displayTitle,
  ) {
    final selected = c.isSelected(candidate.candidateId);
    return Semantics(
      button: true,
      selected: selected,
      label: selected
          ? 'Deselect $displayTitle'
          : 'Select $displayTitle for restore',
      child: InkWell(
        borderRadius: AppRadius.pillBorder,
        onTap: () => c.toggleSelection(candidate.candidateId),
        child: Container(
          width: 48,
          height: 48,
          alignment: Alignment.center,
          child: Container(
            width: 24,
            height: 24,
            decoration: BoxDecoration(
              color: selected ? AppColors.primary : Colors.transparent,
              border: Border.all(
                color: selected ? AppColors.primary : AppColors.borderStrong,
                width: 1.5,
              ),
              borderRadius: BorderRadius.circular(6),
            ),
            child: selected
                ? const Icon(Icons.check, size: 15, color: AppColors.onPrimary)
                : null,
          ),
        ),
      ),
    );
  }

  Widget _restoreOutcomeLine(RestoreItemResult outcome) {
    final (text, color, icon) = switch (outcome.status) {
      RestorationStatus.restored => (
          'Restored to your gallery',
          AppColors.success,
          Icons.check_circle_outline,
        ),
      RestorationStatus.failed => (
          'Restore failed — ${_failureWords(outcome.failureReason)}',
          AppColors.error,
          Icons.error_outline,
        ),
      RestorationStatus.skipped => (
          outcome.failureReason == FailureReason.permissionDenied
              ? 'Restore cancelled'
              : 'Restore skipped — ${_failureWords(outcome.failureReason)}',
          AppColors.warning,
          Icons.info_outline,
        ),
      RestorationStatus.notRestored => (
          'Not restored',
          AppColors.textMuted,
          Icons.info_outline,
        ),
    };
    return Row(
      mainAxisSize: MainAxisSize.min,
      children: [
        Icon(icon, size: 14, color: color),
        const SizedBox(width: 5),
        Flexible(child: Text(text, style: AppText.caption.copyWith(color: color))),
      ],
    );
  }

  String _failureWords(FailureReason reason) => switch (reason) {
        FailureReason.none => 'unknown reason',
        FailureReason.permissionDenied => 'permission needed',
        FailureReason.volumeUnmounted => 'storage unavailable',
        FailureReason.sourceFailed => 'recovery error',
        FailureReason.invalidImage => 'photo couldn’t be read',
        FailureReason.decodeFailed => 'photo couldn’t be read',
        FailureReason.ioError => 'storage error',
        FailureReason.staleCandidate => 'no longer in the trash',
        FailureReason.hashMismatch => 'photo changed',
        FailureReason.userCancelled => 'cancelled',
        FailureReason.restorationUnavailable => 'restore unavailable',
        FailureReason.unknown => 'unknown reason',
      };

  String _expiryLabel(int epochMs) {
    const months = [
      'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
      'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
    ];
    final date = DateTime.fromMillisecondsSinceEpoch(
      epochMs,
      isUtc: true,
    ).toLocal();
    return '${date.day} ${months[date.month - 1]} ${date.year}';
  }

  void _showCandidateDetails(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final restoreOutcome = c.restoreResultFor(candidate.candidateId);
    showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.surface,
      builder: (sheetContext) {
        return SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 20),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  candidate.displayName ?? 'Photo details',
                  style: AppText.title,
                ),
                const SizedBox(height: 12),
                Semantics(
                  label: 'Preview of ${candidate.displayName ?? candidate.candidateId}',
                  child: ClipRRect(
                    borderRadius: AppRadius.mediumBorder,
                    child: FutureBuilder<CandidatePreview>(
                      future: c.previewFor(candidate.candidateId),
                      builder: (context, snapshot) {
                        final preview = snapshot.data;
                        if (preview != null &&
                            preview.available &&
                            preview.filePath != null) {
                          return Image.file(
                            File(preview.filePath!),
                            fit: BoxFit.contain,
                            errorBuilder: (context, error, stackTrace) =>
                                _detailsUnavailable(),
                          );
                        }
                        return _detailsUnavailable();
                      },
                    ),
                  ),
                ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 16,
                  runSpacing: 6,
                  children: [
                    _fact('Type', _formatLabel(candidate.format)),
                    _fact('Where', _domainLabel(candidate.domain)),
                    if (candidate.locatorKind ==
                        LocatorKind.embeddedInContainer)
                      _fact('Recovered from', 'Inside another file'),
                    if (candidate.sizeBytes != null)
                      _fact('Size', _sizeLabel(candidate.sizeBytes!)),
                    if (candidate.widthPx != null)
                      _fact(
                        'Dimensions',
                        '${candidate.widthPx}×${candidate.heightPx}',
                      ),
                    if (candidate.trashExpiresAtEpochMs != null)
                      _fact(
                        'In trash until',
                        _expiryLabel(candidate.trashExpiresAtEpochMs!),
                      ),
                  ],
                ),
                const SizedBox(height: 10),
                Text(
                  _evidenceDescription(candidate),
                  style: AppText.secondary,
                ),
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.identicalActiveCopyExists) ...[
                  const SizedBox(height: 6),
                  Text(
                    'An identical copy is still in your gallery.',
                    style: AppText.secondary,
                  ),
                ],
                if (restoreOutcome != null) ...[
                  const SizedBox(height: 10),
                  _restoreOutcomeLine(restoreOutcome),
                ],
                const SizedBox(height: 14),
                Align(
                  alignment: Alignment.centerRight,
                  child: TextActionButton(
                    label: 'Close',
                    icon: Icons.close,
                    onPressed: () => Navigator.of(sheetContext).pop(),
                  ),
                ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _detailsUnavailable() {
    return Container(
      height: 160,
      color: AppColors.surfaceRaised,
      alignment: Alignment.center,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          const Icon(
            Icons.broken_image_outlined,
            size: 30,
            color: AppColors.textMuted,
          ),
          const SizedBox(height: 8),
          Text('Preview unavailable', style: AppText.secondary),
        ],
      ),
    );
  }

  Widget _fact(String label, String value) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(label.toUpperCase(), style: AppText.caption),
        const SizedBox(height: 1),
        Text(value, style: AppText.bodySmall),
      ],
    );
  }

  (String, Color) _classPresentationFor(RecoveryCandidate candidate) =>
      switch (candidate.recoveryClass) {
        RecoveryClass.verifiedDeleted =>
          ('Confirmed in Trash', AppColors.success),
        RecoveryClass.possibleSurvivingCopy =>
          ('Copy found', AppColors.accent),
        // Phase 3: cache/thumbnail artifacts carry their true measured
        // quality. A reduced-size copy is labelled a thumbnail; a
        // full-size cache copy is labelled a cache copy. Never both.
        RecoveryClass.cachedOrThumbnail => candidate.qualityClass ==
                QualityClass.thumbnailSize
            ? ('Thumbnail copy', AppColors.warning)
            : ('Cache copy', AppColors.warning),
        RecoveryClass.existingMedia => ('Existing photo', AppColors.neutral),
        RecoveryClass.invalidOrIrrelevant => ('Invalid', AppColors.error),
      };

  /// Phase 3/4 walk + carving source ids (mirror the Kotlin engine).
  /// Used only to word the empty-result summary honestly when file
  /// walks or container carving actually ran.
  static const Set<String> _walkSourceIds = {
    'hidden_survivor_walk_images',
    'thumbnail_store_walk_images',
    'cache_survivor_walk_images',
    'binary_artifact_carving_images',
  };

  /// Evidence-tier description for the details sheet. E1/E2 keep their
  /// confirmed-deletion wording; E3/E4 walk discoveries state plainly
  /// that deletion was NOT confirmed — a hidden name, a `.nomedia` file
  /// or a missing gallery entry is not proof a photo was deleted.
  String _evidenceDescription(RecoveryCandidate candidate) =>
      switch (candidate.evidenceTier) {
        EvidenceTier.e1MediaStoreTrashed =>
          'Confirmed in the system trash. '
              'Restoring puts this exact photo back where it was.',
        EvidenceTier.e2OemBin =>
          'Found in a system recovery bin. '
              'Restoring puts this exact photo back where it was.',
        EvidenceTier.e3SurvivingCopy =>
          'A surviving copy of an image found in storage. It was not '
              'confirmed as deleted — it may be a remaining copy of a '
              'photo.',
        EvidenceTier.e4ThumbnailQuality =>
          candidate.qualityClass == QualityClass.thumbnailSize
              ? 'A smaller thumbnail copy found in a cache or thumbnail '
                  'store. This is a reduced-size copy, not the original '
                  'photo.'
              : 'A copy found in a cache or thumbnail store, shown at '
                  'its measured size.',
        EvidenceTier.none => 'Found in storage. Deletion was not confirmed.',
      };

  /// True when the last terminal explicitly reports budget-truncated
  /// coverage (Phase 4): a continuation scan can resume those walks.
  /// Never inferred from candidate counts or elapsed time.
  bool _incompleteCoverage(ScanController c) {
    final terminal = c.terminal;
    if (terminal == null) return false;
    if (terminal.detailCode == 'walk_budget_reached') return true;
    return terminal.sources.any(
      (o) => o.detailCode == 'walk_budget_reached',
    );
  }

  String _domainLabel(SourceDomain domain) => switch (domain) {
        SourceDomain.galleryCamera => 'Gallery',
        SourceDomain.downloadsSaved => 'Downloads',
        SourceDomain.screenshots => 'Screenshots',
        SourceDomain.messagingShared => 'Messaging',
        SourceDomain.cacheThumbnails => 'Caches',
        SourceDomain.sdCardOtherStorage => 'SD card',
        SourceDomain.unknownSource => 'Unknown',
      };

  String _formatLabel(ImageFormat format) => switch (format) {
        ImageFormat.jpeg => 'JPEG',
        ImageFormat.png => 'PNG',
        ImageFormat.webp => 'WebP',
        ImageFormat.heif => 'HEIF',
        ImageFormat.avif => 'AVIF',
        ImageFormat.gif => 'GIF',
        ImageFormat.unknown => 'Photo',
      };

  String _sizeLabel(int bytes) {
    if (bytes < 1024) return '$bytes B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KiB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(2)} MiB';
  }

}
