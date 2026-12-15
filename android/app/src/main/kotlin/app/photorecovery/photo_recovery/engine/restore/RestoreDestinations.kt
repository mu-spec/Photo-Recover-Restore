package app.photorecovery.photo_recovery.engine.restore

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Supported destination plan (Phase 8 corrections §4).
 *
 * MediaStore collections only accept RELATIVE_PATH values inside their
 * own authorized buckets, so the collection is chosen by CATEGORY (not
 * guessed from the filename) and paths stay inside genuinely supported
 * roots:
 *  - PHOTO   → Images collection,  "Pictures/File Recovery"
 *  - VIDEO   → Video collection,   "Movies/File Recovery"
 *  - AUDIO   → Audio collection,   "Music/File Recovery"
 *  - DOCUMENT→ Downloads coll.,    "Download/File Recovery"
 *  - ARCHIVE → Downloads coll.,    "Download/File Recovery/Archives"
 * The Downloads collection accepts only Download/… paths on API 29+,
 * so documents/archives are honestly reported as living in the system
 * Download area's File Recovery folder (still fully user-accessible) —
 * never silently claimed to be in a Documents/ MediaStore path that the
 * platform would reject. Legacy API 24–28 uses the public Documents
 * directory instead (see below).
 */
object RestoreDestinationPlan {

    fun isMediaStoreRelativePath(category: FileCategory): String = when (category) {
        FileCategory.PHOTO -> "Pictures/File Recovery"
        FileCategory.VIDEO -> "Movies/File Recovery"
        FileCategory.AUDIO -> "Music/File Recovery"
        FileCategory.DOCUMENT -> "Download/File Recovery"
        FileCategory.ARCHIVE -> "Download/File Recovery/Archives"
        FileCategory.OTHER -> "Download/File Recovery"
    }

    fun collectionFor(category: FileCategory): Uri = when (category) {
        FileCategory.PHOTO -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        FileCategory.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        FileCategory.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        FileCategory.DOCUMENT, FileCategory.ARCHIVE, FileCategory.OTHER ->
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
    }

    /** Legacy public root per category (API 24–28 only). */
    fun legacyPublicDirFor(category: FileCategory): File? = when (category) {
        FileCategory.PHOTO ->
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        FileCategory.VIDEO ->
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        FileCategory.AUDIO ->
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        FileCategory.DOCUMENT, FileCategory.ARCHIVE, FileCategory.OTHER ->
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
    }

    /** Legacy recovery directory (…/File Recovery[/Archives]). */
    fun legacyRecoveryDirFor(category: FileCategory): File? {
        val publicDir = legacyPublicDirFor(category) ?: return null
        val base = File(publicDir, "File Recovery")
        return if (category == FileCategory.ARCHIVE) File(base, "Archives") else base
    }

    fun allLegacyStagingDirs(): List<File> =
        FileCategory.values().mapNotNull { category ->
            legacyRecoveryDirFor(category)?.let { File(it, ".staging") }
        }.distinctBy { it.absolutePath }
}

/**
 * Legacy staging publication (§1/§4): bytes live under a deterministic
 * transaction staging name in `<recovery>/.staging/` — never under the
 * final recovered filename while incomplete. Publication claims the
 * final name with `createNewFile()` (the atomic claim), then atomically
 * moves staging onto the claim. Returns the final path, or null.
 */
object LegacyStagingPublish {

    /**
     * Publishes [staging] under a collision-safe final name WITHOUT ever
     * overwriting an unrelated file (§26): the primary mechanism is an
     * atomic hard link (`Files.createLink`), which fails atomically if
     * the target name exists — the link creation IS the claim, with no
     * check-then-replace window. The pre-existing user file keeps its
     * inode and bytes untouched; we simply try the next suffix.
     * Filesystems without hard links fall back to createNewFile-claim +
     * atomic move onto OUR OWN freshly created placeholder (ownership
     * established by the successful claim, never a pre-existing file).
     */
    fun publish(staging: File, recoveryDir: File, finalName: String): String? {
        if (!staging.isFile) return null
        if (!recoveryDir.exists() && !recoveryDir.mkdirs()) return null
        for (attempt in 0 until MAX_ATTEMPTS) {
            val name = if (attempt == 0) {
                finalName
            } else {
                withNumericSuffix(finalName, attempt)
            }
            val target = File(recoveryDir, name)
            val linked = try {
                Files.createLink(target.toPath(), staging.toPath())
                true
            } catch (e: java.nio.file.FileAlreadyExistsException) {
                continue // name taken (possibly a user file): next suffix
            } catch (e: Exception) {
                false // hard links unsupported here: use fallback below
            }
            if (linked) {
                staging.delete()
                return target.absolutePath
            }
            // Fallback (link unsupported): claim-then-move onto our own
            // placeholder only.
            val claimedNow = try {
                target.createNewFile()
            } catch (e: IOException) {
                false
            }
            if (!claimedNow) continue
            val moved = try {
                Files.move(
                    staging.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                )
                true
            } catch (e: Exception) {
                try {
                    staging.renameTo(target)
                } catch (e2: Exception) {
                    false
                }
            }
            if (moved) return target.absolutePath
            target.delete()
            return null
        }
        return null
    }

