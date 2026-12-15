package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus

/**
 * Why the centralized publication gate rejected a candidate (§16).
 * Outcomes map 1:1 onto the structured diagnostics counters; validation
 * outcomes reuse the existing [ValidationStatus] vocabulary.
 */
enum class PublicationRejection {
    /** Session mismatch or hash mismatch: identity/content changed. */
    STALE_CANDIDATE,

    INVALID_STRUCTURE,
    DECODE_FAILED,
    TRUNCATED,
    UNSUPPORTED_FORMAT,
    INACCESSIBLE,
    EXISTING_MEDIA,

    /**
     * Asserted evidence tier, recovery class, hash state or format/MIME
     * identity disagree with each other: the source's own claim cannot
     * honestly support customer-facing publication.
     */
    INSUFFICIENT_PROVENANCE,
}

/** Authoritative verdict of [PublicationGate] for one emitted candidate. */
sealed interface PublicationVerdict {
    /** Publishable. [candidate] may be an honesty-demoted copy. */
    data class Accepted(val candidate: RecoveryCandidate) : PublicationVerdict

    /** Must not reach the candidate store or customer-facing results. */
    data class Rejected(val reason: PublicationRejection) : PublicationVerdict
}

/**
 * Centralized anti-fake publication gate (Phase 6 §4): the single
 * authoritative layer every recovery source passes through — after
 * content validation and classification, before the candidate store —
 * so no source's own claim can bypass common publication rules.
 *
 * The gate is pure field logic over already-produced validation
 * evidence: it performs no I/O, no re-hashing and no re-decoding
 * (§4: trustworthy evidence is never recomputed). It independently
 * evaluates session freshness (§14), validation outcome, recovery
 * class, accessibility, evidence-tier coherence (§5), hash-state
 * coherence (§13), embedded-range identity (§12), format/MIME identity
 * (§8–§10) and restoration-eligibility coherence (§18).
 *
 * Gate verdicts are refusals or *demotions only* — the gate never
 * upgrades evidence, class, hash state or eligibility. Ordinary
 * existing files (§7) and invalid/inaccessible content never reach
 * customer-facing results through this layer, while genuinely
 * trashed items keep their evidence even when an identical active
 * copy exists (the classifier preserves that relationship upstream).
 */
object PublicationGate {

    fun evaluate(candidate: RecoveryCandidate, sessionId: String): PublicationVerdict {
        fun reject(reason: PublicationRejection): PublicationVerdict =
            PublicationVerdict.Rejected(reason)

        // Freshness anchor (§14): validation evidence produced for a
        // different session must never authorize this session's results.
        if (candidate.sessionId != sessionId) {
            return reject(PublicationRejection.STALE_CANDIDATE)
        }

        // Structural/decode outcome (§16). Encrypted structures keep an
        // honest validated identity (UNSUPPORTED_FORMAT + encrypted):
        // they may publish as identified-but-unrestorable/unpreviewable
        // records, never as readable content. Any other non-VALID
        // outcome is not a customer-facing recovery result (§5).
        when (candidate.validationStatus) {
            ValidationStatus.VALID -> Unit
            ValidationStatus.DECODE_FAILED ->
                return reject(PublicationRejection.DECODE_FAILED)
            ValidationStatus.TRUNCATED ->
                return reject(PublicationRejection.TRUNCATED)
            ValidationStatus.INVALID_STRUCTURE ->
                return reject(
                    if (candidate.failureReason == FailureReason.STALE_CANDIDATE ||
                        candidate.failureReason == FailureReason.HASH_MISMATCH
                    ) {
                        PublicationRejection.STALE_CANDIDATE
                    } else {
                        PublicationRejection.INVALID_STRUCTURE
                    },
                )
            ValidationStatus.UNSUPPORTED_FORMAT ->
                if (!candidate.encrypted) {
                    return reject(PublicationRejection.UNSUPPORTED_FORMAT)
                }
            ValidationStatus.PENDING ->
                return reject(PublicationRejection.INVALID_STRUCTURE)
        }

        // Recovery class (§5/§7): existing media and invalid/irrelevant
        // labels are exclusions, not results.
        when (candidate.recoveryClass) {
            RecoveryClass.EXISTING_MEDIA ->
                return reject(PublicationRejection.EXISTING_MEDIA)
            RecoveryClass.INVALID_OR_IRRELEVANT ->
                return reject(PublicationRejection.INVALID_STRUCTURE)
            RecoveryClass.VERIFIED_DELETED,
            RecoveryClass.POSSIBLE_SURVIVING_COPY,
            RecoveryClass.CACHED_OR_THUMBNAIL -> Unit
        }

        // Inaccessible content is never a customer-facing result (§5):
        // previews/restoration revalidate access later, but discovery
        // must already have proven the bytes reachable.
        if (candidate.accessibility != CandidateAccessibility.ACCESSIBLE) {
            return reject(PublicationRejection.INACCESSIBLE)
        }

        // Evidence coherence (§5/§6): the asserted recovery class must
        // be supported by the asserted evidence tier. Verified-deleted
        // requires genuine E1/E2 system evidence; a surviving copy is
        // E3 at most; cache/thumbnail quality is E4. Incoherent claims
        // are rejected — never repaired upward. (E2 publishes only
        // when a source genuinely establishes OEM-bin evidence; no
        // current source emits it, and the tier remains reserved.)
        val tier = candidate.evidenceTier
        val coherent = when (candidate.recoveryClass) {
            RecoveryClass.VERIFIED_DELETED ->
                tier == EvidenceTier.E1_MEDIA_STORE_TRASHED ||
                    tier == EvidenceTier.E2_OEM_BIN
            RecoveryClass.POSSIBLE_SURVIVING_COPY ->
                tier == EvidenceTier.E3_SURVIVING_COPY
            RecoveryClass.CACHED_OR_THUMBNAIL ->
                tier == EvidenceTier.E4_THUMBNAIL_QUALITY
            RecoveryClass.EXISTING_MEDIA,
            RecoveryClass.INVALID_OR_IRRELEVANT -> false
        }
        if (!coherent) return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)

