// Reusable premium UI components built on design tokens.
//
// Deliberately restrained: flat hairline surfaces instead of card walls,
// one primary-button style, status always as icon + text (never colour
// alone), and scan progress that reflects real engine events only — no
// fake percentages anywhere.
import 'package:material_ui/material_ui.dart';

import '../domain/recovery_models.dart';
import '../theme/design_tokens.dart';

WidgetStateProperty<Color?> _controlInteractionOverlay() =>
    WidgetStateProperty.resolveWith((states) {
      if (states.contains(WidgetState.focused)) {
        return AppColors.focus.withValues(alpha: AppOpacity.focusFill);
      }
      if (states.contains(WidgetState.pressed)) return AppColors.pressedOverlay;
      if (states.contains(WidgetState.hovered)) {
        return AppColors.textPrimary.withValues(alpha: AppOpacity.subtle);
      }
      return Colors.transparent;
    });

/// One Material outlined icon family, centralized for recovery semantics.
abstract final class RecoveryIcons {
  static const photo = Icons.photo_library_outlined;
  static const video = Icons.video_library_outlined;
  static const audio = Icons.audiotrack_outlined;
  static const document = Icons.description_outlined;
  static const archive = Icons.archive_outlined;
  static const otherFile = Icons.insert_drive_file_outlined;
  static const scan = Icons.search_outlined;
  static const restore = Icons.restore_outlined;
  static const trash = Icons.delete_outline;
  static const cache = Icons.cached;
  static const thumbnail = Icons.image_outlined;
  static const embedded = Icons.layers_outlined;
  static const removableStorage = Icons.sd_card_outlined;
  static const folder = Icons.folder_open_outlined;
  static const permission = Icons.lock_open_outlined;
  static const settings = Icons.settings_outlined;
  static const search = Icons.search_outlined;
  static const filter = Icons.tune_outlined;
  static const select = Icons.check_circle_outline;
  static const preview = Icons.visibility_outlined;
  static const share = Icons.share_outlined;
  static const open = Icons.open_in_new_outlined;
  static const security = Icons.shield_outlined;
  static const information = Icons.info_outline;
  static const warning = Icons.warning_amber_outlined;
  static const error = Icons.error_outline;
  static const success = Icons.check_circle_outline;
}

/// Shared icon lookup for the five supported product categories.
abstract final class RecoveryCategoryIcons {
  static IconData forCategory(FileCategory category) => switch (category) {
        FileCategory.photo => RecoveryIcons.photo,
        FileCategory.video => RecoveryIcons.video,
        FileCategory.audio => RecoveryIcons.audio,
        FileCategory.document => RecoveryIcons.document,
        FileCategory.archive => RecoveryIcons.archive,
        FileCategory.other => RecoveryIcons.otherFile,
      };
}

/// Centered content frame with a responsive maximum width. Callers own
/// outer gutters and scrolling; this widget only constrains line length.
class AppContentFrame extends StatelessWidget {
  const AppContentFrame({
    super.key,
    required this.child,
    this.maxWidth,
  });

  final Widget child;
  final double? maxWidth;

  @override
  Widget build(BuildContext context) {
    final width = MediaQuery.sizeOf(context).width;
    return Center(
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: maxWidth ?? AppLayout.contentWidthFor(width),
        ),
        child: child,
      ),
    );
  }
}

// -- status colour mapping ------------------------------------------------------

Color capabilityStatusColor(CapabilityStatus status) => switch (status) {
      CapabilityStatus.available => AppColors.success,
      CapabilityStatus.limited => AppColors.warning,
      CapabilityStatus.denied => AppColors.error,
      CapabilityStatus.unsupported => AppColors.neutral,
      CapabilityStatus.inaccessible => AppColors.neutral,
      CapabilityStatus.unmounted => AppColors.neutral,
    };

Color terminalStateColor(ScanTerminalState state) => switch (state) {
      ScanTerminalState.completed => AppColors.success,
      ScanTerminalState.partial => AppColors.warning,
      ScanTerminalState.cancelled => AppColors.neutral,
      ScanTerminalState.failed => AppColors.error,
      ScanTerminalState.running => AppColors.primary,
    };

// -- brand / header ---------------------------------------------------------------

