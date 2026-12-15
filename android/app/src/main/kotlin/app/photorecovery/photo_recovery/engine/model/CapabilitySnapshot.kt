package app.photorecovery.photo_recovery.engine.model

/** Bridge/model contract version (v6 in Phase 4A: per-category media
 * access states, video/audio trash engines, lazy-hash states, audio
 * playback). Bump only with a schema change (see
 * pigeons/recovery_api.dart). */
const val RECOVERY_CONTRACT_VERSION: Int = 6

/**
 * Immutable snapshot of *authorised* access at a moment in time.
 *
 * Deliberately separate from scan execution status: capabilities describe what
 * the OS currently allows; scan outcomes describe what a coordinator run did.
 * A granted permission never implies complete device coverage (e.g. selected-
 * photos access, unmounted SD volumes and unindexed files remain out of scope
 * even when [photoAccess] is not DENIED).
 */
data class CapabilitySnapshot(
    val contractVersion: Int = RECOVERY_CONTRACT_VERSION,
    val sdkInt: Int,
    val photoAccess: PhotoAccessState,
    /** Independent video access state (Phase 4A). Defaults keep older
     * constructions valid; the resolver always sets the live state. */
    val videoAccess: MediaAccessState = MediaAccessState.DENIED,
    /** Independent audio access state (Phase 4A). */
    val audioAccess: MediaAccessState = MediaAccessState.DENIED,
    /** True when this OS level exposes the MediaStore trash API (API 30+). Behaviour is probed in Phase 2 validation. */
    val mediaStoreTrashSupported: Boolean,
    /** Baseline build: always false (MANAGE_EXTERNAL_STORAGE is not declared). */
    val allFilesAccessGranted: Boolean,
    val sources: List<SourceCapability>,
    val volumes: List<StorageVolumeInfo>,
    /** Independent per-category access states (Phase 3A preparation).
     * [CategoryAccess.engineImplemented] distinguishes "permission state"
     * from "a genuine engine exists in this build". */
    val categoryAccess: List<CategoryAccess> = emptyList(),
    val safAccess: PlaneAccess = PlaneAccess(
        CapabilityStatus.DENIED, "no_saf_grant",
    ),
    val removableAccess: PlaneAccess = PlaneAccess(
        CapabilityStatus.UNMOUNTED, "no_removable_volume",
    ),
)

/** Access state for one file category, independent of other categories. */
data class CategoryAccess(
    val category: FileCategory,
    val status: CapabilityStatus,
    /** Machine-readable reason (never a path/user data). */
    val reasonCode: String? = null,
    /** False = no genuine engine for this category in this build yet. */
    val engineImplemented: Boolean = false,
)

/** Access state for a non-category plane (SAF locations, removable storage). */
data class PlaneAccess(
    val status: CapabilityStatus,
    val reasonCode: String? = null,
)

data class SourceCapability(
    val sourceId: String,
    val status: CapabilityStatus,
    val plane: AccessPlane,
    /** Machine-readable reason code (never a filesystem path or user data). */
    val reasonCode: String? = null,
)

data class StorageVolumeInfo(
    /** Stable identity: MediaStore volume name, volume UUID, or derived id. */
    val volumeId: String,
    val mediaStoreVolumeName: String? = null,
    val label: String,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val isEmulated: Boolean,
    val state: VolumeState,
    /** True when MediaStore indexes this volume for our queries. */
    val mediaStoreIndexed: Boolean,
    /** True only when a filesystem plane legitimately authorises reads here. */
    val fileSystemReadable: Boolean,
    /** True when the user granted a SAF tree inside this volume. */
    val safGranted: Boolean,
)

/** Normalised per-plane availability used by the capability evaluator. */
data class PlaneAvailability(
    val mediaStore: Boolean,
    val legacyFileSystem: Boolean,
    val saf: Boolean,
    val allFilesAccess: Boolean,
    val usbHostMassStorage: Boolean,
)

/** Engine-side scan request (bridge DTO is mapped into this). */
data class ScanRequest(
    val contractVersion: Int = RECOVERY_CONTRACT_VERSION,
    /** Null = all authorised registered sources. */
    val sourceIds: Set<String>? = null,
    val batchSize: Int = 50,
    /** 0 = engine default. */
    val maxConcurrency: Int = 0,
    /** Unified (ALL) or single-category-family scan (Phase 3A). */
    val scope: ScanScope = ScanScope.ALL,
    /** Phase 4: resume each walk source from its saved traversal
     * checkpoint instead of restarting coverage from zero. Checkpoints
     * advance monotonically and clear when a walk completes. */
    val continueIncomplete: Boolean = false,
)
