import 'package:material_ui/material_ui.dart';

import '../components/app_components.dart';
import '../theme/app_theme.dart';
import '../theme/design_tokens.dart';
import 'recovery_guidance_models.dart';

/// Restrained contextual recommendation; not a chat surface or a new route.
class RecoveryGuidanceCard extends StatelessWidget {
  const RecoveryGuidanceCard({
    super.key,
    required this.recommendation,
    this.onAction,
  });

  final RecoveryRecommendation recommendation;
  final ValueChanged<RecoveryGuidanceAction>? onAction;

  @override
  Widget build(BuildContext context) {
    final color = switch (recommendation.tone) {
      GuidanceTone.neutral => AppColors.textSecondary,
      GuidanceTone.info => AppColors.accent,
      GuidanceTone.warning => AppColors.warning,
      GuidanceTone.error => AppColors.error,
      GuidanceTone.success => AppColors.success,
    };
    final icon = switch (recommendation.icon) {
      GuidanceIcon.info => Icons.info_outline,
      GuidanceIcon.access => Icons.shield_outlined,
      GuidanceIcon.storage => Icons.storage_outlined,
      GuidanceIcon.continueScan => Icons.playlist_play_outlined,
      GuidanceIcon.restore => Icons.restore_outlined,
      GuidanceIcon.evidence => Icons.fact_check_outlined,
      GuidanceIcon.success => Icons.check_circle_outline,
    };
    return Semantics(
      container: true,
      explicitChildNodes: true,
      liveRegion: true,
      label: '${recommendation.title}. ${recommendation.message}',
      child: SurfacePanel(
        padding: const EdgeInsets.all(AppSpacing.panelPaddingCompact),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Padding(
                  padding: const EdgeInsets.only(top: 2),
                  child: ExcludeSemantics(
                    child: Icon(icon, size: AppIconSize.standard, color: color),
                  ),
                ),
                const SizedBox(width: AppSpacing.x2),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        recommendation.title,
                        style: AppText.bodySmall.copyWith(color: color),
                      ),
                      const SizedBox(height: AppSpacing.microGap),
                      Text(recommendation.message, style: AppText.secondary),
                    ],
                  ),
                ),
              ],
            ),
            if (recommendation.action != null && onAction != null) ...[
              const SizedBox(height: AppSpacing.x2),
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: SecondaryButton(
                  label: recommendation.action!.label,
                  icon: _actionIcon(recommendation.action!.kind),
                  onPressed: () => onAction!(recommendation.action!),
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  IconData _actionIcon(GuidanceActionKind kind) => switch (kind) {
        GuidanceActionKind.openSettings => Icons.tune_outlined,
        GuidanceActionKind.requestPhotoAccess ||
        GuidanceActionKind.requestVideoAccess ||
        GuidanceActionKind.requestAudioAccess => Icons.lock_open_outlined,
        GuidanceActionKind.selectFolder => RecoveryIcons.folder,
        GuidanceActionKind.refreshDeviceStatus => Icons.refresh,
        GuidanceActionKind.continueIncompleteScan => Icons.play_arrow,
        GuidanceActionKind.retryCurrentScope => Icons.refresh,
      };
}
