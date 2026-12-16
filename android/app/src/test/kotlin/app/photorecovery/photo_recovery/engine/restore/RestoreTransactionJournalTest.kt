package app.photorecovery.photo_recovery.engine.restore

import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 corrections (§1/§6/§9) journal + reconciliation regression
 * tests (prepared, not executed under workflow v1.4).
 */
class RestoreTransactionJournalTest {

    private fun shaOf(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun record(
        txnId: String,
        state: TxnState,
        destination: String? = null,
        sha: String? = null,
        length: Long? = null,
    ) = JournalRecord(
        txnId = txnId,
        sessionId = "session-1",
        candidateId = "cand-$txnId",
        method = "RECOVERED_COPY",
        state = state,
        stagingName = "frtxn-$txnId-photo.jpg",
        finalDisplayName = "photo.jpg",
        mimeType = "image/jpeg",
        destinationLocator = destination,
        expectedLength = length,
        verifiedLength = length,
        verifiedSha256 = sha,
        createdAtMs = 100L,
        updatedAtMs = 100L,
    )

    private class FakeInspector(
        val present: MutableMap<String, ByteArray> = mutableMapOf(),
        var deleteFailsFor: Set<String> = emptySet(),
        var publishFailsFor: Set<String> = emptySet(),
    ) : OwnedDestinationInspector {
        val deleted = mutableListOf<String>()
        val published = mutableListOf<String>()
        val findStagingCalls = mutableListOf<String>()
        var stagingHit: String? = null

        override fun findStaging(stagingName: String): String? {
            findStagingCalls += stagingName
            return stagingHit
        }

        override fun exists(locator: String): Boolean = locator in present

        override fun hashAndSize(locator: String): Pair<Long, String>? =
            present[locator]?.let { it.size.toLong() to shaOf(it) }

        override fun publish(locator: String, finalDisplayName: String): String? {
            if (locator in publishFailsFor) return null
            published += locator
            return locator
        }

        override fun delete(locator: String): Boolean {
            if (locator in deleteFailsFor) return false
            deleted += locator
            present.remove(locator)
            return true
        }
    }

    /** §25: storage whose every durable write fails. */
    private class FailingStorage : RestoreJournalStorage {
        override fun readLines(): List<String> = emptyList()
        override fun writeLines(lines: List<String>): Boolean = false
    }


    private class SwitchableStorage : RestoreJournalStorage {
        val lines = mutableListOf<String>()
        var failWrites = false
        override fun readLines(): List<String> = lines.toList()
        override fun writeLines(lines: List<String>): Boolean {
            if (failWrites) return false
            this.lines.clear()
            this.lines.addAll(lines)
            return true
        }
    }

    private fun journalOf(vararg records: JournalRecord): RestoreTransactionJournal {
        val journal = RestoreTransactionJournal.inMemory()
        journal.replaceAll(records.toList())
        return journal
    }

    @Test
    fun codecRoundTripsRecords() {
        val original = record(
            "t1", TxnState.VERIFIED,
            destination = "content://media/external/images/media/5",
            sha = "ab".repeat(32), length = 42L,
        )
        val decoded = decodeRecord(encodeRecord(original))
        assertEquals(original, decoded)
        assertNull(decodeRecord("not json"))
        assertNull(decodeRecord("{}"))
    }

    @Test
    fun preparedWithoutCreationIsAbandonedWithoutTouchingAnything() {
        val journal = journalOf(record("t1", TxnState.PREPARED))
        val inspector = FakeInspector()
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.abandoned)
        assertTrue(inspector.deleted.isEmpty())
        assertEquals(TxnState.ABANDONED, journal.record("t1")!!.state)
    }

    @Test
    fun interruptedPickerIsCancelledButUnknownCreatedDocumentIsNeverSearchedOrDeleted() {
        val storage = InMemoryRestoreJournalStorage()
        val journal = RestoreTransactionJournal(storage, clock = { 10L })
        assertTrue(journal.prepared(record("picker", TxnState.PREPARED)))
        assertTrue(journal.awaitingDestination("picker"))
        assertTrue(journal.prepared(record("creating", TxnState.PREPARED)))
        assertTrue(journal.destinationTreeSelected("creating", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("creating", "content://tree/selected"))
        val inspector = FakeInspector()

        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 20L)

        assertEquals(TxnState.CANCELLED, journal.record("picker")!!.state)
        assertEquals(TxnState.REVIEW_REQUIRED, journal.record("creating")!!.state)
        assertEquals(1, report.retainedForRetry)
        assertTrue(inspector.deleted.isEmpty())
        assertTrue(inspector.findStagingCalls.isEmpty())
    }

