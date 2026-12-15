package app.photorecovery.photo_recovery.engine.sources

import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Backup provenance is fail-closed until a recognized format-specific
 * parser exists (prepared, not executed under workflow v1.4).
 */
class BackupManifestValidatorTest {

    @Test
    fun arbitraryNameSizeOrJsonListingNeverProvesSupportedBackupProvenance() {
        val listings = listOf(
            "IMG_2023.jpg\\t4242",
            "IMG_2023.jpg\\nIMG_2022.jpg\\nIMG_2021.jpg",
            "{\\\"name\\\":\\\"IMG_2023.jpg\\\",\\\"size\\\":4242}",
            "this backup folder lists IMG_2023.jpg with size 4242",
        )
        for (listing in listings) {
            assertFalse(
                BackupManifestValidator.isProvenManifest(
                    listing.lines(), "IMG_2023.jpg", 4242L,
                ),
            )
        }
    }

    @Test
    fun absentCandidateOrSizeAlsoNeverProves() {
        assertFalse(BackupManifestValidator.isProvenManifest(emptyList(), "IMG.jpg", 1L))
        assertFalse(
            BackupManifestValidator.isProvenManifest(
                listOf("IMG.jpg\\t1"), "IMG.jpg", null,
            ),
        )
    }
}
