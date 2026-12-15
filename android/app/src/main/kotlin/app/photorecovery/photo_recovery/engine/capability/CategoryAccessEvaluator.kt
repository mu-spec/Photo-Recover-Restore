package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.CategoryAccess
import app.photorecovery.photo_recovery.engine.model.CategoryEngines
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAccess

/** Result of one category/plane evaluation round. */
data class CategoryAccessEvaluation(
    val categoryAccess: List<CategoryAccess>,
    val safAccess: PlaneAccess,
    val removableAccess: PlaneAccess,
)

/**
 * Pure per-category access rules (Phase 3A preparation; video/audio live
 * states since Phase 4A).
 *
 * Each category is evaluated independently: a denial for video must never
 * mask photo availability and vice versa. Two facts are reported per
 * category and never conflated:
 *  - [CategoryAccess.status] — access-plane readiness under current grants;
 *  - [CategoryAccess.engineImplemented] — whether a genuine recovery
 *    engine for the category exists in this build (see [CategoryEngines]).
 *
 * Photo/video/audio engines are implemented (Phase 4A) and their states
 * come from their own permission planes. Documents/archives depend on SAF
 * grants for their future plane (Phase 5A) and honestly report
 * engineImplemented=false until then.
 */
object CategoryAccessEvaluator {

    fun evaluate(
        photoAccess: PhotoAccessState,
        safGranted: Boolean,
        removableVolumeMounted: Boolean,
        videoAccess: MediaAccessState = MediaAccessState.DENIED,
        audioAccess: MediaAccessState = MediaAccessState.DENIED,
    ): CategoryAccessEvaluation {
        val categories = FileCategory.values().map { category ->
            val implemented = CategoryEngines.isImplemented(category)
            when (category) {
                FileCategory.PHOTO -> photoCategoryAccess(photoAccess)
                FileCategory.VIDEO -> mediaCategoryAccess(
                    category = FileCategory.VIDEO,
                    access = videoAccess,
                    deniedReason = "video_access_denied",
                    unsupportedReason = "video_access_unsupported",
                )

                FileCategory.AUDIO -> mediaCategoryAccess(
                    category = FileCategory.AUDIO,
                    access = audioAccess,
                    deniedReason = "audio_access_denied",
                    unsupportedReason = "audio_access_unsupported",
                )

                FileCategory.DOCUMENT, FileCategory.ARCHIVE -> CategoryAccess(
                    category = category,
                    status = when {
                        photoAccess == PhotoAccessState.LEGACY_FULL_ACCESS ->
                            CapabilityStatus.AVAILABLE

                        safGranted -> CapabilityStatus.LIMITED
                        else -> CapabilityStatus.DENIED
                    },
                    reasonCode = when {
                        photoAccess == PhotoAccessState.LEGACY_FULL_ACCESS ->
                            "legacy_storage_access"

                        safGranted -> "saf_folder_access"
                        else -> "no_document_access"
                    },
                    engineImplemented = implemented,
                )

                FileCategory.OTHER -> CategoryAccess(
                    category = category,
                    status = CapabilityStatus.DENIED,
                    reasonCode = "no_other_format_engine",
                    engineImplemented = implemented,
                )
            }
        }
        return CategoryAccessEvaluation(
            categoryAccess = categories,
            safAccess = if (safGranted) {
                PlaneAccess(CapabilityStatus.AVAILABLE)
            } else {
                PlaneAccess(CapabilityStatus.DENIED, "no_saf_grant")
            },
            removableAccess = if (removableVolumeMounted) {
                // File-level removable access only; raw USB mass-storage
                // carving is the conditional Phase 16 spike, never implied.
                PlaneAccess(CapabilityStatus.LIMITED, "removable_media_detected")
            } else {
                PlaneAccess(CapabilityStatus.UNMOUNTED, "no_removable_volume")
            },
        )
    }

    private fun photoCategoryAccess(photoAccess: PhotoAccessState): CategoryAccess =
        when (photoAccess) {
            PhotoAccessState.LEGACY_FULL_ACCESS,
            PhotoAccessState.FULL_ACCESS,
            -> CategoryAccess(
                category = FileCategory.PHOTO,
                status = CapabilityStatus.AVAILABLE,
                engineImplemented = true,
            )

            PhotoAccessState.SELECTED_ACCESS -> CategoryAccess(
                category = FileCategory.PHOTO,
                status = CapabilityStatus.LIMITED,
                reasonCode = "selected_photos_access",
                engineImplemented = true,
            )

            PhotoAccessState.DENIED -> CategoryAccess(
                category = FileCategory.PHOTO,
                status = CapabilityStatus.DENIED,
                reasonCode = "photo_access_denied",
                engineImplemented = true,
            )

            PhotoAccessState.UNSUPPORTED -> CategoryAccess(
                category = FileCategory.PHOTO,
                status = CapabilityStatus.UNSUPPORTED,
                reasonCode = "photo_access_unsupported",
                engineImplemented = true,
            )
        }

    /**
     * Video/audio mirror of [photoCategoryAccess] over [MediaAccessState].
     * Audio never reaches SELECTED_ACCESS (no such runtime mode), so its
     * LIMITED branch is structurally unreachable — kept for symmetry.
     */
    private fun mediaCategoryAccess(
        category: FileCategory,
        access: MediaAccessState,
        deniedReason: String,
        unsupportedReason: String,
    ): CategoryAccess = when (access) {
        MediaAccessState.LEGACY_FULL_ACCESS,
        MediaAccessState.FULL_ACCESS,
        -> CategoryAccess(
            category = category,
            status = CapabilityStatus.AVAILABLE,
            engineImplemented = true,
        )

        MediaAccessState.SELECTED_ACCESS -> CategoryAccess(
            category = category,
            status = CapabilityStatus.LIMITED,
            reasonCode = "selected_media_access",
            engineImplemented = true,
        )

        MediaAccessState.DENIED -> CategoryAccess(
            category = category,
            status = CapabilityStatus.DENIED,
            reasonCode = deniedReason,
            engineImplemented = true,
        )

        MediaAccessState.UNSUPPORTED -> CategoryAccess(
            category = category,
            status = CapabilityStatus.UNSUPPORTED,
            reasonCode = unsupportedReason,
            engineImplemented = true,
        )
    }
}
