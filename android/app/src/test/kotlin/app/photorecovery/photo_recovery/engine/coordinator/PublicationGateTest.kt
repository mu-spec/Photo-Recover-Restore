package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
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

    /** Default context: fixture source "src-a" emitting in a photo scan. */
    private fun context(
        emitting: String = "src-a",
        registered: Set<String> = setOf(emitting),
        permitted: Set<FileCategory> = setOf(FileCategory.PHOTO),
    ) = PublicationContext(
        sessionId = session,
        emittingSourceId = emitting,
        registeredSourceIds = registered,
        permittedCategories = permitted,
    )

    private fun trashContext() = context(emitting = "mediastore_trash")

    private fun accepted(
        candidate: RecoveryCandidate,
        ctx: PublicationContext = context(),
    ): RecoveryCandidate {
        val verdict = PublicationGate.evaluate(candidate, ctx)
        assertTrue("expected Accepted, was $verdict", verdict is PublicationVerdict.Accepted)
        return (verdict as PublicationVerdict.Accepted).candidate
    }

    private fun rejected(
        candidate: RecoveryCandidate,
        reason: PublicationRejection,
        ctx: PublicationContext = context(),
    ) {
        assertEquals(
            PublicationVerdict.Rejected(reason),
            PublicationGate.evaluate(candidate, ctx),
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
                sourceId = "mediastore_trash",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            trashContext(),
        )
        assertEquals(RestorationEligibility.ELIGIBLE, out.restorationEligibility)
    }

    @Test
    fun deferredHashE1TrashIsAcceptedWithoutFabricatedHash() {
        // T-34: legitimate large trashed files publish with the hash
        // honestly deferred (state DEFERRED, no stored fingerprint).
        accepted(
            base().copy(
                sourceId = "mediastore_trash",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                sha256 = null,
                hashVerificationState = HashVerificationState.DEFERRED,
            ),
            trashContext(),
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
                sourceId = "mediastore_trash",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                sha256 = null,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            trashContext(),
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

    // -- Source/scope binding (§1 integrity corrections) ---------------------------

    @Test
    fun coherentE1ClaimFromWalkSourceIsRejected() {
        // Perfectly coherent fields establish nothing: only a genuine
        // system-trash source may assert E1.
        rejected(
            base().copy(
                sourceId = "hidden_survivor_walk_images",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            context(emitting = "hidden_survivor_walk_images"),
        )
    }

    @Test
    fun e2ClaimIsUnavailableToEverySource() {
        rejected(
            base().copy(
                sourceId = "mediastore_trash",
                evidenceTier = EvidenceTier.E2_OEM_BIN,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            trashContext(),
        )
    }

    @Test
    fun sourceIdentityMismatchIsRejected() {
        rejected(
            base(),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            context(emitting = "src-b", registered = setOf("src-a", "src-b")),
        )
    }

    @Test
    fun unregisteredEmittingSourceIsRejected() {
        rejected(
            base().copy(sourceId = "ghost"),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            context(emitting = "ghost", registered = setOf("src-a")),
        )
    }

    @Test
    fun scopeViolationIsRejected() {
        rejected(
            base().copy(category = FileCategory.VIDEO),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            context(permitted = setOf(FileCategory.PHOTO)),
        )
        // The same candidate publishes inside a video-permitted scan.
        accepted(
            base().copy(category = FileCategory.VIDEO),
            context(permitted = setOf(FileCategory.PHOTO, FileCategory.VIDEO)),
        )
    }

    @Test
    fun locatorKindMismatchIsRejected() {
        rejected(
            base().copy(locatorUri = "/sdcard/DCIM/photo.jpg"),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
        rejected(
            TestFixtures.candidate(
                locatorKind = LocatorKind.FILE_PATH,
                locatorUri = "content://media/external/images/media/1",
                validationStatus = ValidationStatus.VALID,
            ),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun photoWithoutMeasuredDimensionsIsRejected() {
        rejected(
            base().copy(widthPx = null, heightPx = null),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    @Test
    fun validWithoutFormatOrHashIsRejected() {
        rejected(
            base().copy(sha256 = null),
            PublicationRejection.INSUFFICIENT_PROVENANCE,
        )
    }

    // -- Handler-bound eligibility (§7/§8) ------------------------------------------

    @Test
    fun filesTrashDiscoveryStaysIneligible() {
        // E1 entitlement without a restoration handler: publishable as
        // verified-deleted discovery, never offered for restore.
        val out = accepted(
            base().copy(
                sourceId = "mediastore_trash_documents",
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                hashVerificationState = HashVerificationState.VERIFIED,
            ),
            context(emitting = "mediastore_trash_documents"),
        )
        assertEquals(RestorationEligibility.INELIGIBLE, out.restorationEligibility)
    }

    @Test
    fun validEncryptedClaimIsRejectedNeverPresentedAsValidated() {
        // §7: VALID + encrypted is a contradiction — the bytes were
        // never readable, hence never validated. Rejected outright,
        // even from the genuine trash handler source.
        val contradictory = base().copy(
            sourceId = "mediastore_trash",
            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
            recoveryClass = RecoveryClass.VERIFIED_DELETED,
            hashVerificationState = HashVerificationState.VERIFIED,
            encrypted = true,
        )
        rejected(
            contradictory,
            PublicationRejection.INSUFFICIENT_PROVENANCE,
            trashContext(),
        )
        // The honest form — UNSUPPORTED_FORMAT + encrypted — publishes
        // as an identified-but-unreadable record, restore-ineligible.
        val out = accepted(
            contradictory.copy(
                validationStatus = ValidationStatus.UNSUPPORTED_FORMAT,
            ),
            trashContext(),
        )
        assertEquals(RestorationEligibility.INELIGIBLE, out.restorationEligibility)
    }
}
