package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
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
     * The claim is not bound to an authorized source/session/scope, or
     * asserted evidence tier, recovery class, hash state, locator or
     * format/MIME identity disagree with each other: the source's own
     * claim cannot honestly support customer-facing publication.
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
 * Sources whose E1 (verified MediaStore system-trash) claims the gate
 * accepts. E1 is bound to the emitting source's identity: merely
 * writing coherent E1/VERIFIED_DELETED fields from any other source
 * establishes nothing (§6 integrity corrections). The Files-trash
 * source is discovery-only (no restoration handler — see
 * [RESTORATION_HANDLER_SOURCE_IDS]).
 */
val E1_EVIDENCE_SOURCE_IDS: Set<String> = setOf(
    "mediastore_trash",
    "mediastore_trash_documents",
)

/**
 * Sources with a genuine registered restoration handler today.
 * Eligibility is evaluated through this registry (§8): a candidate
 * may be offered for restoration only when its emitting source has a
 * real handler. Phase 8 registers further handlers here (or overrides
 * [PublicationContext.restorationHandlerSourceIds] at wiring time)
 * without weakening the gate's other rules.
 */
val RESTORATION_HANDLER_SOURCE_IDS: Set<String> = setOf(
    "mediastore_trash",
)

/**
 * Scan facts a publication decision is bound to (§1 integrity
 * corrections): the active session, the registered emitting source,
 * the scan's permitted category scope, and the restoration handlers
 * registered for this build.
 */
data class PublicationContext(
    val sessionId: String,
    val emittingSourceId: String,
    val registeredSourceIds: Set<String>,
    val permittedCategories: Set<FileCategory>,
    val restorationHandlerSourceIds: Set<String> = RESTORATION_HANDLER_SOURCE_IDS,
    /** Phase 8: true when the build's genuine copy/embedded restoration
     * handlers are wired (engine passes true; legacy harnesses keep the
     * Phase 6/7 default so their expectations stay behaviour-identical). */
    val copyRestorationAvailable: Boolean = false,
)

/**
 * Centralized anti-fake publication gate (Phase 6 §4, strengthened by
 * the Phase 6 integrity corrections): the single authoritative layer
 * every recovery source passes through — after content validation and
 * classification, before the candidate store — so no source's own
 * claim can bypass common publication rules.
 *
 * A decision is bound to the **actual** emitting source (candidate
 * source identity must equal the registered source that emitted it),
 * the active scan session, the permitted category scope, the
 * candidate's locator/volume identity, the validation outcome, and
 * the evidence tiers that source is entitled to assert. Coherent but
 * unsupported claims — an E1/E2 tier from a source that cannot
 * establish system-trash evidence, publication outside the scan
 * scope, or a locator that does not match its declared kind — are
 * rejected, never repaired upward. **E2 remains unavailable to every
 * source** until a genuine authorized OEM recycle-bin implementation
 * establishes it.
 *
 * The gate is pure field logic over already-produced validation
 * evidence: it performs no I/O, no re-hashing and no re-decoding
 * (§4: trustworthy evidence is never recomputed).
 */
object PublicationGate {

    fun evaluate(candidate: RecoveryCandidate, context: PublicationContext): PublicationVerdict {
        fun reject(reason: PublicationRejection): PublicationVerdict =
            PublicationVerdict.Rejected(reason)

        // Freshness anchor (§14): validation evidence produced for a
        // different session must never authorize this session's results.
        if (candidate.sessionId != context.sessionId) {
            return reject(PublicationRejection.STALE_CANDIDATE)
        }

        // Source binding (§1): the emitting source must be registered
        // for this scan and must be the candidate's claimed source.
        // A source cannot publish under another source's identity, and
        // unregistered/unauthorized publication is refused outright.
        if (candidate.sourceId != context.emittingSourceId ||
            context.emittingSourceId !in context.registeredSourceIds
        ) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

        // Scan-scope binding (§1): a photo-scope scan cannot publish
        // video/audio/document/archive candidates, and vice versa.
        if (candidate.category !in context.permittedCategories) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

        // Structural/decode outcome (§16). Encrypted structures keep an
        // honest validated identity (UNSUPPORTED_FORMAT + encrypted):
        // they may publish as identified-but-unreadable records, never
        // as readable content. Any other non-VALID outcome is not a
        // customer-facing recovery result (§5).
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

        // §7: VALID + encrypted is a contradiction — encrypted bytes
        // were never readable, so they were never content-validated.
        // Validators must report UNSUPPORTED_FORMAT (with the genuine
        // format identity); a VALID claim on encrypted content is
        // rejected outright, never published as decoded/restorable.
        if (candidate.validationStatus == ValidationStatus.VALID &&
            candidate.encrypted
        ) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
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

        // Evidence entitlement (§1/§6): the emitting source may assert
        // only tiers it can genuinely establish. E2 is reserved for a
        // future authorized OEM-bin implementation — no current source
        // may claim it. E1 requires a system-trash source identity.
        val tier = candidate.evidenceTier
        if (tier == EvidenceTier.E2_OEM_BIN) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }
        if (tier == EvidenceTier.E1_MEDIA_STORE_TRASHED &&
            context.emittingSourceId !in E1_EVIDENCE_SOURCE_IDS
        ) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

