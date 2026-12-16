package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidationResult
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 universal coordinator regression tests (prepared, not
 * executed under workflow v1.4): handler routing, mixed-batch partial
 * success, duplicate protection, honest ineligibility, and
 * single-owner outcome accounting.
 */
class UniversalRestorationCoordinatorTest {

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

    private class Fixture(sdk: Int = 33) {
        val store = CandidateStore()
        val counters = RestoreOutcomeCounters()
        val writer = FakeWriter()
        val sourceBytes = mutableMapOf<String, ByteArray>()
        val opener = ContentOpener { locator ->
            sourceBytes[locator]?.let { ByteArrayInputStream(it.copyOf()) }
                ?: writer.stored[locator]?.let { ByteArrayInputStream(it.copyOf()) }
        }

        // Delegated trash pipeline with fake seams.
        val trashedState = mutableMapOf<String, Int>()
        val consentCalls = mutableListOf<List<String>>()
        private val fakeValidator = object : ContentValidator {
            override val category: FileCategory = FileCategory.PHOTO
            override val supportedFormats: Set<FileFormat> = setOf(FileFormat.JPEG)
            override fun validate(locatorUri: String): ContentValidationResult =
                ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.JPEG,
                    sha256 = TestFixtures.VALID_SHA256,
                )
        }
        val trashService = MediaStoreTrashRestorationService(
            candidateStore = store,
            contentValidators = { fakeValidator },
            restoreHasher = { TestFixtures.VALID_SHA256 },
            trashedStateReader = TrashedStateReader { trashedState[it] },
            consentLauncher = TrashConsentLauncher { locators ->
                consentCalls += locators
                locators.forEach { trashedState[it] = 0 }
                ConsentOutcome.Granted
            },
            counters = counters,
            ioDispatcher = Dispatchers.Unconfined,
            sdkInt = { sdk },
        )
        val coordinator = UniversalRestorationCoordinator(
            candidateStore = store,
            trashService = trashService,
            sourceOpener = opener,
            destinationOpener = opener,
            destinationWriter = writer,
            contentValidators = { null },
            counters = counters,
            sdkInt = { sdk },
            ioDispatcher = Dispatchers.Unconfined,
        )

