package app.photorecovery.photo_recovery.engine.sources

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.toFileFormat
import app.photorecovery.photo_recovery.engine.coordinator.PerformanceMetrics
import app.photorecovery.photo_recovery.engine.validation.AndroidDecodeProber
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import app.photorecovery.photo_recovery.engine.validation.ImageHeaderParser
import app.photorecovery.photo_recovery.engine.validation.ResolverCandidateContentValidator
import app.photorecovery.photo_recovery.engine.volumes.StableVolumeIds
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Phase 3 bounded file-walk substrate: traversal (legacy `java.io` trees
 * and SAF document trees), magic-sniff prefiltering, genuine content
 * validation, active-media exclusion, identity claiming and honest
 * publication through [WalkPublicationLogic].
 *
 * Budgets ([WalkBudgets]) are hard caps owned by each source. Hitting a
 * cap never silently truncates results away: counters stop, the walked
 * state is recorded on the source outcome (`walk_budget_reached`), and
 * everything published so far stays published.
 */

/** Mutable per-scan accounting for one walk source. */
class WalkCounters(val sourceId: String) {
    var recordsInspected: Int = 0
    var rejectedOrdinary: Int = 0
    var identicalContentExtraCopies: Int = 0
    var invalidOrInaccessible: Int = 0
    var published: Int = 0
    var survivingCopiesValidated: Int = 0
    var thumbnailArtifactsValidated: Int = 0
    var hiddenArtifactsValidated: Int = 0
    var identityDuplicatesSuppressed: Int = 0
    var activeMediaExcluded: Int = 0
    var filteredIrrelevant: Int = 0
    var locationsInaccessible: Int = 0
    var directoriesInspected: Int = 0

    /** Bounded same-size active hash comparisons performed. */
    var activeHashChecks: Int = 0

    /** Candidates whose active check could not run (budget exhausted):
     * their active relationship is unknown, disclosed here (Phase 4). */
    var activeComparisonBudgetExhausted: Int = 0

    // Phase 4 carving accounting (zero for Phase 3 file sources).
    var containersDiscovered: Int = 0
    var containersInspected: Int = 0
    var bytesScanned: Long = 0L
    var signatureMatches: Int = 0
    var structurallyValidSegments: Int = 0
    var invalidSegments: Int = 0
    var truncatedSegments: Int = 0
    var embeddedImagesValidated: Int = 0
    var embeddedThumbnailsValidated: Int = 0
    var budgetLimitEvents: Int = 0

    // Phase 5 shared/backup/removable accounting.
    var messagingArtifactsValidated: Int = 0
    var backupArtifactsValidated: Int = 0
    var removableVolumeFilesInspected: Int = 0
    // Phase 5A document/archive accounting.
    var encryptedFiles: Int = 0
    var unsupportedFormats: Int = 0
    /** Shared-container files whose category was resolved by the
     * sibling media lane after the sniffed lane rejected (§13). */
    var categoryLaneFallbacks: Int = 0

    /** True when a hard budget stopped the walk early. */
    var budgetTruncated: Boolean = false

    /** Presentation-only: hashes already published by this source (FR-21). */
    val publishedHashes: MutableSet<String> = mutableSetOf()

    fun toOutcome(
        sessionId: String,
        status: SourceScanStatus,
        failureReason: FailureReason = FailureReason.NONE,
        detailCode: String? = null,
    ): SourceOutcome = SourceOutcome(
        sessionId = sessionId,
        sourceId = sourceId,
        status = status,
        candidatesEmitted = published,
        failureReason = failureReason,
        detailCode = detailCode,
        recordsInspected = recordsInspected,
        verifiedDeletedCandidates = 0,
        rejectedOrdinaryPhotos = rejectedOrdinary,
        identicalContentExtraCopies = identicalContentExtraCopies,
        invalidOrInaccessibleCount = invalidOrInaccessible,
        survivingCopiesValidated = survivingCopiesValidated,
        thumbnailArtifactsValidated = thumbnailArtifactsValidated,
        hiddenArtifactsValidated = hiddenArtifactsValidated,
        identityDuplicatesSuppressed = identityDuplicatesSuppressed,
        activeMediaExcluded = activeMediaExcluded,
        filteredIrrelevantCount = filteredIrrelevant,
        locationsInaccessible = locationsInaccessible,
        directoriesInspected = directoriesInspected,
        containersDiscovered = containersDiscovered,
        containersInspected = containersInspected,
        bytesScanned = bytesScanned,
        signatureMatches = signatureMatches,
        structurallyValidSegments = structurallyValidSegments,
        invalidSegments = invalidSegments,
        truncatedSegments = truncatedSegments,
        embeddedImagesValidated = embeddedImagesValidated,
        embeddedThumbnailsValidated = embeddedThumbnailsValidated,
        activeComparisonBudgetExhausted = activeComparisonBudgetExhausted,
        budgetLimitEvents = budgetLimitEvents,
        messagingArtifactsValidated = messagingArtifactsValidated,
        backupArtifactsValidated = backupArtifactsValidated,
        removableVolumeFilesInspected = removableVolumeFilesInspected,
        encryptedFileCount = encryptedFiles,
        unsupportedFormatCount = unsupportedFormats,
    )
}

/** One discovered file, normalised across legacy and SAF planes. */
data class WalkItem(
    val identityKeys: Set<String>,
    val locatorKind: LocatorKind,
    val locatorUri: String,
    val volumeId: String,
    val isRemovableVolume: Boolean,
    val displayName: String,
    /** Declared size; -1 when the provider does not report one. */
    val declaredSizeBytes: Long,
    val lastModifiedMs: Long,
    /** Lower-cased volume-relative directory segments (excl. file name). */
    val pathSegmentsLower: List<String>,
    val inNomediaDir: Boolean,
    val hasUsableExtension: Boolean,
    /** Canonical absolute path for index identity, when derivable. */
    val canonicalPathForIndex: String?,
    val opener: () -> InputStream?,
)

/** Shared traversal state: cycle prevention + budget stop. */
class WalkTraversalState(
    val visitedCanonicalDirs: MutableSet<String> = mutableSetOf(),
    @Volatile var stopped: Boolean = false,
    /** Files listed this run (traversal position; checkpoint basis). */
    @Volatile var filesSeen: Long = 0L,
    /** Files to skip this run (Phase 4 continuation from checkpoint). */
    @Volatile var skipFilesRemaining: Long = 0L,
)

