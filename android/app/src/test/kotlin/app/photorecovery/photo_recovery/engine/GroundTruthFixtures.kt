package app.photorecovery.photo_recovery.engine

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Test-source-only ground-truth metadata. Never package into the app. */
data class GroundTruthFixture(
    val fixtureId: String,
    val category: String,
    val actualFormat: String,
    val originalFilename: String,
    val byteLength: Long,
    val sha256: String,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val durationMs: Long? = null,
    val intendedLocationId: String,
    val truthState: String,
    val expectedRecoveryClass: String,
    val expectedRestorationEligibility: String,
    val expectedIndependentCandidateCount: Int,
    val generatorVersion: String,
    val generatorSeed: String,
) {
    init {
        require(fixtureId.isNotBlank())
        require(category.isNotBlank() && actualFormat.isNotBlank())
        require(originalFilename.isNotBlank())
        require(byteLength >= 0L)
        require(sha256.matches(Regex("[0-9a-fA-F]{64}")))
        require((widthPx == null) == (heightPx == null))
        require(widthPx == null || widthPx > 0)
        require(heightPx == null || heightPx > 0)
        require(durationMs == null || durationMs >= 0L)
        require(expectedIndependentCandidateCount >= 0)
        require(generatorVersion.isNotBlank() && generatorSeed.isNotBlank())
    }
}

/** Test-only streamed hash utility; reads the complete supplied bytes. */
object GroundTruthFixtures {
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        input.use { stream ->
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Resolve [relativePath] and refuse traversal outside a disposable root. */
    fun confinedScratchFile(scratchRoot: File, relativePath: String): File {
        require(relativePath.isNotBlank())
        val root = scratchRoot.canonicalFile
        val target = File(root, relativePath).canonicalFile
        val prefix = root.path + File.separator
        require(target.path.startsWith(prefix)) {
            "fixture path escapes its disposable scratch root"
        }
        return target
    }

    /** A test-owned scratch root must be explicitly marked disposable. */
    fun requireDisposableScratchRoot(root: File, markerName: String = ".recovery-fixture-scratch") {
        require(root.isDirectory) { "scratch root must already exist" }
        require(File(root, markerName).isFile) {
            "refusing writes: disposable scratch marker is missing"
        }
    }
}
