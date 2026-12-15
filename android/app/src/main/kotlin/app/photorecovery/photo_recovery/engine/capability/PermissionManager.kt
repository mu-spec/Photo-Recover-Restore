package app.photorecovery.photo_recovery.engine.capability

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.MediaAccessState
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Live per-category permission states, recomputed from the OS on demand. */
data class PermissionStates(
    val photo: PhotoAccessState,
    val video: MediaAccessState,
    val audio: MediaAccessState,
)

/**
 * Version-aware media permission handling (photos since Phase 1;
 * video/audio since Phase 4A).
 *
 * Permissions are requested in context (from the Recover action), never at
 * cold start, and state is always recomputed from the OS — callers must
 * revalidate after lifecycle changes (the grant can change while
 * backgrounded). The baseline manifest declares no unrelated permissions
 * and no `MANAGE_EXTERNAL_STORAGE`. `READ_MEDIA_AUDIO` is a dangerous
 * runtime permission with no Play policy declaration; photo/video access
 * is Play-declaration-gated (see ANDROID_COMPATIBILITY_AND_POLICY §4.2A).
 */
interface PermissionManager {
    /** Current photo-access state, read fresh from the OS on every call. */
    fun currentPhotoAccess(): PhotoAccessState

    /** Current video-access state (Phase 4A), read fresh on every call. */
    fun currentVideoAccess(): MediaAccessState

    /** Current audio-access state (Phase 4A), read fresh on every call. */
    fun currentAudioAccess(): MediaAccessState

    /** All three category states at once, read fresh from the OS. */
    fun currentPermissionStates(): PermissionStates

    /** Runtime permissions this OS level needs for photo access. */
    fun requiredPermissions(): List<String>

    /**
     * Runtime permissions this OS level needs for the given categories
     * (Phase 4A). API 34+ adds `READ_MEDIA_VISUAL_USER_SELECTED` for
     * photo/video; audio never has a selected mode.
     */
    fun requiredPermissionsFor(categories: Set<FileCategory>): List<String>

    /**
     * Requests the required runtime permissions and suspends until the user
     * answers (or the activity is unavailable, in which case the current
     * state is returned unchanged).
     */
    suspend fun requestPhotoAccess(): PhotoAccessState

    /**
     * Requests access for [categories] in one system dialog and suspends
     * until the user answers; returns the recomputed per-category states.
     * Categories outside photo/video/audio need no runtime permission and
     * are ignored (their planes are SAF-based).
     */
    suspend fun requestCategoryAccess(categories: Set<FileCategory>): PermissionStates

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

    private val pendingContinuations = mutableListOf<(PermissionStates) -> Unit>()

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

    override fun currentVideoAccess(): MediaAccessState {
        val sdk = Build.VERSION.SDK_INT
        val legacyGranted = sdk <= 32 && isGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val mediaVideoGranted = sdk >= 33 && isGranted(Manifest.permission.READ_MEDIA_VIDEO)
        val visualUserSelectedGranted =
            sdk >= 34 &&
                isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        return MediaAccessDecider.decideVideo(
            sdkInt = sdk,
            legacyReadGranted = legacyGranted,
            mediaVideoGranted = mediaVideoGranted,
            visualUserSelectedGranted = visualUserSelectedGranted,
        )
    }

    override fun currentAudioAccess(): MediaAccessState {
        val sdk = Build.VERSION.SDK_INT
        val legacyGranted = sdk <= 32 && isGranted(Manifest.permission.READ_EXTERNAL_STORAGE)
        val mediaAudioGranted = sdk >= 33 && isGranted(Manifest.permission.READ_MEDIA_AUDIO)
        return MediaAccessDecider.decideAudio(
            sdkInt = sdk,
            legacyReadGranted = legacyGranted,
            mediaAudioGranted = mediaAudioGranted,
        )
    }

    override fun currentPermissionStates(): PermissionStates = PermissionStates(
        photo = currentPhotoAccess(),
        video = currentVideoAccess(),
        audio = currentAudioAccess(),
    )

