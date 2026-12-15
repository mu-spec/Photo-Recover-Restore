package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus

/**
 * Candidate validation + classification contracts (architecture §6).
 *
 * Phase 1 ships conservative default implementations: invariant validation
 * and the existing-media relationship rules. Full structural/decode
 * validation arrives in Phase 4 and the complete classifier in Phase 6 —
 * implementations plug in behind these same interfaces without coordinator
 * changes.
 */
interface CandidateValidator {
    fun validate(candidate: RecoveryCandidate, context: ValidationContext): ValidationOutcome
}

data class ValidationContext(
    val sessionId: String,
)

data class ValidationOutcome(
    val status: ValidationStatus,
    val failureReason: FailureReason = FailureReason.NONE,
) {
    val isValid: Boolean
        get() = status == ValidationStatus.VALID
}

interface CandidateClassifier {
    fun classify(candidate: RecoveryCandidate, context: ClassificationContext): RecoveryCandidate
}

/**
 * Facts about the user's *active* gallery used for the existing-media
 * relationship. Phase 1 passes empty sets (the active index is built in
 * Phases 6–7); the relationship rules below already implement the locked
 * evidence-preservation semantics for when those sets are populated.
 */
data class ClassificationContext(
    val activeSha256Hashes: Set<String> = emptySet(),
    val activeLocatorUris: Set<String> = emptySet(),
)

/**
 * Phase 1 validator: enforces model invariants that construction alone
 * cannot decide (accessibility vs locator agreement, session agreement).
 * Structural image validation is Phase 4's parser pipeline behind the same
 * interface.
 */
class InvariantCandidateValidator : CandidateValidator {

    override fun validate(
        candidate: RecoveryCandidate,
        context: ValidationContext,
    ): ValidationOutcome {
        if (candidate.sessionId != context.sessionId) {
            return ValidationOutcome(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.STALE_CANDIDATE,
            )
        }
        if (candidate.accessibility == CandidateAccessibility.ACCESSIBLE &&
            candidate.locatorUri.isNullOrBlank() &&
            candidate.hostLocatorUri.isNullOrBlank()
        ) {
            return ValidationOutcome(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.INVALID_IMAGE,
            )
        }
        return if (candidate.validationStatus == ValidationStatus.PENDING) {
            ValidationOutcome(ValidationStatus.VALID)
        } else {
            ValidationOutcome(candidate.validationStatus, candidate.failureReason)
        }
    }
}

/**
 * Conservative classifier applying the locked existing-media rules:
 *
 *  - A candidate identical (SHA-256 or locator) to active gallery media:
 *    - with E1/E2 deletion *tier* evidence -> **keeps** VERIFIED_DELETED class,
 *      flagged [ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS] with
 *      ELIGIBLE_REDUNDANT restoration. Genuine deletion evidence is never
 *      erased because a copy survives in the gallery, and such items are
 *      excluded from "newly recovered" counts by consumers.
 *    - otherwise -> EXISTING_MEDIA (excluded; it is the gallery photo seen
 *      through another path). Phase 7 (§16/§18): an asserted
 *      VERIFIED_DELETED recovery *class* alone is never deletion
 *      evidence — only the E1/E2 tier (itself source-bound by the
 *      publication gate) preserves deleted status. Evidence is never
 *      transferred between distinct artifacts, however identical
 *      their bytes.
 *  - Invalid candidates are labelled INVALID_OR_IRRELEVANT.
 *  - Everything else keeps its source-asserted class/evidence untouched.
 *    (Sources assert evidence; this classifier never *upgrades* evidence —
 *    hidden location/age/name can never become E1/E2 here.)
 */
class ConservativeCandidateClassifier : CandidateClassifier {

    override fun classify(
        candidate: RecoveryCandidate,
        context: ClassificationContext,
    ): RecoveryCandidate {
        if (candidate.validationStatus != ValidationStatus.VALID) {
            return candidate.copy(
                recoveryClass = RecoveryClass.INVALID_OR_IRRELEVANT,
                restorationEligibility = RestorationEligibility.INELIGIBLE,
            )
        }
        val identicalToActive =
            (candidate.sha256 != null && candidate.sha256 in context.activeSha256Hashes) ||
                (candidate.locatorUri != null &&
                    candidate.locatorUri in context.activeLocatorUris)
        if (!identicalToActive) return candidate

        val hasDeletionEvidence = candidate.evidenceTier == EvidenceTier.E1_MEDIA_STORE_TRASHED ||
            candidate.evidenceTier == EvidenceTier.E2_OEM_BIN
        return if (hasDeletionEvidence) {
            candidate.copy(
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                existingMediaRelationship =
                ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS,
                restorationEligibility = RestorationEligibility.ELIGIBLE_REDUNDANT,
            )
        } else {
            candidate.copy(
                recoveryClass = RecoveryClass.EXISTING_MEDIA,
                existingMediaRelationship = ExistingMediaRelationship.IS_ACTIVE_MEDIA,
                restorationEligibility = RestorationEligibility.INELIGIBLE,
            )
        }
    }
}
