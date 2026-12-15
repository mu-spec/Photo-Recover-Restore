package app.photorecovery.photo_recovery.engine.sources

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Bundle
import android.os.Build
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo
import app.photorecovery.photo_recovery.engine.model.toImageFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.VolumeState
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import kotlinx.coroutines.CancellationException

/** Pure decision rules for the MediaStore trash source (JVM-testable). */
object MediaStoreTrashLogic {

    /** Outcome of the (pure) publication decision for one provider row. */
    enum class PublicationDecision {
        PUBLISH,
        REJECT_NOT_TRASHED,
        REJECT_EXPIRED,
        REJECT_INVALID_CONTENT,
    }

    /**
     * Normalises a MediaStore date column to epoch milliseconds.
     * MediaStore stores DATE_ADDED/DATE_EXPIRES in *seconds*; values that
     * are already millisecond-scale (>= 10^12) are passed through unchanged
     * so a provider storing ms cannot overflow the conversion.
     */
    fun toEpochMs(raw: Long): Long? {
        if (raw <= 0L) return null
        return if (raw >= MILLIS_THRESHOLD) raw else raw * 1000L
    }

    private const val MILLIS_THRESHOLD = 1_000_000_000_000L

    fun isExpired(expiryEpochMs: Long?, nowEpochMs: Long): Boolean =
        expiryEpochMs != null && expiryEpochMs <= nowEpochMs

    /**
     * The publication gate, evaluated in a fixed order:
     * independent IS_TRASHED verification first (never trust the query
     * filter alone), then expiry, then genuine content validity.
     *
     * Identical content is NOT a rejection reason (FR-21, Phase 3A
     * correction): distinct trashed items with identical SHA-256 keep
     * their own identities and restorability. Hash equality only feeds
     * presentation grouping downstream.
     */
    fun decidePublication(
        isTrashedValue: Int,
        expiryEpochMs: Long?,
        nowEpochMs: Long,
        contentValid: Boolean,
        sha256: String?,
        hashDeferred: Boolean = false,
    ): PublicationDecision = when {
        isTrashedValue != 1 -> PublicationDecision.REJECT_NOT_TRASHED
        isExpired(expiryEpochMs, nowEpochMs) -> PublicationDecision.REJECT_EXPIRED
        !contentValid -> PublicationDecision.REJECT_INVALID_CONTENT
        // T-34 lazy hashing: a deferred (not-yet-computed) hash may
        // publish ONLY on independent IS_TRASHED evidence (checked
        // above) plus genuine content validity. A missing hash that
        // is NOT an honest deferral stays a rejection — partial or
        // fabricated hashes never pass here.
        sha256.isNullOrBlank() && !hashDeferred -> PublicationDecision.REJECT_INVALID_CONTENT
        else -> PublicationDecision.PUBLISH
    }

    /**
     * Deterministic presentation-group key for identical content. Every
     * published candidate carrying this hash shares the key; consumers
     * treat groups of 2+ as identical-content groups. The key never
     * replaces the candidate's own volume+URI identity.
     */
    fun identicalContentGroupId(sha256: String): String = "sha256:$sha256"

    /**
     * Presentation-only domain classification from the item's relative
     * path. This never influences deletion evidence — every candidate
     * reaching this point already has independent IS_TRASHED=1 evidence.
     * Ambiguous paths stay [SourceDomain.UNKNOWN_SOURCE].
     */
    fun classifyDomain(relativePath: String?, isRemovableVolume: Boolean): SourceDomain =
        // Single authority since Phase 3 (architecture §5 precedence,
        // cache/thumbnail winning over screenshots). Walk sources and the
        // trash source now share exactly one rule set.
        WalkDomainClassifier.classify(relativePath?.lowercase(), isRemovableVolume)

    /** Measured quality: sub-640px longest edge is honestly thumbnail-size. */
    fun qualityClass(widthPx: Int, heightPx: Int): QualityClass {
        val longest = maxOf(widthPx, heightPx)
        return if (longest >= FULL_SIZE_MIN_EDGE_PX) {
            QualityClass.FULL_SIZE
        } else {
            QualityClass.THUMBNAIL_SIZE
        }
    }

    const val FULL_SIZE_MIN_EDGE_PX = 640