    @Test
    fun createFailureOrCancellationCannotHideUnknownProviderOutputAsTerminal() {
        val journal = RestoreTransactionJournal.inMemory()
        assertTrue(journal.prepared(record("uncertain", TxnState.PREPARED)))
        assertTrue(journal.destinationTreeSelected("uncertain", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("uncertain", "content://tree/selected"))

        assertTrue(journal.failed("uncertain"))
        assertEquals(TxnState.REVIEW_REQUIRED, journal.record("uncertain")!!.state)
        assertFalse(journal.record("uncertain")!!.cleanupFailed)
        assertTrue(journal.cancelled("uncertain"))
        assertEquals(TxnState.REVIEW_REQUIRED, journal.record("uncertain")!!.state)
    }

    @Test
    fun explicitReviewAuthorizationReleasesRetryGateWithoutResolvingUnknownOutput() {
        val journal = RestoreTransactionJournal.inMemory()
        val original = record("creating", TxnState.CREATING_DESTINATION)
            .copy(destinationParentUri = "content://tree/selected")
        assertTrue(journal.prepared(original))
        assertTrue(journal.destinationTreeSelected("creating", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("creating", "content://tree/selected"))
        assertTrue(journal.failed("creating"))
        assertEquals(TxnState.REVIEW_REQUIRED, journal.record("creating")!!.state)

        assertTrue(journal.authorizeRetryAfterReview("creating"))
        val reviewed = journal.record("creating")!!
        assertEquals(TxnState.RETRY_AUTHORIZED, reviewed.state)
        assertNull(reviewed.destinationLocator)
        assertEquals("content://tree/selected", reviewed.destinationParentUri)
        assertTrue(reviewed.isTerminal)
        assertFalse(journal.authorizeRetryAfterReview("creating"))

        val inspector = FakeInspector(stagingHit = "content://unrelated/matching-name")
        TransactionReconciler.reconcile(journal, inspector, nowMs = 30L)
        assertTrue(inspector.findStagingCalls.isEmpty())
        assertTrue(inspector.deleted.isEmpty())
    }

    @Test
    fun preparedBlocksUnresolvedStableCandidateAcrossSessionsUntilExplicitReview() {
        val journal = RestoreTransactionJournal.inMemory()
        assertTrue(
            journal.prepared(
                record("old", TxnState.PREPARED).copy(candidateId = "stable-candidate"),
            ),
        )
        assertTrue(journal.destinationTreeSelected("old", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("old", "content://tree/selected"))
        assertTrue(journal.failed("old"))

        val laterSessionAttempt = record("new", TxnState.PREPARED).copy(
            sessionId = "different-session",
            candidateId = "stable-candidate",
        )
        assertFalse(journal.prepared(laterSessionAttempt))
        assertTrue(journal.authorizeRetryAfterReview("old"))
        assertTrue(journal.prepared(laterSessionAttempt))
    }

    @Test
    fun retryAuthorizationIsRejectedBeforeAnyPossibleOutputAndWhileCreateIsActive() {
        val journal = RestoreTransactionJournal.inMemory()
        assertTrue(journal.prepared(record("prepared", TxnState.PREPARED)))
        assertFalse(journal.authorizeRetryAfterReview("prepared"))
        assertEquals(TxnState.PREPARED, journal.record("prepared")!!.state)

        assertTrue(journal.prepared(record("active", TxnState.PREPARED)))
        assertTrue(journal.destinationTreeSelected("active", "content://tree/selected"))
        assertTrue(journal.destinationCreationStarted("active", "content://tree/selected"))
        assertFalse(journal.authorizeRetryAfterReview("active"))
        assertEquals(TxnState.CREATING_DESTINATION, journal.record("active")!!.state)
    }

    @Test
    fun preparedWithLostAllocationCleansDeterministicStagingOnly() {
        // Crash between MediaStore insert and allocated() journal update:
        // PREPARED record + deterministic staging name still identify the
        // owned pending item exactly.
        val journal = journalOf(record("t1", TxnState.PREPARED))
        val inspector = FakeInspector(stagingHit = "content://staging/1")
        inspector.present["content://staging/1"] = byteArrayOf(1, 2, 3)
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.cleanedIncomplete)
        assertEquals(listOf("content://staging/1"), inspector.deleted)
        assertTrue(inspector.published.isEmpty())
    }

    @Test
    fun writingIncompleteOutputIsDeletedUnrelatedFilesSurvive() {
        val journal = journalOf(
            record("t1", TxnState.WRITING, destination = "content://owned/1"),
        )
        val inspector = FakeInspector()
        inspector.present["content://owned/1"] = byteArrayOf(9)
        inspector.present["content://user-unrelated/photo.jpg"] = byteArrayOf(1)
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.cleanedIncomplete)
        assertEquals(listOf("content://owned/1"), inspector.deleted)
        assertTrue("unrelated user file must survive", inspector.present.containsKey("content://user-unrelated/photo.jpg"))
    }

    @Test
    fun verifiedMatchingOutputIsPublishedNeverDeleted() {
        val bytes = "verified-bytes".toByteArray()
        val journal = journalOf(
            record(
                "t1", TxnState.VERIFIED,
                destination = "content://owned/2",
                sha = shaOf(bytes), length = bytes.size.toLong(),
            ),
        )
        val inspector = FakeInspector()
        inspector.present["content://owned/2"] = bytes
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.completedAfterInterruption)
        assertTrue(inspector.deleted.isEmpty())
        assertEquals(listOf("content://owned/2"), inspector.published)
        assertEquals(TxnState.COMPLETED, journal.record("t1")!!.state)
    }

