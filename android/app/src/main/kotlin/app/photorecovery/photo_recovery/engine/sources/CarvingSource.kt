package app.photorecovery.photo_recovery.engine.sources

import android.content.Context
import android.content.ContentUris
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import app.photorecovery.photo_recovery.engine.capability.SafGrantManager
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.ScanScope
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.toFileFormat
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import kotlinx.coroutines.CancellationException
import java.io.File
import java.security.MessageDigest

/**
 * Phase 4 binary artifact carving source (`source` id below).
 *
 * Discovers legitimately accessible containers with artifact provenance
 * (binary-ish/cache/thumbnail/temp/hidden/SAF-granted/MediaStore-indexed
 * cache locations), streams signatures, structurally parses candidates,
 * and publishes only segments that also pass the genuine Phase 2
 * validation pipeline. Whole-file segments are never published here —
 * they belong to the Phase 3 file lanes. Embedded EXIF thumbnails are
 * extracted from eligible (never active) JPEG hosts/segments and
 * published as E4 at their measured size. Carved candidates are
 * E3/E4 only; restoration stays ineligible until the Phase 8 handler.
 *
 * Discovery lanes (all probed, never assumed):
 *  - legacy volume seeds (DCIM/Pictures/Android/media) when readable;
 *  - user-granted SAF trees;
 *  - MediaStore-indexed cache/thumbnail media opened via content URIs —
 *    the modern scoped-storage lane, used wherever the platform indexes
 *    such files instead of assuming raw paths are (in)accessible.
 */
