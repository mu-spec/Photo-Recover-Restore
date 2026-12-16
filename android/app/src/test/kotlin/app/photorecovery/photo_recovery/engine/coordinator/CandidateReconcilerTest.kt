package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Phase 7: centralized candidate identity reconciliation.
 *
 * Permanent semantics under test: physical sameness (namespaced locator
 * identity) is the ONLY basis for suppression; verified content equality
 * groups but never merges, suppresses or transfers evidence; identical
 * independently-deleted items are always preserved; stronger evidence
 * for the same proven artifact updates the retained row in place.
 */
class CandidateReconcilerTest {

    private lateinit var store: CandidateStore
    private lateinit var reconciler: CandidateReconciler

    @Before
    fun setUp() {
        store = CandidateStore()
        reconciler = CandidateReconciler(store) { it }
        reconciler.beginSession("session-1")
    }

    private fun candidate(
        candidateId: String = "cand-1",
        locatorUri: String? = "content://media/external/images/media/1",
        locatorKind: LocatorKind = LocatorKind.MEDIA_STORE_URI,
        hostLocatorUri: String? = null,
        containerOffset: Long? = null,
        containerLength: Long? = null,
        sha256: String? = TestFixtures.VALID_SHA256,
        hashState: HashVerificationState = HashVerificationState.VERIFIED,
        sizeBytes: Long? = 2_000_000L,
        evidenceTier: EvidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        recoveryClass: RecoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
        domain: SourceDomain = SourceDomain.GALLERY_CAMERA,
        eligibility: RestorationEligibility = RestorationEligibility.INELIGIBLE,
        sessionId: String = "session-1",
    ): RecoveryCandidate = TestFixtures.candidate(
        candidateId = candidateId,
        sessionId = sessionId,
        locatorUri = locatorUri,
        locatorKind = locatorKind,
        hostLocatorUri = hostLocatorUri,
        containerOffset = containerOffset,
        containerLength = containerLength,
        sha256 = sha256,
        hashVerificationState = hashState,
        sizeBytes = sizeBytes,
        evidenceTier = evidenceTier,
        recoveryClass = recoveryClass,
        domain = domain,
        restorationEligibility = eligibility,
        validationStatus = ValidationStatus.VALID,
    )

    private fun inserted(candidate: RecoveryCandidate): RecoveryCandidate {
        val outcome = reconciler.reconcile(candidate)
        assertTrue("expected Inserted, was $outcome", outcome is ReconciliationOutcome.Inserted)
        return (outcome as ReconciliationOutcome.Inserted).candidate
    }

    // -- physical deduplication -------------------------------------------------

    @Test
    fun sameRowRediscoveryIsSuppressedAsPhysicalDuplicate() {
        val first = candidate(candidateId = "cand-a")
        val again = candidate(candidateId = "cand-b") // same row URI
        inserted(first)
        val outcome = reconciler.reconcile(again)
        assertEquals(ReconciliationOutcome.SuppressedDuplicate, outcome)
        assertEquals(1, store.count("session-1"))
        assertEquals(1, reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed)
        assertEquals(0, reconciler.snapshot().candidateUpdates)
    }

    @Test
    fun collectionNamespacingKeepsPhotoAndVideoRow5Distinct() {
        // Photo id 5 and video id 5 (different collections) are distinct
        // physical items — never merged by numeric id similarity.
        inserted(candidate(candidateId = "photo-5"))
        inserted(
            candidate(
                candidateId = "video-5",
                locatorUri = "content://media/external/video/media/5",
            ),
        )
        assertEquals(2, store.count("session-1"))
    }

    @Test
    fun identicalTrashRowsAreBothPreservedAndGrouped() {
        // Release-critical (§7): two trash rows, identical bytes — both
        // candidates, both locators, both expiries, grouped only.
        val row1 = inserted(
            candidate(
                candidateId = "e1:images:primary:41",
                locatorUri = "content://media/external/images/media/41",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                eligibility = RestorationEligibility.ELIGIBLE,
            ),
        )
        val row2 = inserted(
            candidate(
                candidateId = "e1:images:primary:42",
                locatorUri = "content://media/external/images/media/42",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                eligibility = RestorationEligibility.ELIGIBLE,
            ),
        )
        assertEquals(2, store.count("session-1"))
        assertEquals("e1:images:primary:41", row1.candidateId)
        assertEquals("e1:images:primary:42", row2.candidateId)
        assertEquals(
            "sha256:${TestFixtures.VALID_SHA256.lowercase()}:2000000",
            row1.exactDuplicateGroupId,
        )
        assertEquals(row1.exactDuplicateGroupId, row2.exactDuplicateGroupId)
        assertEquals(0, reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed)
    }

