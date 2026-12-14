// Phase 1 owner-verification screen.
//
// Functional only: it renders REAL capability/volume/scan state returned by
// the native engine through ScanController — no mock data, no fabricated
// results. Final production artwork and layouts are reserved for the later
// premium design phases; this screen exists so the project owner can verify
// the engine contract end-to-end (permissions, capabilities, volumes,
// lifecycle, honest terminal reporting) on a device.
import 'package:material_ui/material_ui.dart';

import '../../domain/recovery_models.dart';
import '../../state/scan_controller.dart';

class VerificationScreen extends StatefulWidget {
  const VerificationScreen({super.key});

  @override
  State<VerificationScreen> createState() => _VerificationScreenState();
}

class _VerificationScreenState extends State<VerificationScreen> {
  late final ScanController _controller;

  @override
  void initState() {
    super.initState();
    _controller = ScanController();
    // Defer to first frame so the widget tree is mounted before notifying.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _controller.refreshCapabilities();
    });
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Photo Recovery — engine verification'),
      ),
      body: ListenableBuilder(
        listenable: _controller,
        builder: (context, _) => _buildBody(),
      ),
    );
  }

  Widget _buildBody() {
    final c = _controller;
    return ListView(
      padding: const EdgeInsets.all(16),
      children: [
        if (c.hasError) _errorBanner(c),
        _capabilitiesCard(c),
        const SizedBox(height: 16),
        _sourcesCard(c),
        const SizedBox(height: 16),
        _volumesCard(c),
        const SizedBox(height: 16),
        _scanCard(c),
        const SizedBox(height: 16),
        _candidatesCard(c),
        const SizedBox(height: 24),
        const Text(
          'Phase 1 foundation: no recovery sources are registered yet, so a '
          'scan honestly reports FAILED / no_sources_registered instead of '
          'inventing results. Phase 2+ adds the real recovery sources behind '
          'the same contracts.',
          style: TextStyle(fontSize: 12),
        ),
      ],
    );
  }

  // -- sections ---------------------------------------------------------------

  Widget _errorBanner(ScanController c) {
    return Container(
      margin: const EdgeInsets.only(bottom: 16),
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: Colors.red.shade50,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: Colors.red.shade300),
      ),
      child: Text(
        'Bridge error [${c.errorCode}]: ${c.errorMessage ?? ''}',
        style: TextStyle(color: Colors.red.shade900),
      ),
    );
  }

  Widget _capabilitiesCard(ScanController c) {
    final caps = c.capabilities;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Access & capabilities',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            if (c.capabilitiesLoading && caps == null)
              const LinearProgressIndicator()
            else if (caps == null)
              const Text('No capability snapshot loaded yet.')
            else ...[
              _kv('Photo access', _photoAccessLabel(caps.photoAccess)),
              _kv(
                'MediaStore trash (API 30+)',
                caps.mediaStoreTrashSupported ? 'Supported' : 'Not supported',
              ),
              _kv(
                'All Files Access',
                caps.allFilesAccessGranted ? 'GRANTED' : 'Not granted',
              ),
              _kv('Contract version', '${caps.contractVersion}'),
              _kv('Android API level', '${caps.sdkInt}'),
            ],
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                ElevatedButton(
                  onPressed:
                      c.capabilitiesLoading ? null : c.refreshCapabilities,
                  child: const Text('Refresh capabilities'),
                ),
                OutlinedButton(
                  onPressed: c.requestPhotoAccess,
                  child: const Text('Request photo access'),
                ),
                OutlinedButton(
                  onPressed: c.requestSafAccess,
                  child: const Text('Grant SAF folder'),
                ),
              ],
            ),
            if (c.safGrants.isNotEmpty) ...[
              const SizedBox(height: 12),
              const Text(
                'SAF grants (read-only, persisted):',
                style: TextStyle(fontWeight: FontWeight.w600),
              ),
              for (final grant in c.safGrants)
                Text(
                  '• ${grant.treeUri}'
                  '${grant.volumeId == null ? '' : '  [volume ${grant.volumeId}]'}',
                  style: const TextStyle(fontSize: 12),
                ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _sourcesCard(ScanController c) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Recovery sources',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            if (c.sources.isEmpty)
              const Text(
                'No sources reported. (Phase 1 registers none; later phases '
                'add MediaStore-trash, surviving-copy and thumbnail sources.)',
              )
            else
              for (final source in c.sources)
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(source.sourceId),
                  subtitle: Text(
                    '${_planeLabel(source.plane)}'
                    '${source.reasonCode == null ? '' : ' • ${source.reasonCode}'}',
                  ),
                  trailing: Chip(
                    label: Text(_capabilityLabel(source.status)),
                    backgroundColor: _capabilityColor(source.status),
                  ),
                ),
          ],
        ),
      ),
    );
  }

  Widget _volumesCard(ScanController c) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                const Expanded(
                  child: Text(
                    'Storage volumes',
                    style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
                  ),
                ),
                TextButton(
                  onPressed: c.refreshVolumes,
                  child: const Text('Refresh'),
                ),
              ],
            ),
            const SizedBox(height: 8),
            if (c.volumes.isEmpty)
              const Text('No volumes reported.')
            else
              for (final volume in c.volumes)
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(volume.label),
                  subtitle: Text(
                    'id: ${_short(volume.volumeId)}'
                    '${volume.mediaStoreVolumeName == null ? '' : ' • MediaStore: ${volume.mediaStoreVolumeName}'}'
                    '\n${_volumeBadges(volume)}'
                    '\nState: ${_volumeStateLabel(volume.state)} • '
                    'Indexed: ${volume.mediaStoreIndexed ? 'yes' : 'no'} • '
                    'Files readable: ${volume.fileSystemReadable ? 'yes' : 'no'} • '
                    'SAF: ${volume.safGranted ? 'granted' : 'none'}',
                  ),
                ),
          ],
        ),
      ),
    );
  }

  Widget _scanCard(ScanController c) {
    final terminal = c.terminal;
    final diag = c.lastDiagnostics;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Scan lifecycle',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            _kv('Phase', _phaseLabel(c.phase)),
            _kv(
              'Session',
              c.sessionId ?? c.lastSessionId ?? '—',
            ),
            _kv('Candidates listed', '${c.candidates.length}'),
            const SizedBox(height: 12),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                ElevatedButton(
                  onPressed: c.isScanning ? null : () => c.startScan(),
                  child: const Text('Start scan'),
                ),
                OutlinedButton(
                  onPressed: (c.phase == ScanPhase.running ||
                          c.phase == ScanPhase.starting)
                      ? c.cancelScan
                      : null,
                  child: const Text('Cancel'),
                ),
                OutlinedButton(
                  onPressed:
                      (c.sessionId ?? c.lastSessionId) == null
                          ? null
                          : c.reconcileDiagnostics,
                  child: const Text('Refresh diagnostics'),
                ),
              ],
            ),
            if (c.progressBySource.isNotEmpty) ...[
              const SizedBox(height: 12),
              const Text(
                'Progress by source:',
                style: TextStyle(fontWeight: FontWeight.w600),
              ),
              for (final entry in c.progressBySource.entries)
                Text(
                  '• ${entry.key}: ${entry.value.itemsScanned < 0 ? 'items unknown' : '${entry.value.itemsScanned} items'}'
                  ', ${entry.value.candidatesFound} found',
                  style: const TextStyle(fontSize: 13),
                ),
            ],
            if (c.outcomesBySource.isNotEmpty) ...[
              const SizedBox(height: 12),
              const Text(
                'Finished sources:',
                style: TextStyle(fontWeight: FontWeight.w600),
              ),
              for (final outcome in c.outcomesBySource.values)
                Text(
                  '• ${outcome.sourceId}: ${_sourceStatusLabel(outcome.status)}'
                  ' (${outcome.candidatesEmitted} candidates'
                  '${outcome.failureReason == FailureReason.none ? '' : ', ${_failureLabel(outcome.failureReason)}'}'
                  '${outcome.detailCode == null ? '' : ', ${outcome.detailCode}'})',
                  style: const TextStyle(fontSize: 13),
                ),
            ],
            if (diag != null) ...[
              const SizedBox(height: 12),
              Text(
                'Diagnostics: state=${_terminalLabel(diag.state)}, '
                'total=${diag.totalCandidates}, elapsed=${diag.elapsedMs}ms, '
                'dropped progress=${diag.progressEventsDropped}, '
                'dropped batches=${diag.candidateBatchesDropped}',
                style: const TextStyle(fontSize: 12),
              ),
            ],
            if (terminal != null) ...[
              const SizedBox(height: 12),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: _terminalColor(terminal.state).withValues(alpha: 0.12),
                  borderRadius: BorderRadius.circular(8),
                  border: Border.all(color: _terminalColor(terminal.state)),
                ),
                child: Text(
                  'Scan ${_terminalLabel(terminal.state)} — '
                  '${terminal.totalCandidates} candidates'
                  '${terminal.failureReason == FailureReason.none ? '' : ' • ${_failureLabel(terminal.failureReason)}'}'
                  '${terminal.detailCode == null ? '' : ' • ${terminal.detailCode}'}',
                  style: const TextStyle(fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _candidatesCard(ScanController c) {
    final report = c.lastRestoreReport;
    final eligibleCount = c.candidates
        .where(
          (x) => x.restorationEligibility != RestorationEligibility.ineligible,
        )
        .length;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Candidates',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.bold),
            ),
            const SizedBox(height: 8),
            if (c.candidates.isEmpty)
              const Text(
                'None listed for the current/last session. Candidates appear '
                'here progressively during a scan and can be re-read in '
                'pages via diagnostics paging.',
              )
            else ...[
              for (final candidate in c.candidates)
                ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text(
                    candidate.displayName ?? _short(candidate.candidateId),
                  ),
                  subtitle: Text(
                    '${candidate.sourceId} • ${_domainLabel(candidate.domain)}'
                    ' • ${_formatLabel(candidate.format)}'
                    '${candidate.widthPx == null ? '' : ' • ${candidate.widthPx}×${candidate.heightPx}'}'
                    '${candidate.sizeBytes == null ? '' : ' • ${_sizeLabel(candidate.sizeBytes!)}'}'
                    '\nClass: ${_recoveryClassLabel(candidate.recoveryClass)}'
                    ' • Evidence: ${_evidenceLabel(candidate.evidenceTier)}'
                    ' • Quality: ${_qualityLabel(candidate.qualityClass)}'
                    ' • ${_eligibilityLabel(candidate.restorationEligibility)}',
                  ),
                ),
              const SizedBox(height: 12),
              ElevatedButton(
                onPressed: (eligibleCount == 0 ||
                        c.restoreInFlight ||
                        c.isScanning)
                    ? null
                    : c.restoreListedCandidates,
                child: Text(
                  c.restoreInFlight
                      ? 'Restoring…'
                      : 'Restore listed eligible ($eligibleCount)',
                ),
              ),
              if (report != null) ...[
                const SizedBox(height: 12),
                Text(
                  'Last restore report: restored=${report.restoredCount}, '
                  'failed=${report.failedCount}, skipped=${report.skippedCount}',
                  style: const TextStyle(fontSize: 13),
                ),
                for (final item in report.items)
                  Text(
                    '• ${_short(item.candidateId)}: ${_restorationLabel(item.status)}'
                    '${item.failureReason == FailureReason.none ? '' : ' (${_failureLabel(item.failureReason)})'}'
                    '${item.destinationUri == null ? '' : ' → ${item.destinationUri}'}',
                    style: const TextStyle(fontSize: 12),
                  ),
                const SizedBox(height: 4),
                const Text(
                  'Phase 1 expectation: RESTORATION_UNAVAILABLE per item '
                  '(no restoration engines until later phases).',
                  style: TextStyle(fontSize: 12),
                ),
              ],
            ],
          ],
        ),
      ),
    );
  }

  // -- labels & helpers ---------------------------------------------------------

  Widget _kv(String key, String value) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 2),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 170,
            child: Text(
              key,
              style: const TextStyle(fontWeight: FontWeight.w600),
            ),
          ),
          Expanded(child: Text(value)),
        ],
      ),
    );
  }

  String _short(String value) =>
      value.length <= 18 ? value : '${value.substring(0, 15)}…';

  String _sizeLabel(int bytes) {
    if (bytes < 1024) return '$bytes B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(1)} KiB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(2)} MiB';
  }

  String _photoAccessLabel(PhotoAccessState state) => switch (state) {
        PhotoAccessState.legacyFullAccess => 'Legacy full access (API ≤ 32)',
        PhotoAccessState.fullAccess => 'Full access (all photos)',
        PhotoAccessState.selectedAccess => 'Selected photos only (limited)',
        PhotoAccessState.denied => 'Denied',
        PhotoAccessState.unsupported => 'Unsupported on this Android version',
      };

  String _capabilityLabel(CapabilityStatus status) => switch (status) {
        CapabilityStatus.available => 'Available',
        CapabilityStatus.limited => 'Limited',
        CapabilityStatus.denied => 'Denied',
        CapabilityStatus.unsupported => 'Unsupported',
        CapabilityStatus.inaccessible => 'Inaccessible',
        CapabilityStatus.unmounted => 'Unmounted',
      };

  Color _capabilityColor(CapabilityStatus status) => switch (status) {
        CapabilityStatus.available => Colors.green.shade100,
        CapabilityStatus.limited => Colors.amber.shade100,
        CapabilityStatus.denied => Colors.red.shade100,
        CapabilityStatus.unsupported => Colors.grey.shade200,
        CapabilityStatus.inaccessible => Colors.grey.shade200,
        CapabilityStatus.unmounted => Colors.grey.shade200,
      };

  String _planeLabel(AccessPlane plane) => switch (plane) {
        AccessPlane.mediaStore => 'MediaStore',
        AccessPlane.legacyFileSystem => 'Legacy filesystem',
        AccessPlane.saf => 'SAF (user-granted folders)',
        AccessPlane.allFilesAccess => 'All Files Access',
        AccessPlane.usbHostMassStorage => 'USB Host mass-storage',
      };

  String _volumeStateLabel(VolumeState state) => switch (state) {
        VolumeState.mounted => 'Mounted',
        VolumeState.mountedReadOnly => 'Mounted (read-only)',
        VolumeState.unmounted => 'Unmounted',
        VolumeState.removed => 'Removed',
        VolumeState.checking => 'Checking',
        VolumeState.unknown => 'Unknown',
      };

  String _volumeBadges(VolumeInfo volume) {
    final badges = <String>[
      if (volume.isPrimary) 'Primary',
      if (volume.isRemovable) 'Removable',
      if (volume.isEmulated) 'Emulated',
    ];
    return badges.isEmpty ? '—' : badges.join(' • ');
  }

  String _phaseLabel(ScanPhase phase) => switch (phase) {
        ScanPhase.idle => 'Idle',
        ScanPhase.starting => 'Starting…',
        ScanPhase.running => 'Running',
        ScanPhase.cancelling => 'Cancelling…',
        ScanPhase.terminated => 'Terminated (see summary)',
      };

  String _terminalLabel(ScanTerminalState state) => switch (state) {
        ScanTerminalState.running => 'running',
        ScanTerminalState.completed => 'COMPLETED',
        ScanTerminalState.partial => 'PARTIAL',
        ScanTerminalState.cancelled => 'CANCELLED',
        ScanTerminalState.failed => 'FAILED',
      };

  Color _terminalColor(ScanTerminalState state) => switch (state) {
        ScanTerminalState.completed => Colors.green,
        ScanTerminalState.partial => Colors.orange,
        ScanTerminalState.cancelled => Colors.grey,
        ScanTerminalState.failed => Colors.red,
        ScanTerminalState.running => Colors.blue,
      };

  String _sourceStatusLabel(SourceScanStatus status) => switch (status) {
        SourceScanStatus.completed => 'completed',
        SourceScanStatus.failed => 'failed',
        SourceScanStatus.skippedNotAuthorised => 'skipped (not authorised)',
        SourceScanStatus.skippedUnmounted => 'skipped (unmounted)',
        SourceScanStatus.cancelled => 'cancelled',
      };

  String _failureLabel(FailureReason reason) => switch (reason) {
        FailureReason.none => 'none',
        FailureReason.permissionDenied => 'permission denied',
        FailureReason.volumeUnmounted => 'volume unmounted',
        FailureReason.sourceFailed => 'source failed',
        FailureReason.invalidImage => 'invalid image',
        FailureReason.decodeFailed => 'decode failed',
        FailureReason.ioError => 'I/O error',
        FailureReason.staleCandidate => 'stale candidate',
        FailureReason.hashMismatch => 'hash mismatch',
        FailureReason.userCancelled => 'user cancelled',
        FailureReason.restorationUnavailable => 'restoration unavailable',
        FailureReason.unknown => 'unknown',
      };

  String _domainLabel(SourceDomain domain) => switch (domain) {
        SourceDomain.galleryCamera => 'Gallery/Camera',
        SourceDomain.downloadsSaved => 'Downloads/Saved',
        SourceDomain.screenshots => 'Screenshots',
        SourceDomain.messagingShared => 'Messaging/shared',
        SourceDomain.cacheThumbnails => 'Caches/thumbnails',
        SourceDomain.sdCardOtherStorage => 'SD card/other storage',
        SourceDomain.unknownSource => 'Unknown source',
      };

  String _recoveryClassLabel(RecoveryClass cls) => switch (cls) {
        RecoveryClass.verifiedDeleted => 'Verified deleted/trashed',
        RecoveryClass.possibleSurvivingCopy =>
          'Possible surviving copy',
        RecoveryClass.cachedOrThumbnail => 'Cached/thumbnail copy',
        RecoveryClass.existingMedia => 'Existing active media',
        RecoveryClass.invalidOrIrrelevant => 'Invalid/irrelevant',
      };

  String _evidenceLabel(EvidenceTier tier) => switch (tier) {
        EvidenceTier.e1MediaStoreTrashed => 'E1 MediaStore trash',
        EvidenceTier.e2OemBin => 'E2 OEM bin',
        EvidenceTier.e3SurvivingCopy => 'E3 surviving copy',
        EvidenceTier.e4ThumbnailQuality => 'E4 thumbnail quality',
        EvidenceTier.none => 'None',
      };

  String _qualityLabel(QualityClass quality) => switch (quality) {
        QualityClass.fullSize => 'Full-size',
        QualityClass.thumbnailSize => 'Thumbnail-size',
        QualityClass.unknown => 'Unknown',
      };

  String _formatLabel(ImageFormat format) => switch (format) {
        ImageFormat.jpeg => 'JPEG',
        ImageFormat.png => 'PNG',
        ImageFormat.webp => 'WebP',
        ImageFormat.heif => 'HEIF',
        ImageFormat.avif => 'AVIF',
        ImageFormat.gif => 'GIF',
        ImageFormat.unknown => 'Unknown format',
      };

  String _eligibilityLabel(RestorationEligibility eligibility) =>
      switch (eligibility) {
        RestorationEligibility.eligible => 'Eligible for restore',
        RestorationEligibility.eligibleRedundant =>
          'Eligible (identical active copy exists)',
        RestorationEligibility.ineligible => 'Not eligible',
      };

  String _restorationLabel(RestorationStatus status) => switch (status) {
        RestorationStatus.notRestored => 'not restored',
        RestorationStatus.restored => 'restored',
        RestorationStatus.failed => 'failed',
        RestorationStatus.skipped => 'skipped',
      };
}
