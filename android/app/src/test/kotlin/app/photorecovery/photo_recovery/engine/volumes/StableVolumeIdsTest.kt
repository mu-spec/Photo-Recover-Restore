package app.photorecovery.photo_recovery.engine.volumes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [StableVolumeIds] precedence: MediaStore volume name → volume UUID →
 * primary → path-derived hash → labelled unknown. Identities must be stable
 * across calls for the same physical volume (candidates/volumes/sessions
 * correlate by these ids).
 */
class StableVolumeIdsTest {

    private fun resolve(
        isPrimary: Boolean = false,
        mediaStoreVolumeName: String? = null,
        volumeUuid: String? = null,
        directoryPath: String? = null,
        isRemovable: Boolean = false,
    ): String = StableVolumeIds.resolve(
        isPrimary = isPrimary,
        mediaStoreVolumeName = mediaStoreVolumeName,
        volumeUuid = volumeUuid,
        directoryPath = directoryPath,
        isRemovable = isRemovable,
    )

    @Test
    fun primaryMediaStoreNameMapsToPrimaryId() {
        assertEquals(
            StableVolumeIds.PRIMARY_VOLUME_ID,
            resolve(
                isPrimary = true,
                mediaStoreVolumeName = StableVolumeIds.EXTERNAL_PRIMARY_MEDIASTORE_NAME,
            ),
        )
        assertEquals("primary", StableVolumeIds.PRIMARY_VOLUME_ID)
    }

    @Test
    fun namedVolumesKeepTheirMediaStoreName() {
        assertEquals(
            "1A2B-3C4D",
            resolve(mediaStoreVolumeName = "1A2B-3C4D", isRemovable = true),
        )
    }

    @Test
    fun mediaStoreNameWinsOverUuid() {
        assertEquals(
            "1A2B-3C4D",
            resolve(
                mediaStoreVolumeName = "1A2B-3C4D",
                volumeUuid = "11111111-2222-3333-4444-555555555555",
            ),
        )
    }

    @Test
    fun uuidUsedWhenNoMediaStoreName() {
        assertEquals(
            "11111111-2222-3333-4444-555555555555",
            resolve(volumeUuid = "11111111-2222-3333-4444-555555555555"),
        )
    }

    @Test
    fun primaryFlagUsedWhenNothingElseKnown() {
        assertEquals("primary", resolve(isPrimary = true))
    }

    @Test
    fun pathDerivedIdIsStableAndShaped() {
        val first = resolve(directoryPath = "/storage/9C33-6DB3")
        val second = resolve(directoryPath = "/storage/9C33-6DB3")
        assertEquals(first, second)
        assertTrue(first.startsWith("path-"))
        assertEquals("path-".length + 12, first.length)
        // Different paths must not collide into the same derived id.
        val other = resolve(directoryPath = "/storage/ABCD-1234")
        assertTrue(first != other)
    }

    @Test
    fun unknownVolumesGetLabelledFallbacks() {
        assertEquals("unknown-removable", resolve(isRemovable = true))
        assertEquals("unknown-volume", resolve(isRemovable = false))
        // Blank strings are treated as absent.
        assertEquals(
            "unknown-volume",
            resolve(mediaStoreVolumeName = " ", volumeUuid = "", directoryPath = ""),
        )
    }
}
