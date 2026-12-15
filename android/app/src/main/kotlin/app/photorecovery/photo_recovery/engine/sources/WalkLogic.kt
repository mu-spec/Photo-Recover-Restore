package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.FileCategory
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

    /**
     * Phase 8 (§23): names that count as a recognized backup
     * index/manifest artifact when found as a sibling in the same
     * legitimately readable directory. Deliberately narrow — an
     * ordinary media file must never match. This is positive structure
     * evidence (a backup tool's own bookkeeping file), not filename
     * provenance for the candidate itself.
     */
    fun isRecognizedBackupManifest(name: String): Boolean {
        val n = name.lowercase()
        return n == ".backup_index" ||
            n == "backup_index.json" ||
            n == "backup.json" ||
            (n.startsWith("backup") &&
                (n.contains("index") || n.contains("manifest"))) ||
            (n.contains("backup") && n.contains("manifest"))
    }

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
            // User-visible backup locations — provenance only (E3 at most,
            // exactly like a surviving copy; never deletion evidence).
            // Phase 7 (§17): the token must be a COMPLETE path segment
            // (`backup`, `backups`, `migration`, `backup2024`). Compound
            // or substring matches (`my-backup-photos`, `notbackup`,
            // `backup-old`) establish nothing — an ordinary file in a
            // misleadingly named folder is still an ordinary file. The
            // publication decision ADDITIONALLY requires proven-complete
            // active-index coverage AND a verified hash proving the
            // bytes are not an active copy (see WalkPublicationLogic).
            hasSegment { segment ->
                segment == "backup" || segment == "backups" ||
                    segment == "migration" ||
                    Regex("^backup\\d+$").matches(segment)
            } -> SourceDomain.BACKUP_SHARED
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
        "messenger", "orca", "viber", "threema",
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
        domain: SourceDomain = SourceDomain.UNKNOWN_SOURCE,
        /**
         * True only when the active-media index completely covers this
         * file's volume (§3): "not found active" is trustworthy only
         * when the whole active library was proven searched.
         */
        activeIndexComplete: Boolean = false,
        /**
         * True only when a VERIFIED full hash proves this file's bytes
         * are not an active-media copy (§17 compound backup evidence:
         * deferred or absent hashes cannot prove non-activity, so the
         * backup exception fails closed without them).
         */
        hashVerifiedNotActive: Boolean = false,
        /**
         * Phase 8 (§23) positive backup-artifact provenance: a
         * recognized backup index/manifest artifact exists in the same
         * legitimately readable directory. A full-segment backup-token
         * folder name + complete active-index coverage + a verified
         * non-active hash still do NOT by themselves prove the file is
         * a backup artifact — without this signal the exception fails
         * closed and the file stays an ordinary rejected file.
         */
        backupStructureProven: Boolean = false,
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
                    // E3/E4 publication (Phase 4 correction). Known backup
                    // locations are the one deliberate exception (Phase 5),
                    // and only with compound evidence (§3/§17): a dedicated
                    // full-segment backup-token location (classifier)
                    // PLUS a proven-complete active index for the volume
                    // PLUS a verified hash proving the bytes differ from
                    // every active copy checked. An ordinary file in a
                    // misleadingly named folder — or one whose active
                    // status cannot be byte-proven — stays rejected:
                    // the classifier matched backup-location provenance, so
                    // the file publishes honestly as a possible surviving
                    // backup copy (E3) — never as deleted. Messaging-shared
                    // ordinary files stay rejected here.
                    if (domain == SourceDomain.BACKUP_SHARED &&
                        activeIndexComplete && hashVerifiedNotActive &&
                        backupStructureProven
                    ) {
                        WalkPublication.Publish(
                            RecoveryClass.POSSIBLE_SURVIVING_COPY,
                            EvidenceTier.E3_SURVIVING_COPY,
                        )
                    } else {
                        WalkPublication.RejectOrdinary
                    }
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
/**
 * Phase 5 media magic routing for walk discoveries. Bytes decide the
 * category lane — never the file name: photo headers route to the photo
 * pipeline, BMFF/EBML/RIFF/FLAC/Ogg/ADTS/MP3 signatures route to the
 * video/audio category validators, which remain the sole authority on
 * validity (an audio-only MP4 routed as video is rejected by the video
 * validator's track gate, and vice versa). Unknown magic routes to no
 * category and the file is counted invalid, exactly as unrecognized
 * bytes were before.
 */
