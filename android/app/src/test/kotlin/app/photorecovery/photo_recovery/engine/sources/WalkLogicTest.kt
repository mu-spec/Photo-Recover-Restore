package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3 pure decision rules: domain precedence (architecture §5),
 * location provenance, relevance filtering (FR-11) and the publication
 * gate. None of these may ever upgrade hidden/unknown provenance into
 * deletion evidence — the worst publishable outcome is E3/E4.
 */
class WalkLogicTest {

    // -- domain precedence -----------------------------------------------------

    private fun domain(path: String?, removable: Boolean = false) =
        WalkDomainClassifier.classify(path?.lowercase(), removable)

    @Test
    fun domainMatrixMatchesFrozenPrecedence() {
        assertEquals(SourceDomain.SCREENSHOTS, domain("Pictures/Screenshots/"))
        assertEquals(SourceDomain.CACHE_THUMBNAILS, domain("DCIM/.thumbnails/"))
        assertEquals(SourceDomain.DOWNLOADS_SAVED, domain("Download/"))
        assertEquals(
            SourceDomain.MESSAGING_SHARED,
            domain("Pictures/WhatsApp Images/"),
        )
        assertEquals(SourceDomain.GALLERY_CAMERA, domain("DCIM/Camera/"))
        assertEquals(SourceDomain.GALLERY_CAMERA, domain("Pictures/"))
        assertEquals(SourceDomain.SD_CARD_OTHER_STORAGE, domain("Other/", removable = true))
        assertEquals(SourceDomain.UNKNOWN_SOURCE, domain("Other/"))
        assertEquals(SourceDomain.UNKNOWN_SOURCE, domain(null))
    }

    @Test
    fun cacheWinsOverScreenshotByProseRule() {
        // A cached screenshot thumbnail is domain 5: "only a thumbnail"
        // is the more important truth than "this was a screenshot".
        assertEquals(
            SourceDomain.CACHE_THUMBNAILS,
            domain("Pictures/Screenshots/.thumbnails/"),
        )
        assertEquals(
            SourceDomain.CACHE_THUMBNAILS,
            domain("Android/media/com.example/cache/"),
        )
    }

    @Test
    fun screenshotWinsOverGenericPicturesPath() {
        assertEquals(
            SourceDomain.SCREENSHOTS,
            domain("pictures/screenshots/2024/"),
        )
    }

    // -- location provenance ----------------------------------------------------

    @Test
    fun locationKinds() {
        assertEquals(
            WalkLocationKind.THUMBNAIL_DIR,
            WalkLocationClassifier.kindOf(listOf("dcim", ".thumbnails"), false, false),
        )
        assertEquals(
            WalkLocationKind.CACHE_DIR,
            WalkLocationClassifier.kindOf(listOf("android", "media", "cache"), false, false),
        )
        assertEquals(
            WalkLocationKind.HIDDEN_TEMP,
            WalkLocationClassifier.kindOf(listOf("dcim", ".nomedia-dir"), false, false),
        )
        assertEquals(
            WalkLocationKind.HIDDEN_TEMP,
            WalkLocationClassifier.kindOf(listOf("dcim"), true, false),
        )
        assertEquals(
            WalkLocationKind.HIDDEN_TEMP,
            WalkLocationClassifier.kindOf(listOf("temp"), false, true),
        )
        assertEquals(
            WalkLocationKind.STANDARD,
            WalkLocationClassifier.kindOf(listOf("dcim", "camera"), false, false),
        )
        // Extensionless alone, in an ordinary directory, is not provenance.
        assertEquals(
            WalkLocationKind.STANDARD,
            WalkLocationClassifier.kindOf(listOf("dcim"), false, true),
        )
    }

    // -- relevance ---------------------------------------------------------------

    @Test
    fun relevanceNeverFiltersLargeImages() {
        assertFalse(
            WalkRelevanceLogic.isIrrelevant(
                "app_icon.png", listOf("dcim"), 4000, applySizeRule = true,
            ),
        )
        assertFalse(
            WalkRelevanceLogic.isIrrelevant(
                "sticker_480.png", listOf("dcim"), 480, applySizeRule = true,
            ),
        )
    }

    @Test
    fun relevanceFiltersTinyAssets() {
        assertTrue(
            WalkRelevanceLogic.isIrrelevant(
                "app_icon.png", listOf("dcim"), 128, applySizeRule = true,
            ),
        )
        assertTrue(
            WalkRelevanceLogic.isIrrelevant(
                "photo.jpg", listOf("dcim", "stickers"), 200, applySizeRule = true,
            ),
        )
        // Strong token filters below 480px too.
        assertTrue(
            WalkRelevanceLogic.isIrrelevant(
                "logo_300.png", listOf("pictures"), 300, applySizeRule = true,
            ),
        )
        // Weak-only token above 256px does not filter.
        assertFalse(
            WalkRelevanceLogic.isIrrelevant(
                "avatar_300.jpg", listOf("pictures"), 300, applySizeRule = true,
            ),
        )
        // Small genuine photo without asset signals is kept.
        assertFalse(
            WalkRelevanceLogic.isIrrelevant(
                "img_0200.jpg", listOf("dcim"), 200, applySizeRule = true,
            ),
        )
    }

