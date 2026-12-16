package app.photorecovery.photo_recovery.engine.volumes

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.capability.SafGrantManager
import app.photorecovery.photo_recovery.engine.bridge.BridgeOperationDiagnostics
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.VolumeState
import java.io.File
import java.security.MessageDigest

/**
 * Real storage-volume enumeration via `StorageManager.getStorageVolumes()`
 * (API 24+), with honest per-API-level capability reporting:
 *
 *  - API 24+: UUID ([StorageVolume.getUuid]), description
 *    ([StorageVolume.getDescription]) and emulated flag
 *    ([StorageVolume.isEmulated]) exist since the class was added in
 *    API 24 and are used directly on every supported level.
 *  - API 30+: directory ([StorageVolume.directory]) and MediaStore volume
 *    name ([StorageVolume.getMediaStoreVolumeName]) become available.
 *  - API 29: MediaStore volume enumeration
 *    ([MediaStore.getExternalVolumeNames]) exists; per-volume names are
 *    derived legitimately (primary = `external_primary`, removable = its
 *    UUID, which is how MediaStore names removable volumes) and checked
 *    against that enumeration. Directory does not exist yet.
 *  - API 24–28 (legacy): the primary volume directory is
 *    `Environment.getExternalStorageDirectory()` and removable volumes are
 *    probed via the app-specific external-files directories the system
 *    itself returns (`getExternalFilesDirs`). MediaStore has a single
 *    legacy "external" collection
 *    (`MediaStore.Images.Media.EXTERNAL_CONTENT_URI`) — there is no
 *    per-volume name to report, and `external_primary` is never presented
 *    as a queryable collection name on these levels.
 *
 * Every future-API access sits behind an explicit SDK guard (no reliance on
 * catching linkage errors; Android lint NewApi-clean by construction). No
 * paths are fabricated: probe paths come from system APIs, are used only
 * internally for readability probing / identity fallback, and are never
 * exposed across the bridge. A SAF grant on one folder contributes only
 * the separate `safGranted` flag — never volume-wide readability.
 */
interface StorageVolumeProvider {
    fun listVolumes(): List<StorageVolumeInfo>
}

/**
 * Pure, JVM-testable stable volume identity derivation.
 *
 * Preference order: MediaStore volume name (canonical "primary" for the
 * primary volume) > volume UUID (API 24+) > stable hash of the mount
 * directory. The same physical volume therefore keeps one id across scans
 * on a given device/API level.
 */
object StableVolumeIds {

    const val PRIMARY_VOLUME_ID = "primary"
    const val EXTERNAL_PRIMARY_MEDIASTORE_NAME = "external_primary"

    fun resolve(
        isPrimary: Boolean,
        mediaStoreVolumeName: String?,
        volumeUuid: String?,
        directoryPath: String?,
        isRemovable: Boolean,
    ): String = when {
        !mediaStoreVolumeName.isNullOrBlank() ->
            if (mediaStoreVolumeName == EXTERNAL_PRIMARY_MEDIASTORE_NAME) {
                PRIMARY_VOLUME_ID
            } else {
                mediaStoreVolumeName
            }
        !volumeUuid.isNullOrBlank() -> volumeUuid
        isPrimary -> PRIMARY_VOLUME_ID
        !directoryPath.isNullOrBlank() -> "path-" + sha256Prefix(directoryPath, 12)
        else -> if (isRemovable) "unknown-removable" else "unknown-volume"
    }

    internal fun sha256Prefix(value: String, length: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(length)
    }
}

/**
 * Pure version-compatibility rules for volume reporting (JVM-testable).
 * Inputs are already-extracted primitives so the whole API 24–36 matrix
 * can be exercised without Android framework types.
 */
object LegacyVolumeLogic {

    /** [android.os.storage.StorageVolume.getDirectory] is API 30+. */
    fun usesModernDirectoryApi(sdkInt: Int): Boolean = sdkInt >= 30

