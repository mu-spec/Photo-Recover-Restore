import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:photo_recovery/assistant/recovery_guidance_card.dart';
import 'package:photo_recovery/assistant/recovery_guidance_models.dart';

void main() {
  testWidgets('guidance remains readable at 320dp and 200% text', (tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320, 900);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    await tester.pumpWidget(
      MaterialApp(
        home: MediaQuery(
          data: MediaQueryData(
            size: const Size(320, 900),
            textScaler: const TextScaler.linear(2),
          ),
          child: Scaffold(
            body: SingleChildScrollView(
              padding: const EdgeInsets.all(12),
              child: RecoveryGuidanceCard(
                recommendation: const RecoveryRecommendation(
                  ruleId: 'test_access',
                  priority: GuidancePriority.authorization,
                  tone: GuidanceTone.info,
                  icon: GuidanceIcon.access,
                  title: 'Review photo access',
                  message:
                      'Only photos you selected are available to this scan. Changing access does not guarantee that more recoverable files exist.',
                  action: RecoveryGuidanceAction(
                    kind: GuidanceActionKind.requestPhotoAccess,
                    label: 'Review access',
                  ),
                ),
                onAction: (_) {},
              ),
            ),
          ),
        ),
      ),
    );
    await tester.pump();

    expect(tester.takeException(), isNull);
    expect(find.text('Review photo access'), findsOneWidget);
    expect(find.text('Review access'), findsOneWidget);
    final buttonSize = tester.getSize(find.byType(OutlinedButton));
    expect(buttonSize.height, greaterThanOrEqualTo(48));
  });

  testWidgets('card semantics expose the complete guidance without icon noise',
      (tester) async {
    final semantics = tester.ensureSemantics();
    const completeGuidanceLabel =
        'No validated candidates were found. Only completed accessible sources are described.';

    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(
          body: RecoveryGuidanceCard(
            recommendation: RecoveryRecommendation(
              ruleId: 'empty_result',
              priority: GuidancePriority.resultExplanation,
              tone: GuidanceTone.info,
              icon: GuidanceIcon.info,
              title: 'No validated candidates were found',
              message: 'Only completed accessible sources are described.',
            ),
          ),
        ),
      ),
    );

    final cardSemantics = find.byWidgetPredicate(
      (widget) =>
          widget is Semantics &&
          widget.properties.label == completeGuidanceLabel,
    );
    expect(cardSemantics, findsOneWidget);
    final renderedData =
        tester.getSemantics(cardSemantics).getSemanticsData();
    expect(renderedData.label, completeGuidanceLabel);
    expect(renderedData.flagsCollection.isLiveRegion, isTrue);
    // Flutter verifies active semantics handles before registered tear-down
    // callbacks run, so release it explicitly within the test body.
    semantics.dispose();
  });
}
