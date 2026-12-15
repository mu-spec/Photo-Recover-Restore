// Reusable premium UI components built on design tokens.
//
// Deliberately restrained: flat hairline surfaces instead of card walls,
// one primary-button style, status always as icon + text (never colour
// alone), and scan progress that reflects real engine events only — no
// fake percentages anywhere.
import 'package:material_ui/material_ui.dart';

import '../domain/recovery_models.dart';
import '../theme/design_tokens.dart';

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

/// Compact app mark: gold photo glyph in a hairline-bordered raised
/// tile. The tile carries a whisper-quiet diagonal gradient (raised ->
/// surface) instead of a flat fill, and a stronger hairline than body
/// panels, so the mark reads as a deliberate brand element at 44dp
/// without competing with the hero artwork below it.
class AppLogoMark extends StatelessWidget {
  const AppLogoMark({super.key, this.size = 44});

  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        gradient: const LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [AppColors.surfaceRaised, AppColors.surface],
        ),
        borderRadius: BorderRadius.circular(13),
        border: Border.all(color: AppColors.borderStrong),
      ),
      alignment: Alignment.center,
      child: Icon(
        Icons.photo_library_outlined,
        size: size * 0.5,
        color: AppColors.gold,
      ),
    );
  }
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
        const SizedBox(width: 13),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                title,
                style: AppText.title,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
              const SizedBox(height: 2),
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
          const SizedBox(width: 8),
          IconButton(
            onPressed: onSettings,
            icon: const Icon(Icons.settings_outlined, size: 21),
            style: IconButton.styleFrom(
              backgroundColor: AppColors.surfaceRaised,
              foregroundColor: AppColors.textSecondary,
              side: const BorderSide(color: AppColors.borderStrong),
              minimumSize: const Size(
                AppSpacing.minTouchTarget,
                AppSpacing.minTouchTarget,
              ),
              padding: EdgeInsets.zero,
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(13),
              ),
            ),
            tooltip: 'Settings',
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
          child: Text(title.toUpperCase(), style: AppText.sectionHeader),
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
      padding: const EdgeInsets.symmetric(vertical: 4),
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
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
        decoration: BoxDecoration(
          color: color.withValues(alpha: 0.13),
          borderRadius: AppRadius.pillBorder,
          border: Border.all(color: color.withValues(alpha: 0.4)),
        ),
        child: Wrap(
          crossAxisAlignment: WrapCrossAlignment.center,
          spacing: 7,
          runSpacing: 2,
          children: [
            Container(
              width: 7,
              height: 7,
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
        ? const SizedBox(
            width: 19,
            height: 19,
            child: CircularProgressIndicator(
              strokeWidth: 2.2,
              color: AppColors.onPrimary,
            ),
          )
        : _ButtonLabel(
            label: label,
            icon: icon,
            style: AppText.button,
            iconSize: 21,
            gap: 10,
          );
    return Semantics(
      button: true,
      enabled: onPressed != null && !busy,
      label: label,
      child: ElevatedButton(
        onPressed: busy ? null : onPressed,
        style: ElevatedButton.styleFrom(
          backgroundColor: AppColors.primary,
          foregroundColor: AppColors.onPrimary,
          disabledBackgroundColor: AppColors.surfaceRaised,
          disabledForegroundColor: AppColors.textMuted,
          elevation: 0,
          overlayColor: AppColors.primaryPressed.withValues(alpha: 0.28),
          minimumSize: const Size(double.infinity, AppSpacing.buttonHeight),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(16),
          ),
          padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 13),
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
  });

  final String label;
  final IconData? icon;
  final VoidCallback? onPressed;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final foreground = color ?? AppColors.textPrimary;
    return OutlinedButton(
      onPressed: onPressed,
      style: OutlinedButton.styleFrom(
        foregroundColor: foreground,
        backgroundColor: Colors.transparent,
        side: BorderSide(color: color?.withValues(alpha: 0.55) ?? AppColors.borderStrong),
        minimumSize: const Size(0, AppSpacing.buttonHeightCompact),
        shape: RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
        textStyle: AppText.buttonSecondary,
      ),
      child: _ButtonLabel(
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
        minimumSize: const Size(0, AppSpacing.minTouchTarget),
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
        textStyle: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
      ),
      child: _ButtonLabel(
        label: label,
        icon: icon,
        iconSize: 17,
        iconColor: color,
        gap: 6,
        style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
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
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: AppColors.error.withValues(alpha: 0.1),
        borderRadius: AppRadius.mediumBorder,
        border: Border.all(color: AppColors.error.withValues(alpha: 0.45)),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Icon(Icons.error_outline, size: 20, color: AppColors.error),
          const SizedBox(width: 11),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  title,
                  style: const TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.w600,
                    color: AppColors.textPrimary,
                  ),
                ),
                const SizedBox(height: 2),
                Text(message, style: AppText.secondary),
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
      padding: const EdgeInsets.symmetric(vertical: 16, horizontal: 12),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 46,
            height: 46,
            decoration: BoxDecoration(
              color: AppColors.surface,
              shape: BoxShape.circle,
              border: Border.all(color: AppColors.border),
            ),
            child: Icon(icon, size: 22, color: AppColors.textSecondary),
          ),
          const SizedBox(height: 10),
          Text(
            title,
            style: const TextStyle(
              fontSize: 15,
              fontWeight: FontWeight.w600,
              color: AppColors.textPrimary,
            ),
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: 4),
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
        width: 76,
        height: 76,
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
              width: 76,
              height: 76,
              child: Icon(
                Icons.photo_library_outlined,
                size: 30,
                color: AppColors.textMuted,
              ),
            ),
          ),
        ),
      );
    }
    return const SizedBox(
      width: 76,
      height: 76,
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
              Icons.photo_library_outlined,
              size: 30,
              color: AppColors.accent,
            ),
          ),
        ],
      ),
    );
  }
}
