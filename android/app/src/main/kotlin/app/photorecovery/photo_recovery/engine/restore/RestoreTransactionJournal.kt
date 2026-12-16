package app.photorecovery.photo_recovery.engine.restore

import android.util.AtomicFile
import java.io.File

/**
 * Durable, bounded restoration transaction journal (Phase 8 corrections
 * §1). One record per restoration transaction is written BEFORE any
 * destination content is created, then advanced through PREPARED, an
 * optional destination-picker flow, WRITING, VERIFIED, PUBLISHING,
 * PUBLISHED and COMPLETED (or a failure/review state). Reconciliation
 * may delete only exact app-private/MediaStore pre-publication outputs whose
 * ownership is known. SAF documents use their final visible name from
 * creation, so interrupted SAF documents are conservatively retained.
 *
 * Ownership is established narrowly:
 *  - the journal record itself (candidate + transaction identity);
 *  - deterministic staging names for MediaStore/legacy staging paths; and
 *  - the exact provider URI only after it is returned and durably allocated.
 * A crash in the provider-create/URI-journal window has no safe child URI;
 * reconciliation moves CREATING_DESTINATION to REVIEW_REQUIRED without
 * filename search or deletion. The review API may release its retry gate only after an explicit
 * user acknowledgment that an output may remain; it never changes/deletes the
 * unknown output. No directory sweeps or broad pending-item cleanup.
 *
 * Storage is a bounded append/rewrite JSON-lines file in app-private
 * storage. Terminal records are evicted beyond a retention bound;
 * non-terminal records (including cleanup-failed records awaiting a
 * later retry) are always retained.
 */
enum class TxnState {
    PREPARED,
    AWAITING_DESTINATION,
    DESTINATION_SELECTED,
    CREATING_DESTINATION,
    /** Exact provider output is unknown; customer must review before retry. */
    REVIEW_REQUIRED,
    WRITING,
    VERIFIED,
    PUBLISHING,
    PUBLISHED,
    COMPLETED,
    FAILED,
    CANCELLED,
    CLEANED,
    ABANDONED,
    /** User explicitly reviewed the possible-output warning and authorized a new attempt. */
    RETRY_AUTHORIZED,
}

data class JournalRecord(
    val txnId: String,
    val sessionId: String,
    val candidateId: String,
    val method: String,
    val state: TxnState,
    /** Deterministic staging display/file name (from txnId), journaled
     * before creation so allocation is recoverable after a crash. */
    val stagingName: String,
    val finalDisplayName: String,
    val mimeType: String? = null,
    val destinationLocator: String? = null,
    /** Exact SAF parent tree chosen by the user; never used to infer child ownership. */
    val destinationParentUri: String? = null,
    /** Provider-confirmed final display name after publication. */
    val savedDisplayName: String? = null,
    val expectedLength: Long? = null,
    val verifiedLength: Long? = null,
    val verifiedSha256: String? = null,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    /** A previous cleanup attempt failed; non-terminal records remain for review/reconciliation. */
    val cleanupFailed: Boolean = false,
) {
    val isTerminal: Boolean get() = state in TERMINAL_STATES

    fun advanced(newState: TxnState, nowMs: Long): JournalRecord =
        copy(state = newState, updatedAtMs = nowMs)

    companion object {
        val TERMINAL_STATES = setOf(
            TxnState.COMPLETED,
            TxnState.FAILED,
            TxnState.CANCELLED,
            TxnState.CLEANED,
            TxnState.ABANDONED,
            TxnState.RETRY_AUTHORIZED,
        )
    }
}

interface RestoreJournalStorage {
    fun readLines(): List<String>

    /** Durably persists [lines]; true only when the write is on disk
     * (synced + atomically renamed where the filesystem supports it).
     * Callers that require durability MUST check this result (§25). */
    fun writeLines(lines: List<String>): Boolean
}

