package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStage
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 verified-copy engine regression tests (prepared, not executed
 * under workflow v1.4). Any failure here invalidates the Phase 8
 * byte-integrity claims — RESTORED requires the independently re-read
 * destination hash to match the streamed source hash.
 */
class VerifiedCopyRestorationTest {

    private fun shaOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** In-memory destination: bytes register on close, delete removes. */
    private class FakeWriter(
        var freeBytes: Long? = null,
        var corruptOnStore: Boolean = false,
        var publishFails: Boolean = false,
        var mutateOnPublish: Boolean = false,
    ) : RestoreDestinationWriter {
        val stored = linkedMapOf<String, ByteArray>()
        val specs = mutableListOf<DestinationSpec>()
        var createCalls = 0
        var publishedCount = 0

        override fun freeBytesFor(category: FileCategory): Long? = freeBytes

        override suspend fun create(spec: DestinationSpec): DestinationHandle? {
            createCalls++
            specs += spec
            val uri = "dest://${specs.size}/${spec.displayName}"
            return object : DestinationHandle {
                override val uri: String = uri
                override fun openOutput(): OutputStream =
                    object : ByteArrayOutputStream() {
                        override fun close() {
                            val bytes = toByteArray()
                            stored[uri] = if (corruptOnStore && bytes.isNotEmpty()) {
                                bytes.copyOf().also { it[0] = (it[0] + 1).toByte() }
                            } else {
                                bytes
                            }
                            super.close()
                        }
                    }

                override fun publish(): String? {
                    publishedCount++
                    if (publishFails) return null
                    if (mutateOnPublish) {
                        stored[uri]?.let { bytes ->
                            stored[uri] = bytes.copyOf().also {
                                if (it.isNotEmpty()) it[it.lastIndex] = (it.last() + 1).toByte()
                            }
                        }
                    }
                    return uri
                }

                override fun delete(): Boolean = stored.remove(uri) != null
            }
        }
    }

    private class FakeOpener(
        val bytesByLocator: MutableMap<String, ByteArray> = mutableMapOf(),
        var fallback: ((String) -> ByteArray?)? = null,
    ) : ContentOpener {
        override fun open(locatorUri: String) =
            (bytesByLocator[locatorUri] ?: fallback?.invoke(locatorUri))
                ?.let { ByteArrayInputStream(it.copyOf()) }
    }

    private fun restorer(
        opener: FakeOpener,
        writer: FakeWriter,
        destOpener: FakeOpener? = null,
        probe: SourceFreshnessProbe? = null,
        journal: RestoreTransactionJournal = RestoreTransactionJournal.inMemory(),
    ): VerifiedCopyRestorer {
        if (destOpener == null) opener.fallback = { locator -> writer.stored[locator] }
        return VerifiedCopyRestorer(
        sourceOpener = opener,
        destinationOpener = destOpener ?: opener,
        destinationWriter = writer,
        contentValidators = { null },
        ioDispatcher = Dispatchers.Unconfined,
        journal = journal,
        freshnessProbe = probe,
        )
    }

    private fun survivingCopy(
        bytes: ByteArray,
        sessionId: String = "session-1",
        sha: String? = shaOf(bytes),
        size: Long? = bytes.size.toLong(),
    ): RecoveryCandidate = TestFixtures.candidate(
        candidateId = "copy-1",
        sessionId = sessionId,
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = "/dcim/photo.jpg",
        evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        category = FileCategory.PHOTO,
        fileFormat = FileFormat.JPEG,
        mimeType = "image/jpeg",
        sha256 = sha,
        sizeBytes = size,
        displayName = "photo.jpg",
    )

