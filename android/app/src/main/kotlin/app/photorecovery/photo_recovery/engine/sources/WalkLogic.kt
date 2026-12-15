package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.SourceDomain

/**
 * Pure, JVM-testable decision rules for the Phase 3 file-walk sources
 * (hidden survivors, thumbnail stores, cache/SAF survivors).
 *
 * Nothing in this file touches Android APIs or the filesystem: callers pass
 * extracted primitives (lower-cased path segments, measured dimensions,
 * index facts) and receive deterministic decisions. The truthfulness rules
 * enforced here are the Phase 3 contract:
 *
 *  - a hidden name, a `.nomedia` file, an unfamiliar directory or absence
 *    from MediaStore is **never** deletion evidence (E1/E2 are impossible
 *    here by construction — the worst outcome is E3/E4);
 *  - a file that is, or byte-matches, active gallery media is never
 *    published by a walk source;
 *  - ordinary files in ordinary locations are **never** published by
 *    walk sources: absence from MediaStore alone must not qualify an
 *    ordinary existing image as a recovery artifact (Phase 4 correction
 *    of the Phase 3 coverage gate). Publication requires meaningful
 *    artifact provenance (hidden/temp/`.nomedia`/cache/thumbnail/
 *    embedded-container locations);
 *  - tiny asset-like images (icons, stickers, …) are filtered, never
 *    presented as recovered photos.
 */

/** Which walk source is asking for a publication decision. */
enum class WalkSourceKind {
    HIDDEN_SURVIVORS,
    THUMBNAIL_STORES,
    CACHE_SURVIVORS,
}

/** Provenance flavour of the discovered file's location (never evidence). */
enum class WalkLocationKind {
    /** Inside a `.thumbnails` / `thumbnail` directory. */
    THUMBNAIL_DIR,

    /** Inside a `cache` / `.cache` directory. */
    CACHE_DIR,

    /**
     * Hidden (dot-) directory, temp directory, a directory bearing a
     * `.nomedia` marker, or an extensionless temp file. Non-ordinary
     * provenance, but still not deletion evidence.
     */
    HIDDEN_TEMP,

    /** Ordinary visible location (e.g. a normal `DCIM/` subfolder). */
    STANDARD,
}

/** Outcome of the (pure) publication gate for one validated walk file. */
sealed interface WalkPublication {
    /** Publish with this evidence tier / recovery class (both honest: E3/E4 only). */
    data class Publish(
        val recoveryClass: RecoveryClass,
        val evidenceTier: EvidenceTier,
    ) : WalkPublication

    /** The file is (or byte-matches / is a thumbnail of) active gallery media. */
    data object ExcludeActive : WalkPublication

    /** Valid image, but asset-like (icon/sticker/…) — filtered, not presented. */
    data object FilteredIrrelevant : WalkPublication

    /** Ordinary existing file in an ordinary location without proven index coverage. */
    data object RejectOrdinary : WalkPublication
}

/**
 * The seven mutually exclusive result domains, single authority for walk
 * sources (architecture §5 precedence). Cache/thumbnail signals outrank
 * screenshots (a cached screenshot thumbnail is domain 5 — "only a
 * thumbnail" is the more important truth); screenshots outrank generic
 * gallery paths; downloads/documents and messaging roots outrank the
 * generic gallery rule. Ambiguous paths stay [SourceDomain.UNKNOWN_SOURCE].
 *
 * The MediaStore trash source delegates here too, so every candidate in
 * this build is classified by exactly one rule set.
 */
object WalkDomainClassifier {

    fun classify(pathLower: String?, isRemovableVolume: Boolean): SourceDomain {
        if (pathLower.isNullOrBlank()) {
            return if (isRemovableVolume) {
                SourceDomain.SD_CARD_OTHER_STORAGE
            } else {
                SourceDomain.UNKNOWN_SOURCE
            }
        }
        val segments = pathLower.replace('\\', '/').split('/').filter { it.isNotBlank() }
        return classifySegments(segments, isRemovableVolume)
    }

