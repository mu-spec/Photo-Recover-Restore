package app.photorecovery.photo_recovery.engine.restore

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyStagingPublishTest {

    private fun tempRoot(prefix: String): File =
        File.createTempFile(prefix, "-dir").apply { delete(); mkdir() }

    @Test
    fun api24And25UnsupportedHardLinkFailsClosedAndPreservesSource() {
        val root = tempRoot("legacy-pub24")
        try {
            val dir = File(root, "authorized-recovery").apply { mkdirs() }
            val staging = File(File(dir, ".staging"), "txn.tmp").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(4, 5, 6))
            }
            val unrelated = File(dir, "photo.jpg").apply { writeBytes(byteArrayOf(8, 9)) }
            val before = unrelated.readBytes()
            var calls = 0

            // Model API 24/25 on a public-storage filesystem without
            // hard-link support. Production has no placeholder/move fallback.
            val result = LegacyStagingPublish.publish(
                staging,
                dir,
                "photo.jpg",
                LegacyStagingPublish.HardLinker { _, _ ->
                    calls++
                    LegacyStagingPublish.LinkResult.UNSUPPORTED_OR_FAILED
                },
            )

            assertNull(result)
            assertEquals(1, calls)
            assertTrue(staging.isFile)
            assertArrayEquals(before, unrelated.readBytes())
            assertTrue(!File(dir, "photo (1).jpg").exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun collisionUsesAtomicNoReplaceClaimAndNeverChangesExistingBytes() {
        val root = tempRoot("legacy-collision")
        try {
            val dir = File(root, "recovery").apply { mkdirs() }
            val staging = File(File(dir, ".staging"), "txn.tmp").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            val first = File(dir, "photo.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
            val original = first.readBytes()
            val attempts = mutableListOf<String>()
            val linker = LegacyStagingPublish.HardLinker { source, target ->
                attempts += File(target).name
                if (File(target).exists()) {
                    LegacyStagingPublish.LinkResult.NAME_TAKEN
                } else {
                    File(source).copyTo(File(target), overwrite = false)
                    LegacyStagingPublish.LinkResult.LINKED
                }
            }

            val published = LegacyStagingPublish.publish(
                staging, dir, "photo.jpg", linker,
            )

            assertEquals(File(dir, "photo (1).jpg").absolutePath, published)
            assertEquals(listOf("photo.jpg", "photo (1).jpg"), attempts)
            assertArrayEquals(original, first.readBytes())
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(published!!).readBytes())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun exhaustedCollisionsNeverOverwriteOrDeleteStagingSource() {
        val root = tempRoot("legacy-exhaust")
        try {
            val dir = File(root, "recovery").apply { mkdirs() }
            val staging = File(File(dir, ".staging"), "txn.tmp").apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(7))
            }
            val result = LegacyStagingPublish.publish(
                staging,
                dir,
                "photo.jpg",
                LegacyStagingPublish.HardLinker { _, _ ->
                    LegacyStagingPublish.LinkResult.NAME_TAKEN
                },
            )
            assertNull(result)
            assertTrue(staging.isFile)
        } finally {
            root.deleteRecursively()
        }
    }
}
