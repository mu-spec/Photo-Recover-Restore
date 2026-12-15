import '../domain/recovery_models.dart';
import 'recovery_guidance_context.dart';
import 'recovery_guidance_models.dart';
import 'recovery_guidance_rules.dart';

/// Pure deterministic rule evaluation over the current authoritative snapshot.
/// No networking, file reads, hashing, platform probing or state mutation.
class RecoveryGuidanceEngine {
  const RecoveryGuidanceEngine();

  RecoveryRecommendation? evaluate(RecoveryGuidanceContext context) {
    final recommendations = RecoveryGuidanceRules.evaluate(context);
    if (recommendations.isEmpty) return null;
    final unique = <String, RecoveryRecommendation>{};
    for (final recommendation in recommendations) {
      unique.putIfAbsent(recommendation.ruleId, () => recommendation);
    }
    final ordered = unique.values.toList()
      ..sort((a, b) {
        final priority = b.priority.index.compareTo(a.priority.index);
        if (priority != 0) return priority;
        return a.ruleId.compareTo(b.ruleId);
      });
    // One current card only: highest-priority actionable fact wins.
    return ordered.first;
  }

  /// Revalidate a tapped action against a fresh context. A card that became
  /// stale after navigation, a permission refresh or a new scan is inert.
  bool isActionAvailable(
    RecoveryGuidanceAction action,
    RecoveryGuidanceContext context,
  ) {
    if (context.scanInProgress) {
      return action.kind == GuidanceActionKind.openSettings;
    }
    return switch (action.kind) {
      GuidanceActionKind.openSettings => true,
      GuidanceActionKind.requestPhotoAccess =>
        context.photoAccess == PhotoAccessState.denied ||
            context.photoAccess == PhotoAccessState.selectedAccess,
      GuidanceActionKind.requestVideoAccess =>
        context.videoAccess == MediaAccessState.denied ||
            context.videoAccess == MediaAccessState.selectedAccess,
      GuidanceActionKind.requestAudioAccess =>
        context.audioAccess == MediaAccessState.denied ||
            context.audioAccess == MediaAccessState.selectedAccess,
      GuidanceActionKind.selectFolder =>
        (context.currentScope == ScanScope.document ||
            context.currentScope == ScanScope.other) &&
        (context.safGrantCount == 0 &&
            context.safAccess?.status != CapabilityStatus.available &&
            context.safAccess?.status != CapabilityStatus.limited),
      GuidanceActionKind.refreshDeviceStatus => true,
      GuidanceActionKind.continueIncompleteScan =>
        context.canContinueIncomplete &&
            context.scanTerminalState != null &&
            context.sessionId != null,
      GuidanceActionKind.retryCurrentScope =>
        context.currentScope != null &&
            context.scanTerminalState != null &&
            context.scanTerminalState != ScanTerminalState.completed &&
            context.scanTerminalState != ScanTerminalState.cancelled &&
            context.sessionId != null,
    };
  }
}
