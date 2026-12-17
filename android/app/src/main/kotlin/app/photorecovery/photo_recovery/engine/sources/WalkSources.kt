package app.photorecovery.photo_recovery.engine.sources

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.photorecovery.photo_recovery.engine.capability.SafGrantManager
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.io.File
import java.io.InputStream

/**
 * Phase 3 walk sources (E3/E4 only — never deletion evidence):
 *
 *  - [HiddenSurvivorWalkSource]: bounded legacy-plane walk of curated
 *    shared-storage roots (DCIM, Pictures, Download, Documents,
 *    Android/media), descending hidden/temp subdirectories. The
 *    thumbnail/cache directories are pruned here — the sibling sources
 *    own them — and ordinary visible files publish only under proven
 *    active-index coverage (see [WalkPublicationLogic]).
 *  - [ThumbnailStoreWalkSource]: genuine `.thumbnails` store discovery
 *    on the legacy plane. Artifacts publish as E4 at their true measured
 *    size; a thumbnail demonstrably tied to a still-active original is
 *    excluded. Nothing is ever generated or upscaled here.
 *  - [CacheSurvivorWalkSource]: bounded walk of user-granted SAF trees
 *    (the modern-scoped-storage plane). Cache/thumbnail provenance
 *    publishes as E4, other surviving copies as E3, always subject to
 *    active exclusion and the same publication gate.
 *
 * All three share the FileWalkEngine substrate (sniff → validate →
 * relevance → active exclusion → publication gate → identity claim) and
 * report the full Phase 3 counter set. Roots are probed, never assumed:
 * absent seeds are silent, present-but-unreadable seeds are counted
 * inaccessible and degrade the source honestly.
 */
