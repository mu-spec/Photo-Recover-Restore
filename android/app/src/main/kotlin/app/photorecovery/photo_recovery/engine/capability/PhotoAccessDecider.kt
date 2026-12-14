package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.PhotoAccessState

/**
 * Pure, JVM-testable mapping from (SDK level, grant booleans) to the version-
 * aware photo-access state. No Android framework types — all API-level
 * branching lives here so every row of the permission matrix is unit-testable:
 *
 *  - API 34+: full (`READ_MEDIA_IMAGES`) > selected (`READ_MEDIA_VISUAL_USER_SELECTED`) > denied
 *  - API 33: full (`READ_MEDIA_IMAGES`) > denied
 *  - API 24–32: legacy full (`READ_EXTERNAL_STORAGE`) > denied
 */
object PhotoAccessDecider {

    fun decide(
        sdkInt: Int,
        legacyReadGranted: Boolean,
        mediaImagesGranted: Boolean,
        visualUserSelectedGranted: Boolean,
    ): PhotoAccessState = when {
        sdkInt < 24 -> PhotoAccessState.UNSUPPORTED
        sdkInt >= 34 -> when {
            mediaImagesGranted -> PhotoAccessState.FULL_ACCESS
            visualUserSelectedGranted -> PhotoAccessState.SELECTED_ACCESS
            else -> PhotoAccessState.DENIED
        }
        sdkInt == 33 -> if (mediaImagesGranted) {
            PhotoAccessState.FULL_ACCESS
        } else {
            PhotoAccessState.DENIED
        }
        else -> if (legacyReadGranted) { // API 24..32
            PhotoAccessState.LEGACY_FULL_ACCESS
        } else {
            PhotoAccessState.DENIED
        }
    }

    /** True when any photo access (full, legacy or selected) is present. */
    fun hasAnyAccess(state: PhotoAccessState): Boolean =
        state == PhotoAccessState.FULL_ACCESS ||
            state == PhotoAccessState.LEGACY_FULL_ACCESS ||
            state == PhotoAccessState.SELECTED_ACCESS

    /** True only for unrestricted library access (never for selected access). */
    fun hasFullAccess(state: PhotoAccessState): Boolean =
        state == PhotoAccessState.FULL_ACCESS ||
            state == PhotoAccessState.LEGACY_FULL_ACCESS
}
