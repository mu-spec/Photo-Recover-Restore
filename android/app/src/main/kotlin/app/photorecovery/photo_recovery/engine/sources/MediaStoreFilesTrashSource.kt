package app.photorecovery.photo_recovery.engine.sources

import android.content.ContentResolver
import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentValidationResult
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import kotlinx.coroutines.CancellationException

/**
 * Phase 5A E1 document/archive trash discovery via `MediaStore.Files`
 * (API 30+), **probe-gated and CONDITIONAL** (brief §5):
 *
 * The presence of `IS_TRASHED` in the inherited MediaStore contract does
 * not by itself prove third-party documents are discoverable through the
 * Files provider on every device. This source therefore *probes* first:
 * it attempts the bounded `IS_TRASHED = 1` query per volume inside
 * try/catch; a provider that rejects the column or the query ends the
 * scan COMPLETED with detail `document_trash_unsupported` and zero
 * candidates — an honest capability statement, never fabricated rows.
 *
 * Where the probe succeeds, rows are system-marked trashed documents —
 * independent deletion-state evidence of exactly the E1 class as media
 * trash. Every row is re-validated through the document/archive
 * validators before publication; nothing publishes on provider metadata
 * alone. Restoration stays CONDITIONAL: trash-restore via
 * `createTrashRequest` is not established for third-party Files rows in
 * this build, so candidates are honestly INELIGIBLE rather than
 * offering a handler that cannot exist yet (general copy restore is
 * Phase 8). Physical-device confirmation of Files-trash visibility is
 * part of the owner's consolidated verification plan.
 */