/** App-private crash-safe storage using Android AtomicFile backup/rollback. */
class FileRestoreJournalStorage(
    private val journalFile: File,
) : RestoreJournalStorage {

    private val atomicFile = AtomicFile(journalFile)
    private val pathLock = lockFor(journalFile)

    override fun readLines(): List<String> = synchronized(pathLock) {
        if (!journalFile.exists() && !File(journalFile.path + ".bak").exists()) {
            return@synchronized emptyList()
        }
        try {
            atomicFile.openRead().bufferedReader(Charsets.UTF_8).use { reader ->
                val persisted = reader.readLines()
                // A version sentinel distinguishes a valid empty journal
                // from an empty/truncated file. Legacy pre-sentinel files
                // remain readable only when every record decodes strictly.
                val lines = if (persisted.firstOrNull() == JOURNAL_HEADER) {
                    persisted.drop(1)
                } else {
                    persisted
                }
                if (persisted.isEmpty() || lines.any { it.isBlank() || decodeRecord(it) == null }) {
                    throw IllegalStateException("corrupt restore journal")
                }
                val decoded = lines.map { decodeRecord(it)!! }
                if (decoded.map { it.txnId }.toSet().size != decoded.size) {
                    throw IllegalStateException("duplicate transaction in restore journal")
                }
                lines
            }
        } catch (e: Exception) {
            throw IllegalStateException("unable to read valid restore journal", e)
        }
    }

    override fun writeLines(lines: List<String>): Boolean = synchronized(pathLock) {
        var stream: java.io.FileOutputStream? = null
        try {
            val parent = journalFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) return@synchronized false
            stream = atomicFile.startWrite()
            val payload = (listOf(JOURNAL_HEADER) + lines)
                .joinToString(separator = "\n", postfix = "\n")
            stream.write(payload.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
            atomicFile.finishWrite(stream)
            stream = null
            // finishWrite has no success value; never trust a required state
            // transition until the committed generation can be read back and
            // matches the exact intended rows. This is a local readback check,
            // not a guarantee against every subsequent power-loss mode.
            readLines() == lines
        } catch (e: Exception) {
            stream?.let { try { atomicFile.failWrite(it) } catch (_: Exception) { } }
            false
        }
    }

    companion object {
        private const val JOURNAL_HEADER = "# restore-journal-v1"
        private val pathLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private fun lockFor(file: File): Any {
            val key = try { file.canonicalPath } catch (_: Exception) { file.absolutePath }
            return pathLocks.computeIfAbsent(key) { Any() }
        }
    }
}

class InMemoryRestoreJournalStorage : RestoreJournalStorage {
    private val lines = mutableListOf<String>()

    @Synchronized
    override fun readLines(): List<String> = lines.toList()

    @Synchronized
    override fun writeLines(newLines: List<String>): Boolean {
        lines.clear()
        lines.addAll(newLines)
        return true
    }
}

