import '../domain/recovery_models.dart';
import 'recovery_guidance_context.dart';

enum GuidanceAccessReadiness { unknown, full, selected, limited, denied, unsupported }

enum AndroidStorageModel {
  unknown,
  legacySharedStorage,
  scopedStorage,
  independentMediaPermissions,
  selectedMediaMayBeAvailable,
}

AndroidStorageModel androidStorageModelFor(int? sdkInt) {
  if (sdkInt == null || sdkInt < 24 || sdkInt > 36) {
    return AndroidStorageModel.unknown;
  }
  if (sdkInt <= 28) return AndroidStorageModel.legacySharedStorage;
  if (sdkInt <= 32) return AndroidStorageModel.scopedStorage;
  if (sdkInt == 33) return AndroidStorageModel.independentMediaPermissions;
  return AndroidStorageModel.selectedMediaMayBeAvailable;
}

/// Capability-only interpretation. This does not infer that a device or OEM
/// has a recovery mechanism beyond the actual capability snapshot.
class RecoveryCapabilityAssessment {
  const RecoveryCapabilityAssessment({
    required this.anyAuthorizedCategory,
    required this.hasUsableSource,
    required this.noSourcesRegistered,
    required this.hasFolderGrant,
    required this.removableVolumeProblem,
    required this.accessForCurrentScope,
    required this.selectedMediaScope,
  });

  final bool anyAuthorizedCategory;
  final bool hasUsableSource;
  final bool noSourcesRegistered;
  final bool hasFolderGrant;
  final bool removableVolumeProblem;
  final GuidanceAccessReadiness accessForCurrentScope;
  final bool selectedMediaScope;
}

class RecoveryCapabilityEvaluator {
  const RecoveryCapabilityEvaluator._();

  static RecoveryCapabilityAssessment evaluate(
    RecoveryGuidanceContext context,
  ) {
    final hasFolderGrant = context.safGrantCount > 0 ||
        context.safAccess?.status == CapabilityStatus.available ||
        context.safAccess?.status == CapabilityStatus.limited;
    final hasLegacyFolderAccess = context.categoryAccess.any(
      (entry) =>
          (entry.category == FileCategory.document ||
              entry.category == FileCategory.archive) &&
          entry.engineImplemented &&
          (entry.status == CapabilityStatus.available ||
              entry.status == CapabilityStatus.limited),
    );
    final photoReady = _photoReady(context.photoAccess);
    final videoReady = _mediaReady(context.videoAccess);
    final audioReady = _mediaReady(context.audioAccess);
    final anyAuthorized = photoReady || videoReady || audioReady ||
        hasFolderGrant || hasLegacyFolderAccess;
    final hasSource = context.sourceCapabilities.any(
      (source) =>
          source.status == CapabilityStatus.available ||
          source.status == CapabilityStatus.limited,
    );
    final removableProblem = context.volumes.any(
      (volume) =>
          volume.isRemovable &&
          (volume.state == VolumeState.removed ||
              volume.state == VolumeState.unmounted),
    );

    final scope = context.currentScope;
    final access = switch (scope) {
      ScanScope.photo => _photoReadiness(context.photoAccess),
      ScanScope.video => _mediaReadiness(context.videoAccess),
      ScanScope.audio => _mediaReadiness(context.audioAccess),
      ScanScope.document => hasFolderGrant || hasLegacyFolderAccess
          ? GuidanceAccessReadiness.limited
          : _categoryReadiness(context, FileCategory.document),
      ScanScope.other => hasFolderGrant || hasLegacyFolderAccess
          ? GuidanceAccessReadiness.limited
          : _categoryReadiness(context, FileCategory.archive),
      ScanScope.all => !anyAuthorized
          ? context.capabilitiesKnown
              ? GuidanceAccessReadiness.denied
              : GuidanceAccessReadiness.unknown
          : (context.photoAccess == PhotoAccessState.fullAccess ||
                  context.photoAccess == PhotoAccessState.legacyFullAccess ||
                  context.videoAccess == MediaAccessState.fullAccess ||
                  context.videoAccess == MediaAccessState.legacyFullAccess ||
                  context.audioAccess == MediaAccessState.fullAccess ||
                  context.audioAccess == MediaAccessState.legacyFullAccess ||
                  hasFolderGrant ||
                  hasLegacyFolderAccess)
              ? GuidanceAccessReadiness.full
              : GuidanceAccessReadiness.selected,
      null => GuidanceAccessReadiness.unknown,
    };

    return RecoveryCapabilityAssessment(
      anyAuthorizedCategory: anyAuthorized,
      hasUsableSource: hasSource,
      noSourcesRegistered: context.capabilitiesKnown &&
          context.sourceCapabilities.isEmpty,
      hasFolderGrant: hasFolderGrant,
      removableVolumeProblem: removableProblem,
      accessForCurrentScope: access,
      selectedMediaScope: scope == null
          ? context.photoAccess == PhotoAccessState.selectedAccess ||
              context.videoAccess == MediaAccessState.selectedAccess ||
              context.audioAccess == MediaAccessState.selectedAccess
          : scope == ScanScope.photo
              ? context.photoAccess == PhotoAccessState.selectedAccess
              : scope == ScanScope.video
                  ? context.videoAccess == MediaAccessState.selectedAccess
                  : scope == ScanScope.audio &&
                      context.audioAccess == MediaAccessState.selectedAccess,
    );
  }

