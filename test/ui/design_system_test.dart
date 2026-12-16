// Phase 11 design-system regression suite.
// Prepared only: Phase 11 execution verification remains deferred.
import 'dart:ui' show CheckedState, SemanticsAction;

import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:photo_recovery/components/app_components.dart';
import 'package:photo_recovery/domain/recovery_models.dart' as domain;
import 'package:photo_recovery/theme/app_theme.dart';
import 'package:photo_recovery/theme/design_tokens.dart';

import '../support/fixtures.dart';

void main() {
  group('permanent visual identity', () {
    test('palette and semantic theme extension are centralized', () {
      expect(AppColors.background, const Color(0xFF0F1115));
      expect(AppColors.surface, const Color(0xFF171A20));
      expect(AppColors.surfaceRaised, const Color(0xFF1E232B));
      expect(AppColors.primary, const Color(0xFF1FA971));
      expect(AppColors.primaryPressed, const Color(0xFF178A5C));
      expect(AppColors.accent, const Color(0xFF7ED9B2));
      expect(AppColors.gold, const Color(0xFFD6B36A));
      expect(AppColors.textPrimary, const Color(0xFFF5F2EA));
      expect(AppColors.textSecondary, const Color(0xFFA8AFB8));
      expect(AppColors.border, const Color(0xFF2B313A));

      final theme = buildAppTheme();
      expect(theme.extension<AppSemanticColors>(), isNotNull);
      expect(theme.useMaterial3, isTrue);
      expect(theme.materialTapTargetSize, MaterialTapTargetSize.padded);
    });

    test('source-level text contrast remains WCAG AA for core pairings', () {
      expect(_contrast(AppColors.textPrimary, AppColors.background), greaterThanOrEqualTo(4.5));
      expect(_contrast(AppColors.textSecondary, AppColors.surface), greaterThanOrEqualTo(4.5));
      expect(_contrast(AppColors.textMuted, AppColors.surface), greaterThanOrEqualTo(4.5));
      expect(_contrast(AppColors.onPrimary, AppColors.primary), greaterThanOrEqualTo(4.5));
      expect(
        _contrast(AppColors.onPrimaryPressed, AppColors.primaryPressed),
        greaterThanOrEqualTo(4.5),
      );
      expect(
        _contrast(AppColors.disabledForeground, AppColors.disabledSurface),
        greaterThanOrEqualTo(4.5),
      );
      expect(_contrast(AppColors.error, AppColors.surface), greaterThanOrEqualTo(4.5));
      expect(_contrast(AppColors.warning, AppColors.surface), greaterThanOrEqualTo(4.5));
    });
  });

  group('recovery components', () {
    test('all supported categories map to the shared outlined icon family', () {
      expect(RecoveryCategoryIcons.forCategory(domain.FileCategory.photo), RecoveryIcons.photo);
      expect(RecoveryCategoryIcons.forCategory(domain.FileCategory.video), RecoveryIcons.video);
      expect(RecoveryCategoryIcons.forCategory(domain.FileCategory.audio), RecoveryIcons.audio);
      expect(RecoveryCategoryIcons.forCategory(domain.FileCategory.document), RecoveryIcons.document);
      expect(RecoveryCategoryIcons.forCategory(domain.FileCategory.archive), RecoveryIcons.archive);
    });

    testWidgets('only E1 trash evidence receives verified-deletion styling', (tester) async {
      final verifiedTrash = domainCandidate(
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
        evidenceTier: domain.EvidenceTier.e1MediaStoreTrashed,
      );
      final survivingCopy = domainCandidate(
        recoveryClass: domain.RecoveryClass.possibleSurvivingCopy,
        evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
      );
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: Scaffold(
          body: Column(
            children: [
              RecoveryEvidenceBadge(candidate: verifiedTrash),
              RecoveryEvidenceBadge(candidate: survivingCopy),
            ],
          ),
        ),
      ));
      expect(find.text('Confirmed in Trash'), findsOneWidget);
      expect(find.text('Copy found'), findsOneWidget);
      expect(find.text('Verified deleted'), findsNothing);
    });

    testWidgets('mismatched verified classification is shown as unverified', (tester) async {
      final inconsistent = domainCandidate(
        recoveryClass: domain.RecoveryClass.verifiedDeleted,
        evidenceTier: domain.EvidenceTier.e3SurvivingCopy,
      );
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: Scaffold(body: RecoveryEvidenceBadge(candidate: inconsistent)),
      ));
      expect(find.text('Trash status unverified'), findsOneWidget);
    });

    test('restoration success styling requires verified integrity', () {
      final verified = restorationIntegrityPresentation(
        actionLabel: 'Recovered copy saved',
        state: domain.HashVerificationState.verified,
      );
      final unverified = restorationIntegrityPresentation(
        actionLabel: 'Recovered copy saved',
        state: domain.HashVerificationState.unverified,
      );
      final mismatch = restorationIntegrityPresentation(
        actionLabel: 'Recovered copy saved',
        state: domain.HashVerificationState.mismatch,
      );
      expect(verified.label, 'Recovered copy saved');
      expect(verified.color, AppColors.success);
      expect(unverified.label, contains('integrity not verified'));
      expect(unverified.color, AppColors.warning);
      expect(mismatch.label, contains('integrity check failed'));
      expect(mismatch.color, AppColors.error);
    });

    testWidgets('selection control exposes checked state and an action', (tester) async {
      final semantics = tester.ensureSemantics();
      addTearDown(semantics.dispose);
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: Scaffold(
          body: CandidateSelectionControl(
            selected: true,
            label: 'Deselect sample.jpg',
            onChanged: () {},
          ),
        ),
      ));
      final data = tester
          .getSemantics(find.byType(CandidateSelectionControl))
          .getSemanticsData();
      expect(data.flagsCollection.isChecked, isNot(CheckedState.none));
      expect(data.flagsCollection.isChecked, CheckedState.isTrue);
      expect(data.hasAction(SemanticsAction.tap), isTrue);
      expect(data.label, 'Deselect sample.jpg');
    });

    testWidgets('unchecked selection remains semantic and actionable', (tester) async {
      final semantics = tester.ensureSemantics();
      addTearDown(semantics.dispose);
      var changed = false;
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: Scaffold(
          body: CandidateSelectionControl(
            selected: false,
            label: 'Select sample.jpg',
            onChanged: () => changed = true,
          ),
        ),
      ));
      final data = tester
          .getSemantics(find.byType(CandidateSelectionControl))
          .getSemanticsData();
      expect(data.flagsCollection.isChecked, CheckedState.isFalse);
      expect(data.hasAction(SemanticsAction.tap), isTrue);
      expect(data.label, 'Select sample.jpg');
      await tester.tap(find.byType(CandidateSelectionControl));
      expect(changed, isTrue);
    });

    testWidgets('action styles expose a visible keyboard-focus overlay', (tester) async {
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: Scaffold(
          body: Column(
            children: [
              SecondaryButton(label: 'Secondary', onPressed: () {}),
              DestructiveButton(label: 'Delete', onPressed: () {}),
              TextActionButton(label: 'Details', onPressed: () {}),
              IconActionButton(
                icon: Icons.settings_outlined,
                label: 'Settings',
                onPressed: () {},
              ),
            ],
          ),
        ),
      ));
      final expectedFocusOverlay =
          AppColors.focus.withValues(alpha: AppOpacity.focusFill);
      final outlineButtons = tester.widgetList<OutlinedButton>(
        find.byType(OutlinedButton),
      );
      expect(outlineButtons, hasLength(2));
      for (final button in outlineButtons) {
        expect(
          button.style?.overlayColor?.resolve({WidgetState.focused}),
          expectedFocusOverlay,
        );
      }
      expect(
        tester
            .widget<TextButton>(find.byType(TextButton))
            .style
            ?.overlayColor
            ?.resolve({WidgetState.focused}),
        expectedFocusOverlay,
      );
      expect(
        tester
            .widget<IconButton>(find.byType(IconButton))
            .style
            ?.overlayColor
            ?.resolve({WidgetState.focused}),
        expectedFocusOverlay,
      );
    });

    testWidgets('disabled primary action remains disabled and labelled', (tester) async {
      final semantics = tester.ensureSemantics();
      addTearDown(semantics.dispose);
      await tester.pumpWidget(MaterialApp(
        theme: buildAppTheme(),
        home: const Scaffold(
          body: PrimaryButton(label: 'Recover All Files', onPressed: null),
        ),
      ));
      final button = tester.widget<ElevatedButton>(find.byType(ElevatedButton));
      expect(button.onPressed, isNull);
      expect(find.bySemanticsLabel('Recover All Files'), findsWidgets);
    });
  });

  testWidgets('long filename remains scrollable in narrow 200 percent layout', (tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 640);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final longName = 'Camera_2026_${'very_long_filename_' * 6}.jpg';
    await tester.pumpWidget(
      MaterialApp(
        theme: buildAppTheme(),
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(
            textScaler: const TextScaler.linear(2),
          ),
          child: child!,
        ),
        home: Scaffold(
          body: AppContentFrame(
            child: SingleChildScrollView(
              child: Text(longName, style: AppText.fileName),
            ),
          ),
        ),
      ),
    );
    expect(find.text(longName), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  test('responsive layout tokens constrain phone and tablet content', () {
    expect(AppLayout.gutterFor(320), 16);
    expect(AppLayout.gutterFor(400), 20);
    expect(AppLayout.contentWidthFor(390), 560);
    expect(AppLayout.contentWidthFor(800), 640);
    expect(AppLayout.contentWidthFor(900), 720);
    expect(AppSpacing.minTouchTarget, greaterThanOrEqualTo(48));
  });
}

double _contrast(Color foreground, Color background) {
  final a = foreground.computeLuminance();
  final b = background.computeLuminance();
  return (a > b ? a + 0.05 : b + 0.05) /
      (a > b ? b + 0.05 : a + 0.05);
}