        // Hash coherence (§13): VERIFIED requires a complete SHA-256;
        // DEFERRED means the hash was honestly not computed yet, so any
        // stored value would be a partial fingerprint masquerading as
        // complete — refused. MISMATCH means the bytes changed under
        // validation: stale by definition (§14).
        when (candidate.hashVerificationState) {
            HashVerificationState.VERIFIED ->
                if (candidate.sha256.isNullOrBlank()) {
                    return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
                }
            HashVerificationState.DEFERRED ->
                if (!candidate.sha256.isNullOrBlank()) {
                    return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
                }
            HashVerificationState.MISMATCH ->
                return reject(PublicationRejection.STALE_CANDIDATE)
            HashVerificationState.UNVERIFIED,
            HashVerificationState.NOT_AVAILABLE -> Unit
        }

        // Embedded artifacts (§12) publish only on an exact-range
        // verified hash of the recovered byte range — never on the
        // host container's identity.
        if (candidate.locatorKind == LocatorKind.EMBEDDED_IN_CONTAINER &&
            (candidate.hashVerificationState != HashVerificationState.VERIFIED ||
                candidate.sha256.isNullOrBlank())
        ) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

        // Format identity (§8–§10): a stated MIME type must be the
        // canonical MIME of the *validated* format — never invented
        // from a filename, extension or provider claim.
        if (candidate.mimeType != null &&
            candidate.mimeType != FileFormatRegistry.mimeTypeOf(candidate.fileFormat)
        ) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

        // Zero/negative measured sizes cannot describe real content.
        if (candidate.sizeBytes != null && candidate.sizeBytes <= 0L) {
            return reject(PublicationRejection.INVALID_STRUCTURE)
        }

        // Accept, with honesty demotions only:
        //  - restoration is offered solely for E1/E2 verified-deleted
        //    items (§18; surviving copies/thumbnails/embedded carvings
        //    and conditionally-discovered Files-trash items carry no
        //    established restore handler until one genuinely exists);
        //  - exact-content grouping is keyed only by a verified full
        //    hash (§13) — unverified/deferred hashes group nothing.
        var accepted = candidate
        val mayRestore =
            (tier == EvidenceTier.E1_MEDIA_STORE_TRASHED ||
                tier == EvidenceTier.E2_OEM_BIN) &&
                accepted.recoveryClass == RecoveryClass.VERIFIED_DELETED
        if (!mayRestore &&
            accepted.restorationEligibility != RestorationEligibility.INELIGIBLE
        ) {
            accepted = accepted.copy(
                restorationEligibility = RestorationEligibility.INELIGIBLE,
            )
        }
        if (accepted.exactDuplicateGroupId != null &&
            accepted.hashVerificationState != HashVerificationState.VERIFIED
        ) {
            accepted = accepted.copy(exactDuplicateGroupId = null)
        }
        return PublicationVerdict.Accepted(accepted)
    }
}
