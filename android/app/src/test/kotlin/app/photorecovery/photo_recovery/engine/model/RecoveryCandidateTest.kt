package app.photorecovery.photo_recovery.engine.model

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Structural invariants of [RecoveryCandidate]: a malformed candidate must
 * be unconstructable (blank ids, half dimensions, missing locators,
 * malformed hashes are all rejected at construction).
 */
class RecoveryCandidateTest {

    @Test
    fun validCandidateConstructsAndExposesLongestEdge() {
        val candidate = TestFixtures.candidate(widthPx = 3000, heightPx = 4000)
        assertEquals(4000, candidate.longestEdgePx)
        assertEquals(null, TestFixtures.candidate(widthPx = null, heightPx = null).longestEdgePx)
    }

    @Test
    fun blankIdentityFieldsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(candidateId = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sessionId = "  ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sourceId = "")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(volumeId = "")
        }
    }

    @Test
    fun negativeDiscoveryTimeRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(discoveredAtEpochMs = -1L)
        }
    }

    @Test
    fun dimensionsMustComeAsPositivePair() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(widthPx = 100, heightPx = null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(widthPx = null, heightPx = 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(widthPx = 0, heightPx = 100)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(widthPx = 100, heightPx = -5)
        }
    }

    @Test
    fun negativeSizeRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sizeBytes = -1L)
        }
    }

    @Test
    fun uriLocatorsRequireLocatorUri() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.MEDIA_STORE_URI,
                locatorUri = null,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.FILE_PATH,
                locatorUri = "   ",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.SAF_URI,
                locatorUri = null,
            )
        }
    }

    @Test
    fun embeddedLocatorRequiresHostAndContainerBounds() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = null,
                containerOffset = 0L,
                containerLength = 10L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = "content://media/external/images/media/9",
                containerOffset = null,
                containerLength = 10L,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = "content://media/external/images/media/9",
                containerOffset = 0L,
                containerLength = 0L,
            )
        }
        // Fully-specified embedded candidate constructs fine.
        TestFixtures.candidate(
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "content://media/external/images/media/9",
            containerOffset = 128L,
            containerLength = 4096L,
        )
    }

    @Test
    fun exifThumbnailRequiresHostLocator() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(
                locatorKind = LocatorKind.EXIF_THUMBNAIL_OF_HOST,
                locatorUri = null,
                hostLocatorUri = null,
            )
        }
    }

    @Test
    fun sha256MustBeLowercaseHex64() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sha256 = "xyz")
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sha256 = "A".repeat(64))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(sha256 = "a".repeat(63))
        }
        TestFixtures.candidate(sha256 = "0123456789abcdef".repeat(4))
    }

    @Test
    fun deletionEvidenceAndClassAreIndependentFields() {
        // The model must allow representing genuinely deleted media whose
        // identical copy still exists in the active gallery: evidence stays
        // E1 while the relationship records the surviving copy separately.
        val candidate = TestFixtures.candidate(
            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
            recoveryClass = RecoveryClass.VERIFIED_DELETED,
            existingMediaRelationship =
                ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS,
            restorationEligibility = RestorationEligibility.ELIGIBLE_REDUNDANT,
        )
        assertEquals(EvidenceTier.E1_MEDIA_STORE_TRASHED, candidate.evidenceTier)
        assertEquals(
            ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS,
            candidate.existingMediaRelationship,
        )
    }

    // -- Phase 3A multi-file fields ------------------------------------------------

    @Test
    fun multiFileFieldsDefaultToPhotoUnknownHonestly() {
        val candidate = TestFixtures.candidate()
        assertEquals(FileCategory.PHOTO, candidate.category)
        assertEquals(FileFormat.UNKNOWN, candidate.fileFormat)
        assertEquals(null, candidate.mimeType)
        assertEquals(null, candidate.durationMs)
        assertEquals(null, candidate.pageCount)
        assertEquals(
            HashVerificationState.UNVERIFIED,
            candidate.hashVerificationState,
        )
        assertEquals(false, candidate.previewAvailable)
    }

    @Test
    fun formatMustBelongToDeclaredCategory() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(fileFormat = FileFormat.MP4)
        }
        // Matching category/format pairs are accepted.
        TestFixtures.candidate(
            category = FileCategory.VIDEO,
            fileFormat = FileFormat.MP4,
            mimeType = "video/mp4",
            durationMs = 1_000L,
        )
        TestFixtures.candidate(
            category = FileCategory.DOCUMENT,
            fileFormat = FileFormat.PDF,
            pageCount = 3,
        )
    }

    @Test
    fun measuredFactsMustBePhysicallyMeaningful() {
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(durationMs = -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(pageCount = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            TestFixtures.candidate(mimeType = " ")
        }
    }
}