/** Category lane chosen by sniffing (Phase 5A): ZIP containers start
 * in the DOCUMENT lane (package classification decides doc-vs-archive;
 * [isZipContainer] licenses the archive-lane fallback only when the
 * document lane answers UNSUPPORTED_FORMAT). */
data class SniffedLane(
    val category: FileCategory,
    val isZipContainer: Boolean = false,
    /** BMFF/EBML container whose VIDEO/AUDIO category is decided only
     * by parsed track structure (Phase 7 §13): the sibling media lane
     * may be tried once when the sniffed lane's validator rejects. */
    val sharedMediaContainer: Boolean = false,
)

object WalkMediaSniffer {

    fun categoryOf(head: ByteArray): FileCategory? {
        if (head.size < 4) return null
        fun u8(i: Int): Int = head[i].toInt() and 0xFF
        fun ascii(from: Int, until: Int): String =
            if (head.size < until) "" else String(head, from, until - from, Charsets.US_ASCII)
        // BMFF (MP4/MOV/M4A/3GP...): size(4) + "ftyp" + major brand.
        if (ascii(4, 8) == "ftyp") {
            val brand = ascii(8, 12).lowercase()
            return if (brand.startsWith("m4a") || brand.startsWith("m4b") ||
                brand.startsWith("m4p")
            ) {
                FileCategory.AUDIO
            } else {
                FileCategory.VIDEO
            }
        }
        // EBML (MKV/WEBM): the video lane owns it (audio-only EBML is
        // refused honestly by the category validators).
        if (u8(0) == 0x1A && u8(1) == 0x45 && u8(2) == 0xDF && u8(3) == 0xA3) {
            return FileCategory.VIDEO
        }
        if (ascii(0, 4) == "RIFF" && head.size >= 12) {
            return when (ascii(8, 12)) {
                "WAVE" -> FileCategory.AUDIO
                "AVI " -> FileCategory.VIDEO
                else -> null
            }
        }
        if (ascii(0, 4) == "fLaC") return FileCategory.AUDIO
        if (ascii(0, 4) == "OggS") return FileCategory.AUDIO
        // ADTS sync: the top 12 bits are all ones.
        if (u8(0) == 0xFF && (u8(1) and 0xF0) == 0xF0) return FileCategory.AUDIO
        // MP3: ID3 tag or MPEG frame sync.
        if (ascii(0, 3) == "ID3") return FileCategory.AUDIO
        if (u8(0) == 0xFF && (u8(1) and 0xE0) == 0xE0) return FileCategory.AUDIO
        return null
    }

    /**
     * True when [head] is a BMFF (`ftyp`) or EBML container — the
     * families whose VIDEO vs AUDIO category only parsed track
     * structure can decide (§13: audio-only MP4, video MP4, audio-only
     * WebM). Brands/extensions never decide these.
     */
    fun isSharedMediaContainer(head: ByteArray): Boolean {
        if (head.size < 8) return false
        fun u8(i: Int): Int = head[i].toInt() and 0xFF
        fun ascii(from: Int, until: Int): String =
            String(head, from, until - from, Charsets.US_ASCII)
        if (ascii(4, 8) == "ftyp") return true
        return u8(0) == 0x1A && u8(1) == 0x45 && u8(2) == 0xDF && u8(3) == 0xA3
    }