    /**
     * Stable identity derived from collection + volume + MediaStore item
     * id (never a path). The collection namespace matters (Phase 4A):
     * photo id 5 and video id 5 on the same volume are distinct items
     * and must never collide in the store or a mixed restore batch.
     */
    fun candidateId(collectionKey: String, volumeId: String, mediaId: Long): String =
        "e1:$collectionKey:$volumeId:$mediaId"

    /** Volumes the trash query may legitimately address. */
    fun queryableVolumes(volumes: List<StorageVolumeInfo>): List<StorageVolumeInfo> =
        volumes.filter { volume ->
            volume.mediaStoreVolumeName != null &&
                volume.mediaStoreIndexed &&
                (volume.state == VolumeState.MOUNTED ||
                    volume.state == VolumeState.MOUNTED_READ_ONLY)
        }
}

/**
 * E1 — genuine MediaStore system-trash recovery (Phase 2 photos, API 30+;
 * Phase 4A generalises the identical pipeline to the Video and Audio
 * collections, each category-isolated behind its own config/validator).
 *
 * For every legitimately addressable volume this source queries the
 * configured collection with `QUERY_ARG_MATCH_TRASHED = MATCH_ONLY`, then
 * *independently* verifies `IS_TRASHED = 1` on every row before any
 * deletion evidence is asserted. Ordinary active media can therefore
 * never be published as deleted, even if a provider ignores the filter.
 *
 * Each surviving row must then pass genuine content validation for the
 * config's category (structural parse + sampled decode; SHA-256 in-scan
 * unless the T-34 lazy-hash policy defers it for large media — see
 * [MediaStoreTrashLogic.decidePublication]) before it is emitted as a
 * VERIFIED_DELETED candidate with E1 evidence. Distinct items with
 * identical bytes are all published (FR-21): hashed items share a
 * deterministic presentation-group key; deferred-hash items carry no
 * exact-duplicate group (their bytes were not compared). Identical
 * active copies (bounded same-size hash comparison) are flagged
 * [ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS] without
 * erasing the deletion evidence; when the comparison cannot run (e.g.
 * deferred hash) the relationship stays
 * [ExistingMediaRelationship.UNKNOWN], never a false "none".
 *
 * API 24–29: the descriptor's minSdk (30) keeps this source out of the
 * authorised set entirely; the in-scan guard below is defence in depth.
 * No trash API is ever invoked on those levels.
 */
