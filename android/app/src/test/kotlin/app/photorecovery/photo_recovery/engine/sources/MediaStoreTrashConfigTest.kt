package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Collection configurations. Phase 4A implements all three engines
 * (Images/Video/Audio), each paired with its own category validator and
 * permission plane; the configs must report implemented so the
 * coordinator may execute them.
 */
class MediaStoreTrashConfigTest {

    @Test
    fun imagesConfigIsTheImplementedPhotoEngine() {
        val config = MediaStoreTrashConfigs.IMAGES
        assertEquals("mediastore_trash", config.sourceId)
        assertEquals("images", config.collectionKey)
        assertEquals(FileCategory.PHOTO, config.category)
        assertEquals(
            AccessRequirement.FULL_PHOTO_ACCESS,
            config.accessRequirement,
        )
        assertEquals(30, config.minSdk)
        assertTrue(config.implemented)
    }

    @Test
    fun videoAndAudioConfigsAreImplementedEngines() {
        val video = MediaStoreTrashConfigs.VIDEO
        assertEquals("video", video.collectionKey)
        assertEquals(FileCategory.VIDEO, video.category)
        assertEquals(
            AccessRequirement.FULL_MEDIA_ACCESS,
            video.accessRequirement,
        )
        assertTrue(video.implemented)

        val audio = MediaStoreTrashConfigs.AUDIO
        assertEquals("audio", audio.collectionKey)
        assertEquals(FileCategory.AUDIO, audio.category)
        assertEquals(
            AccessRequirement.FULL_MEDIA_ACCESS,
            audio.accessRequirement,
        )
        assertTrue(audio.implemented)

        assertEquals(
            listOf("images", "video", "audio"),
            MediaStoreTrashConfigs.all.map { it.collectionKey },
        )
    }

    @Test
    fun sourceIdsAreDistinctPerCollection() {
        val ids = MediaStoreTrashConfigs.all.map { it.sourceId }
        assertEquals(ids.size, ids.toSet().size)
    }
}