class RestoreTransactionJournal(
    private val storage: RestoreJournalStorage,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxRecords: Int = MAX_RECORDS,
    private val retainedTerminal: Int = RETAINED_TERMINAL,
) {
    // Shared by all journal instances in this process. Each mutation
    // refreshes from durable storage while holding this lock, preventing
    // stale per-instance snapshots from overwriting another writer.
    private val lock: Any = GLOBAL_LOCK
    private val records = linkedMapOf<String, JournalRecord>()

    init {
        synchronized(lock) {
            for (line in storage.readLines()) {
                val record = decodeRecord(line)
                    ?: throw IllegalStateException("corrupt restore journal record")
                if (records.put(record.txnId, record) != null) {
                    throw IllegalStateException("duplicate restore journal transaction")
                }
            }
        }
    }

    fun records(): List<JournalRecord> = synchronized(lock) {
        check(refreshFromStorageLocked()) { "restore journal is unreadable" }
        records.values.toList()
    }

    fun record(txnId: String): JournalRecord? = synchronized(lock) {
        check(refreshFromStorageLocked()) { "restore journal is unreadable" }
        records[txnId]
    }

    /**
     * Written BEFORE destination creation (§1/§25). Returns true only
     * when the record is durably persisted. Returns false (and keeps no
     * record) when durable capacity is unavailable — non-terminal
     * records are never evicted to make room, and new transactions are
     * refused instead (§25). Callers MUST refuse destination creation
     * on false.
     */
    fun prepared(record: JournalRecord): Boolean {
        synchronized(lock) {
            if (!refreshFromStorageLocked()) return false
            if (record.txnId in records) return false
            // Stable candidate identities span scan sessions. Serialize them
            // against every unresolved transaction, not only the current
            // session, so parallel/new scans cannot bypass the retry gate.
            if (records.values.any {
                    it.candidateId == record.candidateId && !it.isTerminal
                }
            ) return false
            val nonTerminal = records.values.count { !it.isTerminal }
            if (nonTerminal >= maxRecords) return false
            val now = clock()
            val next = LinkedHashMap(records)
            next[record.txnId] = record.copy(
                state = TxnState.PREPARED,
                createdAtMs = if (record.createdAtMs > 0L) record.createdAtMs else now,
                updatedAtMs = now,
            )
            return persistCandidateLocked(next)
        }
    }

    /** Durable marker before opening a user-mediated destination picker. */
    fun awaitingDestination(txnId: String): Boolean =
        transition(txnId) { it.copy(state = TxnState.AWAITING_DESTINATION) }

    /** Stores the selected user-authorized tree before any child is created. */
    fun destinationTreeSelected(txnId: String, parentUri: String): Boolean =
        transition(txnId) {
            it.copy(
                state = TxnState.DESTINATION_SELECTED,
                destinationParentUri = parentUri,
            )
        }

    /** Durable parent/intent before the provider can create a child document.
     * The child URI is unknown until createDocument returns; interruption in
     * this window is retained for manual review and never cleaned by name. */
    fun destinationCreationStarted(txnId: String, parentUri: String): Boolean =
        transition(txnId) {
            it.copy(
                state = TxnState.CREATING_DESTINATION,
                destinationParentUri = parentUri,
            )
        }

    /** Destination allocated (staging locator known). */
    fun allocated(
        txnId: String,
        destinationLocator: String,
        providerDisplayName: String? = null,
    ): Boolean = transition(txnId) {
        it.copy(
            state = TxnState.WRITING,
            destinationLocator = destinationLocator,
            savedDisplayName = providerDisplayName ?: it.savedDisplayName,
        )
    }

    /** Bytes verified on the destination re-read, before publication. */
    fun verified(txnId: String, sha256: String, length: Long): Boolean =
        transition(txnId) {
            it.copy(
                state = TxnState.VERIFIED,
                verifiedSha256 = sha256,
                verifiedLength = length,
            )
        }

    /** Durable intent immediately before the provider publication call. */
    fun publishing(
        txnId: String,
        destinationLocator: String,
        providerDisplayName: String? = null,
    ): Boolean = transition(txnId) {
        it.copy(
            state = TxnState.PUBLISHING,
            destinationLocator = destinationLocator,
            savedDisplayName = providerDisplayName ?: it.savedDisplayName,
        )
    }

    /** Publication confirmed by the provider/filesystem. */
    fun published(
        txnId: String,
        finalLocator: String,
        finalDisplayName: String? = null,
    ): Boolean = transition(txnId) {
        it.copy(
            state = TxnState.PUBLISHED,
            destinationLocator = finalLocator,
            savedDisplayName = finalDisplayName ?: it.savedDisplayName,
        )
    }

    fun completed(txnId: String): Boolean =
        transition(txnId) { it.copy(state = TxnState.COMPLETED) }

    fun failed(txnId: String, cleanupFailed: Boolean = false): Boolean =
        transition(txnId) {
            val unknownCreate = it.state in setOf(
                TxnState.CREATING_DESTINATION,
                TxnState.REVIEW_REQUIRED,
            )
            it.copy(
                // createDocument may have succeeded before throwing or losing
                // its response. Keep a distinct nonterminal state for review;
                // do not convert the uncertainty into ordinary FAILED.
                state = when {
                    unknownCreate -> TxnState.REVIEW_REQUIRED
                    cleanupFailed -> TxnState.WRITING
                    else -> TxnState.FAILED
                },
                cleanupFailed = cleanupFailed,
            )
        }

    fun cancelled(txnId: String, cleanupFailed: Boolean = false): Boolean =
        transition(txnId) {
            val unknownCreate = it.state in setOf(
                TxnState.CREATING_DESTINATION,
                TxnState.REVIEW_REQUIRED,
            )
            it.copy(
                // Cancellation cannot prove whether a provider-side create
                // completed; preserve the review gate in that state too.
                state = when {
                    unknownCreate -> TxnState.REVIEW_REQUIRED
                    cleanupFailed -> TxnState.WRITING
                    else -> TxnState.CANCELLED
                },
                cleanupFailed = cleanupFailed,
            )
        }

    /**
     * Explicit customer acknowledgment for a possible provider output whose
     * exact URI is unavailable or whose cleanup cannot be proven. This does
     * not inspect, delete, rename, or claim ownership of any file. It only
     * releases the candidate's retry gate after the UI has explained that a
     * second attempt can leave a duplicate.
     */
    fun authorizeRetryAfterReview(txnId: String): Boolean = synchronized(lock) {
        if (!refreshFromStorageLocked()) return@synchronized false
        val current = records[txnId] ?: return@synchronized false
        val safelyReviewable = current.state == TxnState.REVIEW_REQUIRED ||
            (current.cleanupFailed && current.state in setOf(
                TxnState.CREATING_DESTINATION,
                TxnState.WRITING,
                TxnState.VERIFIED,
                TxnState.PUBLISHING,
                TxnState.PUBLISHED,
            ))
        if (current.isTerminal || !safelyReviewable) return@synchronized false
        val next = LinkedHashMap(records)
        next[txnId] = current.copy(
            state = TxnState.RETRY_AUTHORIZED,
            cleanupFailed = false,
            updatedAtMs = clock(),
        )
        persistCandidateLocked(next)
    }

    /** Reconciler persistence hook. Failed persistence keeps the last in-memory and durable state. */
    fun replaceAll(updated: List<JournalRecord>): Boolean = synchronized(lock) {
        if (!refreshFromStorageLocked()) return@synchronized false
        val next = LinkedHashMap(records)
        val seen = hashSetOf<String>()
        for (record in updated) {
            if (!seen.add(record.txnId)) return@synchronized false
            next[record.txnId] = record
        }
        persistCandidateLocked(next)
    }

    private fun transition(
        txnId: String,
        mutate: (JournalRecord) -> JournalRecord,
    ): Boolean = synchronized(lock) {
        if (!refreshFromStorageLocked()) return@synchronized false
        val current = records[txnId] ?: return@synchronized false
        val next = LinkedHashMap(records)
        next[txnId] = mutate(current).copy(updatedAtMs = clock())
        persistCandidateLocked(next)
    }

    /** Refreshes transaction state under the shared mutation lock. */
    private fun refreshFromStorageLocked(): Boolean = try {
        val fresh = linkedMapOf<String, JournalRecord>()
        for (line in storage.readLines()) {
            val decoded = decodeRecord(line)
                ?: throw IllegalStateException("corrupt restore journal record")
            if (fresh.put(decoded.txnId, decoded) != null) {
                throw IllegalStateException("duplicate restore journal transaction")
            }
        }
        records.clear()
        records.putAll(fresh)
        true
    } catch (e: Exception) {
        false
    }

    /** Write a copy first; publish it in memory only after durable success. */
    private fun persistCandidateLocked(candidate: LinkedHashMap<String, JournalRecord>): Boolean {
        compact(candidate)
        if (candidate.values.count { !it.isTerminal } > maxRecords) return false
        val lines = candidate.values.map { encodeRecord(it) }
        if (!storage.writeLines(lines)) return false
        records.clear()
        records.putAll(candidate)
        return true
    }

    /**
     * Retention bound: non-terminal records always kept; terminal
     * records kept newest-first up to [retainedTerminal]; total capped
     * at [maxRecords] (terminal eviction first).
     */
    private fun compact(candidate: LinkedHashMap<String, JournalRecord>) {
        val terminal = candidate.values.filter { it.isTerminal }
            .sortedByDescending { it.updatedAtMs }
        val keepTerminal = terminal.take(retainedTerminal).map { it.txnId }.toSet()
        val nonTerminalCount = candidate.values.count { !it.isTerminal }
        val terminalCapacity = (maxRecords - nonTerminalCount).coerceAtLeast(0)
        val allowedTerminal = keepTerminal.take(terminalCapacity).toSet()
        candidate.entries.removeAll { (_, record) ->
            record.isTerminal && record.txnId !in allowedTerminal
        }
    }

    companion object {
        private val GLOBAL_LOCK = Any()
        const val MAX_RECORDS = 1000
        const val RETAINED_TERMINAL = 200

        fun inMemory(): RestoreTransactionJournal =
            RestoreTransactionJournal(InMemoryRestoreJournalStorage())

        fun fileBacked(file: File): RestoreTransactionJournal =
            RestoreTransactionJournal(FileRestoreJournalStorage(file))
    }
}