    @Test
    fun crossPlaneUnprovenEquivalenceIsRetainedAndGrouped() {
        // Same bytes via MediaStore URI and via raw path: equivalence is
        // unproven at this layer, so BOTH publish, content-grouped.
        inserted(candidate(candidateId = "ms-copy"))
        val pathCopy = inserted(
            candidate(
                candidateId = "walk-copy",
                locatorUri = "/storage/emulated/0/DCIM/photo.jpg",
                locatorKind = LocatorKind.FILE_PATH,
            ),
        )
        assertEquals(2, store.count("session-1"))
        assertEquals(
            "sha256:${TestFixtures.VALID_SHA256.lowercase()}:2000000",
            pathCopy.exactDuplicateGroupId,
        )
    }

    // -- evidence merge (§16/§20) -------------------------------------------------

    @Test
    fun strongerEvidenceUpdatesRetainedRowInPlace() {
        val weak = candidate(
            candidateId = "walk-copy",
            evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
            recoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
        )
        inserted(weak)
        val strong = candidate(
            candidateId = "trash-copy",
            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
            recoveryClass = RecoveryClass.VERIFIED_DELETED,
            eligibility = RestorationEligibility.ELIGIBLE,
        )
        val outcome = reconciler.reconcile(strong)
        assertTrue("expected Updated, was $outcome", outcome is ReconciliationOutcome.Updated)
        val updated = (outcome as ReconciliationOutcome.Updated).candidate
        // Identity + order preserved; evidence upgraded to the proven
        // same-artifact E1 claim.
        assertEquals("walk-copy", updated.candidateId)
        assertEquals(EvidenceTier.E1_MEDIA_STORE_TRASHED, updated.evidenceTier)
        assertEquals(RestorationEligibility.ELIGIBLE, updated.restorationEligibility)
        assertEquals(1, store.count("session-1"))
        assertEquals(1, reconciler.snapshot().candidateUpdates)
        assertEquals(
            EvidenceTier.E1_MEDIA_STORE_TRASHED,
            store.find("session-1", "walk-copy")?.evidenceTier,
        )
    }

    @Test
    fun weakerRediscoveryNeverDowngradesRetainedEvidence() {
        inserted(
            candidate(
                candidateId = "trash-copy",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                eligibility = RestorationEligibility.ELIGIBLE,
            ),
        )
        val weak = candidate(candidateId = "walk-copy")
        assertEquals(
            ReconciliationOutcome.SuppressedDuplicate,
            reconciler.reconcile(weak),
        )
        assertEquals(
            EvidenceTier.E1_MEDIA_STORE_TRASHED,
            store.candidates("session-1").single().evidenceTier,
        )
    }

    @Test
    fun domainConflictOnSameArtifactIsCountedAndEvidencePreserved() {
        inserted(candidate(candidateId = "a", domain = SourceDomain.GALLERY_CAMERA))
        val conflicting = candidate(
            candidateId = "b",
            domain = SourceDomain.DOWNLOADS_SAVED,
        )
        reconciler.reconcile(conflicting)
        assertEquals(1, reconciler.snapshot().sourceDomainConflicts)
        assertEquals(
            SourceDomain.GALLERY_CAMERA,
            store.candidates("session-1").single().domain,
        )
    }

    // -- content grouping (§8/§9) --------------------------------------------------

    @Test
    fun deferredAndUnverifiedHashesNeverGroup() {
        val deferred = inserted(
            candidate(
                candidateId = "deferred",
                locatorUri = "content://media/external/images/media/51",
                sha256 = null,
                hashState = HashVerificationState.DEFERRED,
            ),
        )
        val unverified = inserted(
            candidate(
                candidateId = "unverified",
                locatorUri = "content://media/external/images/media/52",
                hashState = HashVerificationState.UNVERIFIED,
            ),
        )
        assertNull(deferred.exactDuplicateGroupId)
        assertNull(unverified.exactDuplicateGroupId)
        assertEquals(2, store.count("session-1"))
    }

    @Test
    fun verifiedGroupRequiresMeasuredSize() {
        val noSize = inserted(
            candidate(
                candidateId = "nosize",
                locatorUri = "content://media/external/images/media/53",
                sizeBytes = null,
            ),
        )
        assertNull(noSize.exactDuplicateGroupId)
    }

    @Test
    fun contentGroupIdIsCanonicalLowercaseHexWithSize() {
        val verified = candidate(sha256 = TestFixtures.VALID_SHA256)
        assertEquals(
            "sha256:${TestFixtures.VALID_SHA256.lowercase()}:2000000",
            CandidateReconciler.contentGroupId(verified),
        )
        assertNull(
            CandidateReconciler.contentGroupId(
                candidate(sha256 = null, hashState = HashVerificationState.VERIFIED),
            ),
        )
        assertNull(
            CandidateReconciler.contentGroupId(
                candidate(hashState = HashVerificationState.MISMATCH),
            ),
        )
    }

    // -- embedded artifacts (§11) ----------------------------------------------------