abstract class BaseWalkPhotoSource(
    protected val sharedActiveIndex: SharedActiveMediaIndex,
    protected val identityRegistry: WalkIdentityRegistry,
    protected val uriValidator: CandidateContentValidator,
    protected val fileValidator: CandidateContentValidator,
    protected val volumeRootsProvider: (List<StorageVolumeInfo>) -> List<VolumeRoot>,
    protected val checkpointStore: WalkCheckpointStore,
    /** Phase 5: category validators for walk-discovered video/audio
     * (plane-agnostic; null keeps those lanes honestly unsupported). */
    protected val videoValidator: ContentValidator? = null,
    protected val audioValidator: ContentValidator? = null,
    /** Phase 5A document/archive validators (null = lane unsupported). */
    protected val documentValidator: ContentValidator? = null,
    protected val archiveValidator: ContentValidator? = null,
) : RecoverySource {

    protected abstract val kind: WalkSourceKind
    protected abstract val budgets: WalkBudgets
    protected abstract val messageCode: String

    protected data class WalkRunSummary(
        val rootsAttempted: Int = 0,
        val rootsReadable: Int = 0,
    )

    protected abstract suspend fun runWalks(
        context: SourceScanContext,
        counters: WalkCounters,
        state: WalkTraversalState,
        onFile: suspend (WalkItem) -> Unit,
    ): WalkRunSummary

    /**
     * Builds the per-file handler. Default: the Phase 3 validation
     * pipeline. The carving source overrides this with its binary
     * pipeline over the same traversal substrate.
     */
    protected open fun createFileHandler(
        context: SourceScanContext,
        counters: WalkCounters,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): suspend (WalkItem) -> Unit {
        val processor = WalkFileProcessor(
            sourceKind = kind,
            sourceId = descriptor.sourceId,
            sessionId = context.sessionId,
            budgets = budgets,
            counters = counters,
            activeIndex = sharedActiveIndex,
            identityRegistry = identityRegistry,
            fileValidator = fileValidator,
            uriValidator = uriValidator,
            videoValidator = videoValidator,
            audioValidator = audioValidator,
            documentValidator = documentValidator,
            archiveValidator = archiveValidator,
        )
        return { item ->
            processor.process(item, emit)
            if (counters.recordsInspected % PROGRESS_EVERY_FILES == 0) {
                context.emitProgress(
                    itemsScanned = counters.recordsInspected,
                    candidatesFound = counters.published,
                    messageCode = messageCode,
                )
            }
        }
    }

    final override suspend fun scan(
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): SourceOutcome {
        val counters = WalkCounters(descriptor.sourceId)
        identityRegistry.beginSession(context.sessionId)
        val state = WalkTraversalState()
        // Phase 4 continuation: resume from the saved traversal position
        // when asked; a fresh scan clears stale checkpoints explicitly.
        // Phase 9 (§17): checkpoints are keyed by requested scope — a
        // continuation under a DIFFERENT category scope must not skip
        // files that scope never examined in the earlier scan.
        val checkpointKey = descriptor.sourceId + "|" + context.scanScope.name
        val resumedFrom = if (context.continueIncomplete) {
            checkpointStore.load(checkpointKey)
        } else {
            checkpointStore.clear(checkpointKey)
            0L
        }
        state.skipFilesRemaining = resumedFrom
        var completedClean = false
        val summary = try {
            val walked = runWalks(
                context, counters, state,
                createFileHandler(context, counters, emit),
            )
            completedClean = !counters.budgetTruncated && !state.stopped
            walked
        } finally {
            // Incomplete (budget-truncated or cancelled) walks save their
            // traversal position for continuation; complete walks clear it.
            if (completedClean) {
                checkpointStore.clear(checkpointKey)
            } else {
                checkpointStore.save(
                    checkpointKey,
                    resumedFrom + state.filesSeen,
                )
            }
        }
        val detailCode = when {
            counters.budgetTruncated -> DETAIL_BUDGET_REACHED
            summary.rootsReadable > 0 && counters.locationsInaccessible > 0 ->
                DETAIL_PARTIAL_INACCESSIBLE

            else -> null
        }
        return when {
            summary.rootsAttempted == 0 -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.COMPLETED,
                detailCode = DETAIL_NO_LOCATIONS,
            )

            summary.rootsReadable == 0 -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.FAILED,
                failureReason = FailureReason.PERMISSION_DENIED,
                detailCode = DETAIL_LOCATIONS_INACCESSIBLE,
            )

            else -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.COMPLETED,
                detailCode = detailCode,
            )
        }
    }

    companion object {
        /** Categories the generalised walk substrate genuinely serves
         * (Phase 5A): photos, videos, audio, documents, archives. */
        val WALK_CATEGORIES: Set<FileCategory> = setOf(
            FileCategory.PHOTO,
            FileCategory.VIDEO,
            FileCategory.AUDIO,
            FileCategory.DOCUMENT,
            FileCategory.ARCHIVE,
        )

        const val DETAIL_NO_LOCATIONS = "no_discovery_locations"
        const val DETAIL_LOCATIONS_INACCESSIBLE = "locations_inaccessible"
        const val DETAIL_PARTIAL_INACCESSIBLE = "partial_location_inaccessible"
        const val DETAIL_BUDGET_REACHED = "walk_budget_reached"

        private const val PROGRESS_EVERY_FILES = 200
    }
}

/** Probes one legacy seed root; counts present-but-unreadable seeds. */
internal fun probeLegacySeed(dir: File, counters: WalkCounters): RootProbe {
    if (!dir.exists()) return RootProbe.ABSENT
    if (!dir.isDirectory) {
        counters.locationsInaccessible++
        return RootProbe.INACCESSIBLE
    }
    val listing = try {
        dir.listFiles()
    } catch (e: Exception) {
        null
    }
    if (listing == null) {
        counters.locationsInaccessible++
        return RootProbe.INACCESSIBLE
    }
    return RootProbe.READABLE
}

/**
 * E3 bounded hidden/temp survivor search on the legacy plane
 * (API 24–32 capability window; raw readability is probed per seed, so
 * scoped-storage levels simply report locations inaccessible).
 */
