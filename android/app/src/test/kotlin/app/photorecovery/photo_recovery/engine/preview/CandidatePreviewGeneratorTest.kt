package app.photorecovery.photo_recovery.engine.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Only the pure companion helpers are JVM-testable; the Android decoder
 * pipeline itself is covered by the physical-device validation plan.
 */
class CandidatePreviewGeneratorTest {

    @Test
    fun fileNameSanitizesCandidateIds() {
        assertEquals(
            "preview_e1_primary_42_512.jpg",
            AndroidCandidatePreviewGenerator.fileNameFor("e1:primary:42", 512),
        )
        assertEquals(
            "preview_a_b_c_256.jpg",
            AndroidCandidatePreviewGenerator.fileNameFor("a/b:c", 256),
        )
    }

    @Test
    fun fileNameNeverContainsPathSeparatorsOrParentRefs() {
        val name = AndroidCandidatePreviewGenerator.fileNameFor("../../etc/passwd", 512)
        assertFalse(name.contains('/'))
        assertFalse(name.contains(".."))
        assertEquals("preview_______etc_passwd_512.jpg", name)
    }

    @Test
    fun widthBoundsAreSane() {
        assertEquals(96, AndroidCandidatePreviewGenerator.MIN_WIDTH_PX)
        assertEquals(1024, AndroidCandidatePreviewGenerator.MAX_WIDTH_PX)
    }
}