/**
 * Narrow owned-destination operations for reconciliation. Implementations
 * must only ever act on the exact locator given (journal-owned staging
 * or allocated destinations) — never on directory listings.
 */
interface OwnedDestinationInspector {
    /**
     * Finds a MediaStore staging item by its deterministic staging name
     * (owner-package + pending + exact display name), or the legacy
     * staging file for that name. Null when it does not exist.
     */
    fun findStaging(stagingName: String): String?

    fun exists(locator: String): Boolean

    /** (length, sha256Hex) of the locator's bytes; null when unreadable. */
    fun hashAndSize(locator: String): Pair<Long, String>?

    /** Publishes a verified staging destination under its final name. */
    fun publish(locator: String, finalDisplayName: String): String?

    /** SAF publication is confined to the exact user-selected parent tree. */
    fun publish(locator: String, finalDisplayName: String, parentUri: String?): String? =
        publish(locator, finalDisplayName)

    fun publish(
        locator: String,
        finalDisplayName: String,
        parentUri: String?,
        savedDisplayName: String?,
    ): String? = publish(locator, finalDisplayName, parentUri)

    /** Deletes exactly this owned locator. */
    fun delete(locator: String): Boolean

    /** Provider-reported display name, or null when unavailable. */
    fun displayName(locator: String): String? = null
}