    @Test
    fun thumbnailSourceRelevanceIsSignalOnly() {
        assertTrue(
            WalkRelevanceLogic.isIrrelevant(
                "icon_96.png", listOf(".thumbnails"), 96, applySizeRule = false,
            ),
        )
        assertFalse(
            WalkRelevanceLogic.isIrrelevant(
                "1700000000000", listOf(".thumbnails"), 160, applySizeRule = false,
            ),
        )
    }

    // -- publication gate ---------------------------------------------------------

    private fun decide(
        sourceKind: WalkSourceKind = WalkSourceKind.HIDDEN_SURVIVORS,
        locationKind: WalkLocationKind = WalkLocationKind.HIDDEN_TEMP,
        hasUsableExtension: Boolean = true,
        isActivePath: Boolean = false,
        hashMatchesActive: Boolean = false,
        thumbnailTiedToActive: Boolean = false,
        irrelevant: Boolean = false,
        activeIndexCoversVolume: Boolean = false,
    ) = WalkPublicationLogic.decide(
        sourceKind = sourceKind,
        locationKind = locationKind,
        hasUsableExtension = hasUsableExtension,
        isActivePath = isActivePath,
        hashMatchesActive = hashMatchesActive,
        thumbnailTiedToActive = thumbnailTiedToActive,
        irrelevant = irrelevant,
        activeIndexCoversVolume = activeIndexCoversVolume,
    )

    @Test
    fun hiddenLocationIsNeverDeletionEvidence() {
        // Even a deeply hidden/temp file caps at E3 surviving copy.
        val decision = decide()
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.POSSIBLE_SURVIVING_COPY,
                EvidenceTier.E3_SURVIVING_COPY,
            ),
            decision,
        )
    }

    @Test
    fun activeFilesAreAlwaysExcluded() {
        assertEquals(WalkPublication.ExcludeActive, decide(isActivePath = true))
        assertEquals(WalkPublication.ExcludeActive, decide(hashMatchesActive = true))
        assertEquals(
            WalkPublication.ExcludeActive,
            decide(
                sourceKind = WalkSourceKind.THUMBNAIL_STORES,
                locationKind = WalkLocationKind.THUMBNAIL_DIR,
                isActivePath = true,
            ),
        )
    }

    @Test
    fun ordinaryFileNeedsIndexCoverage() {
        // Ordinary visible location + no proven index coverage: reject,
        // because publishing it could mislabel an existing gallery photo.
        assertEquals(
            WalkPublication.RejectOrdinary,
            decide(locationKind = WalkLocationKind.STANDARD),
        )
        // With coverage proven and the file absent from the index: E3.
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.POSSIBLE_SURVIVING_COPY,
                EvidenceTier.E3_SURVIVING_COPY,
            ),
            decide(
                locationKind = WalkLocationKind.STANDARD,
                activeIndexCoversVolume = true,
            ),
        )
        // Extensionless files are strongly non-ordinary even without coverage.
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.POSSIBLE_SURVIVING_COPY,
                EvidenceTier.E3_SURVIVING_COPY,
            ),
            decide(
                locationKind = WalkLocationKind.STANDARD,
                hasUsableExtension = false,
            ),
        )
    }

    @Test
    fun cacheProvenancePublishesAsE4() {
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.CACHED_OR_THUMBNAIL,
                EvidenceTier.E4_THUMBNAIL_QUALITY,
            ),
            decide(
                sourceKind = WalkSourceKind.CACHE_SURVIVORS,
                locationKind = WalkLocationKind.CACHE_DIR,
            ),
        )
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.CACHED_OR_THUMBNAIL,
                EvidenceTier.E4_THUMBNAIL_QUALITY,
            ),
            decide(
                sourceKind = WalkSourceKind.CACHE_SURVIVORS,
                locationKind = WalkLocationKind.THUMBNAIL_DIR,
            ),
        )
    }

    @Test
    fun thumbnailStoreGate() {
        assertEquals(
            WalkPublication.Publish(
                RecoveryClass.CACHED_OR_THUMBNAIL,
                EvidenceTier.E4_THUMBNAIL_QUALITY,
            ),
            decide(
                sourceKind = WalkSourceKind.THUMBNAIL_STORES,
                locationKind = WalkLocationKind.THUMBNAIL_DIR,
            ),
        )
        // Tied to a still-active original: excluded, never presented.
        assertEquals(
            WalkPublication.ExcludeActive,
            decide(
                sourceKind = WalkSourceKind.THUMBNAIL_STORES,
                locationKind = WalkLocationKind.THUMBNAIL_DIR,
                thumbnailTiedToActive = true,
            ),
        )
    }

    @Test
    fun irrelevantIsFilteredBeforeEvidence() {
        assertEquals(WalkPublication.FilteredIrrelevant, decide(irrelevant = true))
    }
}
