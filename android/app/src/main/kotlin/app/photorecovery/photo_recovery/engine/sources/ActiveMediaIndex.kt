package app.photorecovery.photo_recovery.engine.sources

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.VolumeState
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import app.photorecovery.photo_recovery.engine.validation.ClassificationContext
import app.photorecovery.photo_recovery.engine.coordinator.PerformanceMetrics
import java.io.File

/**
 * Phase 3 active-media index: the identity substrate that lets walk
 * sources (and, through [ClassificationContext], the coordinator's
 * classifier) prove a discovered file is **not** still-active gallery
 * media before anything is presented as a surviving copy.
 *
 * The index is built once per scan from MediaStore's active (non-trashed)
 * image rows and is deliberately bounded:
 *  - paths: canonical absolute paths from `_DATA` where the platform
 *    exposes them (legacy plane / API 24–29 typically; may be absent under
 *    scoped storage, in which case [coversVolume] stays false and walk
 *    publication degrades to strongly-non-ordinary locations only);
 *  - content URIs for coordinator classification;
 *  - size buckets + name/dimension facts for bounded same-size hash
 *    comparison and thumbnail-to-active tie detection.
 *
 * Hashing is never done wholesale here: at most a few same-size active
 * rows are hashed per candidate, under a per-source budget (see
 * [WalkBudgets]), exactly like the E1 source's active-twin check.
 */
data class ActiveEntry(
    val contentUri: String,
    /** Canonical absolute path when `_DATA` exposed one; null otherwise. */
    val path: String? = null,
    val sizeBytes: Long? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val displayNameLower: String? = null,
)

