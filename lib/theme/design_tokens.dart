// The single source of truth for All File Recovery's visual language.
// Screens and reusable components consume these values; visual changes
// should be made here rather than introducing feature-local palettes.
import 'package:material_ui/material_ui.dart';

abstract final class AppColors {
  static const Color background = Color(0xFF0F1115);
  static const Color surface = Color(0xFF171A20);
  static const Color surfaceRaised = Color(0xFF1E232B);
  static const Color surfaceAlt = Color(0xFF12151B);
  static const Color border = Color(0xFF2B313A);
  static const Color borderStrong = Color(0xFF3A414D);

  static const Color primary = Color(0xFF1FA971);
  static const Color primaryPressed = Color(0xFF178A5C);
  static const Color accent = Color(0xFF7ED9B2);
  static const Color gold = Color(0xFFD6B36A);
  static const Color onPrimary = Color(0xFF06110D);
  static const Color onPrimaryPressed = Color(0xFF040D09);

  static const Color textPrimary = Color(0xFFF5F2EA);
  static const Color textSecondary = Color(0xFFA8AFB8);
  static const Color textMuted = Color(0xFF8A94A3);
  static const Color neutral = Color(0xFF9AA3AE);

  static const Color success = Color(0xFF34C759);
  static const Color warning = Color(0xFFF4B740);
  static const Color error = Color(0xFFE56B6F);

  // Interaction/state colors are intentionally semantic and subdued.
  static const Color focus = Color(0xFF7ED9B2);
  static const Color selected = Color(0xFF1FA971);
  static const Color disabledForeground = Color(0xFF8A94A3);
  static const Color disabledSurface = Color(0xFF242932);
  static const Color pressedOverlay = Color(0x29178A5C);
  static const Color scrim = Color(0xB8000000);
}

/// Theme extension for semantic surfaces and state colors used by custom UI.
@immutable
class AppSemanticColors extends ThemeExtension<AppSemanticColors> {
  const AppSemanticColors({
    required this.surfaceRaised,
    required this.surfaceInset,
    required this.borderStrong,
    required this.focus,
    required this.selected,
    required this.disabledForeground,
    required this.disabledSurface,
    required this.success,
    required this.warning,
    required this.error,
  });

  final Color surfaceRaised;
  final Color surfaceInset;
  final Color borderStrong;
  final Color focus;
  final Color selected;
  final Color disabledForeground;
  final Color disabledSurface;
  final Color success;
  final Color warning;
  final Color error;

  static const AppSemanticColors standard = AppSemanticColors(
    surfaceRaised: AppColors.surfaceRaised,
    surfaceInset: AppColors.surfaceAlt,
    borderStrong: AppColors.borderStrong,
    focus: AppColors.focus,
    selected: AppColors.selected,
    disabledForeground: AppColors.disabledForeground,
    disabledSurface: AppColors.disabledSurface,
    success: AppColors.success,
    warning: AppColors.warning,
    error: AppColors.error,
  );

  @override
  AppSemanticColors copyWith({
    Color? surfaceRaised,
    Color? surfaceInset,
    Color? borderStrong,
    Color? focus,
    Color? selected,
    Color? disabledForeground,
    Color? disabledSurface,
    Color? success,
    Color? warning,
    Color? error,
  }) => AppSemanticColors(
        surfaceRaised: surfaceRaised ?? this.surfaceRaised,
        surfaceInset: surfaceInset ?? this.surfaceInset,
        borderStrong: borderStrong ?? this.borderStrong,
        focus: focus ?? this.focus,
        selected: selected ?? this.selected,
        disabledForeground: disabledForeground ?? this.disabledForeground,
        disabledSurface: disabledSurface ?? this.disabledSurface,
        success: success ?? this.success,
        warning: warning ?? this.warning,
        error: error ?? this.error,
      );

  @override
  AppSemanticColors lerp(ThemeExtension<AppSemanticColors>? other, double t) {
    if (other is! AppSemanticColors) return this;
    return AppSemanticColors(
      surfaceRaised: Color.lerp(surfaceRaised, other.surfaceRaised, t)!,
      surfaceInset: Color.lerp(surfaceInset, other.surfaceInset, t)!,
      borderStrong: Color.lerp(borderStrong, other.borderStrong, t)!,
      focus: Color.lerp(focus, other.focus, t)!,
      selected: Color.lerp(selected, other.selected, t)!,
      disabledForeground:
          Color.lerp(disabledForeground, other.disabledForeground, t)!,
      disabledSurface: Color.lerp(disabledSurface, other.disabledSurface, t)!,
      success: Color.lerp(success, other.success, t)!,
      warning: Color.lerp(warning, other.warning, t)!,
      error: Color.lerp(error, other.error, t)!,
    );
  }
}

/// Canonical 4dp spacing scale, with stable aliases for existing screens.
abstract final class AppSpacing {
  static const double x1 = 4;
  static const double x2 = 8;
  static const double x3 = 12;
  static const double x4 = 16;
  static const double x5 = 20;
  static const double x6 = 24;
  static const double x8 = 32;

  static const double screenMargin = x5;
  static const double sectionGap = x6;
  static const double blockGap = x4;
  static const double tightGap = x2;
  static const double microGap = x1;
  static const double panelPadding = x4;
  static const double panelPaddingCompact = x3;

  static const double buttonHeight = 52;
  static const double buttonHeightCompact = 48;
  static const double minTouchTarget = 48;
}

abstract final class AppRadius {
  static const double tiny = 4;
  static const double small = 8;
  static const double medium = 12;
  static const double large = 16;
  static const double pill = 999;