    @Test
    fun genuineCopyRestoresByteIdentical() = runTest {
        val bytes = "fake-jpeg-bytes".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.RESTORED, result.status)
        assertEquals(RestorationMethod.RECOVERED_COPY, result.restorationMethod)
        assertEquals(RestorationStage.COMPLETED, result.stage)
        assertEquals(bytes.size.toLong(), result.bytesTransferred)
        assertEquals(1, writer.publishedCount)
        val saved = writer.stored.values.single()
        assertTrue(bytes.contentEquals(saved))
    }

    @Test
    fun unresolvedCandidateFromPriorSessionBlocksSilentDuplicateRestore() = runTest {
        val bytes = "stable-candidate".toByteArray()
        val journal = RestoreTransactionJournal.inMemory()
        assertTrue(journal.prepared(
            JournalRecord(
                txnId = "old-transaction",
                sessionId = "old-session",
                candidateId = "copy-1",
                method = "RECOVERED_COPY",
                state = TxnState.PREPARED,
                stagingName = "frtxn-old-photo.jpg",
                finalDisplayName = "photo.jpg",
            ),
        ))
        assertTrue(journal.destinationTreeSelected("old-transaction", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("old-transaction", "content://tree/selected"))
        assertTrue(journal.failed("old-transaction"))

        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer, journal = journal).restore(
            survivingCopy(bytes, sessionId = "new-session"),
            RestorationHandlerKind.SURVIVING_COPY,
        )

        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(FailureReason.DESTINATION_UNAVAILABLE, result.failureReason)
        assertEquals(0, writer.createCalls)
    }

    @Test
    fun publishedBytesAreRehashedAndReplacedOutputIsNotDeleted() = runTest {
        val bytes = "post-publication-integrity".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter(mutateOnPublish = true)

        val result = restorer(opener, writer).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )

        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(FailureReason.INTEGRITY_VERIFICATION_FAILED, result.failureReason)
        assertEquals(1, writer.publishedCount)
        // Once publication crossed the boundary, cleanup must not delete
        // a path that could have been replaced by another shared-storage actor.
        assertTrue(writer.stored.isNotEmpty())
    }

    @Test
    fun sourceChangedSinceScanFailsAndCleansUp() = runTest {
        val bytes = "current-bytes".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes, sha = shaOf("scan-time-bytes".toByteArray())),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(FailureReason.SOURCE_CHANGED, result.failureReason)
        assertTrue("owned output must be deleted", writer.stored.isEmpty())
        assertEquals(0, writer.publishedCount)
    }

    @Test
    fun lengthMismatchFailsAsSourceChanged() = runTest {
        val bytes = "short".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes, size = 999L),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(FailureReason.SOURCE_CHANGED, result.failureReason)
        assertTrue(writer.stored.isEmpty())
    }

    @Test
    fun corruptedDestinationFailsIntegrityAndDeletes() = runTest {
        val bytes = "integrity-bytes".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter(corruptOnStore = true)
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(
            FailureReason.INTEGRITY_VERIFICATION_FAILED,
            result.failureReason,
        )
        assertTrue(writer.stored.isEmpty())
        assertEquals(0, writer.publishedCount)
    }

    @Test
    fun insufficientSpaceFailsBeforeCreatingDestination() = runTest {
        val bytes = "space".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter(freeBytes = 0L)
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(FailureReason.INSUFFICIENT_SPACE, result.failureReason)
        assertEquals(0, writer.createCalls)
    }

    @Test
    fun deferredHashCandidateAnchorsAtRestoreTime() = runTest {
        // No scan-time hash: a usable source stat snapshot authorizes the
        // restoration-time full pre-copy hash. The streamed copy must match
        // that anchor, and an independent destination re-read verifies it.
        val bytes = "deferred-bytes".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val probe = SequenceProbe(
            SourceSnapshot(bytes.size.toLong(), 100L),
            SourceSnapshot(bytes.size.toLong(), 100L),
        )
        val result = restorer(opener, writer, probe = probe).restore(
            survivingCopy(bytes, sha = null),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.RESTORED, result.status)
        assertTrue(bytes.contentEquals(writer.stored.values.single()))
    }

    @Test
    fun embeddedRangeExtractsExactlyTheValidatedRange() = runTest {
        val artifact = "embedded-jpeg-range".toByteArray()
        val host = "HOSTPREFIX".toByteArray() + artifact + "HOSTSUFFIX".toByteArray()
        val opener = FakeOpener(mutableMapOf("host://1" to host))
        val writer = FakeWriter()
        val candidate = TestFixtures.candidate(
            candidateId = "emb-1",
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "host://1",
            containerOffset = 10L,
            containerLength = artifact.size.toLong(),
            evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
            category = FileCategory.PHOTO,
            fileFormat = FileFormat.JPEG,
            mimeType = "image/jpeg",
            sha256 = shaOf(artifact),
            sizeBytes = artifact.size.toLong(),
        )
        val result = restorer(opener, writer).restore(
            candidate,
            RestorationHandlerKind.EMBEDDED_EXTRACTION,
        )
        assertEquals(RestorationStatus.RESTORED, result.status)
        assertEquals(
            RestorationMethod.EMBEDDED_EXTRACTION,
            result.restorationMethod,
        )
        assertTrue(
            "whole host must never be copied",
            artifact.contentEquals(writer.stored.values.single()),
        )
    }

    @Test
    fun embeddedHostChangedFailsSafelyWithoutOutput() = runTest {
        val artifact = "embedded-jpeg-range".toByteArray()
        val host = "HOSTPREFIX".toByteArray() + artifact + "HOSTSUFFIX".toByteArray()
        val opener = FakeOpener(mutableMapOf("host://1" to host))
        val writer = FakeWriter()
        val candidate = TestFixtures.candidate(
            candidateId = "emb-1",
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "host://1",
            containerOffset = 10L,
            containerLength = artifact.size.toLong(),
            evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
            category = FileCategory.PHOTO,
            fileFormat = FileFormat.JPEG,
            mimeType = "image/jpeg",
            sha256 = shaOf("different-artifact".toByteArray()),
            sizeBytes = artifact.size.toLong(),
        )
        val result = restorer(opener, writer).restore(
            candidate,
            RestorationHandlerKind.EMBEDDED_EXTRACTION,
        )
        assertEquals(FailureReason.SOURCE_CHANGED, result.failureReason)
        assertEquals(0, writer.createCalls)
        assertTrue(writer.stored.isEmpty())
    }

    @Test
    fun cancellationDeletesOwnedPartialOutput() {
        val writer = FakeWriter()
        // Slow stream: cancellation must land between chunks.
        val slowBytes = ByteArray(1024 * 1024) { 7 }
        val slowOpener = ContentOpener { locator ->
            if (locator == "/dcim/photo.jpg") {
                object : java.io.InputStream() {
                    private var pos = 0
                    override fun read(): Int =
                        if (pos < slowBytes.size) slowBytes[pos++].toInt() and 0xFF else -1

                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (pos >= slowBytes.size) return -1
                        Thread.sleep(2)
                        val n = minOf(len, slowBytes.size - pos, 4096)
                        System.arraycopy(slowBytes, pos, b, off, n)
                        pos += n
                        return n
                    }
                }
            } else {
                writer.stored[locator]?.let { ByteArrayInputStream(it.copyOf()) }
            }
        }
        val rest = VerifiedCopyRestorer(
            sourceOpener = slowOpener,
            destinationOpener = slowOpener,
            destinationWriter = writer,
            contentValidators = { null },
            ioDispatcher = Dispatchers.IO,
        )
        val candidate = survivingCopy(slowBytes, sha = null)
        runBlocking {
            val job = async { rest.restore(candidate, RestorationHandlerKind.SURVIVING_COPY) }
            delay(60)
            job.cancel()
            runCatching { job.await() }
        }
        assertTrue(
            "cancelled copy must clean its owned output",
            writer.stored.isEmpty(),
        )
    }

    @Test
    fun namingSanitizesTraversalAndForcesValidatedExtension() {
        val traversal = TestFixtures.candidate(
            displayName = "../../evil.png",
            fileFormat = FileFormat.JPEG,
            category = FileCategory.PHOTO,
        )
        assertEquals(
            "evil.jpg",
            RestoreFileNaming.displayNameFor(
                traversal,
                RestoreFileNaming.extensionFor(traversal),
            ),
        )
        val reserved = TestFixtures.candidate(
            displayName = "CON.jpg",
            fileFormat = FileFormat.JPEG,
            category = FileCategory.PHOTO,
        )
        val reservedName = RestoreFileNaming.displayNameFor(
            reserved,
            RestoreFileNaming.extensionFor(reserved),
        )
        assertFalse(reservedName.startsWith("CON."))
        assertTrue(reservedName.endsWith(".jpg"))

        val messy = TestFixtures.candidate(
            displayName = "my photo?.mov",
            fileFormat = FileFormat.MP4,
            category = FileCategory.VIDEO,
            sha256 = "abcdef0123456789".repeat(4),
        )
        val messyName = RestoreFileNaming.displayNameFor(
            messy,
            RestoreFileNaming.extensionFor(messy),
        )
        assertTrue(messyName.endsWith(".mp4"))
        assertFalse(messyName.contains("?"))
        assertFalse(messyName.contains("/"))
    }

    @Test
    fun destinationPathsAreCategorySpecific() {
        assertEquals(
            "Pictures/File Recovery",
            RestoreFileNaming.relativePathFor(FileCategory.PHOTO),
        )
        assertEquals(
            "Movies/File Recovery",
            RestoreFileNaming.relativePathFor(FileCategory.VIDEO),
        )
        assertEquals(
            "Download/File Recovery",
            RestoreFileNaming.relativePathFor(FileCategory.DOCUMENT),
        )
        assertEquals(
            "Download/File Recovery/Archives",
            RestoreFileNaming.relativePathFor(FileCategory.ARCHIVE),
        )
    }

    // --- Phase 8 corrections (§3/§4) ------------------------------------

    private class SequenceProbe(
        vararg snapshots: SourceSnapshot?,
    ) : SourceFreshnessProbe {
        private val queue = ArrayDeque(snapshots.toList())
        override fun snapshot(locator: String): SourceSnapshot? =
            if (queue.isEmpty()) null else queue.removeFirst()
    }

    @Test
    fun deferredSourceDriftDuringCopyFailsAsSourceChanged() = runTest {
        val bytes = "deferred-drift".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val probe = SequenceProbe(
            SourceSnapshot(bytes.size.toLong(), 100L),
            SourceSnapshot(bytes.size.toLong(), 200L),
        )
        val result = restorer(opener, writer, probe = probe).restore(
            survivingCopy(bytes, sha = null),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(FailureReason.SOURCE_CHANGED, result.failureReason)
        assertTrue(writer.stored.isEmpty())
    }

    @Test
    fun deferredWithoutAnyAnchorFailsSafely() = runTest {
        val bytes = "no-anchor".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes, sha = null, size = null),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(
            FailureReason.RESTORATION_UNAVAILABLE,
            result.failureReason,
        )
        assertEquals(0, writer.createCalls)
    }

    @Test
    fun deferredExpectedLengthAloneIsNotAnIdentityAnchor() = runTest {
        val bytes = "length-is-not-identity".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val result = restorer(opener, writer).restore(
            survivingCopy(bytes, sha = null, size = bytes.size.toLong()),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, result.status)
        assertEquals(FailureReason.RESTORATION_UNAVAILABLE, result.failureReason)
        assertEquals(0, writer.createCalls)
    }

    @Test
    fun failedPublicationIsJournaledPreservedAndBlocksDuplicateRestore() = runTest {
        val bytes = "publish-fails".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter(publishFails = true)
        val journal = RestoreTransactionJournal.inMemory()
        val first = restorer(opener, writer, journal = journal).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, first.status)
        assertEquals(FailureReason.DESTINATION_UNAVAILABLE, first.failureReason)
        assertTrue("ambiguous output must remain for reconciliation", writer.stored.isNotEmpty())
        val transaction = journal.records().single()
        assertEquals(TxnState.PUBLISHING, transaction.state)
        val ownedLocator = requireNotNull(transaction.destinationLocator)
        assertTrue(writer.stored.containsKey(ownedLocator))

        // The nonterminal journal record blocks an uncontrolled duplicate,
        // including across a subsequent restore call.
        val createCalls = writer.createCalls
        val publishCalls = writer.publishedCount
        val second = restorer(opener, writer, journal = journal).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.FAILED, second.status)
        assertEquals(FailureReason.DESTINATION_UNAVAILABLE, second.failureReason)
        assertEquals(createCalls, writer.createCalls)
        assertEquals(publishCalls, writer.publishedCount)
    }

    @Test
    fun journalRecordsVerifiedBeforePublicationAndCompletesAfter() = runTest {
        val bytes = "journaled".toByteArray()
        val opener = FakeOpener(mutableMapOf("/dcim/photo.jpg" to bytes))
        val writer = FakeWriter()
        val journal = RestoreTransactionJournal.inMemory()
        val result = restorer(opener, writer, journal = journal).restore(
            survivingCopy(bytes),
            RestorationHandlerKind.SURVIVING_COPY,
        )
        assertEquals(RestorationStatus.RESTORED, result.status)
        val record = journal.records().single()
        assertEquals(TxnState.COMPLETED, record.state)
        assertEquals(shaOf(bytes), record.verifiedSha256)
        assertEquals(result.destinationUri, record.destinationLocator)
    }
}