        // Evidence coherence (§5): the asserted recovery class must be
        // supported by the asserted evidence tier. Verified-deleted
        // requires genuine E1/E2 system evidence; a surviving copy is
        // E3 at most; cache/thumbnail quality is E4.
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

        // Locator identity (§1): the locator must match its declared
        // kind — content URIs for MediaStore/SAF planes, absolute
        // paths for the file plane, either for host locators.
        val locatorCoherent = when (candidate.locatorKind) {
            LocatorKind.MEDIA_STORE_URI, LocatorKind.SAF_URI ->
                candidate.locatorUri?.startsWith("content://") == true
            LocatorKind.FILE_PATH ->
                candidate.locatorUri?.startsWith("/") == true
            LocatorKind.EMBEDDED_IN_CONTAINER,
            LocatorKind.EXIF_THUMBNAIL_OF_HOST ->
                candidate.hostLocatorUri?.let {
                    it.startsWith("content://") || it.startsWith("/")
                } == true
        }
        if (!locatorCoherent) {
            return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
        }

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

        // Content-identity bundle (§1/§8): a VALID photo must carry
        // measured dimensions from genuine decode evidence, and any
        // VALID candidate must carry at least a validated format or a
        // captured hash — status alone, with neither, is not evidence.
        if (candidate.validationStatus == ValidationStatus.VALID) {
            if (candidate.category == FileCategory.PHOTO &&
                (candidate.widthPx == null || candidate.heightPx == null)
            ) {
                return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
            }
            if (candidate.fileFormat == FileFormat.UNKNOWN &&
                candidate.sha256.isNullOrBlank() &&
                (candidate.hashVerificationState == HashVerificationState.UNVERIFIED ||
                    candidate.hashVerificationState == HashVerificationState.NOT_AVAILABLE)
            ) {
                return reject(PublicationRejection.INSUFFICIENT_PROVENANCE)
            }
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
        //  - restoration eligibility is evaluated through registered
        //    restoration handlers (§8): un-trash eligibility requires a
        //    genuine handler, verified-deleted class on E1 evidence and
        //    a non-encrypted structure (§7). Phase 8 additionally offers
        //    copy/embedded eligibility through the handler registry
        //    (see below) without altering class or tier.
        //  - exact-content grouping is keyed only by a verified full
        //    hash (§13) — unverified/deferred hashes group nothing.
        var accepted = candidate
        // Phase 8 (§24): eligibility is handler-bound on BOTH paths.
        // Un-trash stays exactly as before (VERIFIED_DELETED + E1 +
        // registered trash handler source). Copy/embedded eligibility
        // additionally opens when the Phase 8 handler registry has a
        // genuine copy handler for this exact candidate shape and copy
        // restoration is wired — this NEVER changes recoveryClass or
        // evidence tier: surviving/cache/thumbnail/embedded artifacts
        // are copy-restorable, never VERIFIED_DELETED.
        val trashEligible =
            !accepted.encrypted &&
                accepted.recoveryClass == RecoveryClass.VERIFIED_DELETED &&
                tier == EvidenceTier.E1_MEDIA_STORE_TRASHED &&
                context.emittingSourceId in context.restorationHandlerSourceIds
        val copyEligible =
            context.copyRestorationAvailable &&
                !accepted.encrypted &&
                app.photorecovery.photo_recovery.engine.restore
                    .RestorationHandlerRegistry.copyHandlerKind(accepted) != null
        val mayRestore = trashEligible || copyEligible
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
