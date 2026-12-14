package app.photorecovery.photo_recovery.engine.capability

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Version-aware photo permission handling.
 *
 * Permissions are requested in context (from the Recover action), never at
 * cold start, and state is always recomputed from the OS — callers must
 * revalidate after lifecycle changes (the grant can change while backgrounded).
 * The baseline manifest declares no unrelated permissions and no
 * `MANAGE_EXTERNAL_STORAGE`.
 */
interface PermissionManager {
    /** Current photo-access state, read fresh from the OS on every call. */
    fun currentPhotoAccess(): PhotoAccessState

    /** Runtime permissions this OS level needs for photo access. */
    fun requiredPermissions(): List<String>

    /**
     * Requests the required runtime permissions and suspends until the user
     * answers (or the activity is unavailable, in which case the current
     * state is returned unchanged).
     */
    suspend fun requestPhotoAccess(): PhotoAccessState

    /**
     * Forwards the activity result. Returns true when [requestCode] belongs
     * to this manager. Called by MainActivity.onRequestPermissionsResult.
     */
    fun onRequestPermissionsResult(requestCode: Int): Boolean

    /**
     * All-Files Access state if it were ever granted. The baseline manifest
     * does not declare the permission, so this is false in practice; it exists
     * so capability reporting can distinguish the plane honestly.
     */
    fun isAllFilesAccessGranted(): Boolean

    /** Narrow legacy write access (only meaningful on API <= 28). */
    fun hasLegacyWriteAccess(): Boolean
}

class AndroidPermissionManager(
    context: Context,
    private val activityProvider: () -> Activity?,
) : PermissionManager {

    private val appContext: Context = context.applicationContext

    private val pendingContinuations = mutableListOf<(PhotoAccessState) -> Unit>()

    override fun currentPhotoAccess(): PhotoAccessState {
        val sdk = Build.VERSION.SDK_INT
        val legacyGranted = sdk <= 32 && isGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val mediaImagesGranted = sdk >= 33 && isGranted(Manifest.permission.READ_MEDIA_IMAGES)
        val visualUserSelectedGranted =
            sdk >= 34 &&
                isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        return PhotoAccessDecider.decide(
            sdkInt = sdk,
            legacyReadGranted = legacyGranted,
            mediaImagesGranted = mediaImagesGranted,
            visualUserSelectedGranted = visualUserSelectedGranted,
        )
    }

    override fun requiredPermissions(): List<String> = when {
        Build.VERSION.SDK_INT >= 34 -> listOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT == 33 -> listOf(Manifest.permission.READ_MEDIA_IMAGES)
        else -> listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    override suspend fun requestPhotoAccess(): PhotoAccessState {
        val activity = activityProvider() ?: return currentPhotoAccess()
        val permissions = requiredPermissions()
        // Already satisfied: still recompute from the OS (never cached trust).
        if (PhotoAccessDecider.hasAnyAccess(currentPhotoAccess()) &&
            permissions.all { isGranted(it) }
        ) {
            return currentPhotoAccess()
        }
        return suspendCancellableCoroutine { continuation ->
            val resumeOnce = object : Function1<PhotoAccessState, Unit> {
                override fun invoke(state: PhotoAccessState) {
                    if (continuation.isActive) continuation.resume(state)
                }
            }
            synchronized(pendingContinuations) { pendingContinuations += resumeOnce }
            continuation.invokeOnCancellation {
                synchronized(pendingContinuations) { pendingContinuations.remove(resumeOnce) }
            }
            activity.requestPermissions(
                permissions.toTypedArray(),
                REQUEST_CODE_PHOTO_ACCESS,
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int): Boolean {
        if (requestCode != REQUEST_CODE_PHOTO_ACCESS) return false
        val state = currentPhotoAccess()
        val continuations = synchronized(pendingContinuations) {
            val copy = pendingContinuations.toList()
            pendingContinuations.clear()
            copy
        }
        continuations.forEach { it(state) }
        return true
    }

    override fun isAllFilesAccessGranted(): Boolean =
        Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    override fun hasLegacyWriteAccess(): Boolean =
        Build.VERSION.SDK_INT <= 28 &&
            isGranted(Manifest.permission.WRITE_EXTERNAL_STORAGE)

    private fun isGranted(permission: String): Boolean =
        // Context.checkSelfPermission is API 23+; minSdk is 24.
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val REQUEST_CODE_PHOTO_ACCESS = 2401
    }
}
