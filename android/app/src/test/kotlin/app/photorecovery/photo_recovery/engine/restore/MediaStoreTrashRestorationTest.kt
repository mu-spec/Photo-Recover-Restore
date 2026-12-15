package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ImageContentValidatorAdapter
import app.photorecovery.photo_recovery.engine.validation.ContentValidation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreTrashRestorationTest {

    private val locator = "content://media/external/images/media/1"

    private class Fixture {
        val store = CandidateStore()
        val counters = RestoreOutcomeCounters()
        val trashedState = mutableMapOf<String, Int>()
        val consentCalls = mutableListOf<List<String>>()
        var consentOutcome: ConsentOutcome = ConsentOutcome.Granted
        var validationForCall: (callIndex: Int, locator: String) -> ContentValidation =
            { _, _ ->
                ContentValidation(
                    status = ValidationStatus.VALID,
                    format = ImageFormat.JPEG,
                    widthPx = 4000,
                    heightPx = 3000,
                    sizeBytes = 2_000_000L,
                    sha256 = TestFixtures.VALID_SHA256,
                )
            }
        private var validationCalls = 0

        val validator = CandidateContentValidator { locator ->
            val result = validationForCall(validationCalls, locator)
            validationCalls++
            result
        }

        val reader = TrashedStateReader { locator -> trashedState[locator] }

        val launcher = TrashConsentLauncher { locators ->
            consentCalls += locators
            if (consentOutcome is ConsentOutcome.Granted) {
                // Simulate the system performing the un-trash.
                locators.forEach { trashedState[it] = 0 }
            }
            consentOutcome
        }

        fun service(sdkInt: () -> Int = { 34 }) = MediaStoreTrashRestorationService(
            candidateStore = store,
            contentValidators = { category ->
                if (category == FileCategory.PHOTO) {
                    ImageContentValidatorAdapter(validator)
                } else {
                    null
                }
            },
            restoreHasher = { TestFixtures.VALID_SHA256 },
            trashedStateReader = reader,
            consentLauncher = launcher,
            counters = counters,
            ioDispatcher = kotlinx.coroutines.Dispatchers.Unconfined,
            sdkInt = sdkInt,
        )

        fun addCandidate(
            id: String = "e1:primary:1",
            candidateLocator: String = locator,
            sha256: String = TestFixtures.VALID_SHA256,
            tier: EvidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
            eligibility: RestorationEligibility = RestorationEligibility.ELIGIBLE,
        ) {
            store.add(
                TestFixtures.candidate(
                    candidateId = id,
                    locatorUri = candidateLocator,
                    sha256 = sha256,
                    evidenceTier = tier,
                    recoveryClass = RecoveryClass.VERIFIED_DELETED,
                    validationStatus = ValidationStatus.VALID,
                    restorationEligibility = eligibility,
                ),
            )
        }

    }

    @Test
    fun grantedAndVerifiedRestoresInPlace() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        assertEquals(1, report.restoredCount)
        assertEquals(0, report.failedCount)
        val item = report.items.single()
        assertEquals(RestorationStatus.RESTORED, item.status)
        assertEquals(f.locator, item.destinationUri)
        assertEquals(listOf(listOf(f.locator)), f.consentCalls)
        assertEquals(1, f.counters.snapshot().verifiedCount)
        assertEquals(0, f.counters.snapshot().failedCount)
    }

    @Test
    fun userDecliningConsentSkipsWithoutCountingFailure() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1
        f.consentOutcome = ConsentOutcome.Denied

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        val item = report.items.single()
        assertEquals(RestorationStatus.SKIPPED, item.status)
        assertEquals(FailureReason.PERMISSION_DENIED, item.failureReason)
        assertEquals(0, f.counters.snapshot().verifiedCount)
        assertEquals(0, f.counters.snapshot().failedCount)
        // Still trashed: nothing was changed.
        assertEquals(1, f.trashedState[f.locator])
    }

    @Test
    fun alreadyRestoredCandidateFailsPrecheckWithoutConsent() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 0 // no longer trashed

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        val item = report.items.single()
        assertEquals(RestorationStatus.FAILED, item.status)
        assertEquals(FailureReason.STALE_CANDIDATE, item.failureReason)
        assertTrue(f.consentCalls.isEmpty())
        assertEquals(1, f.counters.snapshot().failedCount)
    }

    @Test
    fun hashChangeAfterConsentIsReportedAsMismatchNotSuccess() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1
        f.validationForCall = { call, _ ->
            ContentValidation(
                status = ValidationStatus.VALID,
                format = ImageFormat.JPEG,
                widthPx = 4000,
                heightPx = 3000,
                sizeBytes = 2_000_000L,
                sha256 = if (call == 0) {
                    TestFixtures.VALID_SHA256
                } else {
                    TestFixtures.OTHER_SHA256
                },
            )
        }

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        val item = report.items.single()
        assertEquals(RestorationStatus.FAILED, item.status)
        assertEquals(FailureReason.HASH_MISMATCH, item.failureReason)
    }

    @Test
    fun consentRequestFailureIsIoErrorNotSuccess() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1
        f.consentOutcome = ConsentOutcome.Failed("IllegalArgumentException")

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        val item = report.items.single()
        assertEquals(RestorationStatus.FAILED, item.status)
        assertEquals(FailureReason.IO_ERROR, item.failureReason)
    }

    @Test
    fun unknownCandidateIsStale() = runTest {
        val f = Fixture()
        val report = f.service().restore(RestoreRequest("session-1", listOf("nope")))
        assertEquals(FailureReason.STALE_CANDIDATE, report.items.single().failureReason)
        assertEquals(RestorationStatus.FAILED, report.items.single().status)
    }

    @Test
    fun nonE1CandidateCannotUseTrashRestore() = runTest {
        val f = Fixture()
        f.addCandidate(tier = EvidenceTier.E3_SURVIVING_COPY)
        f.trashedState[f.locator] = 1

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        assertEquals(
            FailureReason.RESTORATION_UNAVAILABLE,
            report.items.single().failureReason,
        )
        assertTrue(f.consentCalls.isEmpty())
    }

    @Test
    fun pre30SdkNeverRestoresViaTrash() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1

        val report = f.service(sdkInt = { 29 })
            .restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        assertEquals(
            FailureReason.RESTORATION_UNAVAILABLE,
            report.items.single().failureReason,
        )
        assertTrue(f.consentCalls.isEmpty())
    }

    @Test
    fun ineligibleCandidateIsSkippedByRevalidator() = runTest {
        val f = Fixture()
        f.addCandidate(eligibility = RestorationEligibility.INELIGIBLE)
        f.trashedState[f.locator] = 1

        val report = f.service().restore(RestoreRequest("session-1", listOf("e1:primary:1")))

        assertEquals(RestorationStatus.SKIPPED, report.items.single().status)
        assertTrue(f.consentCalls.isEmpty())
    }

    @Test
    fun duplicateIdsInRequestProduceSingleResult() = runTest {
        val f = Fixture()
        f.addCandidate()
        f.trashedState[f.locator] = 1

        val report = f.service().restore(
            RestoreRequest("session-1", listOf("e1:primary:1", "e1:primary:1")),
        )

        assertEquals(1, report.items.size)
        assertEquals(1, report.restoredCount)
    }

    @Test
    fun largeRequestsAreChunkedBelowProviderLimit() = runTest {
        val f = Fixture()
        val total = 1005
        val ids = (1..total).map { i ->
            val loc = "content://media/external/images/media/$i"
            f.addCandidate(
                id = "e1:primary:$i",
                candidateLocator = loc,
                sha256 = "%064x".format(i),
            )
            f.trashedState[loc] = 1
            "e1:primary:$i"
        }
        f.validationForCall = { _, locator ->
            val id = locator.substringAfterLast('/').toInt()
            ContentValidation(
                status = ValidationStatus.VALID,
                format = ImageFormat.JPEG,
                widthPx = 4000,
                heightPx = 3000,
                sizeBytes = 2_000_000L,
                sha256 = "%064x".format(id),
            )
        }

        val report = f.service().restore(RestoreRequest("session-1", ids))

        assertEquals(total, report.restoredCount)
        assertEquals(2, f.consentCalls.size)
        assertEquals(1000, f.consentCalls[0].size)
        assertEquals(5, f.consentCalls[1].size)
        assertEquals(total, f.counters.snapshot().verifiedCount)
    }
}