data class ReconcileReport(
    val completedAfterInterruption: Int = 0,
    val cleanedIncomplete: Int = 0,
    val abandoned: Int = 0,
    val retainedForRetry: Int = 0,
    val journalPersistenceFailed: Boolean = false,
)

/**
 * Startup reconciliation of interrupted transactions (§1).
 *
 * Decision table per non-terminal record:
 *  - PREPARED: destination may exist only via the deterministic staging
 *    name. Found ⇒ incomplete (never verified) ⇒ delete owned staging.
 *    Not found ⇒ ABANDONED (nothing was created, or already gone).
 *  - WRITING: allocated destination (or staging) exists ⇒ delete owned
 *    incomplete output. Missing ⇒ ABANDONED.
 *  - CREATING_DESTINATION: provider creation may have succeeded before its
 *    URI was journaled ⇒ REVIEW_REQUIRED; no name lookup or cleanup.
 *  - REVIEW_REQUIRED: preserve without probing until explicit customer review.
 *  - VERIFIED: destination re-hashed; match with journaled hash/length
 *    ⇒ publish + COMPLETED. Mismatch/unreadable ⇒ delete only the exact,
 *    still-owned pre-publication destination.
 *  - PUBLISHED: complete only on hash confirmation. Missing, changed or
 *    unreadable output stays non-terminal for review; never delete a
 *    provider-visible published file.
 *  - Deletion/publication failure (revoked permission, unmounted
 *    volume) ⇒ record retained non-terminal with cleanupFailed set for
 *    a later reconciliation pass — never crash, never guess.
 * Originals and unrelated files are unreachable here: every locator
 * acted on comes from a journal record created before writing began.
 */
object TransactionReconciler {

