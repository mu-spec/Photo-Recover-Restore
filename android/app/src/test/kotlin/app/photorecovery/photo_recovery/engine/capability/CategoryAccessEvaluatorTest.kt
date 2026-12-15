package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAvailability
import app.photorecovery.photo_recovery.engine.sources.AccessRequirement
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3A per-category access preparation: independent category states,
 * honest unimplemented-engine reporting, SAF/removable plane states, and
 * the evaluator's implemented-source gate. No permission is requested for
 * categories without engines.
 */
class CategoryAccessEvaluatorTest {

    private fun byCategory(
        evaluation: CategoryAccessEvaluation,
    ): Map<FileCategory, app.photorecovery.photo_recovery.engine.model.CategoryAccess> =
        evaluation.categoryAccess.associateBy { it.category }

    @Test
    fun fullPhotoAccessLeavesOtherCategoriesIndependent() {
        val evaluation = CategoryAccessEvaluator.evaluate(
            photoAccess = PhotoAccessState.FULL_ACCESS,
            safGranted = false,
            removableVolumeMounted = false,
        )
        val categories = byCategory(evaluation)
        assertEquals(6, categories.size)

        val photo = categories.getValue(FileCategory.PHOTO)
        assertEquals(CapabilityStatus.AVAILABLE, photo.status)
        assertTrue(photo.engineImplemented)

        val video = categories.getValue(FileCategory.VIDEO)
        assertEquals(CapabilityStatus.UNSUPPORTED, video.status)
        assertEquals("video_engine_not_implemented", video.reasonCode)
        assertFalse(video.engineImplemented)

        val audio = categories.getValue(FileCategory.AUDIO)
        assertEquals(CapabilityStatus.UNSUPPORTED, audio.status)
        assertFalse(audio.engineImplemented)
    }

    @Test
    fun selectedPhotoAccessIsLimitedNotDenied() {
        val evaluation = CategoryAccessEvaluator.evaluate(
            photoAccess = PhotoAccessState.SELECTED_ACCESS,
            safGranted = false,
            removableVolumeMounted = false,
        )
        val photo = byCategory(evaluation).getValue(FileCategory.PHOTO)
        assertEquals(CapabilityStatus.LIMITED, photo.status)
        assertEquals("selected_photos_access", photo.reasonCode)
        assertTrue(photo.engineImplemented)
    }

    @Test
    fun documentPlaneFollowsSafGrantsAndEngineIsImplemented() {
        val withoutSaf = CategoryAccessEvaluator.evaluate(
            photoAccess = PhotoAccessState.FULL_ACCESS,
            safGranted = false,
            removableVolumeMounted = false,
        )
        val docDenied = byCategory(withoutSaf).getValue(FileCategory.DOCUMENT)
        assertEquals(CapabilityStatus.DENIED, docDenied.status)
        assertEquals("no_document_access", docDenied.reasonCode)
        assertTrue(docDenied.engineImplemented)
        assertEquals(
            CapabilityStatus.DENIED,
            withoutSaf.safAccess.status,
        )

        val withSaf = CategoryAccessEvaluator.evaluate(
            photoAccess = PhotoAccessState.FULL_ACCESS,
            safGranted = true,
            removableVolumeMounted = true,
        )
        val docLimited = byCategory(withSaf).getValue(FileCategory.DOCUMENT)
        assertEquals(CapabilityStatus.LIMITED, docLimited.status)
        assertEquals("saf_folder_access", docLimited.reasonCode)
        assertTrue(docLimited.engineImplemented)
        assertEquals(CapabilityStatus.AVAILABLE, withSaf.safAccess.status)
        assertEquals(
            CapabilityStatus.LIMITED,
            withSaf.removableAccess.status,
        )
    }

    @Test
    fun unmountedRemovableReportsUnmountedPlane() {
        val evaluation = CategoryAccessEvaluator.evaluate(
            photoAccess = PhotoAccessState.DENIED,
            safGranted = false,
            removableVolumeMounted = false,
        )
        assertEquals(
            CapabilityStatus.UNMOUNTED,
            evaluation.removableAccess.status,
        )
        assertEquals(
            CapabilityStatus.DENIED,
            byCategory(evaluation).getValue(FileCategory.PHOTO).status,
        )
    }

    // -- source evaluator gates ---------------------------------------------------

    private val planes = PlaneAvailability(
        mediaStore = true,
        legacyFileSystem = false,
        saf = true,
        allFilesAccess = false,
        usbHostMassStorage = false,
    )

    @Test
    fun unimplementedSourceEvaluatesUnsupportedRegardlessOfGrants() {
        val descriptor = SourceDescriptor(
            sourceId = "mediastore_trash_video",
            plane = AccessPlane.MEDIA_STORE,
            minSdk = 30,
            accessRequirement = AccessRequirement.FULL_MEDIA_ACCESS,
            category = FileCategory.VIDEO,
            implemented = false,
        )
        val (status, reason) = SourceCapabilityEvaluator.evaluate(
            descriptor = descriptor,
            sdkInt = 34,
            photoAccess = PhotoAccessState.FULL_ACCESS,
            planes = planes,
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, status)
        assertEquals("source_not_implemented", reason)
    }

    @Test
    fun implementedPhotoSourceStillEvaluatesByPhotoAccess() {
        val descriptor = SourceDescriptor(
            sourceId = "mediastore_trash",
            plane = AccessPlane.MEDIA_STORE,
            minSdk = 30,
            accessRequirement = AccessRequirement.FULL_PHOTO_ACCESS,
            category = FileCategory.PHOTO,
            implemented = true,
        )
        val (status, _) = SourceCapabilityEvaluator.evaluate(
            descriptor = descriptor,
            sdkInt = 34,
            photoAccess = PhotoAccessState.FULL_ACCESS,
            planes = planes,
        )
        assertEquals(CapabilityStatus.AVAILABLE, status)
    }
}
