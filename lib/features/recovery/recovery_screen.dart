// Primary customer experience: photographic hero, compact per-category
// device-access status (photos / videos / audio independently), one
// prominent Recover All Files action plus one entry per implemented
// category, honest scan lifecycle, category-filterable results, and
// found-file candidates. Audio playback is user-initiated only.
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
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../assistant/recovery_assistant.dart';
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
    // Phase 9 (§21): the page is a sliver composition so the candidate
    // list builds lazily (SliverList.builder) instead of constructing
    // every row up-front — thousands of results stay scrollable without
    // jank-spikes or a full widget tree for off-screen rows. Header and
    // footer sections keep their previous box layout and styling.
    return CustomScrollView(
      key: const ValueKey<String>('recovery-screen-scroll'),
      slivers: [
        SliverPadding(
          padding: EdgeInsets.fromLTRB(
            AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
            AppSpacing.x3,
            AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
            AppSpacing.x6,
          ),
          sliver: SliverMainAxisGroup(
            slivers: [
              SliverToBoxAdapter(
                child: Center(
                  child: ConstrainedBox(
                    constraints: BoxConstraints(
                        maxWidth: AppLayout.contentWidthFor(
                          MediaQuery.sizeOf(context).width,
                        ),
                      ),
                    child: Column(
                      children: [
                        AppHeader(
                          title: 'All File Recovery',
                          subtitle: 'Review accessible files and restore eligible copies',
                          onSettings: onOpenSettings,
                        ),
                        const SizedBox(height: 16),
                        _heroArtwork(),
                        const SizedBox(height: AppSpacing.blockGap),
                        if (c.hasError) ...[
                          ErrorBanner(
                            title: 'Couldn’t verify current access',
                            message: 'Retry the status check in Settings.',
                            onRetry: c.refreshCapabilities,
                          ),
                          const SizedBox(height: 12),
                        ],
                        _scanSection(context, c),
                        if (c.phase == ScanPhase.terminated &&
                            c.terminal != null) ...[
                          const SizedBox(height: AppSpacing.blockGap),
                          _terminalPanel(c),
                        ],
                      ],
                    ),
                  ),
                ),
              ),
              if (c.candidates.isNotEmpty)
                SliverConstrainedCrossAxis(
                  maxExtent: AppLayout.contentWidthFor(
                    MediaQuery.sizeOf(context).width,
                  ),
                  sliver: SliverMainAxisGroup(
                    slivers: _candidateSlivers(context, c),
                  ),
                ),
              SliverToBoxAdapter(
                child: Center(
                  child: ConstrainedBox(
                    constraints: BoxConstraints(
                      maxWidth: AppLayout.contentWidthFor(
                        MediaQuery.sizeOf(context).width,
                      ),
                    ),
                    child: Padding(
                      padding: const EdgeInsets.only(top: AppSpacing.sectionGap),
                      child: _accessSection(c),
                    ),
                  ),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }

  // -- hero artwork -------------------------------------------------------------------

  /// Retained licensed photographic hero (see assets/hero/SOURCES.md):
  /// overlapping landscape prints and a recovery mark. The artwork itself
  /// is photo-led; the adjacent copy and category actions establish the
  /// universal-file scope without adding floating decorative icons.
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
          aspectRatio: 2.35,
          child: Image.asset(
            'assets/hero/hero_artwork.jpg',
            fit: BoxFit.cover,
            errorBuilder: (context, error, stackTrace) => const ColoredBox(
              color: AppColors.surfaceRaised,
              child: Center(
                child: Icon(RecoveryIcons.restore, color: AppColors.accent, size: 40),
              ),
            ),
          ),
        ),
      ),
    );
  }

  // -- device access --------------------------------------------------------------

  Widget _accessSection(ScanController c) {
    final loaded = c.capabilities != null;
    final photo = _accessPresentation(
      c.photoAccess,
      loaded,
      checking: c.capabilitiesLoading,
      failed: c.hasCapabilityError,
    );
    final video = _mediaAccessPresentation(
      c.videoAccess,
      loaded,
      checking: c.capabilitiesLoading,
      failed: c.hasCapabilityError,
      checkingTitle: 'Checking video access…',
      deniedTitle: 'Video access denied',
      deniedMeaning: 'Recovery can’t search videos until access is allowed.',
      selectedTitle: 'Selected videos only',
      selectedMeaning: 'Only the videos you chose can be searched.',
      selectedIcon: RecoveryIcons.video,
      fullTitle: 'Video access enabled',
      fullMeaning:
          'Full video library access is on. '
          'Ready to search accessible videos.',
      legacyMeaning: 'Ready to search accessible videos.',
      unsupportedTitle: 'Video access unavailable',
      unsupportedMeaning:
          'Video access isn’t available on this Android version.',
    );
    final audio = _mediaAccessPresentation(
      c.audioAccess,
      loaded,
      checking: c.capabilitiesLoading,
      failed: c.hasCapabilityError,
      checkingTitle: 'Checking audio access…',
      deniedTitle: 'Audio access denied',
      deniedMeaning: 'Recovery can’t search audio until access is allowed.',
      selectedTitle: 'Selected audio only',
      selectedMeaning: 'Only the audio you chose can be searched.',
      selectedIcon: RecoveryIcons.audio,
      fullTitle: 'Audio access enabled',
      fullMeaning:
          'Full audio library access is on. '
          'Ready to search accessible audio.',
      legacyMeaning: 'Ready to search accessible audio.',
      unsupportedTitle: 'Audio access unavailable',
      unsupportedMeaning:
          'Audio access isn’t available on this Android version.',
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SectionHeader('Device access'),
        const SizedBox(height: AppSpacing.tightGap),
        SurfacePanel(
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x3, vertical: AppSpacing.x3),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              _accessRow(
                presentation: photo,
                onAllow: (c.photoAccess == PhotoAccessState.denied ||
                        c.photoAccess == PhotoAccessState.selectedAccess)
                    ? () =>
                        c.requestAccessForScopes(const [ScanScope.photo])
                    : null,
                allowLabel: c.photoAccess == PhotoAccessState.selectedAccess
                    ? 'Change photo selection'
                    : 'Allow photo access',
              ),
              const SizedBox(height: 12),
              _accessRow(
                presentation: video,
                onAllow: (c.videoAccess == MediaAccessState.denied ||
                        c.videoAccess == MediaAccessState.selectedAccess)
                    ? () =>
                        c.requestAccessForScopes(const [ScanScope.video])
                    : null,
                allowLabel: c.videoAccess == MediaAccessState.selectedAccess
                    ? 'Change video selection'
                    : 'Allow video access',
              ),
              const SizedBox(height: 12),
              _accessRow(
                presentation: audio,
                onAllow: (c.audioAccess == MediaAccessState.denied ||
                        c.audioAccess == MediaAccessState.selectedAccess)
                    ? () =>
                        c.requestAccessForScopes(const [ScanScope.audio])
                    : null,
                allowLabel: c.audioAccess == MediaAccessState.selectedAccess
                    ? 'Change audio selection'
                    : 'Allow audio access',
              ),
              const SizedBox(height: 12),
              _accessRow(
                presentation: _documentAccessPresentation(c),
                onAllow: onOpenSettings,
                allowLabel: 'Grant folders',
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _accessRow({
    required ({String title, String meaning, Color color, IconData icon})
        presentation,
    required VoidCallback? onAllow,
    required String allowLabel,
  }) {
    return PermissionAccessRow(
      icon: presentation.icon,
      title: presentation.title,
      description: presentation.meaning,
      tone: presentation.color,
      actionLabel: onAllow == null ? null : allowLabel,
      onAction: onAllow,
    );
  }

  ({String title, String meaning, Color color, IconData icon})
      _mediaAccessPresentation(
    MediaAccessState? state,
    bool loaded, {
    required bool checking,
    required bool failed,
    required String checkingTitle,
    required String deniedTitle,
    required String deniedMeaning,
    required String selectedTitle,
    required String selectedMeaning,
    required IconData selectedIcon,
    required String fullTitle,
    required String fullMeaning,
    required String legacyMeaning,
    required String unsupportedTitle,
    required String unsupportedMeaning,
  }) {
    if (!loaded || state == null) {
      return (
        title: checking
            ? checkingTitle
            : failed
                ? 'Access status unverified'
                : 'Access not checked',
        meaning: checking
            ? 'Reading the permissions granted to this app.'
            : 'Android did not confirm the current permission state.',
        color: AppColors.neutral,
        icon: Icons.shield_outlined,
      );
    }
    return switch (state) {
      MediaAccessState.fullAccess => (
          title: fullTitle,
          meaning: fullMeaning,
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      MediaAccessState.legacyFullAccess => (
          title: fullTitle,
          meaning: legacyMeaning,
          color: AppColors.success,
          icon: Icons.shield_outlined,
        ),
      MediaAccessState.selectedAccess => (
          title: selectedTitle,
          meaning: selectedMeaning,
          color: AppColors.warning,
          icon: selectedIcon,
        ),
      MediaAccessState.denied => (
          title: deniedTitle,
          meaning: deniedMeaning,
          color: AppColors.error,
          icon: Icons.lock_outlined,
        ),
      MediaAccessState.unsupported => (
          title: unsupportedTitle,
          meaning: unsupportedMeaning,
          color: AppColors.neutral,
          icon: Icons.info_outline,
        ),
    };
  }

  // -- scan ---------------------------------------------------------------------------

  Widget _scanSection(BuildContext context, ScanController c) {
    final scanning = c.isScanning;
    final guidance = const RecoveryGuidanceEngine().evaluate(
      c.recoveryGuidanceContext,
    );
    const categories = <(String, ScanScope, FileCategory)>[
      ('Photos', ScanScope.photo, FileCategory.photo),
      ('Videos', ScanScope.video, FileCategory.video),
      ('Audio', ScanScope.audio, FileCategory.audio),
      ('Documents', ScanScope.document, FileCategory.document),
      ('ZIP archives', ScanScope.other, FileCategory.archive),
    ];
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        PrimaryButton(
          label: 'Recover All Files',
          icon: RecoveryIcons.scan,
          busy: c.phase == ScanPhase.starting,
          onPressed: scanning
              ? null
              : () => _startCategoryScan(context, c, ScanScope.all),
        ),
        if (guidance != null) ...[
          const SizedBox(height: AppSpacing.tightGap),
          RecoveryGuidanceCard(
            recommendation: guidance,
            onAction: (action) => _handleGuidanceAction(context, c, action),
          ),
          // Guidance shows the highest-priority recommendation. Keep a real
          // checkpoint continuation reachable even when an unrelated access
          // recommendation currently occupies that single-card slot.
          if (c.canContinueIncomplete &&
              guidance.ruleId != 'incomplete_scan_continuable')
            Align(
              alignment: Alignment.centerRight,
              child: TextButton.icon(
                onPressed: scanning
                    ? null
                    : () => c.startScan(continueIncomplete: true),
                icon: const Icon(Icons.play_arrow),
                label: const Text('Continue incomplete scan'),
              ),
            ),
        ],
        const SizedBox(height: AppSpacing.x1),
        const Center(
          child: Text(
            'Files stay on this device · no account · you choose what to restore',
            style: AppText.caption,
            textAlign: TextAlign.center,
          ),
        ),
        const SizedBox(height: AppSpacing.tightGap),
        LayoutBuilder(
          builder: (context, constraints) {
            final textScale = MediaQuery.textScalerOf(context).scale(1.0);
            final columns = constraints.maxWidth >= AppLayout.tablet && textScale <= 1.25
                ? 3
                : constraints.maxWidth >= 380 && textScale <= 1.25
                    ? 2
                    : 1;
            final gap = AppSpacing.x2;
            final minimumTileHeight = 88.0 * textScale;
            final rows = <Widget>[];
            for (var start = 0; start < categories.length; start += columns) {
              final cells = <Widget>[];
              for (var column = 0; column < columns; column++) {
                if (column > 0) cells.add(SizedBox(width: gap));
                final categoryIndex = start + column;
                if (categoryIndex >= categories.length) {
                  cells.add(const Expanded(child: SizedBox.shrink()));
                  continue;
                }
                final (label, scope, category) = categories[categoryIndex];
                cells.add(
                  Expanded(
                    child: ConstrainedBox(
                      constraints: BoxConstraints(minHeight: minimumTileHeight),
                      child: _categoryEntry(
                        context,
                        c,
                        label: label,
                        scope: scope,
                        category: category,
                      ),
                    ),
                  ),
                );
              }
              rows.add(
                IntrinsicHeight(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: cells,
                  ),
                ),
              );
            }
            return Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                for (var index = 0; index < rows.length; index++) ...[
                  if (index > 0) SizedBox(height: gap),
                  rows[index],
                ],
              ],
            );
          },
        ),
        if (scanning) ...[
          const SizedBox(height: AppSpacing.blockGap),
          Row(
            children: [
              const ScanProgressBar(active: true),
              const SizedBox(width: AppSpacing.x3),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      _phaseLine(c),
                      style: AppText.bodySmall,
                      semanticsLabel: _phaseLine(c),
                    ),
                    if (c.candidates.isNotEmpty)
                      Text(
                        '${c.candidates.length} validated candidates so far',
                        style: AppText.caption,
                      ),
                  ],
                ),
              ),
            ],
          ),
          if (c.progressBySource.isNotEmpty) ...[
            const SizedBox(height: AppSpacing.tightGap),
            for (final entry in c.progressBySource.entries.toList()
              ..sort((a, b) => a.key.compareTo(b.key)))
              Padding(
                padding: const EdgeInsets.only(bottom: AppSpacing.microGap),
                child: Row(
                  children: [
                    Expanded(
                      child: Text(
                        '${_sourceName(entry.key)} · '
                        '${entry.value.itemsScanned < 0 ? 'items inspected unavailable' : '${entry.value.itemsScanned} inspected'}',
                        style: AppText.numeric,
                      ),
                    ),
                    Text(
                      '${entry.value.candidatesFound} found',
                      style: AppText.numeric,
                    ),
                  ],
                ),
              ),
          ],
          const SizedBox(height: AppSpacing.blockGap),
          DestructiveButton(
            label: 'Stop scan',
            icon: Icons.cancel_outlined,
            onPressed:
                (c.phase == ScanPhase.running || c.phase == ScanPhase.starting)
                    ? c.cancelScan
                    : null,
          ),
        ],
      ],
    );
  }

  String _sourceName(String sourceId) => switch (sourceId) {
        'mediastore_trash' => 'System trash · photos',
        'mediastore_trash_video' => 'System trash · videos',
        'mediastore_trash_audio' => 'System trash · audio',
        'mediastore_trash_documents' => 'System trash · documents',
        'hidden_survivor_walk_images' => 'Accessible folders · copies',
        'thumbnail_store_walk_images' => 'Accessible folders · thumbnails',
        'cache_survivor_walk_images' => 'Accessible folders · caches',
        'binary_artifact_carving_images' => 'Accessible containers · embedded images',
        _ => 'Recovery source',
      };

  /// In-context permission request for the scope's planes, then the
  /// scoped scan. Permission state is always re-read from the OS by the
  /// native side; a denied category simply authorises no source and the
  /// terminal panel says so honestly.
  Future<void> _startCategoryScan(
    BuildContext context,
    ScanController c,
    ScanScope scope,
  ) async {
    if (c.isScanning) return;
    final folderScoped = scope == ScanScope.document || scope == ScanScope.other;
    if (folderScoped && !_hasFolderScopeAccess(c)) {
      await c.requestSafAccess();
      if (!context.mounted) return;
      if (!_hasFolderScopeAccess(c)) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'No folder was authorized. Other accessible recovery categories remain available.',
            ),
          ),
        );
        return;
      }
    }
    await c.requestAccessForScopes([scope]);
    if (!context.mounted || c.isScanning) return;
    await c.startScan(scope: scope);
  }

  bool _hasFolderScopeAccess(ScanController c) {
    if (c.safGrants.isNotEmpty) return true;
    final categoryAccess = c.capabilities?.categoryAccess ?? const <CategoryAccess>[];
    return categoryAccess.any(
      (entry) =>
          (entry.category == FileCategory.document ||
              entry.category == FileCategory.archive ||
              entry.category == FileCategory.other) &&
          (entry.status == CapabilityStatus.available ||
              entry.status == CapabilityStatus.limited),
    );
  }

  /// One compact category action. Each tile maps directly to its supported
  /// ScanScope and carries a live access hint from the capability snapshot.
  Widget _categoryEntry(
    BuildContext context,
    ScanController c, {
    required String label,
    required ScanScope scope,
    required FileCategory category,
  }) {
    final scanning = c.isScanning;
    return Semantics(
      button: true,
      enabled: !scanning,
      label: 'Recover $label · ${_categoryAccessHint(c, category)}',
      child: SurfacePanel(
        padding: EdgeInsets.zero,
        child: ClipRRect(
          borderRadius: AppRadius.largeBorder,
          child: InkWell(
            onTap: scanning
                ? null
                : () => _startCategoryScan(context, c, scope),
            child: ConstrainedBox(
              constraints: const BoxConstraints(minHeight: 76),
              child: Padding(
                padding: const EdgeInsets.symmetric(
                  horizontal: AppSpacing.x3,
                  vertical: AppSpacing.x2,
                ),
                child: Row(
                  children: [
                    Container(
                      width: AppSize.accessGlyph,
                      height: AppSize.accessGlyph,
                      decoration: BoxDecoration(
                        color: AppColors.surfaceRaised,
                        borderRadius: AppRadius.smallBorder,
                      ),
                      child: Icon(
                        RecoveryCategoryIcons.forCategory(category),
                        size: AppIconSize.standard,
                        color: AppColors.accent,
                      ),
                    ),
                    const SizedBox(width: AppSpacing.x2),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            label,
                            style: AppText.bodySmall,
                          ),
                          const SizedBox(height: AppSpacing.microGap),
                          Text(
                            _categoryAccessHint(c, category),
                            style: AppText.caption,
                          ),
                        ],
                      ),
                    ),
                    const Icon(
                      Icons.chevron_right,
                      size: AppIconSize.standard,
                      color: AppColors.textMuted,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  String _categoryAccessHint(ScanController c, FileCategory category) {
    final caps = c.capabilities;
    if (caps == null) {
      if (c.capabilitiesLoading) return 'Checking access';
      return c.hasCapabilityError ? 'Status unverified' : 'Access not checked';
    }
    if (category == FileCategory.photo) {
      return switch (c.photoAccess) {
        PhotoAccessState.fullAccess || PhotoAccessState.legacyFullAccess => 'Accessible library',
        PhotoAccessState.selectedAccess => 'Selected photos only',
        PhotoAccessState.denied => 'Photo access needed',
        PhotoAccessState.unsupported || null => 'Access unavailable',
      };
    }
    if (category == FileCategory.video || category == FileCategory.audio) {
      final state = category == FileCategory.video ? c.videoAccess : c.audioAccess;
      final name = category == FileCategory.video ? 'Video' : 'Audio';
      return switch (state) {
        MediaAccessState.fullAccess || MediaAccessState.legacyFullAccess => 'Accessible library',
        MediaAccessState.selectedAccess => 'Selected only',
        MediaAccessState.denied => '$name access needed',
        MediaAccessState.unsupported || null => 'Access unavailable',
      };
    }
    if (c.safGrants.isNotEmpty) return 'Granted folders';
    final accessCategory = category == FileCategory.archive
        ? FileCategory.archive
        : FileCategory.document;
    CapabilityStatus? status;
    for (final access in caps.categoryAccess) {
      if (access.category == accessCategory ||
          (category == FileCategory.archive && access.category == FileCategory.document)) {
        status = access.status;
        break;
      }
    }
    return switch (status) {
      CapabilityStatus.available => 'Accessible shared storage',
      CapabilityStatus.limited => 'Granted folders',
      CapabilityStatus.denied => 'Grant a folder to search',
      CapabilityStatus.unmounted => 'Storage unavailable',
      CapabilityStatus.unsupported || CapabilityStatus.inaccessible || null => 'Folder access needed',
    };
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
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x3, vertical: AppSpacing.x3),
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
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x3, vertical: AppSpacing.x3),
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
                    'This Android version has no system trash to '
                    'restore from. Deleted photos, videos and audio in the trash can be '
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
    final color = state == ScanTerminalState.completed &&
            terminal.totalCandidates == 0
        ? AppColors.textSecondary
        : terminalStateColor(state);
    final (title, body, icon) = switch (state) {
      ScanTerminalState.completed => (
          'Search complete',
          terminal.totalCandidates == 0
              ? 'No validated recovery candidates were found in the sources this scan could access.'
              : '${terminal.totalCandidates} ${_fileWord(terminal.totalCandidates)} found. '
                  'Review each item’s evidence and restoration availability below.',
          terminal.totalCandidates == 0
              ? Icons.search_off_outlined
              : Icons.check_circle_outline,
        ),
      ScanTerminalState.partial => (
          'Finished — with gaps',
          'Some areas couldn’t be searched. '
              '${terminal.totalCandidates} ${_fileWord(terminal.totalCandidates)} found; '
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

  String _fileWord(int count) => count == 1 ? 'file' : 'files';

  // -- candidates ----------------------------------------------------------------------

  /// Candidate rows as slivers (Phase 9 §21): header/footer are box
  /// adapters; the rows themselves are built lazily by
  /// [SliverList.builder] so only visible rows exist in the tree. Row
  /// content, ordering, selection and styling are unchanged — the
  /// panel chrome is applied per row (first/last rounded, hairlines).
  List<Widget> _candidateSlivers(BuildContext context, ScanController c) {
    final restorableIds = c.restorableCandidateIds;
    final visible = c.visibleCandidates;
    final visibleRestorableCount = visible
        .where((candidate) => restorableIds.contains(candidate.candidateId))
        .length;
    final selectedCount = c.selectedRestorable.length;
    final scale = MediaQuery.textScalerOf(context).scale(1);
    final useMediaGrid =
        scale <= 1.2 &&
        (c.categoryFilter == FileCategory.photo ||
            c.categoryFilter == FileCategory.video);
    return [
      SliverToBoxAdapter(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 20),
            SectionHeader(
              'Found files',
              trailing: StatusPill(
                label: c.isScanning
                    ? '${c.candidates.length} so far'
                    : '${c.candidates.length} found',
                color: AppColors.accent,
                maxWidth: 140,
              ),
            ),
            const SizedBox(height: AppSpacing.tightGap),
            _CandidateSearchField(controller: c),
            const SizedBox(height: AppSpacing.x2),
            Align(
              alignment: Alignment.centerLeft,
              child: _sortMenu(c),
            ),
            const SizedBox(height: AppSpacing.tightGap),
            _categoryFilterChips(c),
            if (c.availableSourceDomains.isNotEmpty) ...[
              const SizedBox(height: AppSpacing.tightGap),
              _sourceFilterChips(c),
            ],
            const SizedBox(height: AppSpacing.tightGap),
            Text(
              c.isScanning
                  ? '${visible.length} shown · ${c.candidates.length} candidates found so far'
                  : visible.length == c.candidates.length
                      ? '${c.candidates.length} distinct candidates'
                      : '${visible.length} shown · ${c.candidates.length} distinct candidates',
              style: AppText.caption,
            ),
            if ((visibleRestorableCount > 0 || selectedCount > 0) &&
                !c.isScanning) ...[
              const SizedBox(height: AppSpacing.tightGap),
              Wrap(
                spacing: AppSpacing.x2,
                runSpacing: AppSpacing.x1,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  if (visibleRestorableCount > 0)
                    TextActionButton(
                      label: 'Select all in this view',
                      icon: Icons.check_circle_outline,
                      onPressed: c.selectAllVisibleRestorable,
                    ),
                  if (selectedCount > 0) ...[
                    Text(
                      '$selectedCount selected across results',
                      style: AppText.caption,
                    ),
                    TextActionButton(
                      label: 'Clear selection',
                      icon: Icons.close,
                      onPressed: c.clearSelection,
                    ),
                  ],
                ],
              ),
            ],
            const SizedBox(height: AppSpacing.tightGap),
            if (visible.isEmpty)
              EmptyState(
                icon: Icons.search_off_outlined,
                title: 'No matching files',
                message: c.candidateQuery.isNotEmpty ||
                        c.categoryFilter != null || c.sourceFilter != null
                    ? 'Try clearing the search or changing a filter. Your original results are unchanged.'
                    : 'No candidates are available in this view.',
              ),
          ],
        ),
      ),
      if (visible.isNotEmpty && useMediaGrid)
        SliverGrid.builder(
          itemCount: visible.length,
          gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
            crossAxisCount: MediaQuery.sizeOf(context).width >= AppLayout.tablet ? 3 : 2,
            crossAxisSpacing: AppSpacing.x3,
            mainAxisSpacing: AppSpacing.x3,
            childAspectRatio: MediaQuery.sizeOf(context).width < AppLayout.tablet
                ? 0.62
                : 0.72,
          ),
          itemBuilder: (context, index) => _mediaCandidateCard(
            context, c, visible[index],
          ),
        )
      else if (visible.isNotEmpty)
        SliverList.builder(
          itemCount: visible.length,
          itemBuilder: (context, i) {
            final isFirst = i == 0;
            final isLast = i == visible.length - 1;
            return Container(
              decoration: BoxDecoration(
                color: AppColors.surface,
                borderRadius: isFirst && isLast
                    ? AppRadius.largeBorder
                    : isFirst
                        ? const BorderRadius.only(
                            topLeft: Radius.circular(AppRadius.large),
                            topRight: Radius.circular(AppRadius.large),
                          )
                        : isLast
                            ? const BorderRadius.only(
                                bottomLeft: Radius.circular(AppRadius.large),
                                bottomRight:
                                    Radius.circular(AppRadius.large),
                              )
                            : BorderRadius.zero,
                border: Border(
                  left: const BorderSide(color: AppColors.border),
                  right: const BorderSide(color: AppColors.border),
                  top: isFirst
                      ? const BorderSide(color: AppColors.border)
                      : BorderSide.none,
                  bottom: isLast
                      ? const BorderSide(color: AppColors.border)
                      : BorderSide.none,
                ),
              ),
              child: Column(
                children: [
                  if (i > 0) hairlineDivider,
                  _candidateRow(context, c, visible[i]),
                ],
              ),
            );
          },
        ),
      SliverToBoxAdapter(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (c.restoreInFlight) ...[
              const SizedBox(height: AppSpacing.blockGap),
              Semantics(
                liveRegion: true,
                label: 'Restoring selected files. Progress amount unavailable.',
                child: Row(
                  children: [
                    const Expanded(
                      child: LinearProgressIndicator(minHeight: 2),
                    ),
                    const SizedBox(width: AppSpacing.x2),
                    TextActionButton(
                      label: 'Cancel restore',
                      icon: Icons.cancel_outlined,
                      onPressed: c.cancelRestore,
                    ),
                  ],
                ),
              ),
              const SizedBox(height: AppSpacing.x1),
              const Text(
                'Restoring safely. The native operation does not provide a reliable percentage.',
                style: AppText.caption,
              ),
            ],
            if (c.lastRestoreReport != null && !c.restoreInFlight) ...[
              const SizedBox(height: AppSpacing.blockGap),
              _restoreReportSummary(c.lastRestoreReport!),
            ],
            if ((visibleRestorableCount > 0 || selectedCount > 0) &&
                !c.isScanning) ...[
              const SizedBox(height: AppSpacing.blockGap),
              PrimaryButton(
                label: c.restoreInFlight
                    ? 'Restoring…'
                    : selectedCount > 0
                        ? 'Restore $selectedCount selected'
                        : 'Restore $visibleRestorableCount '
                            '${_fileWord(visibleRestorableCount)}',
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
                          c.restoreCandidateIds(
                            visible
                                .where((candidate) =>
                                    restorableIds.contains(candidate.candidateId))
                                .map((candidate) => candidate.candidateId)
                                .toList(),
                          );
                        }
                      },
              ),
            ],
          ],
        ),
      ),
    ];
  }

  Widget _sortMenu(ScanController c) => PopupMenuButton<CandidateSort>(
        tooltip: 'Sort results',
        onSelected: c.setCandidateSort,
        itemBuilder: (context) => [
          for (final sort in CandidateSort.values)
            PopupMenuItem<CandidateSort>(
              value: sort,
              child: Text(_sortLabel(sort)),
            ),
        ],
        child: Container(
          constraints: const BoxConstraints(minHeight: 48),
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x3),
          decoration: BoxDecoration(
            color: AppColors.surfaceRaised,
            borderRadius: AppRadius.mediumBorder,
            border: Border.all(color: AppColors.border),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.max,
            children: [
              const Icon(Icons.sort, size: AppIconSize.small, color: AppColors.textSecondary),
              const SizedBox(width: AppSpacing.x2),
              Expanded(
                child: Text(
                  'Sort: ${_sortLabel(c.candidateSort)}',
                  style: AppText.bodySmall,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              const SizedBox(width: AppSpacing.x1),
              const Icon(Icons.expand_more, size: AppIconSize.small, color: AppColors.textSecondary),
            ],
          ),
        ),
      );

  Widget _restoreReportSummary(RestoreReport report) {
    final verifiedRestored = report.items
        .where((item) =>
            item.status == RestorationStatus.restored &&
            item.hashVerificationState == HashVerificationState.verified)
        .length;
    final unverifiedRestored =
        (report.restoredCount - verifiedRestored).clamp(0, report.restoredCount);
    final allVerified = report.restoredCount > 0 &&
        verifiedRestored == report.restoredCount &&
        report.failedCount == 0 &&
        report.skippedCount == 0 &&
        report.cancelledCount == 0;
    final hasUnverified = unverifiedRestored > 0;
    final Color tone = allVerified
        ? AppColors.success
        : report.failedCount > 0
            ? AppColors.error
            : AppColors.warning;
    final String title = allVerified
        ? 'All restored items verified'
        : hasUnverified
            ? 'Restored state changed; integrity not verified'
            : report.failedCount > 0 || report.skippedCount > 0
                ? 'Some items need review'
                : report.cancelledCount > 0
                    ? 'Restoration cancelled'
                    : 'Restoration finished';
    return Semantics(
      liveRegion: true,
      label: '$title. ${report.restoredCount} restored, ${report.failedCount} failed, ${report.skippedCount} skipped, ${report.cancelledCount} cancelled.',
      child: SurfacePanel(
        padding: const EdgeInsets.all(AppSpacing.x3),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(
                  allVerified ? RecoveryIcons.success :
                      report.failedCount > 0 ? RecoveryIcons.error : RecoveryIcons.information,
                  size: AppIconSize.standard,
                  color: tone,
                ),
                const SizedBox(width: AppSpacing.x2),
                Expanded(
                  child: Text(
                    title,
                    style: AppText.bodySmall.copyWith(color: tone),
                  ),
                ),
              ],
            ),
            const SizedBox(height: AppSpacing.x2),
            Wrap(
              spacing: AppSpacing.x3,
              runSpacing: AppSpacing.x1,
              children: [
                Text('Verified $verifiedRestored', style: AppText.numeric.copyWith(color: AppColors.success)),
                if (unverifiedRestored > 0)
                  Text('Unverified $unverifiedRestored', style: AppText.numeric.copyWith(color: AppColors.warning)),
                Text('Failed ${report.failedCount}', style: AppText.numeric.copyWith(color: report.failedCount > 0 ? AppColors.error : AppColors.textSecondary)),
                Text('Skipped ${report.skippedCount}', style: AppText.numeric),
                if (report.cancelledCount > 0) Text('Cancelled ${report.cancelledCount}', style: AppText.numeric.copyWith(color: AppColors.warning)),
              ],
            ),
          ],
        ),
      ),
    );
  }

  String _sortLabel(CandidateSort sort) => switch (sort) {
        CandidateSort.discovery => 'Discovery order',
        CandidateSort.name => 'Name',
        CandidateSort.size => 'File size · largest first',
        CandidateSort.date => 'Date taken · newest first (when known)',
        CandidateSort.category => 'File category',
      };

  Widget _sourceFilterChips(ScanController c) {
    final chips = <Widget>[
      _sourceFilterChip(c, null, 'All sources', c.candidates.length),
    ];
    for (final domain in c.availableSourceDomains) {
      chips.add(
        _sourceFilterChip(
          c, domain, _domainLabel(domain), c.candidateCountForDomain(domain),
        ),
      );
    }
    return Wrap(spacing: AppSpacing.x1, runSpacing: AppSpacing.x1, children: chips);
  }

  Widget _sourceFilterChip(
    ScanController c,
    SourceDomain? domain,
    String label,
    int count,
  ) {
    final selected = c.sourceFilter == domain;
    return FilterChip(
      label: Text('$label · $count'),
      selected: selected,
      showCheckmark: false,
      onSelected: (_) => c.setSourceFilter(domain),
      materialTapTargetSize: MaterialTapTargetSize.padded,
      labelStyle: selected
          ? AppText.caption.copyWith(color: AppColors.onPrimary, fontWeight: FontWeight.w600)
          : AppText.caption,
      backgroundColor: AppColors.surfaceRaised,
      selectedColor: AppColors.primary,
      side: BorderSide(color: selected ? AppColors.primary : AppColors.border),
      shape: RoundedRectangleBorder(borderRadius: AppRadius.pillBorder),
    );
  }

  /// Category filter chips (Phase 4A): All plus every category actually
  /// present in the retained results, with honest counts. Filtering is
  /// presentation-only — counts and selection stay global underneath.
  Widget _categoryFilterChips(ScanController c) {
    final chips = <Widget>[
      _filterChip(c, label: 'All', value: null, count: c.candidates.length),
    ];
    const categories = <(FileCategory, String)>[
      (FileCategory.photo, 'Photos'),
      (FileCategory.video, 'Videos'),
      (FileCategory.audio, 'Audio'),
      (FileCategory.document, 'Documents'),
      (FileCategory.archive, 'Archives'),
      (FileCategory.other, 'Other'),
    ];
    for (final (category, label) in categories) {
      final count = c.candidateCountFor(category);
      if (count > 0) {
        chips.add(_filterChip(c, label: label, value: category, count: count));
      }
    }
    return Wrap(spacing: 8, runSpacing: 8, children: chips);
  }

  Widget _filterChip(
    ScanController c, {
    required String label,
    required FileCategory? value,
    required int count,
  }) {
    final selected = c.categoryFilter == value;
    return Semantics(
      button: true,
      selected: selected,
      label: 'Show $label results',
      child: InkWell(
        borderRadius: AppRadius.pillBorder,
        onTap: () => c.setCategoryFilter(value),
        child: Container(
          constraints: const BoxConstraints(minHeight: 48),
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x4),
          alignment: Alignment.center,
          decoration: BoxDecoration(
            color: selected ? AppColors.primary : AppColors.surfaceRaised,
            borderRadius: AppRadius.pillBorder,
            border: Border.all(
              color: selected ? AppColors.primary : AppColors.border,
            ),
          ),
          child: Text(
            '$label · $count',
            style: selected
                ? AppText.button.copyWith(color: AppColors.onPrimary)
                : AppText.bodySmall,
          ),
        ),
      ),
    );
  }

  Widget _mediaCandidateCard(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final title = candidate.displayName ?? candidate.candidateId;
    final restorable = c.canRestoreCandidate(candidate);
    final restored = c.restoreResultFor(candidate.candidateId);
    final integrityPresentation = restored?.status == RestorationStatus.restored
        ? restorationIntegrityPresentation(
            actionLabel: 'Restored',
            state: restored!.hashVerificationState,
          )
        : null;
    return SurfacePanel(
      padding: EdgeInsets.zero,
      child: ClipRRect(
        borderRadius: AppRadius.largeBorder,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Expanded(
              child: Stack(
                fit: StackFit.expand,
                children: [
                  _candidateDetailsAction(
                    context,
                    c,
                    candidate,
                    borderRadius: AppRadius.mediumBorder,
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
                              fit: BoxFit.cover,
                              errorBuilder: (context, error, stackTrace) =>
                                  _unavailablePreviewIcon(),
                            );
                          }
                          if (snapshot.connectionState ==
                                  ConnectionState.waiting &&
                              preview == null) {
                            return const Center(
                              child: SizedBox(
                                width: 22,
                                height: 22,
                                child: CircularProgressIndicator(strokeWidth: 2),
                              ),
                            );
                          }
                          return Center(
                            child: Icon(
                              candidate.category == FileCategory.video
                                  ? Icons.videocam_off_outlined
                                  : Icons.broken_image_outlined,
                              size: AppIconSize.hero,
                              color: AppColors.textMuted,
                            ),
                          );
                        },
                      ),
                    ),
                  ),
                  if (candidate.category == FileCategory.video &&
                      candidate.durationMs != null)
                    Positioned(
                      right: AppSpacing.x2,
                      bottom: AppSpacing.x2,
                      child: Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: AppSpacing.x2, vertical: AppSpacing.x1,
                        ),
                        decoration: BoxDecoration(
                          color: AppColors.scrim,
                          borderRadius: AppRadius.smallBorder,
                        ),
                        child: Text(
                          _durationLabel(candidate.durationMs!),
                          style: AppText.caption.copyWith(color: AppColors.textPrimary),
                        ),
                      ),
                    ),
                  if (restorable)
                    Positioned(
                      top: AppSpacing.x1,
                      right: AppSpacing.x1,
                      child: DecoratedBox(
                        decoration: BoxDecoration(
                          color: AppColors.background.withValues(alpha: AppOpacity.mediaScrim),
                          shape: BoxShape.circle,
                        ),
                        child: _selectionToggle(c, candidate, title),
                      ),
                    ),
                  if (integrityPresentation != null)
                    Positioned(
                      left: AppSpacing.x2,
                      top: AppSpacing.x2,
                      child: Icon(
                        integrityPresentation.icon,
                        size: AppIconSize.standard,
                        color: integrityPresentation.color,
                        semanticLabel: integrityPresentation.label,
                      ),
                    ),
                ],
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(
                AppSpacing.x2, AppSpacing.x2, AppSpacing.x2, AppSpacing.x2,
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text(
                    title,
                    style: AppText.fileName,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  const SizedBox(height: AppSpacing.x1),
                  RecoveryEvidenceBadge(candidate: candidate),
                  if (candidate.sizeBytes != null || candidate.widthPx != null) ...[
                    const SizedBox(height: AppSpacing.x1),
                    Text(
                      [
                        if (candidate.sizeBytes != null) _sizeLabel(candidate.sizeBytes!),
                        if (candidate.widthPx != null)
                          '${candidate.widthPx}×${candidate.heightPx}',
                      ].join(' · '),
                      style: AppText.caption,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                  ],
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _candidateRow(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final meta = [
      _domainLabel(candidate.domain),
      if (candidate.locatorKind == LocatorKind.embeddedInContainer)
        'Embedded',
      _typeLabel(candidate),
      if (candidate.category != FileCategory.photo &&
          candidate.durationMs != null)
        _durationLabel(candidate.durationMs!),
      if (candidate.pageCount != null)
        '${candidate.pageCount} ${candidate.pageCount == 1 ? 'page' : 'pages'}',
      if (candidate.encrypted) 'Encrypted',
      if (candidate.sizeBytes != null) _sizeLabel(candidate.sizeBytes!),
      if (candidate.widthPx != null)
        '${candidate.widthPx}×${candidate.heightPx}',
    ].join(' · ');
    final restoreOutcome = c.restoreResultFor(candidate.candidateId);
    final isRestored = restoreOutcome?.status == RestorationStatus.restored;
    final restoredPresentation = isRestored
        ? restorationIntegrityPresentation(
            actionLabel: 'Restored',
            state: restoreOutcome!.hashVerificationState,
          )
        : null;
    final restorable = c.canRestoreCandidate(candidate);
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    final isAudio = candidate.category == FileCategory.audio;
    return Padding(
      padding: const EdgeInsets.symmetric(
        horizontal: AppSpacing.x3,
        vertical: AppSpacing.x3,
      ),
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
                Text(
                  displayTitle,
                  style: AppText.fileName,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: AppSpacing.microGap),
                Text(meta, style: AppText.metadata),
                const SizedBox(height: AppSpacing.x2),
                RecoveryEvidenceBadge(candidate: candidate),
                if (!restorable && !isRestored) ...[
                  const SizedBox(height: AppSpacing.microGap),
                  RecoveryIntegrityNote(
                    label: _restorationEligibilityLabel(candidate),
                  ),
                ],
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.identicalActiveCopyExists) ...[
                  const SizedBox(height: 2),
                  Text(
                    isAudio
                        ? 'A copy is still in your library'
                        : 'A copy is still in your gallery',
                    style: AppText.caption.copyWith(color: AppColors.textSecondary),
                  ),
                ],
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.unknown) ...[
                  const SizedBox(height: 2),
                  Text(
                    'Copy check unavailable for this file',
                    style: AppText.caption,
                  ),
                ],
                if (candidate.hashVerificationState ==
                    HashVerificationState.deferred) ...[
                  const SizedBox(height: 2),
                  Text(
                    'Large file — hash is verified at restore',
                    style: AppText.caption.copyWith(
                      color: AppColors.textSecondary,
                    ),
                  ),
                ],
                if (candidate.trashExpiresAtEpochMs != null) ...[
                  const SizedBox(height: 2),
                  Text(
                    'In trash until ${_expiryLabel(candidate.trashExpiresAtEpochMs!)}',
                    style: AppText.caption.copyWith(
                      color: AppColors.textSecondary,
                    ),
                  ),
                ],
                if (restoreOutcome != null) ...[
                  const SizedBox(height: 3),
                  _restoreOutcomeLine(context, c, restoreOutcome, candidate),
                ],
              ],
            ),
          ),
          const SizedBox(width: 10),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              if (restoredPresentation != null)
                Padding(
                  padding: const EdgeInsets.all(AppSpacing.x3),
                  child: Semantics(
                    label: restoredPresentation.label,
                    child: ExcludeSemantics(
                      child: Icon(
                        restoredPresentation.icon,
                        size: AppIconSize.standard,
                        color: restoredPresentation.color,
                      ),
                    ),
                  ),
                )
              else if (restorable)
                _selectionToggle(c, candidate, displayTitle),
            ],
          ),
        ],
      ),
    );
  }

  Widget _candidateDetailsAction(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate, {
    required BorderRadius borderRadius,
    required Widget child,
  }) {
    final title = candidate.displayName ?? candidate.candidateId;
    final kindWord =
        (candidate.category == FileCategory.document ||
                candidate.category == FileCategory.archive) &&
            candidate.fileFormat != FileFormat.pdf
        ? (candidate.fileFormat == FileFormat.zip ? 'archive' : 'document')
        : _kindWord(candidate.category);
    final label = 'View $kindWord details: $title';
    void openDetails() => _showCandidateDetails(context, c, candidate);

    return Semantics(
      key: ValueKey<String>('candidate-details-${candidate.candidateId}'),
      container: true,
      button: true,
      label: label,
      onTap: openDetails,
      child: ExcludeSemantics(
        child: InkWell(
          borderRadius: borderRadius,
          onTap: openDetails,
          child: child,
        ),
      ),
    );
  }

  /// Genuine preview: the candidate's own bytes, bounded by the native
  /// generator (photo decode / sampled video frame). Loading and
  /// unavailable states are honest tiles — never a stock or decorative
  /// substitute image. Audio has no still preview: an icon tile opens
  /// the details sheet, where playback is user-initiated.
  Widget _previewThumb(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    if (candidate.category == FileCategory.audio) {
      return _candidateDetailsAction(
        context,
        c,
        candidate,
        borderRadius: AppRadius.smallBorder,
        child: Container(
          width: AppSize.previewThumb,
          height: AppSize.previewThumb,
          decoration: BoxDecoration(
            color: AppColors.surfaceRaised,
            borderRadius: AppRadius.smallBorder,
          ),
          child: const Center(
            child: Icon(
              Icons.audiotrack_outlined,
              size: 24,
              color: AppColors.accent,
            ),
          ),
        ),
      );
    }
    // Documents/archives (except PDF page renders) use a professional
    // format-icon tile; the details sheet carries the genuine text
    // preview. Stock imagery is never substituted.
    if ((candidate.category == FileCategory.document ||
            candidate.category == FileCategory.archive) &&
        candidate.fileFormat != FileFormat.pdf) {
      final icon = _fileFormatIcon(candidate);
      return _candidateDetailsAction(
        context,
        c,
        candidate,
        borderRadius: AppRadius.smallBorder,
        child: Container(
          width: AppSize.previewThumb,
          height: AppSize.previewThumb,
          decoration: BoxDecoration(
            color: AppColors.surfaceRaised,
            borderRadius: AppRadius.smallBorder,
          ),
          child: Center(
            child: Icon(icon, size: 24, color: AppColors.accent),
          ),
        ),
      );
    }
    final showDurationBadge = candidate.category == FileCategory.video &&
        candidate.durationMs != null;
    return _candidateDetailsAction(
      context,
      c,
      candidate,
      borderRadius: AppRadius.smallBorder,
      child: Container(
        width: AppSize.previewThumb,
        height: AppSize.previewThumb,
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
                return Stack(
                  fit: StackFit.expand,
                  children: [
                    Image.file(
                      File(preview.filePath!),
                      width: AppSize.previewThumb,
                      height: AppSize.previewThumb,
                      fit: BoxFit.cover,
                      errorBuilder: (context, error, stackTrace) =>
                          _unavailablePreviewIcon(),
                    ),
                    if (showDurationBadge)
                      Positioned(
                        right: 4,
                        bottom: 4,
                        child: Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 5,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: AppColors.scrim,
                            borderRadius: AppRadius.tinyBorder,
                          ),
                          child: Text(
                            _durationLabel(candidate.durationMs!),
                            style: const TextStyle(
                              color: AppColors.textPrimary,
                              fontSize: 11,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                      ),
                  ],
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
    return CandidateSelectionControl(
      semanticsKey: ValueKey<String>(
        'candidate-selection-${candidate.candidateId}',
      ),
      selected: c.isSelected(candidate.candidateId),
      label: c.isSelected(candidate.candidateId)
          ? 'Deselect $displayTitle'
          : 'Select $displayTitle for restore',
      onChanged: () => c.toggleSelection(candidate.candidateId),
    );
  }

  String _restorationEligibilityLabel(RecoveryCandidate candidate) =>
      RecoveryGuidanceCopy.eligibility(candidate);

  Widget _restoreOutcomeLine(
    BuildContext context,
    ScanController c,
    RestoreItemResult outcome,
    RecoveryCandidate? candidate,
  ) {
    final (text, color, icon) = switch (outcome.status) {
      RestorationStatus.restored => (
          _restoredWords(candidate, outcome),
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
      RestorationStatus.cancelled => (
          'Restore cancelled',
          AppColors.warning,
          Icons.info_outline,
        ),
    };
    final visual = outcome.status == RestorationStatus.restored
        ? restorationIntegrityPresentation(
            actionLabel: text,
            state: outcome.hashVerificationState,
          )
        : (label: text, color: color, icon: icon);
    final destination = outcome.savedFileName ??
        _destinationLabel(outcome.destinationUri);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(visual.icon, size: AppIconSize.small, color: visual.color),
            const SizedBox(width: AppSpacing.microGap),
            Flexible(
              child: Text(
                visual.label,
                style: AppText.caption.copyWith(color: visual.color),
              ),
            ),
          ],
        ),
        if (outcome.status == RestorationStatus.restored &&
            destination != null) ...[
          const SizedBox(height: 2),
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Flexible(
                child: Text(
                  'Saved as $destination',
                  style: AppText.caption.copyWith(color: AppColors.textMuted),
                ),
              ),
              // Phase 8 (§26): user-initiated open in the viewer app for
              // content-URI destinations; honest message otherwise.
              if (outcome.destinationUri?.startsWith('content://') ??
                  false)
                TextButton(
                  onPressed: () async {
                    final opened = await c.openRestoredFile(
                      outcome.destinationUri!,
                    );
                    if (!opened && context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(
                          content: Text(
                            'No app available to open this file',
                          ),
                        ),
                      );
                    }
                  },
                  child: const Text('Open'),
                ),
              if (outcome.destinationUri?.startsWith('content://') ??
                  false)
                TextButton(
                  onPressed: () async {
                    final shared = await c.shareRestoredFile(
                      outcome.destinationUri!,
                    );
                    if (!shared && context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(
                          content: Text('Sharing isn’t available'),
                        ),
                      );
                    }
                  },
                  child: const Text('Share'),
                ),
            ],
          ),
        ],
      ],
    );
  }

  String _failureWords(FailureReason reason) =>
      RecoveryGuidanceCopy.failure(reason);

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

  String _kindWord(FileCategory category) => switch (category) {
        FileCategory.photo => 'photo',
        FileCategory.video => 'video',
        FileCategory.audio => 'audio',
        FileCategory.document => 'document',
        FileCategory.archive => 'archive',
        FileCategory.other => 'file',
      };

  String _durationLabel(int durationMs) {
    final totalSeconds = durationMs ~/ 1000;
    final minutes = totalSeconds ~/ 60;
    final seconds = totalSeconds % 60;
    return minutes > 0
        ? '$minutes:${seconds.toString().padLeft(2, '0')}'
        : '0:${seconds.toString().padLeft(2, '0')}';
  }

  /// Honest restored wording (Phase 8): original-location un-trash vs
  /// recovered copy vs thumbnail/cache/embedded extraction are never
  /// conflated. Legacy outcomes without a method keep category words.
  String _restoredWords(
    RecoveryCandidate? candidate, [
    RestoreItemResult? outcome,
  ]) => RecoveryGuidanceCopy.restoredOutcome(
        candidate?.category,
        outcome?.restorationMethod ?? RestorationMethod.none,
      );

  /// Last path segment of a destination locator, for honest reporting
  /// of where a recovered copy was actually saved.
  String? _destinationLabel(String? uri) {
    if (uri == null || uri.isEmpty) return null;
    final tail = uri.split('/').where((x) => x.isNotEmpty).lastOrNull;
    if (tail == null) return null;
    try {
      return Uri.decodeComponent(tail);
    } catch (_) {
      return tail;
    }
  }

  /// Display type: photos use the measured image format; video/audio use
  /// the validated container/codec identity — never filename guesses.
  String _typeLabel(RecoveryCandidate candidate) {
    if (candidate.category == FileCategory.photo) {
      return _formatLabel(candidate.format);
    }
    return switch (candidate.fileFormat) {
      FileFormat.mp4 => 'MP4 video',
      FileFormat.mov => 'MOV video',
      FileFormat.mkv => 'MKV video',
      FileFormat.avi => 'AVI video',
      FileFormat.webm => 'WebM video',
      FileFormat.threeGp => '3GP video',
      FileFormat.mp3 => 'MP3 audio',
      FileFormat.wav => 'WAV audio',
      FileFormat.aac => 'AAC audio',
      FileFormat.m4a => 'M4A audio',
      FileFormat.flac => 'FLAC audio',
      FileFormat.ogg => 'Ogg audio',
      FileFormat.amr => 'AMR audio',
      FileFormat.awb => 'AWB audio',
      FileFormat.pdf => 'PDF document',
      FileFormat.doc => 'DOC document',
      FileFormat.docx => 'DOCX document',
      FileFormat.xls => 'XLS spreadsheet',
      FileFormat.xlsx => 'XLSX spreadsheet',
      FileFormat.ppt => 'PPT presentation',
      FileFormat.pptx => 'PPTX presentation',
      FileFormat.txt => 'Text file',
      FileFormat.csv => 'CSV spreadsheet',
      FileFormat.rtf => 'RTF document',
      FileFormat.odt => 'ODT document',
      FileFormat.ods => 'ODS spreadsheet',
      FileFormat.odp => 'ODP presentation',
      FileFormat.zip => 'ZIP archive',
      FileFormat.rar => 'RAR archive · inspection unsupported',
      FileFormat.sevenZip => '7-Zip archive · inspection unsupported',
      _ => _kindWord(candidate.category),
    };
  }

  /// User-initiated audio playback hero (Phase 4A). Audio has no still
  /// preview; Play starts the candidate's own bytes natively and Stop
  /// is explicit. Nothing ever autoplays.
  Widget _audioHero(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    return ListenableBuilder(
      listenable: c,
      builder: (context, _) {
        final playing = c.isPlayingCandidate(candidate.candidateId);
        final starting = c.isStartingAudioCandidate(candidate.candidateId);
        return Container(
          constraints: const BoxConstraints(minHeight: 148),
          decoration: BoxDecoration(
            color: AppColors.surfaceRaised,
            borderRadius: AppRadius.largeBorder,
            border: Border.all(color: AppColors.border),
          ),
          padding: const EdgeInsets.symmetric(
            horizontal: AppSpacing.x4, vertical: AppSpacing.x4,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(
                playing ? Icons.graphic_eq : Icons.audiotrack_outlined,
                size: AppIconSize.hero,
                color: AppColors.accent,
              ),
              const SizedBox(height: AppSpacing.x2),
              SecondaryButton(
                label: playing ? 'Stop playback' : 'Play audio',
                icon: playing ? Icons.stop_outlined : Icons.play_arrow_outlined,
                busy: starting,
                busyLabel: 'Preparing audio…',
                onPressed: starting
                    ? null
                    : () async {
                        if (playing) {
                          c.stopAudioPlayback();
                          return;
                        }
                        final started = await c.playAudioFor(candidate.candidateId);
                        if (!started && context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            const SnackBar(
                              content: Text('Playback is not available for this file.'),
                            ),
                          );
                        }
                      },
              ),
              if (candidate.durationMs != null && candidate.durationMs! > 0) ...[
                const SizedBox(height: AppSpacing.x2),
                Text(
                  'Measured duration ${_durationLabel(candidate.durationMs!)}',
                  style: AppText.caption,
                ),
              ],
              Semantics(
                label: 'Audio preview for $displayTitle',
                child: const SizedBox.shrink(),
              ),
            ],
          ),
        );
      },
    );
  }

  void _showCandidateDetails(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final restoreOutcome = c.restoreResultFor(candidate.candidateId);
    final isRestored = restoreOutcome?.status == RestorationStatus.restored;
    final restorable = c.canRestoreCandidate(candidate);
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    final isAudio = candidate.category == FileCategory.audio;
    final hashLabel = candidate.sha256 == null
        ? 'Unavailable'
        : candidate.hashVerificationState == HashVerificationState.deferred
            ? 'Deferred — verified at restore'
            : '${candidate.sha256!.substring(0, 12)}…';
    final sheet = showModalBottomSheet<void>(
      context: context,
      backgroundColor: AppColors.surface,
      isScrollControlled: true,
      builder: (sheetContext) {
        // Bound the entire sheet within the safe viewport, including its
        // padding. The fixed title/Close row remains reachable while the
        // details body scrolls at large text scales.
        return SafeArea(
          child: LayoutBuilder(
            builder: (layoutContext, viewport) {
              final availableHeight = viewport.maxHeight.isFinite
                  ? viewport.maxHeight
                  : MediaQuery.sizeOf(layoutContext).height;
              final maxSheetHeight = availableHeight * 0.92;
              final horizontalPadding = viewport.maxWidth < 360
                  ? AppSpacing.x3
                  : AppSpacing.x5;
              final verticalPadding = viewport.maxHeight < 480
                  ? AppSpacing.x2
                  : AppSpacing.x4;
              final bottomPadding = viewport.maxHeight < 480
                  ? AppSpacing.x2
                  : AppSpacing.x5;
              return ConstrainedBox(
                constraints: BoxConstraints(maxHeight: maxSheetHeight),
                child: Padding(
                  padding: EdgeInsets.fromLTRB(
                    horizontalPadding,
                    verticalPadding,
                    horizontalPadding,
                    bottomPadding,
                  ),
                  child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      const Expanded(
                        child: Text('File details', style: AppText.title),
                      ),
                      const SizedBox(width: 12),
                      TextActionButton(
                        label: 'Close',
                        icon: Icons.close,
                        onPressed: () => Navigator.of(sheetContext).pop(),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Flexible(
                    child: SingleChildScrollView(
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                Text(
                  displayTitle,
                  style: AppText.fileName.copyWith(fontSize: 18, height: 1.4),
                ),
                const SizedBox(height: AppSpacing.x2),
                if (isAudio)
                  _audioHero(sheetContext, c, candidate)
                else if (_isTextPreviewCandidate(candidate))
                  _documentTextHero(sheetContext, c, candidate)
                else
                  Semantics(
                    label:
                        'Preview of ${candidate.displayName ?? candidate.candidateId}',
                    child: ClipRRect(
                      borderRadius: AppRadius.mediumBorder,
                      child: FutureBuilder<CandidatePreview>(
                        future: c.previewFor(candidate.candidateId),
                        builder: (context, snapshot) {
                          final preview = snapshot.data;
                          if (preview != null &&
                              preview.available &&
                              preview.filePath != null) {
                            return ConstrainedBox(
                              // Bound genuine images while preserving their
                              // aspect ratio; text placeholders may grow
                              // naturally inside the scrollable body.
                              constraints: BoxConstraints(
                                maxHeight:
                                    MediaQuery.sizeOf(context).height * 0.45,
                              ),
                              child: Image.file(
                                File(preview.filePath!),
                                fit: BoxFit.contain,
                                errorBuilder: (context, error, stackTrace) =>
                                    _detailsUnavailable(context, candidate),
                              ),
                            );
                          }
                          if (snapshot.connectionState ==
                                  ConnectionState.waiting &&
                              preview == null) {
                            return Container(
                              constraints: const BoxConstraints(
                                minHeight: 112,
                              ),
                              color: AppColors.surfaceRaised,
                              alignment: Alignment.center,
                              child: const SizedBox(
                                width: 24,
                                height: 24,
                                child: CircularProgressIndicator(
                                  strokeWidth: 2,
                                ),
                              ),
                            );
                          }
                          return _detailsUnavailable(context, candidate);
                        },
                      ),
                    ),
                  ),
                const SizedBox(height: AppSpacing.x2),
                RecoveryEvidenceBadge(candidate: candidate),
                const SizedBox(height: AppSpacing.x2),
                Wrap(
                  spacing: AppSpacing.x4,
                  runSpacing: 6,
                  children: [
                    _fact('Type', _typeLabel(candidate)),
                    _fact(
                      'Category',
                      switch (candidate.category) {
                        FileCategory.photo => 'Photo',
                        FileCategory.video => 'Video',
                        FileCategory.audio => 'Audio',
                        FileCategory.document => 'Document',
                        FileCategory.archive => 'Archive',
                        FileCategory.other => 'Other',
                      },
                    ),
                    _fact('Where', _domainLabel(candidate.domain)),
                    if (candidate.locatorKind ==
                        LocatorKind.embeddedInContainer)
                      _fact('Recovered from', 'Inside another file'),
                    if (candidate.sizeBytes != null)
                      _fact('Size', _sizeLabel(candidate.sizeBytes!)),
                    if ((candidate.category == FileCategory.video ||
                            candidate.category == FileCategory.audio) &&
                        candidate.durationMs != null)
                      _fact('Duration', _durationLabel(candidate.durationMs!)),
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
                    if (candidate.capturedAtEpochMs != null)
                      _fact(
                        'Date taken',
                        _expiryLabel(candidate.capturedAtEpochMs!),
                      ),
                    if (candidate.pageCount != null)
                      _fact('Pages', '${candidate.pageCount}'),
                    if (candidate.encrypted)
                      _fact('Encryption', 'Password-protected'),
                  ],
                ),
                const SizedBox(height: AppSpacing.x2),
                Text(
                  _evidenceDescription(candidate),
                  style: AppText.secondary,
                ),
                if (candidate.category == FileCategory.video) ...[
                  const SizedBox(height: AppSpacing.x1),
                  const Text(
                    'This is a still preview frame. Video playback is not available in this view.',
                    style: AppText.caption,
                  ),
                ],
                if (candidate.category == FileCategory.archive) ...[
                  const SizedBox(height: AppSpacing.x1),
                  Text(
                    candidate.fileFormat == FileFormat.rar ||
                            candidate.fileFormat == FileFormat.sevenZip
                        ? 'This archive format is identified, but contents are not inspected here.'
                        : 'Only validated archive information is shown. Nothing is automatically extracted or run.',
                    style: AppText.caption,
                  ),
                ],
                ExpansionTile(
                  tilePadding: EdgeInsets.zero,
                  childrenPadding: const EdgeInsets.only(bottom: AppSpacing.x2),
                  title: const Text('Additional file checks', style: AppText.bodySmall),
                  children: [
                    Wrap(
                      spacing: AppSpacing.x4,
                      runSpacing: AppSpacing.x2,
                      children: [
                        _fact('Hash state', candidate.hashVerificationState.name),
                        if (candidate.sha256 != null) _fact('Fingerprint', hashLabel),
                        _fact(
                          'Active-copy check',
                          switch (candidate.existingMediaRelationship) {
                            ExistingMediaRelationship.identicalActiveCopyExists => 'Identical active copy found',
                            ExistingMediaRelationship.isActiveMedia => 'Candidate is active media',
                            ExistingMediaRelationship.none => 'No identical active copy found',
                            ExistingMediaRelationship.unknown => 'Not established',
                          },
                        ),
                        _fact('Source domain', _domainLabel(candidate.domain)),
                      ],
                    ),
                  ],
                ),
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.unknown) ...[
                  const SizedBox(height: 6),
                  Text(
                    candidate.restorationEligibility ==
                            RestorationEligibility.ineligible
                        ? (isAudio
                            ? 'We couldn’t confirm whether a copy is still in '
                                'your library. This copy is shown exactly '
                                'as found and cannot be restored from here.'
                            : 'We couldn’t confirm whether a copy is still in '
                                'your gallery. This copy is shown exactly '
                                'as found and cannot be restored from here.')
                        : (isAudio
                            ? 'We couldn’t confirm whether a copy is still in '
                                'your library. Restoration is still available; '
                                'the exact file is kept separate unless a '
                                'matching copy is proven at restore time.'
                            : 'We couldn’t confirm whether a copy is still in '
                                'your gallery. Restoration is still available; '
                                'the exact file is kept separate unless a '
                                'matching copy is proven at restore time.'),
                    style: AppText.secondary,
                  ),
                ],
                if (candidate.hashVerificationState ==
                    HashVerificationState.deferred) ...[
                  const SizedBox(height: 6),
                  Text(
                    candidate.restorationEligibility ==
                            RestorationEligibility.ineligible
                        ? 'This is a large file, so its exact '
                            'fingerprint hasn’t been fully read yet.'
                        : 'This is a large file, so its exact fingerprint '
                            'hasn’t been fully read yet. It will be verified '
                            'before and after restoration — it is never silently '
                            'merged with another file.',
                    style: AppText.secondary,
                  ),
                ],
                if (candidate.existingMediaRelationship ==
                    ExistingMediaRelationship.identicalActiveCopyExists) ...[
                  const SizedBox(height: 6),
                  Text(
                    isAudio
                        ? 'An identical copy is still in your library.'
                        : 'An identical copy is still in your gallery.',
                    style: AppText.secondary,
                  ),
                ],
                if (restoreOutcome != null) ...[
                  const SizedBox(height: 10),
                  _restoreOutcomeLine(context, c, restoreOutcome, candidate),
                ],
                const SizedBox(height: 14),
                if (isRestored)
                  SecondaryButton(
                    label: _restoredWords(candidate, restoreOutcome),
                    icon: Icons.check_circle_outline,
                    onPressed: null,
                  )
                else if (candidate.restorationEligibility ==
                    RestorationEligibility.ineligible)
                  SecondaryButton(
                    label: 'Not restorable from this copy',
                    icon: Icons.block_outlined,
                    onPressed: null,
                  )
                else if (restorable)
                  PrimaryButton(
                    label: 'Restore this file',
                    icon: Icons.restore_outlined,
                    busy: c.isScanning || c.restoreInFlight,
                    onPressed: () async {
                      // Close first so sheet-context actions never
                      // outlive the sheet.
                      Navigator.of(sheetContext).pop();
                      await c.restoreCandidateIds([candidate.candidateId]);
                    },
                  ),
                ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
          );
            },
          ),
        );
      },
    );
    // Closing the sheet stops any playback started from it — audio
    // never continues unseen after the user leaves.
    sheet.whenComplete(() {
      if (c.isPlayingCandidate(candidate.candidateId) ||
          c.isStartingAudioCandidate(candidate.candidateId)) {
        c.stopAudioPlayback();
      }
    });
  }

  Widget _detailsUnavailable(
    BuildContext context,
    RecoveryCandidate candidate,
  ) {
    final kindWord = _kindWord(candidate.category);
    final horizontalPadding = MediaQuery.sizeOf(context).width < 360
        ? AppSpacing.x2
        : AppSpacing.x3;
    // The second sentence follows the candidate's actual restoration
    // eligibility — a missing preview never, by itself, makes a copy
    // "preserved and restorable". Ineligible surviving copies and
    // carved artifacts are shown exactly as found; only candidates
    // the engine itself deems restorable are described as such.
    final eligibilityLine =
        candidate.restorationEligibility ==
                RestorationEligibility.ineligible
            ? 'This copy is shown exactly as found and cannot be '
                'restored from here.'
            : 'The file itself is unaffected and can still be restored.';
    final (icon, body) = switch (candidate.category) {
      FileCategory.video => (
          Icons.videocam_off_outlined,
          'A preview frame couldn’t be read for this video. '
              '$eligibilityLine',
        ),
      _ => (
          Icons.broken_image_outlined,
          'The $kindWord couldn’t be read for preview. '
              '$eligibilityLine',
        ),
    };
    return Container(
      width: double.infinity,
      color: AppColors.surfaceRaised,
      padding: EdgeInsets.symmetric(
        horizontal: horizontalPadding,
        vertical: AppSpacing.x3,
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 24, color: AppColors.textMuted),
          const SizedBox(height: AppSpacing.x1),
          Text(
            'Preview unavailable',
            style: AppText.body,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: AppSpacing.x1),
          Text(
            body,
            style: AppText.secondary,
            textAlign: TextAlign.center,
          ),
        ],
      ),
    );
  }

  ({String title, String meaning, Color color, IconData icon})
      _accessPresentation(
    PhotoAccessState? state,
    bool loaded, {
    required bool checking,
    required bool failed,
  }) {
    if (!loaded || state == null) {
      return (
        title: checking
            ? 'Checking photo access…'
            : failed
                ? 'Photo access status unverified'
                : 'Photo access not checked',
        meaning: checking
            ? 'Reading the permissions granted to this app.'
            : 'Android did not confirm the current permission state.',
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

  ({String title, String meaning, Color color, IconData icon})
      _documentAccessPresentation(ScanController c) {
    if (!c.capabilitiesFresh || !c.safGrantsFresh) {
      final checking = c.capabilitiesLoading;
      return (
        title: 'Documents & archives',
        meaning: checking
            ? 'Checking authorized folder access…'
            : 'Folder access status could not be confirmed. Refresh device status in Settings.',
        color: AppColors.neutral,
        icon: Icons.description_outlined,
      );
    }
    final safReady = c.safGrants.isNotEmpty ||
        c.capabilities?.safAccess.status == CapabilityStatus.available ||
        c.capabilities?.safAccess.status == CapabilityStatus.limited;
    final legacyStorageReady = c.capabilities?.categoryAccess.any(
          (entry) =>
              entry.category == FileCategory.document &&
              entry.reasonCode == 'legacy_storage_access' &&
              entry.status == CapabilityStatus.available,
        ) ??
        false;
    final ready = safReady || legacyStorageReady;
    return (
      title: 'Documents & archives',
      meaning: safReady
          ? 'Searches are limited to the folder trees you authorized.'
          : legacyStorageReady
              ? 'Supported documents and ZIP archives can be searched in accessible shared storage.'
              : 'Grant a folder in Settings to search supported documents and ZIP archives.',
      color: ready ? AppColors.accent : AppColors.warning,
      icon: Icons.description_outlined,
    );
  }

  IconData _fileFormatIcon(RecoveryCandidate candidate) =>
      switch (candidate.fileFormat) {
        FileFormat.pdf => Icons.picture_as_pdf_outlined,
        FileFormat.doc ||
        FileFormat.docx ||
        FileFormat.odt =>
          Icons.description_outlined,
        FileFormat.xls ||
        FileFormat.xlsx ||
        FileFormat.csv ||
        FileFormat.ods =>
          Icons.table_chart_outlined,
        FileFormat.ppt ||
        FileFormat.pptx ||
        FileFormat.odp =>
          Icons.slideshow_outlined,
        FileFormat.zip => Icons.archive_outlined,
        _ => Icons.text_snippet_outlined,
      };

  bool _isTextPreviewCandidate(RecoveryCandidate candidate) =>
      !candidate.encrypted &&
      ((candidate.category == FileCategory.document &&
              candidate.fileFormat != FileFormat.pdf) ||
          candidate.category == FileCategory.archive);

  /// Genuine bounded text preview (Phase 5A): the native generator's
  /// own excerpt/listing of this candidate's bytes, shown as text —
  /// never interpreted as markup or executed.
  Widget _documentTextHero(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    return Semantics(
      label:
          'Preview text of ${candidate.displayName ?? candidate.candidateId}',
      child: Container(
        width: double.infinity,
        padding: const EdgeInsets.all(AppSpacing.x3),
        decoration: BoxDecoration(
          color: AppColors.surfaceRaised,
          borderRadius: AppRadius.mediumBorder,
        ),
        child: FutureBuilder<CandidatePreview>(
          future: c.previewFor(candidate.candidateId),
          builder: (context, snapshot) {
            final preview = snapshot.data;
            if (preview != null &&
                preview.available &&
                preview.filePath != null) {
              return FutureBuilder<String>(
                future: _readPreviewText(preview.filePath!),
                builder: (context, textSnapshot) {
                  final text = textSnapshot.data;
                  if (text == null) {
                    return const Center(
                      child: SizedBox(
                        width: 18,
                        height: 18,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      ),
                    );
                  }
                  // No inner scroll region: the details-sheet body
                  // scrolls as the single bounded scrollable (nested
                  // same-axis scrollables would fight over gestures
                  // and risk unbounded layouts).
                  return SelectableText(text, style: AppText.technical);
                },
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
            return _detailsUnavailable(context, candidate);
          },
        ),
      ),
    );
  }

  Future<String> _readPreviewText(String path) async {
    final bytes = await File(path).readAsBytes();
    final bounded = bytes.length > 32000 ? bytes.sublist(0, 32000) : bytes;
    return utf8.decode(bounded, allowMalformed: true);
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


  /// Evidence-tier description for the details sheet. E1/E2 keep their
  /// confirmed-deletion wording; E3/E4 walk discoveries state plainly
  /// that deletion was NOT confirmed — a hidden name, a `.nomedia` file
  /// or a missing gallery entry is not proof a photo was deleted.
  String _evidenceDescription(RecoveryCandidate candidate) =>
      RecoveryGuidanceCopy.evidenceFor(candidate);

  Future<void> _handleGuidanceAction(
    BuildContext context,
    ScanController c,
    RecoveryGuidanceAction action,
  ) async {
    final engine = const RecoveryGuidanceEngine();
    final freshContext = c.recoveryGuidanceContext;
    final current = engine.evaluate(freshContext);
    if (current?.action != action ||
        !engine.isActionAvailable(action, freshContext)) {
      return;
    }
    switch (action.kind) {
      case GuidanceActionKind.openSettings:
        onOpenSettings();
      case GuidanceActionKind.requestPhotoAccess:
        await c.requestAccessForScopes(const [ScanScope.photo]);
      case GuidanceActionKind.requestVideoAccess:
        await c.requestAccessForScopes(const [ScanScope.video]);
      case GuidanceActionKind.requestAudioAccess:
        await c.requestAccessForScopes(const [ScanScope.audio]);
      case GuidanceActionKind.selectFolder:
        await c.requestSafAccess();
      case GuidanceActionKind.refreshDeviceStatus:
        await c.refreshCapabilities();
      case GuidanceActionKind.continueIncompleteScan:
        if (c.canContinueIncomplete) {
          await c.startScan(continueIncomplete: true);
        }
      case GuidanceActionKind.retryCurrentScope:
        final scope = action.scope;
        if (scope != null && c.lastScanScope == scope && !c.isScanning) {
          await c.startScan(scope: scope);
        }
    }
  }

  String _domainLabel(SourceDomain domain) => switch (domain) {
        SourceDomain.galleryCamera => 'Gallery / Camera',
        SourceDomain.downloadsSaved => 'Downloads / Saved',
        SourceDomain.screenshots => 'Screenshots',
        SourceDomain.messagingShared => 'Messaging / Shared',
        SourceDomain.backupShared => 'Shared',
        SourceDomain.cacheThumbnails => 'Caches',
        SourceDomain.sdCardOtherStorage => 'SD / Other',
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

/// Search field remains editable while progressive candidate events rebuild
/// the surrounding sliver tree. It filters the retained authoritative set.
class _CandidateSearchField extends StatefulWidget {
  const _CandidateSearchField({required this.controller});

  final ScanController controller;

  @override
  State<_CandidateSearchField> createState() => _CandidateSearchFieldState();
}

class _CandidateSearchFieldState extends State<_CandidateSearchField> {
  late final TextEditingController _textController;

  @override
  void initState() {
    super.initState();
    _textController = TextEditingController(
      text: widget.controller.candidateQuery,
    );
    widget.controller.addListener(_syncQuery);
  }

  @override
  void didUpdateWidget(covariant _CandidateSearchField oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.controller != widget.controller) {
      oldWidget.controller.removeListener(_syncQuery);
      widget.controller.addListener(_syncQuery);
      _syncQuery();
    }
  }

  void _syncQuery() {
    final query = widget.controller.candidateQuery;
    if (_textController.text == query) return;
    _textController.value = TextEditingValue(
      text: query,
      selection: TextSelection.collapsed(offset: query.length),
    );
  }

  @override
  void dispose() {
    widget.controller.removeListener(_syncQuery);
    _textController.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => TextField(
        controller: _textController,
        textInputAction: TextInputAction.search,
        onChanged: widget.controller.setCandidateQuery,
        decoration: InputDecoration(
          hintText: 'Search names or formats',
          prefixIcon: const Icon(Icons.search, semanticLabel: 'Search results'),
          suffixIcon: _textController.text.isEmpty
              ? null
              : IconButton(
                  key: const ValueKey<String>('candidate-search-clear'),
                  tooltip: 'Clear search',
                  onPressed: () {
                    _textController.clear();
                    widget.controller.setCandidateQuery('');
                  },
                  icon: const Icon(Icons.close),
                ),
          filled: true,
          fillColor: AppColors.surfaceRaised,
          contentPadding: const EdgeInsets.symmetric(
            horizontal: AppSpacing.x3, vertical: AppSpacing.x3,
          ),
          border: OutlineInputBorder(
            borderRadius: AppRadius.mediumBorder,
            borderSide: const BorderSide(color: AppColors.border),
          ),
          enabledBorder: OutlineInputBorder(
            borderRadius: AppRadius.mediumBorder,
            borderSide: const BorderSide(color: AppColors.border),
          ),
          focusedBorder: OutlineInputBorder(
            borderRadius: AppRadius.mediumBorder,
            borderSide: const BorderSide(color: AppColors.focus, width: 1.5),
          ),
        ),
      );
}
