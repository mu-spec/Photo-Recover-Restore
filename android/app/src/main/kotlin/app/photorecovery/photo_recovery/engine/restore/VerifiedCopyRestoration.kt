package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RestorationMethod
import app.photorecovery.photo_recovery.engine.model.RestorationStage
import app.photorecovery.photo_recovery.engine.model.RestorationStatus
import app.photorecovery.photo_recovery.engine.coordinator.PerformanceMetrics
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Verified byte-copy restoration (Phase 8 + final corrections §1/§3/§4).
 *
 * One pipeline serves surviving-file copies, SAF copies, cache/thumbnail
 * copies, Files-trash copy-recovery and embedded byte-range extraction:
 *
 *  PREPARING -> VERIFYING_SOURCE -> COPYING -> VERIFYING_DESTINATION ->
 *  VERIFIED -> PUBLISHING intent -> PUBLISHED -> COMPLETED (or FAILED / CANCELLED).
 *
 * Transaction safety: a journal record is written BEFORE the destination
 * is created, and a durable PUBLISHING intent precedes the provider call.
 * Startup reconciliation may delete only an exact owned destination that
 * has not entered publication; uncertain or published outputs are preserved.
 * MediaStore uses a pending row and legacy staging uses a private staging
 * directory. SAF providers create the selected final display name before
 * writing because rename/URI replacement is not assumed safe; partial SAF
 * documents may therefore be visible until verified, an important provider
 * and customer-experience limitation.
 *
 * Source freshness (§3): candidates with a verified discovery hash must
 * match it exactly. Deferred-hash candidates are anchored by the
 * combination of (a) pre-copy content validation when a validator
 * exists, (b) a stat-only freshness probe snapshot taken before and
 * after streaming (size/mtime drift ⇒ SOURCE_CHANGED), (c) expected
 * length equality, and (d) the complete streamed SHA-256, which is then
 * matched against an independently re-read destination. A deferred
 * result is NEVER claimed as scan-time byte equality — no discovery
 * hash existed to compare against. When no anchor at all is available
 * for a deferred candidate, restoration fails safely.
 *
 * Integrity: the destination is re-read and hashed independently; only
 * matching hashes/lengths plus confirmed publication may reach
 * COMPLETED. Failures/cancellation delete only the owned destination.
 */
