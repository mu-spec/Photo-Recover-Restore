// Engineering Diagnostics — every technical detail removed from the primary
// customer surface lives here: Android API level, bridge contract version,
// raw capability states, storage-volume identities, scan session ids,
// internal failure codes, per-source diagnostics, SAF grant URIs, and the
// manual verification actions. All values are live engine state; nothing
// is fabricated or hard-coded.
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../components/app_components.dart';
import '../../domain/recovery_models.dart';
import '../../state/scan_controller.dart';
import '../../theme/app_theme.dart';
import '../../theme/design_tokens.dart';

class DiagnosticsScreen extends StatelessWidget {
  const DiagnosticsScreen({super.key, required this.controller});

  final ScanController controller;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Engineering Diagnostics'),
        actions: [
          IconButton(
            onPressed: controller.refreshCapabilities,
            icon: const Icon(Icons.refresh),
            tooltip: 'Refresh capabilities',
          ),
        ],
      ),
      body: AnnotatedRegion<SystemUiOverlayStyle>(
        value: AppSystemBars.overlay,
        child: SafeArea(
          top: false,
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
    final caps = c.capabilities;
    return AppContentFrame(
      child: ListView(
        key: const ValueKey<String>('diagnostics-screen-scroll'),
        padding: EdgeInsets.fromLTRB(
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x2,
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x6,
        ),
          children: [
            const Text(
              'Engineering-only live state from the recovery engine. These values do not imply additional storage access.',
              style: AppText.caption,
            ),
            const SizedBox(height: AppSpacing.x2),
            if (c.hasError) ...[
              ErrorBanner(
                title: 'Bridge error [${c.errorCode}]',
                message: c.errorMessage ?? '',
                onRetry: c.refreshCapabilities,
              ),
              const SizedBox(height: AppSpacing.sectionGap),
            ],
            const SectionHeader('Device capabilities & bridge contract'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              child: caps == null
                  ? Text(
                      c.capabilitiesLoading
                          ? 'Loading capabilities…'
                          : 'No capability snapshot loaded yet.',
                      style: AppText.secondary,
                    )
                  : Column(
                      children: [
                        InfoRow(
                          label: 'Android API level',
                          value: '${caps.sdkInt}',
                        ),
                        InfoRow(
                          label: 'Bridge contract version',
                          value: '${caps.contractVersion}',
                        ),
                        InfoRow(
                          label: 'Photo access (raw)',
                          value: caps.photoAccess.name,
                        ),
                        InfoRow(
                          label: 'Video access (raw)',
                          value: caps.videoAccess.name,
                        ),
                        InfoRow(
                          label: 'Audio access (raw)',
                          value: caps.audioAccess.name,
                        ),
                        InfoRow(
                          label: 'MediaStore trash supported (API 30+)',
                          value: caps.mediaStoreTrashSupported ? 'Yes' : 'No',
                        ),
                        InfoRow(
                          label: 'All Files Access granted',
                          value: caps.allFilesAccessGranted ? 'Yes' : 'No',
                        ),
                      ],
                    ),
            ),
            const SizedBox(height: AppSpacing.blockGap),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                SecondaryButton(
                  label: 'Request photo access',
                  icon: Icons.lock_open_outlined,
                  onPressed: c.requestPhotoAccess,
                ),
                SecondaryButton(
                  label: 'Request video & audio access',
                  icon: Icons.lock_open_outlined,
                  onPressed: () => c.requestAccessForScopes(
                    const [ScanScope.video, ScanScope.audio],
                  ),
                ),
                SecondaryButton(
                  label: 'Grant SAF folder',
                  icon: Icons.folder_open_outlined,
                  onPressed: c.requestSafAccess,
                ),
                SecondaryButton(
                  label: c.volumesLoading ? 'Checking volumes…' : 'Refresh volumes',
                  icon: Icons.storage_outlined,
                  busy: c.volumesLoading,
                  busyLabel: 'Checking…',
                  onPressed: c.volumesLoading ? null : c.refreshVolumes,
                ),
              ],
            ),
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Source availability and coverage'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              padding:
                  const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
              child: c.sources.isEmpty
                  ? const Padding(
                      padding: EdgeInsets.symmetric(vertical: 10),
                      child: Text(
                        'No sources registered in this build. Scans '
                        'terminate FAILED / no_sources_registered.',
                        style: AppText.secondary,
                      ),
                    )
                  : Column(
                      children: [
                        for (var i = 0; i < c.sources.length; i++) ...[
                          if (i > 0) hairlineDivider,
                          _sourceRow(c.sources[i]),
                        ],
                      ],
                    ),
            ),
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Storage volumes'),
            const SizedBox(height: AppSpacing.tightGap),
            if (c.volumes.isEmpty)
              const Text('No volumes reported.', style: AppText.secondary)
            else
              for (final volume in c.volumes) ...[
                _volumePanel(volume),
                const SizedBox(height: AppSpacing.blockGap),
              ],
            const SizedBox(height: AppSpacing.sectionGap - 10),
            const SectionHeader('Authorized folder grants · read-only'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              child: c.safGrants.isEmpty
                  ? const Text(
                      'No SAF grants. Folder grants below are for one tree '
                      'only — they never imply whole-volume access.',
                      style: AppText.secondary,
                    )
                  : Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        for (final grant in c.safGrants) ...[
                          Text(
                            grant.treeUri,
                            style: const TextStyle(
                              fontSize: 11.5,
                              height: 1.45,
                              color: AppColors.textSecondary,
                            ),
                          ),
                          Text(
                            'volume: ${grant.volumeId ?? 'unresolved'}',
                            style: AppText.caption,
                          ),
                          const SizedBox(height: 8),
                        ],
                      ],
                    ),
            ),
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Scan session and controls'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              child: Column(
                children: [
                  InfoRow(label: 'Phase', value: c.phase.name),
                  InfoRow(
                    label: 'Session ID',
                    value: c.sessionId ?? '—',
                    valueStyle: AppText.technical,
                  ),
                  InfoRow(
                    label: 'Last session ID',
                    value: c.lastSessionId ?? '—',
                    valueStyle: AppText.technical,
                  ),
                  InfoRow(
                    label: 'Candidates listed',
                    value: '${c.candidates.length}',
                  ),
                  InfoRow(
                    label: 'Terminal state',
                    value: c.terminal?.state.name ?? '—',
                  ),
                  InfoRow(
                    label: 'Terminal failure',
                    value: c.terminal == null
                        ? '—'
                        : '${c.terminal!.failureReason.name}'
                            '${c.terminal!.detailCode == null ? '' : ' / ${c.terminal!.detailCode}'}',
                  ),
                ],
              ),
            ),
            const SizedBox(height: AppSpacing.blockGap),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                SecondaryButton(
                  label: 'Start scan',
                  icon: Icons.play_arrow_outlined,
                  onPressed: c.isScanning ? null : () => c.startScan(),
                ),
                SecondaryButton(
                  label: 'Cancel scan',
                  icon: Icons.cancel_outlined,
                  color: AppColors.error,
                  onPressed:
                      (c.phase == ScanPhase.running ||
                              c.phase == ScanPhase.starting)
                          ? c.cancelScan
                          : null,
                ),
                SecondaryButton(
                  label: 'Refresh diagnostics',
                  icon: Icons.refresh,
                  onPressed:
                      (c.sessionId ?? c.lastSessionId) == null
                          ? null
                          : c.reconcileDiagnostics,
                ),
              ],
            ),
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Source discovery, validation and reconciliation'),
            const SizedBox(height: AppSpacing.tightGap),
            _sourceDiagnostics(c),
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Performance and session measurements'),
            const SizedBox(height: AppSpacing.tightGap),
            _diagnosticsSnapshot(c),
            if (c.lastRestoreReport != null) ...[
              const SizedBox(height: AppSpacing.sectionGap),
              const SectionHeader('Restoration transaction report'),
              const SizedBox(height: AppSpacing.tightGap),
              _restoreReport(c),
            ],
            const SizedBox(height: AppSpacing.sectionGap),
            const SectionHeader('Candidate identity and evidence'),
            const SizedBox(height: AppSpacing.tightGap),
            _candidatesList(c),
          ],
      ),
    );
  }

  Widget _sourceRow(SourceCapability source) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(source.sourceId, style: AppText.bodySmall),
                Text(
                  '${source.plane.name}'
                  '${source.reasonCode == null ? '' : ' · ${source.reasonCode}'}',
                  style: AppText.caption,
                ),
              ],
            ),
          ),
          StatusPill(
            label: source.status.name,
            color: capabilityStatusColor(source.status),
            maxWidth: 160,
          ),
        ],
      ),
    );
  }

  Widget _volumePanel(VolumeInfo volume) {
    return SurfacePanel(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Expanded(
                child: Text(volume.label, style: AppText.bodySmall),
              ),
              StatusPill(
                label: volume.state.name,
                color: _volumeStateColor(volume.state),
                maxWidth: 180,
              ),
            ],
          ),
          const SizedBox(height: 6),
          InfoRow(label: 'Volume ID', value: volume.volumeId),
          InfoRow(
            label: 'MediaStore name',
            value: volume.mediaStoreVolumeName ?? '— (legacy/single collection)',
          ),
          InfoRow(label: 'Primary', value: volume.isPrimary ? 'Yes' : 'No'),
          InfoRow(label: 'Removable', value: volume.isRemovable ? 'Yes' : 'No'),
          InfoRow(label: 'Emulated', value: volume.isEmulated ? 'Yes' : 'No'),
          InfoRow(
            label: 'MediaStore indexed',
            value: volume.mediaStoreIndexed ? 'Yes' : 'No',
          ),
          InfoRow(
            label: 'Filesystem readable',
            value: volume.fileSystemReadable ? 'Yes' : 'No',
            valueColor: volume.fileSystemReadable
                ? AppColors.success
                : AppColors.textPrimary,
          ),
          InfoRow(
            label: 'SAF grant present',
            value: volume.safGranted ? 'Yes' : 'No',
          ),
        ],
      ),
    );
  }

  Color _volumeStateColor(VolumeState state) => switch (state) {
        VolumeState.mounted => AppColors.success,
        VolumeState.mountedReadOnly => AppColors.warning,
        VolumeState.checking => AppColors.accent,
        VolumeState.unmounted => AppColors.warning,
        VolumeState.removed => AppColors.error,
        VolumeState.unknown => AppColors.neutral,
      };

  Widget _sourceDiagnostics(ScanController c) {
    if (c.progressBySource.isEmpty && c.outcomesBySource.isEmpty) {
      return const Text(
        'No per-source events for the current/last session yet.',
        style: AppText.secondary,
      );
    }
    return SurfacePanel(
      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          for (final entry in c.progressBySource.entries) ...[
            Text(
              'progress ${entry.key}: items=${entry.value.itemsScanned} '
              'found=${entry.value.candidatesFound}',
              style: AppText.technical,
            ),
            const SizedBox(height: 4),
          ],
          for (final outcome in c.outcomesBySource.values) ...[
            Text(
              'finished ${outcome.sourceId}: ${outcome.status.name} '
              'emitted=${outcome.candidatesEmitted} '
              'failure=${outcome.failureReason.name}'
              '${outcome.detailCode == null ? '' : ' / ${outcome.detailCode}'} '
              'records=${outcome.recordsInspected} '
              'verifiedDeleted=${outcome.verifiedDeletedCandidates} '
              'ordinaryRejected=${outcome.rejectedOrdinaryPhotos} '
              'identicalCopies=${outcome.identicalContentExtraCopies} '
              'invalid=${outcome.invalidOrInaccessibleCount} '
              'surviving=${outcome.survivingCopiesValidated} '
              'thumbnails=${outcome.thumbnailArtifactsValidated} '
              'hiddenArtifacts=${outcome.hiddenArtifactsValidated} '
              'identityDupes=${outcome.identityDuplicatesSuppressed} '
              'activeExcluded=${outcome.activeMediaExcluded} '
              'filtered=${outcome.filteredIrrelevantCount} '
              'locInaccessible=${outcome.locationsInaccessible} '
              'dirsInspected=${outcome.directoriesInspected} '
              'containers=${outcome.containersDiscovered}/'
              '${outcome.containersInspected} '
              'bytesScanned=${outcome.bytesScanned} '
              'signatures=${outcome.signatureMatches} '
              'validSegments=${outcome.structurallyValidSegments} '
              'invalidSegments=${outcome.invalidSegments} '
              'truncatedSegments=${outcome.truncatedSegments} '
              'embedded=${outcome.embeddedImagesValidated} '
              'embeddedThumbs=${outcome.embeddedThumbnailsValidated} '
              'activeCmpExhausted=${outcome.activeComparisonBudgetExhausted} '
              'budgetEvents=${outcome.budgetLimitEvents} '
              'deferredHashes=${outcome.deferredHashCount} '
              'messaging=${outcome.messagingArtifactsValidated} '
              'unsupportedBackupPublished=${outcome.backupArtifactsValidated} '
              'removableFiles=${outcome.removableVolumeFilesInspected} '
              'encrypted=${outcome.encryptedFileCount} '
              'unsupported=${outcome.unsupportedFormatCount} '
              'gateRejected=${outcome.publicationGateRejections} '
              'insufficientProvenance=${outcome.insufficientProvenanceRejections} '
              'stale=${outcome.staleCandidateRejections}',
              style: AppText.technical,
            ),
            const SizedBox(height: 4),
          ],
        ],
      ),
    );
  }

  Widget _diagnosticsSnapshot(ScanController c) {
    final diag = c.lastDiagnostics;
    if (diag == null) {
      return const Text(
        'No diagnostics fetched yet — tap “Refresh diagnostics”.',
        style: AppText.secondary,
      );
    }
    return SurfacePanel(
      child: Column(
        children: [
          InfoRow(label: 'State', value: diag.state.name),
          InfoRow(label: 'Contract version', value: '${diag.contractVersion}'),
          InfoRow(label: 'Total candidates', value: '${diag.totalCandidates}'),
          InfoRow(label: 'Elapsed', value: '${diag.elapsedMs} ms'),
          InfoRow(
            label: 'Progress events dropped',
            value: '${diag.progressEventsDropped}',
          ),
          InfoRow(
            label: 'Candidate batches dropped',
            value: '${diag.candidateBatchesDropped}',
          ),
          InfoRow(
            label: 'Failure',
            value: '${diag.failureReason.name}'
                '${diag.detailCode == null ? '' : ' / ${diag.detailCode}'}',
          ),
          InfoRow(label: 'Records inspected', value: '${diag.recordsInspected}'),
          InfoRow(
            label: 'Verified deleted',
            value: '${diag.verifiedDeletedCandidates}',
          ),
          InfoRow(
            label: 'Ordinary photos rejected',
            value: '${diag.rejectedOrdinaryPhotos}',
          ),
          InfoRow(
            label: 'Identical-content copies (grouped, kept)',
            value: '${diag.identicalContentExtraCopies}',
          ),
          InfoRow(
            label: 'Invalid or inaccessible',
            value: '${diag.invalidOrInaccessibleCount}',
          ),
          if (diag.survivingCopiesValidated > 0 ||
              diag.thumbnailArtifactsValidated > 0 ||
              diag.hiddenArtifactsValidated > 0 ||
              diag.identityDuplicatesSuppressed > 0 ||
              diag.activeMediaExcluded > 0 ||
              diag.filteredIrrelevantCount > 0 ||
              diag.locationsInaccessible > 0 ||
              diag.directoriesInspected > 0) ...[
            InfoRow(
              label: 'Surviving copies validated (E3)',
              value: '${diag.survivingCopiesValidated}',
            ),
            InfoRow(
              label: 'Thumbnail artifacts validated (E4)',
              value: '${diag.thumbnailArtifactsValidated}',
            ),
            InfoRow(
              label: 'Hidden/temp artifacts validated',
              value: '${diag.hiddenArtifactsValidated}',
            ),
            InfoRow(
              label: 'Identity duplicates suppressed',
              value: '${diag.identityDuplicatesSuppressed}',
            ),
            InfoRow(
              label: 'Active media excluded',
              value: '${diag.activeMediaExcluded}',
            ),
            InfoRow(
              label: 'Irrelevant assets filtered',
              value: '${diag.filteredIrrelevantCount}',
            ),
            InfoRow(
              label: 'Locations inaccessible',
              value: '${diag.locationsInaccessible}',
            ),
            InfoRow(
              label: 'Directories inspected',
              value: '${diag.directoriesInspected}',
            ),
          ],
          if (diag.containersDiscovered > 0 ||
              diag.containersInspected > 0 ||
              diag.bytesScanned > 0 ||
              diag.signatureMatches > 0 ||
              diag.structurallyValidSegments > 0 ||
              diag.invalidSegments > 0 ||
              diag.truncatedSegments > 0 ||
              diag.embeddedImagesValidated > 0 ||
              diag.embeddedThumbnailsValidated > 0 ||
              diag.activeComparisonBudgetExhausted > 0 ||
              diag.budgetLimitEvents > 0) ...[
            InfoRow(
              label: 'Containers discovered (carving)',
              value: '${diag.containersDiscovered}',
            ),
            InfoRow(
              label: 'Containers inspected (carving)',
              value: '${diag.containersInspected}',
            ),
            InfoRow(
              label: 'Container bytes scanned',
              value: '${diag.bytesScanned}',
            ),
            InfoRow(
              label: 'Signature matches attempted',
              value: '${diag.signatureMatches}',
            ),
            InfoRow(
              label: 'Structurally valid segments',
              value: '${diag.structurallyValidSegments}',
            ),
            InfoRow(
              label: 'Invalid segments rejected',
              value: '${diag.invalidSegments}',
            ),
            InfoRow(
              label: 'Truncated segments rejected',
              value: '${diag.truncatedSegments}',
            ),
            InfoRow(
              label: 'Embedded images validated',
              value: '${diag.embeddedImagesValidated}',
            ),
            InfoRow(
              label: 'Embedded EXIF thumbnails validated',
              value: '${diag.embeddedThumbnailsValidated}',
            ),
            InfoRow(
              label: 'Active comparisons exhausted (unknown kept)',
              value: '${diag.activeComparisonBudgetExhausted}',
            ),
            InfoRow(
              label: 'Budget limits hit',
              value: '${diag.budgetLimitEvents}',
            ),
          ],
          InfoRow(
            label: 'Deferred hashes (large files, T-34)',
            value: '${diag.deferredHashCount}',
          ),
          InfoRow(
            label: 'Verified hashes',
            value: '${diag.verifiedHashCount}',
          ),
          InfoRow(
            label: 'Messaging artifacts validated',
            value: '${diag.messagingArtifactsValidated}',
          ),
          InfoRow(
            label: 'Backup-domain publications (unsupported; expected zero)',
            value: '${diag.backupArtifactsValidated}',
          ),
          InfoRow(
            label: 'Files inspected on SD / removable volumes',
            value: '${diag.removableVolumeFilesInspected}',
          ),
          InfoRow(
            label: 'Encrypted files identified',
            value: '${diag.encryptedFileCount}',
          ),
          InfoRow(
            label: 'Unsupported formats rejected',
            value: '${diag.unsupportedFormatCount}',
          ),
          InfoRow(
            label: 'Publication gate rejections',
            value: '${diag.publicationGateRejections}',
          ),
          InfoRow(
            label: 'Insufficient provenance rejections',
            value: '${diag.insufficientProvenanceRejections}',
          ),
          InfoRow(
            label: 'Stale candidate rejections',
            value: '${diag.staleCandidateRejections}',
          ),
          InfoRow(
            label: 'Published candidates',
            value: '${diag.publishedCandidates}',
          ),
          // Phase 7 identity/reconciliation accounting (engineering).
          InfoRow(
            label: 'Raw discoveries (pre-gate)',
            value: '${diag.rawDiscoveries}',
          ),
          InfoRow(
            label: 'Validated discoveries (post-gate)',
            value: '${diag.validatedDiscoveries}',
          ),
          InfoRow(
            label: 'Unique published candidates',
            value: '${diag.uniquePublishedCandidates}',
          ),
          InfoRow(
            label: 'Repeated physical discoveries suppressed',
            value: '${diag.repeatedPhysicalDiscoveriesSuppressed}',
          ),
          InfoRow(
            label: 'Exact-content groups (2+ members)',
            value: '${diag.exactContentGroupCount}',
          ),
          InfoRow(
            label: 'Retained identical-content copies',
            value: '${diag.identicalContentRetainedCopies}',
          ),
          InfoRow(
            label: 'Category conflicts rejected',
            value: '${diag.categoryConflictsRejected}',
          ),
          InfoRow(
            label: 'Source-domain conflicts',
            value: '${diag.sourceDomainConflicts}',
          ),
          InfoRow(
            label: 'Unresolved identity relationships',
            value: '${diag.unresolvedIdentityRelationships}',
          ),
          InfoRow(
            label: 'Candidate evidence updates',
            value: '${diag.candidateUpdates}',
          ),
          for (final count in diag.categoryCounts)
            InfoRow(
              label: 'Published (${count.category.name})',
              value: '${count.published} '
                  '(verified deleted: ${count.verifiedDeleted})',
            ),
          InfoRow(
            label: 'Restorations verified',
            value: '${diag.restorationVerifiedCount}',
          ),
          InfoRow(
            label: 'Restorations failed',
            value: '${diag.restorationFailedCount}',
          ),
          // Phase 8 restoration outcome accounting (stable keys).
          InfoRow(
            label: 'Copies verified',
            value: '${diag.restoreOutcomeCounts['copies_verified'] ?? 0}',
          ),
          InfoRow(
            label: 'Integrity failures',
            value: '${diag.restoreOutcomeCounts['integrity_failures'] ?? 0}',
          ),
          InfoRow(
            label: 'Stale candidates',
            value: '${diag.restoreOutcomeCounts['stale_candidates'] ?? 0}',
          ),
          InfoRow(
            label: 'Storage failures',
            value: '${diag.restoreOutcomeCounts['storage_failures'] ?? 0}',
          ),
          InfoRow(
            label: 'Restore cancelled',
            value: '${diag.restoreOutcomeCounts['cancelled'] ?? 0}',
          ),
          InfoRow(
            label: 'Bytes copied / verified',
            value:
                '${diag.restoreOutcomeCounts['bytes_copied'] ?? 0} / '
                '${diag.restoreOutcomeCounts['bytes_verified'] ?? 0}'
          ),
          // Phase 9 (§§31-32): genuine measured performance instrumentation.
          // Only keys the engine actually measured appear; absent keys are
          // unavailable data and are never estimated or displayed as zero
          // for metrics that were not recorded this session. No paths or
          // candidate content are involved — stable keys and numbers only.
          if (diag.performanceCounts.isNotEmpty) ...[
            const SizedBox(height: 10),
            const Text(
              'Measured performance (this session unless noted)',
              style: AppText.secondary,
            ),
            for (final entry in _sortedPerformanceEntries(diag))
              InfoRow(
                label: _performanceLabel(entry.key),
                value: entry.key.endsWith('_ms')
                    ? '${entry.value} ms'
                    : '${entry.value}',
              ),
          ],
        ],
      ),
    );
  }

  Widget _restoreReport(ScanController c) {
    final report = c.lastRestoreReport!;
    return SurfacePanel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          InfoRow(label: 'Restored', value: '${report.restoredCount}'),
          InfoRow(label: 'Failed', value: '${report.failedCount}'),
          InfoRow(label: 'Skipped', value: '${report.skippedCount}'),
          InfoRow(label: 'Cancelled', value: '${report.cancelledCount}'),
          const SizedBox(height: AppSpacing.x2),
          SizedBox(
            height: 280,
            child: ListView.builder(
              primary: false,
              itemCount: report.items.length,
              itemBuilder: (context, index) {
                final item = report.items[index];
                return Padding(
                  padding: const EdgeInsets.symmetric(vertical: AppSpacing.x1),
                  child: Text(
                    '${item.candidateId}: ${item.status.name} · '
                    'hash=${item.hashVerificationState.name} · '
                    'method=${item.restorationMethod.name} · '
                    'stage=${item.stage.isEmpty ? 'not supplied' : item.stage} · '
                    'bytes=${item.bytesTransferred}'
                    '${item.destinationUri == null ? '' : ' → ${item.destinationUri}'}',
                    style: AppText.technical,
                    softWrap: true,
                  ),
                );
              },
            ),
          ),
        ],
      ),
    );
  }

  Widget _candidatesList(ScanController c) {
    final candidates = c.candidates;
    if (candidates.isEmpty) {
      return const Text(
        'No candidates in the current/last session.',
        style: AppText.secondary,
      );
    }
    return Semantics(
      label: 'Candidate verification list, ${candidates.length} items',
      child: SurfacePanel(
        padding: const EdgeInsets.all(AppSpacing.x2),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '${candidates.length} retained candidate identities. This bounded viewport builds rows only as they are scrolled into view.',
              style: AppText.caption,
            ),
            const SizedBox(height: AppSpacing.x2),
            SizedBox(
              height: 360,
              child: ListView.builder(
                primary: false,
                itemCount: candidates.length,
                itemBuilder: (context, index) {
                  final candidate = candidates[index];
                  return Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: AppSpacing.x2,
                      vertical: AppSpacing.x2,
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          candidate.displayName ?? candidate.candidateId,
                          style: AppText.bodySmall,
                          softWrap: true,
                        ),
                        Text(
                          'ID ${candidate.candidateId} · ${candidate.category.name} · ${candidate.domain.name}',
                          style: AppText.technical,
                        ),
                        Text(
                          'class=${candidate.recoveryClass.name} · '
                          'evidence=${candidate.evidenceTier.name} · '
                          'quality=${candidate.qualityClass.name} · '
                          'validation=${candidate.validationStatus.name} · '
                          'eligibility=${candidate.restorationEligibility.name}',
                          style: AppText.caption,
                        ),
                      ],
                    ),
                  );
                },
              ),
            ),
          ],
        ),
      ),
    );
  }
}


