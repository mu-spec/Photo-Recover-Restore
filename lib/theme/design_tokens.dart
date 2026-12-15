// Design tokens — the single source of truth for the app's visual system.
//
// Established in Phase 1 corrections (full branding/artwork refinement is
// scheduled for Phases 11–12, but professional presentation is never
// deferred). Every screen/component must consume these tokens instead of
// hard-coded values, so the identity stays coherent as screens grow.
import 'package:material_ui/material_ui.dart';

/// Charcoal / emerald / champagne-gold palette (owner-approved visual
/// direction, superseding the earlier navy/blue identity). Emerald is the
/// primary interaction colour; gold is a restrained supporting highlight
/// only. Semantic colours are always paired with icon + text (never colour
/// alone), per DESIGN_AND_UX_STANDARDS §2.
abstract final class AppColors {
  /// Main charcoal background.
  static const Color background = Color(0xFF0F1115);

  /// Primary surface.
  static const Color surface = Color(0xFF171A20);

  /// Elevated surface (panels, tiles) — one step above [surface].
  static const Color surfaceRaised = Color(0xFF1E232B);

  /// Subtle inset surface (below [surface]).
  static const Color surfaceAlt = Color(0xFF12151B);

  /// Hairline borders (preferred over shadows).
  static const Color border = Color(0xFF2B313A);

  /// Stronger hairline for emphasized panels.
  static const Color borderStrong = Color(0xFF3A414D);

  /// Primary emerald — primary actions and focus.
  static const Color primary = Color(0xFF1FA971);

  /// Pressed/deeper emerald for interactive feedback overlays.
  static const Color primaryPressed = Color(0xFF178A5C);

  /// Secondary mint — highlights and in-progress accents, used sparingly.
  static const Color accent = Color(0xFF7ED9B2);

  /// Champagne gold — subtle brand highlight (mark, artwork accents) only.
  static const Color gold = Color(0xFFD6B36A);

  /// Foreground on emerald: near-black green keeps button text at WCAG AA
  /// contrast on #1FA971 (white would not reach 4.5:1 at button sizes).
  static const Color onPrimary = Color(0xFF06110D);
  static const Color textPrimary = Color(0xFFF5F2EA);
  static const Color textSecondary = Color(0xFFA8AFB8);
  static const Color textMuted = Color(0xFF8A94A3);

  static const Color success = Color(0xFF34C759);
  static const Color warning = Color(0xFFF4B740);
  static const Color error = Color(0xFFE56B6F);

  /// Neutral status tone (idle/cancelled/unsupported).
  static const Color neutral = Color(0xFF9AA3AE);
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
    fontWeight: FontWeight.w600,
    height: 1.25,
    color: AppColors.textPrimary,
    letterSpacing: -0.2,
  );

  static const TextStyle title = TextStyle(
    fontSize: 17,
    fontWeight: FontWeight.w600,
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
  /// below 11sp at default scale). Tabular figures keep session ids,
  /// counters and timings aligned and scannable.
  static final TextStyle technical = TextStyle(
    fontSize: 12.5,
    fontWeight: FontWeight.w500,
    height: 1.45,
    color: AppColors.textPrimary,
    fontFeatures: [FontFeature.tabularFigures()],
  );

  /// Customer-facing counts (items scanned / found): tabular numerals so
  /// figures do not jitter as values change, in primary text colour.
  static final TextStyle numeric = TextStyle(
    fontSize: 13,
    fontWeight: FontWeight.w500,
    height: 1.4,
    color: AppColors.textPrimary,
    fontFeatures: [FontFeature.tabularFigures()],
  );
}

/// Motion tokens: short, meaningful fades only. The scanning state is
/// driven by real engine events, never decorative perpetual animation.
abstract final class AppMotion {
  static const Duration fade = Duration(milliseconds: 180);
  static const Duration emphasis = Duration(milliseconds: 260);
}
