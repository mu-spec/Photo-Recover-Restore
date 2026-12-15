package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.toFileFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus

/**
 * Generic, category-aware content-validation contract (Phase 3A).
 *
 * A validator proves *content integrity* for one category: structural parse
 * plus bounded probes over the candidate's real bytes, streaming hash where
 * the category policy requires it. It never asserts deletion evidence —
 * evidence lives on the candidate, set by its source.
 *
 * Facts are measured or null: [durationMs]/[pageCount] are populated only
 * when genuinely measured by the category validator. Unimplemented
 * categories simply have no registered validator (see [ValidatorRegistry]);
 * callers must report that honestly instead of fabricating results.
 */
data class ContentValidationResult(
    val status: ValidationStatus,
    val failureReason: FailureReason = FailureReason.NONE,
    /** Validated generic format; UNKNOWN when no format was verified. */
    val fileFormat: FileFormat = FileFormat.UNKNOWN,
    /** Canonical MIME for [fileFormat]; null when unknown. */
    val mimeType: String? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val sizeBytes: Long = 0L,
    /** Measured duration for audio/video; null when not measured. */
    val durationMs: Long? = null,
    /** Measured page count for documents; null when not measured. */
    val pageCount: Int? = null,
    val sha256: String? = null,
    /**
     * Hash state of [sha256] (Phase 4A, T-34): VERIFIED when a full
     * in-scan SHA-256 was computed; DEFERRED when the lazy-hash policy
     * skipped in-scan hashing for large media (sha256 is then null and
     * the full hash is computed + verified at restore time); NOT_AVAILABLE
     * when hashing could not run. A deferred result is never VERIFIED.
     */
    val hashVerificationState: HashVerificationState =
        HashVerificationState.UNVERIFIED,
    /**
     * True when the validator's sampled-decode probe genuinely decoded a
     * representative frame (video). Drives honest preview availability:
     * no decoded frame at validation time means no preview claim.
     */
    val sampledFrameDecoded: Boolean = false,
    /**
     * True when the validated structure itself declares encryption
     * (PDF `/Encrypt`, ZIP general-purpose encryption flag). The file
     * can still be genuinely identified; previews of its contents are
     * unavailable and diagnostics count it honestly.
     */
    val encrypted: Boolean = false,
) {
    val isValid: Boolean get() = status == ValidationStatus.VALID
}

interface ContentValidator {
    val category: FileCategory

    /** Formats this validator genuinely validates (never aspirational). */
    val supportedFormats: Set<FileFormat>

    fun validate(locatorUri: String): ContentValidationResult
}

/**
 * Registry of category content validators. One validator per category in
 * this build (photo now; video/audio/documents/archives register theirs in
 * Phases 4A/5A behind this same registry). Absence is meaningful:
 * [validatorFor] returning null means "no genuine validator implemented",
 * and scan surfaces must report unsupported — never publish unvalidated
 * candidates or fake a pass.
 */
class ValidatorRegistry {

    private val byCategory = LinkedHashMap<FileCategory, ContentValidator>()

    val size: Int
        get() = synchronized(byCategory) { byCategory.size }

    /** Registers [validator]. A second validator for a category is a
     * programming error (format-level splitting can extend this later). */
    fun register(validator: ContentValidator) {
        synchronized(byCategory) {
            require(validator.category !in byCategory) {
                "duplicate content validator for category ${validator.category}"
            }
            byCategory[validator.category] = validator
        }
    }

    fun validatorFor(category: FileCategory): ContentValidator? =
        synchronized(byCategory) { byCategory[category] }

    fun validatorForFormat(format: FileFormat): ContentValidator? =
        synchronized(byCategory) {
            byCategory.values.firstOrNull { format in it.supportedFormats }
        }

    fun supportedCategories(): Set<FileCategory> =
        synchronized(byCategory) { byCategory.keys.toSet() }
}

/**
 * Adapter exposing the shipped Phase 2 photo validator
 * ([CandidateContentValidator]: streaming SHA-256 + structural header parse
 * + sampled decode probe) behind the generic [ContentValidator] contract.
 * This is the first — and in Phase 3A the only — fully implemented
 * validator. Format support is exactly the audited implemented set
 * (JPEG/PNG/WebP/GIF/HEIF/AVIF); BMP/RAW are deliberately absent.
 */
class ImageContentValidatorAdapter(
    private val delegate: CandidateContentValidator,
) : ContentValidator {

    override val category: FileCategory = FileCategory.PHOTO

    override val supportedFormats: Set<FileFormat> =
        FileFormatRegistry.implementedPhotoFormats

    override fun validate(locatorUri: String): ContentValidationResult {
        val result = delegate.validate(locatorUri)
        val fileFormat = result.format.toFileFormat()
        return ContentValidationResult(
            status = result.status,
            failureReason = result.failureReason,
            fileFormat = fileFormat,
            mimeType = FileFormatRegistry.mimeTypeOf(fileFormat),
            widthPx = result.widthPx,
            heightPx = result.heightPx,
            sizeBytes = result.sizeBytes,
            sha256 = result.sha256,
            // The photo validator always streams a full SHA-256 when it
            // produces one; items it cannot read report NOT_AVAILABLE.
            hashVerificationState = if (result.sha256 != null) {
                HashVerificationState.VERIFIED
            } else {
                HashVerificationState.NOT_AVAILABLE
            },
            sampledFrameDecoded = result.isValid,
        )
    }
}
