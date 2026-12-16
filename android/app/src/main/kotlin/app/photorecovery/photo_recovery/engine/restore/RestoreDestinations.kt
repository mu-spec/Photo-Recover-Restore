package app.photorecovery.photo_recovery.engine.restore

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.documentfile.provider.DocumentFile
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import java.io.File
import java.io.IOException
import java.io.OutputStream
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 * final name with the kernel's atomic no-replace hard-link primitive.
 * Unsupported shared-storage filesystems fail honestly. Returns the final
 * path, or null.
 */
object LegacyStagingPublish {

    internal enum class LinkResult { LINKED, NAME_TAKEN, UNSUPPORTED_OR_FAILED }

    internal fun interface HardLinker {
        fun link(sourcePath: String, targetPath: String): LinkResult
    }

    private object AndroidHardLinker : HardLinker {
        override fun link(sourcePath: String, targetPath: String): LinkResult = try {
            Os.link(sourcePath, targetPath)
            LinkResult.LINKED
        } catch (e: ErrnoException) {
            if (e.errno == OsConstants.EEXIST) LinkResult.NAME_TAKEN
            else LinkResult.UNSUPPORTED_OR_FAILED
        } catch (e: Exception) {
            LinkResult.UNSUPPORTED_OR_FAILED
        }
    }