    @Test
    fun verifiedCorruptedOutputIsCleaned() {
        val journal = journalOf(
            record(
                "t1", TxnState.VERIFIED,
                destination = "content://owned/3",
                sha = shaOf("good".toByteArray()), length = 4L,
            ),
        )
        val inspector = FakeInspector()
        inspector.present["content://owned/3"] = "evil".toByteArray()
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.cleanedIncomplete)
        assertTrue(inspector.published.isEmpty())
    }

    @Test
    fun publishedBeforeJournalCompletionIsPreserved() {
        val bytes = "published-bytes".toByteArray()
        val journal = journalOf(
            record(
                "t1", TxnState.PUBLISHED,
                destination = "content://owned/4",
                sha = shaOf(bytes), length = bytes.size.toLong(),
            ),
        )
        val inspector = FakeInspector()
        inspector.present["content://owned/4"] = bytes
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.completedAfterInterruption)
        assertTrue(inspector.deleted.isEmpty())
        assertEquals(TxnState.COMPLETED, journal.record("t1")!!.state)
    }

    @Test
    fun interruptedVisibleSafDocumentsAreRetainedWhenIncompleteOrChanged() {
        val writingUri = "content://${RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY}/tree/primary%3ADownload/document/primary%3ADownload%2Fphoto.jpg"
        val verifiedUri = "content://${RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY}/tree/primary%3ADownload/document/primary%3ADownload%2Fphoto%282%29.jpg"
        val journal = journalOf(
            record("saf-writing", TxnState.WRITING, destination = writingUri),
            record(
                "saf-verified", TxnState.VERIFIED,
                destination = verifiedUri,
                sha = shaOf("expected".toByteArray()),
                length = "expected".length.toLong(),
            ),
        )
        val inspector = FakeInspector(
            present = mutableMapOf(
                writingUri to "partial".toByteArray(),
                verifiedUri to "user-edited".toByteArray(),
            ),
        )

        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)

        assertEquals(TxnState.WRITING, journal.record("saf-writing")!!.state)
        assertEquals(TxnState.VERIFIED, journal.record("saf-verified")!!.state)
        assertEquals(2, report.retainedForRetry)
        assertTrue(inspector.deleted.isEmpty())
    }

    @Test
    fun matchingPublicationIntentIsReconciledWithoutDeletingOwnedBytes() {
        val bytes = "verified-before-provider-call".toByteArray()
        val uri = "content://media/external/downloads/800"
        val journal = journalOf(
            record(
                "t-publishing", TxnState.PUBLISHING,
                destination = uri,
                sha = shaOf(bytes),
                length = bytes.size.toLong(),
            ),
        )
        val inspector = FakeInspector()
        inspector.present[uri] = bytes

        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)

        assertEquals(1, report.completedAfterInterruption)
        assertEquals(listOf(uri), inspector.published)
        assertTrue(inspector.deleted.isEmpty())
        assertEquals(TxnState.COMPLETED, journal.record("t-publishing")!!.state)
    }

    @Test
    fun publicationIntentAndPublishedOutputsAreNeverDeletedOnMismatch() {
        val storage = InMemoryRestoreJournalStorage()
        val journal = RestoreTransactionJournal(storage, clock = { 10L })
        val bytes = "expected-complete-output".toByteArray()
        val expectedHash = shaOf(bytes)
        val publishingUri = "content://media/external/downloads/801"
        val publishedUri = "content://media/external/downloads/802"
        assertTrue(journal.prepared(record("publishing", TxnState.PREPARED)))
        assertTrue(journal.allocated("publishing", publishingUri, "photo.jpg"))
        assertTrue(journal.verified("publishing", expectedHash, bytes.size.toLong()))
        assertTrue(journal.publishing("publishing", publishingUri, "photo.jpg"))
        assertTrue(journal.prepared(record("published", TxnState.PREPARED)))
        assertTrue(journal.allocated("published", publishedUri, "photo.jpg"))
        assertTrue(journal.verified("published", expectedHash, bytes.size.toLong()))
        assertTrue(journal.publishing("published", publishedUri, "photo.jpg"))
        assertTrue(journal.published("published", publishedUri, "photo.jpg"))
        val inspector = FakeInspector(
            present = mutableMapOf(
                publishingUri to "modified".toByteArray(),
                publishedUri to "modified".toByteArray(),
            ),
        )

        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 20L)

        assertEquals(TxnState.PUBLISHING, journal.record("publishing")!!.state)
        assertEquals(TxnState.PUBLISHED, journal.record("published")!!.state)
        assertEquals(2, report.retainedForRetry)
        assertTrue(inspector.deleted.isEmpty())
    }

    @Test
    fun cleanupFailureRetainsRecordForLaterRetry() {
        val journal = journalOf(
            record("t1", TxnState.WRITING, destination = "content://owned/5"),
        )
        val inspector = FakeInspector(deleteFailsFor = setOf("content://owned/5"))
        inspector.present["content://owned/5"] = byteArrayOf(1)
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.retainedForRetry)
        val retained = journal.record("t1")!!
        assertEquals(TxnState.WRITING, retained.state)
        assertTrue(retained.cleanupFailed)
    }

    @Test
    fun publishFailureAfterVerificationRetainsForRetry() {
        val bytes = "verified-bytes".toByteArray()
        val journal = journalOf(
            record(
                "t1", TxnState.VERIFIED,
                destination = "content://owned/6",
                sha = shaOf(bytes), length = bytes.size.toLong(),
            ),
        )
        val inspector = FakeInspector(publishFailsFor = setOf("content://owned/6"))
        inspector.present["content://owned/6"] = bytes
        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 200L)
        assertEquals(1, report.retainedForRetry)
        assertEquals(TxnState.VERIFIED, journal.record("t1")!!.state)
        assertTrue(inspector.deleted.isEmpty())
    }

    @Test
    fun journalTransitionsPersistAndCompact() {
        val storage = InMemoryRestoreJournalStorage()
        val journal = RestoreTransactionJournal(storage, clock = { 500L })
        journal.prepared(record("t1", TxnState.PREPARED))
        journal.allocated("t1", "content://owned/7")
        assertEquals(TxnState.WRITING, journal.record("t1")!!.state)
        journal.verified("t1", "ab".repeat(32), 10L)
        journal.published("t1", "content://owned/7")
        journal.completed("t1")
        assertEquals(TxnState.COMPLETED, journal.record("t1")!!.state)
        // Reloaded from storage lines identically.
        val reloaded = RestoreTransactionJournal(storage, clock = { 600L })
        assertEquals(TxnState.COMPLETED, reloaded.record("t1")!!.state)
        assertEquals("ab".repeat(32), reloaded.record("t1")!!.verifiedSha256)
    }

    @Test
    fun accessResolverRejectsArbitraryAndStaleLocators() {
        val completed = record(
            "t1", TxnState.COMPLETED,
            destination = "content://media/external/images/media/8",
        )
        val failed = record(
            "t2", TxnState.FAILED,
            destination = "content://media/external/images/media/9",
        )
        val records = listOf(completed, failed)
        // Completed journal record authorizes exactly its locator.
        assertEquals(
            "image/jpeg",
            RestoredAccessResolver.resolve(completed.destinationLocator!!, emptyMap(), records)?.mimeType,
        )
        // Failed/stale destination: rejected.
        assertNull(
            RestoredAccessResolver.resolve(failed.destinationLocator!!, emptyMap(), records),
        )
        // Arbitrary unrelated locator: rejected (no open-proxy).
        assertNull(
            RestoredAccessResolver.resolve(
                "content://media/external/images/media/12345",
                emptyMap(),
                records,
            ),
        )
        // Non-content scheme: rejected even when journaled (legacy path
        // uses the honest Files-app fallback instead).
        assertNull(
            RestoredAccessResolver.resolve(
                "/storage/emulated/0/Pictures/photo.jpg",
                emptyMap(),
                listOf(completed.copy(destinationLocator = "/storage/emulated/0/Pictures/photo.jpg")),
            ),
        )
        // Ledger hits remain restricted to the two app-supported provider authorities.
        val mediaLocator = "content://media/external/images/media/123"
        assertEquals(
            "image/png",
            RestoredAccessResolver.resolve(
                mediaLocator,
                mapOf(mediaLocator to "image/png"),
                emptyList(),
            )?.mimeType,
        )
        assertNull(
            RestoredAccessResolver.resolve(
                "content://attacker.example/1",
                mapOf("content://attacker.example/1" to "image/png"),
                emptyList(),
            ),
        )
        assertNull(
            RestoredAccessResolver.resolve(
                "$mediaLocator?redirect=content://attacker.example/1",
                mapOf("$mediaLocator?redirect=content://attacker.example/1" to "image/png"),
                emptyList(),
            ),
        )
        val safLocator = "content://${RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY}/tree/primary%3ADownload/document/primary%3ADownload%2Fphoto.jpg"
        assertEquals(
            "image/jpeg",
            RestoredAccessResolver.resolve(
                safLocator,
                mapOf(safLocator to "image/jpeg"),
                emptyList(),
            )?.mimeType,
        )
    }

    // -- Phase 9 (§25) durable-or-refuse -------------------------------------

    @Test
    fun preparedRefusesAndRetainsNothingWhenStorageFails() {
        val journal = RestoreTransactionJournal(FailingStorage(), clock = { 1000L })
        val accepted = journal.prepared(record("t-fail", TxnState.PREPARED))
        assertTrue(!accepted)
        assertNull(journal.record("t-fail"))
        assertTrue(journal.records().isEmpty())
    }

    @Test
    fun preparedRefusesAtNonTerminalCapacityWithoutEvicting() {
        val storage = InMemoryRestoreJournalStorage()
        val journal = RestoreTransactionJournal(
            storage, clock = { 1000L }, maxRecords = 2, retainedTerminal = 1,
        )
        assertTrue(journal.prepared(record("a", TxnState.PREPARED)))
        assertTrue(journal.prepared(record("b", TxnState.PREPARED)))
        // Non-terminal records are never silently discarded to make room.
        assertTrue(!journal.prepared(record("c", TxnState.PREPARED)))
        assertEquals(setOf("a", "b"), journal.records().map { it.txnId }.toSet())
        // Completing one frees a durable slot for the next transaction.
        assertTrue(journal.completed("a"))
        assertTrue(journal.prepared(record("c", TxnState.PREPARED)))
    }

    @Test
    fun transitionsReportDurabilityHonestly() {
        val journal = RestoreTransactionJournal(FailingStorage(), clock = { 1000L })
        assertTrue(!journal.prepared(record("t1", TxnState.PREPARED)))
        assertTrue(!journal.allocated("t1", "content://owned/1"))
        assertTrue(!journal.verified("t1", "ab".repeat(32), 10L))
        assertTrue(!journal.failed("t1"))
    }
    @Test
    fun failedTransitionPreservesPreviouslyDurableRecordInMemoryAndStorage() {
        val storage = SwitchableStorage()
        val journal = RestoreTransactionJournal(storage, clock = { 1000L })
        assertTrue(journal.prepared(record("stable", TxnState.PREPARED)))
        val durableBefore = storage.lines.toList()
        storage.failWrites = true

        assertTrue(!journal.allocated("stable", "content://owned/staging"))
        assertEquals(TxnState.PREPARED, journal.record("stable")?.state)
        assertEquals(durableBefore, storage.lines)
    }

    @Test
    fun separatelyConstructedJournalInstancesRefreshBeforeConcurrentUpdates() {
        val storage = InMemoryRestoreJournalStorage()
        val first = RestoreTransactionJournal(storage, clock = { 1000L })
        val second = RestoreTransactionJournal(storage, clock = { 1001L })
        assertTrue(first.prepared(record("first", TxnState.PREPARED)))
        // second held a stale constructor snapshot; its update must refresh
        // under the shared lock rather than erase the first transaction.
        assertTrue(second.prepared(record("second", TxnState.PREPARED)))
        assertEquals(setOf("first", "second"), first.records().map { it.txnId }.toSet())
    }

    @Test
    fun corruptOrIncompleteJournalFailsClosed() {
        val corrupt = object : RestoreJournalStorage {
            override fun readLines(): List<String> = listOf("{\"txnId\":\"unfinished")
            override fun writeLines(lines: List<String>): Boolean = false
        }
        val thrown = runCatching { RestoreTransactionJournal(corrupt) }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
    }

    @Test
    fun reconciliationPersistenceFailurePreservesPublishedVerifiedOutput() {
        val storage = SwitchableStorage()
        val journal = RestoreTransactionJournal(storage, clock = { 1000L })
        val bytes = "verified-publication".toByteArray()
        assertTrue(journal.prepared(record("pub", TxnState.PREPARED)))
        assertTrue(journal.allocated("pub", "content://owned/staging"))
        assertTrue(journal.verified("pub", shaOf(bytes), bytes.size.toLong()))
        val durableBefore = storage.lines.toList()
        storage.failWrites = true
        val inspector = FakeInspector().apply {
            present["content://owned/staging"] = bytes
        }

        val report = TransactionReconciler.reconcile(journal, inspector, nowMs = 2000L)

        assertTrue(report.journalPersistenceFailed)
        assertEquals(1, report.retainedForRetry)
        assertEquals(listOf("content://owned/staging"), inspector.published)
        assertTrue(inspector.deleted.isEmpty())
        assertEquals(durableBefore, storage.lines)
        assertEquals(TxnState.VERIFIED, journal.record("pub")?.state)
    }

    @Test
    fun concurrentWritersDoNotLoseEitherDurableRecord() {
        val storage = InMemoryRestoreJournalStorage()
        val first = RestoreTransactionJournal(storage, clock = { 1000L })
        val second = RestoreTransactionJournal(storage, clock = { 1001L })
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val a = pool.submit<Boolean> {
                ready.countDown(); start.await()
                first.prepared(record("concurrent-a", TxnState.PREPARED))
            }
            val b = pool.submit<Boolean> {
                ready.countDown(); start.await()
                second.prepared(record("concurrent-b", TxnState.PREPARED))
            }
            ready.await()
            start.countDown()
            assertTrue(a.get())
            assertTrue(b.get())
            assertEquals(
                setOf("concurrent-a", "concurrent-b"),
                first.records().map { it.txnId }.toSet(),
            )
        } finally {
            pool.shutdownNow()
        }
    }

}
