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
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Verified byte-copy restoration (Phase 8, §5–§8, §10–§17).
 *
 * One pipeline serves surviving-file copies, SAF copies, cache/thumbnail
 * copies, Files-trash copy-recovery and embedded byte-range extraction:
 *
 *  PREPARING -> VERIFYING_SOURCE -> COPYING -> VERIFYING_DESTINATION ->
 *  PUBLISHING -> COMPLETED (or FAILED / CANCELLED).
 *
 * Integrity is exact and independent:
 *  - the source is streamed once (twice only for embedded ranges, whose
 *    pre-extraction re-verification the spec requires) while its SHA-256
 *    and length are measured — whole files are never loaded into memory;
 *  - when the candidate carries a verified scan-time hash, the streamed
 *    source hash must equal-or-fail (SOURCE_CHANGED) — same-name /
 *    different-bytes candidates fail truthfully, never silently copy;
 *  - the destination is then RE-READ from its published locator and
 *    hashed independently; only matching source/destination hashes and
 *    lengths (plus a category-validator re-check when one exists) may
 *    reach COMPLETED. A pre-write buffer hash is never reported as
 *    destination verification.
 *
 * Deferred hashing (T-34): candidates without a scan-time hash are
 * anchored by the restoration-time source stream hash; the result
 * distinguishes that restoration-time identity from any earlier
 * verified discovery hash (reported VERIFIED only when the destination
 * re-read matches the source stream actually copied).
 *
 * Failures and cancellation delete ONLY the destination this operation
 * created (owned output). Sources are never modified or deleted.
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
) {

    suspend fun restore(
        candidate: RecoveryCandidate,
        kind: RestorationHandlerKind,
    ): RestoreItemResult = withContext(ioDispatcher) {
        restoreInternal(candidate, kind)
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

        var handle: DestinationHandle? = null
        val extension = RestoreFileNaming.extensionFor(candidate)
        val spec = DestinationSpec(
            displayName = RestoreFileNaming.displayNameFor(candidate, extension),
            mimeType = candidate.mimeType,
            relativePath = RestoreFileNaming.relativePathFor(candidate.category),
        )

        try {
            // ---- PREPARING: space pre-check (free-space estimates are
            // advisory only; write failures below stay authoritative). ----
            onStage(candidate.candidateId, RestorationStage.PREPARING)
            val expectedBytes = candidate.sizeBytes ?: candidate.containerLength
            val freeBytes = try {
                destinationWriter.freeBytesFor(candidate.category)
            } catch (e: Exception) {
                null
            }
            if (freeBytes != null && expectedBytes != null && freeBytes < expectedBytes) {
                return failed(candidate, method, FailureReason.INSUFFICIENT_SPACE)
            }

            // ---- VERIFYING_SOURCE / COPYING ----
            onStage(candidate.candidateId, RestorationStage.VERIFYING_SOURCE)
            var sourceSha: String? = null
            var sourceLength = 0L

            if (embedded) {
                // Re-verify the exact range BEFORE writing anything: host
                // must still yield the validated bytes at the validated
                // offset with the validated SHA-256 (§7). Any drift fails
                // safely with no output created.
                val offset = requireNotNull(candidate.containerOffset)
                val length = requireNotNull(candidate.containerLength)
                val pre = hashRange(sourceLocator, offset, length)
                    ?: return failed(
                        candidate, method, FailureReason.SOURCE_CHANGED,
                        HashVerificationState.MISMATCH,
                    )
                val expectedSha = candidate.sha256
                if (expectedSha != null && pre.sha256Hex != expectedSha) {
                    return failed(
                        candidate, method, FailureReason.SOURCE_CHANGED,
                        HashVerificationState.MISMATCH,
                    )
                }
                sourceSha = pre.sha256Hex
                sourceLength = pre.total
            }

            onStage(candidate.candidateId, RestorationStage.COPYING)
            handle = try {
                destinationWriter.create(spec)
            } catch (e: SecurityException) {
                return failed(candidate, method, FailureReason.PERMISSION_DENIED)
            } catch (e: IOException) {
                return failed(candidate, method, FailureReason.DESTINATION_UNAVAILABLE)
            } ?: return failed(candidate, method, FailureReason.DESTINATION_UNAVAILABLE)

            val written = streamSourceToDestination(
                candidate = candidate,
                embedded = embedded,
                sourceLocator = sourceLocator,
                output = handle.openOutput(),
            )
            sourceSha = written.sha256Hex
            sourceLength = written.total

            // Source identity checks against scan-time evidence.
            if (expectedBytes != null && written.total != expectedBytes) {
                cleanup(handle); handle = null
                return failed(
                    candidate, method, FailureReason.SOURCE_CHANGED,
                    HashVerificationState.MISMATCH, bytes = written.total,
                )
            }
            val scanSha = candidate.sha256
            if (scanSha != null && written.sha256Hex != scanSha) {
                cleanup(handle); handle = null
                return failed(
                    candidate, method, FailureReason.SOURCE_CHANGED,
                    HashVerificationState.MISMATCH, bytes = written.total,
                )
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
                cleanup(handle); handle = null
                return failed(
                    candidate, method, FailureReason.INTEGRITY_VERIFICATION_FAILED,
                    HashVerificationState.MISMATCH, bytes = written.total,
                )
            }
            val validator = contentValidators(candidate.category)
            if (validator != null) {
                val destValidation = try {
                    validator.validate(handle.uri)
                } catch (e: Exception) {
                    null
                }
                if (destValidation == null || !destValidation.isValid) {
                    cleanup(handle); handle = null
                    return failed(
                        candidate, method, FailureReason.INTEGRITY_VERIFICATION_FAILED,
                        HashVerificationState.NOT_AVAILABLE, bytes = written.total,
                    )
                }
            }

            // ---- PUBLISHING -> COMPLETED ----
            onStage(candidate.candidateId, RestorationStage.PUBLISHING)
            handle.publish()

            onStage(candidate.candidateId, RestorationStage.COMPLETED)
            return RestoreItemResult(
                candidateId = candidate.candidateId,
                status = RestorationStatus.RESTORED,
                failureReason = FailureReason.NONE,
                destinationUri = handle.uri,
                hashVerificationState = HashVerificationState.VERIFIED,
                restorationMethod = method,
                stage = RestorationStage.COMPLETED,
                bytesTransferred = written.total,
            )
        } catch (e: CancellationException) {
            handle?.let { cleanup(it) }
            onStage(candidate.candidateId, RestorationStage.CANCELLED)
            throw e
        } catch (e: SecurityException) {
            handle?.let { cleanup(it) }
            return failed(candidate, method, FailureReason.PERMISSION_DENIED)
        } catch (e: IOException) {
            handle?.let { cleanup(it) }
            return failed(candidate, method, FailureReason.IO_ERROR)
        }
    }

    private data class Streamed(val sha256Hex: String, val total: Long)

    /**
     * Streams the source (whole artifact, or exactly the embedded range)
     * to [output] while hashing. Bounded buffer; never holds the file.
     */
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
            // Host shrank under us: the validated range no longer exists.
            throw IOException("embedded_range_truncated")
        }
        return Streamed(digest.digest().toHex(), total)
    }

    /** Hashes exactly [length] bytes at [offset]; null when the host
     * cannot supply the full validated range. */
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

    private fun hashStream(input: InputStream?): Streamed? {
        if (input == null) return null
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        input.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
                total += read.toLong()
            }
        }
        return Streamed(digest.digest().toHex(), total)
    }

    /** Skips exactly [count] bytes, falling back to read-and-discard. */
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

    private fun cleanup(handle: DestinationHandle) {
        try {
            if (!handle.delete()) onCleanupFailure()
        } catch (e: Exception) {
            onCleanupFailure()
        }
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

/** Where verified copies are written (Phase 8, §9). */
data class DestinationSpec(
    val displayName: String,
    val mimeType: String?,
    val relativePath: String,
)

/** One created-but-not-yet-published destination owned by a restore. */
interface DestinationHandle {
    /** Locator the destination opener can re-read (content URI or path). */
    val uri: String
    fun openOutput(): OutputStream
    /** Clears pending state / finalizes visibility after verification. */
    fun publish()
    /** Deletes ONLY this owned output. Returns false when it could not. */
    fun delete(): Boolean
}

/**
 * Creates collision-safe destinations. Creation itself is the atomic
 * claim (provider insert / createNewFile) — implementations must never
 * rely on a prior existence check alone (§10).
 */
interface RestoreDestinationWriter {
    /** Best-effort free bytes for the category's volume; null = unknown. */
    fun freeBytesFor(category: FileCategory): Long?

    /** Creates a pending destination, or null when unavailable. */
    @Throws(IOException::class, SecurityException::class)
    fun create(spec: DestinationSpec): DestinationHandle?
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

    fun relativePathFor(category: FileCategory): String = when (category) {
        FileCategory.PHOTO -> "Pictures/File Recovery"
        FileCategory.VIDEO -> "Movies/File Recovery"
        FileCategory.AUDIO -> "Music/File Recovery"
        FileCategory.DOCUMENT -> "Documents/File Recovery"
        FileCategory.ARCHIVE -> "Documents/File Recovery/Archives"
        FileCategory.OTHER -> "Documents/File Recovery"
    }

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
