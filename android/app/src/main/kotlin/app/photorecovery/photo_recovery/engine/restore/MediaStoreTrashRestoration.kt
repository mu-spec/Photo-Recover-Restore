package app.photorecovery.photo_recovery.engine.restore

import android.app.Activity
import android.content.ContentResolver
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Result of asking the system (user) to authorise an un-trash operation. */
sealed interface ConsentOutcome {
    /** The user confirmed in the system consent dialog. */
    data object Granted : ConsentOutcome

    /** The user declined or dismissed the system consent dialog. */
    data object Denied : ConsentOutcome

    /** The request itself could not be made (machine-readable detail only). */
    data class Failed(val detailCode: String) : ConsentOutcome
}

/**
 * Seam over the Android system consent dialog
 * (`MediaStore.createTrashRequest(..., false)` + `startIntentSenderForResult`).
 * Production implementation: [ActivityTrashConsentLauncher]. Locators are
 * opaque strings here so the pipeline stays JVM-testable; only the Android
 * implementations parse them into [Uri]s.
 */
fun interface TrashConsentLauncher {
    suspend fun requestUntrash(locators: List<String>): ConsentOutcome
}

/** Reads the current IS_TRASHED state of one item; null = unreadable/gone. */
fun interface TrashedStateReader {
    fun readIsTrashed(locator: String): Int?
}

/** ContentResolver-backed [TrashedStateReader] (explicit IS_TRASHED query). */
class AndroidTrashedStateReader(
    private val contentResolver: ContentResolver,
) : TrashedStateReader {

    override fun readIsTrashed(locator: String): Int? = try {
        // MATCH_INCLUDE (API 30+) so a trashed row is visible to this
        // single-item query at all; the returned IS_TRASHED value is then
        // the evidence, never the filter.
        val queryArgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.os.Bundle().apply {
                putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
            }
        } else {
            null
        }
        contentResolver.query(
            Uri.parse(locator),
            arrayOf(MediaStore.MediaColumns.IS_TRASHED),
            queryArgs,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                if (index >= 0) cursor.getInt(index) else null
            } else {
                null
            }
        }
    } catch (e: SecurityException) {
        null
    } catch (e: Exception) {
        null
    }
}

/**
 * Genuine system-trash restoration (Phase 2 E1 photos; Phase 4A extends
 * the identical pipeline to video/audio trash items).
 *
 * Pipeline per item: store lookup -> eligibility revalidation -> fresh
 * `IS_TRASHED = 1` + category content revalidation -> explicit system
 * consent via `createTrashRequest(..., false)` (chunked per category, at
 * most [MAX_URIS_PER_REQUEST] URIs) -> post-consent state + hash
 * verification. A RESTORED result is reported only when the item is
 * verified un-trashed with byte-identical content afterwards; acceptance
 * of the consent dialog alone is never success. The original item is
 * restored in place — nothing is copied, moved, overwritten or deleted.
 *
 * Hashing (T-34): items hashed in-scan are compared against their scan
 * SHA-256. Deferred-hash large media (no in-scan hash) are fully hashed
 * BEFORE consent via [restoreHasher] and re-hashed after; if either
 * full hash cannot be produced, or they differ, the item fails — a
 * deferred hash is never silently upgraded to "verified". Mixed
 * photo/video/audio batches reconcile per item: one category's failure
 * never poisons another's result.
 */
