package app.photorecovery.photo_recovery.engine

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Prepared source test; NOT EXECUTED under workflow v1.4. */
class GroundTruthFixturesTest {
    @Test
    fun completeStreamHashAndScratchContainmentAreDeterministic() {
        val bytes = "synthetic-disposable-fixture".toByteArray()
        assertEquals(
            "1faf3102d2ea7f309e97f4690ff50c6032d68ab218efdad438d3b5b55d7fd667",
            GroundTruthFixtures.sha256(ByteArrayInputStream(bytes)),
        )
        val root = Files.createTempDirectory("ground-truth-").toFile()
        try {
            File(root, ".recovery-fixture-scratch").writeText("test-owned")
            GroundTruthFixtures.requireDisposableScratchRoot(root)
            assertTrue(
                GroundTruthFixtures.confinedScratchFile(root, "case-1/file.bin")
                    .path.startsWith(root.canonicalPath + File.separator),
            )
            val rejected = runCatching {
                GroundTruthFixtures.confinedScratchFile(root, "../outside.bin")
            }.isFailure
            assertTrue(rejected)
        } finally {
            root.deleteRecursively()
        }
    }
}