class MediaStoreTrashSource(
    private val contentResolver: ContentResolver,
    private val contentValidator: ContentValidator,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Collection configuration. Each config pairs its collection with
     * the matching category [ContentValidator]. */
    private val config: MediaStoreTrashConfig = MediaStoreTrashConfigs.IMAGES,
) : RecoverySource {

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = config.sourceId,
        plane = AccessPlane.MEDIA_STORE,
        minSdk = config.minSdk,
        accessRequirement = config.accessRequirement,
        category = config.category,
        implemented = config.implemented,
        priority = SourceSchedulingPriority.MEDIASTORE_TRASH,
    )

    override suspend fun scan(
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): SourceOutcome {
        val counters = ScanCounters(config.sourceId)
        if (!config.implemented) {
            // Prepared configuration without an implemented engine.
            // Refuse honestly — never publish wrong-category or
            // unvalidated candidates. Defence in depth for future
            // categories (documents/archives, Phase 5A).
            return counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.FAILED,
                failureReason = FailureReason.UNKNOWN,
                detailCode = DETAIL_COLLECTION_NOT_IMPLEMENTED,
            )
        }
        if (!context.capabilities.mediaStoreTrashSupported ||
            Build.VERSION.SDK_INT < config.minSdk
        ) {
            return counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.FAILED,
                failureReason = FailureReason.UNKNOWN,
                detailCode = DETAIL_TRASH_API_UNAVAILABLE,
            )
        }
        val volumes = MediaStoreTrashLogic.queryableVolumes(context.capabilities.volumes)
        if (volumes.isEmpty()) {
            return counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.COMPLETED,
                detailCode = DETAIL_NO_QUERYABLE_VOLUMES,
            )
        }

        // Presentation-group accounting only (FR-21): hashes of already
        // published items, used to count identical-content extra copies.
        // Membership never blocks publication.
        val publishedHashes = mutableSetOf<String>()
        // Phase 9 (§14): per-scan memo of active-row SHA-256 values for
        // the identical-active-twin comparison. The same-size active row
        // may be compared against many trashed items; hash it once per
        // scan instead of on every comparison. Session-scoped (created
        // here, never on the source instance), so no stale hashes can
        // leak across scans.
        val activeHashCache = HashMap<String, String>()
        var volumesSucceeded = 0
        var permissionFailures = 0
        var firstFailureDetail: String? = null

        for (volume in volumes) {
            context.checkActive()
            try {
                scanVolume(volume, context, emit, counters, publishedHashes, activeHashCache)
                volumesSucceeded++
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                permissionFailures++
                if (firstFailureDetail == null) firstFailureDetail = DETAIL_VOLUME_PERMISSION
            } catch (e: Exception) {
                if (firstFailureDetail == null) {
                    firstFailureDetail = e.javaClass.simpleName
                }
            }
        }

        return when {
            volumesSucceeded > 0 -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.COMPLETED,
                detailCode = if (firstFailureDetail != null) DETAIL_PARTIAL_VOLUME_FAILURE else null,
            )
            permissionFailures > 0 -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.FAILED,
                failureReason = FailureReason.PERMISSION_DENIED,
                detailCode = DETAIL_VOLUME_PERMISSION,
            )
            else -> counters.toOutcome(
                sessionId = context.sessionId,
                status = SourceScanStatus.FAILED,
                failureReason = FailureReason.IO_ERROR,
                detailCode = firstFailureDetail,
            )
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun scanVolume(
        volume: StorageVolumeInfo,
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
        counters: ScanCounters,
        publishedHashes: MutableSet<String>,
        activeHashCache: MutableMap<String, String>,
    ) {
        val collection = collectionUri(
            requireNotNull(volume.mediaStoreVolumeName),
        )
        val queryArgs = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val cursor = contentResolver.query(
            collection, projectionFor(config.collectionKey), queryArgs, null,
        )
            ?: return
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIndex = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val takenIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
            val addedIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            val expiresIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
            val trashedIndex = it.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
            val pathIndex = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val rowSizeIndex = it.getColumnIndex(MediaStore.MediaColumns.SIZE)

            while (it.moveToNext()) {
                context.checkActive()
                counters.recordsInspected++

                val mediaId = it.getLong(idIndex)
                val isTrashedValue = if (trashedIndex >= 0) it.getInt(trashedIndex) else 0
                val expiryMs = if (expiresIndex >= 0) {
                    MediaStoreTrashLogic.toEpochMs(it.getLong(expiresIndex))
                } else {
                    null
                }
                val itemUri = ContentUris.withAppendedId(collection, mediaId)
                val locatorUri = itemUri.toString()
                val now = clock()

                // Cheap rejections first: independent IS_TRASHED evidence
                // and expiry are decided before any content I/O. (The full
                // gate is re-evaluated below with the content outcome.)
                if (isTrashedValue != 1) {
                    counters.rejectedOrdinaryPhotos++
                    continue
                }
                if (MediaStoreTrashLogic.isExpired(expiryMs, now)) {
                    counters.invalidOrInaccessible++
                    continue
                }

                val validation = try {
                    contentValidator.validate(locatorUri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    counters.invalidOrInaccessible++
                    continue
                }
                val hashDeferred =
                    validation.hashVerificationState == HashVerificationState.DEFERRED
                val decision = MediaStoreTrashLogic.decidePublication(
                    isTrashedValue = isTrashedValue,
                    expiryEpochMs = expiryMs,
                    nowEpochMs = now,
                    contentValid = validation.isValid,
                    sha256 = validation.sha256,
                    hashDeferred = hashDeferred,
                )
                when (decision) {
                    MediaStoreTrashLogic.PublicationDecision.PUBLISH -> {
                        // sha256 is null only for T-34 deferred large media
                        // (decidePublication has already gated that case).
                        val sha = validation.sha256
                        if (sha != null && !publishedHashes.add(sha)) {
                            // Identical bytes to an already-published
                            // distinct item: still publish (FR-21); count
                            // as an identical-content extra copy.
                            counters.identicalContentExtraCopies++
                        }
                        if (hashDeferred) counters.deferredHashCount++
                        val width = validation.widthPx
                        val height = validation.heightPx
                        val hasActiveTwin = if (sha == null) {
                            null // deferred hash: comparison cannot run
                        } else {
                            hasIdenticalActiveCopy(
                                collection = collection,
                                ownUri = locatorUri,
                                sizeBytes = validation.sizeBytes,
                                sha256 = sha,
                                counters = counters,
                                activeHashCache = activeHashCache,
                            )
                        }
                        val relativePath = if (pathIndex >= 0) it.getString(pathIndex) else null
                        val capturedAt = (if (takenIndex >= 0) it.getLong(takenIndex) else 0L)
                            .takeIf { taken -> taken > 0L }
                            ?: if (addedIndex >= 0) {
                                MediaStoreTrashLogic.toEpochMs(it.getLong(addedIndex))
                            } else {
                                null
                            }
                        val rowSizeBytes = if (rowSizeIndex >= 0) {
                            it.getLong(rowSizeIndex)
                        } else {
                            0L
                        }
                        val effectiveSizeBytes = when {
                            validation.sizeBytes > 0L -> validation.sizeBytes
                            rowSizeBytes > 0L -> rowSizeBytes
                            else -> null
                        }
                        val candidate = RecoveryCandidate(
                            candidateId = MediaStoreTrashLogic.candidateId(
                                config.collectionKey, volume.volumeId, mediaId,
                            ),
                            sessionId = context.sessionId,
                            sourceId = config.sourceId,
                            domain = MediaStoreTrashLogic.classifyDomain(
                                relativePath, volume.isRemovable,
                            ),
                            volumeId = volume.volumeId,
                            locatorKind = LocatorKind.MEDIA_STORE_URI,
                            locatorUri = locatorUri,
                            format = validation.fileFormat.toImageFormat(),
                            widthPx = width,
                            heightPx = height,
                            sizeBytes = effectiveSizeBytes,
                            capturedAtEpochMs = capturedAt,
                            discoveredAtEpochMs = now,
                            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                            qualityClass = if (width != null && height != null) {
                                MediaStoreTrashLogic.qualityClass(width, height)
                            } else {
                                QualityClass.UNKNOWN
                            },
                            sha256 = sha,
                            validationStatus = ValidationStatus.VALID,
                            accessibility = CandidateAccessibility.ACCESSIBLE,
                            restorationEligibility = if (hasActiveTwin == true) {
                                RestorationEligibility.ELIGIBLE_REDUNDANT
                            } else {
                                RestorationEligibility.ELIGIBLE
                            },
                            existingMediaRelationship = when (hasActiveTwin) {
                                true -> ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS
                                false -> ExistingMediaRelationship.NONE
                                null -> ExistingMediaRelationship.UNKNOWN
                            },
                            displayName = if (nameIndex >= 0) it.getString(nameIndex) else null,
                            recoveryClass = RecoveryClass.VERIFIED_DELETED,
                            trashExpiresAtEpochMs = expiryMs,
                            category = config.category,
                            fileFormat = validation.fileFormat,
                            mimeType = FileFormatRegistry.mimeTypeOf(
                                validation.fileFormat,
                            ),
                            durationMs = validation.durationMs,
                            hashVerificationState =
                                validation.hashVerificationState,
                            previewAvailable = when (config.category) {
                                FileCategory.PHOTO -> true
                                // Video previews exist only when the
                                // validator genuinely decoded a frame.
                                FileCategory.VIDEO -> validation.sampledFrameDecoded
                                else -> false
                            },
                            exactDuplicateGroupId = sha?.let {
                                MediaStoreTrashLogic.identicalContentGroupId(it)
                            },
                        )
                        emit(candidate)
                        counters.published++
                        counters.verifiedDeleted++
                    }
                    MediaStoreTrashLogic.PublicationDecision.REJECT_NOT_TRASHED ->
                        counters.rejectedOrdinaryPhotos++
                    MediaStoreTrashLogic.PublicationDecision.REJECT_EXPIRED,
                    MediaStoreTrashLogic.PublicationDecision.REJECT_INVALID_CONTENT ->
                        counters.invalidOrInaccessible++
                }

                if (counters.recordsInspected % PROGRESS_EVERY_RECORDS == 0) {
                    context.emitProgress(
                        itemsScanned = counters.recordsInspected,
                        candidatesFound = counters.published,
                        messageCode = MESSAGE_CODE,
                    )
                }
            }
        }
    }

    /** Collection Uri for this source's configured MediaStore collection. */
    private fun collectionUri(volumeName: String): android.net.Uri =
        when (config.collectionKey) {
            "images" -> MediaStore.Images.Media.getContentUri(volumeName)
            "video" -> MediaStore.Video.Media.getContentUri(volumeName)
            "audio" -> MediaStore.Audio.Media.getContentUri(volumeName)
            else -> throw IllegalArgumentException(
                "unknown trash collection: ${config.collectionKey}",
            )
        }

    /**
     * Bounded identical-active-copy detection: queries active (default
     * filter excludes trashed) items of the same byte size on the same
     * volume and hashes at most a few of them. The total hash budget per
     * scan is capped; exhausting it returns null (relationship UNKNOWN —
     * never silently "no active copy"). Deletion evidence is unaffected
     * either way.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun hasIdenticalActiveCopy(
        collection: android.net.Uri,
        ownUri: String,
        sizeBytes: Long,
        sha256: String,
        counters: ScanCounters,
        activeHashCache: MutableMap<String, String>,
    ): Boolean? {
        if (counters.activeHashChecks >= MAX_ACTIVE_HASH_CHECKS) return null
        val selection = "${MediaStore.MediaColumns.SIZE} = ?"
        val selectionArgs = arrayOf(sizeBytes.toString())
        val cursor = try {
            contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                selectionArgs,
                null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            var examined = 0
            while (it.moveToNext() && examined < MAX_ACTIVE_ROWS_PER_CANDIDATE) {
                val activeUri = ContentUris.withAppendedId(
                    collection, it.getLong(idIndex),
                ).toString()
                if (activeUri == ownUri) continue
                examined++
                // §14 reuse: a memoized active hash costs no budget and
                // no re-read; only a genuine new hash consumes budget.
                val cachedSha = activeHashCache[activeUri]
                val activeSha = if (cachedSha != null) {
                    cachedSha
                } else {
                    if (counters.activeHashChecks >= MAX_ACTIVE_HASH_CHECKS) return null
                    counters.activeHashChecks++
                    contentValidator.validate(activeUri).sha256?.also { measured ->
                        if (activeHashCache.size < MAX_ACTIVE_HASH_CACHE_ENTRIES) {
                            activeHashCache[activeUri] = measured
                        }
                    }
                }
                if (activeSha != null && activeSha == sha256) return true
            }
        }
        return false
    }

    /** Mutable per-scan accounting, folded into the [SourceOutcome] once. */
    private class ScanCounters(
        private val sourceId: String,
        var recordsInspected: Int = 0,
        var verifiedDeleted: Int = 0,
        var rejectedOrdinaryPhotos: Int = 0,
        var identicalContentExtraCopies: Int = 0,
        var invalidOrInaccessible: Int = 0,
        var published: Int = 0,
        var activeHashChecks: Int = 0,
        var deferredHashCount: Int = 0,
    ) {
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
            verifiedDeletedCandidates = verifiedDeleted,
            rejectedOrdinaryPhotos = rejectedOrdinaryPhotos,
            identicalContentExtraCopies = identicalContentExtraCopies,
            invalidOrInaccessibleCount = invalidOrInaccessible,
            deferredHashCount = deferredHashCount,
        )
    }

    companion object {
        const val SOURCE_ID = "mediastore_trash"

        private const val MESSAGE_CODE = "media_store_trash_scanning"
        private const val DETAIL_TRASH_API_UNAVAILABLE = "trash_api_unavailable"
        private const val DETAIL_NO_QUERYABLE_VOLUMES = "no_queryable_volumes"
        private const val DETAIL_VOLUME_PERMISSION = "volume_permission_denied"
        private const val DETAIL_PARTIAL_VOLUME_FAILURE = "partial_volume_failure"
        private const val DETAIL_COLLECTION_NOT_IMPLEMENTED =
            "collection_not_implemented"

        private const val PROGRESS_EVERY_RECORDS = 25
        private const val MAX_ACTIVE_ROWS_PER_CANDIDATE = 5
        private const val MAX_ACTIVE_HASH_CHECKS = 100
        /** Phase 9 (§14): bound on per-scan memoized active hashes. */
        private const val MAX_ACTIVE_HASH_CACHE_ENTRIES = 20_000

        /**
         * Per-collection projection. DATE_TAKEN exists on Images/Video
         * but NOT Audio — projecting it there would fail the query.
         * Everything else is a shared MediaColumns column.
         */
        @RequiresApi(Build.VERSION_CODES.R)
        private fun projectionFor(collectionKey: String): Array<String> {
            val common = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_EXPIRES,
                MediaStore.MediaColumns.IS_TRASHED,
                MediaStore.MediaColumns.RELATIVE_PATH,
            )
            return if (collectionKey == "audio") {
                common
            } else {
                common + MediaStore.Images.Media.DATE_TAKEN
            }
        }
    }
}
