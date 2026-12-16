package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.VolumeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreTrashLogicTest {

    // -- expiry normalisation ----------------------------------------------------

    @Test
    fun dateExpiresSecondsConvertToMillis() {
        // MediaStore DATE_EXPIRES is seconds since epoch (official docs).
        assertEquals(1_800_000_000_000L, MediaStoreTrashLogic.toEpochMs(1_800_000_000L))
    }

    @Test
    fun millisecondScaleValuesPassThroughUnchanged() {
        assertEquals(
            1_800_000_000_000L,
            MediaStoreTrashLogic.toEpochMs(1_800_000_000_000L),
        )
    }

    @Test
    fun nonPositiveDatesAreUnknown() {
        assertNull(MediaStoreTrashLogic.toEpochMs(0L))
        assertNull(MediaStoreTrashLogic.toEpochMs(-5L))
    }

    @Test
    fun expiryBoundaryIsInclusive() {
        assertTrue(MediaStoreTrashLogic.isExpired(1_000L, 1_000L))
        assertTrue(MediaStoreTrashLogic.isExpired(999L, 1_000L))
        assertFalse(MediaStoreTrashLogic.isExpired(1_001L, 1_000L))
        assertFalse(MediaStoreTrashLogic.isExpired(null, 1_000L))
    }

    // -- publication gate ----------------------------------------------------------

    @Test
    fun activePhotoIsRejectedEvenWhenContentIsValid() {
        // Independent IS_TRASHED verification: a provider returning an
        // ordinary active photo must never yield deletion evidence.
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_NOT_TRASHED,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 0,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = TestFixtures.VALID_SHA256,
            ),
        )
    }

    @Test
    fun expiredTrashIsRejectedBeforeContentChecks() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_EXPIRED,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = 500L,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = TestFixtures.VALID_SHA256,
            ),
        )
    }

    @Test
    fun invalidContentIsRejected() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_INVALID_CONTENT,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = false,
                sha256 = TestFixtures.VALID_SHA256,
            ),
        )
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_INVALID_CONTENT,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = null,
            ),
        )
    }

    @Test
    fun identicalContentIsStillPublishedDistinctItemsAreKept() {
        // FR-21 (Phase 3A correction): identical bytes never reject a
        // distinct trashed item. The gate has no duplicate input at all;
        // presentation grouping happens downstream by content hash.
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.PUBLISH,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = TestFixtures.VALID_SHA256,
            ),
        )
    }

    @Test
    fun identicalContentGroupIdIsDeterministicContentKey() {
        assertEquals(
            "sha256:" + TestFixtures.VALID_SHA256,
            MediaStoreTrashLogic.identicalContentGroupId(TestFixtures.VALID_SHA256),
        )
    }

    @Test
    fun fullyVerifiedRowPublishes() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.PUBLISH,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = 5_000L,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = TestFixtures.VALID_SHA256,
            ),
        )
    }

    // -- T-34 deferred hashing -------------------------------------------------
    // A large file whose SHA-256 is honestly deferred may publish only
    // with independent IS_TRASHED evidence plus genuine content
    // validity. Deferral never bypasses trash/expiry/content gates,
    // and a missing hash without deferral stays rejected.

    @Test
    fun deferredHashPublishesWithTrashEvidenceAndValidContent() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.PUBLISH,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = null,
                hashDeferred = true,
            ),
        )
    }

    @Test
    fun deferredHashWithoutTrashEvidenceIsRejected() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_NOT_TRASHED,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 0,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = null,
                hashDeferred = true,
            ),
        )
    }

    @Test
    fun deferredHashDoesNotBypassExpiryOrInvalidContent() {
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_EXPIRED,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = 500L,
                nowEpochMs = 1_000L,
                contentValid = true,
                sha256 = null,
                hashDeferred = true,
            ),
        )
        assertEquals(
            MediaStoreTrashLogic.PublicationDecision.REJECT_INVALID_CONTENT,
            MediaStoreTrashLogic.decidePublication(
                isTrashedValue = 1,
                expiryEpochMs = null,
                nowEpochMs = 1_000L,
                contentValid = false,
                sha256 = null,
                hashDeferred = true,
            ),
        )
    }

    // -- domain classification (presentation only) ----------------------------------

    @Test
    fun domainClassificationMatrix() {
        fun classify(path: String?, removable: Boolean = false) =
            MediaStoreTrashLogic.classifyDomain(path, removable)

        assertEquals(SourceDomain.SCREENSHOTS, classify("Pictures/Screenshots/"))
        assertEquals(SourceDomain.CACHE_THUMBNAILS, classify("DCIM/.thumbnails/"))
        assertEquals(SourceDomain.DOWNLOADS_SAVED, classify("Download/"))
        assertEquals(
            SourceDomain.MESSAGING_SHARED,
            classify("Pictures/WhatsApp Images/"),
        )
        assertEquals(SourceDomain.GALLERY_CAMERA, classify("DCIM/Camera/"))
        assertEquals(SourceDomain.GALLERY_CAMERA, classify("Pictures/"))
        assertEquals(SourceDomain.SD_CARD_OTHER_STORAGE, classify("Other/", true))
        assertEquals(SourceDomain.UNKNOWN_SOURCE, classify("Other/"))
        assertEquals(SourceDomain.UNKNOWN_SOURCE, classify(null))
    }

    @Test
    fun screenshotWinsOverGenericPicturesPath() {
        assertEquals(
            SourceDomain.SCREENSHOTS,
            MediaStoreTrashLogic.classifyDomain("Pictures/Screenshots/", false),
        )
    }

    // -- quality + identity -----------------------------------------------------------

    @Test
    fun qualityClassUsesMeasuredLongestEdge() {
        assertEquals(QualityClass.FULL_SIZE, MediaStoreTrashLogic.qualityClass(4000, 3000))
        assertEquals(QualityClass.FULL_SIZE, MediaStoreTrashLogic.qualityClass(640, 480))
        assertEquals(
            QualityClass.THUMBNAIL_SIZE,
            MediaStoreTrashLogic.qualityClass(639, 480),
        )
        assertEquals(
            QualityClass.THUMBNAIL_SIZE,
            MediaStoreTrashLogic.qualityClass(160, 120),
        )
    }

    @Test
    fun candidateIdIncludesCollectionVolumeAndMediaId() {
        assertEquals(
            "e1:images:primary:42",
            MediaStoreTrashLogic.candidateId("images", "primary", 42L),
        )
        assertEquals(
            MediaStoreTrashLogic.candidateId("images", "AB12-CD34", 7L),
            MediaStoreTrashLogic.candidateId("images", "AB12-CD34", 7L),
        )
    }

    // -- queryable volumes ---------------------------------------------------------------

    private fun volume(
        id: String,
        name: String?,
        indexed: Boolean = true,
        state: VolumeState = VolumeState.MOUNTED,
    ) = StorageVolumeInfo(
        volumeId = id,
        mediaStoreVolumeName = name,
        label = id,
        isPrimary = id == "primary",
        isRemovable = id != "primary",
        isEmulated = id == "primary",
        state = state,
        mediaStoreIndexed = indexed,
        fileSystemReadable = false,
        safGranted = false,
    )

    @Test
    fun onlyMountedIndexedNamedVolumesAreQueryable() {
        val result = MediaStoreTrashLogic.queryableVolumes(
            listOf(
                volume("primary", "external_primary"),
                volume("sd", "AB12-CD34", state = VolumeState.MOUNTED_READ_ONLY),
                volume("unmounted", "FFFF-0000", state = VolumeState.UNMOUNTED),
                volume("notindexed", "AAAA-BBBB", indexed = false),
                volume("noname", null),
            ),
        )
        assertEquals(listOf("primary", "sd"), result.map { it.volumeId })
        // Silence unused-import warnings if enums move in future refactors.
        assertEquals(PhotoAccessState.FULL_ACCESS, PhotoAccessState.FULL_ACCESS)
    }
}
