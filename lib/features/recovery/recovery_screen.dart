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
      slivers: [
        SliverPadding(
          padding: const EdgeInsets.fromLTRB(
            AppSpacing.screenMargin,
            12,
            AppSpacing.screenMargin,
            24,
          ),
          sliver: SliverMainAxisGroup(
            slivers: [
              SliverToBoxAdapter(
                child: Center(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(
                        maxWidth: AppSpacing.maxContentWidth),
                    child: Column(
                      children: [
                        AppHeader(
                          title: 'All File Recovery',
                          subtitle: 'Recover deleted photos, videos and audio',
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
                        if (c.phase == ScanPhase.idle &&
                            c.terminal == null) ...[
                          const SizedBox(height: 16),
                          const EmptyState(
                            icon: Icons.photo_library_outlined,
                            title: 'No scan yet',
                            message:
                                'Recoverable photos, videos and audio will appear '
                                'here, labelled exactly as found.',
                          ),
                        ],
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
                  maxExtent: AppSpacing.maxContentWidth,
                  sliver: SliverMainAxisGroup(
                    slivers: _candidateSlivers(context, c),
                  ),
                ),
              const SliverToBoxAdapter(
                child: Center(
                  child: ConstrainedBox(
                    constraints: BoxConstraints(
                        maxWidth: AppSpacing.maxContentWidth),
                    child: Column(
                      children: [
                        SizedBox(height: 14),
                        Text(
                          'Offline only · Your files never leave this device',
                          style: AppText.caption,
                          textAlign: TextAlign.center,
                        ),
                      ],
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
    final loaded = c.capabilities != null;
    final photo = _accessPresentation(c.photoAccess, loaded);
    final video = _mediaAccessPresentation(
      c.videoAccess,
      loaded,
      checkingTitle: 'Checking video access…',
      deniedTitle: 'Video access denied',
      deniedMeaning: 'Recovery can’t search videos until access is allowed.',
      selectedTitle: 'Selected videos only',
      selectedMeaning: 'Only the videos you chose can be searched.',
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
      checkingTitle: 'Checking audio access…',
      deniedTitle: 'Audio access denied',
      deniedMeaning: 'Recovery can’t search audio until access is allowed.',
      selectedTitle: 'Selected audio only',
      selectedMeaning: 'Only the audio you chose can be searched.',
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
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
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
                allowLabel: 'Allow photo access',
              ),
              const SizedBox(height: 12),
              _accessRow(
                presentation: video,
                onAllow: (c.videoAccess == MediaAccessState.denied ||
                        c.videoAccess == MediaAccessState.selectedAccess)
                    ? () =>
                        c.requestAccessForScopes(const [ScanScope.video])
                    : null,
                allowLabel: 'Allow video access',
              ),
              const SizedBox(height: 12),
              _accessRow(
                presentation: audio,
                onAllow: c.audioAccess == MediaAccessState.denied
                    ? () =>
                        c.requestAccessForScopes(const [ScanScope.audio])
                    : null,
                allowLabel: 'Allow audio access',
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
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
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
              child: Icon(
                presentation.icon,
                size: 19,
                color: presentation.color,
              ),
            ),
            const SizedBox(width: 11),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(presentation.title, style: AppText.body),
                  const SizedBox(height: 1),
                  Text(presentation.meaning, style: AppText.secondary),
                ],
              ),
            ),
          ],
        ),
        // Only the in-context permission request belongs here; folder
        // grants, refresh and storage details live in Settings /
        // Engineering Diagnostics. Each category asks independently.
        if (onAllow != null) ...[
          const SizedBox(height: 10),
          Align(
            alignment: Alignment.centerLeft,
            child: SecondaryButton(
              label: allowLabel,
              icon: Icons.lock_open_outlined,
              onPressed: onAllow,
            ),
          ),
        ],
      ],
    );
  }

  ({String title, String meaning, Color color, IconData icon})
      _mediaAccessPresentation(
    MediaAccessState? state,
    bool loaded, {
    required String checkingTitle,
    required String deniedTitle,
    required String deniedMeaning,
    required String selectedTitle,
    required String selectedMeaning,
    required String fullTitle,
    required String fullMeaning,
    required String legacyMeaning,
    required String unsupportedTitle,
    required String unsupportedMeaning,
  }) {
    if (!loaded || state == null) {
      return (
        title: checkingTitle,
        meaning: 'Reading the permissions granted to this app.',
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
          icon: Icons.video_library_outlined,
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

  Widget _scanSection(ScanController c) {
    final scanning = c.isScanning;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        PrimaryButton(
          label: 'Recover All Files',
          icon: Icons.search_outlined,
          busy: c.phase == ScanPhase.starting,
          onPressed: scanning ? null : () => _startCategoryScan(c, ScanScope.all),
        ),
        const SizedBox(height: 12),
        _categoryEntry(
          c,
          icon: Icons.photo_library_outlined,
          label: 'Photos',
          scope: ScanScope.photo,
          category: FileCategory.photo,
        ),
        const SizedBox(height: 8),
        _categoryEntry(
          c,
          icon: Icons.video_library_outlined,
          label: 'Videos',
          scope: ScanScope.video,
          category: FileCategory.video,
        ),
        const SizedBox(height: 8),
        _categoryEntry(
          c,
          icon: Icons.audiotrack_outlined,
          label: 'Audio',
          scope: ScanScope.audio,
          category: FileCategory.audio,
        ),
        const SizedBox(height: 8),
        _categoryEntry(
          c,
          icon: Icons.description_outlined,
          label: 'Documents',
          scope: ScanScope.document,
          category: FileCategory.document,
        ),
        const SizedBox(height: 8),
        _categoryEntry(
          c,
          icon: Icons.archive_outlined,
          label: 'Other files',
          scope: ScanScope.other,
          category: FileCategory.archive,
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

  /// In-context permission request for the scope's planes, then the
  /// scoped scan. Permission state is always re-read from the OS by the
  /// native side; a denied category simply authorises no source and the
  /// terminal panel says so honestly.
  Future<void> _startCategoryScan(ScanController c, ScanScope scope) async {
    if (c.isScanning) return;
    await c.requestAccessForScopes([scope]);
    if (c.isScanning) return;
    await c.startScan(scope: scope);
  }

  /// One category scan entry (Photos / Videos / Audio). Tappable rows
  /// with an honest access subtitle from the capability snapshot.
  /// Documents/Other deliberately have no entry: no engine exists for
  /// them in this build, and a dead button would be a false promise.
  Widget _categoryEntry(
    ScanController c, {
    required IconData icon,
    required String label,
    required ScanScope scope,
    required FileCategory category,
  }) {
    final scanning = c.isScanning;
    return Semantics(
      button: true,
      enabled: !scanning,
      label: 'Recover $label',
      child: SurfacePanel(
        padding: EdgeInsets.zero,
        child: ClipRRect(
          borderRadius: AppRadius.largeBorder,
          child: InkWell(
            onTap: scanning ? null : () => _startCategoryScan(c, scope),
            child: Container(
              constraints: const BoxConstraints(minHeight: 56),
              padding:
                  const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
              child: Row(
                children: [
                  Container(
                    width: 40,
                    height: 40,
                    decoration: BoxDecoration(
                      color: AppColors.surfaceRaised,
                      borderRadius: AppRadius.smallBorder,
                    ),
                    child: Icon(icon, size: 20, color: AppColors.accent),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Text(label, style: AppText.body),
                        const SizedBox(height: 1),
                        Text(
                          _categoryStatusText(c, category),
                          style: AppText.secondary,
                        ),
                      ],
                    ),
                  ),
                  const Icon(
                    Icons.chevron_right,
                    size: 20,
                    color: AppColors.textMuted,
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  String _categoryStatusText(ScanController c, FileCategory category) {
    final caps = c.capabilities;
    if (caps == null) return 'Checking access…';
    CategoryAccess? entry;
    for (final candidate in caps.categoryAccess) {
      if (candidate.category == category) {
        entry = candidate;
        break;
      }
    }
    if (entry == null) return 'Tap to search';
    if (category == FileCategory.document ||
        category == FileCategory.archive) {
      return switch (entry.status) {
        CapabilityStatus.available => 'Access on — ready to search',
        CapabilityStatus.limited => 'Searches granted folders',
        CapabilityStatus.denied => 'Grant folders in Settings',
        CapabilityStatus.unsupported => 'Not available on this device',
        CapabilityStatus.inaccessible => 'Unavailable right now',
        CapabilityStatus.unmounted => 'Storage unavailable',
      };
    }
    return switch (entry.status) {
      CapabilityStatus.available => 'Access on — ready to search',
      CapabilityStatus.limited => 'Selected media only',
      CapabilityStatus.denied => 'Access needed — tap to allow',
      CapabilityStatus.unsupported => 'Not available on this device',
      CapabilityStatus.inaccessible => 'Unavailable right now',
      CapabilityStatus.unmounted => 'Storage unavailable',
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
    final color = terminalStateColor(state);
    final (title, body, icon) = switch (state) {
      ScanTerminalState.completed => (
          'Search complete',
          terminal.totalCandidates == 0
              ? (terminal.sources.any((s) => _walkSourceIds.contains(s.sourceId))
                  ? 'No deleted files were found in the system trash, and '
                      'no surviving or thumbnail copies were found in '
                      'accessible storage.'
                  : 'No deleted files were found in the system trash.')
              : '${terminal.totalCandidates} ${_fileWord(terminal.totalCandidates)} found. '
                  'Review the labelled results below.',
          Icons.check_circle_outline,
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
    final restorableIds =
        c.restorableCandidates.map((x) => x.candidateId).toSet();
    final visible = c.visibleCandidates;
    final visibleRestorable = visible
        .where((x) => restorableIds.contains(x.candidateId))
        .toList();
    final selectedCount = c.selectedRestorable.length;
    final report = c.lastRestoreReport;
    return [
      SliverToBoxAdapter(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const SizedBox(height: 20),
            SectionHeader(
              'Found files',
              trailing: StatusPill(
                label: '${c.candidates.length} found',
                color: AppColors.accent,
                maxWidth: 140,
              ),
            ),
            const SizedBox(height: AppSpacing.tightGap),
            _categoryFilterChips(c),
            if (visibleRestorable.isNotEmpty && !c.isScanning) ...[
              const SizedBox(height: AppSpacing.tightGap),
              Wrap(
                spacing: 12,
                runSpacing: 6,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  TextActionButton(
                    label: 'Select all',
                    icon: Icons.check_circle_outline,
                    onPressed: c.selectAllVisibleRestorable,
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
            if (visible.isEmpty)
              Text(
                'No ${_categoryPlural(c.categoryFilter)} in these results.',
                style: AppText.secondary,
              ),
          ],
        ),
      ),
      if (visible.isNotEmpty)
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
              Row(
                children: [
                  const Expanded(
                      child: LinearProgressIndicator(minHeight: 2)),
                  // Phase 8 corrections (§7): reachable cancellation — the
                  // coordinator cancels in-flight work and cleans up owned
                  // outputs; finalized successes are preserved.
                  TextButton(
                    onPressed: c.cancelRestore,
                    child: const Text('Cancel restore'),
                  ),
                ],
              ),
            ],
            if (c.lastRestoreReport != null && !c.restoreInFlight) ...[
              const SizedBox(height: AppSpacing.blockGap),
              Text(
                _restoreSummaryWords(c.lastRestoreReport!),
                style: AppText.caption.copyWith(color: AppColors.textMuted),
              ),
            ],
            if (visibleRestorable.isNotEmpty && !c.isScanning) ...[
              const SizedBox(height: AppSpacing.blockGap),
              SecondaryButton(
                label: c.restoreInFlight
                    ? 'Restoring…'
                    : selectedCount > 0
                        ? 'Restore $selectedCount selected'
                        : 'Restore ${visibleRestorable.length} '
                            '${_fileWord(visibleRestorable.length)}',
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
                            visibleRestorable
                                .map((x) => x.candidateId)
                                .toList(),
                          );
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
        ),
      ),
    ];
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
          padding: const EdgeInsets.symmetric(horizontal: 16),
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

  String _categoryPlural(FileCategory? category) => switch (category) {
        FileCategory.photo => 'photos',
        FileCategory.video => 'videos',
        FileCategory.audio => 'audio files',
        FileCategory.document => 'documents',
        FileCategory.archive => 'archives',
        FileCategory.other => 'other files',
        null => 'files',
      };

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
    final restorable = c.restorableCandidates
        .any((x) => x.candidateId == candidate.candidateId);
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    final isAudio = candidate.category == FileCategory.audio;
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
                    isAudio
                        ? 'A copy is still in your library'
                        : 'A copy is still in your gallery',
                    style: AppText.caption.copyWith(color: AppColors.accent),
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
                      color: AppColors.gold.withValues(alpha: 0.85),
                    ),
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
                  _restoreOutcomeLine(context, c, restoreOutcome, candidate),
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
  /// generator (photo decode / sampled video frame). Loading and
  /// unavailable states are honest tiles — never a stock or decorative
  /// substitute image. Audio has no still preview: an icon tile opens
  /// the details sheet, where playback is user-initiated.
  Widget _previewThumb(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    if (candidate.category == FileCategory.audio) {
      return Semantics(
        button: true,
        label: 'View audio details: $displayTitle',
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
            child: const Center(
              child: Icon(
                Icons.audiotrack_outlined,
                size: 24,
                color: AppColors.accent,
              ),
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
      return Semantics(
        button: true,
        label: 'View ${candidate.fileFormat == FileFormat.zip ? 'archive' : 'document'} details: $displayTitle',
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
            child: Center(
              child: Icon(icon, size: 24, color: AppColors.accent),
            ),
          ),
        ),
      );
    }
    final kindWord = _kindWord(candidate.category);
    final showDurationBadge = candidate.category == FileCategory.video &&
        candidate.durationMs != null;
    return Semantics(
      button: true,
      label: 'View $kindWord details: $displayTitle',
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
                  return Stack(
                    fit: StackFit.expand,
                    children: [
                      Image.file(
                        File(preview.filePath!),
                        width: 56,
                        height: 56,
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
                              color: Colors.black.withValues(alpha: 0.72),
                              borderRadius: BorderRadius.circular(4),
                            ),
                            child: Text(
                              _durationLabel(candidate.durationMs!),
                              style: const TextStyle(
                                color: Colors.white,
                                fontSize: 10,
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
    final destination = _destinationLabel(outcome.destinationUri);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 14, color: color),
            const SizedBox(width: 5),
            Flexible(child: Text(text, style: AppText.caption.copyWith(color: color))),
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

  String _failureWords(FailureReason reason) => switch (reason) {
        FailureReason.none => 'unknown reason',
        FailureReason.permissionDenied => 'permission needed',
        FailureReason.volumeUnmounted => 'storage unavailable',
        FailureReason.sourceFailed => 'recovery error',
        FailureReason.invalidImage => 'file couldn’t be read',
        FailureReason.decodeFailed => 'file couldn’t be read',
        FailureReason.ioError => 'storage error',
        FailureReason.staleCandidate => 'no longer in the trash',
        FailureReason.hashMismatch => 'file changed',
        FailureReason.userCancelled => 'cancelled',
        FailureReason.restorationUnavailable => 'restore unavailable',
        FailureReason.insufficientSpace => 'not enough storage space',
        FailureReason.destinationUnavailable => 'destination unavailable',
        FailureReason.sourceChanged => 'file changed since the scan',
        FailureReason.integrityVerificationFailed =>
          'saved copy failed verification',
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
  ]) =>
      switch (outcome?.restorationMethod) {
        RestorationMethod.recoveredCopy =>
          'Recovered copy saved to File Recovery',
        RestorationMethod.thumbnailCopy => 'Recovered thumbnail saved',
        RestorationMethod.cacheCopy => 'Recovered cached copy saved',
        RestorationMethod.embeddedExtraction =>
          'Recovered embedded image saved',
        _ => switch (candidate?.category) {
            FileCategory.video => 'Restored to your videos',
            FileCategory.audio => 'Restored to your music',
            _ => 'Restored to your gallery',
          },
      };

  String _restoreSummaryWords(RestoreReport report) {
    // Phase 9 (§29): restored-by-untrash outcomes carry their honest
    // verification state — a state change alone is never presented as
    // verified. Unverified restored items are called out separately.
    final unverifiedRestored = report.items
        .where((i) =>
            i.status == RestorationStatus.restored &&
            i.hashVerificationState != HashVerificationState.verified)
        .length;
    final parts = <String>[
      '${report.restoredCount} restored',
      if (unverifiedRestored > 0)
        '$unverifiedRestored restored unverified',
      '${report.failedCount} failed',
      '${report.skippedCount} skipped',
      if (report.cancelledCount > 0) '${report.cancelledCount} cancelled',
    ];
    return 'Last restore: ${parts.join(' \u00b7 ')}';
  }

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
    final playing = c.isPlayingCandidate(candidate.candidateId);
    final displayTitle = candidate.displayName ?? candidate.candidateId;
    return Container(
      constraints: const BoxConstraints(minHeight: 148),
      decoration: BoxDecoration(
        color: AppColors.surfaceRaised,
        borderRadius: AppRadius.largeBorder,
        border: Border.all(color: AppColors.border),
      ),
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(
            playing ? Icons.graphic_eq : Icons.audiotrack_outlined,
            size: 40,
            color: AppColors.accent,
          ),
          const SizedBox(height: 10),
          SecondaryButton(
            label: playing ? 'Stop playback' : 'Play audio',
            icon: playing ? Icons.stop_outlined : Icons.play_arrow_outlined,
            onPressed: () async {
              if (playing) {
                c.stopAudioPlayback();
                return;
              }
              final started = await c.playAudioFor(candidate.candidateId);
              if (!started && context.mounted) {
                ScaffoldMessenger.of(context).showSnackBar(
                  const SnackBar(
                    content: Text('This audio couldn’t be played.'),
                  ),
                );
              }
            },
          ),
          if (candidate.durationMs != null && candidate.durationMs! > 0) ...[
            const SizedBox(height: 8),
            Text(
              'Duration ${_durationLabel(candidate.durationMs!)}',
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
  }

  void _showCandidateDetails(
    BuildContext context,
    ScanController c,
    RecoveryCandidate candidate,
  ) {
    final restoreOutcome = c.restoreResultFor(candidate.candidateId);
    final isRestored = restoreOutcome?.status == RestorationStatus.restored;
    final restorable = c.restorableCandidates
        .any((x) => x.candidateId == candidate.candidateId);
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
        // The sheet is height-bounded and its body scrolls: preview +
        // facts + evidence + actions can exceed a small viewport at
        // large text scales, and every part must stay reachable
        // without overflow. Title and Close stay pinned outside the
        // scrollable region so Close is always accessible; the image
        // preview is height-bounded below.
        final maxSheetHeight =
            MediaQuery.of(sheetContext).size.height * 0.92;
        return SafeArea(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 20),
            child: ConstrainedBox(
              constraints: BoxConstraints(maxHeight: maxSheetHeight),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(
                        child: Text(
                          displayTitle,
                          style: AppText.title,
                          maxLines: 3,
                          overflow: TextOverflow.ellipsis,
                        ),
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
                if (isAudio)
                  _audioHero(sheetContext, c, candidate)
                else if (_isTextPreviewCandidate(candidate))
                  _documentTextHero(sheetContext, c, candidate)
                else
                  Semantics(
                    label:
                        'Preview of ${candidate.displayName ?? candidate.candidateId}',
                    child: ConstrainedBox(
                      // Bound tall portrait previews while preserving
                      // aspect ratio (BoxFit.contain letterboxes).
                      constraints: BoxConstraints(
                        maxHeight:
                            MediaQuery.of(sheetContext).size.height * 0.45,
                      ),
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
                                  _detailsUnavailable(candidate),
                            );
                          }
                          if (snapshot.connectionState ==
                                  ConnectionState.waiting &&
                              preview == null) {
                            return Container(
                              height: 160,
                              color: AppColors.surfaceRaised,
                              alignment: Alignment.center,
                              child: const SizedBox(
                                width: 26,
                                height: 26,
                                child: CircularProgressIndicator(
                                  strokeWidth: 2.5,
                                ),
                              ),
                            );
                          }
                          return _detailsUnavailable(candidate);
                        },
                      ),
                    ),
                    ),
                  ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 16,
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
                    _fact('Hash', hashLabel),
                    _fact(
                      'Active copy',
                      switch (candidate.existingMediaRelationship) {
                        ExistingMediaRelationship
                            .identicalActiveCopyExists => 'Still exists',
                        ExistingMediaRelationship.isActiveMedia =>
                          'Is the active file',
                        ExistingMediaRelationship.none => 'No identical copy',
                        ExistingMediaRelationship.unknown => 'Unknown',
                      },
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
                const SizedBox(height: 10),
                Text(
                  _evidenceDescription(candidate),
                  style: AppText.secondary,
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
          ),
        );
      },
    );
    // Closing the sheet stops any playback started from it — audio
    // never continues unseen after the user leaves.
    sheet.whenComplete(() {
      if (c.isPlayingCandidate(candidate.candidateId)) {
        c.stopAudioPlayback();
      }
    });
  }

  Widget _detailsUnavailable(RecoveryCandidate candidate) {
    final kindWord = _kindWord(candidate.category);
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
      height: 160,
      color: AppColors.surfaceRaised,
      alignment: Alignment.center,
      padding: const EdgeInsets.symmetric(horizontal: 20),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 30, color: AppColors.textMuted),
          const SizedBox(height: 8),
          Text('Preview unavailable', style: AppText.body),
          const SizedBox(height: 4),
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

  ({String title, String meaning, Color color, IconData icon})
      _documentAccessPresentation(ScanController c) {
    CapabilityStatus? status;
    final access = c.capabilities?.categoryAccess;
    if (access != null) {
      for (final entry in access) {
        if (entry.category == FileCategory.document) {
          status = entry.status;
          break;
        }
      }
    }
    final ready = status == CapabilityStatus.available ||
        status == CapabilityStatus.limited;
    return (
      title: 'Documents & archives',
      meaning: ready
          ? 'Ready to search readable documents and archives.'
          : 'Grant a folder in Settings to search documents and archives.',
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
        padding: const EdgeInsets.all(12),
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
            return _detailsUnavailable(candidate);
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
        RecoveryClass.existingMedia =>
          ('Existing ${_kindWord(candidate.category)}', AppColors.neutral),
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
  String _evidenceDescription(RecoveryCandidate candidate) {
    final kind = _kindWord(candidate.category);
    return switch (candidate.evidenceTier) {
      EvidenceTier.e1MediaStoreTrashed =>
        'Confirmed in the system trash. '
            'Restoring puts this exact $kind back where it was.',
      EvidenceTier.e2OemBin =>
        'Found in a system recovery bin. '
            'Restoring puts this exact $kind back where it was.',
      EvidenceTier.e3SurvivingCopy =>
        'A surviving copy of a $kind found in storage. It was not '
            'confirmed as deleted — it may be a remaining copy.',
      EvidenceTier.e4ThumbnailQuality =>
        candidate.qualityClass == QualityClass.thumbnailSize
            ? 'A smaller thumbnail copy found in a cache or thumbnail '
                'store. This is a reduced-size copy, not the original '
                '$kind.'
            : 'A copy found in a cache or thumbnail store, shown at '
                'its measured size.',
      EvidenceTier.none => 'Found in storage. Deletion was not confirmed.',
    };
  }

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
        SourceDomain.backupShared => 'Backup',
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
