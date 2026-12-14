package app.photorecovery.photo_recovery.engine.volumes

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import app.photorecovery.photo_recovery.engine.capability.SafGrantManager
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.VolumeState
import java.security.MessageDigest

/**
 * Real storage-volume enumeration via `StorageManager.getStorageVolumes()`
 * (API 24+), with per-volume MediaStore names (API 29+), mount states and
 * honestly-computed access flags. No paths are invented: identities come
 * from the OS (MediaStore volume name / volume UUID), falling back to a
 * stable hash of the actual mount directory only on old APIs.
 */
interface StorageVolumeProvider {
    fun listVolumes(): List<StorageVolumeInfo>
}

/**
 * Pure, JVM-testable stable volume identity derivation.
 *
 * Preference order: MediaStore volume name (canonical "primary" for the
 * primary volume) > volume UUID (API 29+) > stable hash of the mount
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

class AndroidStorageVolumeProvider(
    context: Context,
    private val photoAccessProvider: () -> PhotoAccessState,
    private val safGrantManager: SafGrantManager,
) : StorageVolumeProvider {

    private val appContext: Context = context.applicationContext

    override fun listVolumes(): List<StorageVolumeInfo> {
        val storageManager = appContext.getSystemService(StorageManager::class.java)
            ?: return emptyList()
        val volumes = try {
            storageManager.storageVolumes
        } catch (e: Exception) {
            return emptyList()
        }
        val safVolumeIds = try {
            safGrantManager.listGrants().mapNotNull { it.volumeId }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        return volumes.mapNotNull { volume -> mapVolume(volume, safVolumeIds) }
            .distinctBy { it.volumeId }
    }

    private fun mapVolume(
        volume: android.os.storage.StorageVolume,
        safVolumeIds: Set<String>,
    ): StorageVolumeInfo? = try {
        val sdk = Build.VERSION.SDK_INT
        val isPrimary = volume.isPrimary
        val isRemovable = volume.isRemovable
        val mediaStoreName = queryMediaStoreVolumeName(volume, isPrimary)
        val uuid = if (sdk >= 29) {
            runCatching { volume.uuid }.getOrNull()
        } else {
            null
        }
        @Suppress("DEPRECATION")
        val directoryPath = runCatching { volume.directory?.absolutePath }.getOrNull()
        val volumeId = StableVolumeIds.resolve(
            isPrimary = isPrimary,
            mediaStoreVolumeName = mediaStoreName,
            volumeUuid = uuid,
            directoryPath = directoryPath,
            isRemovable = isRemovable,
        )
        val safGranted = volumeId in safVolumeIds
        val photoAccess = photoAccessProvider()
        val legacyReadable = sdk <= 32 &&
            photoAccess == PhotoAccessState.LEGACY_FULL_ACCESS &&
            !directoryPath.isNullOrBlank()
        StorageVolumeInfo(
            volumeId = volumeId,
            mediaStoreVolumeName = mediaStoreName,
            label = queryLabel(volume, isPrimary, volumeId),
            isPrimary = isPrimary,
            isRemovable = isRemovable,
            isEmulated = runCatching { volume.isEmulated }.getOrDefault(false),
            state = mapState(runCatching { volume.state }.getOrNull()),
            mediaStoreIndexed = mediaStoreName != null,
            // Filesystem-readable only via a legitimate plane: legacy-API
            // direct paths under a legacy grant, or a SAF grant on this volume.
            fileSystemReadable = legacyReadable || safGranted,
            safGranted = safGranted,
        )
    } catch (e: Exception) {
        // One bad volume must never break enumeration of the rest.
        null
    }

    private fun queryMediaStoreVolumeName(
        volume: android.os.storage.StorageVolume,
        isPrimary: Boolean,
    ): String? {
        // getMediaStoreVolumeName() is API 29+. On older APIs only the single
        // primary collection exists; name it with the canonical constant value.
        if (Build.VERSION.SDK_INT >= 29) {
            return runCatching { volume.mediaStoreVolumeName }.getOrNull()
        }
        return if (isPrimary) StableVolumeIds.EXTERNAL_PRIMARY_MEDIASTORE_NAME else null
    }

    private fun queryLabel(
        volume: android.os.storage.StorageVolume,
        isPrimary: Boolean,
        volumeId: String,
    ): String {
        // getDescription(Context) is API 29+; older APIs get a stable generic label.
        if (Build.VERSION.SDK_INT >= 29) {
            val description = runCatching { volume.getDescription(appContext) }.getOrNull()
            if (!description.isNullOrBlank()) return description
        }
        return if (isPrimary) "Primary storage" else "Storage $volumeId"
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
