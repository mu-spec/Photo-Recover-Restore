package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6: the centralized [PublicationGate] is the single authoritative
 * layer between a source's claim and customer-facing results.
 *
 * Fixture defaults ([TestFixtures.candidate]) describe a coherent E3
 * surviving copy in session "session-1" whose validation status starts
 * PENDING; each test pins the field(s) it exercises. The gate never
 * upgrades evidence — it accepts genuine claims, demotes dishonest
 * eligibility/grouping, and rejects incoherent or fake claims with a
 * precise structured reason (§16).
 */
class PublicationGateTest {

    private val session = "session-1"

    private fun base(): RecoveryCandidate = TestFixtures.candidate(
        validationStatus = ValidationStatus.VALID,
    )

    private fun accepted(candidate: RecoveryCandidate): RecoveryCandidate {
        val verdict = PublicationGate.evaluate(candidate, session)
        assertTrue("expected Accepted, was $verdict", verdict is PublicationVerdict.Accepted)
        return (verdict as PublicationVerdict.Accepted).candidate
    }

    private fun rejected(candidate: RecoveryCandidate, reason: PublicationRejection) {
        assertEquals(
            PublicationVerdict.Rejected(reason),
            PublicationGate.evaluate(candidate, session),
        )
    }

    // -- accepted genuine claims ------------------------------------------------

    @Test
    fun genuineSurvivingCopyIsAcceptedAndRestoreDemoted() {
        // E3 copies have no established restore handler in this build:
        // an ELIGIBLE claim on one is demoted, never published as-is.
        val out = accepted(base())
        assertEquals(RestorationEligibility.INELIGIBLE, out.restorationEligibility)
    }

