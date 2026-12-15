// Primary customer experience: device access status, one prominent
// Recover Photos action, honest scan lifecycle, and found-photo candidates.
//
// Engineering detail (API levels, volume ids, session ids, raw codes) lives
// in the separate Engineering Diagnostics destination — never on this
// surface. With no recovery engines registered yet (Phase 1), a scan
// terminates immediately with an honest "under development" state; no fake
// progress, results, or percentages are ever shown.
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
    required this.onOpenDiagnostics,
  });

  final ScanController controller;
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
            14,
            AppSpacing.screenMargin,
            28,
          ),
          children: [
            AppHeader(
              title: 'Photo Recovery',
              subtitle: 'Find deleted photos still recoverable on this device',
              onDiagnostics: onOpenDiagnostics,
            ),
            const SizedBox(height: AppSpacing.sectionGap),
            if (c.hasError) ...[
              ErrorBanner(
                title: 'Couldn’t refresh device status',
                message:
                    'The recovery engine didn’t respond as expected. '
                    'Try again, or open Engineering diagnostics for details.',
                onRetry: c.refreshCapabilities,
              ),
              const SizedBox(height: AppSpacing.sectionGap),
            ],
            _accessSection(c),
            const SizedBox(height: AppSpacing.sectionGap),
            _scanSection(c),
            if (c.phase == ScanPhase.idle && c.terminal == null) ...[
              const SizedBox(height: AppSpacing.sectionGap),
              const EmptyState(
                icon: Icons.photo_library_outlined,
                title: 'No scan yet',
                message:
                    'When you tap Recover Photos, anything recoverable '
                    'will appear here — labelled exactly as found.',
              ),
            ],
            if (c.phase == ScanPhase.terminated && c.terminal != null) ...[
              const SizedBox(height: AppSpacing.blockGap),
              _terminalPanel(c),
            ],
            if (c.candidates.isNotEmpty) ...[
              const SizedBox(height: AppSpacing.sectionGap),
              _candidatesSection(c),
            ],
            const SizedBox(height: AppSpacing.sectionGap),
            _diagnosticsLink(),
            const SizedBox(height: 18),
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

  // -- device access --------------------------------------------------------------

  Widget _accessSection(ScanController c) {
    final access = _accessPresentation(c.photoAccess, c.capabilities != null);
    final showAllow = c.photoAccess == PhotoAccessState.denied ||
        c.photoAccess == PhotoAccessState.selectedAccess;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SectionHeader('Device access'),
        const SizedBox(height: AppSpacing.tightGap),
        SurfacePanel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 38,
                    height: 38,
                    decoration: BoxDecoration(
                      color: AppColors.surfaceRaised,
                      borderRadius: AppRadius.smallBorder,
                    ),
                    child: Icon(access.icon, size: 20, color: access.color),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(access.title, style: AppText.body),
                        const SizedBox(height: 2),
                        Text(access.meaning, style: AppText.secondary),
                      ],
                    ),
                  ),
                  const SizedBox(width: 10),
                  StatusPill(label: access.pill, color: access.color),
                ],
              ),
              const SizedBox(height: 12),
              hairlineDivider,
              const SizedBox(height: 10),
              Row(
                children: [
                  const Icon(
                    Icons.storage_outlined,
                    size: 16,
                    color: AppColors.textSecondary,
                  ),
                  const SizedBox(width: 8),
                  Expanded(child: Text(_storageSummary(c), style: AppText.secondary)),
                ],
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 4,
                children: [
                  if (showAllow)
                    TextActionButton(
                      label: 'Allow photo access',
                      icon: Icons.lock_open_outlined,
                      onPressed: c.requestPhotoAccess,
                    ),
                  TextActionButton(
                    label: 'Grant folder access',
                    icon: Icons.folder_open_outlined,
                    onPressed: c.requestSafAccess,
                  ),
                  TextActionButton(
                    label: 'Refresh',
                    icon: Icons.refresh,
                    onPressed: c.capabilitiesLoading ? null : c.refreshCapabilities,
                    color: AppColors.textSecondary,
                  ),
                ],
              ),
            ],
          ),
        ),
      ],
    );
  }

  ({String title, String meaning, String pill, Color color, IconData icon})
      _accessPresentation(PhotoAccessState? state, bool loaded) {
    if (!loaded || state == null) {
      return (
        title: 'Checking device access…',
        meaning: 'Reading the permissions granted to this app.',
        pill: 'Checking',
        color: AppColors.neutral,
        icon: Icons.shield_outlined,
      );
    }
    return switch (state) {
      PhotoAccessState.fullAccess => (
          title: 'Full photo access',
          meaning: 'All photos on this device can be searched.',
          pill: 'Full',
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      PhotoAccessState.legacyFullAccess => (
          title: 'Legacy photo access',
          meaning: 'This Android version grants full library access.',
          pill: 'Full',
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      PhotoAccessState.selectedAccess => (
          title: 'Selected photos only',
          meaning:
              'Only the photos you chose can be searched. '
              'You can allow full access anytime.',
          pill: 'Limited',
          color: AppColors.warning,
          icon: Icons.photo_outlined,
        ),
      PhotoAccessState.denied => (
          title: 'Photo access denied',
          meaning: 'Allow photo access so recovery can search your library.',
          pill: 'Denied',
          color: AppColors.error,
          icon: Icons.lock_outlined,
        ),
      PhotoAccessState.unsupported => (
          title: 'Not supported here',
          meaning: 'This Android version can’t grant photo access this way.',
          pill: 'Unsupported',
          color: AppColors.neutral,
          icon: Icons.info_outline,
        ),
    };
  }

  String _storageSummary(ScanController c) {
    VolumeInfo? primary;
    var sdMounted = false;
    for (final volume in c.volumes) {
      if (volume.isPrimary) primary = volume;
      if (volume.isRemovable &&
          (volume.state == VolumeState.mounted ||
              volume.state == VolumeState.mountedReadOnly)) {
        sdMounted = true;
      }
    }
    if (primary == null) {
      return c.capabilitiesLoading
          ? 'Checking storage…'
          : 'Storage details unavailable';
    }
    final internal = switch (primary.state) {
      VolumeState.mounted => 'Internal storage available',
      VolumeState.mountedReadOnly => 'Internal storage (read-only)',
      VolumeState.unmounted => 'Internal storage not mounted',
      VolumeState.removed => 'Internal storage removed',
      VolumeState.checking => 'Checking storage…',
      VolumeState.unknown => 'Internal storage status unknown',
    };
    return sdMounted ? '$internal · SD card mounted' : internal;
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
          const ScanProgressBar(active: true),
          const SizedBox(height: 10),
          Text(_phaseLine(c), style: AppText.bodySmall),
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
                        style: AppText.secondary,
                      ),
                    ),
                  ],
                ),
              ),
          ],
          const SizedBox(height: 12),
          SecondaryButton(
            label: 'Stop scan',
            icon: Icons.cancel_outlined,
            color: AppColors.error,
            onPressed:
                (c.phase == ScanPhase.running || c.phase == ScanPhase.starting)
                    ? c.cancelScan
                    : null,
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
    final color = isUnderDevelopment
        ? AppColors.warning
        : terminalStateColor(state);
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
      ScanTerminalState.failed => isUnderDevelopment
          ? (
              'Recovery is under development',
              'The recovery engines aren’t part of this build yet, so no '
                  'photos were searched. This is expected at this stage: '
                  'the foundations are in place and verified.',
              Icons.info_outline,
            )
          : (
              'Scan didn’t complete',
              'The scan stopped before finishing. Full details are in '
                  'Engineering diagnostics.',
              Icons.error_outline,
            ),
      ScanTerminalState.running => ('', '', Icons.info_outline),
    };
    return SurfacePanel(
      borderColor: color.withValues(alpha: 0.55),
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
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 1),
                Text(
                  meta,
                  style: AppText.caption,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          const SizedBox(width: 10),
          StatusPill(label: classLabel, color: classColor),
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

  // -- diagnostics link ------------------------------------------------------------------

  Widget _diagnosticsLink() {
    return Semantics(
      button: true,
      label: 'Engineering diagnostics',
      child: InkWell(
        onTap: onOpenDiagnostics,
        borderRadius: AppRadius.largeBorder,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 13),
          decoration: BoxDecoration(
            borderRadius: AppRadius.largeBorder,
            border: Border.all(color: AppColors.border),
          ),
          child: const Row(
            children: [
              Icon(
                Icons.analytics_outlined,
                size: 19,
                color: AppColors.textSecondary,
              ),
              SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Text('Engineering diagnostics', style: AppText.bodySmall),
                    Text(
                      'API level, storage volumes, session details',
                      style: AppText.caption,
                    ),
                  ],
                ),
              ),
              Icon(
                Icons.chevron_right,
                size: 19,
                color: AppColors.textMuted,
              ),
            ],
          ),
        ),
      ),
    );
  }
}
