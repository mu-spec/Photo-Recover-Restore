package app.photorecovery.photo_recovery.engine.restore

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import app.photorecovery.photo_recovery.engine.model.FileCategory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Production [RestoreDestinationWriter] (Phase 8, §9/§10).
 *
 * API 29+ (scoped storage): destinations are inserted into the owning
 * MediaStore collection with `IS_PENDING = 1` under the category
 * `File Recovery` relative path, written and independently re-read
 * while still pending, then published by clearing `IS_PENDING`. The
 * provider insert is the atomic, collision-safe claim — no
 * existence-check-then-write is involved; on conflict the next
 * deterministic ` (n)` suffix is attempted inside the same provider
 * operation. No all-files-access is required or requested.
 *
 * API 24–28 (legacy): files are created with `File.createNewFile()`
 * (the atomic claim) inside the public category directory +
 * `File Recovery`, then handed to the media scanner on publish.
 * Legacy write permission is declared `maxSdkVersion=28` only.
 *
 * Free-space is a best-effort primary-volume estimate: useful as an
 * early honest failure, never authoritative (write errors still fail
 * the item truthfully).
 */
class MediaStoreRestoreDestinationWriter(
    context: Context,
    private val contentResolver: ContentResolver = context.contentResolver,
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
) : RestoreDestinationWriter {

    private val appContext: Context = context.applicationContext

    override fun freeBytesFor(category: FileCategory): Long? = try {
        val root = Environment.getExternalStorageDirectory()
            ?: return null
        StatFs(root.absolutePath).availableBytes
    } catch (e: Exception) {
        null
    }

    override fun create(spec: DestinationSpec): DestinationHandle? =
        if (sdkInt() >= 29) createMediaStore(spec) else createLegacy(spec)

    // ------------------------------------------------------------------
    // Scoped storage (API 29+)
    // ------------------------------------------------------------------

    private fun createMediaStore(spec: DestinationSpec): DestinationHandle? {
        val collection = collectionFor(spec.mimeType)
        val mime = spec.mimeType ?: "application/octet-stream"
        for (attempt in 0 until MAX_CREATE_ATTEMPTS) {
            val displayName = if (attempt == 0) {
                spec.displayName
            } else {
                withNumericSuffix(spec.displayName, attempt)
            }
            val values = ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, spec.relativePath)
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = try {
                contentResolver.insert(collection, values)
            } catch (e: Exception) {
                null
            } ?: continue
            return MediaStoreDestinationHandle(contentResolver, uri)
        }
        return null
    }

    private fun collectionFor(mimeType: String?): Uri = when {
        mimeType?.startsWith("image/") == true ->
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        mimeType?.startsWith("video/") == true ->
            android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        mimeType?.startsWith("audio/") == true ->
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        else -> android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    private class MediaStoreDestinationHandle(
        private val resolver: ContentResolver,
        private val mediaUri: Uri,
    ) : DestinationHandle {

        override val uri: String = mediaUri.toString()

        override fun openOutput(): OutputStream =
            resolver.openOutputStream(mediaUri, "wt")
                ?: throw IOException("destination_output_unavailable")

        override fun publish() {
            val values = ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(mediaUri, values, null, null)
        }

        override fun delete(): Boolean = try {
            resolver.delete(mediaUri, null, null) > 0
        } catch (e: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------
    // Legacy storage (API 24–28)
    // ------------------------------------------------------------------

    private fun createLegacy(spec: DestinationSpec): DestinationHandle? {
        val publicDir = when {
            spec.mimeType?.startsWith("image/") == true ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            spec.mimeType?.startsWith("video/") == true ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            spec.mimeType?.startsWith("audio/") == true ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            else ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        } ?: return null
        val nested = spec.relativePath.substringAfterLast('/', "")
            .takeIf { it.isNotBlank() } ?: "File Recovery"
        val dir = File(publicDir, nested)
        if (!dir.exists() && !dir.mkdirs()) return null
        for (attempt in 0 until MAX_CREATE_ATTEMPTS) {
            val name = if (attempt == 0) {
                spec.displayName
            } else {
                withNumericSuffix(spec.displayName, attempt)
            }
            val file = File(dir, name)
            // createNewFile() is the atomic claim: false means the name
            // is taken and the next suffix is attempted — never an
            // existence check followed by a truncating write.
            val created = try {
                file.createNewFile()
            } catch (e: IOException) {
                false
            }
            if (created) return LegacyDestinationHandle(appContext, file)
        }
        return null
    }

    private class LegacyDestinationHandle(
        private val context: Context,
        private val file: File,
    ) : DestinationHandle {

        override val uri: String = file.absolutePath

        override fun openOutput(): OutputStream = FileOutputStream(file)

        override fun publish() {
            try {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    null,
                    null,
                )
            } catch (e: Exception) {
                // The bytes are already verified on disk; a scanner
                // failure affects gallery indexing only, never the
                // integrity outcome already established.
            }
        }

        override fun delete(): Boolean = try {
            file.delete()
        } catch (e: Exception) {
            false
        }
    }

    private fun withNumericSuffix(displayName: String, attempt: Int): String {
        val dot = displayName.lastIndexOf('.')
        return if (dot > 0) {
            displayName.substring(0, dot) + " (" + attempt + ")" +
                displayName.substring(dot)
        } else {
            "$displayName ($attempt)"
        }
    }

    companion object {
        private const val MAX_CREATE_ATTEMPTS = 50
    }
}