    @Test
    fun genuineE1TrashWithVerifiedHashIsAcceptedAsRestorable() {
        val out = accepted(
            base().copy(
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
        )
        assertEquals(RestorationEligibility.ELIGIBLE, out.restorationEligibility)
    }

    @Test
    fun deferredHashE1TrashIsAcceptedWithoutFabricatedHash() {
        // T-34: legitimate large trashed files publish with the hash
        // honestly deferred (state DEFERRED, no stored fingerprint).
        accepted(
            base().copy(
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                sha256 = null,
                hashVerificationState = HashVerificationState.DEFERRED,
            ),
        )
    }

    @Test
    fun genuineThumbnailArtifactIsAccepted() {
        accepted(
            base().copy(
                evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
                recoveryClass = RecoveryClass.CACHED_OR_THUMBNAIL,
            ),
        )
    }

    @Test
    fun encryptedStructureIsAcceptedAsIdentifiedRecord() {
        // UNSUPPORTED_FORMAT + encrypted: the validated identity is
        // genuine; content stays unpreviewable, restore ineligible.
        accepted(
            base().copy(
                validationStatus = ValidationStatus.UNSUPPORTED_FORMAT,
                encrypted = true,
            ),
        )
    }

    @Test
    fun embeddedArtifactWithExactRangeVerifiedHashIsAccepted() {
        accepted(
            TestFixtures.candidate(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = "content://media/external/images/media/7",
                containerOffset = 100L,
                containerLength = 5_000L,
                validationStatus = ValidationStatus.VALID,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
        )
    }

    @Test
    fun unverifiedHashGroupsNothing() {
        // §13: exact-content grouping is keyed only by a verified full
        // hash; the group id is stripped, the candidate still publishes.
        val out = accepted(
            base().copy(exactDuplicateGroupId = "sha256:" + TestFixtures.VALID_SHA256),
        )
        assertEquals(null, out.exactDuplicateGroupId)
    }

    // -- freshness (§14) ----------------------------------------------------------

    @Test
    fun foreignSessionCandidateIsStale() {
        rejected(
            base().copy(sessionId = "another-session"),
            PublicationRejection.STALE_CANDIDATE,
        )
    }

    @Test
    fun hashMismatchOutcomeIsStaleNotInvalidStructure() {
        rejected(
            base().copy(
                validationStatus = ValidationStatus.INVALID_STRUCTURE,
                failureReason = FailureReason.HASH_MISMATCH,
            ),
            PublicationRejection.STALE_CANDIDATE,
        )
    }

    @Test
    fun mismatchHashStateIsStale() {
        rejected(
            base().copy(hashVerificationState = HashVerificationState.MISMATCH),
            PublicationRejection.STALE_CANDIDATE,
        )
    }

    // -- structural outcomes (§16) -----------------------------------------------

    @Test
    fun pendingCandidateIsNotPublishable() {
        rejected(
            TestFixtures.candidate(),
            PublicationRejection.INVALID_STRUCTURE,
        )
    }

    @Test
    fun decodeFailureTruncationAndUnsupportedAreRejected() {
        rejected(
            base().copy(validationStatus = ValidationStatus.DECODE_FAILED),
            PublicationRejection.DECODE_FAILED,
        )
        rejected(
            base().copy(validationStatus = ValidationStatus.TRUNCATED),
            PublicationRejection.TRUNCATED,
        )
        rejected(
            base().copy(validationStatus = ValidationStatus.UNSUPPORTED_FORMAT),
            PublicationRejection.UNSUPPORTED_FORMAT,
        )
        rejected(
            base().copy(
                validationStatus = ValidationStatus.INVALID_STRUCTURE,
                failureReason = FailureReason.INVALID_IMAGE,
            ),
            PublicationRejection.INVALID_STRUCTURE,
        )
    }

    @Test
    fun zeroMeasuredSizeIsRejected() {
        rejected(base().copy(sizeBytes = 0L), PublicationRejection.INVALID_STRUCTURE)
    }

    // -- ordinary existing files and inaccessible content (§5/§7) ----------------

    @Test
    fun existingMediaClassIsExcluded() {
        rejected(
            base().copy(recoveryClass = RecoveryClass.EXISTING_MEDIA),
            PublicationRejection.EXISTING_MEDIA,
        )
    }

    @Test
    fun invalidClassIsExcluded() {
        rejected(
            base().copy(recoveryClass = RecoveryClass.INVALID_OR_IRRELEVANT),
            PublicationRejection.INVALID_STRUCTURE,
        )
    }

    @Test
    fun inaccessibleCandidateIsExcluded() {
        rejected(
            base().copy(accessibility = CandidateAccessibility.INACCESSIBLE),
            PublicationRejection.INACCESSIBLE,
        )
    }

    // -- evidence coherence (§5/§6) ----------------------------------------------

    @Test
    fun verifiedDeletedWithoutSystemTrashEvidenceIsRejected() {
        // A class name or a folder name must never establish deletion:
        // VERIFIED_DELETED demands E1/E2 tier support.
        rejected(
            base().copy(recoveryClass = RecoveryClass.VERIFIED_DELETED),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
        rejected(
            base().copy(
                evidenceTier = EvidenceTier.NONE,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun survivingCopyWithTrashTierIsIncoherent() {
        rejected(
            base().copy(evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun thumbnailClassWithSurvivingTierIsIncoherent() {
        rejected(
            base().copy(recoveryClass = RecoveryClass.CACHED_OR_THUMBNAIL),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    // -- hash coherence (§13) ------------------------------------------------------

    @Test
    fun verifiedStateWithoutHashIsRejected() {
        rejected(
            base().copy(
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                sha256 = null,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun deferredStateWithStoredHashIsRejected() {
        // A stored fingerprint beside DEFERRED would present a partial
        // or unverified value as the candidate's complete SHA-256.
        rejected(
            base().copy(hashVerificationState = HashVerificationState.DEFERRED),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun embeddedWithoutVerifiedHashIsRejected() {
        rejected(
            TestFixtures.candidate(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = "content://media/external/images/media/7",
                containerOffset = 100L,
                containerLength = 5_000L,
                validationStatus = ValidationStatus.VALID,
                hashVerificationState = HashVerificationState.UNVERIFIED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    // -- format identity (§8–§10) ----------------------------------------------------

    @Test
    fun mimeTypeMustMatchValidatedFormat() {
        rejected(
            base().copy(fileFormat = FileFormat.JPEG, mimeType = "image/png"),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
        accepted(base().copy(fileFormat = FileFormat.JPEG, mimeType = "image/jpeg"))
    }
}
