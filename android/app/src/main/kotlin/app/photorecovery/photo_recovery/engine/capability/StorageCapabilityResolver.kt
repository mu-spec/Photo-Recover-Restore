package app.photorecovery.photo_recovery.engine.capability

import android.os.Build
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAvailability
import app.photorecovery.photo_recovery.engine.model.SourceCapability
import app.photorecovery.photo_recovery.engine.sources.AccessRequirement
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import app.photorecovery.photo_recovery.engine.volumes.StorageVolumeProvider

/**
 * Builds immutable [CapabilitySnapshot]s from live OS state. Kept separate
 * from scan execution: the coordinator consults snapshots, never permission
 * APIs directly.
 */
interface StorageCapabilityResolver {
    fun snapshot(): CapabilitySnapshot
}

/**
 * Pure source-availability rules (JVM-testable). Inputs are primitives so the
 * whole matrix can be exercised without Android framework types.
 */
object SourceCapabilityEvaluator {

    fun evaluate(
        descriptor: SourceDescriptor,
        sdkInt: Int,
        photoAccess: PhotoAccessState,
        planes: PlaneAvailability,
    ): Pair<CapabilityStatus, String?> {
        if (sdkInt < descriptor.minSdk) {
            return CapabilityStatus.UNSUPPORTED to "sdk_below_min"
        }
        if (!descriptor.implemented) {
            // Prepared source without an implemented engine (e.g. video/
            // audio trash before Phase 4A): honestly unsupported, and the
            // coordinator must never execute it.
            return CapabilityStatus.UNSUPPORTED to "source_not_implemented"
        }
        return when (descriptor.plane) {
            AccessPlane.MEDIA_STORE -> evaluateMediaStore(descriptor, photoAccess, planes)
            AccessPlane.LEGACY_FILE_SYSTEM -> evaluateLegacyFileSystem(descriptor, photoAccess, planes)
            AccessPlane.SAF -> evaluateSaf(descriptor, planes)
            AccessPlane.ALL_FILES_ACCESS ->
                if (planes.allFilesAccess) {
                    CapabilityStatus.AVAILABLE to null
                } else {
                    CapabilityStatus.DENIED to "all_files_not_granted"
                }
            AccessPlane.USB_HOST_MASS_STORAGE ->
                if (planes.usbHostMassStorage) {
                    CapabilityStatus.AVAILABLE to null
                } else {
                    CapabilityStatus.UNSUPPORTED to "usb_host_unavailable"
                }
        }
    }

    private fun evaluateMediaStore(
        descriptor: SourceDescriptor,
        photoAccess: PhotoAccessState,
        planes: PlaneAvailability,
    ): Pair<CapabilityStatus, String?> {
        if (!planes.mediaStore) {
            return CapabilityStatus.UNSUPPORTED to "media_store_unavailable"
        }
        if (photoAccess == PhotoAccessState.DENIED ||
            photoAccess == PhotoAccessState.UNSUPPORTED
        ) {
            return CapabilityStatus.DENIED to "photo_access_denied"
        }
        // ANY_PHOTO_ACCESS / NONE tolerate selected access for enumeration,
        // but callers must still report the limited library scope from the
        // snapshot's photoAccess field. FULL / LEGACY_OR_FULL degrade to
        // LIMITED under selected access instead of disappearing.
        val limited = when (descriptor.accessRequirement) {
            AccessRequirement.NONE,
            AccessRequirement.ANY_PHOTO_ACCESS,
            -> false

            AccessRequirement.FULL_PHOTO_ACCESS,
            AccessRequirement.FULL_MEDIA_ACCESS,
            ->
                photoAccess != PhotoAccessState.FULL_ACCESS &&
                    photoAccess != PhotoAccessState.LEGACY_FULL_ACCESS

            AccessRequirement.LEGACY_OR_FULL_PHOTO_ACCESS ->
                photoAccess == PhotoAccessState.SELECTED_ACCESS
        }
        return if (limited) {
            CapabilityStatus.LIMITED to "selected_photos_access"
        } else {
            CapabilityStatus.AVAILABLE to null
        }
    }

    private fun evaluateLegacyFileSystem(
        descriptor: SourceDescriptor,
        photoAccess: PhotoAccessState,
        planes: PlaneAvailability,
    ): Pair<CapabilityStatus, String?> {
        if (!planes.legacyFileSystem) {
            return CapabilityStatus.INACCESSIBLE to "legacy_filesystem_unavailable"
        }
        return if (photoAccess == PhotoAccessState.LEGACY_FULL_ACCESS ||
            descriptor.accessRequirement == AccessRequirement.NONE
        ) {
            CapabilityStatus.AVAILABLE to null
        } else {
            CapabilityStatus.DENIED to "legacy_read_not_granted"
        }
    }

    private fun evaluateSaf(
        descriptor: SourceDescriptor,
        planes: PlaneAvailability,
    ): Pair<CapabilityStatus, String?> = if (planes.saf) {
        CapabilityStatus.AVAILABLE to null
    } else {
        CapabilityStatus.DENIED to "no_saf_grant"
    }
}

class AndroidStorageCapabilityResolver(
    private val permissionManager: PermissionManager,
    private val volumeProvider: StorageVolumeProvider,
    private val safGrantManager: SafGrantManager,
    private val sourceDescriptorsProvider: () -> List<SourceDescriptor>,
) : StorageCapabilityResolver {

    override fun snapshot(): CapabilitySnapshot {
        val sdkInt = Build.VERSION.SDK_INT
        val photoAccess = permissionManager.currentPhotoAccess()
        val volumes = try {
            volumeProvider.listVolumes()
        } catch (e: Exception) {
            emptyList()
        }
        val safGrantsExist = try {
            safGrantManager.listGrants().isNotEmpty()
        } catch (e: Exception) {
            false
        }
        val planes = PlaneAvailability(
            // MediaStore exists on every supported API level; per-volume
            // indexing is reported on the volumes themselves.
            mediaStore = true,
            legacyFileSystem = sdkInt <= 32 &&
                photoAccess == PhotoAccessState.LEGACY_FULL_ACCESS,
            saf = safGrantsExist,
            allFilesAccess = permissionManager.isAllFilesAccessGranted(),
            usbHostMassStorage = false, // Phase 16 only; never in the baseline.
        )
        val sources = sourceDescriptorsProvider().map { descriptor ->
            val (status, reason) = SourceCapabilityEvaluator.evaluate(
                descriptor = descriptor,
                sdkInt = sdkInt,
                photoAccess = photoAccess,
                planes = planes,
            )
            SourceCapability(
                sourceId = descriptor.sourceId,
                status = status,
                plane = descriptor.plane,
                reasonCode = reason,
            )
        }
        val categoryEvaluation = CategoryAccessEvaluator.evaluate(
            photoAccess = photoAccess,
            safGranted = safGrantsExist,
            removableVolumeMounted = volumes.any { volume ->
                volume.isRemovable &&
                    (volume.state ==
                        app.photorecovery.photo_recovery.engine.model.VolumeState.MOUNTED ||
                        volume.state ==
                        app.photorecovery.photo_recovery.engine.model.VolumeState.MOUNTED_READ_ONLY)
            },
        )
        return CapabilitySnapshot(
            sdkInt = sdkInt,
            photoAccess = photoAccess,
            mediaStoreTrashSupported = sdkInt >= 30,
            allFilesAccessGranted = planes.allFilesAccess,
            sources = sources,
            volumes = volumes,
            categoryAccess = categoryEvaluation.categoryAccess,
            safAccess = categoryEvaluation.safAccess,
            removableAccess = categoryEvaluation.removableAccess,
        )
    }
}
