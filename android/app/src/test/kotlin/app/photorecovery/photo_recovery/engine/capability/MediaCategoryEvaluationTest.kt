package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAvailability
import app.photorecovery.photo_recovery.engine.sources.AccessRequirement
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 4A category/source evaluation for the video and audio planes:
 * each category is gated by its OWN grant (a photo grant never implies
 * video/audio access and vice versa), selected video access degrades a
 * FULL_MEDIA_ACCESS source to LIMITED instead of hiding it. Phase 5A:
 * documents/archives are implemented (SAF/legacy-gated); OTHER has no
 * published format and stays honestly unimplemented.
 */
class MediaCategoryEvaluationTest {

    private fun planes() = PlaneAvailability(
        mediaStore = true,
        legacyFileSystem = false,
        saf = false,
        allFilesAccess = false,
        usbHostMassStorage = false,
    )

    private fun categoryAccess(
        photo: PhotoAccessState = PhotoAccessState.FULL_ACCESS,
        video: MediaAccessState = MediaAccessState.FULL_ACCESS,
        audio: MediaAccessState = MediaAccessState.FULL_ACCESS,
    ) = CategoryAccessEvaluator.evaluate(
        photoAccess = photo,
        safGranted = false,
        removableVolumeMounted = false,
        videoAccess = video,
        audioAccess = audio,
    ).categoryAccess.associateBy { it.category }

    @Test
    fun videoAndAudioFullAccessAreImplementedAndAvailable() {
        val access = categoryAccess()
        assertEquals(CapabilityStatus.AVAILABLE, access[FileCategory.VIDEO]?.status)
        assertTrue(access[FileCategory.VIDEO]?.engineImplemented == true)
        assertEquals(CapabilityStatus.AVAILABLE, access[FileCategory.AUDIO]?.status)
        assertTrue(access[FileCategory.AUDIO]?.engineImplemented == true)
    }

    @Test
    fun otherStaysUnimplementedDocumentsAndArchivesImplemented() {
        val access = categoryAccess()
        // Phase 5A: document/archive engines exist; without SAF or
        // legacy-full access they still report DENIED honestly.
        for (category in listOf(FileCategory.DOCUMENT, FileCategory.ARCHIVE)) {
            assertTrue(
                "$category must claim its implemented engine",
                access[category]?.engineImplemented == true,
            )
            assertEquals(
                CapabilityStatus.DENIED,
                access[category]?.status,
            )
        }
        // OTHER publishes no format in this build: never scannable.
        assertFalse(access[FileCategory.OTHER]?.engineImplemented == true)
        assertEquals(
            CapabilityStatus.DENIED,
            access[FileCategory.OTHER]?.status,
        )
    }

    @Test
    fun selectedVideoAccessIsLimitedNotFull() {
        val access = categoryAccess(video = MediaAccessState.SELECTED_ACCESS)
        assertEquals(CapabilityStatus.LIMITED, access[FileCategory.VIDEO]?.status)
        assertEquals(
            "selected_media_access",
            access[FileCategory.VIDEO]?.reasonCode,
        )
        assertTrue(access[FileCategory.VIDEO]?.engineImplemented == true)
    }

    @Test
    fun deniedVideoIsDeniedEvenWithFullPhotoAccess() {
        val access = categoryAccess(video = MediaAccessState.DENIED)
        assertEquals(CapabilityStatus.DENIED, access[FileCategory.VIDEO]?.status)
        assertEquals(
            "video_access_denied",
            access[FileCategory.VIDEO]?.reasonCode,
        )
    }

    @Test
    fun audioDenialIsIndependentOfVideoGrant() {
        val access = categoryAccess(audio = MediaAccessState.DENIED)
        assertEquals(CapabilityStatus.DENIED, access[FileCategory.AUDIO]?.status)
        assertEquals(
            "audio_access_denied",
            access[FileCategory.AUDIO]?.reasonCode,
        )
        assertEquals(CapabilityStatus.AVAILABLE, access[FileCategory.VIDEO]?.status)
    }

    @Test
    fun unsupportedAudioAccessIsUnsupportedNotDenied() {
        val access = categoryAccess(audio = MediaAccessState.UNSUPPORTED)
        assertEquals(
            CapabilityStatus.UNSUPPORTED,
            access[FileCategory.AUDIO]?.status,
        )
    }

    // -- source-level FULL_MEDIA_ACCESS verdicts --------------------------------

    private fun mediaDescriptor(category: FileCategory) = SourceDescriptor(
        sourceId = "trash-${category.name.lowercase()}",
        plane = AccessPlane.MEDIA_STORE,
        minSdk = 30,
        accessRequirement = AccessRequirement.FULL_MEDIA_ACCESS,
        category = category,
        implemented = true,
    )

    @Test
    fun videoSourceDeniedWithoutVideoGrantDespitePhotoAccess() {
        val (status, reason) = SourceCapabilityEvaluator.evaluate(
            descriptor = mediaDescriptor(FileCategory.VIDEO),
            sdkInt = 34,
            photoAccess = PhotoAccessState.FULL_ACCESS,
            planes = planes(),
            videoAccess = MediaAccessState.DENIED,
            audioAccess = MediaAccessState.FULL_ACCESS,
        )
        assertEquals(CapabilityStatus.DENIED, status)
        assertEquals("video_access_denied", reason)
    }

    @Test
    fun videoSourceLimitedUnderSelectedVideoAccess() {
        val (status, reason) = SourceCapabilityEvaluator.evaluate(
            descriptor = mediaDescriptor(FileCategory.VIDEO),
            sdkInt = 34,
            photoAccess = PhotoAccessState.DENIED,
            planes = planes(),
            videoAccess = MediaAccessState.SELECTED_ACCESS,
            audioAccess = MediaAccessState.DENIED,
        )
        assertEquals(CapabilityStatus.LIMITED, status)
        assertEquals("selected_media_access", reason)
    }

    @Test
    fun videoSourceAvailableWithVideoGrantDespitePhotoDenial() {
        val (status, reason) = SourceCapabilityEvaluator.evaluate(
            descriptor = mediaDescriptor(FileCategory.VIDEO),
            sdkInt = 34,
            photoAccess = PhotoAccessState.DENIED,
            planes = planes(),
            videoAccess = MediaAccessState.FULL_ACCESS,
            audioAccess = MediaAccessState.DENIED,
        )
        assertEquals(CapabilityStatus.AVAILABLE, status)
        assertEquals(null, reason)
    }

    @Test
    fun audioSourceGatedByAudioGrantOnly() {
        val denied = SourceCapabilityEvaluator.evaluate(
            descriptor = mediaDescriptor(FileCategory.AUDIO),
            sdkInt = 34,
            photoAccess = PhotoAccessState.FULL_ACCESS,
            planes = planes(),
            videoAccess = MediaAccessState.FULL_ACCESS,
            audioAccess = MediaAccessState.DENIED,
        )
        assertEquals(CapabilityStatus.DENIED, denied.first)
        assertEquals("audio_access_denied", denied.second)

        val granted = SourceCapabilityEvaluator.evaluate(
            descriptor = mediaDescriptor(FileCategory.AUDIO),
            sdkInt = 34,
            photoAccess = PhotoAccessState.DENIED,
            planes = planes(),
            videoAccess = MediaAccessState.DENIED,
            audioAccess = MediaAccessState.FULL_ACCESS,
        )
        assertEquals(CapabilityStatus.AVAILABLE, granted.first)
    }
}
