package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.CategoryAccess
import app.photorecovery.photo_recovery.engine.model.CategoryEngines
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAccess

/** Result of one category/plane evaluation round. */
data class CategoryAccessEvaluation(
    val categoryAccess: List<CategoryAccess>,
    val safAccess: PlaneAccess,
    val removableAccess: PlaneAccess,
)

/**
 * Pure per-category access rules (Phase 3A, §7 preparation).
 *
 * Each category is evaluated independently: a denial for video must never
 * mask photo availability and vice versa. Two facts are reported per
 * category and never conflated:
 *  - [CategoryAccess.status] — access-plane readiness under current grants;
 *  - [CategoryAccess.engineImplemented] — whether a genuine recovery
 *    engine for the category exists in this build (see [CategoryEngines]).
 *
 * Phase 3A reality: only photos have an engine. Video/audio permissions
 * are not yet declared or requested (their engines land in Phase 4A), so
 * they honestly report UNSUPPORTED with engineImplemented=false rather
 * than prompting for permissions nothing can use yet. Documents/archives
 * depend on SAF grants for their future plane (Phase 5A).
 */
object CategoryAccessEvaluator {

    fun evaluate(
        photoAccess: PhotoAccessState,
        safGranted: Boolean,
        removableVolumeMounted: Boolean,
    ): CategoryAccessEvaluation {
        val categories = FileCategory.values().map { category ->
            val implemented = CategoryEngines.isImplemented(category)
            when (category) {
                FileCategory.PHOTO -> photoCategoryAccess(photoAccess)
                FileCategory.VIDEO -> CategoryAccess(
                    category = category,
                    status = CapabilityStatus.UNSUPPORTED,
                    reasonCode = "video_engine_not_implemented",
                    engineImplemented = implemented,
                )

                FileCategory.AUDIO -> CategoryAccess(
                    category = category,
                    status = CapabilityStatus.UNSUPPORTED,
                    reasonCode = "audio_engine_not_implemented",
                    engineImplemented = implemented,
                )

                FileCategory.DOCUMENT, FileCategory.ARCHIVE,
                FileCategory.OTHER,
                -> CategoryAccess(
                    category = category,
                    status = if (safGranted) {
                        CapabilityStatus.LIMITED
                    } else {
                        CapabilityStatus.DENIED
                    },
                    reasonCode = if (safGranted) {
                        "document_engine_not_implemented"
                    } else {
                        "no_saf_grant"
                    },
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
}
