import '../domain/recovery_models.dart';

enum GuidancePriority {
  optionalEducation,
  resultExplanation,
  availableRecoveryAction,
  incompleteCoverage,
  inaccessibleStorage,
  authorization,
  restorationProblem,
}

enum GuidanceTone { neutral, info, warning, error, success }

enum GuidanceIcon { info, access, storage, continueScan, restore, evidence, success }

enum GuidanceActionKind {
  openSettings,
  requestPhotoAccess,
  requestVideoAccess,
  requestAudioAccess,
  selectFolder,
  refreshDeviceStatus,
  continueIncompleteScan,
  retryCurrentScope,
}

/// An explicit local operation, never an arbitrary URI or executable command.
class RecoveryGuidanceAction {
  const RecoveryGuidanceAction({
    required this.kind,
    required this.label,
    this.scope,
  });

  final GuidanceActionKind kind;
  final String label;
  final ScanScope? scope;

  @override
  bool operator ==(Object other) =>
      other is RecoveryGuidanceAction &&
      other.kind == kind &&
      other.label == label &&
      other.scope == scope;

  @override
  int get hashCode => Object.hash(kind, label, scope);
}

class RecoveryRecommendation {
  const RecoveryRecommendation({
    required this.ruleId,
    required this.priority,
    required this.tone,
    required this.icon,
    required this.title,
    required this.message,
    this.action,
  });

  /// Stable rule key used only for deterministic de-duplication/testing.
  final String ruleId;
  final GuidancePriority priority;
  final GuidanceTone tone;
  final GuidanceIcon icon;
  final String title;
  final String message;
  final RecoveryGuidanceAction? action;
}