    override fun requiredPermissions(): List<String> =
        requiredPermissionsFor(setOf(FileCategory.PHOTO))

    override fun requiredPermissionsFor(categories: Set<FileCategory>): List<String> {
        val sdk = Build.VERSION.SDK_INT
        if (sdk <= 32) {
            // One shared legacy grant covers every media category.
            return if (categories.any { it.isMediaCategory() }) {
                listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            } else {
                emptyList()
            }
        }
        val permissions = linkedSetOf<String>()
        if (FileCategory.PHOTO in categories) {
            permissions += Manifest.permission.READ_MEDIA_IMAGES
        }
        if (FileCategory.VIDEO in categories) {
            permissions += Manifest.permission.READ_MEDIA_VIDEO
        }
        if (FileCategory.AUDIO in categories) {
            permissions += Manifest.permission.READ_MEDIA_AUDIO
        }
        if (sdk >= 34 &&
            (FileCategory.PHOTO in categories || FileCategory.VIDEO in categories)
        ) {
            permissions += Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        return permissions.toList()
    }

    override suspend fun requestPhotoAccess(): PhotoAccessState =
        requestCategoryAccess(setOf(FileCategory.PHOTO)).photo

    override suspend fun requestCategoryAccess(
        categories: Set<FileCategory>,
    ): PermissionStates {
        val mediaCategories = categories.filter { it.isMediaCategory() }.toSet()
        val current = currentPermissionStates()
        if (mediaCategories.isEmpty()) return current
        val activity = activityProvider() ?: return current
        val permissions = requiredPermissionsFor(mediaCategories)
        if (permissions.isEmpty()) return current
        // Already satisfied for every requested category: still recompute
        // from the OS (never cached trust), but never show a dialog.
        val satisfied = mediaCategories.all { category ->
            category.hasAnyAccess(current)
        }
        if (satisfied && permissions.all { isGranted(it) }) {
            return currentPermissionStates()
        }
        return suspendCancellableCoroutine { continuation ->
            val resumeOnce = object : Function1<PermissionStates, Unit> {
                override fun invoke(state: PermissionStates) {
                    if (continuation.isActive) continuation.resume(state)
                }
            }
            synchronized(pendingContinuations) { pendingContinuations += resumeOnce }
            continuation.invokeOnCancellation {
                synchronized(pendingContinuations) { pendingContinuations.remove(resumeOnce) }
            }
            val requestCode = if (mediaCategories == setOf(FileCategory.PHOTO)) {
                REQUEST_CODE_PHOTO_ACCESS
            } else {
                REQUEST_CODE_MEDIA_ACCESS
            }
            activity.requestPermissions(
                permissions.toTypedArray(),
                requestCode,
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int): Boolean {
        if (requestCode != REQUEST_CODE_PHOTO_ACCESS &&
            requestCode != REQUEST_CODE_MEDIA_ACCESS
        ) {
            return false
        }
        val state = currentPermissionStates()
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

    private fun FileCategory.isMediaCategory(): Boolean = when (this) {
        FileCategory.PHOTO, FileCategory.VIDEO, FileCategory.AUDIO -> true
        FileCategory.DOCUMENT, FileCategory.ARCHIVE, FileCategory.OTHER -> false
    }

    private fun FileCategory.hasAnyAccess(states: PermissionStates): Boolean = when (this) {
        FileCategory.PHOTO -> PhotoAccessDecider.hasAnyAccess(states.photo)
        FileCategory.VIDEO -> MediaAccessDecider.hasAnyAccess(states.video)
        FileCategory.AUDIO -> MediaAccessDecider.hasAnyAccess(states.audio)
        else -> true // non-media categories need no runtime grant here
    }

    companion object {
        const val REQUEST_CODE_PHOTO_ACCESS = 2401
        const val REQUEST_CODE_MEDIA_ACCESS = 2403
    }
}