    fun classifySegments(segments: List<String>, isRemovableVolume: Boolean): SourceDomain {
        fun hasSegment(predicate: (String) -> Boolean) = segments.any(predicate)
        return when {
            // 5 (by prose override) — cache/thumbnail quality truth first.
            hasSegment { it == "cache" || it == ".cache" || it == ".thumbnails" ||
                "thumbnail" in it } -> SourceDomain.CACHE_THUMBNAILS
            // 3 — screenshots before generic gallery.
            hasSegment { "screenshot" in it } -> SourceDomain.SCREENSHOTS
            // 2 — downloads / saved documents.
            hasSegment { it == "download" || it == "downloads" ||
                it == "documents" || it == "document" ||
                it.startsWith("download") } -> SourceDomain.DOWNLOADS_SAVED
            // 4 — messaging / shared roots.
            hasSegment { segment ->
                MESSAGING_TOKENS.any { token -> token in segment }
            } -> SourceDomain.MESSAGING_SHARED
            // 1 — gallery / camera.
            hasSegment { it == "dcim" || it == "pictures" || it == "camera" ||
                "camera" in it } -> SourceDomain.GALLERY_CAMERA
            // 6 — removable volume residue.
            isRemovableVolume -> SourceDomain.SD_CARD_OTHER_STORAGE
            // 7 — everything else.
            else -> SourceDomain.UNKNOWN_SOURCE
        }
    }

    private val MESSAGING_TOKENS = listOf(
        "whatsapp", "telegram", "signal", "kakao", "wechat",
    )
}

/** Location-provenance classification from normalised path segments. */
object WalkLocationClassifier {

    /**
     * @param segments lower-cased path segments relative to the walk root
     *   (for SAF trees: relative to the granted tree), excluding the file name.
     * @param inNomediaDir true when the file's directory (or an ancestor
     *   within this walk) contains a `.nomedia` marker file.
     * @param extensionless true when the file name carries no usable extension.
     */
    fun kindOf(
        segments: List<String>,
        inNomediaDir: Boolean,
        extensionless: Boolean,
    ): WalkLocationKind = when {
        segments.any { it == ".thumbnails" || "thumbnail" in it } ->
            WalkLocationKind.THUMBNAIL_DIR

        segments.any { it == "cache" || it == ".cache" } ->
            WalkLocationKind.CACHE_DIR

        inNomediaDir ||
            segments.any { it.startsWith(".") || it in TEMP_SEGMENTS } ||
            extensionless && segments.any { it in TEMP_SEGMENTS } ->
            WalkLocationKind.HIDDEN_TEMP

        else -> WalkLocationKind.STANDARD
    }

    private val TEMP_SEGMENTS = setOf("temp", "tmp", ".temp", ".tmp", "temporary")
}

/**
 * Relevance filtering for walk discoveries (FR-11): tiny asset-like images
 * (app icons, stickers, emoji, avatars, logos) are not recoverable photos.
 *
 * Locked shape: size alone never filters an image of 480px or more; at
 * 256px and below an asset signal filters; between 256px and 480px only
 * strong asset signals filter. The thumbnail-store source passes
 * [applySizeRule] = false: its artifacts are small by definition, so only
 * the asset-signal rule (still size-gated) applies.
 */
object WalkRelevanceLogic {

    const val NEVER_FILTER_MIN_EDGE_PX = 480
    const val ASSET_SIGNAL_MAX_EDGE_PX = 256

    /** Weak signals: enough at <=256px. */
    private val ASSET_TOKENS = listOf(
        "icon", "sticker", "emoji", "avatar", "logo", "sprite", "drawable",
    )

    /** Strong signals: enough below 480px (but never at/above it). */
    private val STRONG_ASSET_TOKENS = listOf(
        "icon", "sticker", "emoji", "logo", "sprite",
    )

    fun isIrrelevant(
        fileNameLower: String,
        pathSegmentsLower: List<String>,
        longestEdgePx: Int,
        applySizeRule: Boolean,
    ): Boolean {
        if (longestEdgePx >= NEVER_FILTER_MIN_EDGE_PX) return false
        val haystacks = listOf(fileNameLower) + pathSegmentsLower
        fun anyToken(tokens: List<String>) =
            haystacks.any { haystack -> tokens.any { token -> token in haystack } }
        if (applySizeRule) {
            return when {
                longestEdgePx <= ASSET_SIGNAL_MAX_EDGE_PX -> anyToken(ASSET_TOKENS)
                else -> anyToken(STRONG_ASSET_TOKENS)
            }
        }
        // Thumbnail-store artifacts: small by definition. Filter only
        // asset-looking micro images; a genuine small thumbnail publishes
        // honestly as E4 at its measured size.
        return longestEdgePx <= ASSET_SIGNAL_MAX_EDGE_PX && anyToken(ASSET_TOKENS)
    }
}