    /**
     * Phase 5A document/archive routing over the same sniffed head.
     * PDF/OLE/ZIP/text-plausible heads route to DOCUMENT (the document
     * validator classifies precisely; plain ZIPs answer UNSUPPORTED and
     * fall back to the archive lane); RAR/7Z magic routes to ARCHIVE
     * where the validator honestly reports unsupported. Text routing is
     * a *plausibility* gate only (no NULs, negligible controls, UTF-16
     * BOMs recognised) — the document validator makes the final call.
     */
    fun documentLane(head: ByteArray): SniffedLane? {
        if (head.size < 4) return null
        fun u8(i: Int): Int = head[i].toInt() and 0xFF
        fun ascii(from: Int, until: Int): String =
            if (head.size < until) "" else String(head, from, until - from, Charsets.US_ASCII)
        // ZIP local-header / empty-archive / spanned signatures.
        if (u8(0) == 0x50 && u8(1) == 0x4B &&
            ((u8(2) == 0x03 && u8(3) == 0x04) || (u8(2) == 0x05 && u8(3) == 0x06) ||
                (u8(2) == 0x07 && u8(3) == 0x08))
        ) {
            return SniffedLane(FileCategory.DOCUMENT, isZipContainer = true)
        }
        // PDF: "%PDF-" at offset 0 or within the first kilobyte (the
        // specification tolerates a garbage prefix; the validator
        // re-checks structure before anything publishes).
        if (ascii(0, 5) == "%PDF-") return SniffedLane(FileCategory.DOCUMENT)
        val pdfSearchLimit = minOf(head.size - 5, 1024)
        if (pdfSearchLimit >= 0) {
            for (i in 0..pdfSearchLimit) {
                if (ascii(i, i + 5) == "%PDF-") return SniffedLane(FileCategory.DOCUMENT)
            }
        }
        // OLE compound file (legacy DOC/XLS/PPT containers).
        if (u8(0) == 0xD0 && u8(1) == 0xCF && u8(2) == 0x11 && u8(3) == 0xE0 &&
            u8(4) == 0xA1 && u8(5) == 0xB1 && u8(6) == 0x1A && u8(7) == 0xE1
        ) {
            return SniffedLane(FileCategory.DOCUMENT)
        }
        // RAR / 7Z: archive lane, honestly unsupported by its validator.
        if (ascii(0, 4) == "Rar!" && u8(4) == 0x1A) {
            return SniffedLane(FileCategory.ARCHIVE)
        }
        if (u8(0) == 0x37 && u8(1) == 0x7A && u8(2) == 0xBC && u8(3) == 0xAF &&
            u8(4) == 0x27 && u8(5) == 0x1C
        ) {
            return SniffedLane(FileCategory.ARCHIVE)
        }
        return if (isPlausibleText(head)) SniffedLane(FileCategory.DOCUMENT) else null
    }

    private fun isPlausibleText(head: ByteArray): Boolean {
        if (head.isEmpty()) return false
        val sample = head.copyOf(minOf(head.size, 512))
        val hasUtf16Bom = sample.size >= 2 &&
            ((sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) ||
                (sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()))
        if (hasUtf16Bom) return true
        var controls = 0
        for (byte in sample) {
            val b = byte.toInt() and 0xFF
            if (b == 0) return false
            if (b < 0x09 || (b in 0x0E..0x1F) || b == 0x7F) controls++
        }
        return controls * 50 <= sample.size
    }
}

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
    /** Video/audio size ceiling for walk discoveries (Phase 5): large
     * recordings are validated by structure + sampled decode with
     * deferred hashing above the lazy-hash policy, never by full read. */
    val maxMediaFileBytes: Long = 16L * 1024 * 1024 * 1024,
    /** Bounded active-hash comparisons per source per scan. */
    val maxActiveHashChecks: Int = 100,
    /** Active rows hashed per candidate (same-size bucket). */
    val maxActiveRowsPerCandidate: Int = 3,
)