/// Compact in-app rendering of the authored launcher/SVG mark, using the
/// same file silhouette, folded corner and recovery arrow at UI scale.
class AppLogoMark extends StatelessWidget {
  const AppLogoMark({super.key, this.size = AppSize.brandMark});

  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        color: AppColors.surfaceRaised,
        borderRadius: AppRadius.mediumBorder,
        border: Border.all(color: AppColors.borderStrong),
      ),
      alignment: Alignment.center,
      child: ExcludeSemantics(
        child: CustomPaint(
          size: Size.square(size * 0.9),
          painter: const _RecoveryMarkPainter(),
        ),
      ),
    );
  }
}

class _RecoveryMarkPainter extends CustomPainter {
  const _RecoveryMarkPainter();

  @override
  void paint(Canvas canvas, Size size) {
    canvas.save();
    canvas.scale(size.width / 108, size.height / 108);

    Paint stroke(Color color, double width) => Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = width
      ..strokeCap = StrokeCap.round
      ..strokeJoin = StrokeJoin.round;

    final file = Path()
      ..moveTo(31, 24)
      ..lineTo(55, 24)
      ..lineTo(72, 41)
      ..lineTo(72, 72)
      ..lineTo(31, 72)
      ..close();
    canvas.drawPath(file, stroke(AppColors.textPrimary, 3.5));
    final fold = Path()..moveTo(55, 25)..lineTo(55, 38)..quadraticBezierTo(55, 41, 58, 41)..lineTo(71, 41);
    canvas.drawPath(fold, stroke(AppColors.primary, 3.5));
    final lines = Path()..moveTo(38, 51)..lineTo(56, 51)..moveTo(38, 59)..lineTo(53, 59);
    canvas.drawPath(lines, stroke(AppColors.textSecondary, 3));
    final arrow = Path()
      ..moveTo(50, 73)
      ..cubicTo(51, 80, 57, 84, 64, 84)
      ..cubicTo(73, 84, 80, 77, 80, 68)
      ..cubicTo(80, 61, 76, 55, 69, 53);
    canvas.drawPath(arrow, stroke(AppColors.primary, 4));
    final arrowHead = Path()
      ..moveTo(68, 53)
      ..lineTo(69, 60)
      ..moveTo(68, 53)
      ..lineTo(75, 55);
    canvas.drawPath(arrowHead, stroke(AppColors.primary, 4));
    canvas.restore();
  }

  @override
  bool shouldRepaint(covariant _RecoveryMarkPainter oldDelegate) => false;
}

/// Refined compact header replacing the old oversized AppBar title:
/// logo mark + title/subtitle column (ellipsized, never truncated
/// mid-glyph) with an optional Settings action. Engineering Diagnostics
/// lives behind Settings — never as a home-screen shortcut.
class AppHeader extends StatelessWidget {
  const AppHeader({
    super.key,
    required this.title,
    required this.subtitle,
    this.onSettings,
  });

  final String title;
  final String subtitle;
  final VoidCallback? onSettings;

  @override
  Widget build(BuildContext context) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.center,
      children: [
        const AppLogoMark(),
        const SizedBox(width: AppSpacing.x3),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Semantics(
                header: true,
                child: Text(
                  title,
                  style: AppText.title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              const SizedBox(height: AppSpacing.microGap),
              Text(
                subtitle,
                style: AppText.subtitle,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
              ),
            ],
          ),
        ),
        if (onSettings != null) ...[
          const SizedBox(width: AppSpacing.x2),
          IconActionButton(
            icon: RecoveryIcons.settings,
            label: 'Settings',
            onPressed: onSettings,
          ),
        ],
      ],
    );
  }
}

// -- layout primitives --------------------------------------------------------------

/// Tracked uppercase micro-type section label with optional trailing widget.
class SectionHeader extends StatelessWidget {
  const SectionHeader(this.title, {super.key, this.trailing});

  final String title;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Expanded(
          // Wraps (never ellipsizes) when narrow / text-scaled: section
          // headings stay fully readable at 320dp with 200% scaling.
          child: Semantics(
            header: true,
            child: Text(title.toUpperCase(), style: AppText.sectionHeader),
          ),
        ),
        ?trailing,
      ],
    );
  }
}