class MediaStoreTrashRestorationService(
    private val candidateStore: CandidateStore,
    /** Category content validator provider (registry-backed in
     * production): revalidation always uses the candidate's OWN
     * category validator, never another category's. */
    private val contentValidators: (FileCategory) -> ContentValidator?,
    /** Full-stream SHA-256 for restore-time hashing (uncapped). */
    private val restoreHasher: (String) -> String?,
    private val trashedStateReader: TrashedStateReader,
    private val consentLauncher: TrashConsentLauncher,
    private val counters: RestoreOutcomeCounters,
    private val revalidator: CandidateRevalidator = DefaultCandidateRevalidator(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
) : RestorationService {

    private val mutex = Mutex()

    override suspend fun restore(request: RestoreRequest): RestoreReport {
        if (!mutex.tryLock()) {
            // Another restoration is already awaiting consent/verification;
            // never queue a second competing system dialog.
            val busyItems = request.candidateIds.distinct().map { candidateId ->
                record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.UNKNOWN,
                    ),
                )
            }
            return RestoreReport(busyItems)
        }
        return try {
            withContext(ioDispatcher) { restoreInternal(request) }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun restoreInternal(request: RestoreRequest): RestoreReport {
        val results = LinkedHashMap<String, RestoreItemResult>()
        val pending = mutableListOf<PreparedItem>()

        for (candidateId in request.candidateIds) {
            if (results.containsKey(candidateId)) continue
            val candidate = candidateStore.find(request.sessionId, candidateId)
            if (candidate == null) {
                results[candidateId] = record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.STALE_CANDIDATE,
                    ),
                )
                continue
            }
            val rejection = revalidator.revalidate(candidate)
            if (rejection != null) {
                results[candidateId] = record(rejection)
                continue
            }
            if (!isRestorable(candidate)) {
                results[candidateId] = record(
                    RestoreItemResult(
                        candidateId = candidateId,
                        status = RestorationStatus.FAILED,
                        failureReason = FailureReason.RESTORATION_UNAVAILABLE,
                    ),
                )
                continue
            }
            // Pre-consent revalidation against live provider state
            // (incl. the restore-time hash anchor for deferred items).
            when (val pre = revalidateBeforeRestore(candidate)) {
                is PreRestore.Failed -> {
                    results[candidate.candidateId] = record(pre.result)
                    continue
                }
                is PreRestore.Ready -> pending += pre.item
            }
        }

        // Chunked system consent + post-consent verification. Chunks are
        // formed per category so one collection's consent failure cannot
        // interact with another category's items in the same dialog.
        val chunks = pending
            .groupBy { it.candidate.category }
            .values
            .flatMap { items -> items.chunked(MAX_URIS_PER_REQUEST) }
        for (chunk in chunks) {
            val chunkLocators = chunk.mapNotNull { it.candidate.locatorUri }
            val outcome = try {
                consentLauncher.requestUntrash(chunkLocators)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConsentOutcome.Failed(e.javaClass.simpleName)
            }
            when (outcome) {
                ConsentOutcome.Granted -> {
                    for (item in chunk) {
                        results[item.candidate.candidateId] = record(
                            verifyAfterRestore(item),
                        )
                    }
                }
                ConsentOutcome.Denied -> {
                    for (item in chunk) {
                        results[item.candidate.candidateId] = RestoreItemResult(
                            candidateId = item.candidate.candidateId,
                            status = RestorationStatus.SKIPPED,
                            failureReason = FailureReason.PERMISSION_DENIED,
                        )
                    }
                }
                is ConsentOutcome.Failed -> {
                    for (item in chunk) {
                        results[item.candidate.candidateId] = record(
                            RestoreItemResult(
                                candidateId = item.candidate.candidateId,
                                status = RestorationStatus.FAILED,
                                failureReason = FailureReason.IO_ERROR,
                            ),
                        )
                    }
                }
            }
        }

        // Preserve request order (distinct ids); every id gets exactly one result.
        val ordered = request.candidateIds.distinct().mapNotNull { results[it] }
        return RestoreReport(ordered)
    }

    private fun isRestorable(candidate: RecoveryCandidate): Boolean =
        sdkInt() >= 30 &&
            candidate.evidenceTier == EvidenceTier.E1_MEDIA_STORE_TRASHED &&
            candidate.locatorKind == LocatorKind.MEDIA_STORE_URI &&
            !candidate.locatorUri.isNullOrBlank()

    /** A candidate cleared for consent, anchored to the SHA-256 its
     * bytes must still have after un-trash. */
    private data class PreparedItem(
        val candidate: RecoveryCandidate,
        val expectedSha256: String,
    )

    private sealed interface PreRestore {
        data class Ready(val item: PreparedItem) : PreRestore
        data class Failed(val result: RestoreItemResult) : PreRestore
    }

    private fun failure(
        candidate: RecoveryCandidate,
        reason: FailureReason,
        hashState: HashVerificationState = HashVerificationState.UNVERIFIED,
    ): PreRestore.Failed = PreRestore.Failed(
        RestoreItemResult(
            candidateId = candidate.candidateId,
            status = RestorationStatus.FAILED,
            failureReason = reason,
            hashVerificationState = hashState,
        ),
    )

    /**
     * Pre-consent revalidation against live provider state. Returns the
     * prepared item (with its hash anchor) or the failure to record.
     * Deferred-hash items (T-34) are fully hashed HERE, before any
     * consent dialog: no full pre-restore hash, no un-trash.
     */
    private fun revalidateBeforeRestore(
        candidate: RecoveryCandidate,
    ): PreRestore {
        val locator = requireNotNull(candidate.locatorUri)
        val trashed = trashedStateReader.readIsTrashed(locator)
        if (trashed != 1) {
            // Already restored elsewhere, permanently purged, or unreadable.
            return failure(candidate, FailureReason.STALE_CANDIDATE)
        }
        val validator = contentValidators(candidate.category)
            ?: return failure(candidate, FailureReason.RESTORATION_UNAVAILABLE)
        val validation = try {
            validator.validate(locator)
        } catch (e: Exception) {
            return failure(candidate, FailureReason.IO_ERROR)
        }
        if (!validation.isValid) {
            return failure(
                candidate,
                if (validation.failureReason != FailureReason.NONE) {
                    validation.failureReason
                } else {
                    FailureReason.DECODE_FAILED
                },
            )
        }
        val expectedSha = when {
            candidate.sha256 != null -> {
                if (validation.sha256 != null &&
                    validation.sha256 != candidate.sha256
                ) {
                    return failure(
                        candidate, FailureReason.HASH_MISMATCH,
                        HashVerificationState.MISMATCH,
                    )
                }
                candidate.sha256
            }
            else -> {
                // Deferred at scan time (or hash unavailable): anchor to a
                // full hash computed now, before consent.
                validation.sha256 ?: restoreHasher(locator)
                    ?: return failure(
                        candidate, FailureReason.IO_ERROR,
                        HashVerificationState.NOT_AVAILABLE,
                    )
            }
        }
        return PreRestore.Ready(PreparedItem(candidate, expectedSha))
    }

    /**
     * Post-consent verification: un-trashed AND byte-identical to the
     * pre-restore anchor. The post hash comes from the category
     * validator when it hashed in this pass, else from a full
     * restore-time stream hash (deferred large media).
     */
    private fun verifyAfterRestore(item: PreparedItem): RestoreItemResult {
        val candidate = item.candidate
        val locator = requireNotNull(candidate.locatorUri)
        fun failed(reason: FailureReason, hashState: HashVerificationState) =
            RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = reason,
                hashVerificationState = hashState,
            )
        val trashed = trashedStateReader.readIsTrashed(locator)
        if (trashed != 0) {
            return failed(FailureReason.IO_ERROR, HashVerificationState.UNVERIFIED)
        }
        val validator = contentValidators(candidate.category)
            ?: return failed(
                FailureReason.RESTORATION_UNAVAILABLE,
                HashVerificationState.NOT_AVAILABLE,
            )
        val validation = try {
            validator.validate(locator)
        } catch (e: Exception) {
            return failed(FailureReason.IO_ERROR, HashVerificationState.NOT_AVAILABLE)
        }
        if (!validation.isValid) {
            return failed(
                if (validation.failureReason != FailureReason.NONE) {
                    validation.failureReason
                } else {
                    FailureReason.DECODE_FAILED
                },
                HashVerificationState.NOT_AVAILABLE,
            )
        }
        val postSha = validation.sha256 ?: restoreHasher(locator)
            ?: return failed(
                FailureReason.IO_ERROR,
                HashVerificationState.NOT_AVAILABLE,
            )
        if (postSha != item.expectedSha256) {
            return failed(FailureReason.HASH_MISMATCH, HashVerificationState.MISMATCH)
        }
        return RestoreItemResult(
            candidateId = candidate.candidateId,
            status = RestorationStatus.RESTORED,
            failureReason = FailureReason.NONE,
            destinationUri = candidate.locatorUri,
            hashVerificationState = HashVerificationState.VERIFIED,
        )
    }

    /** Records verified/failed outcomes; SKIPPED (user declined) is neither. */
    private fun record(result: RestoreItemResult): RestoreItemResult {
        when (result.status) {
            RestorationStatus.RESTORED -> counters.recordVerified()
            RestorationStatus.FAILED -> counters.recordFailed()
            else -> Unit
        }
        return result
    }

    companion object {
        /** createTrashRequest accepts at most 2,000 URIs; stay well below. */
        const val MAX_URIS_PER_REQUEST = 1000
    }
}

