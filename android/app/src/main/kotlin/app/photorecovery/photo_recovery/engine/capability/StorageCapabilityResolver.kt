package app.photorecovery.photo_recovery.engine.capability

import android.os.Build
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAvailability
import app.photorecovery.photo_recovery.engine.model.SourceCapability
import app.photorecovery.photo_recovery.engine.sources.AccessRequirement
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import app.photorecovery.photo_recovery.engine.volumes.StorageVolumeProvider
import app.photorecovery.photo_recovery.engine.bridge.BridgeOperationDiagnostics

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
        videoAccess: MediaAccessState = MediaAccessState.DENIED,
        audioAccess: MediaAccessState = MediaAccessState.DENIED,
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
            AccessPlane.MEDIA_STORE -> evaluateMediaStore(
                descriptor, photoAccess, videoAccess, audioAccess, planes,
            )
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
        videoAccess: MediaAccessState,
        audioAccess: MediaAccessState,
        planes: PlaneAvailability,
    ): Pair<CapabilityStatus, String?> {
        if (!planes.mediaStore) {
            return CapabilityStatus.UNSUPPORTED to "media_store_unavailable"
        }
        // Category-isolated planes (Phase 4A): a video source is gated by
        // the VIDEO grant, an audio source by AUDIO, never by the photo
        // grant — denials stay independent per category.
        val (denied, limited, deniedReason, limitedReason) = when (descriptor.category) {
            FileCategory.VIDEO -> MediaStoreVerdict(
                denied = videoAccess == MediaAccessState.DENIED ||
                    videoAccess == MediaAccessState.UNSUPPORTED,
                limited = requiresFull(descriptor) &&
                    !MediaAccessDecider.hasFullAccess(videoAccess),
                deniedReason = "video_access_denied",
                limitedReason = "selected_media_access",
            )
            FileCategory.AUDIO -> MediaStoreVerdict(
                denied = audioAccess == MediaAccessState.DENIED ||
                    audioAccess == MediaAccessState.UNSUPPORTED,
                limited = requiresFull(descriptor) &&
                    !MediaAccessDecider.hasFullAccess(audioAccess),
                deniedReason = "audio_access_denied",
                limitedReason = "selected_media_access",
            )
            FileCategory.DOCUMENT, FileCategory.ARCHIVE -> MediaStoreVerdict(
                // Files-collection probes are self-authorizing per
                // provider (no media permission confers document
                // access, and none is required to attempt the bounded
                // probe); the source itself decides support honestly.
                denied = false,
                limited = false,
                deniedReason = "document_access_denied",
                limitedReason = "document_access_limited",
            )

            else -> MediaStoreVerdict(
                denied = photoAccess == PhotoAccessState.DENIED ||
                    photoAccess == PhotoAccessState.UNSUPPORTED,
                limited = when (descriptor.accessRequirement) {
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
                },
                deniedReason = "photo_access_denied",
                limitedReason = "selected_photos_access",
            )
        }
        if (denied) {
            return CapabilityStatus.DENIED to deniedReason
        }
        // FULL requirements degrade to LIMITED under selected access
        // instead of disappearing; callers must still report the limited
        // library scope from the snapshot's per-category access fields.
        return if (limited) {
            CapabilityStatus.LIMITED to limitedReason
        } else {
            CapabilityStatus.AVAILABLE to null
        }
    }

    private data class MediaStoreVerdict(
        val denied: Boolean,
        val limited: Boolean,
        val deniedReason: String,
        val limitedReason: String,
    )

    private fun requiresFull(descriptor: SourceDescriptor): Boolean =
        descriptor.accessRequirement == AccessRequirement.FULL_MEDIA_ACCESS ||
            descriptor.accessRequirement == AccessRequirement.FULL_PHOTO_ACCESS ||
            descriptor.accessRequirement == AccessRequirement.LEGACY_OR_FULL_PHOTO_ACCESS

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
        val videoAccess = permissionManager.currentVideoAccess()
        val audioAccess = permissionManager.currentAudioAccess()
        val volumes = try {
            volumeProvider.listVolumes()
        } catch (error: Exception) {
            BridgeOperationDiagnostics.failure("getCapabilities", "volume_discovery_failed", error)
            emptyList()
        }
        val safGrantsExist = try {
            safGrantManager.listGrants().isNotEmpty()
        } catch (error: Exception) {
            BridgeOperationDiagnostics.failure("getCapabilities", "saf_grant_query_failed", error)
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
                videoAccess = videoAccess,
                audioAccess = audioAccess,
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
            videoAccess = videoAccess,
            audioAccess = audioAccess,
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
            videoAccess = videoAccess,
            audioAccess = audioAccess,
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
