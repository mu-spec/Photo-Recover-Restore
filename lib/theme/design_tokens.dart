// Design tokens — the single source of truth for the app's visual system.
//
// Established in Phase 1 corrections (full branding/artwork refinement is
// scheduled for Phases 11–12, but professional presentation is never
// deferred). Every screen/component must consume these tokens instead of
// hard-coded values, so the identity stays coherent as screens grow.
import 'package:material_ui/material_ui.dart';

/// Midnight-navy palette with precision electric blue and restrained icy
/// cyan. Semantic colours are always paired with icon + text (never colour
/// alone), per DESIGN_AND_UX_STANDARDS §2.
abstract final class AppColors {
  /// Deep blue-black app background.
  static const Color background = Color(0xFF070F1D);

  /// Default raised surface.
  static const Color surface = Color(0xFF0C1A2E);

  /// Content surface (panels, rows) — one step above [surface].
  static const Color surfaceRaised = Color(0xFF11243E);

  /// Subtle inset/hover surface.
  static const Color surfaceAlt = Color(0xFF0F2138);

  /// Hairline borders (preferred over shadows).
  static const Color border = Color(0xFF1D3553);

  /// Stronger hairline for emphasized panels.
  static const Color borderStrong = Color(0xFF2A4A73);

  /// Precision electric blue — primary actions and focus.
  static const Color primary = Color(0xFF2F7DF6);

  /// Icy cyan — highlights and in-progress accents only, used sparingly.
  static const Color accent = Color(0xFF6FD3F7);

  static const Color onPrimary = Color(0xFFFFFFFF);
  static const Color textPrimary = Color(0xFFEAF1FA);
  static const Color textSecondary = Color(0xFF9DB2C9);
  static const Color textMuted = Color(0xFF647A93);

  static const Color success = Color(0xFF35C07C);
  static const Color warning = Color(0xFFE8A33D);
  static const Color error = Color(0xFFE85D54);

  /// Neutral status tone (idle/cancelled/unsupported).
  static const Color neutral = Color(0xFF8FA3BC);
}

/// 8dp-based spacing scale. Screen margins 20dp; sections breathe without
/// the oversized padding/empty-space problems of the old verification UI.
abstract final class AppSpacing {
  static const double screenMargin = 20;
  static const double sectionGap = 26;
  static const double blockGap = 14;
  static const double tightGap = 10;
  static const double microGap = 6;

  static const double panelPadding = 16;
  static const double panelPaddingCompact = 12;

  static const double buttonHeight = 52;
  static const double buttonHeightCompact = 44;
  static const double minTouchTarget = 48;

  /// Content never stretches edge-to-edge on large screens.
  static const double maxContentWidth = 560;
}

/// Restrained radius scale (DESIGN_AND_UX_STANDARDS §2).
abstract final class AppRadius {
  static const double small = 10;
  static const double medium = 14;
  static const double large = 18;
  static const double pill = 999;

  static BorderRadius get smallBorder => BorderRadius.circular(small);
  static BorderRadius get mediumBorder => BorderRadius.circular(medium);
  static BorderRadius get largeBorder => BorderRadius.circular(large);
  static BorderRadius get pillBorder => BorderRadius.circular(pill);
}

/// Typography tokens. The bundled grotesque family arrives with the
/// Phases 11–12 branding pass; [fontFamily] stays null (platform sans)
/// until then, with sizes/weights already locked so bundling a font later
/// is a one-line change.
abstract final class AppText {
  static const String? fontFamily = null;

  static const TextStyle display = TextStyle(
    fontSize: 22,
    fontWeight: FontWeight.w700,
    height: 1.25,
    color: AppColors.textPrimary,
    letterSpacing: -0.2,
  );

  static const TextStyle title = TextStyle(
    fontSize: 17,
    fontWeight: FontWeight.w700,
    height: 1.3,
    color: AppColors.textPrimary,
    letterSpacing: -0.2,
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
    height: 1.3,
    color: AppColors.textSecondary,
    letterSpacing: 1.1,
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

  static const TextStyle button = TextStyle(
    fontSize: 15.5,
    fontWeight: FontWeight.w600,
    height: 1.2,
    color: AppColors.onPrimary,
  );

  static const TextStyle buttonSecondary = TextStyle(
    fontSize: 14,
    fontWeight: FontWeight.w600,
    height: 1.2,
    color: AppColors.textPrimary,
  );

  /// Dense technical values in diagnostics (still platform sans; never
  /// below 11sp at default scale).
  static const TextStyle technical = TextStyle(
    fontSize: 12.5,
    fontWeight: FontWeight.w500,
    height: 1.45,
    color: AppColors.textPrimary,
  );
}

/// Motion tokens: short, meaningful fades only. The scanning state is
/// driven by real engine events, never decorative perpetual animation.
abstract final class AppMotion {
  static const Duration fade = Duration(milliseconds: 180);
  static const Duration emphasis = Duration(milliseconds: 260);
}