    fun reconcile(
        journal: RestoreTransactionJournal,
        inspector: OwnedDestinationInspector,
        nowMs: Long = System.currentTimeMillis(),
    ): ReconcileReport {
        var completed = 0
        var cleaned = 0
        var abandoned = 0
        var retained = 0
        val updated = mutableListOf<JournalRecord>()

        for (record in journal.records()) {
            if (record.isTerminal) {
                updated += record
                continue
            }
            var next: JournalRecord = record
            try {
                // Only states with a deterministic app-owned staging output
                // may probe it. A provider create window has no safe locator;
                // never search for a document by name.
                val destination = when (record.state) {
                    TxnState.PREPARED, TxnState.WRITING, TxnState.VERIFIED ->
                        record.destinationLocator ?: inspector.findStaging(record.stagingName)
                    else -> record.destinationLocator
                }
                next = when (record.state) {
                    TxnState.DESTINATION_SELECTED ->
                        record.advanced(TxnState.CANCELLED, nowMs)
                    TxnState.AWAITING_DESTINATION -> {
                        // No provider child can exist before a tree is selected
                        // and CREATING_DESTINATION is durably recorded. A lost
                        // picker transaction can therefore be cancelled safely;
                        // the next explicit restore may ask again.
                        record.advanced(TxnState.CANCELLED, nowMs)
                    }
                    TxnState.CREATING_DESTINATION -> {
                        // createDocument may have succeeded before process death,
                        // but the returned URI was never durably recorded. Never
                        // guess by name or delete anything; transition to the
                        // explicit customer-review state.
                        retained++
                        record.copy(state = TxnState.REVIEW_REQUIRED, updatedAtMs = nowMs)
                    }
                    TxnState.REVIEW_REQUIRED -> {
                        // No exact child URI exists in the journal. Leave this
                        // record untouched until the customer explicitly accepts
                        // the duplicate risk and authorizes a later retry.
                        retained++
                        record
                    }
                    TxnState.PREPARED, TxnState.WRITING -> when {
                        destination == null -> {
                            abandoned++
                            record.advanced(TxnState.ABANDONED, nowMs)
                        }
                        destination?.let(::isSafDestination) == true -> {
                            // SAF documents are visible under their final name
                            // from creation; process-death cleanup could erase
                            // user changes to that exact document. Keep it for review.
                            retained++
                            record.copy(cleanupFailed = true, updatedAtMs = nowMs)
                        }
                        inspector.delete(destination) -> {
                            cleaned++
                            record.advanced(TxnState.CLEANED, nowMs)
                        }
                        else -> {
                            retained++
                            record.copy(
                                cleanupFailed = true,
                                updatedAtMs = nowMs,
                            )
                        }
                    }
                    TxnState.VERIFIED -> when {
                        destination == null -> {
                            abandoned++
                            record.advanced(TxnState.ABANDONED, nowMs)
                        }
                        matchesJournaledHash(record, inspector, destination) -> {
                            val published = inspector.publish(
                                destination,
                                record.finalDisplayName,
                                record.destinationParentUri,
                                record.savedDisplayName,
                            )
                            if (published != null) {
                                completed++
                                record.copy(
                                    state = TxnState.COMPLETED,
                                    destinationLocator = published,
                                    savedDisplayName = inspector.displayName(published)
                                        ?: record.finalDisplayName,
                                    updatedAtMs = nowMs,
                                )
                            } else {
                                retained++
                                record.copy(
                                    cleanupFailed = true,
                                    updatedAtMs = nowMs,
                                )
                            }
                        }
                        destination?.let(::isSafDestination) == true -> {
                            // Final-name SAF documents have been publicly visible
                            // since creation. Preserve a changed/unreadable one.
                            retained++
                            record.copy(cleanupFailed = true, updatedAtMs = nowMs)
                        }
                        else -> if (inspector.delete(destination)) {
                            cleaned++
                            record.advanced(TxnState.CLEANED, nowMs)
                        } else {
                            retained++
                            record.copy(
                                cleanupFailed = true,
                                updatedAtMs = nowMs,
                            )
                        }
                    }
                    TxnState.PUBLISHING -> when {
                        destination == null -> {
                            retained++
                            record.copy(cleanupFailed = true, updatedAtMs = nowMs)
                        }
                        !hasJournaledHash(record) ||
                            !matchesJournaledHash(record, inspector, destination) -> {
                            // Publication may already have made this exact URI
                            // user-visible. Preserve it for review; never delete
                            // after a publication call may have taken effect.
                            retained++
                            record.copy(cleanupFailed = true, updatedAtMs = nowMs)
                        }
                        else -> {
                            val published = inspector.publish(
                                destination,
                                record.finalDisplayName,
                                record.destinationParentUri,
                                record.savedDisplayName,
                            )
                            if (published != null &&
                                matchesJournaledHash(record, inspector, published)
                            ) {
                                completed++
                                record.copy(
                                    state = TxnState.COMPLETED,
                                    destinationLocator = published,
                                    savedDisplayName = inspector.displayName(published)
                                        ?: record.savedDisplayName
                                        ?: record.finalDisplayName,
                                    updatedAtMs = nowMs,
                                )
                            } else {
                                retained++
                                record.copy(
                                    destinationLocator = published ?: destination,
                                    cleanupFailed = true,
                                    updatedAtMs = nowMs,
                                )
                            }
                        }
                    }
                    TxnState.PUBLISHED -> when {
                        destination == null -> {
                            abandoned++
                            record.advanced(TxnState.ABANDONED, nowMs)
                        }
                        hasJournaledHash(record) &&
                            matchesJournaledHash(record, inspector, destination) -> {
                            completed++
                            record.copy(
                                state = TxnState.COMPLETED,
                                updatedAtMs = nowMs,
                            )
                        }
                        else -> {
                            // A provider-confirmed published URI is never
                            // deleted during recovery, even if it was modified,
                            // moved or is temporarily unreadable afterwards.
                            retained++
                            record.copy(cleanupFailed = true, updatedAtMs = nowMs)
                        }
                    }
                    else -> record // terminal states handled above
                }
            } catch (e: Exception) {
                // Revoked/unavailable storage: retain for later retry.
                retained++
                next = record.copy(cleanupFailed = true, updatedAtMs = nowMs)
            }
            updated += next
        }
        val persisted = journal.replaceAll(updated)
        return ReconcileReport(
            completedAfterInterruption = completed,
            cleanedIncomplete = cleaned,
            abandoned = abandoned,
            retainedForRetry = retained + if (persisted) 0 else 1,
            journalPersistenceFailed = !persisted,
        )
    }

