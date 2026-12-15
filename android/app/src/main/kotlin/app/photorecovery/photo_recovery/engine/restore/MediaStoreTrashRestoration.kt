package app.photorecovery.photo_recovery.engine.restore

import android.app.Activity
import android.content.ContentResolver
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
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
 * Genuine system-trash restoration (Phase 2, E1).
 *
 * Pipeline per item: store lookup -> eligibility revalidation -> fresh
 * `IS_TRASHED = 1` + content-hash revalidation -> explicit system consent
 * via `createTrashRequest(..., false)` (chunked, at most
 * [MAX_URIS_PER_REQUEST] URIs) -> post-consent state + hash verification.
 * A RESTORED result is reported only when the item is verified un-trashed
 * with byte-identical content afterwards; acceptance of the consent dialog
 * alone is never success. The original item is restored in place — nothing
 * is copied, moved, overwritten or deleted.
 */
class MediaStoreTrashRestorationService(
    private val candidateStore: CandidateStore,
    private val contentValidator: CandidateContentValidator,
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
        val pending = mutableListOf<RecoveryCandidate>()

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
            // Pre-consent revalidation against live provider state.
            val preFailure = revalidateBeforeRestore(candidate)
            if (preFailure != null) {
                results[candidateId] = record(preFailure)
                continue
            }
            pending += candidate
        }

        // Chunked system consent + post-consent verification.
        for (chunk in pending.chunked(MAX_URIS_PER_REQUEST)) {
            val chunkLocators = chunk.mapNotNull { it.locatorUri }
            val outcome = try {
                consentLauncher.requestUntrash(chunkLocators)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ConsentOutcome.Failed(e.javaClass.simpleName)
            }
            when (outcome) {
                ConsentOutcome.Granted -> {
                    for (candidate in chunk) {
                        results[candidate.candidateId] = record(
                            verifyAfterRestore(candidate),
                        )
                    }
                }
                ConsentOutcome.Denied -> {
                    for (candidate in chunk) {
                        results[candidate.candidateId] = RestoreItemResult(
                            candidateId = candidate.candidateId,
                            status = RestorationStatus.SKIPPED,
                            failureReason = FailureReason.PERMISSION_DENIED,
                        )
                    }
                }
                is ConsentOutcome.Failed -> {
                    for (candidate in chunk) {
                        results[candidate.candidateId] = record(
                            RestoreItemResult(
                                candidateId = candidate.candidateId,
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

    /** Returns a failure result, or null when the item may proceed to consent. */
    private fun revalidateBeforeRestore(
        candidate: RecoveryCandidate,
    ): RestoreItemResult? {
        val trashed = trashedStateReader.readIsTrashed(requireNotNull(candidate.locatorUri))
        if (trashed != 1) {
            // Already restored elsewhere, permanently purged, or unreadable.
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = FailureReason.STALE_CANDIDATE,
            )
        }
        val validation = contentValidator.validate(requireNotNull(candidate.locatorUri))
        if (!validation.isValid) {
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = if (validation.failureReason != FailureReason.NONE) {
                    validation.failureReason
                } else {
                    FailureReason.DECODE_FAILED
                },
            )
        }
        if (candidate.sha256 != null && validation.sha256 != candidate.sha256) {
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = FailureReason.HASH_MISMATCH,
            )
        }
        return null
    }

    /** Post-consent verification: un-trashed AND byte-identical content. */
    private fun verifyAfterRestore(candidate: RecoveryCandidate): RestoreItemResult {
        val trashed = trashedStateReader.readIsTrashed(requireNotNull(candidate.locatorUri))
        if (trashed != 0) {
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = FailureReason.IO_ERROR,
            )
        }
        val validation = contentValidator.validate(requireNotNull(candidate.locatorUri))
        if (!validation.isValid || validation.sha256 != candidate.sha256) {
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.FAILED,
                failureReason = if (validation.sha256 != null &&
                    candidate.sha256 != null &&
                    validation.sha256 != candidate.sha256
                ) {
                    FailureReason.HASH_MISMATCH
                } else {
                    FailureReason.IO_ERROR
                },
            )
        }
        return RestoreItemResult(
            candidateId = candidate.candidateId,
            status = RestorationStatus.RESTORED,
            failureReason = FailureReason.NONE,
            destinationUri = candidate.locatorUri,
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