/**
 * Phase 4 continuation checkpoints: per-source traversal positions
 * (files already seen in deterministic traversal order) persisted
 * in-memory across scans of one engine lifetime. A checkpoint advances
 * monotonically while a walk is budget-truncated or cancelled, and is
 * cleared the moment a walk completes every root — continuation never
 * silently loses coverage, and a fresh scan never inherits stale state.
 */
class WalkCheckpointStore {
    private val positions = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun load(sourceId: String): Long = positions[sourceId] ?: 0L

    fun save(sourceId: String, inspectedFiles: Long) {
        positions[sourceId] = inspectedFiles
    }

    fun clear(sourceId: String) {
        positions.remove(sourceId)
    }

    fun clearAll() {
        positions.clear()
    }
}

/** Whether a seed root existed and could be listed. */
enum class RootProbe { READABLE, ABSENT, INACCESSIBLE }

/** Stream opener over raw files (the FILE_PATH plane of the validator). */
object FileStreamOpener : ContentOpener {
    override fun open(locatorUri: String): InputStream? = try {
        val file = File(locatorUri)
        if (file.isFile) file.inputStream() else null
    } catch (e: Exception) {
        null
    }
}

/** Genuine photo validation over raw file bytes (same pipeline as E1). */
fun filePathContentValidator(): CandidateContentValidator =
    ResolverCandidateContentValidator(
        opener = FileStreamOpener,
        prober = AndroidDecodeProber(
            opener = FileStreamOpener,
            // Streaming file source (invoked only from the API 28+
            // HEIF/AVIF branch): the decoder reads the file directly
            // instead of copying it into memory (§15).
            streamingSource = { locatorUri ->
                try {
                    val file = File(locatorUri)
                    if (file.isFile) ImageDecoder.createSource(file) else null
                } catch (e: Exception) {
                    null
                }
            },
        ),
    )

/**
 * The per-file pipeline shared by all walk sources:
 * size prefilter → magic sniff → full content validation → relevance →
 * active exclusion → publication gate → identity claim → emit.
 */