    private fun hasJournaledHash(record: JournalRecord): Boolean =
        record.verifiedSha256 != null && record.verifiedLength != null

    private fun isSafDestination(locator: String): Boolean = try {
        val uri = java.net.URI(locator)
        uri.scheme == "content" &&
            uri.rawAuthority == RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
    } catch (_: Exception) {
        false
    }

    private fun matchesJournaledHash(
        record: JournalRecord,
        inspector: OwnedDestinationInspector,
        destination: String,
    ): Boolean {
        if (!hasJournaledHash(record)) return false
        val actual = inspector.hashAndSize(destination) ?: return false
        return actual.first == record.verifiedLength &&
            actual.second.equals(record.verifiedSha256, ignoreCase = true)
    }
}

/** Validated access facts for opening/sharing a restored file (§6). */
data class RestoredAccess(val mimeType: String?)

/**
 * Pure resolution of open/share authorization: the locator must exactly
 * match a successful restoration outcome (coordinator ledger) or a
 * COMPLETED journal record. Arbitrary, stale, failed or merely
 * similar locators resolve to null and must be rejected by callers.
 */
object RestoredAccessResolver {

    fun resolve(
        locator: String,
        ledgerMimeByDestination: Map<String, String?>,
        journalRecords: List<JournalRecord>,
    ): RestoredAccess? {
        if (locator.length > 4096 || !isRestoredProviderUri(locator)) return null
        ledgerMimeByDestination[locator]?.let { return RestoredAccess(it) }
        val completed = journalRecords.lastOrNull { record ->
            record.state == TxnState.COMPLETED &&
                record.destinationLocator == locator
        } ?: return null
        return RestoredAccess(completed.mimeType)
    }

    private fun isRestoredProviderUri(locator: String): Boolean = try {
        val uri = java.net.URI(locator)
        uri.scheme == "content" && uri.rawAuthority in setOf(
            "media",
            RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY,
        ) && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
    } catch (_: Exception) {
        false
    }
}

// ---------------------------------------------------------------------
// Minimal flat JSON-lines codec (own-format only; no org.json dependency
// so the journal logic stays JVM-testable without Android stubs).
// ---------------------------------------------------------------------

