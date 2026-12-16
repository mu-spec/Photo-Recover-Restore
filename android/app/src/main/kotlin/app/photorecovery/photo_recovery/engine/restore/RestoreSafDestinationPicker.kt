package app.photorecovery.photo_recovery.engine.restore

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * User-authorized, local SAF tree selection for legacy API 24–28 restores.
 * The picker is requested only from a restoration transaction. We accept only
 * Android's system external-storage DocumentsProvider, because other providers
 * may be cloud-backed or may not provide the collision behavior this writer
 * requires. Tree grants are persisted read/write and are never logged.
 *
 * A picker result after process/Activity recreation is reconciled against the
 * journal. If its original coroutine no longer exists, the selected folder
 * grant is retained by Android, the transaction is marked cancelled (no file
 * was created), and the next user restore can reuse the explicit selection.
 */
class RestoreSafDestinationPicker(
    context: Context,
    private val journal: RestoreTransactionJournal,
    private val activityProvider: () -> Activity?,
) {
    private val appContext = context.applicationContext
    private val pending = ConcurrentHashMap<String, CancellableContinuation<Uri>>()

    @Volatile
    private var launcher: ActivityResultLauncher<Intent>? = null

    @Volatile
    private var selectedTree: Uri? = null

    fun attachLauncher(value: ActivityResultLauncher<Intent>) {
        launcher = value
    }

    suspend fun acquireTree(txnId: String): Uri {
        selectedTree?.let { if (hasPersistedWriteGrant(it)) return it }
        val previousUserSelection = try {
            journal.records()
                .asSequence()
                .filter { it.destinationParentUri != null }
                .sortedByDescending { it.updatedAtMs }
                .mapNotNull { record ->
                    runCatching { Uri.parse(requireNotNull(record.destinationParentUri)) }.getOrNull()
                }
                .firstOrNull { uri ->
                    runCatching { validateLocalTree(uri) }.isSuccess &&
                        hasPersistedWriteGrant(uri)
                }
        } catch (_: Exception) {
            null
        }
        if (previousUserSelection != null) {
            if (!journal.destinationTreeSelected(txnId, previousUserSelection.toString())) {
                throw IOException("journal_destination_selection_not_durable")
            }
            selectedTree = previousUserSelection
            return previousUserSelection
        }
        // A picker transaction from a prior dead engine cannot own a file;
        // close its empty intent before creating a new pending picker record.
        try {
            journal.records()
                .filter { it.state == TxnState.AWAITING_DESTINATION && it.txnId != txnId }
                .forEach { journal.cancelled(it.txnId) }
        } catch (error: Exception) {
            throw IOException("restore_journal_unreadable", error)
        }
        val selected = suspendCancellableCoroutine { continuation ->
            if (!journal.awaitingDestination(txnId)) {
                continuation.resumeWithException(IOException("journal_destination_intent_failed"))
                return@suspendCancellableCoroutine
            }
            pending[txnId] = continuation
            continuation.invokeOnCancellation {
                pending.remove(txnId, continuation)
                journal.cancelled(txnId)
            }
            val currentLauncher = launcher
            val activity = activityProvider()
            if (currentLauncher == null || activity == null) {
                pending.remove(txnId, continuation)
                journal.cancelled(txnId)
                continuation.resumeWithException(IOException("destination_picker_unavailable"))
                return@suspendCancellableCoroutine
            }
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
                )
            }
            try {
                // Activity Result launchers must be invoked on the main thread.
                CoroutineScope(continuation.context).launch(Dispatchers.Main.immediate) {
                        try {
                            currentLauncher.launch(intent)
                        } catch (error: Exception) {
                            pending.remove(txnId, continuation)
                            journal.cancelled(txnId)
                            if (continuation.isActive) {
                                continuation.resumeWithException(
                                    IOException("destination_picker_launch_failed", error),
                                )
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                pending.remove(txnId, continuation)
                journal.cancelled(txnId)
                if (continuation.isActive) {
                    continuation.resumeWithException(IOException("destination_picker_launch_failed", error))
                }
            }
        }
        return validateAndPersistTree(selected)
    }

    /** Called for the lifecycle-restored Activity Result callback. */
    fun onTreePicked(resultUri: Uri?, resultFlags: Int) {
        val txn = try {
            journal.records().singleOrNull { it.state == TxnState.AWAITING_DESTINATION }
        } catch (_: Exception) {
            null
        }
        val continuation = txn?.let { pending.remove(it.txnId) }
        if (resultUri == null) {
            txn?.let { journal.cancelled(it.txnId) }
            continuation?.let {
                if (it.isActive) it.resumeWithException(DestinationPickerCancelledException())
            }
            return
        }
        // If no transaction is awaiting this result, do not retain a new
        // grant or associate it with a file. This is stale/unrelated activity data.
        if (txn == null) return
        try {
            val required = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            if ((resultFlags and required) != required) {
                throw SecurityException("provider_did_not_grant_persistable_read_write")
            }
            val tree = validateLocalTree(resultUri)
            // Persist ownership before retaining the OS grant. If the app dies
            // between these operations, the journal contains only a URI that
            // will fail the persisted-grant check and must be re-authorized.
            if (!journal.destinationTreeSelected(txn.txnId, tree.toString())) {
                throw IOException("journal_destination_selection_not_durable")
            }
            appContext.contentResolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            if (!hasPersistedWriteGrant(tree)) {
                throw SecurityException("persistable_write_grant_not_confirmed")
            }
            selectedTree = tree
            continuation?.let {
                if (it.isActive) it.resume(tree)
            } ?: journal.cancelled(txn.txnId)
        } catch (error: Exception) {
            journal.cancelled(txn.txnId)
            continuation?.let {
                if (it.isActive) it.resumeWithException(IOException("unsupported_destination_provider", error))
            }
        }
    }

    fun selectedTreeForReconciliation(): Uri? = selectedTree

    private suspend fun validateAndPersistTree(uri: Uri): Uri = withContext(Dispatchers.IO) {
        validateLocalTree(uri).also {
            if (!hasPersistedWriteGrant(it)) {
                throw SecurityException("persisted_restore_tree_grant_missing")
            }
        }
    }

    private fun validateLocalTree(uri: Uri): Uri {
        if (uri.scheme != "content" || uri.authority != EXTERNAL_STORAGE_AUTHORITY ||
            !DocumentsContract.isTreeUri(uri)
        ) {
            throw SecurityException("restore_destination_must_be_local_external_storage")
        }
        val provider = appContext.packageManager.resolveContentProvider(uri.authority!!, 0)
            ?: throw SecurityException("local_documents_provider_missing")
        val flags = provider.applicationInfo?.flags ?: 0
        if ((flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) {
            throw SecurityException("untrusted_documents_provider")
        }
        DocumentsContract.getTreeDocumentId(uri) // validates the tree document id
        return uri
    }

    private fun hasPersistedWriteGrant(uri: Uri): Boolean = try {
        appContext.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
    } catch (_: SecurityException) {
        false
    }

    companion object {
        const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}
