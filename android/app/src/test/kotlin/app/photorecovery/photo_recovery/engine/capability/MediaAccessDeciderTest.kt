package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 4A per-category media-access matrix: video and audio grants are
 * independent planes. Audio has no "selected media" mode on any API
 * level; video gains it on API 34+ through the shared visual-user
 * selection grant.
 */
class MediaAccessDeciderTest {

    // -- video ------------------------------------------------------------------

    @Test
    fun videoApi34FullAccessWins() {
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            MediaAccessDecider.decideVideo(
                sdkInt = 34,
                legacyReadGranted = false,
                mediaVideoGranted = true,
                visualUserSelectedGranted = false,
            ),
        )
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            MediaAccessDecider.decideVideo(
                sdkInt = 35,
                legacyReadGranted = false,
                mediaVideoGranted = true,
                visualUserSelectedGranted = true,
            ),
        )
    }

    @Test
    fun videoApi34SelectedAccessWhenOnlySelectionGranted() {
        assertEquals(
            MediaAccessState.SELECTED_ACCESS,
            MediaAccessDecider.decideVideo(
                sdkInt = 34,
                legacyReadGranted = false,
                mediaVideoGranted = false,
                visualUserSelectedGranted = true,
            ),
        )
    }

    @Test
    fun videoApi34DeniedWithoutAnyGrant() {
        assertEquals(
            MediaAccessState.DENIED,
            MediaAccessDecider.decideVideo(
                sdkInt = 34,
                legacyReadGranted = true,
                mediaVideoGranted = false,
                visualUserSelectedGranted = false,
            ),
        )
    }

    @Test
    fun videoApi33HasNoSelectedMode() {
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            MediaAccessDecider.decideVideo(
                sdkInt = 33,
                legacyReadGranted = false,
                mediaVideoGranted = true,
                visualUserSelectedGranted = false,
            ),
        )
        assertEquals(
            MediaAccessState.DENIED,
            MediaAccessDecider.decideVideo(
                sdkInt = 33,
                legacyReadGranted = false,
                mediaVideoGranted = false,
                visualUserSelectedGranted = true,
            ),
        )
    }

    @Test
    fun videoLegacyApiUsesLegacyReadGrant() {
        assertEquals(
            MediaAccessState.LEGACY_FULL_ACCESS,
            MediaAccessDecider.decideVideo(
                sdkInt = 32,
                legacyReadGranted = true,
                mediaVideoGranted = false,
                visualUserSelectedGranted = false,
            ),
        )
        assertEquals(
            MediaAccessState.DENIED,
            MediaAccessDecider.decideVideo(
                sdkInt = 28,
                legacyReadGranted = false,
                mediaVideoGranted = true,
                visualUserSelectedGranted = true,
            ),
        )
    }

    @Test
    fun videoBelowApi24IsUnsupported() {
        assertEquals(
            MediaAccessState.UNSUPPORTED,
            MediaAccessDecider.decideVideo(
                sdkInt = 23,
                legacyReadGranted = true,
                mediaVideoGranted = true,
                visualUserSelectedGranted = true,
            ),
        )
    }

    // -- audio --------------------------------------------------------------------

    @Test
    fun audioApi33AndAboveIsFullOrDenied() {
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            MediaAccessDecider.decideAudio(
                sdkInt = 34,
                legacyReadGranted = false,
                mediaAudioGranted = true,
            ),
        )
        assertEquals(
            MediaAccessState.DENIED,
            MediaAccessDecider.decideAudio(
                sdkInt = 34,
                legacyReadGranted = true,
                mediaAudioGranted = false,
            ),
        )
        assertEquals(
            MediaAccessState.FULL_ACCESS,
            MediaAccessDecider.decideAudio(
                sdkInt = 33,
                legacyReadGranted = false,
                mediaAudioGranted = true,
            ),
        )
    }

    @Test
    fun audioLegacyApiUsesLegacyReadGrant() {
        assertEquals(
            MediaAccessState.LEGACY_FULL_ACCESS,
            MediaAccessDecider.decideAudio(
                sdkInt = 32,
                legacyReadGranted = true,
                mediaAudioGranted = false,
            ),
        )
        assertEquals(
            MediaAccessState.DENIED,
            MediaAccessDecider.decideAudio(
                sdkInt = 29,
                legacyReadGranted = false,
                mediaAudioGranted = true,
            ),
        )
    }

    @Test
    fun audioBelowApi24IsUnsupported() {
        assertEquals(
            MediaAccessState.UNSUPPORTED,
            MediaAccessDecider.decideAudio(
                sdkInt = 23,
                legacyReadGranted = true,
                mediaAudioGranted = true,
            ),
        )
    }

    // -- derived predicates ---------------------------------------------------------

    @Test
    fun hasFullAccessExcludesSelectedAndDenied() {
        assertTrue(MediaAccessDecider.hasFullAccess(MediaAccessState.FULL_ACCESS))
        assertTrue(
            MediaAccessDecider.hasFullAccess(MediaAccessState.LEGACY_FULL_ACCESS),
        )
        assertFalse(
            MediaAccessDecider.hasFullAccess(MediaAccessState.SELECTED_ACCESS),
        )
        assertFalse(MediaAccessDecider.hasFullAccess(MediaAccessState.DENIED))
        assertFalse(MediaAccessDecider.hasFullAccess(MediaAccessState.UNSUPPORTED))
    }

    @Test
    fun hasAnyAccessIncludesSelected() {
        assertTrue(MediaAccessDecider.hasAnyAccess(MediaAccessState.FULL_ACCESS))
        assertTrue(
            MediaAccessDecider.hasAnyAccess(MediaAccessState.LEGACY_FULL_ACCESS),
        )
        assertTrue(
            MediaAccessDecider.hasAnyAccess(MediaAccessState.SELECTED_ACCESS),
        )
        assertFalse(MediaAccessDecider.hasAnyAccess(MediaAccessState.DENIED))
        assertFalse(MediaAccessDecider.hasAnyAccess(MediaAccessState.UNSUPPORTED))
    }
}