  static bool _photoReady(PhotoAccessState? state) =>
      state == PhotoAccessState.fullAccess ||
      state == PhotoAccessState.legacyFullAccess ||
      state == PhotoAccessState.selectedAccess;

  static bool _mediaReady(MediaAccessState? state) =>
      state == MediaAccessState.fullAccess ||
      state == MediaAccessState.legacyFullAccess ||
      state == MediaAccessState.selectedAccess;

  static GuidanceAccessReadiness _photoReadiness(PhotoAccessState? state) =>
      switch (state) {
        null => GuidanceAccessReadiness.unknown,
        PhotoAccessState.fullAccess || PhotoAccessState.legacyFullAccess =>
          GuidanceAccessReadiness.full,
        PhotoAccessState.selectedAccess => GuidanceAccessReadiness.selected,
        PhotoAccessState.denied => GuidanceAccessReadiness.denied,
        PhotoAccessState.unsupported => GuidanceAccessReadiness.unsupported,
      };

  static GuidanceAccessReadiness _mediaReadiness(MediaAccessState? state) =>
      switch (state) {
        null => GuidanceAccessReadiness.unknown,
        MediaAccessState.fullAccess || MediaAccessState.legacyFullAccess =>
          GuidanceAccessReadiness.full,
        MediaAccessState.selectedAccess => GuidanceAccessReadiness.selected,
        MediaAccessState.denied => GuidanceAccessReadiness.denied,
        MediaAccessState.unsupported => GuidanceAccessReadiness.unsupported,
      };

  static GuidanceAccessReadiness _categoryReadiness(
    RecoveryGuidanceContext context,
    FileCategory category,
  ) {
    final matches = context.categoryAccess.where((entry) => entry.category == category);
    if (matches.isEmpty) return GuidanceAccessReadiness.unknown;
    final entry = matches.first;
    if (!entry.engineImplemented) return GuidanceAccessReadiness.unsupported;
    return switch (entry.status) {
      CapabilityStatus.available => GuidanceAccessReadiness.full,
      CapabilityStatus.limited => GuidanceAccessReadiness.limited,
      CapabilityStatus.denied => GuidanceAccessReadiness.denied,
      CapabilityStatus.unsupported => GuidanceAccessReadiness.unsupported,
      CapabilityStatus.inaccessible || CapabilityStatus.unmounted =>
        GuidanceAccessReadiness.limited,
    };
  }
}