    internal fun withNumericSuffix(displayName: String, attempt: Int): String {
        val dot = displayName.lastIndexOf('.')
        return if (dot > 0) {
            displayName.substring(0, dot) + " (" + attempt + ")" + displayName.substring(dot)
        } else {
            "$displayName ($attempt)"
        }
    }

    private const val MAX_ATTEMPTS = 50
}

/**
 * Production [RestoreDestinationWriter].
 *
 * API 29+ (scoped storage): the destination is INSERTED under its
 * deterministic transaction staging name with `IS_PENDING = 1` (the
 * insert is the atomic claim; the name is unique per transaction so no
 * collision loop is needed at insert time). After independent
 * verification, publish() renames it to the final collision-safe name
 * and clears IS_PENDING; success is confirmed by provider update rows.
 *
 * API 24–28 (legacy): staging file in `.staging/` (above), published by
 * claim + atomic move + media scan. No all-files access anywhere.
 */
class MediaStoreRestoreDestinationWriter(
    context: Context,
    private val contentResolver: ContentResolver = context.contentResolver,
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
) : RestoreDestinationWriter {

    private val appContext: Context = context.applicationContext

    override fun freeBytesFor(category: FileCategory): Long? = try {
        // Destinations live on the primary external volume in this build;
        // StatFs there is the honest capacity source. Unavailable ⇒ null
        // (write failures remain authoritative per item).
        val root = Environment.getExternalStorageDirectory()
        StatFs(root.absolutePath).availableBytes
    } catch (e: Exception) {
        null
    }

    override fun create(spec: DestinationSpec): DestinationHandle? =
        if (sdkInt() >= 29) createMediaStore(spec) else createLegacy(spec)

    private fun createMediaStore(spec: DestinationSpec): DestinationHandle? {
        val collection = RestoreDestinationPlan.collectionFor(spec.category)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, spec.stagingName)
            put(
                MediaStore.MediaColumns.MIME_TYPE,
                spec.mimeType ?: "application/octet-stream",
            )
            put(MediaStore.MediaColumns.RELATIVE_PATH, spec.relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            contentResolver.insert(collection, values)
        } catch (e: Exception) {
            null
        } ?: return null
        return MediaStoreDestinationHandle(contentResolver, uri, spec)
    }

    private class MediaStoreDestinationHandle(
        private val resolver: ContentResolver,
        private val mediaUri: Uri,
        private val spec: DestinationSpec,
    ) : DestinationHandle {

        override val uri: String = mediaUri.toString()

        override fun openOutput(): OutputStream =
            resolver.openOutputStream(mediaUri, "wt")
                ?: throw IOException("destination_output_unavailable")

        override fun publish(): String? {
            // Confirm provider-side: rename to the final collision-safe
            // display name and clear pending. Rows-updated is the proof.
            for (attempt in 0 until MAX_ATTEMPTS) {
                val finalName = if (attempt == 0) {
                    spec.displayName
                } else {
                    LegacyStagingPublish.withNumericSuffix(spec.displayName, attempt)
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val rows = try {
                    resolver.update(mediaUri, values, null, null)
                } catch (e: Exception) {
                    0
                }
                if (rows > 0) return mediaUri.toString()
            }
            return null
        }

        override fun delete(): Boolean = try {
            resolver.delete(mediaUri, null, null) > 0
        } catch (e: Exception) {
            false
        }
    }

    private fun createLegacy(spec: DestinationSpec): DestinationHandle? {
        val recoveryDir = RestoreDestinationPlan.legacyRecoveryDirFor(spec.category)
            ?: return null
        val stagingDir = File(recoveryDir, ".staging")
        if (!stagingDir.exists() && !stagingDir.mkdirs()) return null
        val stagingFile = File(stagingDir, spec.stagingName)
        val created = try {
            stagingFile.createNewFile()
        } catch (e: IOException) {
            false
        }
        if (!created) return null
        return LegacyDestinationHandle(appContext, stagingFile, recoveryDir, spec)
    }

    private class LegacyDestinationHandle(
        private val context: Context,
        private val stagingFile: File,
        private val recoveryDir: File,
        private val spec: DestinationSpec,
    ) : DestinationHandle {

        private var publishedPath: String? = null

        override val uri: String = stagingFile.absolutePath

        override fun openOutput(): OutputStream = FileOutputStream(stagingFile)

        override fun publish(): String? {
            val published = LegacyStagingPublish.publish(
                stagingFile,
                recoveryDir,
                spec.displayName,
            ) ?: return null
            publishedPath = published
            try {
                MediaScannerConnection.scanFile(context, arrayOf(published), null, null)
            } catch (e: Exception) {
                // Bytes are verified on disk; scanner failure only affects
                // gallery indexing timing, never integrity.
            }
            return published
        }

        override fun delete(): Boolean = try {
            val target = publishedPath ?: stagingFile.absolutePath
            File(target).delete()
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private const val MAX_ATTEMPTS = 50
    }
}

/**
 * Production [OwnedDestinationInspector] for startup reconciliation.
 * Acts only on exact journal-owned locators: MediaStore rows found by
 * deterministic staging name + owner package, or legacy staging files.
 */
class AndroidOwnedDestinationInspector(
    context: Context,
    private val opener: ContentOpener,
    private val contentResolver: ContentResolver = context.contentResolver,
) : OwnedDestinationInspector {

    private val packageName: String = context.packageName

    override fun findStaging(stagingName: String): String? {
        // MediaStore: exact display-name + owner match (our pending rows).
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        )
        for (collection in collections) {
            val found = queryStaging(collection, stagingName)
            if (found != null) return found
        }
        // Legacy staging files (deterministic name in .staging dirs).
        for (dir in RestoreDestinationPlan.allLegacyStagingDirs()) {
            val candidate = File(dir, stagingName)
            if (candidate.isFile) return candidate.absolutePath
        }
        return null
    }

    private fun queryStaging(collection: Uri, stagingName: String): String? = try {
        contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND " +
                "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
            arrayOf(stagingName, packageName),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val id = cursor.getLong(0)
                Uri.withAppendedPath(collection, id.toString()).toString()
            } else {
                null
            }
        }
    } catch (e: Exception) {
        null
    }

    override fun exists(locator: String): Boolean =
        if (locator.startsWith("content://")) {
            try {
                contentResolver.query(
                    Uri.parse(locator),
                    arrayOf(MediaStore.MediaColumns._ID),
                    null,
                    null,
                    null,
                )?.use { it.moveToFirst() } == true
            } catch (e: Exception) {
                false
            }
        } else {
            File(locator).isFile
        }

    override fun hashAndSize(locator: String): Pair<Long, String>? {
        val stream = try {
            opener.open(locator)
        } catch (e: Exception) {
            null
        } ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        return try {
            stream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue
                    digest.update(buffer, 0, read)
                    total += read.toLong()
                }
            }
            total to digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    override fun publish(locator: String, finalDisplayName: String): String? {
        if (locator.startsWith("content://")) {
            val uri = Uri.parse(locator)
            for (attempt in 0 until MAX_ATTEMPTS) {
                val name = if (attempt == 0) {
                    finalDisplayName
                } else {
                    LegacyStagingPublish.withNumericSuffix(finalDisplayName, attempt)
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val rows = try {
                    contentResolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    0
                }
                if (rows > 0) return locator
            }
            return null
        }
        val staging = File(locator)
        val recoveryDir = staging.parentFile?.parentFile ?: return null
        return LegacyStagingPublish.publish(staging, recoveryDir, finalDisplayName)
    }

    override fun delete(locator: String): Boolean = try {
        if (locator.startsWith("content://")) {
            contentResolver.delete(Uri.parse(locator), null, null) > 0
        } else {
            File(locator).delete()
        }
    } catch (e: Exception) {
        false
    }

    companion object {
        private const val MAX_ATTEMPTS = 50
    }
}

