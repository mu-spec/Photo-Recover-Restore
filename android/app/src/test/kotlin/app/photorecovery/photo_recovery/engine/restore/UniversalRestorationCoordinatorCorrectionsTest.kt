package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 corrections (§2/§7) coordinator regression tests (prepared,
 * not executed under workflow v1.4): atomic in-flight reservation under
 * simultaneous requests, and cancellation preserving finalized
 * successes while cleaning in-flight owned outputs.
 */
class UniversalRestorationCoordinatorCorrectionsTest {

    private fun shaOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private class FakeWriter : RestoreDestinationWriter {
        val stored = linkedMapOf<String, ByteArray>()
        var createCalls = 0

        override fun freeBytesFor(category: FileCategory): Long? = null

        override suspend fun create(spec: DestinationSpec): DestinationHandle? {
            createCalls++
            val uri = "dest://$createCalls/${spec.displayName}"
            return object : DestinationHandle {
                override val uri: String = uri
                override fun openOutput(): OutputStream =
                    object : ByteArrayOutputStream() {
                        override fun close() {
                            stored[uri] = toByteArray()
                            super.close()
                        }
                    }

                override fun publish(): String? = uri
                override fun delete(): Boolean = stored.remove(uri) != null
            }
        }
    }

    private fun copyCandidate(
        id: String,
        bytes: ByteArray,
    ): RecoveryCandidate = TestFixtures.candidate(
        candidateId = id,
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = "/dcim/$id.jpg",
        evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        category = FileCategory.PHOTO,
        fileFormat = FileFormat.JPEG,
        mimeType = "image/jpeg",
        sha256 = shaOf(bytes),
        sizeBytes = bytes.size.toLong(),
        validationStatus = app.photorecovery.photo_recovery.engine.model
            .ValidationStatus.VALID,
    )

    private fun coordinator(
        store: CandidateStore,
        writer: FakeWriter,
        opener: ContentOpener,
        counters: RestoreOutcomeCounters,
    ): UniversalRestorationCoordinator {
        val trashService = MediaStoreTrashRestorationService(
            candidateStore = store,
            contentValidators = { null },
            restoreHasher = { null },
            trashedStateReader = TrashedStateReader { null },
            consentLauncher = TrashConsentLauncher { ConsentOutcome.Granted },
            counters = counters,
        )
        return UniversalRestorationCoordinator(
            candidateStore = store,
            trashService = trashService,
            sourceOpener = opener,
            destinationOpener = opener,
            destinationWriter = writer,
            contentValidators = { null },
            counters = counters,
        )
    }

    @Test
    fun simultaneousDuplicateRequestsCreateExactlyOneOutput() {
        val store = CandidateStore()
        val counters = RestoreOutcomeCounters()
        val writer = FakeWriter()
        val bytes = "concurrent-bytes".toByteArray()
        val candidate = copyCandidate("copy-1", bytes)
        store.add(candidate)
        val opener = ContentOpener { locator ->
            if (locator == candidate.locatorUri) {
                ByteArrayInputStream(bytes.copyOf())
            } else {
                writer.stored[locator]?.let { ByteArrayInputStream(it.copyOf()) }
            }
        }
        val coordinator = coordinator(store, writer, opener, counters)
        val request = RestoreRequest("session-1", listOf("copy-1"))
        runBlocking(Dispatchers.IO) {
            val first = async { coordinator.restore(request) }
            val second = async { coordinator.restore(request) }
            val reports = awaitAll(first, second)
            assertEquals(RestorationStatus.RESTORED, reports[0].items.single().status)
            assertEquals(RestorationStatus.RESTORED, reports[1].items.single().status)
            assertEquals(
                reports[0].items.single().destinationUri,
                reports[1].items.single().destinationUri,
            )
        }
        assertEquals(
            "atomic reservation: exactly one destination may be created",
            1,
            writer.createCalls,
        )
        assertEquals(1, writer.stored.size)
    }

    @Test
    fun cancellationPreservesFinalizedSuccessAndCleansInFlight() {
        val store = CandidateStore()
        val counters = RestoreOutcomeCounters()
        val writer = FakeWriter()
        val fastBytes = "fast".toByteArray()
        val slowBytes = ByteArray(256 * 1024) { 3 }
        val fast = copyCandidate("fast-1", fastBytes)
        val slow = copyCandidate("slow-1", slowBytes)
        store.add(fast)
        store.add(slow)
        val releaseSlow = CountDownLatch(1)
        val opener = ContentOpener { locator ->
            when (locator) {
                fast.locatorUri -> ByteArrayInputStream(fastBytes.copyOf())
                slow.locatorUri -> object : java.io.InputStream() {
                    private var pos = 0

                    override fun read(): Int =
                        if (pos < slowBytes.size) slowBytes[pos++].toInt() and 0xFF else -1

                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (pos >= slowBytes.size) return -1
                        // Block until the test releases us; the engine's
                        // ensureActive() then surfaces cancellation at the
                        // next chunk boundary.
                        try {
                            releaseSlow.await(5, TimeUnit.SECONDS)
                        } catch (e: InterruptedException) {
                            Thread.currentThread().interrupt()
                        }
                        val n = minOf(len, slowBytes.size - pos, 4096)
                        System.arraycopy(slowBytes, pos, b, off, n)
                        pos += n
                        return n
                    }
                }
                else -> writer.stored[locator]?.let {
                    ByteArrayInputStream(it.copyOf())
                }
            }
        }
        val coordinator = coordinator(store, writer, opener, counters)
        runBlocking(Dispatchers.IO) {
            val job = async {
                coordinator.restore(
                    RestoreRequest("session-1", listOf("fast-1", "slow-1")),
                )
            }
            // Let the fast item finalize while the slow copy is in flight.
            delay(400)
            job.cancel()
            releaseSlow.countDown()
            runCatching { job.await() }
            delay(300)
        }
        val snapshot = counters.snapshot()
        assertEquals(
            "finalized success must be preserved across cancellation",
            1,
            snapshot.copiesVerifiedCount,
        )
        assertEquals(1, snapshot.cancelledCount)
        assertEquals(
            "in-flight owned output must be cleaned on cancellation",
            1,
            writer.stored.size,
        )
        assertTrue(
            writer.stored.values.single().contentEquals(fastBytes),
        )
    }
}
