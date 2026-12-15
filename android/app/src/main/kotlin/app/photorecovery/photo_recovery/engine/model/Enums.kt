package app.photorecovery.photo_recovery.engine.model

/**
 * Native recovery-engine enumerations.
 *
 * Entry names and declaration order intentionally mirror the Pigeon wire enums
 * in `pigeons/recovery_api.dart` (generated Kotlin enums use the same
 * SCREAMING_SNAKE entries). The bridge mapper translates exhaustively; never
 * map by ordinal.
 */

enum class PhotoAccessState {
    LEGACY_FULL_ACCESS,
    FULL_ACCESS,
    SELECTED_ACCESS,
    DENIED,
    UNSUPPORTED,
}

/**
 * Per-category media access state for video/audio (Phase 4A). Mirrors
 * [PhotoAccessState]'s matrix but is evaluated independently per category:
 *  - API 34+: full (`READ_MEDIA_VIDEO`/`READ_MEDIA_AUDIO`) > selected
 *    (video only: `READ_MEDIA_VISUAL_USER_SELECTED`; audio has no selected
 *    mode) > denied
 *  - API 33: full > denied
 *  - API 24–32: legacy full (`READ_EXTERNAL_STORAGE`, shared) > denied
 * A grant for one category never implies access to another.
 */
enum class MediaAccessState {
    LEGACY_FULL_ACCESS,
    FULL_ACCESS,
    SELECTED_ACCESS,
    DENIED,
    UNSUPPORTED,
}

/**
 * Availability of a recovery source / access plane. Distinct from scan
 * execution status: a source can be AVAILABLE yet fail during a scan.
 */
enum class CapabilityStatus {
    AVAILABLE,
    LIMITED,
    DENIED,
    UNSUPPORTED,
    INACCESSIBLE,
    UNMOUNTED,
}

/**
 * Storage access planes. These must never be conflated: a grant in one plane
 * says nothing about coverage in another.
 *
 * [ALL_FILES_ACCESS] and [USB_HOST_MASS_STORAGE] are reserved for future,
 * separately gated variants (All-Files declaration; Phase 16 USB host) and are
 * never granted by the baseline build.
 */
enum class AccessPlane {
    MEDIA_STORE,
    LEGACY_FILE_SYSTEM,
    SAF,
    ALL_FILES_ACCESS,
    USB_HOST_MASS_STORAGE,
}

enum class VolumeState {
    MOUNTED,
    MOUNTED_READ_ONLY,
    UNMOUNTED,
    REMOVED,
    CHECKING,
    UNKNOWN,
}

/** The seven mutually exclusive result domains (frozen precedence, PRD §7/architecture §5). */
enum class SourceDomain {
    GALLERY_CAMERA,
    DOWNLOADS_SAVED,
    SCREENSHOTS,
    MESSAGING_SHARED,
    /** User-visible backup locations (Phase 5 provenance, never evidence). */
    BACKUP_SHARED,
    CACHE_THUMBNAILS,
    SD_CARD_OTHER_STORAGE,
    UNKNOWN_SOURCE,
}

/** Multi-file recovery categories (Phase 3A generalisation). Photo, video
 * and audio engines are implemented (Phase 4A); documents/archives remain
 * prepared identities until Phase 5A. */
enum class FileCategory {
    PHOTO,
    VIDEO,
    AUDIO,
    DOCUMENT,
    ARCHIVE,
    OTHER,
}

/**
 * Validated format identity (generic across categories). Values are format
 * identities, not claims that a validator exists in this build.
 */
enum class FileFormat {
    UNKNOWN,
    JPEG,
    PNG,
    WEBP,
    HEIF,
    AVIF,
    GIF,
    MP4,
    MOV,
    MKV,
    AVI,
    WEBM,
    THREE_GP,
    MP3,
    WAV,
    AAC,
    M4A,
    FLAC,
    OGG,
    AMR,
    AWB,
    PDF,
    DOC,
    DOCX,
    XLS,
    XLSX,
    PPT,
    PPTX,
    TXT,
    CSV,
    RTF,
    ODT,
    ODS,
    ODP,
    ZIP,
    RAR,
    SEVEN_ZIP,
    OTHER,
}

/** Scan scope: unified (ALL) or one category family. No Standard/Deep modes. */
enum class ScanScope {
    ALL,
    PHOTO,
    VIDEO,
    AUDIO,
    DOCUMENT,
    OTHER,
}

/**
 * Whether the candidate's SHA-256 was verified against its real bytes.
 * [DEFERRED] (Phase 4A, T-34 lazy hashing): in-scan hashing was skipped by
 * policy for large media; the full hash is computed and verified at
 * restore time. A deferred hash is never presented as verified.
 */
enum class HashVerificationState {
    UNVERIFIED,
    VERIFIED,
    MISMATCH,
    NOT_AVAILABLE,
    DEFERRED,
}