    /** [android.os.storage.StorageVolume.getUuid] exists since API 24. */
    fun volumeUuid(apiUuid: String?): String? =
        apiUuid?.takeIf { it.isNotBlank() }

    /**
     * [android.os.storage.StorageVolume.getMediaStoreVolumeName] is API 30+.
     * On API 29 the name is derived the way MediaStore itself defines
     * volumes: primary is `external_primary`
     * ([MediaStore.VOLUME_EXTERNAL_PRIMARY]), removable volumes are named
     * by their UUID. Below API 29 MediaStore exposes one legacy external
     * collection with no per-volume names — report null rather than
     * presenting `external_primary` as a queryable collection name.
     */
    fun mediaStoreVolumeName(
        sdkInt: Int,
        apiName: String?,
        isPrimary: Boolean,
        volumeUuid: String?,
    ): String? = when {
        sdkInt >= 30 -> apiName?.takeIf { it.isNotBlank() }
        sdkInt == 29 -> if (isPrimary) {
            StableVolumeIds.EXTERNAL_PRIMARY_MEDIASTORE_NAME
        } else {
            volumeUuid?.takeIf { it.isNotBlank() }
        }
        else -> null
    }

    /**
     * [android.os.storage.StorageVolume.getDescription] exists since
     * API 24, so the platform label is available on every supported level.
     * Fallback labels are generic and stable (no ids leaked into
     * user-visible labels).
     */
    fun volumeLabel(description: String?, isPrimary: Boolean): String =
        if (!description.isNullOrBlank()) {
            description
        } else if (isPrimary) {
            "Primary storage"
        } else {
            "Removable storage"
        }

    /** [android.os.storage.StorageVolume.isEmulated] exists since API 24. */
    fun isEmulated(apiIsEmulated: Boolean?): Boolean = apiIsEmulated == true

    /**
     * Chooses the probe directory for readability checks.
     *
     *  - API 30+: the volume's own directory from the platform.
     *  - API < 30, primary: `Environment.getExternalStorageDirectory()`.
     *  - API < 30, removable: an app-specific external-files directory that
     *    is not under the primary directory (system-provided via
     *    `getExternalFilesDirs`). There is no public API for a removable
     *    volume's root below API 30, and none is fabricated; when no
     *    secondary directory exists the probe is null and readability rests
     *    on the legacy permission grant alone.
     */
    fun selectProbeDirPath(
        sdkInt: Int,
        isPrimary: Boolean,
        modernPath: String?,
        legacyPrimaryPath: String?,
        secondaryAppDirPaths: List<String>,
    ): String? = when {
        usesModernDirectoryApi(sdkInt) -> modernPath
        isPrimary -> legacyPrimaryPath
        else -> secondaryAppDirPaths.firstOrNull { path ->
            legacyPrimaryPath == null || !path.startsWith(legacyPrimaryPath)
        }
    }

    fun isMounted(state: VolumeState): Boolean =
        state == VolumeState.MOUNTED || state == VolumeState.MOUNTED_READ_ONLY

    /**
     * MediaStore per-volume indexing.
     *  - API 30+: a platform volume name exists only for indexed volumes.
     *  - API 29: the derived name must appear in
     *    [MediaStore.getExternalVolumeNames] (when enumeration succeeded).
     *  - API 24–28: the single legacy external collection indexes every
     *    mounted volume (primary and SD alike).
     */
    fun mediaStoreIndexed(
        sdkInt: Int,
        state: VolumeState,
        mediaStoreVolumeName: String?,
        externalVolumeNames: Set<String>?,
    ): Boolean = when {
        !isMounted(state) -> false
        sdkInt >= 30 -> mediaStoreVolumeName != null
        sdkInt == 29 -> mediaStoreVolumeName != null &&
            (externalVolumeNames == null || mediaStoreVolumeName in externalVolumeNames)
        else -> true
    }