/// Phase 9 (§32): stable-key presentation for measured performance data.
/// Unknown future keys fall back to their raw key (sorted last).
String _performanceLabel(String key) {
  switch (key) {
    case 'scan_initialization_ms':
      return 'Scan initialization';
    case 'scan_total_ms':
      return 'Total scan duration';
    case 'cancellation_latency_ms':
      return 'Cancellation to terminal';
    case 'restore_bytes_copied':
      return 'Bytes copied';
    case 'restore_bytes_verified':
      return 'Bytes read for verification hashes';
    case 'first_candidate_ms':
      return 'First genuine candidate (from scan start)';
    case 'first_batch_ms':
      return 'First published batch (from scan start)';
    case 'invariant_validation_ms':
      return 'Invariant validation (total measured)';
    case 'candidate_store_add_ms':
      return 'Candidate-store insert time';
    case 'candidate_store_replace_ms':
      return 'Candidate-store update time';
    case 'candidate_store_page_ms':
      return 'Candidate-store page time';
    case 'invariant_validation_runs':
      return 'Current-evidence validations';
    case 'validation_cache_bypasses':
      return 'Stale-evidence cache bypasses';
    case 'heavy_operations_high_water':
      return 'Peak combined heavy operations';
    case 'source_concurrency_high_water':
      return 'Peak concurrent sources';
    case 'source_cancelled':
      return 'Sources cancelled';
    case 'source_failed':
      return 'Sources failed';
    case 'preview_requests':
      return 'Preview requests';
    case 'preview_coalesced':
      return 'Preview requests coalesced';
    case 'preview_ms':
      return 'Preview generation (total measured)';
    case 'restore_copy_ms':
      return 'Copy restoration (total measured, all sessions)';
    case 'restore_hash_ms':
      return 'Restore hashing (total measured, all sessions)';
    case 'restore_items':
      return 'Items copy-restored (all sessions)';
    default:
      if (key.startsWith('source:') && key.endsWith('_ms')) {
        return 'Source ${key.substring(7, key.length - 3)} (measured)';
      }
      return key;
  }
}

/// Known keys first (in display order), remaining measured keys sorted.
List<MapEntry<String, int>> _sortedPerformanceEntries(Diagnostics diag) {
  const order = <String>[
    'scan_initialization_ms',
    'first_candidate_ms',
    'first_batch_ms',
    'scan_total_ms',
    'cancellation_latency_ms',
    'source_concurrency_high_water',
    'preview_requests',
    'preview_coalesced',
    'preview_ms',
    'invariant_validation_ms',
    'candidate_store_add_ms',
    'candidate_store_replace_ms',
    'candidate_store_page_ms',
    'invariant_validation_runs',
    'validation_cache_bypasses',
    'heavy_operations_high_water',
    'restore_copy_ms',
    'restore_hash_ms',
    'restore_items',
    'restore_bytes_copied',
    'restore_bytes_verified',
    'source_cancelled',
    'source_failed',
  ];
  final entries = diag.performanceCounts.entries.toList();
  entries.sort((a, b) {
    final ia = order.indexOf(a.key);
    final ib = order.indexOf(b.key);
    final ra = ia < 0 ? order.length : ia;
    final rb = ib < 0 ? order.length : ib;
    if (ra != rb) return ra.compareTo(rb);
    return a.key.compareTo(b.key);
  });
  return entries;
}