/** The five locked recovery classes (PRD FR-08). */
enum class RecoveryClass {
    VERIFIED_DELETED,
    POSSIBLE_SURVIVING_COPY,
    CACHED_OR_THUMBNAIL,
    EXISTING_MEDIA,
    INVALID_OR_IRRELEVANT,
}

/**
 * Deletion-evidence tier. E1/E2 are the only tiers that may be labelled
 * "confirmed deleted". Hidden folders, old timestamps, odd filenames and
 * absence from MediaStore can never justify more than E3.
 */
enum class EvidenceTier {
    E1_MEDIA_STORE_TRASHED,
    E2_OEM_BIN,
    E3_SURVIVING_COPY,
    E4_THUMBNAIL_QUALITY,
    NONE,
}

enum class QualityClass {
    FULL_SIZE,
    THUMBNAIL_SIZE,
    UNKNOWN,
}

/**
 * Relationship to the user's *active* gallery. [IDENTICAL_ACTIVE_COPY_EXISTS]
 * preserves genuine deletion evidence (the candidate stays VERIFIED_DELETED);
 * it only changes counting/restoration warnings.
 */
enum class ExistingMediaRelationship {
    NONE,
    IDENTICAL_ACTIVE_COPY_EXISTS,
    IS_ACTIVE_MEDIA,

    /**
     * The active-copy comparison could not run (deferred hash, exhausted
     * comparison budget, or unreadable active rows). Unknown stays
     * unknown — never silently reported as "no active copy" (Phase 4A).
     */
    UNKNOWN,
}

enum class ValidationStatus {
    PENDING,
    VALID,
    INVALID_STRUCTURE,
    DECODE_FAILED,
    TRUNCATED,
    UNSUPPORTED_FORMAT,
}

enum class CandidateAccessibility {
    ACCESSIBLE,
    INACCESSIBLE,
    PERMISSION_DENIED,
    VOLUME_UNMOUNTED,
    SOURCE_UNSUPPORTED,
}

enum class RestorationEligibility {
    ELIGIBLE,
    ELIGIBLE_REDUNDANT,
    INELIGIBLE,
}

enum class RestorationStatus {
    NOT_RESTORED,
    RESTORED,
    FAILED,
    SKIPPED,
    /** The operation was cancelled before completion; any owned output
     * was cleaned up and nothing is presented as restored. */
    CANCELLED,
}

/**
 * How a candidate was actually restored (Phase 8). Honest method routing:
 * an ORIGINAL_LOCATION result means the system un-trashed the exact item
 * in place; every COPY_* / EXTRACTION value means a NEW file was written
 * to a user-visible destination and the source was left untouched.
 * Copies are never relabelled as original-location restorations.
 */
enum class RestorationMethod {
    /** No restoration happened (or not yet). */
    NONE,
    /** Genuine MediaStore un-trash of the exact row, in place. */
    ORIGINAL_LOCATION,
    /** Byte-identical copy of a surviving/readable file or trash entry. */
    RECOVERED_COPY,
    /** Copy of a thumbnail-class artifact at its true measured size. */
    THUMBNAIL_COPY,
    /** Copy of a cache-class artifact. */
    CACHE_COPY,
    /** Exact byte-range extracted from an embedded host container. */
    EMBEDDED_EXTRACTION,
}

/**
 * Explicit restoration transaction stage (Phase 8). [COMPLETED]/[FAILED]/
 * [CANCELLED] are terminal; intermediate stages are observable for
 * diagnostics while a batch runs. A stage never implies success —
 * only [COMPLETED] after destination verification does.
 */
enum class RestorationStage {
    PREPARING,
    AWAITING_AUTHORIZATION,
    VERIFYING_SOURCE,
    COPYING,
    VERIFYING_DESTINATION,
    PUBLISHING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

/** Typed failure reasons shared by candidates, sources and restoration. */
enum class FailureReason {
    NONE,
    PERMISSION_DENIED,
    VOLUME_UNMOUNTED,
    SOURCE_FAILED,
    INVALID_IMAGE,
    DECODE_FAILED,
    IO_ERROR,
    STALE_CANDIDATE,
    HASH_MISMATCH,
    USER_CANCELLED,
    RESTORATION_UNAVAILABLE,
    INSUFFICIENT_SPACE,
    DESTINATION_UNAVAILABLE,
    SOURCE_CHANGED,
    INTEGRITY_VERIFICATION_FAILED,
    UNKNOWN,
}

enum class ImageFormat {
    JPEG,
    PNG,
    WEBP,
    HEIF,
    AVIF,
    GIF,
    UNKNOWN,
}

enum class LocatorKind {
    MEDIA_STORE_URI,
    FILE_PATH,
    SAF_URI,
    EMBEDDED_IN_CONTAINER,
    EXIF_THUMBNAIL_OF_HOST,
}

enum class ScanTerminalState {
    RUNNING,
    COMPLETED,
    PARTIAL,
    CANCELLED,
    FAILED,
}

enum class SourceScanStatus {
    COMPLETED,
    FAILED,
    SKIPPED_NOT_AUTHORISED,
    SKIPPED_UNMOUNTED,
    CANCELLED,
}