    /**
     * Legacy-filesystem readability, proven three ways: the legacy runtime
     * grant is held, the volume is mounted, and the probe (when one exists)
     * is actually readable. A null probe (no accessible directory handle)
     * defers to grant+mounted; a failed probe is respected as "not
     * readable" even under a grant. SAF grants never contribute here.
     */
    fun legacyFileSystemReadable(
        hasLegacyGrant: Boolean,
        state: VolumeState,
        probeReadable: Boolean?,
    ): Boolean =
        hasLegacyGrant && isMounted(state) && probeReadable != false
}

class AndroidStorageVolumeProvider(
    context: Context,
    private val photoAccessProvider: () -> PhotoAccessState,
    private val safGrantManager: SafGrantManager,
) : StorageVolumeProvider {

    private val appContext: Context = context.applicationContext

    override fun listVolumes(): List<StorageVolumeInfo> {
        val storageManager = appContext.getSystemService(StorageManager::class.java)
            ?: run {
                BridgeOperationDiagnostics.failure(
                    "storageVolumeDiscovery", "storage_service_unavailable",
                )
                return emptyList()
            }
        val volumes = try {
            storageManager.storageVolumes
        } catch (error: Exception) {
            BridgeOperationDiagnostics.failure(
                "storageVolumeDiscovery", "storage_volume_list_failed", error,
            )
            return emptyList()
        }
        val safVolumeIds = try {
            safGrantManager.listGrants().mapNotNull { it.volumeId }.toSet()
        } catch (error: Exception) {
            BridgeOperationDiagnostics.failure(
                "storageVolumeDiscovery", "saf_grant_read_failed", error,
            )
            emptySet()
        }
        // Snapshot of environment facts, evaluated once per enumeration so a
        // permission revoked (or volume unmounted) mid-scan is reflected on
        // the next snapshot rather than cached from process start.
        val sdk = Build.VERSION.SDK_INT
        val hasLegacyGrant = sdk <= 32 &&
            photoAccessProvider() == PhotoAccessState.LEGACY_FULL_ACCESS
        @Suppress("DEPRECATION")
        val legacyPrimaryPath = if (sdk >= 30) {
            null
        } else {
            // Deprecated on API 29+, but the only legitimate primary-volume
            // directory handle on API 24–29. Called only on those levels.
            safeVolumeFact("legacy_primary_path_unavailable") {
                Environment.getExternalStorageDirectory()?.absolutePath
            }
        }
        val secondaryAppDirPaths = if (sdk >= 30) {
            emptyList()
        } else {
            try {
                appContext.getExternalFilesDirs(null)
                    ?.filterNotNull()
                    ?.map { it.absolutePath }
                    ?: emptyList()
            } catch (error: Exception) {
                BridgeOperationDiagnostics.failure(
                    "storageVolumeDiscovery", "external_files_dirs_failed", error,
                )
                emptyList()
            }
        }
        val externalVolumeNames: Set<String>? = if (sdk >= 29) {
            // API 29+ MediaStore enumeration of indexed volume names.
            try {
                MediaStore.getExternalVolumeNames(appContext).toSet()
            } catch (error: Exception) {
                BridgeOperationDiagnostics.failure(
                    "storageVolumeDiscovery", "mediastore_volume_names_failed", error,
                )
                null
            }
        } else {
            null
        }
        return volumes.mapNotNull { volume ->
            mapVolume(
                volume, safVolumeIds, sdk, hasLegacyGrant, legacyPrimaryPath,
                secondaryAppDirPaths, externalVolumeNames,
            )
        }.distinctBy { it.volumeId }
    }

    private fun mapVolume(
        volume: android.os.storage.StorageVolume,
        safVolumeIds: Set<String>,
        sdk: Int,
        hasLegacyGrant: Boolean,
        legacyPrimaryPath: String?,
        secondaryAppDirPaths: List<String>,
        externalVolumeNames: Set<String>?,
    ): StorageVolumeInfo? = try {
        // isPrimary / isRemovable / state exist since API 24 — safe on minSdk.
        val isPrimary = volume.isPrimary
        val isRemovable = volume.isRemovable
        val state = mapState(safeVolumeFact("volume_state_unavailable") { volume.state })

        val uuid = LegacyVolumeLogic.volumeUuid(
            apiUuid = safeVolumeFact("volume_uuid_unavailable") { volume.uuid },
        )
        val mediaStoreName = LegacyVolumeLogic.mediaStoreVolumeName(
            sdkInt = sdk,
            apiName = if (sdk >= 30) {
                safeVolumeFact("volume_mediastore_name_unavailable") {
                    volume.mediaStoreVolumeName
                }
            } else {
                null
            },
            isPrimary = isPrimary,
            volumeUuid = uuid,
        )
        val modernPath = if (sdk >= 30) {
            safeVolumeFact("volume_directory_unavailable") {
                volume.directory?.absolutePath
            }
        } else {
            null
        }
        val probeDirPath = LegacyVolumeLogic.selectProbeDirPath(
            sdkInt = sdk,
            isPrimary = isPrimary,
            modernPath = modernPath,
            legacyPrimaryPath = legacyPrimaryPath,
            secondaryAppDirPaths = secondaryAppDirPaths,
        )
        val volumeId = StableVolumeIds.resolve(
            isPrimary = isPrimary,
            mediaStoreVolumeName = mediaStoreName,
            volumeUuid = uuid,
            directoryPath = probeDirPath,
            isRemovable = isRemovable,
        )
        val safGranted = volumeId in safVolumeIds
        val probeReadable = probeDirPath?.let { path ->
            safeVolumeFact("volume_readability_probe_failed") {
                File(path).canRead()
            } ?: false
        }
        StorageVolumeInfo(
            volumeId = volumeId,
            mediaStoreVolumeName = mediaStoreName,
            label = LegacyVolumeLogic.volumeLabel(
                description = safeVolumeFact("volume_description_unavailable") {
                    volume.getDescription(appContext)
                },
                isPrimary = isPrimary,
            ),
            isPrimary = isPrimary,
            isRemovable = isRemovable,
            isEmulated = LegacyVolumeLogic.isEmulated(
                apiIsEmulated = safeVolumeFact("volume_emulated_flag_unavailable") {
                    volume.isEmulated
                },
            ),
            state = state,
            mediaStoreIndexed = LegacyVolumeLogic.mediaStoreIndexed(
                sdkInt = sdk,
                state = state,
                mediaStoreVolumeName = mediaStoreName,
                externalVolumeNames = externalVolumeNames,
            ),
            // Volume-wide filesystem readability comes only from the legacy
            // plane (grant + mounted + probe). A SAF grant covers one folder
            // tree and is reported solely via safGranted.
            fileSystemReadable = LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = hasLegacyGrant,
                state = state,
                probeReadable = probeReadable,
            ),
            safGranted = safGranted,
        )
    } catch (error: Exception) {
        // One bad volume must never break enumeration of the rest. The
        // operation/error type is visible in bounded diagnostics; identities
        // and paths are deliberately excluded.
        BridgeOperationDiagnostics.failure(
            "storageVolumeDiscovery", "individual_volume_mapping_failed", error,
        )
        null
    }

    private inline fun <T> safeVolumeFact(code: String, read: () -> T): T? = try {
        read()
    } catch (error: Exception) {
        BridgeOperationDiagnostics.failure("storageVolumeDiscovery", code, error)
        null
    }

    private fun mapState(state: String?): VolumeState = when (state) {
        Environment.MEDIA_MOUNTED -> VolumeState.MOUNTED
        Environment.MEDIA_MOUNTED_READ_ONLY -> VolumeState.MOUNTED_READ_ONLY
        Environment.MEDIA_UNMOUNTED -> VolumeState.UNMOUNTED
        Environment.MEDIA_REMOVED -> VolumeState.REMOVED
        Environment.MEDIA_CHECKING -> VolumeState.CHECKING
        else -> VolumeState.UNKNOWN
    }
}
