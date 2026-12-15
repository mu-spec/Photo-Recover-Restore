package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3A collection configurations: Images is the only operational
 * config; Video/Audio are prepared for Phase 4A and must report
 * unimplemented so they can never execute fake recovery.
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
    fun videoAndAudioConfigsArePreparedButUnimplemented() {
        val video = MediaStoreTrashConfigs.VIDEO
        assertEquals("video", video.collectionKey)
        assertEquals(FileCategory.VIDEO, video.category)
        assertFalse(video.implemented)

        val audio = MediaStoreTrashConfigs.AUDIO
        assertEquals("audio", audio.collectionKey)
        assertEquals(FileCategory.AUDIO, audio.category)
        assertFalse(audio.implemented)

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
