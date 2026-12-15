// Primary customer experience: photographic hero, compact device-access
// status, one prominent Recover Photos action, honest scan lifecycle, and
// found-photo candidates.
//
// Advanced controls (folder-scoped SAF grants, manual refresh, storage
// details) live in Settings; engineering detail (API levels, volume ids,
// session ids, raw codes) lives in the separate Engineering Diagnostics
// destination reached from Settings — never on this surface. With no
// recovery engines registered yet (Phase 1), a scan terminates immediately
// with an honest "under development" state; no fake progress, results, or
// percentages are ever shown.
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
              _candidatesSection(c),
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
    final color = terminalStateColor(state);
    final (title, body, icon) = switch (state) {
      ScanTerminalState.completed => (
          'Search complete',
          '${terminal.totalCandidates} ${_photoWord(terminal.totalCandidates)} found. '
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

  Widget _candidatesSection(ScanController c) {
    final eligibleCount = c.candidates
        .where((x) => x.restorationEligibility != RestorationEligibility.ineligible)
        .length;
    final report = c.lastRestoreReport;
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
        const SizedBox(height: AppSpacing.tightGap),
        SurfacePanel(
          padding: EdgeInsets.zero,
          child: Column(
            children: [
              for (var i = 0; i < c.candidates.length; i++) ...[
                if (i > 0) hairlineDivider,
                _candidateRow(c.candidates[i]),
              ],
            ],
          ),
        ),
        if (eligibleCount > 0 && !c.isScanning) ...[
          const SizedBox(height: AppSpacing.blockGap),
          SecondaryButton(
            label: c.restoreInFlight
                ? 'Restoring…'
                : 'Restore $eligibleCount ${_photoWord(eligibleCount)}',
            icon: Icons.restore_outlined,
            onPressed: c.restoreInFlight ? null : c.restoreListedCandidates,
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

  Widget _candidateRow(RecoveryCandidate candidate) {
    final (classLabel, classColor) = _classPresentation(candidate.recoveryClass);
    final meta = [
      _domainLabel(candidate.domain),
      _formatLabel(candidate.format),
      if (candidate.sizeBytes != null) _sizeLabel(candidate.sizeBytes!),
      if (candidate.widthPx != null)
        '${candidate.widthPx}×${candidate.heightPx}',
    ].join(' · ');
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
      child: Row(
        children: [
          Container(
            width: 44,
            height: 44,
            decoration: BoxDecoration(
              color: AppColors.surfaceRaised,
              borderRadius: AppRadius.smallBorder,
            ),
            child: const Icon(
              Icons.photo_outlined,
              size: 21,
              color: AppColors.textSecondary,
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  candidate.displayName ?? candidate.candidateId,
                  style: AppText.bodySmall,
                ),
                const SizedBox(height: 1),
                Text(meta, style: AppText.caption),
              ],
            ),
          ),
          const SizedBox(width: 10),
          StatusPill(
            label: classLabel,
            color: classColor,
            maxWidth: 150,
          ),
        ],
      ),
    );
  }

  (String, Color) _classPresentation(RecoveryClass cls) => switch (cls) {
        RecoveryClass.verifiedDeleted =>
          ('Confirmed in Trash', AppColors.success),
        RecoveryClass.possibleSurvivingCopy =>
          ('Copy found', AppColors.accent),
        RecoveryClass.cachedOrThumbnail =>
          ('Thumbnail copy', AppColors.warning),
        RecoveryClass.existingMedia => ('Existing photo', AppColors.neutral),
        RecoveryClass.invalidOrIrrelevant => ('Invalid', AppColors.error),
      };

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
