package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationMethod

/**
 * Genuine restoration-handler registry (Phase 8, §3/§24).
 *
 * Every candidate offered for restoration is routed by exactly one
 * handler here; there is no other path to a written file. Eligibility
 * depends on the candidate's exact evidence tier, locator shape,
 * validated format, authorization state and the current platform
 * capability — never on category alone. When no genuine handler exists
 * the candidate is honestly ineligible (RESTORATION_UNAVAILABLE at
 * restore time); no handler ever fakes support by copying arbitrary
 * bytes under a hopeful label.
 *
 * Handler families:
 *  A. Verified MediaStore trash — genuine un-trash of the exact row via
 *     the existing Phase 2/3A/4A pipeline (API 30+ only).
 *  B. Authorized surviving-file copy — verified byte copy of a readable
 *     file/SAF/MediaStore artifact; source untouched.
 *  C. SAF document copy — same verified copy over an authorized SAF
 *     locator (separate kind for honest diagnostics).
 *  D. Embedded byte-range — exact validated range extracted from its
 *     host container; the whole host is never copied.
 *  E. Document/archive Files-trash copy-recovery — ONLY a separately
 *     labelled recovered copy, and only when the trashed entry's bytes
 *     are legitimately readable through the resolver. Discovery support
 *     never implies original-location un-trash support, so this handler
 *     is never routed to the un-trash pipeline.
 */
enum class RestorationHandlerKind {
    MEDIASTORE_TRASH,
    SURVIVING_COPY,
    SAF_COPY,
    THUMBNAIL_COPY,
    CACHE_COPY,
    EMBEDDED_EXTRACTION,
    DOCUMENT_TRASH_COPY,
}

object RestorationHandlerRegistry {

    /**
     * Source id of the conditional Files-trash discovery source
     * (documents/archives). Its candidates carry E1-shaped evidence but
     * have NO genuine original-location un-trash handler, so Phase 8
     * routes them exclusively to the labelled copy-recovery handler.
     */
    const val FILES_TRASH_SOURCE_ID = "mediastore_trash_documents"

    private val copyKinds = setOf(
        RestorationHandlerKind.SURVIVING_COPY,
        RestorationHandlerKind.SAF_COPY,
        RestorationHandlerKind.THUMBNAIL_COPY,
        RestorationHandlerKind.CACHE_COPY,
        RestorationHandlerKind.EMBEDDED_EXTRACTION,
        RestorationHandlerKind.DOCUMENT_TRASH_COPY,
    )