internal fun encodeRecord(record: JournalRecord): String {
    fun s(value: String?): String =
        if (value == null) "null" else "\"" + escapeJson(value) + "\""
    fun n(value: Long?): String = value?.toString() ?: "null"
    return buildString {
        append('{')
        append("\"txnId\":"); append(s(record.txnId))
        append(",\"sessionId\":"); append(s(record.sessionId))
        append(",\"candidateId\":"); append(s(record.candidateId))
        append(",\"method\":"); append(s(record.method))
        append(",\"state\":"); append(s(record.state.name))
        append(",\"stagingName\":"); append(s(record.stagingName))
        append(",\"finalDisplayName\":"); append(s(record.finalDisplayName))
        append(",\"mimeType\":"); append(s(record.mimeType))
        append(",\"destinationLocator\":"); append(s(record.destinationLocator))
        append(",\"destinationParentUri\":"); append(s(record.destinationParentUri))
        append(",\"savedDisplayName\":"); append(s(record.savedDisplayName))
        append(",\"expectedLength\":"); append(n(record.expectedLength))
        append(",\"verifiedLength\":"); append(n(record.verifiedLength))
        append(",\"verifiedSha256\":"); append(s(record.verifiedSha256))
        append(",\"createdAtMs\":"); append(record.createdAtMs)
        append(",\"updatedAtMs\":"); append(record.updatedAtMs)
        append(",\"cleanupFailed\":"); append(record.cleanupFailed)
        append('}')
    }
}

internal fun decodeRecord(line: String): JournalRecord? {
    val trimmed = line.trim()
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
    val txnId = stringField(line, "txnId")?.takeIf { it.isNotBlank() } ?: return null
    val sessionId = stringField(line, "sessionId")?.takeIf { it.isNotBlank() } ?: return null
    val candidateId = stringField(line, "candidateId")?.takeIf { it.isNotBlank() } ?: return null
    val method = stringField(line, "method")?.takeIf { it.isNotBlank() } ?: return null
    val stagingName = stringField(line, "stagingName")?.takeIf { it.isNotBlank() } ?: return null
    val finalDisplayName = stringField(line, "finalDisplayName")?.takeIf { it.isNotBlank() } ?: return null
    val state = stringField(line, "state")?.let {
        runCatching { TxnState.valueOf(it) }.getOrNull()
    } ?: return null
    return JournalRecord(
        txnId = txnId,
        sessionId = sessionId,
        candidateId = candidateId,
        method = method,
        state = state,
        stagingName = stagingName,
        finalDisplayName = finalDisplayName,
        mimeType = stringField(line, "mimeType"),
        destinationLocator = stringField(line, "destinationLocator"),
        destinationParentUri = stringField(line, "destinationParentUri"),
        savedDisplayName = stringField(line, "savedDisplayName"),
        expectedLength = longField(line, "expectedLength"),
        verifiedLength = longField(line, "verifiedLength"),
        verifiedSha256 = stringField(line, "verifiedSha256"),
        createdAtMs = longField(line, "createdAtMs") ?: 0L,
        updatedAtMs = longField(line, "updatedAtMs") ?: 0L,
        cleanupFailed = booleanField(line, "cleanupFailed") ?: false,
    )
}

private fun escapeJson(value: String): String = buildString {
    for (ch in value) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
}

private fun stringField(line: String, key: String): String? {
    val marker = "\"$key\":"
    val start = line.indexOf(marker)
    if (start < 0) return null
    var i = start + marker.length
    if (i >= line.length) return null
    if (line.startsWith("null", i)) return null
    if (line[i] != '"') return null
    i++
    val out = StringBuilder()
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '\\' && i + 1 < line.length -> {
                when (val esc = line[i + 1]) {
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        val hex = line.substring(i + 2, minOf(i + 6, line.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null) out.append(code.toChar())
                        i += 2
                    }
                    else -> out.append(esc)
                }
                i += 2
            }
            ch == '"' -> return out.toString()
            else -> {
                out.append(ch)
                i++
            }
        }
    }
    return null
}

private fun longField(line: String, key: String): Long? {
    val marker = "\"$key\":"
    val start = line.indexOf(marker)
    if (start < 0) return null
    val rest = line.substring(start + marker.length)
    if (rest.startsWith("null")) return null
    val token = rest.takeWhile { it == '-' || it.isDigit() }
    return token.toLongOrNull()
}

private fun booleanField(line: String, key: String): Boolean? {
    val marker = "\"$key\":"
    val start = line.indexOf(marker)
    if (start < 0) return null
    val rest = line.substring(start + marker.length)
    return when {
        rest.startsWith("true") -> true
        rest.startsWith("false") -> false
        else -> null
    }
}
