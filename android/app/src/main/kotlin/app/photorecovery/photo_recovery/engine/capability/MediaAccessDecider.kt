package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.MediaAccessState

/**
 * Pure, JVM-testable per-category media-access mapping for video/audio
 * (Phase 4A). Same API matrix as photos, evaluated independently per
 * category — a video grant never implies audio access and vice versa:
 *
 *  - API 34+: full (`READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO`) > selected
 *    (video only, via the shared `READ_MEDIA_VISUAL_USER_SELECTED`; audio
 *    has no selected mode on any API level) > denied
 *  - API 33: full > denied
 *  - API 24–32: legacy full (`READ_EXTERNAL_STORAGE`, shared) > denied
 *
 * [decideVideo]/[decideAudio] pass the selected grant explicitly so the
 * audio "no selected mode" rule is structural, not a caller convention.
 */
object MediaAccessDecider {

    fun decideVideo(
        sdkInt: Int,
        legacyReadGranted: Boolean,
        mediaVideoGranted: Boolean,
        visualUserSelectedGranted: Boolean,
    ): MediaAccessState = when {
        sdkInt < 24 -> MediaAccessState.UNSUPPORTED
        sdkInt >= 34 -> when {
            mediaVideoGranted -> MediaAccessState.FULL_ACCESS
            visualUserSelectedGranted -> MediaAccessState.SELECTED_ACCESS
            else -> MediaAccessState.DENIED
        }
        sdkInt == 33 -> if (mediaVideoGranted) {
            MediaAccessState.FULL_ACCESS
        } else {
            MediaAccessState.DENIED
        }
        else -> if (legacyReadGranted) { // API 24..32
            MediaAccessState.LEGACY_FULL_ACCESS
        } else {
            MediaAccessState.DENIED
        }
    }

    fun decideAudio(
        sdkInt: Int,
        legacyReadGranted: Boolean,
        mediaAudioGranted: Boolean,
    ): MediaAccessState = when {
        sdkInt < 24 -> MediaAccessState.UNSUPPORTED
        sdkInt >= 33 -> if (mediaAudioGranted) {
            MediaAccessState.FULL_ACCESS
        } else {
            MediaAccessState.DENIED
        }
        else -> if (legacyReadGranted) { // API 24..32
            MediaAccessState.LEGACY_FULL_ACCESS
        } else {
            MediaAccessState.DENIED
        }
    }

    /** True when any access (full, legacy or selected) is present. */
    fun hasAnyAccess(state: MediaAccessState): Boolean =
        state == MediaAccessState.FULL_ACCESS ||
            state == MediaAccessState.LEGACY_FULL_ACCESS ||
            state == MediaAccessState.SELECTED_ACCESS

    /** True only for unrestricted library access (never for selected). */
    fun hasFullAccess(state: MediaAccessState): Boolean =
        state == MediaAccessState.FULL_ACCESS ||
            state == MediaAccessState.LEGACY_FULL_ACCESS
}