    /**
     * The handler that would serve [candidate] on a device with
     * [sdkInt], or null when no genuine handler exists. Pure function of
     * candidate shape + platform level; callers additionally require the
     * candidate to be genuinely VALID and unencrypted (gate/coordinator
     * enforce both) — a handler's existence never upgrades evidence
     * classification (surviving/cache/embedded artifacts never become
     * VERIFIED_DELETED by becoming copy-restorable, §24).
     */
    fun handlerFor(candidate: RecoveryCandidate, sdkInt: Int): RestorationHandlerKind? {
        // E. Files-trash documents/archives: copy-recovery only, checked
        // before the media-trash rule because the evidence tier alone
        // must never route these to un-trash.
        if (candidate.sourceId == FILES_TRASH_SOURCE_ID &&
            candidate.locatorKind == LocatorKind.MEDIA_STORE_URI &&
            !candidate.locatorUri.isNullOrBlank() &&
            hasValidatedFormat(candidate)
        ) {
            return RestorationHandlerKind.DOCUMENT_TRASH_COPY
        }

        // A. Verified MediaStore trash (photos/video/audio). The trash
        // API exists from API 30; below that there is no genuine handler.
        if (candidate.evidenceTier == EvidenceTier.E1_MEDIA_STORE_TRASHED &&
            candidate.locatorKind == LocatorKind.MEDIA_STORE_URI &&
            !candidate.locatorUri.isNullOrBlank()
        ) {
            return if (sdkInt >= 30) RestorationHandlerKind.MEDIASTORE_TRASH else null
        }

        // D. Embedded byte-range (carved images incl. EXIF thumbnails).
        // Requires the exact host locator plus validated offset/length.
        if ((candidate.locatorKind == LocatorKind.EMBEDDED_IN_CONTAINER ||
                candidate.locatorKind == LocatorKind.EXIF_THUMBNAIL_OF_HOST) &&
            !candidate.hostLocatorUri.isNullOrBlank() &&
            candidate.containerOffset != null && candidate.containerOffset >= 0L &&
            candidate.containerLength != null && candidate.containerLength > 0L &&
            hasValidatedFormat(candidate)
        ) {
            return RestorationHandlerKind.EMBEDDED_EXTRACTION
        }

        // B/C + thumbnail/cache copies: a legitimately readable artifact
        // (file path, authorized SAF URI, or accessible MediaStore URI)
        // with surviving-file evidence. Byte readability itself is proven
        // again at restore time against the live provider; eligibility
        // here means only that a genuine handler exists for this shape.
        val readableLocator = candidate.locatorUri
        if (!readableLocator.isNullOrBlank() &&
            hasValidatedFormat(candidate) &&
            candidate.evidenceTier in setOf(
                EvidenceTier.E3_SURVIVING_COPY,
                EvidenceTier.E4_THUMBNAIL_QUALITY,
                EvidenceTier.E2_OEM_BIN,
            )
        ) {
            return when {
                candidate.locatorKind == LocatorKind.SAF_URI ->
                    RestorationHandlerKind.SAF_COPY
                candidate.evidenceTier == EvidenceTier.E4_THUMBNAIL_QUALITY &&
                    candidate.qualityClass == QualityClass.THUMBNAIL_SIZE ->
                    RestorationHandlerKind.THUMBNAIL_COPY
                candidate.evidenceTier == EvidenceTier.E4_THUMBNAIL_QUALITY ->
                    RestorationHandlerKind.CACHE_COPY
                else -> RestorationHandlerKind.SURVIVING_COPY
            }
        }
        return null
    }

    /** True when [candidate] has a genuine Phase 8 copy/embedded handler
     * (ignoring the API-30 trash gate, which only affects un-trash). */
    fun copyHandlerKind(candidate: RecoveryCandidate): RestorationHandlerKind? =
        handlerFor(candidate, sdkInt = Int.MAX_VALUE)?.takeIf { it in copyKinds }

    /** Honest method label for a completed copy/embedded restoration. */
    fun methodFor(kind: RestorationHandlerKind): RestorationMethod = when (kind) {
        RestorationHandlerKind.MEDIASTORE_TRASH -> RestorationMethod.ORIGINAL_LOCATION
        RestorationHandlerKind.SURVIVING_COPY,
        RestorationHandlerKind.SAF_COPY,
        RestorationHandlerKind.DOCUMENT_TRASH_COPY -> RestorationMethod.RECOVERED_COPY
        RestorationHandlerKind.THUMBNAIL_COPY -> RestorationMethod.THUMBNAIL_COPY
        RestorationHandlerKind.CACHE_COPY -> RestorationMethod.CACHE_COPY
        RestorationHandlerKind.EMBEDDED_EXTRACTION -> RestorationMethod.EMBEDDED_EXTRACTION
    }

    /**
     * A validated format identity must exist before any handler may claim
     * support: generic OTHER/UNKNOWN formats stay honestly unsupported
     * (RAR/7Z and other unvalidated generics included) — arbitrary-byte
     * copying under a guessed extension is never support.
     */
    fun hasValidatedFormat(candidate: RecoveryCandidate): Boolean {
        if (candidate.category == FileCategory.OTHER) return false
        if (candidate.fileFormat != FileFormat.UNKNOWN &&
            candidate.fileFormat != FileFormat.OTHER &&
            candidate.fileFormat != FileFormat.RAR &&
            candidate.fileFormat != FileFormat.SEVEN_ZIP
        ) {
            return true
        }
        // Photo-only candidates from the original single-category
        // pipeline carry the measured ImageFormat instead.
        return candidate.category == FileCategory.PHOTO &&
            candidate.format.name != "UNKNOWN"
    }
}
