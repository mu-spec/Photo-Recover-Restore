// Application theme assembled entirely from the permanent design tokens.
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'design_tokens.dart';

abstract final class AppSystemBars {
  static const SystemUiOverlayStyle overlay = SystemUiOverlayStyle(
    statusBarColor: Color(0x00000000),
    statusBarIconBrightness: Brightness.light,
    systemNavigationBarColor: AppColors.background,
    systemNavigationBarIconBrightness: Brightness.light,
    systemNavigationBarDividerColor: Color(0x00000000),
  );
}

WidgetStateProperty<Color?> _interactionOverlay() =>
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

ThemeData buildAppTheme() {
  const scheme = ColorScheme.dark(
    primary: AppColors.primary,
    onPrimary: AppColors.onPrimary,
    secondary: AppColors.accent,
    onSecondary: AppColors.onPrimary,
    surface: AppColors.surface,
    onSurface: AppColors.textPrimary,
    error: AppColors.error,
    onError: AppColors.onPrimary,
    outline: AppColors.border,
  );
  final focusBorder = OutlineInputBorder(
    borderRadius: AppRadius.mediumBorder,
    borderSide: const BorderSide(color: AppColors.focus, width: AppStroke.focus),
  );

  return ThemeData(
    useMaterial3: true,
    colorScheme: scheme,
    scaffoldBackgroundColor: AppColors.background,
    fontFamily: AppText.fontFamily,
    visualDensity: VisualDensity.standard,
    materialTapTargetSize: MaterialTapTargetSize.padded,
    focusColor: AppColors.focus.withValues(alpha: AppOpacity.focusFill),
    hoverColor: AppColors.textPrimary.withValues(alpha: AppOpacity.subtle),
    splashColor: AppColors.pressedOverlay,
    extensions: const <ThemeExtension<dynamic>>[
      AppSemanticColors.standard,
    ],
    appBarTheme: const AppBarTheme(
      backgroundColor: AppColors.background,
      foregroundColor: AppColors.textPrimary,
      surfaceTintColor: Colors.transparent,
      elevation: 0,
      scrolledUnderElevation: 0,
      centerTitle: false,
      titleTextStyle: AppText.title,
      iconTheme: IconThemeData(color: AppColors.textPrimary),
      systemOverlayStyle: AppSystemBars.overlay,
    ),
    dividerTheme: const DividerThemeData(
      color: AppColors.border,
      thickness: AppStroke.hairline,
      space: AppStroke.hairline,
    ),
    progressIndicatorTheme: const ProgressIndicatorThemeData(
      color: AppColors.primary,
      linearTrackColor: AppColors.surfaceRaised,
      circularTrackColor: AppColors.surfaceRaised,
    ),
    iconTheme: const IconThemeData(
      color: AppColors.textSecondary,
      size: AppIconSize.standard,
    ),
    textTheme: const TextTheme(
      displaySmall: AppText.display,
      titleLarge: AppText.title,
      titleMedium: AppText.sectionTitle,
      bodyLarge: AppText.body,
      bodyMedium: AppText.bodySmall,
      bodySmall: AppText.secondary,
      labelLarge: AppText.buttonSecondary,
    ),
    elevatedButtonTheme: ElevatedButtonThemeData(
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll(
          Size(0, AppSpacing.buttonHeight),
        ),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        ),
        overlayColor: _interactionOverlay(),
        elevation: const WidgetStatePropertyAll(0),
      ),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll(
          Size(0, AppSpacing.buttonHeightCompact),
        ),
        side: const WidgetStatePropertyAll(
          BorderSide(color: AppColors.borderStrong),
        ),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        ),
        overlayColor: _interactionOverlay(),
        foregroundColor: const WidgetStatePropertyAll(AppColors.textPrimary),
      ),
    ),
    iconButtonTheme: IconButtonThemeData(
      style: ButtonStyle(
        minimumSize: const WidgetStatePropertyAll(
          Size(AppSpacing.minTouchTarget, AppSpacing.minTouchTarget),
        ),
        shape: WidgetStatePropertyAll(
          RoundedRectangleBorder(borderRadius: AppRadius.mediumBorder),
        ),
        overlayColor: _interactionOverlay(),
      ),
    ),
    inputDecorationTheme: InputDecorationTheme(
      filled: true,
      fillColor: AppColors.surface,
      enabledBorder: OutlineInputBorder(
        borderRadius: AppRadius.mediumBorder,
        borderSide: const BorderSide(color: AppColors.border),
      ),
      focusedBorder: focusBorder,
      errorBorder: OutlineInputBorder(
        borderRadius: AppRadius.mediumBorder,
        borderSide: const BorderSide(color: AppColors.error),
      ),
      contentPadding: const EdgeInsets.symmetric(
        horizontal: AppSpacing.x4,
        vertical: AppSpacing.x3,
      ),
    ),
  );
}