/**
 * Production consent launcher backed by the hosting Activity:
 * `MediaStore.createTrashRequest(resolver, uris, false)` (API 30+,
 * user confirmation always required) + `startIntentSenderForResult`.
 * The result is delivered via [onConsentResult] from
 * `Activity.onActivityResult`. Dialog launch happens on the main thread;
 * the coroutine suspends (never blocks) awaiting the user.
 */
class ActivityTrashConsentLauncher(
    private val activityProvider: () -> Activity?,
) : TrashConsentLauncher {

    private val lock = Any()
    private var pending: CancellableContinuation<ConsentOutcome>? = null

    override suspend fun requestUntrash(locators: List<String>): ConsentOutcome {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return ConsentOutcome.Failed(DETAIL_TRASH_API_UNAVAILABLE)
        }
        val activity = activityProvider()
            ?: return ConsentOutcome.Failed(DETAIL_NO_ACTIVITY)
        val uris = locators.map { Uri.parse(it) }
        val pendingIntent = try {
            MediaStore.createTrashRequest(activity.contentResolver, uris, false)
        } catch (e: Exception) {
            return ConsentOutcome.Failed(e.javaClass.simpleName)
        }
        return withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { continuation ->
                synchronized(lock) { pending = continuation }
                continuation.invokeOnCancellation {
                    synchronized(lock) {
                        if (pending === continuation) pending = null
                    }
                }
                try {
                    activity.startIntentSenderForResult(
                        pendingIntent.intentSender,
                        REQUEST_CODE_TRASH_CONSENT,
                        null,
                        0,
                        0,
                        0,
                    )
                } catch (e: IntentSender.SendIntentException) {
                    synchronized(lock) {
                        if (pending === continuation) pending = null
                    }
                    continuation.resume(ConsentOutcome.Failed(DETAIL_LAUNCH_FAILED))
                } catch (e: Exception) {
                    synchronized(lock) {
                        if (pending === continuation) pending = null
                    }
                    continuation.resume(ConsentOutcome.Failed(e.javaClass.simpleName))
                }
            }
        }
    }

    /**
     * Delivers an activity result. Returns true when [requestCode] belongs
     * to the trash-consent flow (handled, even if no continuation was
     * pending any more — e.g. the caller was cancelled).
     */
    fun onConsentResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQUEST_CODE_TRASH_CONSENT) return false
        val continuation = synchronized(lock) {
            pending.also { pending = null }
        }
        continuation?.resume(
            if (resultCode == Activity.RESULT_OK) {
                ConsentOutcome.Granted
            } else {
                ConsentOutcome.Denied
            },
        )
        return true
    }

    companion object {
        const val REQUEST_CODE_TRASH_CONSENT = 2402
        private const val DETAIL_NO_ACTIVITY = "no_activity"
        private const val DETAIL_TRASH_API_UNAVAILABLE = "trash_api_unavailable"
        private const val DETAIL_LAUNCH_FAILED = "consent_launch_failed"
    }
}
