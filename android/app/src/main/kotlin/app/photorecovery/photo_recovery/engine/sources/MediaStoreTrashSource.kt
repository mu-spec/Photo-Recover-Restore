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
import app.photorecovery.photo_recovery.engine.model.toFileFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.model.VolumeState
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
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
    ): PublicationDecision = when {
        isTrashedValue != 1 -> PublicationDecision.REJECT_NOT_TRASHED
        isExpired(expiryEpochMs, nowEpochMs) -> PublicationDecision.REJECT_EXPIRED
        !contentValid || sha256.isNullOrBlank() -> PublicationDecision.REJECT_INVALID_CONTENT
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
    fun classifyDomain(relativePath: String?, isRemovableVolume: Boolean): SourceDomain {
        val path = relativePath?.lowercase().orEmpty()
        return when {
            "screenshot" in path -> SourceDomain.SCREENSHOTS
            ".thumbnails" in path || "/cache" in path || "thumbnail" in path ->
                SourceDomain.CACHE_THUMBNAILS
            "download" in path -> SourceDomain.DOWNLOADS_SAVED
            "whatsapp" in path || "telegram" in path || "signal" in path ||
                "kakao" in path || "wechat" in path -> SourceDomain.MESSAGING_SHARED
            "dcim" in path || "pictures" in path -> SourceDomain.GALLERY_CAMERA
            isRemovableVolume -> SourceDomain.SD_CARD_OTHER_STORAGE
            else -> SourceDomain.UNKNOWN_SOURCE
        }
    }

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

    /** Stable identity derived from volume + MediaStore item id (never a path). */
    fun candidateId(volumeId: String, mediaId: Long): String =
        "e1:$volumeId:$mediaId"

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
 * E1 — genuine MediaStore system-trash recovery (Phase 2, API 30+).
 *
 * For every legitimately addressable volume this source queries the
 * Images collection with `QUERY_ARG_MATCH_TRASHED = MATCH_ONLY`, then
 * *independently* verifies `IS_TRASHED = 1` on every row before any
 * deletion evidence is asserted. Ordinary active photos can therefore
 * never be published as deleted, even if a provider ignores the filter.
 *
 * Each surviving row must then pass genuine content validation
 * (signature/dimensions/decode/SHA-256 — see
 * [app.photorecovery.photo_recovery.engine.validation.ResolverCandidateContentValidator])
 * before it is emitted as a VERIFIED_DELETED candidate with E1 evidence.
 * Distinct items with identical bytes are all published (FR-21): they
 * share a deterministic presentation-group key and are counted as
 * identical-content extra copies, never rejected. Identical active copies
 * (bounded same-size hash comparison) are flagged
 * [ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS] without erasing
 * the deletion evidence.
 *
 * API 24–29: the descriptor's minSdk (30) keeps this source out of the
 * authorised set entirely; the in-scan guard below is defence in depth.
 * No trash API is ever invoked on those levels.
 */
class MediaStoreTrashSource(
    private val contentResolver: ContentResolver,
    private val contentValidator: CandidateContentValidator,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** Collection configuration (Phase 3A). Only IMAGES is implemented in
     * this build; VIDEO/AUDIO configs refuse to scan until Phase 4A. */
    private val config: MediaStoreTrashConfig = MediaStoreTrashConfigs.IMAGES,
) : RecoverySource {

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = config.sourceId,
        plane = AccessPlane.MEDIA_STORE,
        minSdk = config.minSdk,
        accessRequirement = config.accessRequirement,
        category = config.category,
        implemented = config.implemented,
    )

    override suspend fun scan(
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): SourceOutcome {
        val counters = ScanCounters(config.sourceId)
        if (!config.implemented) {
            // Prepared configuration without an implemented engine (Phase
            // 4A owns video/audio). Refuse honestly — never publish
            // wrong-category or unvalidated candidates. Production never
            // registers these configs in Phase 3A; this is defence in depth.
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
        var volumesSucceeded = 0
        var permissionFailures = 0
        var firstFailureDetail: String? = null

        for (volume in volumes) {
            context.checkActive()
            try {
                scanVolume(volume, context, emit, counters, publishedHashes)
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
    ) {
        val collection = collectionUri(
            requireNotNull(volume.mediaStoreVolumeName),
        )
        val queryArgs = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val cursor = contentResolver.query(collection, PROJECTION, queryArgs, null)
            ?: return
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameIndex = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val takenIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
            val addedIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
            val expiresIndex = it.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
            val trashedIndex = it.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
            val pathIndex = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)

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
                val decision = MediaStoreTrashLogic.decidePublication(
                    isTrashedValue = isTrashedValue,
                    expiryEpochMs = expiryMs,
                    nowEpochMs = now,
                    contentValid = validation.isValid,
                    sha256 = validation.sha256,
                )
                when (decision) {
                    MediaStoreTrashLogic.PublicationDecision.PUBLISH -> {
                        val sha = requireNotNull(validation.sha256)
                        if (!publishedHashes.add(sha)) {
                            // Identical bytes to an already-published
                            // distinct item: still publish (FR-21); count
                            // as an identical-content extra copy.
                            counters.identicalContentExtraCopies++
                        }
                        val width = requireNotNull(validation.widthPx)
                        val height = requireNotNull(validation.heightPx)
                        val hasActiveTwin = hasIdenticalActiveCopy(
                            collection = collection,
                            ownUri = locatorUri,
                            sizeBytes = validation.sizeBytes,
                            sha256 = sha,
                            counters = counters,
                        )
                        val relativePath = if (pathIndex >= 0) it.getString(pathIndex) else null
                        val capturedAt = (if (takenIndex >= 0) it.getLong(takenIndex) else 0L)
                            .takeIf { taken -> taken > 0L }
                            ?: if (addedIndex >= 0) {
                                MediaStoreTrashLogic.toEpochMs(it.getLong(addedIndex))
                            } else {
                                null
                            }
                        val candidate = RecoveryCandidate(
                            candidateId = MediaStoreTrashLogic.candidateId(
                                volume.volumeId, mediaId,
                            ),
                            sessionId = context.sessionId,
                            sourceId = SOURCE_ID,
                            domain = MediaStoreTrashLogic.classifyDomain(
                                relativePath, volume.isRemovable,
                            ),
                            volumeId = volume.volumeId,
                            locatorKind = LocatorKind.MEDIA_STORE_URI,
                            locatorUri = locatorUri,
                            format = validation.format,
                            widthPx = width,
                            heightPx = height,
                            sizeBytes = validation.sizeBytes,
                            capturedAtEpochMs = capturedAt,
                            discoveredAtEpochMs = now,
                            evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                            qualityClass = MediaStoreTrashLogic.qualityClass(width, height),
                            sha256 = sha,
                            validationStatus = ValidationStatus.VALID,
                            accessibility = CandidateAccessibility.ACCESSIBLE,
                            restorationEligibility = if (hasActiveTwin) {
                                RestorationEligibility.ELIGIBLE_REDUNDANT
                            } else {
                                RestorationEligibility.ELIGIBLE
                            },
                            existingMediaRelationship = if (hasActiveTwin) {
                                ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS
                            } else {
                                ExistingMediaRelationship.NONE
                            },
                            displayName = if (nameIndex >= 0) it.getString(nameIndex) else null,
                            recoveryClass = RecoveryClass.VERIFIED_DELETED,
                            trashExpiresAtEpochMs = expiryMs,
                            category = config.category,
                            fileFormat = validation.format.toFileFormat(),
                            mimeType = FileFormatRegistry.mimeTypeOf(
                                validation.format.toFileFormat(),
                            ),
                            hashVerificationState =
                                HashVerificationState.VERIFIED,
                            previewAvailable = true,
                            exactDuplicateGroupId =
                                MediaStoreTrashLogic.identicalContentGroupId(sha),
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
     * filter excludes trashed) images of the same byte size on the same
     * volume and hashes at most a few of them. The total hash budget per
     * scan is capped; exhausting it simply leaves the relationship
     * unknown — deletion evidence is unaffected either way.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun hasIdenticalActiveCopy(
        collection: android.net.Uri,
        ownUri: String,
        sizeBytes: Long,
        sha256: String,
        counters: ScanCounters,
    ): Boolean {
        if (counters.activeHashChecks >= MAX_ACTIVE_HASH_CHECKS) return false
        val selection = "${MediaStore.MediaColumns.SIZE} = ?"
        val selectionArgs = arrayOf(sizeBytes.toString())
        val cursor = try {
            contentResolver.query(
                collection,
                arrayOf(MediaStore.Images.Media._ID),
                selection,
                selectionArgs,
                null,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return false
        cursor.use {
            val idIndex = it.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            var examined = 0
            while (it.moveToNext() && examined < MAX_ACTIVE_ROWS_PER_CANDIDATE) {
                val activeUri = ContentUris.withAppendedId(
                    collection, it.getLong(idIndex),
                ).toString()
                if (activeUri == ownUri) continue
                examined++
                if (counters.activeHashChecks >= MAX_ACTIVE_HASH_CHECKS) return false
                counters.activeHashChecks++
                val activeSha = contentValidator.validate(activeUri).sha256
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

        @RequiresApi(Build.VERSION_CODES.R)
        private val PROJECTION: Array<String> = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
    }
}