class MediaStoreFilesTrashSource(
    private val contentResolver: ContentResolver,
    private val documentValidator: ContentValidator,
    private val archiveValidator: ContentValidator,
    private val sharedActiveIndex: SharedActiveMediaIndex,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : RecoverySource {

    override val descriptor: SourceDescriptor = SourceDescriptor(
        sourceId = SOURCE_ID,
        plane = AccessPlane.MEDIA_STORE,
        minSdk = 30,
        accessRequirement = AccessRequirement.NONE,
        category = FileCategory.DOCUMENT,
        categories = setOf(FileCategory.DOCUMENT, FileCategory.ARCHIVE),
        priority = SourceSchedulingPriority.MEDIASTORE_TRASH,
    )

    private class Counters {
        var recordsInspected = 0
        var published = 0
        var invalid = 0
        var encrypted = 0
        var unsupported = 0
        var hashComparisons = 0
    }

    override suspend fun scan(
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): SourceOutcome {
        val counters = Counters()
        if (Build.VERSION.SDK_INT < 30) {
            return outcome(context, counters, SourceScanStatus.FAILED,
                FailureReason.UNKNOWN, DETAIL_TRASH_API_UNAVAILABLE)
        }
        val volumes = MediaStoreTrashLogic.queryableVolumes(context.capabilities.volumes)
        if (volumes.isEmpty()) {
            return outcome(context, counters, SourceScanStatus.COMPLETED, FailureReason.NONE, DETAIL_NO_VOLUMES)
        }
        var probeSucceeded = false
        var probeFailed = false
        for (volume in volumes) {
            context.checkActive()
            val volumeName = volume.mediaStoreVolumeName ?: continue
            val collection = try {
                MediaStore.Files.getContentUri(volumeName)
            } catch (e: Exception) {
                probeFailed = true
                continue
            }
            val cursor = try {
                contentResolver.query(
                    collection,
                    PROJECTION,
                    "${MediaStore.MediaColumns.IS_TRASHED} = 1",
                    null,
                    null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Capability probe result: this provider does not expose
                // Files trash to us. Honest CONDITIONAL, zero fabricated.
                probeFailed = true
                null
            }
            if (cursor == null) {
                probeFailed = true
                continue
            }
            probeSucceeded = true
            cursor.use {
                val idIdx = it.getColumnIndex(MediaStore.MediaColumns._ID)
                val trashedIdx = it.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                val dataIdx = it.getColumnIndex(MediaStore.MediaColumns.DATA)
                val sizeIdx = it.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val nameIdx = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                val expiresIdx = it.getColumnIndex(MediaStore.MediaColumns.DATE_EXPIRES)
                val modifiedIdx = it.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                if (idIdx < 0 || trashedIdx < 0) {
                    // The projection asks for the actual IS_TRASHED
                    // value; a provider that cannot expose it has not
                    // proven Files-trash support — honest CONDITIONAL.
                    probeFailed = true
                    return@use
                }
                var rows = 0
                while (it.moveToNext()) {
                    context.checkActive()
                    if (++rows > MAX_ROWS_PER_VOLUME) break
                    counters.recordsInspected++
                    // Independent per-row evidence (§2): the selection
                    // alone is not proof — verify this row's own value.
                    if (!isGenuinelyTrashedValue(it.getInt(trashedIdx))) {
                        counters.invalid++
                        continue
                    }
                    val expiryMs = if (expiresIdx >= 0) {
                        MediaStoreTrashLogic.toEpochMs(it.getLong(expiresIdx))
                    } else {
                        null
                    }
                    if (MediaStoreTrashLogic.isExpired(expiryMs, clock())) {
                        counters.invalid++
                        continue
                    }
                    val mediaId = it.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(collection, mediaId).toString()
                    val validation = validate(uri, counters) ?: continue
                    val relationship = relationshipFor(validation, uri, counters)
                    val path = if (dataIdx >= 0) it.getString(dataIdx) else null
                    val candidate = RecoveryCandidate(
                        candidateId = "e1f:${volume.volumeId}:$mediaId",
                        sessionId = context.sessionId,
                        sourceId = SOURCE_ID,
                        domain = WalkDomainClassifier.classify(
                            path?.lowercase(),
                            volume.isRemovable,
                        ),
                        volumeId = volume.volumeId,
                        locatorKind = LocatorKind.MEDIA_STORE_URI,
                        locatorUri = uri,
                        format = app.photorecovery.photo_recovery.engine.model.ImageFormat.UNKNOWN,
                        widthPx = null,
                        heightPx = null,
                        sizeBytes = validation.sizeBytes,
                        capturedAtEpochMs = if (modifiedIdx >= 0) {
                            it.getLong(modifiedIdx).takeIf { v -> v > 0 }?.times(1000L)
                        } else {
                            null
                        },
                        discoveredAtEpochMs = clock(),
                        evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                        qualityClass = QualityClass.UNKNOWN,
                        existingMediaRelationship = relationship,
                        sha256 = validation.sha256,
                        // Honest outcome (§7): encrypted structures
                        // carry UNSUPPORTED_FORMAT, never VALID.
                        validationStatus = validation.status,
                        accessibility = CandidateAccessibility.ACCESSIBLE,
                        // CONDITIONAL (see class doc): no established safe
                        // restore handler for third-party Files trash in
                        // this build. Never offer a broken control.
                        restorationEligibility = RestorationEligibility.INELIGIBLE,
                        displayName = if (nameIdx >= 0) it.getString(nameIdx) else null,
                        recoveryClass = RecoveryClass.VERIFIED_DELETED,
                        trashExpiresAtEpochMs = expiryMs,
                        category = validationCategory(validation),
                        fileFormat = validation.fileFormat,
                        mimeType = validation.mimeType,
                        pageCount = validation.pageCount,
                        hashVerificationState = validation.hashVerificationState,
                        previewAvailable = validationCategory(validation) ==
                            FileCategory.ARCHIVE || !validation.encrypted,
                        encrypted = validation.encrypted,
                        exactDuplicateGroupId = validation.sha256?.let {
                            MediaStoreTrashLogic.identicalContentGroupId(it)
                        },
                    )
                    emit(candidate)
                    counters.published++
                }
            }
        }
        val detail = when {
            !probeSucceeded && probeFailed -> DETAIL_TRASH_UNSUPPORTED
            probeFailed -> DETAIL_PARTIAL_PROBE_FAILURE
            else -> null
        }
        return outcome(context, counters, SourceScanStatus.COMPLETED, detailCode = detail)
    }

    /**
     * Document lane first; a plain archive answers UNSUPPORTED there and
     * is judged by the archive lane (same isolation rule as the walks).
     */
    private fun validate(
        uri: String,
        counters: Counters,
    ): ContentValidationResult? {
        val docResult = try {
            documentValidator.validate(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        // Encrypted-but-identified structures (§7) publish as honest
        // unreadable records (UNSUPPORTED_FORMAT + encrypted), never
        // as content-validated documents.
        if (docResult != null && (docResult.isValid || docResult.encrypted)) {
            if (docResult.encrypted) counters.encrypted++
            return docResult
        }
        val archiveResult = try {
            archiveValidator.validate(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (archiveResult != null && (archiveResult.isValid || archiveResult.encrypted)) {
            if (archiveResult.encrypted) counters.encrypted++
            return archiveResult
        }
        if (docResult?.status == ValidationStatus.UNSUPPORTED_FORMAT &&
            archiveResult?.status == ValidationStatus.UNSUPPORTED_FORMAT
        ) {
            counters.unsupported++
        }
        counters.invalid++
        return null
    }

    private fun validationCategory(result: ContentValidationResult): FileCategory =
        if (result.fileFormat == app.photorecovery.photo_recovery.engine.model.FileFormat.ZIP) {
            FileCategory.ARCHIVE
        } else {
            FileCategory.DOCUMENT
        }

    /**
     * Tri-state active-twin check against the category's Files-based
     * active index: verified-hash bucket match proves an identical
     * active copy; a deferred hash proves nothing (UNKNOWN).
     */
    private fun relationshipFor(
        result: ContentValidationResult,
        @Suppress("UNUSED_PARAMETER") uri: String,
        counters: Counters,
    ): ExistingMediaRelationship {
        val sha = result.sha256 ?: return ExistingMediaRelationship.UNKNOWN
        val category = validationCategory(result)
        val validator = if (category == FileCategory.ARCHIVE) archiveValidator else documentValidator
        val index = sharedActiveIndex.get(category)
        val bucket = index.bySize[result.sizeBytes]
        if (bucket.isNullOrEmpty()) return ExistingMediaRelationship.NONE
        if (counters.hashComparisons >= MAX_HASH_COMPARISONS) {
            return ExistingMediaRelationship.UNKNOWN
        }
        val examined = minOf(bucket.size, MAX_ROWS_PER_CANDIDATE)
        counters.hashComparisons += examined
        return if (index.hasActiveHashMatchGeneric(result.sizeBytes, sha, validator, examined)) {
            ExistingMediaRelationship.IDENTICAL_ACTIVE_COPY_EXISTS
        } else {
            ExistingMediaRelationship.NONE
        }
    }

    private fun outcome(
        context: SourceScanContext,
        counters: Counters,
        status: SourceScanStatus,
        detailCode: String?,
    ): SourceOutcome = SourceOutcome(
        sessionId = context.sessionId,
        sourceId = SOURCE_ID,
        status = status,
        candidatesEmitted = counters.published,
        detailCode = detailCode,
        recordsInspected = counters.recordsInspected,
        verifiedDeletedCandidates = counters.published,
        invalidOrInaccessibleCount = counters.invalid,
        encryptedFileCount = counters.encrypted,
        unsupportedFormatCount = counters.unsupported,
    )

    private fun outcome(
        context: SourceScanContext,
        counters: Counters,
        status: SourceScanStatus,
        failure: FailureReason,
        detailCode: String,
    ): SourceOutcome = outcome(context, counters, status, detailCode)
        .copy(failureReason = failure)

    companion object {
        const val SOURCE_ID = "mediastore_trash_documents"
        const val DETAIL_TRASH_API_UNAVAILABLE = "document_trash_api_unavailable"
        const val DETAIL_TRASH_UNSUPPORTED = "document_trash_unsupported"
        const val DETAIL_PARTIAL_PROBE_FAILURE = "document_trash_partial_unsupported"
        const val DETAIL_NO_VOLUMES = "no_queryable_volumes"
        private const val MAX_ROWS_PER_VOLUME = 5000
        private const val MAX_HASH_COMPARISONS = 100
        private const val MAX_ROWS_PER_CANDIDATE = 3

        /**
         * Whether a provider row's own IS_TRASHED value constitutes
         * genuine system-trash evidence. The query selection alone is
         * never proof (§2): every published row must carry value 1.
         */
        fun isGenuinelyTrashedValue(value: Int?): Boolean = value == 1

        private val PROJECTION = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.IS_TRASHED,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
    }
}