    /**
     * Publishes only by the kernel's atomic, no-replace hard-link
     * operation. `android.system.Os.link` is available from API 21 (our
     * min is 24); unlike `java.nio.file.Files` (API 26) it is safe to
     * call on API 24–25. Filesystems without hard-link support fail
     * closed. There is deliberately no createNewFile()+move/rename
     * fallback: such a placeholder can be replaced between claim and
     * publication, and `renameTo` may overwrite the replacement.
     * The staging source is never deleted on a failed claim.
     */
    internal fun publish(
        staging: File,
        recoveryDir: File,
        finalName: String,
        linker: HardLinker = AndroidHardLinker,
    ): String? {
        if (!staging.isFile) return null
        if (!recoveryDir.exists() && !recoveryDir.mkdirs()) return null
        for (attempt in 0 until MAX_ATTEMPTS) {
            val name = if (attempt == 0) finalName else withNumericSuffix(finalName, attempt)
            val target = File(recoveryDir, name)
            val linked = try {
                linker.link(staging.absolutePath, target.absolutePath)
            } catch (e: Exception) {
                LinkResult.UNSUPPORTED_OR_FAILED
            }
            when (linked) {
                LinkResult.NAME_TAKEN -> continue
                LinkResult.UNSUPPORTED_OR_FAILED -> return null
                LinkResult.LINKED -> {
                    // The hard link is the atomic claim. Failure to remove
                    // staging does not invalidate the verified output.
                    staging.delete()
                    return target.absolutePath
                }
            }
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
 * API 24–28: restoration uses a user-selected SAF tree on Android's local
 * external-storage DocumentsProvider. We reject other authorities and require
 * create/write/rename support; no broad storage permission or raw-path output
 * is used. The former legacy staging layout remains readable only for safe
 * reconciliation of transactions created by earlier app versions.
 */
class MediaStoreRestoreDestinationWriter(
    context: Context,
    private val contentResolver: ContentResolver = context.contentResolver,
    private val sdkInt: () -> Int = { Build.VERSION.SDK_INT },
    private val safPicker: RestoreSafDestinationPicker? = null,
    private val journal: RestoreTransactionJournal? = null,
) : RestoreDestinationWriter {

    private val appContext: Context = context.applicationContext
    private val safPickerMutex = Mutex()

    override fun freeBytesFor(category: FileCategory): Long? = try {
        if (sdkInt() < 29) return null // SAF may target a removable volume; do not guess capacity.
        // Destinations live on the primary external volume in this build;
        // StatFs there is the honest capacity source. Unavailable ⇒ null
        // (write failures remain authoritative per item).
        val root = Environment.getExternalStorageDirectory()
        StatFs(root.absolutePath).availableBytes
    } catch (e: Exception) {
        null
    }

    override suspend fun create(spec: DestinationSpec): DestinationHandle? =
        if (sdkInt() >= 29) {
            createMediaStore(spec)
        } else {
            createSafDocument(spec)
        }

    private suspend fun createSafDocument(spec: DestinationSpec): DestinationHandle? {
        val picker = safPicker ?: throw IOException("restore_saf_picker_unavailable")
        val txnJournal = journal ?: throw IOException("restore_journal_unavailable")
        val treeUri = safPickerMutex.withLock {
            picker.acquireTree(spec.transactionId)
        }
        val treeDocumentId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (error: Exception) {
            throw SecurityException("invalid_restore_tree", error)
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId)
        val parentFlags = queryDocumentFlags(parentUri)
            ?: throw SecurityException("restore_tree_metadata_unavailable")
        if ((parentFlags and Document.FLAG_DIR_SUPPORTS_CREATE) == 0) {
            throw IOException("restore_tree_does_not_support_create")
        }
        if (!txnJournal.destinationCreationStarted(spec.transactionId, treeUri.toString())) {
            throw IOException("journal_destination_creation_not_durable")
        }
        // Preflight collision check is UX only. Provider naming and race
        // behavior are authoritative and may differ from the requested name;
        // this code makes no cross-provider atomic no-replace claim. Validate
        // the returned identity/name below and journal its exact URI before
        // writing any bytes.
        val treeFile = DocumentFile.fromTreeUri(appContext, treeUri)
            ?: throw SecurityException("restore_tree_unavailable")
        val requestedName = (0 until MAX_ATTEMPTS).asSequence()
            .map { attempt -> if (attempt == 0) spec.displayName
                else LegacyStagingPublish.withNumericSuffix(spec.displayName, attempt) }
            .firstOrNull { treeFile.findFile(it) == null }
            ?: throw IOException("restore_destination_name_exhausted")
        val created = try {
            // createDocument is the provider's authoritative new-document
            // operation; its returned name is checked because the provider may
            // uniquify a race. Never open an existing URI or overwrite a row.
            DocumentsContract.createDocument(
                contentResolver,
                parentUri,
                spec.mimeType ?: "application/octet-stream",
                requestedName,
            )
        } catch (error: Exception) {
            // The provider may have created a document before throwing or
            // losing the response. Keep CREATING_DESTINATION unresolved;
            // never search/delete by display name.
            throw IOException("restore_provider_create_uncertain", error)
        } ?: throw IOException("restore_provider_create_uncertain")
        if (created.authority != RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY) {
            // Exact URI is known, so cleanup is safe; any failure is still
            // reported and the CREATING journal record remains nonterminal.
            try { contentResolver.delete(created, null, null) } catch (_: Exception) { }
            throw SecurityException("unexpected_created_document_authority")
        }
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getDocumentId(created),
        )
        if (!isChildOf(contentResolver, parentUri, documentUri)) {
            try { contentResolver.delete(documentUri, null, null) } catch (_: Exception) { }
            throw SecurityException("created_document_outside_selected_tree")
        }
        val createdInfo = queryDocumentInfo(documentUri)
        if (createdInfo == null || !safeDocumentName(createdInfo.first) ||
            (createdInfo.second and Document.FLAG_SUPPORTS_WRITE) == 0
        ) {
            try { contentResolver.delete(documentUri, null, null) } catch (_: Exception) { }
            throw IOException("restore_provider_create_or_rename_not_supported")
        }
        return SafDocumentDestinationHandle(
            resolver = contentResolver,
            parentUri = parentUri,
            documentUri = documentUri,
            initialDisplayName = createdInfo.first,
        )
    }

    private fun queryDocumentFlags(uri: Uri): Int? = queryDocumentInfo(uri)?.second

    private fun queryDocumentInfo(uri: Uri): Pair<String, Int>? = try {
        contentResolver.query(
            uri,
            arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getString(0) ?: return@use null
            val flags = if (cursor.isNull(1)) 0 else cursor.getInt(1)
            name to flags
        }
    } catch (_: Exception) {
        null
    }

    private fun isChildOf(resolver: ContentResolver, parent: Uri, child: Uri): Boolean = try {
        DocumentsContract.isChildDocument(resolver, parent, child)
    } catch (_: Exception) {
        false
    }

    private fun safeDocumentName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            '/' !in name && '\\' !in name && name.none { it.code < 0x20 }

    private inner class SafDocumentDestinationHandle(
        private val resolver: ContentResolver,
        private val parentUri: Uri,
        documentUri: Uri,
        private val initialDisplayName: String,
    ) : DestinationHandle {
        private var currentUri = documentUri
        private var publishedName: String? = initialDisplayName

        override val uri: String get() = currentUri.toString()
        override val savedDisplayName: String? get() = publishedName

        override fun openOutput(): OutputStream =
            resolver.openOutputStream(currentUri, "w")
                ?: throw IOException("restore_saf_output_unavailable")

        override fun publish(): String? {
            // SAF createDocument allocates the final public name immediately.
            // Do not rename across the journal boundary: provider document IDs
            // may change on rename, making crash recovery ambiguous. Publication
            // here confirms the same exact owned URI/name after byte verification.
            val info = queryInfo(currentUri) ?: return null
            val currentName = info.first
            if (!safeProviderName(currentName) || currentName != initialDisplayName ||
                !isChildOf(resolver, parentUri, currentUri)
            ) return null
            publishedName = currentName
            return currentUri.toString()
        }

        override fun delete(): Boolean = try {
            resolver.delete(currentUri, null, null) > 0
        } catch (_: Exception) {
            false
        }

        private fun queryInfo(uri: Uri): Pair<String, Int>? = try {
            resolver.query(
                uri,
                arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val name = cursor.getString(0) ?: return@use null
                name to (if (cursor.isNull(1)) 0 else cursor.getInt(1))
            }
        } catch (_: Exception) {
            null
        }

        private fun safeProviderName(name: String): Boolean =
            name.isNotBlank() && name != "." && name != ".." &&
                '/' !in name && '\\' !in name && name.none { it.code < 0x20 }

    }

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

        private var savedName: String? = null
        override val uri: String = mediaUri.toString()
        override val savedDisplayName: String? get() = savedName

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
                if (rows > 0) {
                    savedName = resolver.query(
                        mediaUri,
                        arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                        null,
                        null,
                        null,
                    )?.use { if (it.moveToFirst()) it.getString(0) else null } ?: finalName
                    return mediaUri.toString()
                }
            }
            return null
        }

