package app.photorecovery.photo_recovery.engine.model

/**
 * Unified recovery-candidate model (architecture §6 / PRD FR-07).
 *
 * Deletion evidence, quality, provenance and accessibility are represented
 * independently so no single field can silently imply another. In particular:
 *  - [evidenceTier] is set only from provable signals, never from filenames,
 *    age, dimensions or absence from MediaStore;
 *  - [qualityClass] is measured (dimensions/bytes), never assumed from a path;
 *  - [existingMediaRelationship] preserves E1/E2 evidence when an identical
 *    active copy exists (see ConservativeCandidateClassifier).
 *
 * Instances are immutable; pipeline stages produce copies. [init] enforces
 * structural invariants so a malformed candidate cannot be constructed.
 * Locators are authorised references only — never log them.
 */
data class RecoveryCandidate(
    val candidateId: String,
    val sessionId: String,
    val sourceId: String,
    val domain: SourceDomain,
    val volumeId: String,
    val locatorKind: LocatorKind,
    /** Authorised content/SAF/file locator. Null for carved items (see host). */
    val locatorUri: String? = null,
    /** Host locator when this candidate was extracted from another file. */
    val hostLocatorUri: String? = null,
    val containerOffset: Long? = null,
    val containerLength: Long? = null,
    val format: ImageFormat = ImageFormat.UNKNOWN,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val sizeBytes: Long? = null,
    val capturedAtEpochMs: Long? = null,
    val discoveredAtEpochMs: Long,
    val evidenceTier: EvidenceTier = EvidenceTier.NONE,
    val qualityClass: QualityClass = QualityClass.UNKNOWN,
    val existingMediaRelationship: ExistingMediaRelationship =
        ExistingMediaRelationship.NONE,
    val sha256: String? = null,
    val perceptualHash: String? = null,
    val validationStatus: ValidationStatus = ValidationStatus.PENDING,
    val accessibility: CandidateAccessibility = CandidateAccessibility.ACCESSIBLE,
    val restorationEligibility: RestorationEligibility =
        RestorationEligibility.INELIGIBLE,
    val restorationStatus: RestorationStatus = RestorationStatus.NOT_RESTORED,
    val failureReason: FailureReason = FailureReason.NONE,
    /** Display name only; never used as deletion evidence. */
    val displayName: String? = null,
    val exactDuplicateGroupId: String? = null,
    val perceptualGroupId: String? = null,
    val recoveryClass: RecoveryClass = RecoveryClass.POSSIBLE_SURVIVING_COPY,
    /** MediaStore DATE_EXPIRES for trashed items (ms since epoch), else null. */
    val trashExpiresAtEpochMs: Long? = null,
    /** Multi-file category (Phase 3A). Defaults keep Phase 1/2 photo
     * constructions valid; sources must set it explicitly. */
    val category: FileCategory = FileCategory.PHOTO,
    /** Validated generic format identity. UNKNOWN = no format verified. */
    val fileFormat: FileFormat = FileFormat.UNKNOWN,
    /** Canonical MIME for the *validated* format; null when unknown. Never
     * derived from the display name/extension. */
    val mimeType: String? = null,
    /** Measured media duration (video/audio); null for photos/unknowns. */
    val durationMs: Long? = null,
    /** Measured document page count; null unless genuinely parsed. */
    val pageCount: Int? = null,
    /** Whether [sha256] was verified against the candidate's bytes. */
    val hashVerificationState: HashVerificationState =
        HashVerificationState.UNVERIFIED,
    /** True when the genuine preview pipeline supports this candidate's
     * category/format (a preview file need not exist yet). */
    val previewAvailable: Boolean = false,
    /** True when the validated structure declares encryption (PDF
     * `/Encrypt`, ZIP encryption flag). Content previews stay
     * unavailable; identity/format remain genuine (Phase 5A). */
    val encrypted: Boolean = false,
) {
    init {
        require(candidateId.isNotBlank()) { "candidateId must not be blank" }
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        require(sourceId.isNotBlank()) { "sourceId must not be blank" }
        require(volumeId.isNotBlank()) { "volumeId must not be blank" }
        require(discoveredAtEpochMs >= 0L) { "discoveredAtEpochMs must be >= 0" }
        require((widthPx == null) == (heightPx == null)) {
            "widthPx and heightPx must be supplied together"
        }
        if (widthPx != null) {
            require(widthPx > 0) { "widthPx must be > 0" }
            require(heightPx != null && heightPx > 0) { "heightPx must be > 0" }
        }
        if (sizeBytes != null) require(sizeBytes >= 0L) { "sizeBytes must be >= 0" }
        if (trashExpiresAtEpochMs != null) {
            require(trashExpiresAtEpochMs >= 0L) { "trashExpiresAtEpochMs must be >= 0" }
        }
        when (locatorKind) {
            LocatorKind.MEDIA_STORE_URI,
            LocatorKind.FILE_PATH,
            LocatorKind.SAF_URI,
            -> require(!locatorUri.isNullOrBlank()) {
                "locatorUri is required for $locatorKind"
            }
            LocatorKind.EMBEDDED_IN_CONTAINER -> {
                require(!hostLocatorUri.isNullOrBlank()) {
                    "hostLocatorUri is required for EMBEDDED_IN_CONTAINER"
                }
                require(containerOffset != null && containerOffset >= 0L) {
                    "containerOffset is required and must be >= 0"
                }
                require(containerLength != null && containerLength > 0L) {
                    "containerLength is required and must be > 0"
                }
            }
            LocatorKind.EXIF_THUMBNAIL_OF_HOST -> require(!hostLocatorUri.isNullOrBlank()) {
                "hostLocatorUri is required for EXIF_THUMBNAIL_OF_HOST"
            }
        }
        if ((containerOffset == null) != (containerLength == null)) {
            require(locatorKind == LocatorKind.EMBEDDED_IN_CONTAINER) {
                "containerOffset/containerLength must be supplied together"
            }
        }
        if (sha256 != null) {
            require(sha256.matches(SHA256_REGEX)) { "sha256 must be 64 lowercase hex chars" }
        }
        if (durationMs != null) require(durationMs >= 0L) { "durationMs must be >= 0" }
        if (pageCount != null) require(pageCount > 0) { "pageCount must be > 0" }
        if (mimeType != null) require(mimeType.isNotBlank()) { "mimeType must not be blank" }
        if (fileFormat != FileFormat.UNKNOWN) {
            require(FileFormatRegistry.categoryOf(fileFormat) == category) {
                "fileFormat $fileFormat does not belong to category $category"
            }
        }
    }

    /** Longest measured edge, or null when dimensions are unknown. */
    val longestEdgePx: Int?
        get() = if (widthPx != null && heightPx != null) maxOf(widthPx, heightPx) else null

    companion object {
        private val SHA256_REGEX = Regex("[0-9a-f]{64}")
    }
}