  static BorderRadius get tinyBorder => BorderRadius.circular(tiny);
  static BorderRadius get smallBorder => BorderRadius.circular(small);
  static BorderRadius get mediumBorder => BorderRadius.circular(medium);
  static BorderRadius get largeBorder => BorderRadius.circular(large);
  static BorderRadius get pillBorder => BorderRadius.circular(pill);
}

abstract final class AppStroke {
  static const double hairline = 1;
  static const double emphasized = 1.5;
  static const double focus = 2;
}

abstract final class AppSize {
  static const double brandMark = 44;
  static const double accessGlyph = 40;
  static const double previewThumb = 56;
  static const double stateGlyph = 48;
  static const double navigationRowMinHeight = 64;
  static const double statusBadgeMinHeight = 28;
  static const double scanIndicator = 76;
  static const double statusDot = 7;
}

abstract final class AppOpacity {
  static const double subtle = 0.06;
  static const double tint = 0.10;
  static const double outlineTint = 0.28;
  static const double overlay = 0.16;
  static const double focusFill = 0.18;
  static const double mediaScrim = 0.72;
  static const double outlineStrong = 0.55;
  static const double alertBorder = 0.45;
}

abstract final class AppElevation {
  static const double surface = 0;
  static const double overlay = 8;
}

abstract final class AppIconSize {
  static const double small = 16;
  static const double standard = 20;
  static const double large = 24;
  static const double hero = 32;
}

/// Sans-serif platform fallback is intentionally used: no licensed Inter
/// font files were present, so this phase adds no unverified font asset or
/// runtime dependency. Explicit typographic roles keep the platform sans
/// consistent and tabular figures prevent changing measurements jitter.
abstract final class AppText {
  static const String? fontFamily = null;

  static const TextStyle display = TextStyle(
    fontSize: 22,
    fontWeight: FontWeight.w600,
    height: 1.22,
    color: AppColors.textPrimary,
    letterSpacing: -0.25,
  );
  static const TextStyle title = TextStyle(
    fontSize: 17,
    fontWeight: FontWeight.w600,
    height: 1.3,
    color: AppColors.textPrimary,
    letterSpacing: -0.15,
  );
  static const TextStyle sectionTitle = TextStyle(
    fontSize: 15,
    fontWeight: FontWeight.w600,
    height: 1.35,
    color: AppColors.textPrimary,
  );
  static const TextStyle subtitle = TextStyle(
    fontSize: 12.5,
    fontWeight: FontWeight.w400,
    height: 1.4,
    color: AppColors.textSecondary,
  );
  static const TextStyle sectionHeader = TextStyle(
    fontSize: 11.5,
    fontWeight: FontWeight.w600,
    height: 1.35,
    color: AppColors.textSecondary,
    letterSpacing: 0.8,
  );
  static const TextStyle body = TextStyle(
    fontSize: 14,
    fontWeight: FontWeight.w400,
    height: 1.45,
    color: AppColors.textPrimary,
  );
  static const TextStyle bodySmall = TextStyle(
    fontSize: 13,
    fontWeight: FontWeight.w400,
    height: 1.45,
    color: AppColors.textPrimary,
  );
  static const TextStyle secondary = TextStyle(
    fontSize: 12.5,
    fontWeight: FontWeight.w400,
    height: 1.45,
    color: AppColors.textSecondary,
  );
  static const TextStyle caption = TextStyle(
    fontSize: 11.5,
    fontWeight: FontWeight.w400,
    height: 1.4,
    color: AppColors.textMuted,
  );
  static const TextStyle fileName = TextStyle(
    fontSize: 14,
    fontWeight: FontWeight.w500,
    height: 1.35,
    color: AppColors.textPrimary,
  );
  static const TextStyle metadata = TextStyle(
    fontSize: 11.5,
    fontWeight: FontWeight.w400,
    height: 1.4,
    color: AppColors.textSecondary,
  );
  static const TextStyle button = TextStyle(
    fontSize: 15,
    fontWeight: FontWeight.w600,
    height: 1.25,
    color: AppColors.onPrimary,
  );
  static const TextStyle buttonSecondary = TextStyle(
    fontSize: 14,
    fontWeight: FontWeight.w600,
    height: 1.25,
    color: AppColors.textPrimary,
  );
  static final TextStyle technical = TextStyle(
    fontSize: 12.5,
    fontWeight: FontWeight.w500,
    height: 1.45,
    color: AppColors.textPrimary,
    fontFeatures: [FontFeature.tabularFigures()],
  );
  static final TextStyle numeric = TextStyle(
    fontSize: 13,
    fontWeight: FontWeight.w500,
    height: 1.4,
    color: AppColors.textPrimary,
    fontFeatures: [FontFeature.tabularFigures()],
  );
}

abstract final class AppLayout {
  static const double narrowPhone = 360;
  static const double tablet = 600;
  static const double wide = 840;
  static const double maxPhoneContentWidth = 560;
  static const double maxTabletContentWidth = 640;
  static const double maxLargeContentWidth = 720;

  static double gutterFor(double width) => width < narrowPhone ? 16 : 20;
  static double contentWidthFor(double width) => width >= wide
      ? maxLargeContentWidth
      : width >= tablet
          ? maxTabletContentWidth
          : maxPhoneContentWidth;
}

abstract final class AppMotion {
  static const Duration short = Duration(milliseconds: 140);
  static const Duration fade = Duration(milliseconds: 180);
  static const Duration standard = Duration(milliseconds: 220);
  static const Duration emphasis = Duration(milliseconds: 260);
  static const Curve standardCurve = Curves.easeOutCubic;
  static const Curve enterCurve = Curves.easeOutQuart;

  static Duration durationFor(BuildContext context, Duration duration) =>
      MediaQuery.disableAnimationsOf(context) ? Duration.zero : duration;
}
