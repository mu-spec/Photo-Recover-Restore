package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Phase 1 [InvariantCandidateValidator] + [ConservativeCandidateClassifier]:
 * session agreement, and the locked evidence-preservation rule — an
 * identical active copy never erases E1/E2 deletion evidence.
 */
class CandidateContractsTest {

    private val validator = InvariantCandidateValidator()
    private val classifier = ConservativeCandidateClassifier()

    private fun validCandidate(
        evidenceTier: EvidenceTier = EvidenceTier.E3_SURVIVING_COPY,
        recoveryClass: RecoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
        sha256: String? = TestFixtures.VALID_SHA256,
        locatorUri: String? = "content://media/external/images/media/1",
    ) = TestFixtures.candidate(
        evidenceTier = evidenceTier,
        recoveryClass = recoveryClass,
        sha256 = sha256,
        locatorUri = locatorUri,
        validationStatus = ValidationStatus.VALID,
    )

    // -- validator --------------------------------------------------------------

    @Test
    fun validatorRejectsSessionMismatchAsStaleCandidate() {
        val candidate = TestFixtures.candidate(sessionId = "session-1")
        val outcome = validator.validate(
            candidate,
            ValidationContext(sessionId = "session-OTHER"),
        )
        assertEquals(ValidationStatus.INVALID_STRUCTURE, outcome.status)
        assertEquals(FailureReason.STALE_CANDIDATE, outcome.failureReason)
    }

    @Test
    fun validatorAcceptsPendingCandidateInMatchingSession() {
        val candidate = TestFixtures.candidate(sessionId = "session-1")
        val outcome = validator.validate(
            candidate,
            ValidationContext(sessionId = "session-1"),
        )
        assertEquals(ValidationStatus.VALID, outcome.status)
        assertEquals(true, outcome.isValid)
    }

    @Test
    fun validatorPassesThroughEstablishedNonPendingStatus() {
        val candidate = TestFixtures.candidate(
            validationStatus = ValidationStatus.DECODE_FAILED,
            failureReason = FailureReason.DECODE_FAILED,
        )
        val outcome = validator.validate(
            candidate,
            ValidationContext(sessionId = candidate.sessionId),
        )
        assertEquals(ValidationStatus.DECODE_FAILED, outcome.status)
        assertEquals(FailureReason.DECODE_FAILED, outcome.failureReason)
    }

    // -- classifier: evidence preservation ---------------------------------------

    @Test
    fun e1EvidencePreservedWhenIdenticalActiveCopyExists() {
        val classified = classifier.classify(
            validCandidate(
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
            ),
            ClassificationContext(
                activeSha256Hashes = setOf(TestFixtures.VALID_SHA256),
            ),
        )
        assertEquals(RecoveryClass.VERIFIED_DELETED, classified.recoveryClass)
        assertEquals(EvidenceTier.E1_MEDIA_STORE_TRASHED, classified.evidenceTier)
        assertEquals(
            ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS,
            classified.existingMediaRelationship,
        )
        assertEquals(
            RestorationEligibility.ELIGIBLE_REDUNDANT,
            classified.restorationEligibility,
        )
    }

    @Test
    fun e2EvidencePreservedViaLocatorMatch() {
        val classified = classifier.classify(
            validCandidate(
                evidenceTier = EvidenceTier.E2_OEM_BIN,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
            ),
            ClassificationContext(
                activeLocatorUris = setOf("content://media/external/images/media/1"),
            ),
        )
        assertEquals(RecoveryClass.VERIFIED_DELETED, classified.recoveryClass)
        assertEquals(EvidenceTier.E2_OEM_BIN, classified.evidenceTier)
        assertEquals(
            RestorationEligibility.ELIGIBLE_REDUNDANT,
            classified.restorationEligibility,
        )
    }

    @Test
    fun assertedDeletedClassAloneIsNotDeletionEvidence() {
        // Phase 7 (§16/§18): a source merely ASSERTING the
        // VERIFIED_DELETED class (tier below E1/E2) must not preserve
        // deleted status for an active-identical copy — only genuine
        // E1/E2 tier evidence does. The publication gate is the
        // backstop; the classifier must not launder the assertion.
        val classified = classifier.classify(
            validCandidate(
                evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
            ),
            ClassificationContext(
                activeSha256Hashes = setOf(TestFixtures.VALID_SHA256),
            ),
        )
        assertEquals(RecoveryClass.EXISTING_MEDIA, classified.recoveryClass)
        assertEquals(
            RestorationEligibility.INELIGIBLE,
            classified.restorationEligibility,
        )
    }

    @Test
    fun nonEvidenceIdenticalCopyIsExistingMedia() {
        val classified = classifier.classify(
            validCandidate(
                evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
                recoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
            ),
            ClassificationContext(
                activeSha256Hashes = setOf(TestFixtures.VALID_SHA256),
            ),
        )
        assertEquals(RecoveryClass.EXISTING_MEDIA, classified.recoveryClass)
        assertEquals(
            ExistingMediaRelationship.IS_ACTIVE_MEDIA,
            classified.existingMediaRelationship,
        )
        assertEquals(
            RestorationEligibility.INELIGIBLE,
            classified.restorationEligibility,
        )
        // Evidence is not upgraded or downgraded by the relationship rule.
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, classified.evidenceTier)
    }

    @Test
    fun invalidCandidateLabelledInvalidOrIrrelevant() {
        val candidate = TestFixtures.candidate(
            validationStatus = ValidationStatus.DECODE_FAILED,
            failureReason = FailureReason.DECODE_FAILED,
        )
        val classified = classifier.classify(candidate, ClassificationContext())
        assertEquals(RecoveryClass.INVALID_OR_IRRELEVANT, classified.recoveryClass)
        assertEquals(
            RestorationEligibility.INELIGIBLE,
            classified.restorationEligibility,
        )
    }

    @Test
    fun classifierNeverUpgradesEvidence() {
        // No active-gallery match: the candidate passes through untouched —
        // classifier must not invent E1/E2 from anything (name/age/path).
        val candidate = validCandidate(
            evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
            recoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
        )
        val classified = classifier.classify(candidate, ClassificationContext())
        assertEquals(candidate, classified)
    }

    @Test
    fun differentShaIsNotIdentical() {
        val classified = classifier.classify(
            validCandidate(sha256 = TestFixtures.OTHER_SHA256),
            ClassificationContext(
                activeSha256Hashes = setOf(TestFixtures.VALID_SHA256),
            ),
        )
        assertEquals(RecoveryClass.POSSIBLE_SURVIVING_COPY, classified.recoveryClass)
        assertEquals(
            ExistingMediaRelationship.NONE,
            classified.existingMediaRelationship,
        )
    }

    @Test
    fun embeddedCandidateUnaffectedByLocatorAbsence() {
        val candidate = TestFixtures.candidate(
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "content://media/external/images/media/9",
            containerOffset = 0L,
            containerLength = 2048L,
            validationStatus = ValidationStatus.VALID,
        )
        val classified = classifier.classify(
            candidate,
            ClassificationContext(
                activeSha256Hashes = setOf(TestFixtures.OTHER_SHA256),
            ),
        )
        assertEquals(candidate, classified)
    }
}