/** Reliable stat-only source metadata (no content read) for freshness. */
data class SourceSnapshot(val sizeBytes: Long?, val modifiedMs: Long?)

interface SourceFreshnessProbe {
    fun snapshot(locator: String): SourceSnapshot?
}

/**
 * Stat/query-only freshness probe: file length/mtime for paths,
 * provider SIZE/last-modified for content URIs. Best-effort per field;
 * null snapshot when nothing reliable is available.
 */
class AndroidSourceFreshnessProbe(context: Context) : SourceFreshnessProbe {

    private val contentResolver: ContentResolver = context.contentResolver

    override fun snapshot(locator: String): SourceSnapshot? {
        if (locator.startsWith("content://")) return snapshotContent(locator)
        val path = if (locator.startsWith("file://")) {
            Uri.parse(locator).path
        } else {
            locator
        } ?: return null
        return try {
            val file = File(path)
            if (!file.isFile) {
                null
            } else {
                SourceSnapshot(
                    sizeBytes = file.length(),
                    modifiedMs = file.lastModified(),
                )
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun snapshotContent(locator: String): SourceSnapshot? {
        val uri = try {
            Uri.parse(locator)
        } catch (e: Exception) {
            return null
        }
        // Try rich projection first; fall back to SIZE only.
        val projections = listOf(
            arrayOf(
                android.provider.OpenableColumns.SIZE,
                DocumentsLastModified.COLUMN,
            ),
            arrayOf(android.provider.OpenableColumns.SIZE),
        )
        for (projection in projections) {
            try {
                contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (!cursor.moveToFirst()) return null
                    val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsLastModified.COLUMN)
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        cursor.getLong(sizeIdx)
                    } else {
                        null
                    }
                    val modified = if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        cursor.getLong(modIdx)
                    } else {
                        null
                    }
                    return if (size == null && modified == null) {
                        null
                    } else {
                        SourceSnapshot(size, modified)
                    }
                }
            } catch (e: Exception) {
                // Provider without these columns: try the next projection.
            }
        }
        return null
    }

    private object DocumentsLastModified {
        // DocumentsContract.Document.COLUMN_LAST_MODIFIED (API 26+); the
        // literal matches the provider column name on supporting devices.
        const val COLUMN: String = "_last_modified"
    }
}
