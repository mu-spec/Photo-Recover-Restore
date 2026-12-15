package app.photorecovery.photo_recovery.engine.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 corrections (§5/§9) backup-manifest provenance tests
 * (prepared, not executed under workflow v1.4). A manifest NAME alone
 * must never authorize backup publication.
 */
class BackupManifestValidatorTest {

    private fun proven(
        content: String,
        name: String = "IMG_2023.jpg",
        size: Long? = 4242L,
    ): Boolean = BackupManifestValidator.isProvenManifest(
        content.lines(),
        name,
        size,
    )

    @Test
    fun emptyManifestNeverProves() {
        assertFalse(proven(""))
        assertFalse(proven("\n\n"))
    }

    @Test
    fun arbitraryManifestNamedContentWithoutCandidateNeverProves() {
        assertFalse(
            proven(
                """
                {"backup":"phone","entries":3}
                other.txt
                IMG_2020.jpg
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun validEntryWithExactSizeProves() {
        assertTrue(
            proven(
                "IMG_2023.jpg\t4242\nIMG_2022.jpg\t100\nnotes.txt\t10",
            ),
        )
    }

    @Test
    fun indexLikeNameOnlyListingNeverProves() {
        // Phase 9 (§28): an arbitrary index-like file merely listing
        // filenames — however many lines — never establishes backup
        // provenance without the candidate's exact size on an entry.
        assertFalse(
            proven(
                "IMG_2023.jpg\nIMG_2022.jpg\nIMG_2021.jpg",
                size = null,
            ),
        )
        assertFalse(
            proven(
                "IMG_2023.jpg\nIMG_2022.jpg\nIMG_2021.jpg",
                size = 4242L,
            ),
        )
    }

    @Test
    fun sizeContradictingEntryNeverProves() {
        assertFalse(
            proven(
                "IMG_2023.jpg\t9999\nIMG_2022.jpg\t4242",
            ),
        )
    }

    @Test
    fun unrelatedManifestAboutOtherFilesNeverProves() {
        assertFalse(
            proven(
                "IMG_9999.jpg\t4242\nIMG_8888.jpg\t4242\nIMG_7777.jpg\t4242",
            ),
        )
    }

    @Test
    fun proseMentioningFilenameNeverProves() {
        // A hostile/ordinary text file merely mentioning the name in
        // prose is not an index entry.
        assertFalse(
            proven(
                "this folder contains IMG_2023.jpg from the phone backup",
                size = null,
            ),
        )
    }

    @Test
    fun substringLookalikeNamesDoNotCount() {
        assertFalse(
            proven(
                "MYIMG_2023.jpg\t4242\nIMG_2023.jpg.bak\t4242",
            ),
        )
    }

    @Test
    fun binaryManifestIsMalformed() {
        val binary = "IMG_2023.jpg\t4242\u0000garbage"
        assertFalse(proven(binary))
    }

    @Test
    fun quotedJsonStyleEntryWithSizeProves() {
        assertTrue(
            proven(
                """
                {"name":"IMG_2023.jpg","size":4242}
                """.trimIndent(),
            ),
        )
    }
}