/// Flat hairline-bordered surface. Used sparingly (access summary, terminal
/// summary) — lists and readings stay flat to avoid the old card-wall look.
class SurfacePanel extends StatelessWidget {
  const SurfacePanel({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(AppSpacing.panelPadding),
    this.borderColor = AppColors.border,
  });

  final Widget child;
  final EdgeInsetsGeometry padding;
  final Color borderColor;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: padding,
      decoration: BoxDecoration(
        color: AppColors.surface,
        borderRadius: AppRadius.largeBorder,
        border: Border.all(color: borderColor),
      ),
      child: child,
    );
  }
}

/// Label/value reading row (label secondary left, value right-aligned).
class InfoRow extends StatelessWidget {
  const InfoRow({
    super.key,
    required this.label,
    required this.value,
    this.valueColor,
    this.valueStyle,
  });

  final String label;
  final String value;
  final Color? valueColor;
  final TextStyle? valueStyle;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: AppSpacing.x1),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            child: Text(label, style: AppText.secondary),
          ),
          const SizedBox(width: AppSpacing.tightGap),
          Flexible(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: (valueStyle ?? AppText.technical).copyWith(
                color: valueColor ?? (valueStyle ?? AppText.technical).color,
              ),
            ),
          ),
        ],
      ),
    );
  }
}

const Widget hairlineDivider = Divider(height: 1, thickness: 1);

// -- status -------------------------------------------------------------------------

/// Small status pill: coloured dot + label on a tinted ground. Colour is
/// never the only signal — the label always carries the meaning.
///
/// [maxWidth] caps the pill in space-constrained rows (candidate rows,
/// volume panels): instead of overflowing, the label wraps under the dot
/// and the pill grows vertically. Uncapped by default (inline use).
class StatusPill extends StatelessWidget {
  const StatusPill({
    super.key,
    required this.label,
    required this.color,
    this.maxWidth = double.infinity,
  });

  final String label;
  final Color color;
  final double maxWidth;