        override fun delete(): Boolean = try {
            resolver.delete(mediaUri, null, null) > 0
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

    private val appContext: Context = context.applicationContext
    private val packageName: String = appContext.packageName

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

    override fun exists(locator: String): Boolean = when {
        locator.startsWith("content://") -> try {
            val uri = Uri.parse(locator)
            when (uri.authority) {
                RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY ->
                    contentResolver.query(
                        uri,
                        arrayOf(Document.COLUMN_DOCUMENT_ID),
                        null,
                        null,
                        null,
                    )?.use { it.moveToFirst() } == true
                "media" -> contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns._ID),
                    null,
                    null,
                    null,
                )?.use { it.moveToFirst() } == true
                else -> false
            }
        } catch (_: Exception) {
            false
        }
        locator.startsWith("/") -> File(locator).isFile
        else -> false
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

    override fun publish(locator: String, finalDisplayName: String): String? =
        publish(locator, finalDisplayName, null, null)

    override fun publish(
        locator: String,
        finalDisplayName: String,
        parentUri: String?,
    ): String? = publish(locator, finalDisplayName, parentUri, null)

    override fun publish(
        locator: String,
        finalDisplayName: String,
        parentUri: String?,
        savedDisplayName: String?,
    ): String? {
        if (locator.startsWith("content://")) {
            val uri = Uri.parse(locator)
            if (uri.authority == RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY) {
                return publishSafDocument(uri, finalDisplayName, parentUri, savedDisplayName)
            }
            if (uri.authority != "media") return null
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

    private fun publishSafDocument(
        documentUri: Uri,
        finalDisplayName: String,
        parentTreeUriString: String?,
        savedDisplayName: String?,
    ): String? {
        if (documentUri.authority != RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY) return null
        val parentTree = parentTreeUriString?.let(Uri::parse) ?: return null
        if (parentTree.authority != RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY ||
            !DocumentsContract.isTreeUri(parentTree)
        ) return null
        val parent = try {
            DocumentsContract.buildDocumentUriUsingTree(
                parentTree,
                DocumentsContract.getTreeDocumentId(parentTree),
            )
        } catch (_: Exception) {
            return null
        }
        if (!isChildOf(contentResolver, parent, documentUri)) return null
        val actualName = queryDocumentInfo(documentUri)?.first ?: return null
        if (!safeProviderDisplayName(actualName)) return null
        // SAF document IDs can change across rename; therefore a verified
        // output is created with its final name and never renamed. Reconciler
        // only accepts the exact name journaled before the first output byte.
        val expectedName = savedDisplayName ?: finalDisplayName
        return documentUri.toString().takeIf { actualName == expectedName }
    }

    override fun displayName(locator: String): String? = try {
        if (locator.startsWith("content://")) {
            val uri = Uri.parse(locator)
            if (uri.authority == RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY) {
                queryDocumentInfo(uri)?.first
            } else if (uri.authority == "media") {
                contentResolver.query(
                    uri,
                    arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { if (it.moveToFirst()) it.getString(0) else null }
            } else null
        } else {
            File(locator).name
        }
    } catch (_: Exception) {
        null
    }

    private fun safeProviderDisplayName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            '/' !in name && '\\' !in name && name.none { it.code < 0x20 }

    private fun queryDocumentInfo(uri: Uri): Pair<String, Int>? = try {
        contentResolver.query(
            uri,
            arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val name = cursor.getString(0) ?: return@use null
            name to (if (cursor.isNull(1)) 0 else cursor.getInt(1))
        }
    } catch (_: Exception) {
        null
    }

    private fun isChildOf(resolver: ContentResolver, parent: Uri, child: Uri): Boolean = try {
        DocumentsContract.isChildDocument(resolver, parent, child)
    } catch (_: Exception) {
        false
    }

    override fun delete(locator: String): Boolean = try {
        if (locator.startsWith("content://")) {
            val uri = Uri.parse(locator)
            if (uri.authority != "media" &&
                uri.authority != RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY
            ) return false
            contentResolver.delete(uri, null, null) > 0
        } else if (locator.startsWith("/")) {
            File(locator).delete()
        } else {
            false
        }
    } catch (_: Exception) {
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