        fun put(candidate: RecoveryCandidate) {
            store.add(candidate)
        }
    }

    private fun trashCandidate(id: String = "trash-1") = TestFixtures.candidate(
        candidateId = id,
        locatorKind = LocatorKind.MEDIA_STORE_URI,
        locatorUri = "content://media/external/images/media/1",
        evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
        recoveryClass = RecoveryClass.VERIFIED_DELETED,
        validationStatus = ValidationStatus.VALID,
        sha256 = TestFixtures.VALID_SHA256,
    )

    private fun copyCandidate(
        id: String = "copy-1",
        bytes: ByteArray,
    ) = TestFixtures.candidate(
        candidateId = id,
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = "/dcim/$id.jpg",
        evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        validationStatus = ValidationStatus.VALID,
        category = FileCategory.PHOTO,
        fileFormat = FileFormat.JPEG,
        mimeType = "image/jpeg",
        sha256 = shaOf(bytes),
        sizeBytes = bytes.size.toLong(),
    )

    @Test
    fun trashCandidateRestoresOriginalLocationViaDelegatedPipeline() = runTest {
        val f = Fixture()
        val candidate = trashCandidate()
        f.put(candidate)
        f.trashedState[candidate.locatorUri!!] = 1
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("trash-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.RESTORED, item.status)
        assertEquals(RestorationMethod.ORIGINAL_LOCATION, item.restorationMethod)
        assertEquals(1, f.consentCalls.size)
        // Counted once, by the trash pipeline.
        assertEquals(1, f.counters.snapshot().verifiedCount)
        assertEquals(0, f.counters.snapshot().copiesVerifiedCount)
        assertEquals(0, f.counters.snapshot().failedCount)
    }

    @Test
    fun survivingCopyRestoresAsRecoveredCopyNotOriginal() = runTest {
        val f = Fixture()
        val bytes = "surviving-bytes".toByteArray()
        val candidate = copyCandidate(bytes = bytes)
        f.put(candidate)
        f.sourceBytes[candidate.locatorUri!!] = bytes
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("copy-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.RESTORED, item.status)
        assertEquals(RestorationMethod.RECOVERED_COPY, item.restorationMethod)
        assertTrue(bytes.contentEquals(f.writer.stored.values.single()))
        assertTrue(f.consentCalls.isEmpty())
        assertEquals(1, f.counters.snapshot().copiesVerifiedCount)
        assertEquals(1, f.counters.snapshot().verifiedCount)
    }

    @Test
    fun filesTrashCandidateIsCopyRecoveryNeverUntrash() = runTest {
        val f = Fixture()
        val bytes = "%PDF-fake".toByteArray()
        val candidate = TestFixtures.candidate(
            candidateId = "doc-1",
            sourceId = RestorationHandlerRegistry.FILES_TRASH_SOURCE_ID,
            locatorKind = LocatorKind.MEDIA_STORE_URI,
            locatorUri = "content://media/external/file/9",
            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
            recoveryClass = RecoveryClass.VERIFIED_DELETED,
            validationStatus = ValidationStatus.VALID,
            category = FileCategory.DOCUMENT,
            fileFormat = FileFormat.PDF,
            mimeType = "application/pdf",
            sha256 = shaOf(bytes),
            sizeBytes = bytes.size.toLong(),
        )
        f.put(candidate)
        f.sourceBytes[candidate.locatorUri!!] = bytes
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("doc-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.RESTORED, item.status)
        assertEquals(RestorationMethod.RECOVERED_COPY, item.restorationMethod)
        assertTrue(
            "Files-trash must never be un-trashed by this handler",
            f.consentCalls.isEmpty(),
        )
    }

    @Test
    fun mixedBatchKeepsPartialSuccessAndOrder() = runTest {
        val f = Fixture()
        val bytes = "ok-bytes".toByteArray()
        val good = copyCandidate("copy-1", bytes)
        val ineligible = copyCandidate("copy-2", bytes).copy(
            restorationEligibility = RestorationEligibility.INELIGIBLE,
        )
        f.put(good)
        f.put(ineligible)
        f.sourceBytes[good.locatorUri!!] = bytes
        val report = f.coordinator.restore(
            RestoreRequest("session-1", listOf("missing", "copy-1", "copy-2")),
        )
        assertEquals(listOf("missing", "copy-1", "copy-2"), report.items.map { it.candidateId })
        assertEquals(RestorationStatus.FAILED, report.items[0].status)
        assertEquals(FailureReason.STALE_CANDIDATE, report.items[0].failureReason)
        assertEquals(RestorationStatus.RESTORED, report.items[1].status)
        assertEquals(RestorationStatus.SKIPPED, report.items[2].status)
        assertEquals(1, report.restoredCount)
        assertEquals(1, report.failedCount)
        assertEquals(1, report.skippedCount)
        val snap = f.counters.snapshot()
        assertEquals(1, snap.staleCandidateCount)
        assertEquals(1, snap.skippedCount)
    }

    @Test
    fun repeatedRestoreReturnsEstablishedOutcomeWithoutDuplicateCopy() = runTest {
        val f = Fixture()
        val bytes = "once-bytes".toByteArray()
        val candidate = copyCandidate(bytes = bytes)
        f.put(candidate)
        f.sourceBytes[candidate.locatorUri!!] = bytes
        val first = f.coordinator.restore(RestoreRequest("session-1", listOf("copy-1")))
        val second = f.coordinator.restore(RestoreRequest("session-1", listOf("copy-1")))
        assertEquals(RestorationStatus.RESTORED, first.items.single().status)
        assertEquals(first.items.single().destinationUri, second.items.single().destinationUri)
        assertEquals("destination must be created exactly once", 1, f.writer.createCalls)
        // No double counting on the ledger hit.
        assertEquals(1, f.counters.snapshot().copiesVerifiedCount)
    }

    @Test
    fun unsupportedFormatStaysHonestlyIneligible() = runTest {
        val f = Fixture()
        val bytes = "rar-bytes".toByteArray()
        val candidate = TestFixtures.candidate(
            candidateId = "rar-1",
            locatorKind = LocatorKind.FILE_PATH,
            locatorUri = "/dcim/a.rar",
            evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
            validationStatus = ValidationStatus.VALID,
            category = FileCategory.ARCHIVE,
            fileFormat = FileFormat.RAR,
            mimeType = "application/vnd.rar",
            sha256 = shaOf(bytes),
            sizeBytes = bytes.size.toLong(),
        )
        f.put(candidate)
        f.sourceBytes[candidate.locatorUri!!] = bytes
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("rar-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.FAILED, item.status)
        assertEquals(FailureReason.RESTORATION_UNAVAILABLE, item.failureReason)
        assertNull(item.destinationUri)
        assertEquals(0, f.writer.createCalls)
    }

    @Test
    fun trashBelowApi30HasNoGenuineHandler() = runTest {
        val f = Fixture(sdk = 29)
        val candidate = trashCandidate()
        f.put(candidate)
        f.trashedState[candidate.locatorUri!!] = 1
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("trash-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.FAILED, item.status)
        assertEquals(FailureReason.RESTORATION_UNAVAILABLE, item.failureReason)
        assertTrue(f.consentCalls.isEmpty())
    }

    @Test
    fun embeddedCandidateExtractsViaCoordinator() = runTest {
        val f = Fixture()
        val artifact = "carved-range".toByteArray()
        val host = "HH" .toByteArray() + artifact + "TT".toByteArray()
        val candidate = TestFixtures.candidate(
            candidateId = "emb-1",
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "host://1",
            containerOffset = 2L,
            containerLength = artifact.size.toLong(),
            evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
            validationStatus = ValidationStatus.VALID,
            category = FileCategory.PHOTO,
            fileFormat = FileFormat.JPEG,
            mimeType = "image/jpeg",
            sha256 = shaOf(artifact),
            sizeBytes = artifact.size.toLong(),
        )
        f.put(candidate)
        f.sourceBytes["host://1"] = host
        val report = f.coordinator.restore(RestoreRequest("session-1", listOf("emb-1")))
        val item = report.items.single()
        assertEquals(RestorationStatus.RESTORED, item.status)
        assertEquals(RestorationMethod.EMBEDDED_EXTRACTION, item.restorationMethod)
        assertTrue(artifact.contentEquals(f.writer.stored.values.single()))
    }
}