/**
 * The publication gate shared by all three walk sources. Pure: every input
 * is a measured fact or an index fact, never an inference from a filename
 * alone (filenames only ever *filter*, they never *promote* evidence).
 */
object WalkPublicationLogic {

    fun decide(
        sourceKind: WalkSourceKind,
        locationKind: WalkLocationKind,
        hasUsableExtension: Boolean,
        isActivePath: Boolean,
        hashMatchesActive: Boolean,
        thumbnailTiedToActive: Boolean,
        irrelevant: Boolean,
    ): WalkPublication {
        // Active-media exclusion is absolute for walk sources: a gallery
        // photo (or an exact copy of one) seen through a file path is an
        // existing photo, never a surviving copy.
        if (isActivePath || hashMatchesActive) return WalkPublication.ExcludeActive
        if (irrelevant) return WalkPublication.FilteredIrrelevant

        return when (sourceKind) {
            WalkSourceKind.THUMBNAIL_STORES -> {
                // A thumbnail demonstrably derived from a still-active
                // original is part of that photo's gallery presence.
                if (thumbnailTiedToActive) {
                    WalkPublication.ExcludeActive
                } else {
                    // Provenance is a thumbnail store: E4 at true measured
                    // size. Never presented as original quality.
                    WalkPublication.Publish(
                        RecoveryClass.CACHED_OR_THUMBNAIL,
                        EvidenceTier.E4_THUMBNAIL_QUALITY,
                    )
                }
            }

            WalkSourceKind.HIDDEN_SURVIVORS,
            WalkSourceKind.CACHE_SURVIVORS,
            -> {
                if (locationKind == WalkLocationKind.STANDARD) {
                    // Ordinary visible file in an ordinary location. Its
                    // absence from MediaStore proves nothing: it may be
                    // an unindexed existing gallery photo (indexer lag,
                    // selected-photos exclusion, `.nomedia` elsewhere).
                    // Meaningful artifact provenance is required for
                    // E3/E4 publication (Phase 4 correction).
                    WalkPublication.RejectOrdinary
                } else {
                    val cacheProvenance =
                        locationKind == WalkLocationKind.THUMBNAIL_DIR ||
                            locationKind == WalkLocationKind.CACHE_DIR
                    if (cacheProvenance) {
                        WalkPublication.Publish(
                            RecoveryClass.CACHED_OR_THUMBNAIL,
                            EvidenceTier.E4_THUMBNAIL_QUALITY,
                        )
                    } else {
                        WalkPublication.Publish(
                            RecoveryClass.POSSIBLE_SURVIVING_COPY,
                            EvidenceTier.E3_SURVIVING_COPY,
                        )
                    }
                }
            }
        }
    }
}

/** Bounded-walk budgets (Phase 3 §8): explicit, diagnostic-visible limits. */
data class WalkBudgets(
    /** Maximum directory depth below a seed root (seed itself = depth 0). */
    val maxDepth: Int = 6,
    /** Maximum entries listed from any single directory. */
    val maxEntriesPerDir: Int = 5_000,
    /** Maximum files presented to validation per source per scan. */
    val maxFilesInspected: Int = 60_000,
    /** Maximum files listed during traversal per source per scan
     * (Phase 4 continuation/budget accounting; effectively inert for
     * Phase 3 sources, binding for the carving source). */
    val maxFilesTraversed: Int = 1_000_000,
    /** Files smaller than this are never inspected as photos. */
    val minFileBytes: Long = 32L,
    /** Files larger than this are counted invalid, never silently skipped. */
    val maxFileBytes: Long = 256L * 1024 * 1024,
    /** Bounded active-hash comparisons per source per scan. */
    val maxActiveHashChecks: Int = 100,
    /** Active rows hashed per candidate (same-size bucket). */
    val maxActiveRowsPerCandidate: Int = 3,
)