class BinaryArtifactCarvingSource(
    sharedActiveIndex: SharedActiveMediaIndex,
    identityRegistry: WalkIdentityRegistry,
    uriValidator: CandidateContentValidator,
    fileValidator: CandidateContentValidator,
    volumeRootsProvider: (List<StorageVolumeInfo>) -> List<VolumeRoot>,
    checkpointStore: WalkCheckpointStore,
    context: Context,
    private val safGrantManager: SafGrantManager,
    private val segmentValidatorFactory:
        (ContainerByteSource, Long, Long) -> CandidateContentValidator =
        { source, offset, length ->
            SegmentValidation.validator(source, offset, length)
        },
) : BaseWalkPhotoSource(
    sharedActiveIndex, identityRegistry, uriValidator, fileValidator,
    volumeRootsProvider, checkpointStore,
) {

    private val appContext: Context = context.applicationContext
    private val contentResolver = appContext.contentResolver

    // The default factory above is replaced in createFileHandler with
    // per-segment validators; the constructor parameter exists so tests
    // can inject fakes keyed by (offset, length).
    override val kind: WalkSourceKind = WalkSourceKind.CACHE_SURVIVORS

    override val budgets: WalkBudgets = WalkBudgets(
        maxDepth = 6,
        maxFilesInspected = 5_000,
        maxFilesTraversed = 80_000,
    )
    override val messageCode: String = MESSAGE_CODE

    private val carvingBudgets = CarvingBudgets()

    /** Phase 9 (§16): intra-container continuation state, engine-lifetime
     * (the source instance is registered once), like walk checkpoints. */
    private val continuationStore = CarvingContinuationStore()

    // Phase 5 correction: carving lanes 1-2 (legacy seeds + user-granted
    // SAF trees) need no photo permission. The inherited Phase 4 gating
    // (MEDIA_STORE plane + ANY_PHOTO_ACCESS) wrongly blocked SAF-only
    // recovery; the source now gates like the SAF walk (NONE), with the
    // MediaStore-indexed lane degrading honestly when media access is
    // absent. Carving itself remains photo-only in this build — no
    // speculative video/audio binary carving.
    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = SOURCE_ID,
        plane = AccessPlane.SAF,
        minSdk = 24,
        accessRequirement = AccessRequirement.NONE,
        priority = SourceSchedulingPriority.BINARY_CARVING,
    )

    override fun createFileHandler(
        context: SourceScanContext,
        counters: WalkCounters,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): suspend (WalkItem) -> Unit {
        val processor = BinaryCarvingProcessor(
            sessionId = context.sessionId,
            sourceId = descriptor.sourceId,
            walkBudgets = budgets,
            carvingBudgets = carvingBudgets,
            counters = counters,
            activeIndex = sharedActiveIndex,
            identityRegistry = identityRegistry,
            uriValidator = uriValidator,
            segmentValidatorFactory = segmentValidatorFactory,
            clock = { System.currentTimeMillis() },
            checkActive = { context.checkActive() },
            continuationStore = continuationStore,
            continueIncomplete = context.continueIncomplete,
            scanScope = context.scanScope,
        )
        return { item ->
            processor.process(item, emit)
            if (counters.recordsInspected % PROGRESS_EVERY_CONTAINERS == 0 &&
                counters.recordsInspected > 0
            ) {
                context.emitProgress(
                    itemsScanned = counters.recordsInspected,
                    candidatesFound = counters.published,
                    messageCode = messageCode,
                )
            }
        }
    }

    override suspend fun runWalks(
        context: SourceScanContext,
        counters: WalkCounters,
        state: WalkTraversalState,
        onFile: suspend (WalkItem) -> Unit,
    ): WalkRunSummary {
        var attempted = 0
        var readable = 0

        // Lane 1: legacy volume seeds (probe-gated; on modern scoped
        // storage these typically report inaccessible and lanes 2-3 run).
        for (volumeRoot in volumeRootsProvider(context.capabilities.volumes)) {
            for ((relative, segments) in LEGACY_SEEDS) {
                if (state.stopped) break
                context.checkActive()
                val seed = File(volumeRoot.root, relative)
                attempted++
                if (probeLegacySeed(seed, counters) == RootProbe.READABLE) {
                    readable++
                    LegacyTreeWalker.walk(
                        seedDir = seed,
                        seedSegmentsLower = segments,
                        volumeId = volumeRoot.volumeId,
                        isRemovableVolume = volumeRoot.isRemovable,
                        budgets = budgets,
                        counters = counters,
                        state = state,
                        pruneDirNamesLower = emptySet(),
                        denyRelativePrefixesLower =
                            AndroidVolumeRoots.RESTORED_OUTPUT_PREFIXES_LOWER,
                        checkActive = { context.checkActive() },
                        onFile = onFile,
                    )
                }
            }
        }

        // Lane 2: user-granted SAF trees.
        val grants = try {
            safGrantManager.listGrants()
        } catch (e: Exception) {
            emptyList()
        }
        val volumeRoots = volumeRootsProvider(context.capabilities.volumes)
        for (grant in grants) {
            if (state.stopped) break
            context.checkActive()
            attempted++
            val tree = try {
                DocumentFile.fromTreeUri(appContext, Uri.parse(grant.treeUri))
            } catch (e: Exception) {
                null
            }
            val exists = try {
                tree?.exists() == true
            } catch (e: Exception) {
                false
            }
            if (tree == null || !exists) {
                counters.locationsInaccessible++
                continue
            }
            readable++
            val matchedRoot = volumeRoots.firstOrNull { it.volumeId == grant.volumeId }
            SafTreeWalker.walk(
                root = tree,
                treeVolumeId = grant.volumeId ?: treeVolumeIdOf(grant.treeUri),
                volumeRootPath = matchedRoot?.root?.absolutePath,
                isRemovableVolume = matchedRoot?.isRemovable ?: false,
                budgets = budgets,
                counters = counters,
                state = state,
                openStream = { uri ->
                    try {
                        contentResolver.openInputStream(uri)
                    } catch (e: Exception) {
                        null
                    }
                },
                checkActive = { context.checkActive() },
                onFile = onFile,
            )
        }

        // Lane 3: MediaStore-indexed cache/thumbnail media via content
        // URIs (modern shared-media access; Phase 4 correction).
        val mediaItems = mediaStoreContainerItems(context, counters)
        if (mediaItems.isNotEmpty()) {
            attempted++
            readable++
            for (item in mediaItems) {
                if (state.stopped) break
                context.checkActive()
                onFile(item)
            }
        }

        return WalkRunSummary(attempted, readable)
    }

    /** Fallback volume id from the tree document id when the grant lacks one. */
    private fun treeVolumeIdOf(treeUri: String): String = try {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(treeUri))
        SafTreeWalker.volumeIdFor("primary", docId)
    } catch (e: Exception) {
        "primary"
    }

    /**
     * Bounded MediaStore query for cache/thumbnail-indexed media files.
     * Failures isolate per volume; rows are capped by the source budget.
     * Items carry content URIs (opener via ContentResolver) — no raw
     * path assumptions under scoped storage.
     */
    private fun mediaStoreContainerItems(
        context: SourceScanContext,
        counters: WalkCounters,
    ): List<WalkItem> {
        val items = mutableListOf<WalkItem>()
        val volumes = ActiveMediaIndexLogic.indexableVolumes(context.capabilities.volumes)
        // MediaStore.Files.getContentUri(volume) is API 29+ only; the
        // per-volume lane is taken only where the overload exists
        // (calling it pre-29 would throw NoSuchMethodError, an Error
        // no Exception catch can isolate). Pre-29 uses the well-known
        // legacy external Files URI. RELATIVE_PATH likewise exists
        // only on API 29+; pre-29 the DATA column carries the absolute
        // path and the same LIKE filtering applies there.
        val collections: List<Pair<Uri, String>> = if (Build.VERSION.SDK_INT >= 29) {
            if (volumes.isNotEmpty()) {
                volumes.mapNotNull { volume ->
                    val name = volume.mediaStoreVolumeName ?: return@mapNotNull null
                    try {
                        MediaStore.Files.getContentUri(name) to volume.volumeId
                    } catch (e: Exception) {
                        null
                    }
                }
            } else {
                emptyList()
            }
        } else {
            listOf(Uri.parse("content://media/external/file") to "primary")
        }
        val pathColumn = if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.MediaColumns.RELATIVE_PATH
        } else {
            MediaStore.MediaColumns.DATA
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            pathColumn,
        )
        val cap = budgets.maxFilesInspected
        for ((collection, volumeId) in collections) {
            if (items.size >= cap) break
            try {
                val cursor = contentResolver.query(
                    collection,
                    projection,
                    "$pathColumn LIKE ? OR $pathColumn LIKE ?",
                    arrayOf("%thumbnails%", "%cache%"),
                    null,
                ) ?: continue
                cursor.use {
                    val idIdx = it.getColumnIndex(MediaStore.MediaColumns._ID)
                    val nameIdx = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sizeIdx = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val relIdx = it.getColumnIndex(pathColumn)
                    if (idIdx < 0) return@use
                    while (it.moveToNext() && items.size < cap) {
                        val uri = ContentUris.withAppendedId(
                            collection, it.getLong(idIdx),
                        ).toString()
                        val name = if (nameIdx >= 0) it.getString(nameIdx) ?: "" else ""
                        val relPath = if (relIdx >= 0) it.getString(relIdx) ?: "" else ""
                        val segments = relPath.replace('\\', '/')
                            .split('/').filter { s -> s.isNotBlank() }
                            .map { s -> s.lowercase() }
                        items.add(
                            WalkItem(
                                identityKeys = setOf(
                                    WalkIdentityRegistry.mediaKey(uri),
                                ),
                                locatorKind = LocatorKind.MEDIA_STORE_URI,
                                locatorUri = uri,
                                volumeId = volumeId,
                                isRemovableVolume = volumeId != "primary",
                                displayName = name.ifBlank { uri.substringAfterLast('/') },
                                declaredSizeBytes = if (sizeIdx >= 0) {
                                    it.getLong(sizeIdx)
                                } else {
                                    -1L
                                },
                                lastModifiedMs = 0L,
                                pathSegmentsLower = segments,
                                inNomediaDir = segments.any { s -> s.startsWith(".") },
                                hasUsableExtension =
                                    LegacyTreeWalker.hasUsableExtension(name),
                                canonicalPathForIndex = null,
                                opener = {
                                    try {
                                        contentResolver.openInputStream(Uri.parse(uri))
                                    } catch (e: Exception) {
                                        null
                                    }
                                },
                            ),
                        )
                    }
                }
            } catch (e: Exception) {
                counters.locationsInaccessible++
            }
        }
        return items
    }

    companion object {
        const val SOURCE_ID = "binary_artifact_carving_images"
        private const val MESSAGE_CODE = "binary_carving_scanning"
        private const val PROGRESS_EVERY_CONTAINERS = 100

        private val LEGACY_SEEDS: List<Pair<String, List<String>>> = listOf(
            "DCIM" to listOf("dcim"),
            "Pictures" to listOf("pictures"),
            "Android/media" to listOf("android", "media"),
            // Phase 5: additional probed container homes (video/audio and
            // messaging locations can hold genuine photo artifacts too).
            "Movies" to listOf("movies"),
            "Music" to listOf("music"),
            "Android/media/com.whatsapp/WhatsApp/Media" to
                listOf("android", "media", "com.whatsapp", "whatsapp", "media"),
            "Android/media/org.telegram.messenger/Telegram" to
                listOf("android", "media", "org.telegram.messenger", "telegram"),
        )
    }
}

