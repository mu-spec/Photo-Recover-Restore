package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permission-matrix coverage for [PhotoAccessDecider]: legacy (24–32),
 * API 33 media images, API 34+ full/selected/denied, below-minSdk.
 */
class PhotoAccessDeciderTest {

    private fun decide(
        sdkInt: Int,
        legacy: Boolean = false,
        media: Boolean = false,
        selected: Boolean = false,
    ): PhotoAccessState = PhotoAccessDecider.decide(
        sdkInt = sdkInt,
        legacyReadGranted = legacy,
        mediaImagesGranted = media,
        visualUserSelectedGranted = selected,
    )

    @Test
    fun belowMinSdkIsUnsupported() {
        assertEquals(PhotoAccessState.UNSUPPORTED, decide(sdkInt = 23, legacy = true))
        assertEquals(PhotoAccessState.UNSUPPORTED, decide(sdkInt = 21, media = true))
    }

    @Test
    fun legacyApiLevelsUseLegacyGrantOnly() {
        assertEquals(
            PhotoAccessState.LEGACY_FULL_ACCESS,
            decide(sdkInt = 24, legacy = true),
        )
        assertEquals(
            PhotoAccessState.LEGACY_FULL_ACCESS,
            decide(sdkInt = 32, legacy = true),
        )
        assertEquals(PhotoAccessState.DENIED, decide(sdkInt = 28))
        // Media permissions do not exist pre-33; they must not leak in.
        assertEquals(
            PhotoAccessState.DENIED,
            decide(sdkInt = 31, media = true, selected = true),
        )
    }

    @Test
    fun api33RequiresMediaImagesGrant() {
        assertEquals(
            PhotoAccessState.FULL_ACCESS,
            decide(sdkInt = 33, media = true),
        )
        assertEquals(PhotoAccessState.DENIED, decide(sdkInt = 33))
        // Selected-photos concept does not exist on API 33.
        assertEquals(
            PhotoAccessState.DENIED,
            decide(sdkInt = 33, selected = true),
        )
        // Legacy grant is inert once scoped storage media permissions apply.
        assertEquals(
            PhotoAccessState.DENIED,
            decide(sdkInt = 33, legacy = true),
        )
    }

    @Test
    fun api34PlusDistinguishesFullSelectedDenied() {
        assertEquals(
            PhotoAccessState.FULL_ACCESS,
            decide(sdkInt = 34, media = true),
        )
        assertEquals(
            PhotoAccessState.FULL_ACCESS,
            decide(sdkInt = 36, media = true, selected = true),
        )
        assertEquals(
            PhotoAccessState.SELECTED_ACCESS,
            decide(sdkInt = 34, selected = true),
        )
        assertEquals(
            PhotoAccessState.SELECTED_ACCESS,
            decide(sdkInt = 35, selected = true),
        )
        assertEquals(PhotoAccessState.DENIED, decide(sdkInt = 34))
        assertEquals(PhotoAccessState.DENIED, decide(sdkInt = 36))
    }

    @Test
    fun accessPredicates() {
        assertTrue(PhotoAccessDecider.hasAnyAccess(PhotoAccessState.FULL_ACCESS))
        assertTrue(PhotoAccessDecider.hasAnyAccess(PhotoAccessState.LEGACY_FULL_ACCESS))
        assertTrue(PhotoAccessDecider.hasAnyAccess(PhotoAccessState.SELECTED_ACCESS))
        assertFalse(PhotoAccessDecider.hasAnyAccess(PhotoAccessState.DENIED))
        assertFalse(PhotoAccessDecider.hasAnyAccess(PhotoAccessState.UNSUPPORTED))

        assertTrue(PhotoAccessDecider.hasFullAccess(PhotoAccessState.FULL_ACCESS))
        assertTrue(PhotoAccessDecider.hasFullAccess(PhotoAccessState.LEGACY_FULL_ACCESS))
        assertFalse(PhotoAccessDecider.hasFullAccess(PhotoAccessState.SELECTED_ACCESS))
        assertFalse(PhotoAccessDecider.hasFullAccess(PhotoAccessState.DENIED))
    }
}