    private fun embedded(
        candidateId: String,
        offset: Long,
        length: Long = 5_000L,
        sha256: String? = TestFixtures.VALID_SHA256,
    ) = candidate(
        candidateId = candidateId,
        locatorUri = null,
        locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
        hostLocatorUri = "content://media/external/images/media/9",
        containerOffset = offset,
        containerLength = length,
        sha256 = sha256,
    )

    @Test
    fun sameEmbeddedRangeRediscoveryIsSuppressed() {
        inserted(embedded("carve-a", offset = 100L))
        assertEquals(
            ReconciliationOutcome.SuppressedDuplicate,
            reconciler.reconcile(embedded("carve-b", offset = 100L)),
        )
        assertEquals(1, store.count("session-1"))
    }

    @Test
    fun byteIdenticalImagesAtDifferentOffsetsAreBothPreserved() {
        inserted(embedded("carve-a", offset = 100L))
        inserted(embedded("carve-b", offset = 9_000L))
        assertEquals(2, store.count("session-1"))
        val rows = store.candidates("session-1")
        assertEquals(100L, rows[0].containerOffset)
        assertEquals(9_000L, rows[1].containerOffset)
        // Same verified content: grouped, never merged.
        assertEquals(rows[0].exactDuplicateGroupId, rows[1].exactDuplicateGroupId)
    }

    // -- identity fallbacks, sessions, concurrency ----------------------------------

    @Test
    fun unresolvedPhysicalIdentityIsCountedNotInvented() {
        // EXIF host provenance is valid without a measured range, but it does
        // not prove which bytes are the thumbnail. Equal host locators alone
        // must not cause suppression or evidence transfer.
        val first = inserted(
            candidate(
                candidateId = "orphan-a",
                locatorUri = null,
                locatorKind = LocatorKind.EXIF_THUMBNAIL_OF_HOST,
                hostLocatorUri = "content://media/external/images/media/91",
                containerOffset = null,
                containerLength = null,
                sizeBytes = null,
            ),
        )
        val second = inserted(
            candidate(
                candidateId = "orphan-b",
                locatorUri = null,
                locatorKind = LocatorKind.EXIF_THUMBNAIL_OF_HOST,
                hostLocatorUri = "content://media/external/images/media/91",
                containerOffset = null,
                containerLength = null,
                sizeBytes = null,
            ),
        )
        assertEquals("orphan-a", first.candidateId)
        assertEquals("orphan-b", second.candidateId)
        assertEquals(2, store.count("session-1"))
        assertEquals(2, reconciler.snapshot().unresolvedIdentityRelationships)
        assertEquals(0, reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed)
    }

    @Test
    fun candidatesWithoutRequiredLocatorsAreRejectedBeforeReconciliation() {
        val error = org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            candidate(candidateId = "invalid-orphan", locatorUri = null)
        }
        assertTrue(error.message!!.contains("locatorUri is required"))
        assertEquals(0, store.count("session-1"))
        assertEquals(0, reconciler.snapshot().unresolvedIdentityRelationships)
    }

    @Test
    fun staleSessionCandidateNeverMutatesActiveSession() {
        val outcome = reconciler.reconcile(
            candidate(candidateId = "stale", sessionId = "session-OLD"),
        )
        assertEquals(ReconciliationOutcome.SuppressedDuplicate, outcome)
        assertEquals(0, store.count("session-1"))
        assertEquals(0, reconciler.snapshot().validatedDiscoveries)
    }

    @Test
    fun newSessionResetsIdentityState() {
        inserted(candidate(candidateId = "first"))
        reconciler.beginSession("session-2")
        val second = candidate(candidateId = "second", sessionId = "session-2")
        val outcome = reconciler.reconcile(second)
        assertTrue(outcome is ReconciliationOutcome.Inserted)
        assertEquals(1, store.count("session-2"))
        assertEquals(0, reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed)
    }

    @Test
    fun concurrentDuplicatePublicationYieldsExactlyOneRow() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val outcomes = java.util.Collections.synchronizedList(mutableListOf<ReconciliationOutcome>())
        val template = candidate(candidateId = "race")
        repeat(40) { i ->
            pool.execute {
                start.await()
                outcomes += reconciler.reconcile(
                    template.copy(candidateId = "race-$i"),
                )
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(1, store.count("session-1"))
        assertEquals(
            1,
            outcomes.count { it is ReconciliationOutcome.Inserted },
        )
        assertEquals(
            39,
            reconciler.snapshot().repeatedPhysicalDiscoveriesSuppressed,
        )
    }

    @Test
    fun rawAndValidatedCountersTrackPresentations() {
        reconciler.recordRawDiscovery()
        reconciler.recordRawDiscovery()
        inserted(candidate(candidateId = "one"))
        reconciler.reconcile(candidate(candidateId = "dup"))
        val snapshot = reconciler.snapshot()
        assertEquals(2, snapshot.rawDiscoveries)
        assertEquals(2, snapshot.validatedDiscoveries)
    }
}