/**
 * Per-container carving pipeline: eligibility → active-container
 * exclusion → signature scan → structural parse → decode validation →
 * active-hash check → identity claim → publish (+ nested EXIF lane).
 */
/**
 * Phase 9 (§16) intra-container carving continuation state.
 *
 * One entry per container host identity (volume + canonical path or
 * locator): the absolute byte position reached by a budget-truncated
 * or cancelled partial scan, a complete SHA-256 content fingerprint,
 * and every signature offset already processed (so continuation never
 * publishes twice). Length and last-modified are diagnostic context only,
 * not freshness proof. Entries are engine-lifetime in memory, exactly
 * like walk checkpoints; unreadable or changed containers invalidate
 * their entries and rescan from byte 0. Bounded by host count ×
 * [MAX_PROCESSED_OFFSETS]; over-bound state is refused, never truncated.
 */
class CarvingContinuationStore {

    data class State(
        val nextOffset: Long,
        val containerLength: Long,
        val lastModifiedMs: Long,
        val contentSha256: String,
        val processedOffsets: Set<Long>,
    )

    private val states = java.util.concurrent.ConcurrentHashMap<String, State>()

    /** Reads saved state by scope-specific host identity. Content freshness
     * is verified by [load] against a complete live SHA-256 before reuse. */
    fun peek(hostKey: String): State? = states[hostKey]