data class ActiveMediaIndex(
    /** Canonical paths of active images (empty when `_DATA` unavailable). */
    val paths: Set<String> = emptySet(),
    /** Content URIs of active images. */
    val uris: Set<String> = emptySet(),
    /** path -> content URI (only where `_DATA` was exposed). */
    val uriByPath: Map<String, String> = emptyMap(),
    /** byte size -> active entries of that size (capped per bucket). */
    val bySize: Map<Long, List<ActiveEntry>> = emptyMap(),
    /** lower-cased display name -> active entries (capped per bucket). */
    val byName: Map<String, List<ActiveEntry>> = emptyMap(),
    /** Volume ids whose active rows were successfully indexed with paths. */
    val coveredVolumeIds: Set<String> = emptySet(),
    /** True when the index hit its row cap (coverage may be partial). */
    val truncated: Boolean = false,
    /**
     * True only when every indexable volume was fully indexed with paths
     * (Phase 4 correction): a capped, interrupted, partially visible or
     * failed index is **never** complete. Anything that needs "the whole
     * library was checked" must consult this flag, not row counts.
     */
    val complete: Boolean = false,
    val rowCount: Int = 0,
) {

    fun isActivePath(canonicalPath: String): Boolean = canonicalPath in paths

    /**
     * Per-volume coverage claim. Conservative since Phase 4: global
     * truncation invalidates every volume claim, because rows beyond the
     * cap could belong to any volume's tail.
     */
    fun coversVolume(volumeId: String): Boolean =
        !truncated && volumeId in coveredVolumeIds

    /**
     * Evidence-permitting thumbnail tie: an active entry with the same
     * display name whose measured dimensions dominate the thumbnail's
     * (the thumbnail is a reduced copy of a photo that still exists).
     * Name-only matches without dimension evidence never tie.
     */
    fun thumbnailTiedToActive(fileNameLower: String, longestEdgePx: Int): Boolean {
        val entries = byName[fileNameLower] ?: return false
        return entries.any { entry ->
            val activeLongest = listOfNotNull(entry.widthPx, entry.heightPx).maxOrNull()
            activeLongest != null &&
                longestEdgePx <= THUMBNAIL_TIE_MAX_EDGE_PX &&
                longestEdgePx <= activeLongest
        }
    }

    /**
     * Bounded same-size hash comparison against active entries. Returns
     * true only on an exact SHA-256 match; the caller owns the per-scan
     * budget and passes at most [WalkBudgets.maxActiveRowsPerCandidate]
     * examinations via [maxRowsToHash] (also capped by the bucket size).
     */
    fun hasActiveHashMatch(
        sizeBytes: Long,
        sha256: String,
        validator: CandidateContentValidator,
        maxRowsToHash: Int,
    ): Boolean {
        val bucket = bySize[sizeBytes] ?: return false
        var examined = 0
        for (entry in bucket) {
            if (examined >= maxRowsToHash) return false
            examined++
            val activeSha = try {
                validator.validate(entry.contentUri).sha256
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (activeSha != null && activeSha == sha256) return true
        }
        return false
    }

    /**
     * Phase 5 generic-category variant of [hasActiveHashMatch]: the same
     * bounded same-size comparison through a category [ContentValidator].
     * A deferred (null) active hash proves nothing and never matches —
     * equality is only ever claimed on verified full hashes.
     */
    fun hasActiveHashMatchGeneric(
        sizeBytes: Long,
        sha256: String,
        validator: ContentValidator,
        maxRowsToHash: Int,
    ): Boolean {
        val bucket = bySize[sizeBytes] ?: return false
        var examined = 0
        for (entry in bucket) {
            if (examined >= maxRowsToHash) return false
            examined++
            val activeSha = try {
                validator.validate(entry.contentUri).sha256
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (activeSha != null && activeSha == sha256) return true
        }
        return false
    }

    private companion object {
        /** Phase 9 (§14): bound on memoized active hashes per index. */
        const val MAX_ACTIVE_HASH_CACHE = 20_000
        /** Thumbnails tied to an active original are at most this long. */
        const val THUMBNAIL_TIE_MAX_EDGE_PX = 512
    }
}

/** Pure fragments of index construction (JVM-testable without a resolver). */
object ActiveMediaIndexLogic {

    /** Canonical-form path key used for every identity comparison. */
    fun canonicalPathKey(path: String): String = try {
        File(path).canonicalPath
    } catch (e: Exception) {
        path.trim().replace('\\', '/')
    }

    /**
     * Pure completeness rule (Phase 4 correction): the index is complete
     * only when it did not truncate and every indexable volume ended up
     * in the covered set. A failed/interrupted volume therefore poisons
     * completeness even though other volumes may still be usable.
     */
    fun isComplete(
        coveredVolumeIds: Set<String>,
        indexableVolumeIds: Set<String>,
        truncated: Boolean,
    ): Boolean = !truncated && indexableVolumeIds.isNotEmpty() &&
        coveredVolumeIds.containsAll(indexableVolumeIds)

    /**
     * Whether a volume's active rows may be queried for the index.
     * Mirrors the trash source's queryable-volume rule.
     */
    fun indexableVolumes(volumes: List<StorageVolumeInfo>): List<StorageVolumeInfo> =
        volumes.filter { volume ->
            volume.mediaStoreVolumeName != null &&
                volume.mediaStoreIndexed &&
                (volume.state == VolumeState.MOUNTED ||
                    volume.state == VolumeState.MOUNTED_READ_ONLY)
        }
}

/**
 * Builds the per-scan [ActiveMediaIndex] from MediaStore. All queries are
 * read-only, per-volume failures are isolated, and a volume that cannot be
 * indexed simply stays uncovered (degrading walk publication honestly
 * instead of failing it).
 */
object ActiveMediaIndexer {

    const val MAX_ROWS = 100_000
    private const val MAX_PER_SIZE_BUCKET = 8
    private const val MAX_PER_NAME_BUCKET = 8

    fun build(
        contentResolver: ContentResolver,
        volumes: List<StorageVolumeInfo>,
        maxRows: Int = MAX_ROWS,
        category: FileCategory = FileCategory.PHOTO,
    ): ActiveMediaIndex {
        val paths = LinkedHashSet<String>()
        val uris = LinkedHashSet<String>()
        val uriByPath = HashMap<String, String>()
        val bySize = HashMap<Long, MutableList<ActiveEntry>>()
        val byName = HashMap<String, MutableList<ActiveEntry>>()
        val covered = LinkedHashSet<String>()
        var truncated = false
        var rows = 0

        fun absorb(
            cursor: android.database.Cursor,
            collection: android.net.Uri,
            volumeId: String,
            dataColumn: Boolean,
        ) {
            val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
            if (idIdx < 0) return
            val dataIdx = if (dataColumn) cursor.getColumnIndex(MediaStore.MediaColumns.DATA) else -1
            val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val widthIdx = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
            val heightIdx = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
            while (cursor.moveToNext()) {
                if (rows >= maxRows) {
                    truncated = true
                    return
                }
                rows++
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(idIdx)).toString()
                uris.add(uri)
                val rawPath = if (dataIdx >= 0) cursor.getString(dataIdx) else null
                val path = rawPath?.takeIf { it.isNotBlank() }?.let {
                    ActiveMediaIndexLogic.canonicalPathKey(it)
                }
                val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx).takeIf { it > 0 } else null
                val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                val entry = ActiveEntry(
                    contentUri = uri,
                    path = path,
                    sizeBytes = size,
                    widthPx = if (widthIdx >= 0) cursor.getInt(widthIdx).takeIf { it > 0 } else null,
                    heightPx = if (heightIdx >= 0) cursor.getInt(heightIdx).takeIf { it > 0 } else null,
                    displayNameLower = name?.lowercase(),
                )
                if (path != null) {
                    paths.add(path)
                    uriByPath[path] = uri
                }
                if (size != null) {
                    val bucket = bySize.getOrPut(size) { mutableListOf() }
                    if (bucket.size < MAX_PER_SIZE_BUCKET) bucket.add(entry)
                }
                if (entry.displayNameLower != null) {
                    val bucket = byName.getOrPut(entry.displayNameLower) { mutableListOf() }
                    if (bucket.size < MAX_PER_NAME_BUCKET) bucket.add(entry)
                }
            }
            if (dataColumn) covered.add(volumeId)
        }

        val indexable = ActiveMediaIndexLogic.indexableVolumes(volumes)
        if (indexable.isNotEmpty()) {
            for (volume in indexable) {
                if (truncated) break
                val collection = collectionFor(
                    category,
                    requireNotNull(volume.mediaStoreVolumeName),
                )
                queryInto(
                    contentResolver, collection,
                    onCursor = { cursor, withData -> absorb(cursor, collection, volume.volumeId, withData) },
                )
            }
        } else if (Build.VERSION.SDK_INT < 29) {
            // API 24–28: single legacy external collection, no per-volume
            // names. Paths still index the primary (and SD) media set.
            queryInto(
                contentResolver,
                legacyCollection(category),
                onCursor = { cursor, withData -> absorb(cursor, legacyCollection(category), PRIMARY_FALLBACK_ID, withData) },
            )
        }

        // API 24-28 fallback indexes the primary collection under the
        // fallback id; completeness must require that coverage too (a
        // failed legacy query must never read as a complete index).
        val indexableIds = if (indexable.isEmpty() &&
            Build.VERSION.SDK_INT < 29
        ) {
            setOf(PRIMARY_FALLBACK_ID)
        } else {
            indexable.map { it.volumeId }.toSet()
        }
        val complete = ActiveMediaIndexLogic.isComplete(
            coveredVolumeIds = covered,
            indexableVolumeIds = indexableIds,
            truncated = truncated,
        )
        return ActiveMediaIndex(
            paths = paths,
            uris = uris,
            uriByPath = uriByPath,
            bySize = bySize,
            byName = byName,
            coveredVolumeIds = covered,
            truncated = truncated,
            complete = complete,
            rowCount = rows,
        )
    }

    private fun queryInto(
        contentResolver: ContentResolver,
        collection: android.net.Uri,
        onCursor: (android.database.Cursor, Boolean) -> Unit,
    ) {
        val selection = if (Build.VERSION.SDK_INT >= 30) {
            "${MediaStore.MediaColumns.IS_TRASHED} = 0"
        } else {
            null
        }
        // Preferred: include _DATA. Some providers/levels reject it; retry
        // without rather than losing the whole volume.
        val withData = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
        )
        val withoutData = withData.filterNot { it == MediaStore.MediaColumns.DATA }.toTypedArray()
        for ((projection, hasData) in listOf(withData to true, withoutData to false)) {
            try {
                val cursor = contentResolver.query(collection, projection, selection, null, null)
                    ?: return
                cursor.use { onCursor(it, hasData) }
                return
            } catch (e: Exception) {
                // Fall through to the no-DATA projection; if that also
                // fails the volume simply stays uncovered.
            }
        }
    }

    /** Per-category active-media collection for a named volume. */
    private fun collectionFor(category: FileCategory, volumeName: String): android.net.Uri =
        when (category) {
            FileCategory.VIDEO -> MediaStore.Video.Media.getContentUri(volumeName)
            FileCategory.AUDIO -> MediaStore.Audio.Media.getContentUri(volumeName)
            // Documents/archives/other: the Files collection is the only
            // MediaStore surface that indexes them (paths + sizes for
            // active identity; never deletion evidence by itself).
            FileCategory.DOCUMENT, FileCategory.ARCHIVE, FileCategory.OTHER ->
                MediaStore.Files.getContentUri(volumeName)

            else -> MediaStore.Images.Media.getContentUri(volumeName)
        }

    /** Per-category legacy (API 24-28) external collection. */
    private fun legacyCollection(category: FileCategory): android.net.Uri = when (category) {
        FileCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        FileCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        FileCategory.DOCUMENT, FileCategory.ARCHIVE, FileCategory.OTHER ->
            // MediaStore.Files defines no EXTERNAL_CONTENT_URI constant
            // (unlike Images/Video/Audio); the legacy external Files
            // collection is addressed by this well-known URI (the same
            // collection getContentUri("external") returns on API 29+).
            android.net.Uri.parse("content://media/external/file")

        else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }

    private const val PRIMARY_FALLBACK_ID = "primary"
}