  @override
  Widget build(BuildContext context) {
    return ConstrainedBox(
      constraints: BoxConstraints(maxWidth: maxWidth),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x2, vertical: AppSpacing.x1),
        decoration: BoxDecoration(
          color: color.withValues(alpha: AppOpacity.tint),
          borderRadius: AppRadius.pillBorder,
          border: Border.all(color: color.withValues(alpha: AppOpacity.outlineTint)),
        ),
        child: Wrap(
          crossAxisAlignment: WrapCrossAlignment.center,
          spacing: AppSpacing.x2,
          runSpacing: AppSpacing.microGap / 2,
          children: [
            Container(
              width: AppSize.statusDot,
              height: AppSize.statusDot,
              decoration: BoxDecoration(color: color, shape: BoxShape.circle),
            ),
            Text(
              label,
              textAlign: TextAlign.center,
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w600,
                height: 1.2,
                color: color,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Evidence label that never turns a surviving copy or thumbnail into a
/// success claim. Color is paired with a distinct icon and literal text.
class RecoveryEvidenceBadge extends StatelessWidget {
  const RecoveryEvidenceBadge({super.key, required this.candidate});

  final RecoveryCandidate candidate;

  ({String label, Color color, IconData icon}) get presentation {
    return switch (candidate.recoveryClass) {
      RecoveryClass.verifiedDeleted =>
        candidate.evidenceTier == EvidenceTier.e1MediaStoreTrashed
            ? (label: 'Confirmed in Trash', color: AppColors.success, icon: RecoveryIcons.trash)
            : (label: 'Trash status unverified', color: AppColors.warning, icon: RecoveryIcons.warning),
      RecoveryClass.possibleSurvivingCopy =>
        (label: 'Copy found', color: AppColors.textSecondary, icon: Icons.content_copy_outlined),
      RecoveryClass.cachedOrThumbnail =>
        candidate.qualityClass == QualityClass.thumbnailSize
            ? (label: 'Thumbnail copy', color: AppColors.warning, icon: RecoveryIcons.thumbnail)
            : (label: 'Cache copy', color: AppColors.warning, icon: RecoveryIcons.cache),
      RecoveryClass.existingMedia =>
        (label: 'Existing file', color: AppColors.neutral, icon: RecoveryIcons.information),
      RecoveryClass.invalidOrIrrelevant =>
        (label: 'Not validated', color: AppColors.error, icon: RecoveryIcons.error),
    };
  }

  @override
  Widget build(BuildContext context) {
    final state = presentation;
    return Semantics(
      label: state.label,
      child: ExcludeSemantics(
        child: Container(
          constraints: const BoxConstraints(minHeight: AppSize.statusBadgeMinHeight),
          padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x2, vertical: AppSpacing.x1),
          decoration: BoxDecoration(
            color: state.color.withValues(alpha: AppOpacity.tint),
            borderRadius: AppRadius.smallBorder,
            border: Border.all(color: state.color.withValues(alpha: AppOpacity.outlineTint)),
          ),
          child: Wrap(
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: AppSpacing.x1,
            runSpacing: AppSpacing.microGap / 2,
            children: [
              Icon(state.icon, size: AppIconSize.small, color: state.color),
              Text(
                state.label,
                style: AppText.caption.copyWith(
                  color: state.color,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Consistent settings/navigation row with a full 48dp target.
class AppNavigationRow extends StatelessWidget {
  const AppNavigationRow({
    super.key,
    required this.icon,
    required this.title,
    required this.subtitle,
    required this.onTap,
    this.tone = AppColors.textSecondary,
  });

  final IconData icon;
  final String title;
  final String subtitle;
  final VoidCallback onTap;
  final Color tone;

  @override
  Widget build(BuildContext context) => Semantics(
        button: true,
        label: '$title. $subtitle',
        onTap: onTap,
        child: ExcludeSemantics(
          child: Material(
            color: AppColors.surface,
            borderRadius: AppRadius.mediumBorder,
            child: InkWell(
              onTap: onTap,
              borderRadius: AppRadius.mediumBorder,
              child: Container(
                constraints: const BoxConstraints(minHeight: AppSize.navigationRowMinHeight),
                padding: const EdgeInsets.symmetric(
                  horizontal: AppSpacing.x4,
                  vertical: AppSpacing.x3,
                ),
                decoration: BoxDecoration(
                  borderRadius: AppRadius.mediumBorder,
                  border: Border.all(color: AppColors.border),
                ),
                child: Row(
                  children: [
                    Icon(icon, size: AppIconSize.large, color: tone),
                    const SizedBox(width: AppSpacing.x3),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Text(title, style: AppText.bodySmall),
                          Text(subtitle, style: AppText.caption),
                        ],
                      ),
                    ),
                    const SizedBox(width: AppSpacing.x2),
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
      );
}

/// Truthful treatment for restoration outcomes with an independent hash state.
({String label, Color color, IconData icon}) restorationIntegrityPresentation({
  required String actionLabel,
  required HashVerificationState state,
}) => switch (state) {
      HashVerificationState.verified => (
          label: actionLabel,
          color: AppColors.success,
          icon: RecoveryIcons.success,
        ),
      HashVerificationState.mismatch => (
          label: '$actionLabel · integrity check failed',
          color: AppColors.error,
          icon: RecoveryIcons.error,
        ),
      _ => (
          label: '$actionLabel · integrity not verified',
          color: AppColors.warning,
          icon: RecoveryIcons.information,
        ),
    };

/// Neutral integrity note for states that need explanation without
/// implying either failure or successful recovery.
class RecoveryIntegrityNote extends StatelessWidget {
  const RecoveryIntegrityNote({
    super.key,
    required this.label,
    this.icon = Icons.info_outline,
    this.color = AppColors.textSecondary,
  });

  final String label;
  final IconData icon;
  final Color color;

  @override
  Widget build(BuildContext context) => Semantics(
        label: label,
        child: ExcludeSemantics(
          child: Wrap(
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: AppSpacing.microGap,
            children: [
              Icon(icon, size: AppIconSize.small, color: color),
              Text(label, style: AppText.caption.copyWith(color: color)),
            ],
          ),
        ),
      );
}

// -- buttons --------------------------------------------------------------------------

/// Shared icon + label content for every button variant.
///
/// A [Wrap] — never a fixed single-line row — so the label wraps onto
/// additional lines and the button grows vertically whenever width is
/// tight or text is scaled up (verified at 320dp with 200% scaling).
/// At standard sizes it renders exactly as the previous icon + label
/// row. It also works shrink-wrapped inline (unbounded width) because
/// [Wrap] sizes to its content there instead of demanding a bound.
class _ButtonLabel extends StatelessWidget {
  const _ButtonLabel({
    required this.label,
    required this.style,
    this.icon,
    this.iconSize = 20,
    this.iconColor,
    this.gap = 9,
  });

  final String label;
  final TextStyle style;
  final IconData? icon;
  final double iconSize;
  final Color? iconColor;
  final double gap;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      alignment: WrapAlignment.center,
      crossAxisAlignment: WrapCrossAlignment.center,
      spacing: gap,
      runSpacing: 4,
      children: [
        if (icon != null) Icon(icon, size: iconSize, color: iconColor),
        Text(label, style: style, textAlign: TextAlign.center),
      ],
    );
  }
}

/// The one prominent action style (emerald, minimum 52dp touch height;
/// grows vertically when its label wraps).
class PrimaryButton extends StatelessWidget {
  const PrimaryButton({
    super.key,
    required this.label,
    this.icon,
    this.onPressed,
    this.busy = false,
  });

  final String label;
  final IconData? icon;
  final VoidCallback? onPressed;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final child = busy
        ? const Wrap(
            alignment: WrapAlignment.center,
            crossAxisAlignment: WrapCrossAlignment.center,
            spacing: AppSpacing.x2,
            children: [
              SizedBox(
                width: 19,
                height: 19,
                child: CircularProgressIndicator(
                  strokeWidth: 2.2,
                  color: AppColors.onPrimary,
                ),
              ),
              Text('Starting…', style: AppText.button),
            ],
          )
        : _ButtonLabel(
            label: label,
            icon: icon,
            style: onPressed == null
                ? AppText.button.copyWith(color: AppColors.disabledForeground)
                : AppText.button,
            iconSize: AppIconSize.standard,
            iconColor: onPressed == null ? AppColors.disabledForeground : null,
            gap: AppSpacing.x2,
          );
    return Semantics(
      button: true,
      enabled: onPressed != null && !busy,
      liveRegion: busy,
      value: busy ? 'In progress' : null,
      label: label,
      child: ElevatedButton(
        onPressed: busy ? null : onPressed,
        style: ButtonStyle(
          backgroundColor: busy
              ? const WidgetStatePropertyAll(AppColors.primary)
              : WidgetStateProperty.resolveWith((states) {
            if (states.contains(WidgetState.disabled)) {
              return AppColors.disabledSurface;
            }
            if (states.contains(WidgetState.pressed)) {
              return AppColors.primaryPressed;
            }
            return AppColors.primary;
          }),
          foregroundColor: busy
              ? const WidgetStatePropertyAll(AppColors.onPrimary)
              : WidgetStateProperty.resolveWith((states) {
            if (states.contains(WidgetState.disabled)) {
              return AppColors.disabledForeground;
            }
            if (states.contains(WidgetState.pressed)) {
              return AppColors.onPrimaryPressed;
            }
            return AppColors.onPrimary;
          }),
          elevation: const WidgetStatePropertyAll(AppElevation.surface),
          overlayColor: WidgetStateProperty.resolveWith((states) {
            if (states.contains(WidgetState.focused)) {
              return AppColors.focus.withValues(alpha: AppOpacity.focusFill);
            }
            if (states.contains(WidgetState.hovered)) {
              return AppColors.focus.withValues(alpha: AppOpacity.subtle);
            }
            return Colors.transparent;
          }),
          minimumSize: const WidgetStatePropertyAll(
            Size(double.infinity, AppSpacing.buttonHeight),
          ),
          shape: WidgetStatePropertyAll(
            RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
          ),
          padding: const WidgetStatePropertyAll(
            EdgeInsets.symmetric(horizontal: 22, vertical: 13),
          ),
        ),
        child: child,
      ),
    );
  }
}

/// Quiet secondary action (hairline outline on transparent ground).
class SecondaryButton extends StatelessWidget {
  const SecondaryButton({
    super.key,
    required this.label,
    this.icon,
    this.onPressed,
    this.color,
    this.busy = false,
    this.busyLabel = 'Working…',
  });

  final String label;
  final IconData? icon;
  final VoidCallback? onPressed;
  final Color? color;
  final bool busy;
  final String busyLabel;

  @override
  Widget build(BuildContext context) {
    final foreground = onPressed == null || busy
        ? AppColors.disabledForeground
        : color ?? AppColors.textPrimary;
    return OutlinedButton(
      onPressed: busy ? null : onPressed,
      style: OutlinedButton.styleFrom(
        foregroundColor: foreground,
        backgroundColor: Colors.transparent,
        side: BorderSide(color: color?.withValues(alpha: AppOpacity.outlineStrong) ?? AppColors.borderStrong),
        disabledForegroundColor: AppColors.disabledForeground,
        minimumSize: const Size(0, AppSpacing.buttonHeightCompact),
        shape: RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x4, vertical: AppSpacing.x3),
        textStyle: AppText.buttonSecondary,
      ).copyWith(overlayColor: _controlInteractionOverlay()),
      child: busy
          ? Wrap(
              alignment: WrapAlignment.center,
              crossAxisAlignment: WrapCrossAlignment.center,
              spacing: AppSpacing.x2,
              children: [
                SizedBox(
                  width: AppIconSize.small,
                  height: AppIconSize.small,
                  child: CircularProgressIndicator(
                    strokeWidth: 2,
                    color: foreground,
                  ),
                ),
                Text(busyLabel, style: AppText.buttonSecondary.copyWith(color: foreground)),
              ],
            )
          : _ButtonLabel(
              label: label,
              icon: icon,
              iconSize: 18,
              iconColor: foreground,
              gap: 8,
              style: AppText.buttonSecondary.copyWith(color: foreground),
            ),
    );
  }
}

/// Accessible one-line permission explanation with an optional honest
/// action. The icon is decorative because title and meaning carry the state.
class PermissionAccessRow extends StatelessWidget {
  const PermissionAccessRow({
    super.key,
    required this.icon,
    required this.title,
    required this.description,
    required this.tone,
    this.actionLabel,
    this.onAction,
  });

  final IconData icon;
  final String title;
  final String description;
  final Color tone;
  final String? actionLabel;
  final VoidCallback? onAction;

  @override
  Widget build(BuildContext context) => Semantics(
        container: true,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          mainAxisSize: MainAxisSize.min,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                ExcludeSemantics(
                  child: Container(
                    width: AppSize.accessGlyph,
                    height: AppSize.accessGlyph,
                    decoration: BoxDecoration(
                      color: AppColors.surfaceRaised,
                      borderRadius: AppRadius.smallBorder,
                    ),
                    alignment: Alignment.center,
                    child: Icon(icon, size: AppIconSize.standard, color: tone),
                  ),
                ),
                const SizedBox(width: AppSpacing.x3),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(title, style: AppText.body),
                      const SizedBox(height: AppSpacing.microGap),
                      Text(description, style: AppText.secondary),
                    ],
                  ),
                ),
              ],
            ),
            if (actionLabel != null && onAction != null) ...[
              const SizedBox(height: AppSpacing.x2),
              Align(
                alignment: AlignmentDirectional.centerStart,
                child: SecondaryButton(
                  label: actionLabel!,
                  icon: RecoveryIcons.permission,
                  onPressed: onAction,
                ),
              ),
            ],
          ],
        ),
      );
}

/// 48dp icon-only action with a tooltip and an explicit semantic label.
class IconActionButton extends StatelessWidget {
  const IconActionButton({
    super.key,
    required this.icon,
    required this.label,
    required this.onPressed,
    this.selected = false,
  });

  final IconData icon;
  final String label;
  final VoidCallback? onPressed;
  final bool selected;

  @override
  Widget build(BuildContext context) => IconButton(
        onPressed: onPressed,
        tooltip: label,
        isSelected: selected,
        icon: Icon(icon),
        selectedIcon: Icon(icon),
        style: IconButton.styleFrom(
          foregroundColor: selected ? AppColors.primary : AppColors.textSecondary,
          disabledForegroundColor: AppColors.disabledForeground,
          backgroundColor: selected
              ? AppColors.primary.withValues(alpha: AppOpacity.tint)
              : AppColors.surfaceRaised,
          side: BorderSide(
            color: selected ? AppColors.primary : AppColors.borderStrong,
          ),
          minimumSize: const Size(
            AppSpacing.minTouchTarget,
            AppSpacing.minTouchTarget,
          ),
          shape: RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        ).copyWith(overlayColor: _controlInteractionOverlay()),
      );
}

/// Accessible selection control for independent file candidates.
class CandidateSelectionControl extends StatelessWidget {
  const CandidateSelectionControl({
    super.key,
    this.semanticsKey,
    required this.selected,
    required this.label,
    required this.onChanged,
  });

  final Key? semanticsKey;
  final bool selected;
  final String label;
  final VoidCallback onChanged;

  @override
  Widget build(BuildContext context) => Semantics(
        key: semanticsKey,
        container: true,
        checked: selected,
        label: label,
        onTap: onChanged,
        child: ExcludeSemantics(
          child: InkWell(
            onTap: onChanged,
            customBorder: const CircleBorder(),
            child: SizedBox(
              width: AppSpacing.minTouchTarget,
              height: AppSpacing.minTouchTarget,
              child: Center(
                child: AnimatedContainer(
                  duration: AppMotion.durationFor(context, AppMotion.short),
                  curve: AppMotion.standardCurve,
                  width: 24,
                  height: 24,
                  decoration: BoxDecoration(
                    color: selected ? AppColors.selected : Colors.transparent,
                    border: Border.all(
                      color: selected ? AppColors.selected : AppColors.borderStrong,
                      width: AppStroke.emphasized,
                    ),
                    borderRadius: AppRadius.smallBorder,
                  ),
                  child: selected
                      ? const Icon(Icons.check, size: AppIconSize.small, color: AppColors.onPrimary)
                      : null,
                ),
              ),
            ),
          ),
        ),
      );
}

/// Restrained destructive/stop action; never styled as a recovery success.
class DestructiveButton extends StatelessWidget {
  const DestructiveButton({
    super.key,
    required this.label,
    required this.onPressed,
    this.icon,
  });

  final String label;
  final VoidCallback? onPressed;
  final IconData? icon;

  @override
  Widget build(BuildContext context) => OutlinedButton(
        onPressed: onPressed,
        style: OutlinedButton.styleFrom(
          foregroundColor: AppColors.error,
          disabledForegroundColor: AppColors.disabledForeground,
          side: BorderSide(
            color: AppColors.error.withValues(alpha: AppOpacity.outlineStrong),
          ),
          minimumSize: const Size(0, AppSpacing.buttonHeightCompact),
          shape: RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        ).copyWith(overlayColor: _controlInteractionOverlay()),
        child: _ButtonLabel(
          label: label,
          icon: icon,
          iconColor: onPressed == null
              ? AppColors.disabledForeground
              : AppColors.error,
          style: AppText.buttonSecondary.copyWith(
            color: onPressed == null
                ? AppColors.disabledForeground
                : AppColors.error,
          ),
        ),
      );
}

/// Compact text action for inline affordances (Grant folder, View diagnostics).
class TextActionButton extends StatelessWidget {
  const TextActionButton({
    super.key,
    required this.label,
    this.icon,
    this.onPressed,
    this.color = AppColors.accent,
  });

  final String label;
  final IconData? icon;
  final VoidCallback? onPressed;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return TextButton(
      onPressed: onPressed,
      style: TextButton.styleFrom(
        foregroundColor: color,
        disabledForegroundColor: AppColors.disabledForeground,
        minimumSize: const Size(0, AppSpacing.minTouchTarget),
        padding: const EdgeInsets.symmetric(horizontal: AppSpacing.x2, vertical: AppSpacing.x2),
        textStyle: const TextStyle(fontSize: 14, fontWeight: FontWeight.w600),
      ).copyWith(overlayColor: _controlInteractionOverlay()),
      child: _ButtonLabel(
        label: label,
        icon: icon,
        iconSize: AppIconSize.small,
        iconColor: onPressed == null ? AppColors.disabledForeground : color,
        gap: AppSpacing.x1,
        style: TextStyle(
          fontSize: 14,
          fontWeight: FontWeight.w600,
          color: onPressed == null ? AppColors.disabledForeground : color,
        ),
      ),
    );
  }
}

// -- states ---------------------------------------------------------------------------

/// Inline error surface with optional retry. Raw codes stay in diagnostics.
class ErrorBanner extends StatelessWidget {
  const ErrorBanner({
    super.key,
    required this.title,
    required this.message,
    this.onRetry,
  });

  final String title;
  final String message;
  final VoidCallback? onRetry;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: const EdgeInsets.all(AppSpacing.x2),
      decoration: BoxDecoration(
        color: AppColors.error.withValues(alpha: AppOpacity.tint),
        borderRadius: AppRadius.mediumBorder,
        border: Border.all(
          color: AppColors.error.withValues(alpha: AppOpacity.alertBorder),
        ),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Icon(Icons.error_outline, size: 20, color: AppColors.error),
          const SizedBox(width: AppSpacing.x3),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  title,
                  style: AppText.bodySmall.copyWith(
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: AppSpacing.microGap),
                Text(
                  message,
                  style: AppText.secondary,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
                if (onRetry != null)
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextActionButton(
                      label: 'Try again',
                      icon: Icons.refresh,
                      onPressed: onRetry,
                      color: AppColors.error,
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// Professional empty state: glyph in a quiet circle, title, one honest
/// explanatory sentence. No illustration placeholders.
class EmptyState extends StatelessWidget {
  const EmptyState({
    super.key,
    required this.icon,
    required this.title,
    required this.message,
  });

  final IconData icon;
  final String title;
  final String message;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: AppSpacing.x4, horizontal: AppSpacing.x3),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: AppSize.stateGlyph,
            height: AppSize.stateGlyph,
            decoration: BoxDecoration(
              color: AppColors.surface,
              shape: BoxShape.circle,
              border: Border.all(color: AppColors.border),
            ),
            child: ExcludeSemantics(
              child: Icon(icon, size: AppIconSize.large, color: AppColors.textSecondary),
            ),
          ),
          const SizedBox(height: AppSpacing.x2),
          Text(
            title,
            style: AppText.sectionTitle,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: AppSpacing.x1),
          Text(
            message,
            style: AppText.secondary,
            textAlign: TextAlign.center,
          ),
        ],
      ),
    );
  }
}

/// Honest activity indicator for running scans. Indeterminate by design
/// (totals are unknown — never a fake percentage or elapsed time). With
/// reduced motion the animation is replaced by a static ring and the
/// status text carries the state; the indicator disappears immediately
/// on terminal states (the caller stops passing `active`).
class ScanProgressBar extends StatelessWidget {
  const ScanProgressBar({super.key, required this.active});

  final bool active;

  @override
  Widget build(BuildContext context) {
    if (!active) return const SizedBox.shrink();
    final reduceMotion = MediaQuery.disableAnimationsOf(context);
    if (reduceMotion) {
      return const SizedBox(
        width: AppSize.scanIndicator,
        height: AppSize.scanIndicator,
        child: Center(
          child: DecoratedBox(
            decoration: BoxDecoration(
              color: AppColors.surfaceRaised,
              shape: BoxShape.circle,
              border: Border.fromBorderSide(
                BorderSide(color: AppColors.border),
              ),
            ),
            child: SizedBox(
              width: AppSize.scanIndicator,
              height: AppSize.scanIndicator,
              child: Icon(
                RecoveryIcons.restore,
                size: AppIconSize.hero,
                color: AppColors.textMuted,
              ),
            ),
          ),
        ),
      );
    }
    return const SizedBox(
      width: AppSize.scanIndicator,
      height: AppSize.scanIndicator,
      child: Stack(
        fit: StackFit.expand,
        children: [
          CircularProgressIndicator(
            strokeWidth: 5,
            color: AppColors.primary,
            backgroundColor: AppColors.surfaceRaised,
          ),
          Center(
            child: Icon(
              RecoveryIcons.restore,
              size: AppIconSize.hero,
              color: AppColors.accent,
            ),
          ),
        ],
      ),
    );
  }
}