    /** Resume only after exact complete-content SHA-256 agreement. */
    fun load(hostKey: String, contentSha256: String): State? {
        val state = states[hostKey] ?: return null
        if (contentSha256.isBlank() || state.contentSha256 != contentSha256) {
            states.remove(hostKey, state)
            return null
        }
        return state
    }

    fun save(hostKey: String, state: State): Boolean {
        if (!states.containsKey(hostKey) && states.size >= MAX_CONTAINER_CHECKPOINTS) return false
        states[hostKey] = state
        return true
    }

    fun clear(hostKey: String) {
        states.remove(hostKey)
    }

    fun clearAll() {
        states.clear()
    }

    /** Number of containers with saved continuation state. */
    val size: Int
        get() = states.size

    companion object {
        /** Bound on remembered processed offsets per container. */
        const val MAX_PROCESSED_OFFSETS = 8192
        const val MAX_CONTAINER_CHECKPOINTS = 512
    }
}

class BinaryCarvingProcessor(
    private val sessionId: String,
    private val sourceId: String,
    private val walkBudgets: WalkBudgets,
    private val carvingBudgets: CarvingBudgets,
    private val counters: WalkCounters,
    private val activeIndex: SharedActiveMediaIndex,
    private val identityRegistry: WalkIdentityRegistry,
    private val uriValidator: CandidateContentValidator,
    private val segmentValidatorFactory:
        (ContainerByteSource, Long, Long) -> CandidateContentValidator,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val checkActive: () -> Unit = {},
    /** Phase 9 (§16): resume partially scanned containers across scans. */
    private val continuationStore: CarvingContinuationStore? = null,
    private val continueIncomplete: Boolean = false,
    private val scanScope: ScanScope = ScanScope.ALL,
) {

    private fun hashContainer(source: ContainerByteSource): String? {
        var bytesRead = 0L
        return try {
            val input = source.openAt(0L) ?: return null
            input.use { stream ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkActive()
                    val n = stream.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    bytesRead += n
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            // Include freshness-validation I/O in measured carving bytes;
            // the progress counter must not hide the extra full host read.
            counters.bytesScanned += bytesRead
        }
    }

    suspend fun process(item: WalkItem, emit: suspend (RecoveryCandidate) -> Unit) {
        if (!isEligibleContainer(item)) return
        counters.containersDiscovered++
        counters.recordsInspected++

        val index = activeIndex.get()
        val containerPath = item.canonicalPathForIndex
        if (containerPath != null && index.isActivePath(containerPath)) {
            // Ordinary active gallery media is never carved as a
            // "recovered artifact" container.
            counters.activeMediaExcluded++
            return
        }
        counters.containersInspected++

        val source = byteSourceFor(item) ?: run {
            counters.invalidOrInaccessible++
            return
        }
        val containerLength = if (item.declaredSizeBytes > 0) {
            item.declaredSizeBytes
        } else {
            source.length()
        }
        val locationKind = WalkLocationClassifier.kindOf(
            segments = item.pathSegmentsLower,
            inNomediaDir = item.inNomediaDir,
            extensionless = !item.hasUsableExtension,
        )

        // Phase 9 (§16) intra-container continuation: when the caller
        // asked to continue an incomplete scan and this container has a
        // saved partial position whose freshness evidence (length +
        // mtime) still matches, resume scanning near that position
        // instead of restarting at byte 0. Already-processed signature
        // offsets are seeded into the scanner so no segment publishes
        // twice; the 16-byte overlap at the resume point ensures a
        // signature straddling the boundary is still found. A container
        // continuation reuse is bound to a complete content fingerprint;
        // changed or unreadable hosts invalidate their saved state.
        val hostKey = scanScope.name + "|" + item.volumeId + "|" +
            (item.canonicalPathForIndex ?: item.locatorUri)
        val saved = if (continueIncomplete) continuationStore?.peek(hostKey) else null
        // Size/mtime/URI are not content freshness proofs. When
        // continuation is explicitly requested, hash the complete host
        // before scanning; this fingerprint binds all processed offsets
        // to the exact content snapshot. A later resume re-hashes and
        // compares that same snapshot. If it cannot be read completely,
        // discard the checkpoint and restart from byte zero.
        val scanContentSha = if (continueIncomplete) hashContainer(source) else null
        val resumed = if (saved != null && scanContentSha != null) {
            continuationStore?.load(hostKey, scanContentSha)
        } else {
            if (saved != null || !continueIncomplete) continuationStore?.clear(hostKey)
            null
        }
        val resumePoint = resumed?.let { state ->
            maxOf(0L, state.nextOffset - SignatureScanner.OVERLAP_BYTES)
        } ?: 0L
        val processedOffsets = resumed?.processedOffsets?.toMutableSet()
            ?: mutableSetOf()

        val scanStream = source.openAt(resumePoint) ?: run {
            counters.invalidOrInaccessible++
            return
        }
        val scan = try {
            SignatureScanner.scan(
                scanStream, carvingBudgets, checkActive,
                startOffset = resumePoint,
                priorOffsets = processedOffsets,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            counters.invalidOrInaccessible++
            return
        } finally {
            try {
                scanStream.close()
            } catch (e: Exception) {
                // Best-effort close only.
            }
        }
        counters.bytesScanned += scan.bytesScanned
        if (scan.budgetLimited) {
            counters.budgetLimitEvents++
        }

        var cursor = 0L
        var attempts = 0
        var incompleteResumeAt: Long? = null
        try {
          for (match in scan.matches) {
            checkActive()
            if (match.offset < cursor) {
                // Inside an already-handled segment: handled, never
                // reprocessed on a later continuation either.
                processedOffsets += match.offset
                continue
            }
            attempts++
            if (attempts > carvingBudgets.maxSignatureAttemptsPerContainer.coerceAtLeast(1)) {
                counters.budgetLimitEvents++
                incompleteResumeAt = match.offset
                break
            }
            counters.signatureMatches++
            val outcome = try {
                SegmentParsers.parse(source, match.offset, carvingBudgets, match.formatHint)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SegmentParseOutcome.Invalid
            }
            when (outcome) {
                SegmentParseOutcome.Invalid -> {
                    counters.invalidSegments++
                    cursor = match.offset + 1
                }

                SegmentParseOutcome.Truncated -> {
                    counters.truncatedSegments++
                    cursor = match.offset + 1
                }

                is SegmentParseOutcome.Valid -> {
                    counters.structurallyValidSegments++
                    cursor = handleValidSegment(
                        item = item,
                        source = source,
                        offset = match.offset,
                        outcome = outcome,
                        locationKind = locationKind,
                        containerLength = containerLength,
                        index = index,
                        emit = emit,
                    )
                }
            }
            // Mark processed only after the segment was fully handled:
            // a cancellation mid-parse/mid-emit must leave this offset
            // unprocessed so continuation retries it (the reconciler
            // suppresses any duplicate if emission actually happened).
            processedOffsets += match.offset
          }
        } catch (e: CancellationException) {
            // §16: persist the resume position (first unprocessed byte)
            // before propagating so a continued scan loses neither
            // coverage nor already-published segments.
            saveContinuation(
                hostKey, containerLength, item.lastModifiedMs,
                contentSha256 = scanContentSha,
                nextOffset = cursor, processedOffsets = processedOffsets,
            )
            throw e
        }
        // Finalize continuation state for this container.
        val resumeAt = incompleteResumeAt
        when {
            resumeAt != null -> saveContinuation(
                hostKey, containerLength, item.lastModifiedMs,
                contentSha256 = scanContentSha,
                nextOffset = resumeAt, processedOffsets = processedOffsets,
            )
            scan.budgetLimited && !scan.matchLimitReached &&
                scan.endOffset <= resumePoint + SignatureScanner.OVERLAP_BYTES -> {
                // With a read budget no larger than the required overlap,
                // this host cannot advance safely. Keep no looping cursor;
                // report incomplete coverage and let a future scan restart.
                continuationStore?.clear(hostKey)
                counters.budgetLimitEvents++
            }
            scan.budgetLimited -> saveContinuation(
                hostKey, containerLength, item.lastModifiedMs,
                contentSha256 = scanContentSha,
                nextOffset = scan.endOffset, processedOffsets = processedOffsets,
            )
            else -> continuationStore?.clear(hostKey)
        }
    }

    private fun saveContinuation(
        hostKey: String,
        containerLength: Long,
        lastModifiedMs: Long,
        contentSha256: String?,
        nextOffset: Long,
        processedOffsets: Set<Long>,
    ) {
        val store = continuationStore ?: return
        if (processedOffsets.size > CarvingContinuationStore.MAX_PROCESSED_OFFSETS) {
            // Honest bound: an over-long processed set restarts the
            // container next time rather than growing without limit.
            store.clear(hostKey)
            counters.budgetLimitEvents++
            return
        }
        // Without a pre-scan complete fingerprint, no continuation
        // checkpoint can be trusted. Restart from byte zero on the next
        // requested continuation and report incomplete coverage.
        val contentSha = contentSha256?.takeIf { it.isNotBlank() }
        if (contentSha == null) {
            store.clear(hostKey)
            counters.budgetLimitEvents++
            return
        }
        val saved = store.save(
            hostKey,
            CarvingContinuationStore.State(
                nextOffset = nextOffset,
                containerLength = containerLength,
                lastModifiedMs = lastModifiedMs,
                contentSha256 = contentSha,
                processedOffsets = processedOffsets.toSet(),
            ),
        )
        if (!saved) counters.budgetLimitEvents++
    }

    /**
     * Handles one structurally valid segment; returns the next scan
     * cursor. Whole-file segments are never published (file lanes own
     * them) but their EXIF thumbnails may still publish.
     */
    private suspend fun handleValidSegment(
        item: WalkItem,
        source: ContainerByteSource,
        offset: Long,
        outcome: SegmentParseOutcome.Valid,
        locationKind: WalkLocationKind,
        containerLength: Long,
        index: ActiveMediaIndex,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): Long {
        val segmentEnd = offset + outcome.length
        val isWholeFile = offset == 0L && containerLength > 0 &&
            outcome.length == containerLength
        var cursor = segmentEnd
        var hostWidth = outcome.widthPx
        var hostHeight = outcome.heightPx
        var hostMatchesActive = false

        if (isWholeFile) {
            // Whole-file images belong to the Phase 3 file lanes; the
            // carving source never publishes them. Its EXIF thumbnail is
            // still eligible — but only once the host is shown not to be
            // an active gallery photo (path identity was already checked
            // for the container; a same-size active bucket forces a hash
            // comparison before any derived thumbnail may publish).
            hostMatchesActive = wholeFileHostMatchesActive(
                source = source,
                length = outcome.length,
                index = index,
            )
        } else {
            val host = validateAndPublish(
                item = item,
                source = source,
                offset = offset,
                length = outcome.length,
                locationKind = locationKind,
                index = index,
                emit = emit,
            )
            cursor = host.cursor
            hostMatchesActive = host.activeMatched
            if (host.widthPx != null) hostWidth = host.widthPx
            if (host.heightPx != null) hostHeight = host.heightPx
        }

        if (!hostMatchesActive &&
            outcome.format == ImageFormat.JPEG &&
            outcome.app1Offset != null && outcome.app1Length > 0
        ) {
            extractAndPublishThumbnail(
                item = item,
                source = source,
                app1Offset = outcome.app1Offset,
                app1Length = outcome.app1Length,
                hostWidthPx = hostWidth,
                hostHeightPx = hostHeight,
                index = index,
                emit = emit,
            )
        }
        return cursor
    }

    private data class HostOutcome(
        val cursor: Long,
        val activeMatched: Boolean,
        val widthPx: Int? = null,
        val heightPx: Int? = null,
    )

    /**
     * Same-size-bucket hash check for a whole-file host whose bytes the
     * carving source does not otherwise validate. Returns true only on a
     * positive active match; an exhausted comparison budget leaves the
     * relationship unknown and is counted, never assumed either way.
     */
    private fun wholeFileHostMatchesActive(
        source: ContainerByteSource,
        length: Long,
        index: ActiveMediaIndex,
    ): Boolean {
        if (index.bySize[length].isNullOrEmpty()) return false
        val validation = validateSegment(source, 0L, length) ?: return false
        return isHashActiveMatch(index, validation.sizeBytes, validation.sha256!!)
    }

    /**
     * Decode-gates and publishes one full embedded segment. Returns the
     * next cursor: past the segment on publish/active-exclusion, or
     * offset+1 after a decode-gate failure (nested candidates remain
     * reachable, identity claims prevent duplicates).
     */
    private suspend fun validateAndPublish(
        item: WalkItem,
        source: ContainerByteSource,
        offset: Long,
        length: Long,
        locationKind: WalkLocationKind,
        index: ActiveMediaIndex,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): HostOutcome {
        val validation = validateSegment(source, offset, length)
            ?: run {
                counters.invalidSegments++
                return HostOutcome(offset + 1, activeMatched = false)
            }
        val width = validation.widthPx!!
        val height = validation.heightPx!!
        val sha = validation.sha256!!
        counters.embeddedImagesValidated++

        if (isHashActiveMatch(index, validation.sizeBytes, sha)) {
            counters.activeMediaExcluded++
            return HostOutcome(
                offset + length, activeMatched = true, width, height,
            )
        }

        val cacheProvenance = locationKind == WalkLocationKind.THUMBNAIL_DIR ||
            locationKind == WalkLocationKind.CACHE_DIR
        val recoveryClass = if (cacheProvenance) {
            RecoveryClass.CACHED_OR_THUMBNAIL
        } else {
            RecoveryClass.POSSIBLE_SURVIVING_COPY
        }
        val tier = if (cacheProvenance) {
            EvidenceTier.E4_THUMBNAIL_QUALITY
        } else {
            EvidenceTier.E3_SURVIVING_COPY
        }
        publishCandidate(
            item = item,
            offset = offset,
            length = length,
            format = validation.format,
            width = width,
            height = height,
            sha256 = sha,
            recoveryClass = recoveryClass,
            tier = tier,
            isThumbnail = false,
            emit = emit,
        )
        return HostOutcome(offset + length, activeMatched = false, width, height)
    }

    private suspend fun extractAndPublishThumbnail(
        item: WalkItem,
        source: ContainerByteSource,
        app1Offset: Long,
        app1Length: Int,
        hostWidthPx: Int?,
        hostHeightPx: Int?,
        index: ActiveMediaIndex,
        emit: suspend (RecoveryCandidate) -> Unit,
    ) {
        if (app1Length < 10 || app1Length > MAX_APP1_BYTES) return
        // APP1 payload starts 4 bytes after the marker (FF E1 + length).
        val payloadBytes = readBounded(source, app1Offset + 4, app1Length - 4)
            ?: return
        val thumb = ExifThumbnailExtractor.extract(payloadBytes) ?: return
        val thumbAbsOffset = app1Offset + 4 + thumb.offsetInApp1Payload
        val validation = validateSegment(source, thumbAbsOffset, thumb.lengthBytes.toLong())
            ?: return
        val width = validation.widthPx!!
        val height = validation.heightPx!!
        val sha = validation.sha256!!
        counters.embeddedThumbnailsValidated++

        // A thumbnail must be smaller than its host and must never be a
        // duplicate of a full image (neither the host nor an active one).
        val hostLongest = listOfNotNull(hostWidthPx, hostHeightPx).maxOrNull()
        val thumbLongest = maxOf(width, height)
        if (hostLongest != null && thumbLongest >= hostLongest) return
        if (thumb.lengthBytes.toLong() >= app1Length && hostLongest == null) return
        if (isHashActiveMatch(index, validation.sizeBytes, sha)) {
            counters.activeMediaExcluded++
            return
        }
        if (index.thumbnailTiedToActive(
                item.displayName.lowercase(), thumbLongest,
            )
        ) {
            counters.activeMediaExcluded++
            return
        }
        publishCandidate(
            item = item,
            offset = thumbAbsOffset,
            length = thumb.lengthBytes.toLong(),
            format = validation.format,
            width = width,
            height = height,
            sha256 = sha,
            recoveryClass = RecoveryClass.CACHED_OR_THUMBNAIL,
            tier = EvidenceTier.E4_THUMBNAIL_QUALITY,
            isThumbnail = true,
            emit = emit,
        )
    }

    private fun validateSegment(
        source: ContainerByteSource,
        offset: Long,
        length: Long,
    ): app.photorecovery.photo_recovery.engine.validation.ContentValidation? {
        val validator = segmentValidatorFactory(source, offset, length)
        val result = try {
            validator.validate("embedded:$offset:$length")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        return if (result.isValid && result.widthPx != null &&
            result.heightPx != null && result.sha256 != null
        ) {
            result
        } else {
            null
        }
    }

    /** Bounded same-size active hash check with budget disclosure. */
    private fun isHashActiveMatch(
        index: ActiveMediaIndex,
        sizeBytes: Long,
        sha256: String,
    ): Boolean {
        val bucket = index.bySize[sizeBytes]
        if (bucket.isNullOrEmpty()) return false
        if (counters.activeHashChecks >= walkBudgets.maxActiveHashChecks) {
            counters.activeComparisonBudgetExhausted++
            return false
        }
        val toExamine = minOf(bucket.size, walkBudgets.maxActiveRowsPerCandidate)
        counters.activeHashChecks += toExamine
        return index.hasActiveHashMatch(sizeBytes, sha256, uriValidator, toExamine)
    }

    private suspend fun publishCandidate(
        item: WalkItem,
        offset: Long,
        length: Long,
        format: ImageFormat,
        width: Int,
        height: Int,
        sha256: String,
        recoveryClass: RecoveryClass,
        tier: EvidenceTier,
        isThumbnail: Boolean,
        emit: suspend (RecoveryCandidate) -> Unit,
    ) {
        val containerKey = containerIdentityKey(item)
        val claimKey = "$containerKey@$offset:$length"
        if (!identityRegistry.tryClaim(setOf(claimKey))) {
            counters.identityDuplicatesSuppressed++
            return
        }
        if (!counters.publishedHashes.add(sha256)) {
            counters.identicalContentExtraCopies++
        }
        val candidate = RecoveryCandidate(
            candidateId = candidateIdFor(containerKey, offset, length, isThumbnail),
            sessionId = sessionId,
            sourceId = sourceId,
            domain = WalkDomainClassifier.classifySegments(
                item.pathSegmentsLower, item.isRemovableVolume,
            ),
            volumeId = item.volumeId,
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = item.locatorUri,
            containerOffset = offset,
            containerLength = length,
            format = format,
            widthPx = width,
            heightPx = height,
            sizeBytes = length,
            capturedAtEpochMs = item.lastModifiedMs.takeIf { it > 0L },
            discoveredAtEpochMs = clock(),
            evidenceTier = tier,
            qualityClass = MediaStoreTrashLogic.qualityClass(width, height),
            sha256 = sha256,
            validationStatus = ValidationStatus.VALID,
            accessibility = CandidateAccessibility.ACCESSIBLE,
            restorationEligibility = RestorationEligibility.INELIGIBLE,
            displayName = item.displayName,
            recoveryClass = recoveryClass,
            category = app.photorecovery.photo_recovery.engine.model.FileCategory.PHOTO,
            fileFormat = format.toFileFormat(),
            mimeType = FileFormatRegistry.mimeTypeOf(format.toFileFormat()),
            hashVerificationState = HashVerificationState.VERIFIED,
            previewAvailable = true,
            exactDuplicateGroupId = MediaStoreTrashLogic.identicalContentGroupId(sha256),
        )
        emit(candidate)
        counters.published++
        if (isThumbnail) {
            counters.thumbnailArtifactsValidated++
        } else if (recoveryClass == RecoveryClass.CACHED_OR_THUMBNAIL) {
            counters.thumbnailArtifactsValidated++
        } else {
            counters.survivingCopiesValidated++
        }
    }

    private fun readBounded(
        source: ContainerByteSource,
        offset: Long,
        length: Int,
    ): ByteArray? {
        if (length <= 0) return null
        val stream = source.openAt(offset) ?: return null
        return try {
            val out = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = stream.read(out, read, length - read)
                if (n < 0) return null
                read += n
            }
            out
        } catch (e: Exception) {
            null
        } finally {
            try {
                stream.close()
            } catch (e: Exception) {
                // Best-effort close only.
            }
        }
    }

    private fun byteSourceFor(item: WalkItem): ContainerByteSource? = when (item.locatorKind) {
        LocatorKind.FILE_PATH -> ContainerByteSources.forFile(File(item.locatorUri))
        else -> ContainerByteSources.forStream { item.opener() }
    }

    private fun containerIdentityKey(item: WalkItem): String =
        item.identityKeys.minOrNull() ?: item.locatorUri

    private fun candidateIdFor(
        containerKey: String,
        offset: Long,
        length: Long,
        isThumbnail: Boolean,
    ): String {
        val prefix = if (isThumbnail) "carve-thumb:" else "carve:"
        val material = "$containerKey@$offset:$length"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(material.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return prefix + hex.take(24)
    }

    companion object {
        private const val MAX_APP1_BYTES = 70_000

        private val EXCLUDED_EXTENSIONS = setOf(
            "apk", "so", "dex", "jar", "zip", "rar", "7z", "gz", "xz", "bz2",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "mp3", "wav", "ogg", "flac", "aac", "m4a",
            "mp4", "mov", "mkv", "avi", "webm", "3gp",
        )
        private val CONTAINER_EXTENSIONS = setOf(
            "db", "dat", "bin", "blob", "cache", "idx", "thumb", "thumbs",
        )
        private val TEMP_SEGMENTS = setOf("temp", "tmp", ".temp", ".tmp", "temporary")

        /**
         * Artifact-provenance eligibility (Phase 4 §3): only files whose
         * location/name/extension plausibly marks them as recovery
         * artifacts are ever opened for carving. Ordinary gallery files,
         * packages, archives, documents and other media are excluded
         * before a single byte is scanned.
         */
        fun isEligibleContainer(item: WalkItem): Boolean {
            val nameLower = item.displayName.lowercase()
            val extension = nameLower.substringAfterLast('.', missingDelimiterValue = "")
                .takeIf { nameLower.contains('.') } ?: ""
            if (extension in EXCLUDED_EXTENSIONS) return false
            if (item.declaredSizeBytes > 0 && item.declaredSizeBytes < MIN_CONTAINER_BYTES) {
                return false
            }
            val segments = item.pathSegmentsLower
            val provenance = !item.hasUsableExtension ||
                extension in CONTAINER_EXTENSIONS ||
                item.inNomediaDir ||
                segments.any { segment ->
                    segment == ".thumbnails" || "thumbnail" in segment ||
                        segment == "cache" || segment == ".cache" ||
                        segment.startsWith(".") || segment in TEMP_SEGMENTS
                } ||
                "thumb" in nameLower || "cache" in nameLower ||
                "gallery" in nameLower || nameLower.contains(".thumb")
            return provenance
        }

        private const val MIN_CONTAINER_BYTES = 256L
    }
}