class HiddenSurvivorWalkSource(
    sharedActiveIndex: SharedActiveMediaIndex,
    identityRegistry: WalkIdentityRegistry,
    uriValidator: CandidateContentValidator,
    fileValidator: CandidateContentValidator,
    volumeRootsProvider: (List<StorageVolumeInfo>) -> List<VolumeRoot>,
    checkpointStore: WalkCheckpointStore,
    videoValidator: ContentValidator? = null,
    audioValidator: ContentValidator? = null,
    documentValidator: ContentValidator? = null,
    archiveValidator: ContentValidator? = null,
) : BaseWalkPhotoSource(
    sharedActiveIndex, identityRegistry, uriValidator, fileValidator,
    volumeRootsProvider, checkpointStore, videoValidator, audioValidator,
    documentValidator, archiveValidator,
) {

    override val kind: WalkSourceKind = WalkSourceKind.HIDDEN_SURVIVORS
    override val budgets: WalkBudgets = WalkBudgets(maxDepth = 4)
    override val messageCode: String = MESSAGE_CODE

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = SOURCE_ID,
        plane = AccessPlane.LEGACY_FILE_SYSTEM,
        minSdk = 24,
        accessRequirement = AccessRequirement.ANY_PHOTO_ACCESS,
        categories = WALK_CATEGORIES,
        priority = SourceSchedulingPriority.MESSAGING_AND_BACKUP,
    )

    override suspend fun runWalks(
        context: SourceScanContext,
        counters: WalkCounters,
        state: WalkTraversalState,
        onFile: suspend (WalkItem) -> Unit,
    ): WalkRunSummary {
        var attempted = 0
        var readable = 0
        for (volumeRoot in volumeRootsProvider(context.capabilities.volumes)) {
            for ((relative, segments) in SEEDS) {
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
                        pruneDirNamesLower = PRUNED_DIR_NAMES,
                        denyRelativePrefixesLower =
                            AndroidVolumeRoots.RESTORED_OUTPUT_PREFIXES_LOWER,
                        checkActive = { context.checkActive() },
                        onFile = onFile,
                    )
                }
            }
        }
        return WalkRunSummary(attempted, readable)
    }

    companion object {
        const val SOURCE_ID = "hidden_survivor_walk_images"
        private const val MESSAGE_CODE = "hidden_survivor_scanning"

        /** Curated seed roots (relative path, lower-cased segments). */
        private val SEEDS: List<Pair<String, List<String>>> = listOf(
            "DCIM" to listOf("dcim"),
            "Pictures" to listOf("pictures"),
            "Download" to listOf("download"),
            "Documents" to listOf("documents"),
            "Android/media" to listOf("android", "media"),
            // Phase 5: video/audio homes (walks are category-general now),
            // verified messaging media roots (legacy + modern layouts;
            // probed — absent seeds are silent, never assumed), and
            // conventional user backup roots. Ordinary visible files in
            // messaging locations are rejected by the publication gate;
            // backup-location provenance publishes as E3 (see WalkLogic).
            "Movies" to listOf("movies"),
            "Music" to listOf("music"),
            "Backup" to listOf("backup"),
            "Backups" to listOf("backups"),
            "Android/media/com.whatsapp/WhatsApp/Media" to
                listOf("android", "media", "com.whatsapp", "whatsapp", "media"),
            "Android/media/com.whatsapp.w4b/WhatsApp Business/Media" to
                listOf("android", "media", "com.whatsapp.w4b", "whatsapp business", "media"),
            "Android/media/org.telegram.messenger/Telegram" to
                listOf("android", "media", "org.telegram.messenger", "telegram"),
        )

        /** Owned by the thumbnail/cache sources; never descended here. */
        private val PRUNED_DIR_NAMES = setOf(".thumbnails", "cache", ".cache")
    }
}

/**
 * E4 genuine thumbnail-store discovery on the legacy plane. Stores are
 * discovered (never assumed) under DCIM / Pictures / Android/media at
 * bounded depth; each discovered store is walked flat/bounded. A store
 * whose parent exists but cannot be listed is counted inaccessible.
 */