class WalkFileProcessor(
    private val sourceKind: WalkSourceKind,
    private val sourceId: String,
    private val sessionId: String,
    private val budgets: WalkBudgets,
    private val counters: WalkCounters,
    private val activeIndex: SharedActiveMediaIndex,
    private val identityRegistry: WalkIdentityRegistry,
    private val fileValidator: CandidateContentValidator,
    private val uriValidator: CandidateContentValidator,
    /** Phase 5 category validators for walk-discovered video/audio.
     * Plane-agnostic (file paths and content URIs both validate); null
     * keeps A/V lanes honestly unsupported instead of fake-publishing. */
    private val videoValidator: ContentValidator? = null,
    private val audioValidator: ContentValidator? = null,
    /** Phase 5A document/archive validators (plane-agnostic like the
     * media validators; null keeps those lanes honestly unsupported). */
    private val documentValidator: ContentValidator? = null,
    private val archiveValidator: ContentValidator? = null,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun process(item: WalkItem, emit: suspend (RecoveryCandidate) -> Unit) {
        counters.recordsInspected++
        if (item.isRemovableVolume) counters.removableVolumeFilesInspected++

        // Do not suppress by path/SAF/MediaStore identity before reading
        // current bytes: the same locator can change during a scan, and a
        // later plane may carry stronger evidence. Reconciliation below
        // performs deterministic identity merging after validation.

        val declaredSize = item.declaredSizeBytes
        // Category-agnostic prefilter: bytes decide the category lane, so
        // the photo-only size ceiling cannot be applied before sniffing.
        if (declaredSize >= 0 &&
            (declaredSize < budgets.minFileBytes || declaredSize > budgets.maxMediaFileBytes)
        ) {
            counters.invalidOrInaccessible++
            return
        }

        // Magic sniff first: ≤64 KiB decides the category lane before any
        // full streaming hash. Extensionless/hidden files are judged purely
        // on bytes, exactly like named ones.
        val lane = sniffCategory(item) ?: run {
            counters.invalidOrInaccessible++
            return
        }
        // Per-category size ceiling (photos keep the Phase 3 bound).
        if (lane.category == FileCategory.PHOTO && declaredSize >= 0 &&
            declaredSize > budgets.maxFileBytes
        ) {
            counters.invalidOrInaccessible++
            return
        }

        var category = lane.category

        // Category-isolated validation. Photos keep the Phase 2 pipeline
        // (measured dims + verified hash always); video/audio go through
        // their category validators (structure + sampled decode; the hash
        // may be legitimately deferred for large recordings — never
        // fabricated, and a deferred hash never proves active equality).
        var width: Int? = null
        var height: Int? = null
        var durationMs: Long? = null
        var sha: String? = null
        var hashState = HashVerificationState.UNVERIFIED
        var sampledFrame = false
        var photoFormat = ImageFormat.UNKNOWN
        var validatedFormat = FileFormat.UNKNOWN
        var validatedMime: String? = null
        var validatedSize = 0L
        var pageCount: Int? = null
        var validatedEncrypted = false
        val contentValidationStartedNs = System.nanoTime()
        try {
            when (category) {
            FileCategory.PHOTO -> {
                val validation = try {
                    val validator = if (item.locatorKind == LocatorKind.FILE_PATH) {
                        fileValidator
                    } else {
                        uriValidator
                    }
                    validator.validate(item.locatorUri)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (validation == null || !validation.isValid ||
                    validation.widthPx == null || validation.heightPx == null ||
                    validation.sha256 == null
                ) {
                    counters.invalidOrInaccessible++
                    return
                }
                width = validation.widthPx
                height = validation.heightPx
                sha = validation.sha256
                hashState = HashVerificationState.VERIFIED
                photoFormat = validation.format
                validatedFormat = validation.format.toFileFormat()
                validatedSize = validation.sizeBytes
            }

            FileCategory.VIDEO, FileCategory.AUDIO -> {
                suspend fun validateWith(
                    which: FileCategory,
                ): app.photorecovery.photo_recovery.engine.validation.ContentValidationResult? {
                    val v = if (which == FileCategory.VIDEO) {
                        videoValidator
                    } else {
                        audioValidator
                    }
                    if (v == null || v.category != which) return null
                    val result = try {
                        v.validate(item.locatorUri)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    } ?: return null
                    if (!result.isValid) return result
                    // Validators are category-specific, but do not let a
                    // misrouted or faulty implementation publish a format
                    // that belongs to another category.
                    if (FileFormatRegistry.categoryOf(result.fileFormat) != which) {
                        return null
                    }
                    // BMFF/EBML sniffing is intentionally broad. Only the
                    // validated container-level formats can cross lanes;
                    // arbitrary audio labels (for example MP3 for MP4 bytes)
                    // cannot turn one container family into another category.
                    if (lane.sharedMediaContainer) {
                        val coherentSharedFormat = when (which) {
                            FileCategory.AUDIO -> result.fileFormat == FileFormat.M4A
                            FileCategory.VIDEO -> result.fileFormat in setOf(
                                FileFormat.MP4,
                                FileFormat.MOV,
                                FileFormat.MKV,
                                FileFormat.WEBM,
                                FileFormat.THREE_GP,
                            )
                            else -> false
                        }
                        if (!coherentSharedFormat) return null
                    }
                    return result
                }
                var result = validateWith(category)
                // Shared-container category resolution (§13): BMFF/EBML
                // VIDEO-vs-AUDIO is decided by parsed tracks, never by
                // sniffed brand. When the sniffed lane rejects a shared
                // container, the sibling lane gets exactly one chance;
                // the category follows the VALIDATING lane. Fail-closed:
                // if neither lane validates, the file is rejected.
                if ((result == null || !result.isValid) &&
                    lane.sharedMediaContainer
                ) {
                    val sibling = if (category == FileCategory.VIDEO) {
                        FileCategory.AUDIO
                    } else {
                        FileCategory.VIDEO
                    }
                    val siblingResult = validateWith(sibling)
                    if (siblingResult != null && siblingResult.isValid) {
                        result = siblingResult
                        category = sibling
                        counters.categoryLaneFallbacks++
                    }
                }
                if (result == null || !result.isValid) {
                    if (result?.status == ValidationStatus.UNSUPPORTED_FORMAT) {
                        counters.unsupportedFormats++
                    }
                    counters.invalidOrInaccessible++
                    return
                }
                // Dimensions travel together or not at all (candidate
                // invariant); unmeasured dims stay honestly null.
                if (result.widthPx != null && result.heightPx != null) {
                    width = result.widthPx
                    height = result.heightPx
                }
                durationMs = result.durationMs
                sha = result.sha256
                hashState = result.hashVerificationState
                sampledFrame = result.sampledFrameDecoded
                validatedFormat = result.fileFormat
                validatedMime = result.mimeType
                validatedSize = result.sizeBytes
            }

            FileCategory.DOCUMENT, FileCategory.ARCHIVE -> {
                val primaryValidator = if (category == FileCategory.DOCUMENT) {
                    documentValidator
                } else {
                    archiveValidator
                }
                var result = try {
                    primaryValidator?.validate(item.locatorUri)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                // ZIP-container isolation (Phase 5A): the document lane
                // answers UNSUPPORTED_FORMAT for a plain ZIP package;
                // only then may the archive lane judge it — and only
                // into the ARCHIVE category, never as a document. A
                // broken document package (INVALID) never falls back.
                if (category == FileCategory.DOCUMENT && lane.isZipContainer &&
                    result?.status == ValidationStatus.UNSUPPORTED_FORMAT
                ) {
                    val archiveResult = try {
                        archiveValidator?.validate(item.locatorUri)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (archiveResult != null &&
                        (archiveResult.isValid || archiveResult.encrypted)
                    ) {
                        category = FileCategory.ARCHIVE
                        result = archiveResult
                    }
                }
                // Identified-but-unreadable encrypted structures (§7)
                // fall through as honest records instead of returning:
                // genuine format identity, UNSUPPORTED_FORMAT status at
                // construction, no content preview, no restore. The
                // provenance/active rules below still decide whether
                // the record may publish at all.
                val identifiedEncrypted = result != null && !result.isValid &&
                    result.encrypted && result.fileFormat != FileFormat.UNKNOWN
                if (result == null || (!result.isValid && !identifiedEncrypted)) {
                    if (result?.status == ValidationStatus.UNSUPPORTED_FORMAT) {
                        counters.unsupportedFormats++
                    }
                    if (result?.encrypted == true) counters.encryptedFiles++
                    counters.invalidOrInaccessible++
                    return
                }
                if (result.encrypted) counters.encryptedFiles++
                durationMs = result.durationMs
                pageCount = result.pageCount
                sha = result.sha256
                hashState = result.hashVerificationState
                sampledFrame = result.sampledFrameDecoded
                validatedFormat = result.fileFormat
                validatedMime = result.mimeType
                validatedSize = result.sizeBytes
                validatedEncrypted = result.encrypted
            }

            else -> {
                counters.invalidOrInaccessible++
                return
            }
            }
        } finally {
            PerformanceMetrics.increment("walk_content_validation_runs")
            PerformanceMetrics.recordDurationMs(
                "walk_content_validation_ms",
                System.nanoTime() - contentValidationStartedNs,
            )
        }
        val longestEdge = if (width != null && height != null) maxOf(width, height) else 0

        val fileNameLower = item.displayName.lowercase()
        // Photo dimension/asset relevance rules are photo-scoped by
        // construction (Phase 5): video/audio are never filtered by them,
        // and no photo rule is ever applied to another category.
        val irrelevant = category == FileCategory.PHOTO &&
            WalkRelevanceLogic.isIrrelevant(
                fileNameLower = fileNameLower,
                pathSegmentsLower = item.pathSegmentsLower,
                longestEdgePx = longestEdge,
                applySizeRule = sourceKind != WalkSourceKind.THUMBNAIL_STORES,
            )

        val index = activeIndex.get(category)
        val isActivePath = item.canonicalPathForIndex?.let { index.isActivePath(it) } == true

        // Bounded same-size hash comparison against active media of the
        // SAME category. Format is not an input: byte equality is the
        // evidence. A deferred hash proves nothing either way.
        var hashMatchesActive = false
        var hashCheckIncomplete = false
        if (!isActivePath) {
            if (sha == null) {
                // Deferred hash: active byte-equality cannot be proven or
                // disproven. The relationship stays honestly unknown —
                // never presented as "no active copy".
                hashCheckIncomplete = true
            } else {
                val bucket = index.bySize[validatedSize]
                if (!bucket.isNullOrEmpty()) {
                    if (counters.activeHashChecks >= budgets.maxActiveHashChecks) {
                        // Relationship honestly unknown (Phase 4 correction):
                        // disclosed in diagnostics, never assumed absent.
                        counters.activeComparisonBudgetExhausted++
                        hashCheckIncomplete = true
                    } else {
                        val toExamine = minOf(bucket.size, budgets.maxActiveRowsPerCandidate)
                        counters.activeHashChecks += toExamine
                        val activeComparisonStartedNs = System.nanoTime()
                        try {
                            hashMatchesActive = if (category == FileCategory.PHOTO) {
                                index.hasActiveHashMatch(
                                    sizeBytes = validatedSize,
                                    sha256 = sha,
                                    validator = uriValidator,
                                    maxRowsToHash = toExamine,
                                )
                            } else {
                                val categoryValidator = if (category == FileCategory.VIDEO) {
                                    videoValidator
                                } else {
                                    audioValidator
                                }
                                categoryValidator != null && index.hasActiveHashMatchGeneric(
                                    sizeBytes = validatedSize,
                                    sha256 = sha,
                                    validator = categoryValidator,
                                    maxRowsToHash = toExamine,
                                )
                            }
                        } finally {
                            PerformanceMetrics.increment("active_media_hash_comparisons")
                            PerformanceMetrics.recordDurationMs(
                                "active_media_hash_comparison_ms",
                                System.nanoTime() - activeComparisonStartedNs,
                            )
                        }
                    }
                }
            }
        }

        val tiedToActive = category == FileCategory.PHOTO &&
            sourceKind == WalkSourceKind.THUMBNAIL_STORES &&
            index.thumbnailTiedToActive(fileNameLower, longestEdge)

        val locationKind = WalkLocationClassifier.kindOf(
            segments = item.pathSegmentsLower,
            inNomediaDir = item.inNomediaDir,
            extensionless = !item.hasUsableExtension,
        )

        val domain = WalkDomainClassifier.classifySegments(
            item.pathSegmentsLower, item.isRemovableVolume,
        )

        when (
            val decision = WalkPublicationLogic.decide(
                sourceKind = sourceKind,
                locationKind = locationKind,
                hasUsableExtension = item.hasUsableExtension,
                isActivePath = isActivePath,
                hashMatchesActive = hashMatchesActive,
                thumbnailTiedToActive = tiedToActive,
                irrelevant = irrelevant,
                domain = domain,
            )
        ) {
            WalkPublication.ExcludeActive -> counters.activeMediaExcluded++
            WalkPublication.FilteredIrrelevant -> counters.filteredIrrelevant++
            WalkPublication.RejectOrdinary -> counters.rejectedOrdinary++
            is WalkPublication.Publish -> {
                val keys = item.identityKeys +
                    item.canonicalPathForIndex
                        ?.let { index.uriByPath[it] }
                        ?.let { WalkIdentityRegistry.mediaKey(it) }
                        ?.let { setOf(it) }.orEmpty()
                val firstPhysicalClaim = identityRegistry.tryClaim(keys)
                // Every validated rediscovery reaches the coordinator so
                // stronger evidence can update the retained item. The
                // identity registry is bookkeeping, never a suppression
                // veto; exact unique counts are reconciler/store-derived.
                if (firstPhysicalClaim && sha != null && !counters.publishedHashes.add(sha)) {
                    counters.identicalContentExtraCopies++
                }
                val candidate = RecoveryCandidate(
                    candidateId = candidateIdFor(item, sourceKind) + when (category) {
                        FileCategory.VIDEO -> ":v"
                        FileCategory.AUDIO -> ":a"
                        else -> ""
                    },
                    sessionId = sessionId,
                    sourceId = sourceId,
                    domain = domain,
                    volumeId = item.volumeId,
                    locatorKind = item.locatorKind,
                    locatorUri = item.locatorUri,
                    format = photoFormat,
                    widthPx = width,
                    heightPx = height,
                    sizeBytes = validatedSize,
                    capturedAtEpochMs = item.lastModifiedMs.takeIf { it > 0L },
                    discoveredAtEpochMs = clock(),
                    evidenceTier = decision.evidenceTier,
                    // Quality classes are a photo concept; video/audio
                    // honestly report UNKNOWN rather than borrowing one.
                    qualityClass = if (category == FileCategory.PHOTO) {
                        MediaStoreTrashLogic.qualityClass(width!!, height!!)
                    } else {
                        QualityClass.UNKNOWN
                    },
                    existingMediaRelationship = if (hashCheckIncomplete) {
                        ExistingMediaRelationship.UNKNOWN
                    } else {
                        ExistingMediaRelationship.NONE
                    },
                    sha256 = sha,
                    // §7: encrypted identified records are never
                    // represented as content-validated.
                    validationStatus = if (validatedEncrypted) {
                        ValidationStatus.UNSUPPORTED_FORMAT
                    } else {
                        ValidationStatus.VALID
                    },
                    accessibility = CandidateAccessibility.ACCESSIBLE,
                    // No safe restoration handler exists for walk-surfaced
                    // copies in this build (general copy restore is the
                    // Phase 8 handler). Never offer restore for these.
                    restorationEligibility =
                        app.photorecovery.photo_recovery.engine.model.RestorationEligibility.INELIGIBLE,
                    displayName = item.displayName,
                    recoveryClass = decision.recoveryClass,
                    category = category,
                    fileFormat = validatedFormat,
                    mimeType = validatedMime ?: FileFormatRegistry.mimeTypeOf(validatedFormat),
                    durationMs = durationMs,
                    pageCount = pageCount,
                    encrypted = validatedEncrypted,
                    hashVerificationState = hashState,
                    // Video previews exist only when the validator decoded
                    // a genuine frame; audio has no still preview (explicit
                    // playback only, never autoplay).
                    previewAvailable = when (category) {
                        FileCategory.PHOTO -> true
                        FileCategory.VIDEO -> sampledFrame
                        // Documents: PDF page render / text excerpt /
                        // package text extraction; encrypted documents
                        // honestly report unavailable.
                        FileCategory.DOCUMENT -> !validatedEncrypted
                        FileCategory.ARCHIVE -> true
                        else -> false
                    },
                    exactDuplicateGroupId = sha?.let {
                        MediaStoreTrashLogic.identicalContentGroupId(it)
                    },
                )
                emit(candidate)
                if (firstPhysicalClaim) counters.published++
                when (decision.recoveryClass) {
                    app.photorecovery.photo_recovery.engine.model.RecoveryClass.CACHED_OR_THUMBNAIL ->
                        counters.thumbnailArtifactsValidated++

                    else -> counters.survivingCopiesValidated++
                }
                if (locationKind == WalkLocationKind.HIDDEN_TEMP ||
                    !item.hasUsableExtension
                ) {
                    counters.hiddenArtifactsValidated++
                }
                when (domain) {
                    SourceDomain.MESSAGING_SHARED -> counters.messagingArtifactsValidated++
                    SourceDomain.BACKUP_SHARED -> counters.backupArtifactsValidated++
                    else -> Unit
                }
            }
        }
    }

    /**
     * Category lane from the first bytes (Phase 5): photo headers first,
     * then video/audio magic routing. Null = unreadable or unrecognized
     * bytes; the caller counts invalid either way and never guesses.
     * Routing is a heuristic only — the category validator is the sole
     * authority on validity for its lane.
     */
    private fun sniffCategory(item: WalkItem): SniffedLane? {
        val stream = try {
            item.opener()
        } catch (e: Exception) {
            null
        } ?: return null
        return try {
            stream.use { input ->
                val buffer = ByteArray(SNIFF_CAP_BYTES)
                var read = 0
                while (read < buffer.size) {
                    val n = input.read(buffer, read, buffer.size - read)
                    if (n < 0) break
                    if (n == 0) continue
                    read += n
                }
                if (read <= 0) {
                    null
                } else {
                    val head = if (read == buffer.size) buffer else buffer.copyOf(read)
                    when {
                        ImageHeaderParser.parse(head) != null ->
                            SniffedLane(FileCategory.PHOTO)

                        else -> WalkMediaSniffer.categoryOf(head)
                            ?.let {
                                SniffedLane(
                                    category = it,
                                    sharedMediaContainer =
                                        WalkMediaSniffer.isSharedMediaContainer(head),
                                )
                            }
                            ?: WalkMediaSniffer.documentLane(head)
                    }
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun candidateIdFor(item: WalkItem, kind: WalkSourceKind): String {
        val prefix = when (kind) {
            WalkSourceKind.HIDDEN_SURVIVORS -> "e3h:"
            WalkSourceKind.THUMBNAIL_STORES -> "e4t:"
            WalkSourceKind.CACHE_SURVIVORS -> "e3c:"
        }
        val identityMaterial = item.canonicalPathForIndex
            ?: item.identityKeys.minOrNull().orEmpty()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(identityMaterial.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return prefix + hex.take(24)
    }

    private companion object {
        const val SNIFF_CAP_BYTES = 64 * 1024
    }
}

/** Bounded `java.io` DFS walker for the legacy plane. */
object LegacyTreeWalker {

    /**
     * Walks [seedDir] (already probed readable). [seedSegmentsLower] are
     * the volume-relative segments of the seed itself (e.g. `["dcim"]`).
     * Directory segments in [pruneDirNamesLower] are never descended.
     */
    suspend fun walk(
        seedDir: File,
        seedSegmentsLower: List<String>,
        volumeId: String,
        isRemovableVolume: Boolean,
        budgets: WalkBudgets,
        counters: WalkCounters,
        state: WalkTraversalState,
        pruneDirNamesLower: Set<String>,
        denyRelativePrefixesLower: Set<String>,
        checkActive: () -> Unit,
        onFile: suspend (WalkItem) -> Unit,
    ) {
        val seedCanonical = canonicalOfOrNull(seedDir)
        if (seedCanonical == null) {
            counters.locationsInaccessible++
            return
        }
        if (!state.visitedCanonicalDirs.add(seedCanonical)) return
        walkDir(
            rootCanonical = seedCanonical,
            dir = seedDir,
            segmentsLower = seedSegmentsLower,
            depth = 0,
            inNomediaInherited = false,
            volumeId = volumeId,
            isRemovableVolume = isRemovableVolume,
            budgets = budgets,
            counters = counters,
            state = state,
            pruneDirNamesLower = pruneDirNamesLower,
            denyRelativePrefixesLower = denyRelativePrefixesLower,
            checkActive = checkActive,
            onFile = onFile,
        )
    }

    private suspend fun walkDir(
        rootCanonical: String,
        dir: File,
        segmentsLower: List<String>,
        depth: Int,
        inNomediaInherited: Boolean,
        volumeId: String,
        isRemovableVolume: Boolean,
        budgets: WalkBudgets,
        counters: WalkCounters,
        state: WalkTraversalState,
        pruneDirNamesLower: Set<String>,
        denyRelativePrefixesLower: Set<String>,
        checkActive: () -> Unit,
        onFile: suspend (WalkItem) -> Unit,
    ) {
        if (state.stopped) return
        val entries = try {
            dir.listFiles()
        } catch (e: Exception) {
            null
        }
        if (entries == null) {
            counters.locationsInaccessible++
            return
        }
        counters.directoriesInspected++
        val inNomedia = inNomediaInherited ||
            entries.any { it.name.equals(".nomedia", ignoreCase = true) }
        val ordered = entries.sortedBy { it.name.lowercase() }
        var examined = 0
        for (entry in ordered) {
            if (state.stopped) return
            if (examined >= budgets.maxEntriesPerDir) {
                counters.budgetTruncated = true
                return
            }
            examined++
            checkActive()
            val nameLower = entry.name.lowercase()
            if (entry.isDirectory) {
                if (depth >= budgets.maxDepth) continue
                if (nameLower in pruneDirNamesLower) continue
                val childSegments = segmentsLower + nameLower
                if (isDenied(childSegments, denyRelativePrefixesLower)) continue
                if (isAndroidDataOrObb(childSegments)) continue
                val canonical = canonicalOfOrNull(entry)
                if (canonical == null) {
                    // Unknown physical identity cannot safely participate in
                    // either cycle detection or root confinement.
                    counters.locationsInaccessible++
                    continue
                }
                // Confinement (Phase 4 correction): a symlinked directory
                // escaping the authorised seed root is never descended.
                if (!isInsideRoot(rootCanonical, canonical)) {
                    counters.locationsInaccessible++
                    continue
                }
                if (!state.visitedCanonicalDirs.add(canonical)) continue
                walkDir(
                    rootCanonical = rootCanonical,
                    dir = entry,
                    segmentsLower = childSegments,
                    depth = depth + 1,
                    inNomediaInherited = inNomedia,
                    volumeId = volumeId,
                    isRemovableVolume = isRemovableVolume,
                    budgets = budgets,
                    counters = counters,
                    state = state,
                    pruneDirNamesLower = pruneDirNamesLower,
                    denyRelativePrefixesLower = denyRelativePrefixesLower,
                    checkActive = checkActive,
                    onFile = onFile,
                )
            } else if (entry.isFile) {
                state.filesSeen++
                if (state.filesSeen > budgets.maxFilesTraversed) {
                    counters.budgetTruncated = true
                    counters.budgetLimitEvents++
                    state.stopped = true
                    return
                }
                if (state.skipFilesRemaining > 0L) {
                    // Continuation: already covered by a previous scan.
                    state.skipFilesRemaining--
                    continue
                }
                if (counters.recordsInspected >= budgets.maxFilesInspected) {
                    counters.budgetTruncated = true
                    state.stopped = true
                    return
                }
                val canonical = canonicalOfOrNull(entry)
                if (canonical == null) {
                    counters.locationsInaccessible++
                    continue
                }
                // Confinement: symlinked files must stay inside the
                // authorised seed root (Phase 4 correction).
                if (!isInsideRoot(rootCanonical, canonical)) {
                    counters.locationsInaccessible++
                    continue
                }
                onFile(
                    WalkItem(
                        identityKeys = setOf(WalkIdentityRegistry.pathKey(canonical)),
                        locatorKind = LocatorKind.FILE_PATH,
                        locatorUri = entry.absolutePath,
                        volumeId = volumeId,
                        isRemovableVolume = isRemovableVolume,
                        displayName = entry.name,
                        declaredSizeBytes = try {
                            entry.length()
                        } catch (e: Exception) {
                            -1L
                        },
                        lastModifiedMs = try {
                            entry.lastModified()
                        } catch (e: Exception) {
                            0L
                        },
                        pathSegmentsLower = segmentsLower,
                        inNomediaDir = inNomedia,
                        hasUsableExtension = hasUsableExtension(entry.name),
                        canonicalPathForIndex = canonical,
                        opener = { FileStreamOpener.open(entry.absolutePath) },
                    ),
                )
            }
        }
    }

    /** Restored-output trees (Pictures/File Recovery/…) are never rediscovered. */
    fun isDenied(segmentsLower: List<String>, denyRelativePrefixesLower: Set<String>): Boolean {
        if (denyRelativePrefixesLower.isEmpty()) return false
        val joined = segmentsLower.joinToString("/")
        return denyRelativePrefixesLower.any { prefix ->
            joined == prefix || joined.startsWith("$prefix/")
        }
    }

    /** `Android/data` and `Android/obb` are app-private: never descended. */
    fun isAndroidDataOrObb(segmentsLower: List<String>): Boolean {
        for (i in 0 until segmentsLower.size - 1) {
            if (segmentsLower[i] == "android" &&
                (segmentsLower[i + 1] == "data" || segmentsLower[i + 1] == "obb")
            ) {
                return true
            }
        }
        return false
    }

    fun hasUsableExtension(fileName: String): Boolean {
        val dot = fileName.lastIndexOf('.')
        return dot > 0 && dot < fileName.length - 1
    }

    private val nioPathType by lazy {
        try {
            // Loaded by name so Android API 24 does not resolve java.nio.file
            // classes that were added to Android in API 26.
            Class.forName("java.nio.file.Path")
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    private val fileToPathMethod by lazy {
        if (nioPathType == null) return@lazy null
        try {
            File::class.java.getMethod("toPath")
        } catch (_: Exception) {
            null
        }
    }

    private val linkOptionArrayClass by lazy {
        if (nioPathType == null) return@lazy null
        try {
            java.lang.reflect.Array.newInstance(
                Class.forName("java.nio.file.LinkOption"), 0,
            ).javaClass
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    private val pathToRealPathMethod by lazy {
        try {
            val pathInterface = nioPathType ?: return@lazy null
            val optionsType = linkOptionArrayClass ?: return@lazy null
            // Look up the public interface method, never a provider's
            // potentially non-public concrete Path implementation.
            pathInterface.getMethod("toRealPath", optionsType)
        } catch (_: Exception) {
            null
        }
    }

    private fun realPathOrNull(file: File): String? {
        return try {
            val fileToPath = fileToPathMethod ?: return null
            val pathToRealPath = pathToRealPathMethod ?: return null
            val optionsArrayType = linkOptionArrayClass ?: return null
            val path = fileToPath.invoke(file) ?: return null
            // Empty LinkOption[] uses the API default, which follows links.
            val options = java.lang.reflect.Array.newInstance(
                optionsArrayType.componentType, 0,
            )
            // Method.invoke is itself varargs. Spread a one-element Object[]
            // so its sole target argument is the LinkOption[] (not a nested
            // Object[] that fails argument matching and gets silently lost).
            val invocationArguments = arrayOf<Any?>(options)
            pathToRealPath.invoke(path, *invocationArguments)?.toString()
        } catch (_: Exception) {
            // On runtimes that have NIO, failure to obtain a physical path is
            // unresolved identity, not permission to trust a lexical path.
            null
        } catch (_: LinkageError) {
            null
        }
    }

    /** Strict physical path when available; null means unsafe to traverse. */
    fun canonicalOfOrNull(file: File): String? {
        // API 24 has no java.nio.file.Path. File.canonicalPath is the supported
        // Android fallback; on API 26+ and the JVM, require toRealPath so
        // symlink aliases cannot bypass cycle detection or root confinement.
        if (nioPathType != null) return realPathOrNull(file)
        return try {
            file.canonicalPath
        } catch (_: Exception) {
            null
        }
    }

    /** Test/utility form that fails loudly rather than inventing an identity. */
    fun canonicalOf(file: File): String =
        requireNotNull(canonicalOfOrNull(file)) { "physical_path_unresolved" }

    /** True when [canonicalPath] is the root itself or beneath it. */
    fun isInsideRoot(rootCanonical: String, canonicalPath: String): Boolean {
        if (canonicalPath == rootCanonical) return true
        val rootPrefix = if (rootCanonical.endsWith(File.separator)) {
            rootCanonical
        } else {
            rootCanonical + File.separator
        }
        return canonicalPath.startsWith(rootPrefix)
    }
}

/** Bounded SAF document-tree walker for user-granted folders. */
object SafTreeWalker {

    /**
     * Walks one granted tree. [volumeRootPath] (when known) normalises
     * document ids to absolute paths so SAF and legacy identities meet.
     */
    suspend fun walk(
        root: DocumentFile,
        treeVolumeId: String,
        volumeRootPath: String?,
        isRemovableVolume: Boolean,
        budgets: WalkBudgets,
        counters: WalkCounters,
        state: WalkTraversalState,
        openStream: (Uri) -> InputStream?,
        checkActive: () -> Unit,
        onFile: suspend (WalkItem) -> Unit,
    ) {
        val rootSegments = relativeDocSegments(root, volumeRootPath).map { it.lowercase() }
        walkDir(
            dir = root,
            segmentsLower = rootSegments,
            depth = 0,
            inNomediaInherited = false,
            treeVolumeId = treeVolumeId,
            volumeRootPath = volumeRootPath,
            isRemovableVolume = isRemovableVolume,
            budgets = budgets,
            counters = counters,
            state = state,
            openStream = openStream,
            checkActive = checkActive,
            onFile = onFile,
        )
    }

    private suspend fun walkDir(
        dir: DocumentFile,
        segmentsLower: List<String>,
        depth: Int,
        inNomediaInherited: Boolean,
        treeVolumeId: String,
        volumeRootPath: String?,
        isRemovableVolume: Boolean,
        budgets: WalkBudgets,
        counters: WalkCounters,
        state: WalkTraversalState,
        openStream: (Uri) -> InputStream?,
        checkActive: () -> Unit,
        onFile: suspend (WalkItem) -> Unit,
    ) {
        if (state.stopped) return
        val children = try {
            dir.listFiles()
        } catch (e: Exception) {
            null
        }
        if (children == null) {
            counters.locationsInaccessible++
            return
        }
        counters.directoriesInspected++
        val inNomedia = inNomediaInherited ||
            children.any { (it.name ?: "").equals(".nomedia", ignoreCase = true) }
        val ordered = children.sortedBy { (it.name ?: "").lowercase() }
        var examined = 0
        for (child in ordered) {
            if (state.stopped) return
            if (examined >= budgets.maxEntriesPerDir) {
                counters.budgetTruncated = true
                return
            }
            examined++
            checkActive()
            val name = child.name ?: lastSegmentOf(child)
            val nameLower = name.lowercase()
            if (child.isDirectory) {
                if (depth >= budgets.maxDepth) continue
                val childSegments = segmentsLower + nameLower
                if (LegacyTreeWalker.isAndroidDataOrObb(childSegments)) continue
                walkDir(
                    dir = child,
                    segmentsLower = childSegments,
                    depth = depth + 1,
                    inNomediaInherited = inNomedia,
                    treeVolumeId = treeVolumeId,
                    volumeRootPath = volumeRootPath,
                    isRemovableVolume = isRemovableVolume,
                    budgets = budgets,
                    counters = counters,
                    state = state,
                    openStream = openStream,
                    checkActive = checkActive,
                    onFile = onFile,
                )
            } else if (child.isFile) {
                state.filesSeen++
                if (state.filesSeen > budgets.maxFilesTraversed) {
                    counters.budgetTruncated = true
                    counters.budgetLimitEvents++
                    state.stopped = true
                    return
                }
                if (state.skipFilesRemaining > 0L) {
                    state.skipFilesRemaining--
                    continue
                }
                if (counters.recordsInspected >= budgets.maxFilesInspected) {
                    counters.budgetTruncated = true
                    state.stopped = true
                    return
                }
                val documentId = documentIdOf(child)
                val volumeId = volumeIdFor(treeVolumeId, documentId)
                val normalizedPath = normalizedPath(documentId, volumeRootPath)
                val keys = mutableSetOf<String>()
                if (documentId != null) {
                    keys.add(WalkIdentityRegistry.safKey(volumeId, documentId))
                }
                if (normalizedPath != null) {
                    keys.add(WalkIdentityRegistry.pathKey(normalizedPath))
                }
                val childSegments = relativeDocSegments(child, volumeRootPath)
                    .dropLast(1)
                    .map { it.lowercase() }
                    .ifEmpty { segmentsLower }
                onFile(
                    WalkItem(
                        identityKeys = keys,
                        locatorKind = LocatorKind.SAF_URI,
                        locatorUri = child.uri.toString(),
                        volumeId = volumeId,
                        isRemovableVolume = isRemovableVolume,
                        displayName = name,
                        // DocumentFile reports 0 for unknown sizes; treat
                        // that as unknown (-1) so the sniff decides.
                        declaredSizeBytes = try {
                            child.length().takeIf { it > 0 }
                        } catch (e: Exception) {
                            null
                        } ?: -1L,
                        lastModifiedMs = try {
                            child.lastModified()
                        } catch (e: Exception) {
                            0L
                        },
                        pathSegmentsLower = childSegments,
                        inNomediaDir = inNomedia,
                        hasUsableExtension = LegacyTreeWalker.hasUsableExtension(name),
                        canonicalPathForIndex = normalizedPath,
                        opener = { openStream(child.uri) },
                    ),
                )
            }
        }
    }

    private fun documentIdOf(doc: DocumentFile): String? = try {
        DocumentsContract.getDocumentId(doc.uri)
    } catch (e: Exception) {
        null
    }

    private fun lastSegmentOf(doc: DocumentFile): String {
        val uriString = doc.uri.toString()
        return uriString.substringAfterLast('/').substringAfterLast(':').ifBlank { uriString }
    }

    /** Volume-relative segments from the document id ("primary:DCIM/x"). */
    fun docPathSegments(documentId: String?): List<String> {
        if (documentId.isNullOrEmpty()) return emptyList()
        val pathPart = documentId.substringAfter(':', missingDelimiterValue = documentId)
        return pathPart.split('/').filter {
            it.isNotBlank() && it != "." && it != ".."
        }
    }

    private fun relativeDocSegments(doc: DocumentFile, volumeRootPath: String?): List<String> {
        val fromId = docPathSegments(documentIdOf(doc))
        if (fromId.isNotEmpty()) return fromId
        return listOfNotNull(doc.name)
    }

    private fun normalizedPath(documentId: String?, volumeRootPath: String?): String? {
        if (documentId == null || volumeRootPath == null) return null
        val pathPart = documentId.substringAfter(':', missingDelimiterValue = "")
        if (pathPart.isBlank()) return null
        val rootCanonical =
            LegacyTreeWalker.canonicalOfOrNull(File(volumeRootPath)) ?: return null
        val candidate = LegacyTreeWalker.canonicalOfOrNull(
            File(File(volumeRootPath), pathPart),
        ) ?: return null
        // The normalised path must stay inside the volume root. Use the
        // platform path separator: canonical Windows paths use `\\`, not `/`.
        return if (LegacyTreeWalker.isInsideRoot(rootCanonical, candidate)) {
            candidate
        } else {
            null
        }
    }

    fun volumeIdFor(treeVolumeId: String, documentId: String?): String {
        if (documentId != null && ':' in documentId) {
            val prefix = documentId.substringBefore(':')
            return when {
                prefix.isBlank() -> treeVolumeId
                prefix == "primary" -> StableVolumeIds.PRIMARY_VOLUME_ID
                else -> prefix
            }
        }
        return treeVolumeId
    }
}

/** A mounted volume's filesystem root, resolved for internal walking only. */
data class VolumeRoot(
    val volumeId: String,
    val root: File,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
)

/**
 * Resolves volume roots from platform APIs only (never fabricated):
 * API 30+ `StorageVolume.directory`; below that the primary external
 * directory plus app-specific external-files roots for removable
 * volumes. Roots are used internally for walking/identity; they never
 * leave the engine except as candidate FILE_PATH locators.
 */
object AndroidVolumeRoots {

    fun resolve(context: Context, snapshotVolumes: List<StorageVolumeInfo>): List<VolumeRoot> {
        val appContext = context.applicationContext
        val roots = mutableListOf<VolumeRoot>()
        val storageManager = appContext.getSystemService(StorageManager::class.java)
        val platformVolumes = try {
            storageManager?.storageVolumes.orEmpty()
        } catch (e: Exception) {
            emptyList()
        }
        // Removable roots below API 30 come from the app-specific
        // external-files directories the system itself hands out.
        val appSpecificRoots = try {
            appContext.getExternalFilesDirs(null)
                .mapNotNull { dir -> dir?.let { rootFromAppSpecificDir(it.absolutePath) } }
                .map { File(it) }
        } catch (e: Exception) {
            emptyList()
        }
        val primaryFallback = try {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory()
        } catch (e: Exception) {
            null
        }

        for (volume in platformVolumes) {
            val directoryPath: String = (when {
                Build.VERSION.SDK_INT >= 30 -> try {
                    volume.directory?.absolutePath
                } catch (e: Exception) {
                    null
                }

                volume.isPrimary -> primaryFallback?.absolutePath
                else -> appSpecificRoots.firstOrNull()?.absolutePath
            }) ?: continue
            val uuid = try {
                volume.uuid
            } catch (e: Exception) {
                null
            }
            val matched = snapshotVolumes.firstOrNull { snapshot ->
                snapshot.isPrimary == volume.isPrimary &&
                    (snapshot.volumeId == uuid ||
                        snapshot.mediaStoreVolumeName == uuid ||
                        (uuid == null && snapshot.isPrimary == volume.isPrimary))
            }
            val volumeId = matched?.volumeId ?: StableVolumeIds.resolve(
                isPrimary = volume.isPrimary,
                mediaStoreVolumeName = if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        volume.mediaStoreVolumeName
                    } catch (e: Exception) {
                        null
                    }
                } else {
                    null
                },
                volumeUuid = uuid,
                directoryPath = directoryPath,
                isRemovable = volume.isRemovable,
            )
            roots.add(
                VolumeRoot(
                    volumeId = volumeId,
                    root = File(directoryPath),
                    isPrimary = volume.isPrimary,
                    isRemovable = matched?.isRemovable ?: volume.isRemovable,
                ),
            )
        }
        if (roots.none { it.isPrimary } && primaryFallback != null) {
            val matched = snapshotVolumes.firstOrNull { it.isPrimary }
            roots.add(
                VolumeRoot(
                    volumeId = matched?.volumeId ?: StableVolumeIds.PRIMARY_VOLUME_ID,
                    root = primaryFallback,
                    isPrimary = true,
                    isRemovable = false,
                ),
            )
        }
        return roots.distinctBy { it.root.absolutePath }
    }

    /**
     * Strips `/Android/data/<package>/files` (or a `files`-prefixed
     * sibling) from an app-specific directory path, returning the volume
     * root. Pure and JVM-testable; null when the shape does not match.
     */
    fun rootFromAppSpecificDir(path: String): String? {
        val normalized = path.replace('\\', '/')
        val marker = "/Android/data/"
        val markerIndex = normalized.indexOf(marker)
        if (markerIndex < 0) return null
        val rest = normalized.substring(markerIndex + marker.length)
        val packageEnd = rest.indexOf('/')
        if (packageEnd < 0) return null
        val afterPackage = rest.substring(packageEnd + 1)
        if (!afterPackage.startsWith("files")) return null
        return normalized.substring(0, markerIndex)
    }

    /** Volume-relative deny prefixes: restored-output trees must never be rediscovered. */
    val RESTORED_OUTPUT_PREFIXES_LOWER: Set<String> = setOf(
        "pictures/file recovery",
        "movies/file recovery",
        "music/file recovery",
        "documents/file recovery",
        "download/file recovery",
    )
}
