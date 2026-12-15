// Settings — the quiet secondary destination behind the home header gear.
//
// Holds the advanced controls removed from the customer home surface:
// folder-scoped SAF authorization, manual capability refresh, and the
// route to Engineering Diagnostics. Nothing here changes recovery
// behaviour; it only re-homes existing controller actions.
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../components/app_components.dart';
import '../../domain/recovery_models.dart';
import '../../state/scan_controller.dart';
import '../../theme/app_theme.dart';
import '../../theme/design_tokens.dart';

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
    return AppContentFrame(
      child: ListView(
        padding: EdgeInsets.fromLTRB(
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x2,
          AppLayout.gutterFor(MediaQuery.sizeOf(context).width),
          AppSpacing.x6,
        ),
          children: [
            const SectionHeader('Access & storage'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text('Folder access', style: AppText.body),
                  const SizedBox(height: 2),
                  Text(
                    'Grant access to one folder of files. A folder grant '
                    'never gives access to the whole device.',
                    style: AppText.secondary,
                  ),
                  const SizedBox(height: 10),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: SecondaryButton(
                      label: 'Grant folder access',
                      icon: Icons.folder_open_outlined,
                      onPressed: c.requestSafAccess,
                    ),
                  ),
                  const SizedBox(height: 14),
                  hairlineDivider,
                  const SizedBox(height: 14),
                  Text('Device status', style: AppText.body),
                  const SizedBox(height: 2),
                  Text(
                    'Re-read photo, video and audio permissions plus '
                    'storage volumes.',
                    style: AppText.secondary,
                  ),
                  const SizedBox(height: 10),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: SecondaryButton(
                      label: 'Refresh status',
                      icon: Icons.refresh,
                      color: AppColors.textSecondary,
                      onPressed:
                          c.capabilitiesLoading ? null : c.refreshCapabilities,
                    ),
                  ),
                  const SizedBox(height: 10),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: SecondaryButton(
                      label: 'Allow video & audio access',
                      icon: Icons.lock_open_outlined,
                      color: AppColors.textSecondary,
                      onPressed: () => c.requestAccessForScopes(
                        const [ScanScope.video, ScanScope.audio],
                      ),
                    ),
                  ),
                  const SizedBox(height: 10),
                  Text(
                    'Detailed storage volumes are listed in Engineering '
                    'Diagnostics.',
                    style: AppText.caption,
                  ),
                ],
              ),
            ),
            const SizedBox(height: 22),
            const SectionHeader('Diagnostics'),
            const SizedBox(height: AppSpacing.tightGap),
            _diagnosticsRow(),
            const SizedBox(height: 22),
            const SectionHeader('Privacy'),
            const SizedBox(height: AppSpacing.tightGap),
            SurfacePanel(
              child: Text(
                'Offline only · Your files never leave this device. '
                'No account is needed.',
                style: AppText.secondary,
              ),
            ),
          ],
      ),
    );
  }

  Widget _diagnosticsRow() => AppNavigationRow(
        icon: Icons.analytics_outlined,
        title: 'Engineering diagnostics',
        subtitle: 'API level, storage volumes, session details',
        tone: AppColors.gold,
        onTap: onOpenDiagnostics,
      );
}