class VerifiedCopyRestorer(
    private val sourceOpener: ContentOpener,
    private val destinationOpener: ContentOpener,
    private val destinationWriter: RestoreDestinationWriter,
    private val contentValidators: (FileCategory) -> ContentValidator?,
    private val onCleanupFailure: () -> Unit = {},
    private val onStage: (candidateId: String, stage: RestorationStage) -> Unit =
        { _, _ -> },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val journal: RestoreTransactionJournal =
        RestoreTransactionJournal.inMemory(),
    private val freshnessProbe: SourceFreshnessProbe? = null,
) {

    suspend fun restore(
        candidate: RecoveryCandidate,
        kind: RestorationHandlerKind,
    ): RestoreItemResult {
        // Phase 9 (§31): genuine measured restoration work instrumentation.
        val startedNs = System.nanoTime()
        try {
            return withContext(ioDispatcher) {
                restoreInternal(candidate, kind)
            }
        } finally {
            PerformanceMetrics.recordDurationMs(
                "restore_copy_ms", System.nanoTime() - startedNs,
            )
            PerformanceMetrics.increment("restore_items")
        }
    }

    private suspend fun restoreInternal(
        candidate: RecoveryCandidate,
        kind: RestorationHandlerKind,
    ): RestoreItemResult {
        val method = RestorationHandlerRegistry.methodFor(kind)
        val embedded = kind == RestorationHandlerKind.EMBEDDED_EXTRACTION
        val sourceLocator = if (embedded) {
            candidate.hostLocatorUri
        } else {
            candidate.locatorUri
        }
        if (sourceLocator.isNullOrBlank()) {
            return failed(candidate, method, FailureReason.STALE_CANDIDATE)
        }

        val priorRecords = try {
            journal.records()
        } catch (_: Exception) {
            return failed(candidate, method, FailureReason.DESTINATION_UNAVAILABLE)
        }
        // Candidate IDs are stable source identities, not session-local row
        // numbers. An unresolved possible-output record must block another
        // session's restore too; otherwise a new scan could silently duplicate
        // a file whose provider URI was never journaled.
        if (priorRecords.any { it.candidateId == candidate.candidateId && !it.isTerminal }) {
            return failed(candidate, method, FailureReason.DESTINATION_UNAVAILABLE)
        }
        val prior = priorRecords.lastOrNull {
            it.sessionId == candidate.sessionId &&
                it.candidateId == candidate.candidateId
        }
        if (prior != null && prior.state == TxnState.COMPLETED) {
            val locator = prior.destinationLocator
            val expectedSha = prior.verifiedSha256
            val expectedLength = prior.verifiedLength
            val priorBytes = if (locator != null && expectedSha != null && expectedLength != null) {
                try {
                    hashStream(destinationOpener.open(locator))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else null
            if (priorBytes != null && priorBytes.sha256Hex == expectedSha &&
                priorBytes.total == expectedLength
            ) {
                return RestoreItemResult(
                    candidateId = candidate.candidateId,
                    status = RestorationStatus.RESTORED,
                    destinationUri = locator,
                    savedFileName = prior.savedDisplayName,
                    hashVerificationState = HashVerificationState.VERIFIED,
                    restorationMethod = method,
                    stage = RestorationStage.COMPLETED,
                    bytesTransferred = priorBytes.total,
                )
            }
            return failed(candidate, method, FailureReason.INTEGRITY_VERIFICATION_FAILED)
        }
        if (prior != null && !prior.isTerminal) {
            // Do not create a duplicate output while a previous transaction
            // still owns an unresolved picker/provider destination.
            return failed(candidate, method, FailureReason.DESTINATION_UNAVAILABLE)
        }

        val txnId = UUID.randomUUID().toString()
        val extension = RestoreFileNaming.extensionFor(candidate)
        val finalName = RestoreFileNaming.displayNameFor(candidate, extension)
        // Deterministic staging identity journaled before creation: the
        // crash window between allocation and its journal update is
        // covered because reconciliation can find this exact name.
        val stagingName = "frtxn-" + txnId.take(13) + "-" + finalName
        val spec = DestinationSpec(
            transactionId = txnId,
            displayName = finalName,
            stagingName = stagingName,
            mimeType = candidate.mimeType,
            relativePath = RestoreFileNaming.relativePathFor(candidate.category),
            category = candidate.category,
        )
        val expectedBytes = candidate.sizeBytes ?: candidate.containerLength

        // Journal BEFORE any destination creation (§1/§25): if durable
        // ownership cannot be recorded (storage failure or capacity
        // exhausted by retained non-terminal records), REFUSE — never
        // create an untracked destination, never fall back to memory.
        val journaled = journal.prepared(
            JournalRecord(
                txnId = txnId,
                sessionId = candidate.sessionId,
                candidateId = candidate.candidateId,
                method = method.name,
                state = TxnState.PREPARED,
                stagingName = stagingName,
                finalDisplayName = finalName,
                mimeType = candidate.mimeType,
                expectedLength = expectedBytes,
            ),
        )
        if (!journaled) {
            return failed(
                candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
                HashVerificationState.NOT_AVAILABLE,
            )
        }

        var handle: DestinationHandle? = null
        var publicationIntentRecorded = false
        try {
            // ---- PREPARING: space pre-check (advisory; write errors are
            // authoritative). ----
            onStage(candidate.candidateId, RestorationStage.PREPARING)
            val freeBytes = try {
                destinationWriter.freeBytesFor(candidate.category)
            } catch (e: Exception) {
                null
            }
            if (freeBytes != null && expectedBytes != null && freeBytes < expectedBytes) {
                journal.failed(txnId)
                return failed(candidate, method, FailureReason.INSUFFICIENT_SPACE)
            }

            // ---- VERIFYING_SOURCE ----
            onStage(candidate.candidateId, RestorationStage.VERIFYING_SOURCE)
            var probePre: SourceSnapshot? = null
            var restorationAnchorSha: String? = null
            if (embedded) {
                // Re-verify the exact range BEFORE writing anything.
                val offset = requireNotNull(candidate.containerOffset)
                val length = requireNotNull(candidate.containerLength)
                val pre = hashRange(sourceLocator, offset, length)
                    ?: return failJournaled(
                        txnId, candidate, method, FailureReason.SOURCE_CHANGED,
                        HashVerificationState.MISMATCH,
                    )
                val expectedSha = candidate.sha256
                if (expectedSha != null && pre.sha256Hex != expectedSha) {
                    return failJournaled(
                        txnId, candidate, method, FailureReason.SOURCE_CHANGED,
                        HashVerificationState.MISMATCH,
                    )
                }
            } else {
                probePre = freshnessProbe?.let { probe ->
                    try {
                        probe.snapshot(sourceLocator)
                    } catch (e: Exception) {
                        null
                    }
                }
                if (candidate.sha256 == null) {
                    // A fresh streamed hash only proves that the copy agrees
                    // with bytes read moments earlier; by itself it is not an
                    // identity anchor. Require independent source evidence:
                    // successful current-content validation or a usable stat
                    // snapshot. A measured length alone is only a consistency
                    // check and cannot prove the source identity.
                    val sourceValidator = try {
                        contentValidators(candidate.category)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    val sourceValidation = try {
                        sourceValidator?.validate(sourceLocator)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (sourceValidator != null && sourceValidation?.isValid != true) {
                        return failJournaled(
                            txnId, candidate, method, FailureReason.SOURCE_CHANGED,
                            HashVerificationState.MISMATCH,
                        )
                    }
                    val hasStatAnchor = probePre?.let {
                        it.sizeBytes != null || it.modifiedMs != null
                    } == true
                    if (sourceValidation?.isValid != true && !hasStatAnchor) {
                        return failJournaled(
                            txnId, candidate, method,
                            FailureReason.RESTORATION_UNAVAILABLE,
                            HashVerificationState.NOT_AVAILABLE,
                        )
                    }
                    // Deferred-hash anchoring (§27): metadata alone is
                    // NOT conclusive (same-size edits can preserve size
                    // and coarse timestamps), so the restoration-time
                    // anchor always includes a complete pre-copy SHA-256
                    // of the source stream. The copy stream must hash
                    // identically — proving the bytes read for anchoring
                    // are the bytes copied. This is restoration-time
                    // identity, never a claim of scan-time equality.
                    val anchorInput = try {
                        sourceOpener.open(sourceLocator)
                    } catch (e: SecurityException) {
                        return failJournaled(
                            txnId, candidate, method,
                            FailureReason.PERMISSION_DENIED,
                            HashVerificationState.NOT_AVAILABLE,
                        )
                    } catch (e: Exception) {
                        null
                    }
                    val anchor = hashStream(anchorInput)
                        ?: return failJournaled(
                            txnId, candidate, method, FailureReason.IO_ERROR,
                            HashVerificationState.NOT_AVAILABLE,
                        )
                    restorationAnchorSha = anchor.sha256Hex
                    if (candidate.sizeBytes != null &&
                        anchor.total != candidate.sizeBytes
                    ) {
                        return failJournaled(
                            txnId, candidate, method,
                            FailureReason.SOURCE_CHANGED,
                            HashVerificationState.MISMATCH,
                        )
                    }
                }
            }

            // ---- COPYING ----
            onStage(candidate.candidateId, RestorationStage.COPYING)
            handle = try {
                destinationWriter.create(spec)
            } catch (e: DestinationPickerCancelledException) {
                journal.cancelled(txnId)
                onStage(candidate.candidateId, RestorationStage.CANCELLED)
                return RestoreItemResult(
                    candidateId = candidate.candidateId,
                    status = RestorationStatus.CANCELLED,
                    failureReason = FailureReason.USER_CANCELLED,
                    stage = RestorationStage.CANCELLED,
                )
            } catch (e: SecurityException) {
                return failJournaled(txnId, candidate, method, FailureReason.PERMISSION_DENIED)
            } catch (e: IOException) {
                return failJournaled(
                    txnId, candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
                )
            } ?: return failJournaled(
                txnId, candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
            )
            if (!journal.allocated(txnId, handle.uri, handle.savedDisplayName)) {
                // Ownership record not durable: untracked output must not
                // survive — clean it up and fail honestly (§25).
                return failWithCleanup(
                    txnId, handle, candidate, method,
                    FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.NOT_AVAILABLE, 0L,
                ).also { handle = null }
            }

            val written = streamSourceToDestination(
                candidate = candidate,
                embedded = embedded,
                sourceLocator = sourceLocator,
                output = handle.openOutput(),
            )
            PerformanceMetrics.increment("restore_bytes_copied", written.total)

            // Source identity checks against scan-time evidence + probe.
            if (expectedBytes != null && written.total != expectedBytes) {
                return failWithCleanup(
                    txnId, handle, candidate, method, FailureReason.SOURCE_CHANGED,
                    HashVerificationState.MISMATCH, written.total,
                ).also { handle = null }
            }
            val anchorSha = restorationAnchorSha
            if (anchorSha != null && written.sha256Hex != anchorSha) {
                return failWithCleanup(
                    txnId, handle, candidate, method, FailureReason.SOURCE_CHANGED,
                    HashVerificationState.MISMATCH, written.total,
                ).also { handle = null }
            }
            val scanSha = candidate.sha256
            if (scanSha != null && written.sha256Hex != scanSha) {
                return failWithCleanup(
                    txnId, handle, candidate, method, FailureReason.SOURCE_CHANGED,
                    HashVerificationState.MISMATCH, written.total,
                ).also { handle = null }
            }
            if (probePre != null && !embedded) {
                val probePost = freshnessProbe?.let { probe ->
                    try {
                        probe.snapshot(sourceLocator)
                    } catch (e: Exception) {
                        null
                    }
                }
                val drifted = (probePre.sizeBytes != null &&
                    probePost?.sizeBytes != null &&
                    probePost.sizeBytes != probePre.sizeBytes) ||
                    (probePre.modifiedMs != null &&
                        probePost?.modifiedMs != null &&
                        probePost.modifiedMs != probePre.modifiedMs) ||
                    (probePre.sizeBytes != null && written.total != probePre.sizeBytes)
                if (drifted) {
                    return failWithCleanup(
                        txnId, handle, candidate, method,
                        FailureReason.SOURCE_CHANGED,
                        HashVerificationState.MISMATCH, written.total,
                    ).also { handle = null }
                }
            }

            // ---- VERIFYING_DESTINATION: independent re-read. ----
            onStage(candidate.candidateId, RestorationStage.VERIFYING_DESTINATION)
            val destHash = try {
                hashStream(destinationOpener.open(handle.uri))
            } catch (e: SecurityException) {
                null
            } catch (e: IOException) {
                null
            }
            if (destHash == null || destHash.total != written.total ||
                destHash.sha256Hex != written.sha256Hex
            ) {
                return failWithCleanup(
                    txnId, handle, candidate, method,
                    FailureReason.INTEGRITY_VERIFICATION_FAILED,
                    HashVerificationState.MISMATCH, written.total,
                ).also { handle = null }
            }
            PerformanceMetrics.increment("restore_bytes_verified", destHash.total)
            val validator = contentValidators(candidate.category)
            if (validator != null) {
                val destValidation = try {
                    validator.validate(handle.uri)
                } catch (e: Exception) {
                    null
                }
                if (destValidation == null || !destValidation.isValid) {
                    return failWithCleanup(
                        txnId, handle, candidate, method,
                        FailureReason.INTEGRITY_VERIFICATION_FAILED,
                        HashVerificationState.NOT_AVAILABLE, written.total,
                    ).also { handle = null }
                }
            }
            if (!journal.verified(txnId, written.sha256Hex, written.total)) {
                return failWithCleanup(
                    txnId, handle, candidate, method,
                    FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.VERIFIED, written.total,
                ).also { handle = null }
            }

            // ---- PUBLISHING: confirmation required before COMPLETED. ----
            onStage(candidate.candidateId, RestorationStage.PUBLISHING)
            val publishedHandle = requireNotNull(handle)
            if (!journal.publishing(
                    txnId,
                    publishedHandle.uri,
                    publishedHandle.savedDisplayName,
                )
            ) {
                return failWithCleanup(
                    txnId, publishedHandle, candidate, method,
                    FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.VERIFIED, written.total,
                ).also { handle = null }
            }
            // From this durable point onward a provider call could have made
            // the URI visible even if it throws or the process dies. Never
            // delete/terminalize it speculatively; reconciliation must inspect
            // this exact URI and preserve unreadable/mismatched outputs.
            publicationIntentRecorded = true
            val finalUri = publishedHandle.publish()
            if (finalUri == null) {
                handle = null
                return failed(
                    candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.VERIFIED, written.total,
                )
            }
            // Publication is now outside the staging handle's cleanup
            // ownership. Never delete this path after publication: on
            // shared storage another actor could replace it in a race.
            val savedFileName = publishedHandle.savedDisplayName
            handle = null
            // Re-read the final locator, not just the staging object, to
            // verify bytes survived the publication boundary unchanged.
            val publishedHash = try {
                hashStream(destinationOpener.open(finalUri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (publishedHash != null) {
                PerformanceMetrics.increment("restore_bytes_verified", publishedHash.total)
            }
            if (publishedHash == null ||
                publishedHash.total != written.total ||
                publishedHash.sha256Hex != written.sha256Hex
            ) {
                // Keep the exact journal-owned published locator nonterminal;
                // reconciliation may re-hash it but never deletes it.
                journal.published(txnId, finalUri, savedFileName)
                return failed(
                    candidate,
                    method,
                    if (publishedHash == null) FailureReason.DESTINATION_UNAVAILABLE
                    else FailureReason.INTEGRITY_VERIFICATION_FAILED,
                    if (publishedHash == null) HashVerificationState.NOT_AVAILABLE
                    else HashVerificationState.MISMATCH,
                    written.total,
                )
            }
            // A published output is not reported successful until its exact
            // locator/name and terminal completion can be read back from the
            // durable journal. On failure, retain the valid output and leave
            // the last nonterminal ownership record for reconciliation.
            if (!journal.published(txnId, finalUri, savedFileName)) {
                return failed(
                    candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.VERIFIED, written.total,
                )
            }
            if (!journal.completed(txnId)) {
                return failed(
                    candidate, method, FailureReason.DESTINATION_UNAVAILABLE,
                    HashVerificationState.VERIFIED, written.total,
                )
            }

            onStage(candidate.candidateId, RestorationStage.COMPLETED)
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.RESTORED,
                failureReason = FailureReason.NONE,
                destinationUri = finalUri,
                savedFileName = savedFileName,
                hashVerificationState = HashVerificationState.VERIFIED,
                restorationMethod = method,
                stage = RestorationStage.COMPLETED,
                bytesTransferred = written.total,
            )
        } catch (e: CancellationException) {
            if (publicationIntentRecorded) {
                // Keep the exact PUBLISHING/PUBLISHED journal ownership; a
                // cancellation cannot establish that provider publication
                // failed, so deleting would risk removing a visible file.
                handle = null
            } else {
                val cleanupFailed = handle?.let { !cleanup(it) } ?: false
                journal.cancelled(txnId, cleanupFailed = cleanupFailed)
            }
            onStage(candidate.candidateId, RestorationStage.CANCELLED)
            throw e
        } catch (e: SecurityException) {
            if (publicationIntentRecorded) {
                handle = null
                return failed(candidate, method, FailureReason.PERMISSION_DENIED)
            }
            val cleanupFailed = handle?.let { !cleanup(it) } ?: false
            journal.failed(txnId, cleanupFailed = cleanupFailed)
            return failed(candidate, method, FailureReason.PERMISSION_DENIED)
        } catch (e: IOException) {
            if (publicationIntentRecorded) {
                handle = null
                return failed(candidate, method, FailureReason.IO_ERROR)
            }
            val cleanupFailed = handle?.let { !cleanup(it) } ?: false
            journal.failed(txnId, cleanupFailed = cleanupFailed)
            return failed(candidate, method, FailureReason.IO_ERROR)
        }
    }

    private data class Streamed(val sha256Hex: String, val total: Long)

    private suspend fun streamSourceToDestination(
        candidate: RecoveryCandidate,
        embedded: Boolean,
        sourceLocator: String,
        output: OutputStream,
    ): Streamed {
        val input = sourceOpener.open(sourceLocator)
            ?: throw IOException("source_unreadable")
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        var remaining = if (embedded) {
            requireNotNull(candidate.containerLength)
        } else {
            Long.MAX_VALUE
        }
        input.use { stream ->
            output.use { out ->
                if (embedded &&
                    !skipFully(stream, requireNotNull(candidate.containerOffset))
                ) {
                    throw IOException("embedded_skip_failed")
                }
                while (remaining > 0L) {
                    currentCoroutineContext().ensureActive()
                    val wanted = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = stream.read(buffer, 0, wanted)
                    if (read < 0) break
                    if (read == 0) continue
                    digest.update(buffer, 0, read)
                    out.write(buffer, 0, read)
                    total += read.toLong()
                    remaining -= read.toLong()
                }
                out.flush()
            }
        }
        if (embedded && remaining > 0L) {
            throw IOException("embedded_range_truncated")
        }
        return Streamed(digest.digest().toHex(), total)
    }

    private suspend fun hashRange(
        locator: String,
        offset: Long,
        length: Long,
    ): Streamed? {
        val input = try {
            sourceOpener.open(locator)
        } catch (e: Exception) {
            null
        } ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            if (!skipFully(stream, offset)) return null
            var remaining = length
            while (remaining > 0L) {
                currentCoroutineContext().ensureActive()
                val wanted = minOf(buffer.size.toLong(), remaining).toInt()
                val read = stream.read(buffer, 0, wanted)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
                total += read.toLong()
                remaining -= read.toLong()
            }
            if (remaining > 0L) return null
        }
        return Streamed(digest.digest().toHex(), total)
    }

    private suspend fun hashStream(input: InputStream?): Streamed? {
        if (input == null) return null
        val startedNs = System.nanoTime()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
                total += read.toLong()
            }
        }
        PerformanceMetrics.recordDurationMs(
            "restore_hash_ms", System.nanoTime() - startedNs,
        )
        return Streamed(digest.digest().toHex(), total)
    }

    private fun skipFully(stream: InputStream, count: Long): Boolean {
        var remaining = count
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = stream.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
                continue
            }
            val read = stream.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (read < 0) return false
            remaining -= read.toLong()
        }
        return true
    }

    /** Deletes the owned destination; true when deletion succeeded. */
    private fun cleanup(handle: DestinationHandle): Boolean {
        val deleted = try {
            handle.delete()
        } catch (e: Exception) {
            false
        }
        if (!deleted) onCleanupFailure()
        return deleted
    }

    private fun failJournaled(
        txnId: String,
        candidate: RecoveryCandidate,
        method: RestorationMethod,
        reason: FailureReason,
        hashState: HashVerificationState = HashVerificationState.UNVERIFIED,
        bytes: Long = 0L,
    ): RestoreItemResult {
        journal.failed(txnId)
        return failed(candidate, method, reason, hashState, bytes)
    }

    private fun failWithCleanup(
        txnId: String,
        handle: DestinationHandle,
        candidate: RecoveryCandidate,
        method: RestorationMethod,
        reason: FailureReason,
        hashState: HashVerificationState,
        bytes: Long,
    ): RestoreItemResult {
        val cleaned = cleanup(handle)
        journal.failed(txnId, cleanupFailed = !cleaned)
        return failed(candidate, method, reason, hashState, bytes)
    }

    private fun failed(
        candidate: RecoveryCandidate,
        method: RestorationMethod,
        reason: FailureReason,
        hashState: HashVerificationState = HashVerificationState.UNVERIFIED,
        bytes: Long = 0L,
    ): RestoreItemResult {
        onStage(candidate.candidateId, RestorationStage.FAILED)
        return RestoreItemResult(
            candidateId = candidate.candidateId,
            status = RestorationStatus.FAILED,
            failureReason = reason,
            hashVerificationState = hashState,
            restorationMethod = method,
            stage = RestorationStage.FAILED,
            bytesTransferred = bytes,
        )
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { byte -> "%02x".format(byte) }

    companion object {
        const val BUFFER_BYTES = 128 * 1024
    }
}

/** User cancelled a destination picker; this is not a generic storage failure. */
class DestinationPickerCancelledException : IOException("destination_picker_cancelled")

/** Where verified copies are written (Phase 8 + corrections §1/§4). */
data class DestinationSpec(
    /** Durable journal transaction that owns this selection/write. */
    val transactionId: String,
    /** Final collision-safe display name (applied at publication). */
    val displayName: String,
    /** Deterministic per-transaction staging name (journaled first). */
    val stagingName: String,
    val mimeType: String?,
    val relativePath: String,
    val category: FileCategory,
)

/** One created-but-not-yet-published destination owned by a restore. */
interface DestinationHandle {
    /** Locator the destination opener can re-read (staging locator). */
    val uri: String
    /** Actual provider-confirmed name after publication; null before. */
    val savedDisplayName: String? get() = null
    fun openOutput(): OutputStream
    /**
     * Publishes under the final name and confirms success with the
     * provider/filesystem. Returns the FINAL locator, or null when
     * publication did not succeed (caller must clean up + fail).
     */
    fun publish(): String?
    /** Deletes ONLY this owned output. Returns false when it could not. */
    fun delete(): Boolean
}

/**
 * Creates collision-safe destinations. Creation itself is the atomic
 * claim (provider insert / createNewFile) — implementations must never
 * rely on a prior existence check alone.
 */
interface RestoreDestinationWriter {
    /** Best-effort free bytes for the category's volume; null = unknown. */
    fun freeBytesFor(category: FileCategory): Long?

    /** Creates a pending/staged destination, or null when unavailable. */
    @Throws(IOException::class, SecurityException::class)
    suspend fun create(spec: DestinationSpec): DestinationHandle?
}

/**
 * Safe deterministic destination naming (§10): preserves a trustworthy
 * original base name, otherwise derives category + validated format +
 * stable identity; always sanitizes traversal/separators/control
 * characters/reserved names and forces the extension to follow the
 * VALIDATED format — never the source filename's claim.
 */
object RestoreFileNaming {

    private val ILLEGAL = Regex("[<>:\\\"/\\\\|?*\\p{Cntrl}]")
    private val RESERVED = setOf(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    )
    private const val MAX_NAME_CHARS = 100

    fun extensionFor(candidate: RecoveryCandidate): String =
        extensionForFormat(candidate.fileFormat)
            ?: extensionForImageFormat(candidate.format)
            ?: when (candidate.category) {
                FileCategory.PHOTO -> "jpg"
                FileCategory.VIDEO -> "mp4"
                FileCategory.AUDIO -> "mp3"
                FileCategory.DOCUMENT -> "pdf"
                FileCategory.ARCHIVE -> "zip"
                FileCategory.OTHER -> "bin"
            }

    fun extensionForFormat(format: FileFormat): String? = when (format) {
        FileFormat.JPEG -> "jpg"
        FileFormat.PNG -> "png"
        FileFormat.WEBP -> "webp"
        FileFormat.HEIF -> "heic"
        FileFormat.AVIF -> "avif"
        FileFormat.GIF -> "gif"
        FileFormat.MP4 -> "mp4"
        FileFormat.MOV -> "mov"
        FileFormat.MKV -> "mkv"
        FileFormat.AVI -> "avi"
        FileFormat.WEBM -> "webm"
        FileFormat.THREE_GP -> "3gp"
        FileFormat.MP3 -> "mp3"
        FileFormat.WAV -> "wav"
        FileFormat.AAC -> "aac"
        FileFormat.M4A -> "m4a"
        FileFormat.FLAC -> "flac"
        FileFormat.OGG -> "ogg"
        FileFormat.AMR -> "amr"
        FileFormat.AWB -> "awb"
        FileFormat.PDF -> "pdf"
        FileFormat.DOC -> "doc"
        FileFormat.DOCX -> "docx"
        FileFormat.XLS -> "xls"
        FileFormat.XLSX -> "xlsx"
        FileFormat.PPT -> "ppt"
        FileFormat.PPTX -> "pptx"
        FileFormat.TXT -> "txt"
        FileFormat.CSV -> "csv"
        FileFormat.RTF -> "rtf"
        FileFormat.ODT -> "odt"
        FileFormat.ODS -> "ods"
        FileFormat.ODP -> "odp"
        FileFormat.ZIP -> "zip"
        // RAR/7Z stay honestly unsupported: no extension claim, and the
        // handler registry refuses them before any copy can start.
        FileFormat.RAR, FileFormat.SEVEN_ZIP -> null
        FileFormat.UNKNOWN, FileFormat.OTHER -> null
    }

    private fun extensionForImageFormat(format: ImageFormat): String? = when (format) {
        ImageFormat.JPEG -> "jpg"
        ImageFormat.PNG -> "png"
        ImageFormat.WEBP -> "webp"
        ImageFormat.HEIF -> "heic"
        ImageFormat.AVIF -> "avif"
        ImageFormat.GIF -> "gif"
        ImageFormat.UNKNOWN -> null
    }

    /**
     * MediaStore RELATIVE_PATH actually accepted by the owning
     * collection (see RestoreDestinationPlan for the honest mapping).
     */
    fun relativePathFor(category: FileCategory): String =
        RestoreDestinationPlan.isMediaStoreRelativePath(category)

    fun displayNameFor(candidate: RecoveryCandidate, extension: String): String {
        val trustworthyBase = candidate.displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.let { raw ->
                val dot = raw.lastIndexOf('.')
                val stem = if (dot > 0) raw.substring(0, dot) else raw
                stem.replace(ILLEGAL, "_").trim().trimEnd('.', ' ')
            }
            ?.takeIf { it.isNotBlank() && it.uppercase() !in RESERVED }
        val base = trustworthyBase ?: fallbackBase(candidate)
        val maxBase = (MAX_NAME_CHARS - extension.length - 1).coerceAtLeast(8)
        return "${base.take(maxBase)}.$extension"
    }

    private fun fallbackBase(candidate: RecoveryCandidate): String {
        val identity = candidate.sha256?.take(10)
            ?: candidate.candidateId
                .filter { it.isLetterOrDigit() }
                .take(10)
                .ifEmpty { "item" }
        val formatName = when {
            candidate.fileFormat != FileFormat.UNKNOWN &&
                candidate.fileFormat != FileFormat.OTHER ->
                candidate.fileFormat.name.lowercase()
            candidate.format != ImageFormat.UNKNOWN ->
                candidate.format.name.lowercase()
            else -> "file"
        }
        return "recovered_${candidate.category.name.lowercase()}_" +
            "${formatName}_${identity.lowercase()}"
    }
}
