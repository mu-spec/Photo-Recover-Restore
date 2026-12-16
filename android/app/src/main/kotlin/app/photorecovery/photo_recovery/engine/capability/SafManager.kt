package app.photorecovery.photo_recovery.engine.capability

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** A user-granted Storage Access Framework tree. URI is an authorised reference — never log it. */
data class SafGrant(
    val treeUri: String,
    /** Resolved volume id when derivable from the tree document id, else null. */
    val volumeId: String? = null,
)

data class SafRequestOutcome(
    val granted: Boolean,
    val grant: SafGrant? = null,
    /** Machine-readable reason when not granted (e.g. user_cancelled). */
    val reasonCode: String? = null,
)

/**
 * Legitimate SAF authorisation support: the user picks a folder with the
 * system picker; the grant is persisted (read-only) and later enumerable.
 * SAF cannot grant volume roots, `Android/data`, or the Download root on
 * API 30+ — those picker restrictions are the system's, surfaced honestly
 * as a cancelled/denied outcome rather than worked around.
 */
interface SafGrantManager {
    fun listGrants(): List<SafGrant>

    /** Launches the tree picker and suspends until the user answers. */
    suspend fun requestTreeAccess(): SafRequestOutcome

    /** Delivers the picker result; called by the activity launcher callback. */
    fun onTreePicked(treeUri: Uri?)

    fun revoke(treeUri: String)
}

class AndroidSafGrantManager(
    context: Context,
    private val activityProvider: () -> Activity?,
) : SafGrantManager {

    private val appContext: Context = context.applicationContext

    @Volatile
    private var launcher: ActivityResultLauncher<Intent>? = null

    private val pendingContinuations = mutableListOf<(SafRequestOutcome) -> Unit>()

    /** Wired once by MainActivity in onCreate (registration must precede STARTED). */
    fun attachLauncher(launcher: ActivityResultLauncher<Intent>) {
        this.launcher = launcher
    }

    override fun listGrants(): List<SafGrant> = try {
        appContext.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { permission ->
                val uri = permission.uri
                SafGrant(treeUri = uri.toString(), volumeId = volumeIdForTreeUri(uri))
            }
    } catch (e: SecurityException) {
        emptyList()
    }

    override suspend fun requestTreeAccess(): SafRequestOutcome {
        val currentLauncher = launcher ?: return SafRequestOutcome(
            granted = false,
            reasonCode = "launcher_unavailable",
        )
        if (activityProvider() == null) {
            return SafRequestOutcome(granted = false, reasonCode = "activity_unavailable")
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
        }
        return suspendCancellableCoroutine { continuation ->
            val resumeOnce = object : Function1<SafRequestOutcome, Unit> {
                override fun invoke(outcome: SafRequestOutcome) {
                    if (continuation.isActive) continuation.resume(outcome)
                }
            }
            synchronized(pendingContinuations) { pendingContinuations += resumeOnce }
            continuation.invokeOnCancellation {
                synchronized(pendingContinuations) { pendingContinuations.remove(resumeOnce) }
            }
            try {
                currentLauncher.launch(intent)
            } catch (e: Exception) {
                synchronized(pendingContinuations) { pendingContinuations.remove(resumeOnce) }
                if (continuation.isActive) {
                    continuation.resume(
                        SafRequestOutcome(granted = false, reasonCode = "picker_failed"),
                    )
                }
            }
        }
    }

    override fun onTreePicked(treeUri: Uri?) {
        val outcome = if (treeUri == null) {
            SafRequestOutcome(granted = false, reasonCode = "user_cancelled")
        } else {
            try {
                appContext.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
                SafRequestOutcome(
                    granted = true,
                    grant = SafGrant(
                        treeUri = treeUri.toString(),
                        volumeId = volumeIdForTreeUri(treeUri),
                    ),
                )
            } catch (e: SecurityException) {
                SafRequestOutcome(granted = false, reasonCode = "persist_failed")
            }
        }
        val continuations = synchronized(pendingContinuations) {
            val copy = pendingContinuations.toList()
            pendingContinuations.clear()
            copy
        }
        continuations.forEach { it(outcome) }
    }

    override fun revoke(treeUri: String) {
        val uri = try { Uri.parse(treeUri) } catch (_: Exception) { return }
        // Read-only scan grants and read/write restore grants are independent
        // persisted bits. Release each separately so a missing bit cannot
        // prevent revocation of the other one.
        for (flag in listOf(
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )) {
            try {
                appContext.contentResolver.releasePersistableUriPermission(uri, flag)
            } catch (_: Exception) {
                // Already revoked or not held: idempotent and intentionally silent.
            }
        }
    }

    /**
     * Derives the volume id from a SAF tree URI document id
     * ("primary:Download" or "<volume-uuid>:path"). Best-effort: returns null
     * when the document id shape is not recognised.
     */
    private fun volumeIdForTreeUri(uri: Uri): String? = try {
        val documentId = DocumentsContract.getTreeDocumentId(uri)
        val volumePart = documentId.substringBefore(":", missingDelimiterValue = "")
        when {
            volumePart.isEmpty() -> null
            volumePart == "primary" -> PRIMARY_VOLUME_ID
            else -> volumePart
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        /** Canonical id of the primary shared-storage volume (see StableVolumeIds). */
        const val PRIMARY_VOLUME_ID = "primary"
    }
}