/**
 * Lazily built, per-scan shared index. [invalidate] is called by the
 * coordinator at scan start; concurrent first-builds are serialised so
 * parallel walk sources share exactly one build.
 */
class SharedActiveMediaIndex(
    private val provider: (FileCategory) -> ActiveMediaIndex,
) {
    /** Phase 5: one lazily built index per media category (photo/video/
     * audio), each with its own tri-state completeness; [invalidate]
     * clears every category together at scan start. */
    private val cache = java.util.concurrent.ConcurrentHashMap<FileCategory, ActiveMediaIndex>()

    @Volatile
    private var cachedContext: ClassificationContext? = null

    fun get(category: FileCategory = FileCategory.PHOTO): ActiveMediaIndex =
        cache.computeIfAbsent(category) { requestedCategory ->
            val started = System.nanoTime()
            PerformanceMetrics.increment("active_index_builds_${requestedCategory.name.lowercase()}")
            try {
                provider(requestedCategory).also { index ->
                    PerformanceMetrics.recordDurationMs(
                        "active_index_build_${requestedCategory.name.lowercase()}_ms",
                        System.nanoTime() - started,
                    )
                    PerformanceMetrics.recordMaximum(
                        "active_index_rows_${requestedCategory.name.lowercase()}",
                        index.rowCount.toLong(),
                    )
                    PerformanceMetrics.increment(
                        "active_index_truncated_${requestedCategory.name.lowercase()}",
                        if (index.truncated) 1L else 0L,
                    )
                }
            } catch (error: Throwable) {
                PerformanceMetrics.recordDurationMs(
                    "active_index_build_${requestedCategory.name.lowercase()}_ms",
                    System.nanoTime() - started,
                )
                PerformanceMetrics.increment(
                    "active_index_build_failures_${requestedCategory.name.lowercase()}",
                )
                throw error
            }
        }

    fun invalidate() {
        synchronized(this) {
            cache.clear()
            cachedContext = null
        }
    }

    /**
     * Coordinator classification context backed by this index: active
     * content URIs *and* canonical file paths (FILE_PATH locators are
     * paths, so both identity forms must be present for the classifier's
     * backstop relationship rules to fire).
     */
    fun classificationContext(): ClassificationContext {
        cachedContext?.let { return it }
        return synchronized(this) {
            cachedContext ?: ClassificationContext(
                activeLocatorUris = get().uris + get().paths,
            ).also { cachedContext = it }
        }
    }
}