class ThumbnailStoreWalkSource(
    sharedActiveIndex: SharedActiveMediaIndex,
    identityRegistry: WalkIdentityRegistry,
    uriValidator: CandidateContentValidator,
    fileValidator: CandidateContentValidator,
    volumeRootsProvider: (List<StorageVolumeInfo>) -> List<VolumeRoot>,
    checkpointStore: WalkCheckpointStore,
    videoValidator: ContentValidator? = null,
    audioValidator: ContentValidator? = null,
    documentValidator: ContentValidator? = null,
    archiveValidator: ContentValidator? = null,
) : BaseWalkPhotoSource(
    sharedActiveIndex, identityRegistry, uriValidator, fileValidator,
    volumeRootsProvider, checkpointStore, videoValidator, audioValidator,
    documentValidator, archiveValidator,
) {

    override val kind: WalkSourceKind = WalkSourceKind.THUMBNAIL_STORES

    /** Stores are flat; discovery depth is handled separately below. */
    override val budgets: WalkBudgets = WalkBudgets(maxDepth = 2)
    override val messageCode: String = MESSAGE_CODE

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = SOURCE_ID,
        plane = AccessPlane.LEGACY_FILE_SYSTEM,
        minSdk = 24,
        accessRequirement = AccessRequirement.ANY_PHOTO_ACCESS,
        categories = WALK_CATEGORIES,
        priority = SourceSchedulingPriority.KNOWN_ARTIFACT_LOCATIONS,
    )

    override suspend fun runWalks(
        context: SourceScanContext,
        counters: WalkCounters,
        state: WalkTraversalState,
        onFile: suspend (WalkItem) -> Unit,
    ): WalkRunSummary {
        var attempted = 0
        var readable = 0
        val discovered = mutableListOf<ThumbnailStoreRef>()
        for (volumeRoot in volumeRootsProvider(context.capabilities.volumes)) {
            for ((relative, segments) in PARENTS) {
                if (state.stopped) break
                context.checkActive()
                val parent = File(volumeRoot.root, relative)
                attempted++
                if (probeLegacySeed(parent, counters) == RootProbe.READABLE) {
                    readable++
                    discoverStores(
                        dir = parent,
                        segmentsLower = segments,
                        depth = 0,
                        volumeRoot = volumeRoot,
                        counters = counters,
                        state = state,
                        checkActive = { context.checkActive() },
                        out = discovered,
                    )
                }
            }
        }
        for (store in discovered) {
            if (state.stopped) break
            context.checkActive()
            if (probeLegacySeed(store.dir, counters) != RootProbe.READABLE) continue
            LegacyTreeWalker.walk(
                seedDir = store.dir,
                seedSegmentsLower = store.segmentsLower,
                volumeId = store.volumeRoot.volumeId,
                isRemovableVolume = store.volumeRoot.isRemovable,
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
        return WalkRunSummary(attempted, readable)
    }

    private data class ThumbnailStoreRef(
        val dir: File,
        val segmentsLower: List<String>,
        val volumeRoot: VolumeRoot,
    )

    /**
     * Bounded discovery descent (depth <= [DISCOVERY_MAX_DEPTH]) for
     * directories named `.thumbnails`. Descent counts into
     * `directoriesInspected`; unreadable directories are counted, never
     * fatal. Cycle-safe via the shared visited set.
     */
    private fun discoverStores(
        dir: File,
        segmentsLower: List<String>,
        depth: Int,
        volumeRoot: VolumeRoot,
        counters: WalkCounters,
        state: WalkTraversalState,
        checkActive: () -> Unit,
        out: MutableList<ThumbnailStoreRef>,
    ) {
        if (state.stopped) return
        val volumeRootCanonical =
            LegacyTreeWalker.canonicalOfOrNull(volumeRoot.root)
        val canonical = LegacyTreeWalker.canonicalOfOrNull(dir)
        if (volumeRootCanonical == null || canonical == null ||
            !LegacyTreeWalker.isInsideRoot(volumeRootCanonical, canonical)
        ) {
            counters.locationsInaccessible++
            return
        }
        // The seed parent itself is the depth-0 listing site; mark visited
        // so the store walk below does not re-descend it, but the parent
        // listing for discovery happens here regardless.
        state.visitedCanonicalDirs.add(canonical)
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
        for (entry in entries) {
            if (state.stopped) return
            checkActive()
            if (!entry.isDirectory) continue
            val nameLower = entry.name.lowercase()
            val childSegments = segmentsLower + nameLower
            val childCanonical = LegacyTreeWalker.canonicalOfOrNull(entry)
            if (childCanonical == null ||
                !LegacyTreeWalker.isInsideRoot(volumeRootCanonical, childCanonical)
            ) {
                counters.locationsInaccessible++
                continue
            }
            if (nameLower == ".thumbnails" || "thumbnail" in nameLower) {
                out.add(ThumbnailStoreRef(entry, childSegments, volumeRoot))
                continue
            }
            if (depth >= DISCOVERY_MAX_DEPTH) continue
            if (LegacyTreeWalker.isAndroidDataOrObb(childSegments)) continue
            if (!state.visitedCanonicalDirs.add(childCanonical)) continue
            discoverStores(
                dir = entry,
                segmentsLower = childSegments,
                depth = depth + 1,
                volumeRoot = volumeRoot,
                counters = counters,
                state = state,
                checkActive = checkActive,
                out = out,
            )
        }
    }

    companion object {
        const val SOURCE_ID = "thumbnail_store_walk_images"
        private const val MESSAGE_CODE = "thumbnail_store_scanning"
        private const val DISCOVERY_MAX_DEPTH = 2

        private val PARENTS: List<Pair<String, List<String>>> = listOf(
            "DCIM" to listOf("dcim"),
            "Pictures" to listOf("pictures"),
            "Android/media" to listOf("android", "media"),
            // Phase 5: video/audio homes can hold genuine thumbnail stores too.
            "Movies" to listOf("movies"),
            "Music" to listOf("music"),
        )
    }
}

/**
 * E3/E4 bounded survivor search inside user-granted SAF trees — the
 * scoped-storage plane (API 24+ wherever the user grants a folder;
 * the only file-plane coverage on API 30+). Grants are re-listed at
 * scan start and every tree is re-probed: a revoked grant mid-scan
 * degrades to counted inaccessible locations, never a crash.
 */
class CacheSurvivorWalkSource(
    sharedActiveIndex: SharedActiveMediaIndex,
    identityRegistry: WalkIdentityRegistry,
    uriValidator: CandidateContentValidator,
    fileValidator: CandidateContentValidator,
    volumeRootsProvider: (List<StorageVolumeInfo>) -> List<VolumeRoot>,
    checkpointStore: WalkCheckpointStore,
    context: Context,
    private val safGrantManager: SafGrantManager,
    videoValidator: ContentValidator? = null,
    audioValidator: ContentValidator? = null,
    documentValidator: ContentValidator? = null,
    archiveValidator: ContentValidator? = null,
) : BaseWalkPhotoSource(
    sharedActiveIndex, identityRegistry, uriValidator, fileValidator,
    volumeRootsProvider, checkpointStore, videoValidator, audioValidator,
    documentValidator, archiveValidator,
) {

    private val appContext: Context = context.applicationContext
    private val contentResolver = appContext.contentResolver

    override val kind: WalkSourceKind = WalkSourceKind.CACHE_SURVIVORS
    override val budgets: WalkBudgets = WalkBudgets(maxDepth = 6)
    override val messageCode: String = MESSAGE_CODE

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = SOURCE_ID,
        plane = AccessPlane.SAF,
        minSdk = 24,
        accessRequirement = AccessRequirement.NONE,
        categories = WALK_CATEGORIES,
        priority = SourceSchedulingPriority.CACHE_AND_THUMBNAILS,
    )

    override suspend fun runWalks(
        context: SourceScanContext,
        counters: WalkCounters,
        state: WalkTraversalState,
        onFile: suspend (WalkItem) -> Unit,
    ): WalkRunSummary {
        val grants = try {
            safGrantManager.listGrants()
        } catch (e: Exception) {
            emptyList()
        }
        var attempted = 0
        var readable = 0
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
                openStream = { uri -> openSafStream(uri) },
                checkActive = { context.checkActive() },
                onFile = onFile,
            )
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

    private fun openSafStream(uri: Uri): InputStream? = try {
        contentResolver.openInputStream(uri)
    } catch (e: Exception) {
        null
    }

    companion object {
        const val SOURCE_ID = "cache_survivor_walk_images"
        private const val MESSAGE_CODE = "cache_survivor_scanning"
    }
}
