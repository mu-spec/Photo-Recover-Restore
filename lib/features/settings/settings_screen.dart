// Settings — permissions, scoped folder access, privacy limits and diagnostics.
// This screen exposes only existing controller actions; it does not add
// preferences that have no implementation behind them.
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../components/app_components.dart';
import '../../domain/recovery_models.dart';
import '../../state/scan_controller.dart';
import '../../theme/app_theme.dart';
import '../../theme/design_tokens.dart';

const MethodChannel _appInfoChannel = MethodChannel('app.photorecovery/app_info');
final Future<Map<Object?, Object?>?> _installedAppVersion = _readInstalledAppVersion();

Future<Map<Object?, Object?>?> _readInstalledAppVersion() async {
  try {
    return await _appInfoChannel.invokeMapMethod<Object?, Object?>(
      'getAppVersion',
    );
  } on PlatformException {
    return null;
  } on MissingPluginException {
    return null;
  }
}

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({
    super.key,
    required this.controller,
    required this.onOpenDiagnostics,
  });

  final ScanController controller;
  final VoidCallback onOpenDiagnostics;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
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
    final photo = _photoStatus(c);
    final video = _mediaStatus(
      c.videoAccess,
      label: 'Video access',
      mediaName: 'videos',
      selected: 'Selected videos only',
      checking: c.capabilitiesLoading,
      failed: c.hasCapabilityError,
      refresh: c.refreshCapabilities,
    );
    final audio = _mediaStatus(
      c.audioAccess,
      label: 'Audio access',
      mediaName: 'audio',
      selected: 'Selected audio only',
      checking: c.capabilitiesLoading,
      failed: c.hasCapabilityError,
      refresh: c.refreshCapabilities,
    );
    final folders = _folderStatus(c);

    return AppContentFrame(
      child: ListView(
        key: const ValueKey<String>('settings-screen-scroll'),
        padding: EdgeInsets.fromLTRB(
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x2,
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x6,
        ),
        children: [
          const SectionHeader('Device access'),
          const SizedBox(height: AppSpacing.tightGap),
          SurfacePanel(
            padding: const EdgeInsets.symmetric(
              horizontal: AppSpacing.x3,
              vertical: AppSpacing.x3,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                PermissionAccessRow(
                  icon: photo.icon,
                  title: photo.title,
                  description: photo.meaning,
                  tone: photo.color,
                  actionLabel: photo.actionLabel,
                  onAction: photo.onAction,
                ),
                hairlineDivider,
                PermissionAccessRow(
                  icon: video.icon,
                  title: video.title,
                  description: video.meaning,
                  tone: video.color,
                  actionLabel: video.actionLabel,
                  onAction: video.onAction,
                ),
                hairlineDivider,
                PermissionAccessRow(
                  icon: audio.icon,
                  title: audio.title,
                  description: audio.meaning,
                  tone: audio.color,
                  actionLabel: audio.actionLabel,
                  onAction: audio.onAction,
                ),
                hairlineDivider,
                PermissionAccessRow(
                  icon: folders.icon,
                  title: folders.title,
                  description: folders.meaning,
                  tone: folders.color,
                  actionLabel: folders.actionLabel,
                  onAction: folders.onAction,
                ),
              ],
            ),
          ),
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('Authorized folders'),
          const SizedBox(height: AppSpacing.tightGap),
          SurfacePanel(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  c.safGrants.isEmpty
                      ? 'No folder has been authorized yet.'
                      : '${c.safGrants.length} folder ${c.safGrants.length == 1 ? 'grant is' : 'grants are'} stored.',
                  style: AppText.bodySmall,
                ),
                const SizedBox(height: AppSpacing.x1),
                const Text(
                  'A folder grant is limited to the folder tree you choose. It does not unlock all device storage.',
                  style: AppText.secondary,
                ),
                const SizedBox(height: AppSpacing.x2),
                Align(
                  alignment: Alignment.centerLeft,
                  child: SecondaryButton(
                    label: 'Grant folder access',
                    icon: RecoveryIcons.folder,
                    onPressed: c.requestSafAccess,
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('Interrupted restore review'),
          const SizedBox(height: AppSpacing.tightGap),
          _unresolvedRestorePanel(context, c),
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('Recovery limits & privacy'),
          const SizedBox(height: AppSpacing.tightGap),
          SurfacePanel(
            child: const Text(
              'Recovery depends on data that remains accessible on this device. Permanently deleted files are not always recoverable, and Android may restrict protected locations or manufacturer recycle bins. A surviving copy, cache or thumbnail is not a confirmed deleted original. Thumbnails may be lower quality. Files are processed on this device; no account is required.',
              style: AppText.secondary,
            ),
          ),
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('Device status'),
          const SizedBox(height: AppSpacing.tightGap),
          Text(
            c.capabilitiesLoading
                ? 'Refreshing the permissions and source availability reported by Android…'
                : 'Re-read the access and storage state reported by Android.',
            style: AppText.secondary,
          ),
          const SizedBox(height: AppSpacing.x2),
          Align(
            alignment: Alignment.centerLeft,
            child: SecondaryButton(
              label: c.capabilitiesLoading ? 'Refreshing…' : 'Refresh status',
              icon: Icons.refresh,
              busy: c.capabilitiesLoading,
              busyLabel: 'Refreshing…',
              onPressed: c.capabilitiesLoading ? null : c.refreshCapabilities,
            ),
          ),
          if (c.hasError) ...[
            const SizedBox(height: AppSpacing.x2),
            ErrorBanner(
              title: 'Couldn’t verify device status',
              message: 'Retry the check or review its operation code in Diagnostics.',
              onRetry: c.refreshCapabilities,
            ),
          ],
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('App information'),
          const SizedBox(height: AppSpacing.tightGap),
          SurfacePanel(
            child: FutureBuilder<Map<Object?, Object?>?>(
              future: _installedAppVersion,
              builder: (context, snapshot) {
                final info = snapshot.data;
                final name = info?['versionName'] as String?;
                final code = info?['versionCode']?.toString();
                final display = name == null || name.isEmpty
                    ? 'Unavailable'
                    : code == null
                        ? name
                        : '$name ($code)';
                return Semantics(
                  label: 'Installed app version: $display',
                  child: Text('Version  $display', style: AppText.secondary),
                );
              },
            ),
          ),
          const SizedBox(height: AppSpacing.sectionGap),
          const SectionHeader('Engineering'),
          const SizedBox(height: AppSpacing.tightGap),
          AppNavigationRow(
            icon: Icons.analytics_outlined,
            title: 'Engineering diagnostics',
            subtitle: 'Detailed capability, scan and restoration measurements',
            tone: AppColors.gold,
            onTap: onOpenDiagnostics,
          ),
          const SizedBox(height: AppSpacing.blockGap),
          const Center(
            child: Text(
              'All File Recovery · Offline on-device processing',
              style: AppText.caption,
              textAlign: TextAlign.center,
            ),
          ),
        ],
      ),
    );
  }

  Widget _unresolvedRestorePanel(BuildContext context, ScanController c) {
    return SurfacePanel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Review restore attempts that may have created a file but whose exact output cannot be confirmed safely. The app will not search for a matching name or remove anything.',
            style: AppText.secondary,
          ),
          const SizedBox(height: AppSpacing.x2),
          Align(
            alignment: Alignment.centerLeft,
            child: SecondaryButton(
              label: c.restoreReviewsLoading ? 'Checking…' : 'Check interrupted restores',
              icon: Icons.manage_search_outlined,
              busy: c.restoreReviewsLoading,
              busyLabel: 'Checking…',
              onPressed: c.restoreReviewsLoading ? null : c.loadUnresolvedRestoreReviews,
            ),
          ),
          if (c.restoreReviewError != null) ...[
            const SizedBox(height: AppSpacing.x2),
            ErrorBanner(
              title: 'Couldn’t load restore review',
              message: c.restoreReviewError!,
              onRetry: c.loadUnresolvedRestoreReviews,
            ),
          ],
          if (c.restoreReviewsLoaded &&
              !c.restoreReviewsLoading &&
              c.restoreReviewError == null &&
              c.unresolvedRestores.isNotEmpty) ...[
            const SizedBox(height: AppSpacing.x2),
            for (var index = 0; index < c.unresolvedRestores.length; index++) ...[
              if (index > 0) ...[
                const SizedBox(height: AppSpacing.x2),
                hairlineDivider,
                const SizedBox(height: AppSpacing.x2),
              ],
              _unresolvedRestoreRow(context, c, c.unresolvedRestores[index]),
            ],
          ] else if (c.restoreReviewsLoaded &&
              !c.restoreReviewsLoading &&
              c.restoreReviewError == null &&
              c.unresolvedRestores.isEmpty) ...[
            const SizedBox(height: AppSpacing.x2),
            const Text(
              'No unresolved restore outputs currently require review.',
              style: AppText.bodySmall,
            ),
          ],
        ],
      ),
    );
  }

  Widget _unresolvedRestoreRow(
    BuildContext context,
    ScanController c,
    UnresolvedRestore review,
  ) {
    final folder = review.selectedFolderLabel;
    final timestamp = review.updatedAtEpochMs > 0
        ? DateTime.fromMillisecondsSinceEpoch(review.updatedAtEpochMs).toLocal()
        : null;
    final updatedText = timestamp == null
        ? null
        : 'Last recorded ${MaterialLocalizations.of(context).formatShortDate(timestamp)}';
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          review.requestedFileName,
          style: AppText.body,
          maxLines: 2,
          overflow: TextOverflow.ellipsis,
        ),
        const SizedBox(height: AppSpacing.x1),
        Text(
          folder == null
              ? 'Selected folder name is unavailable. The requested filename is only a hint; the provider may have changed it.'
              : 'Selected folder: $folder. The requested filename is only a hint; the provider may have changed it.',
          style: AppText.secondary,
        ),
        if (updatedText != null) ...[
          const SizedBox(height: AppSpacing.x1),
          Text(updatedText, style: AppText.caption),
        ],
        const SizedBox(height: AppSpacing.x1),
        const Text(
          'A file may already exist here. Nothing has been confirmed, searched for, or removed.',
          style: AppText.secondary,
        ),
        if (review.retryAvailable) ...[
          const SizedBox(height: AppSpacing.x2),
          SecondaryButton(
            label: 'Review and allow another attempt',
            icon: Icons.warning_amber_outlined,
            onPressed: () => _confirmRestoreRetry(context, c, review),
          ),
        ],
      ],
    );
  }

  Future<void> _confirmRestoreRetry(
    BuildContext context,
    ScanController c,
    UnresolvedRestore review,
  ) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        scrollable: true,
        title: const Text('Allow another restore attempt?'),
        content: Text(
          'The earlier attempt may already have created an output in the selected folder. Its actual name may differ from "${review.requestedFileName}". The app cannot safely identify or remove it. Inspect the folder yourself first. If you continue, a new attempt may leave a duplicate; no existing file will be changed or deleted.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(false),
            child: const Text('Not now'),
          ),
          TextButton(
            onPressed: () => Navigator.of(dialogContext).pop(true),
            child: const Text('I understand — allow retry'),
          ),
        ],
      ),
    );
    if (confirmed != true || !context.mounted) return;
    final authorized = await c.authorizeRestoreRetryAfterReview(review.transactionId);
    if (!context.mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          authorized
              ? 'A retry is now permitted. No restore was started; choose Restore separately.'
              : 'Could not save that review decision. No retry was started.',
        ),
      ),
    );
  }

  ({String title, String meaning, Color color, IconData icon,
      String? actionLabel, VoidCallback? onAction}) _photoStatus(ScanController c) {
    final state = c.photoAccess;
    if (state == null) {
      final checking = c.capabilitiesLoading;
      return (
        title: checking
            ? 'Checking photo access…'
            : c.hasCapabilityError
                ? 'Photo access status unverified'
                : 'Photo access not checked',
        meaning: checking
            ? 'Reading the permission state reported by Android.'
            : 'Current access was not confirmed. Refresh status before relying on it.',
        color: AppColors.neutral,
        icon: Icons.photo_outlined,
        actionLabel: checking ? null : 'Refresh status',
        onAction: checking ? null : c.refreshCapabilities,
      );
    }
    return switch (state) {
      PhotoAccessState.fullAccess || PhotoAccessState.legacyFullAccess => (
          title: 'Photo access enabled',
          meaning: 'Searches photos the app is authorized to access.',
          color: AppColors.success,
          icon: RecoveryCategoryIcons.forCategory(FileCategory.photo),
          actionLabel: null,
          onAction: null,
        ),
      PhotoAccessState.selectedAccess => (
          title: 'Selected photos only',
          meaning: 'Only the photos you selected are available to search.',
          color: AppColors.warning,
          icon: RecoveryCategoryIcons.forCategory(FileCategory.photo),
          actionLabel: 'Change selection',
          onAction: c.requestPhotoAccess,
        ),
      PhotoAccessState.denied => (
          title: 'Photo access not granted',
          meaning: 'Photo search needs authorization. Other available sources remain separate.',
          color: AppColors.error,
          icon: Icons.lock_outline,
          actionLabel: 'Allow photo access',
          onAction: c.requestPhotoAccess,
        ),
      PhotoAccessState.unsupported => (
          title: 'Photo access unavailable',
          meaning: 'This access path is not available on this Android version.',
          color: AppColors.neutral,
          icon: Icons.info_outline,
          actionLabel: null,
          onAction: null,
        ),
    };
  }

  ({String title, String meaning, Color color, IconData icon,
      String? actionLabel, VoidCallback? onAction}) _mediaStatus(
    MediaAccessState? state, {
    required String label,
    required String mediaName,
    required String selected,
    required bool checking,
    required bool failed,
    required VoidCallback refresh,
  }) {
    final icon = label == 'Video access'
        ? RecoveryCategoryIcons.forCategory(FileCategory.video)
        : RecoveryCategoryIcons.forCategory(FileCategory.audio);
    if (state == null) {
      return (
        title: checking
            ? 'Checking $mediaName access…'
            : failed
                ? '$label status unverified'
                : '$label not checked',
        meaning: checking
            ? 'Reading the permission state reported by Android.'
            : 'Current access was not confirmed. Refresh status before relying on it.',
        color: AppColors.neutral,
        icon: icon,
        actionLabel: checking ? null : 'Refresh status',
        onAction: checking ? null : refresh,
      );
    }
    return switch (state) {
      MediaAccessState.fullAccess || MediaAccessState.legacyFullAccess => (
          title: '$label enabled',
          meaning: 'Searches $mediaName the app is authorized to access.',
          color: AppColors.success,
          icon: icon,
          actionLabel: null,
          onAction: null,
        ),
      MediaAccessState.selectedAccess => (
          title: selected,
          meaning: 'Only the selected $mediaName are available to search.',
          color: AppColors.warning,
          icon: icon,
          actionLabel: 'Change selection',
          onAction: () => controller.requestAccessForScopes([
            label == 'Video access' ? ScanScope.video : ScanScope.audio,
          ]),
        ),
      MediaAccessState.denied => (
          title: '$label not granted',
          meaning: '$mediaName search needs authorization; other scopes remain separate.',
          color: AppColors.error,
          icon: Icons.lock_outline,
          actionLabel: 'Allow $mediaName access',
          onAction: () => controller.requestAccessForScopes([
            label == 'Video access' ? ScanScope.video : ScanScope.audio,
          ]),
        ),
      MediaAccessState.unsupported => (
          title: '$label unavailable',
          meaning: 'This access path is not available on this Android version.',
          color: AppColors.neutral,
          icon: Icons.info_outline,
          actionLabel: null,
          onAction: null,
        ),
    };
  }

  ({String title, String meaning, Color color, IconData icon,
      String? actionLabel, VoidCallback? onAction}) _folderStatus(ScanController c) {
    if (!c.capabilitiesFresh || !c.safGrantsFresh) {
      final checking = c.capabilitiesLoading;
      return (
        title: checking ? 'Checking folder access…' : 'Folder access status unverified',
        meaning: checking
            ? 'Reading the authorized folder grants from Android.'
            : 'Current folder access could not be confirmed. Refresh before relying on it.',
        color: AppColors.neutral,
        icon: RecoveryIcons.folder,
        actionLabel: checking ? null : 'Refresh status',
        onAction: checking ? null : c.refreshCapabilities,
      );
    }
    final safStatus = c.capabilities?.safAccess.status;
    final available = c.safGrants.isNotEmpty ||
        safStatus == CapabilityStatus.available ||
        safStatus == CapabilityStatus.limited;
    return (
      title: available ? 'Authorized folder access available' : 'Folder access not granted',
      meaning: available
          ? 'Scans are limited to the folder trees you authorized.'
          : 'Grant a specific folder tree to search supported documents and archives.',
      color: available ? AppColors.accent : AppColors.warning,
      icon: RecoveryIcons.folder,
      actionLabel: null,
      onAction: null,
    );
  }
}
