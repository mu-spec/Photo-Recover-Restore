package app.photorecovery.photo_recovery.engine.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.sources.ContainerByteSources
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.sources.LimitingInputStream
import app.photorecovery.photo_recovery.engine.validation.ZipLimits
import app.photorecovery.photo_recovery.engine.validation.ZipPackageReader
import app.photorecovery.photo_recovery.engine.validation.mediaContentOpener
import app.photorecovery.photo_recovery.engine.validation.ImageSampling
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import app.photorecovery.photo_recovery.engine.coordinator.PerformanceMetrics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Genuine preview outcome for one candidate. When [available] is false the
 * reason is honest ([reasonCode] is machine-readable, never a path) and no
 * substitute image is ever fabricated.
 */
data class PreviewOutcome(
    val candidateId: String,
    val available: Boolean,
    val filePath: String? = null,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val reasonCode: String? = null,
)

interface CandidatePreviewGenerator {
    suspend fun generate(candidate: RecoveryCandidate, maxWidthPx: Int): PreviewOutcome
}

/**
 * Production preview generator (Phase 2): decodes the candidate's real
 * bytes through authorised ContentResolver access, applies EXIF
 * orientation, samples down to the requested bound, and writes a JPEG
 * into app-private cache. Results are cached per (candidate, width),
 * concurrent requests for the same key coalesce onto a single
 * generation (Phase 9 §19), simultaneous generations are bounded, and
 * the cache directory is pruned to a bounded size. All work runs on
 * the injected IO dispatcher.
 */
class AndroidCandidatePreviewGenerator(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CandidatePreviewGenerator {

    private val appContext: Context = context.applicationContext

    /**
     * Phase 9 (§19) in-flight generations by cache-file key. The first
     * caller owns generation; concurrent same-key callers await its
     * deferred result instead of queueing and redundantly re-checking.
     * Entries exist only for the duration of a generation (no unbounded
     * lock-map growth). Previews stay strictly on-demand: nothing here
     * pre-generates for off-screen candidates.
     */
    private val inFlight =
        ConcurrentHashMap<String, CompletableDeferred<PreviewOutcome>>()

    /** Bounds simultaneous decodes so rapid list scrolling cannot storm
     * CPU/IO/memory with preview work (§19/§20). */
    private val generationSemaphore = Semaphore(MAX_CONCURRENT_GENERATIONS)

    override suspend fun generate(
        candidate: RecoveryCandidate,
        maxWidthPx: Int,
    ): PreviewOutcome = withContext(ioDispatcher) {
        val target = maxWidthPx.coerceIn(MIN_WIDTH_PX, MAX_WIDTH_PX)
        // Phase 4: embedded candidates carry no locator of their own —
        // the host locator plus the validated byte range is the locator.
        val embedded = candidate.locatorKind == LocatorKind.EMBEDDED_IN_CONTAINER
        val locator = (if (embedded) {
            candidate.hostLocatorUri
        } else {
            candidate.locatorUri
        }) ?: return@withContext PreviewOutcome(
            candidateId = candidate.candidateId,
            available = false,
            reasonCode = REASON_NO_LOCATOR,
        )
        val dir = File(appContext.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val file = File(dir, fileNameFor(candidate.candidateId, target))
        val key = file.absolutePath
        // Phase 9 (§19): coalesce concurrent same-key requests onto one
        // generation. The owner generates (under the bounded-concurrency
        // semaphore); waiters await its outcome. If the owner is
        // cancelled, a still-active waiter retries as the next owner
        // (bounded), so one caller's cancellation never fails another's
        // preview. A cancelled waiter simply stops waiting.
        PerformanceMetrics.increment("preview_requests")
        val startedNs = System.nanoTime()
        var coalesceRetries = 0
        var finalOutcome: PreviewOutcome? = null
        while (finalOutcome == null) {
            val mine = CompletableDeferred<PreviewOutcome>()
            val existing = inFlight.putIfAbsent(key, mine)
            if (existing != null) {
                PerformanceMetrics.increment("preview_coalesced")
                try {
                    return@withContext existing.await()
                } catch (e: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw e
                    if (++coalesceRetries > MAX_COALESCE_RETRIES) {
                        finalOutcome = unavailable(
                            candidate.candidateId, REASON_IO_ERROR,
                        )
                    }
                    continue
                }
            }
            try {
                val generated = generationSemaphore.withPermit {
                    app.photorecovery.photo_recovery.engine.RecoveryResourceBudget.withPermit {
                        // Phase 5A: documents/archives preview from their own
                        // bytes through the document preview lane (PDF page
                        // render, text excerpt, package text, archive
                        // listing) — never through the bitmap cache checks.
                        if (!embedded && (candidate.category == FileCategory.DOCUMENT ||
                                candidate.category == FileCategory.ARCHIVE)
                        ) {
                            produceDocumentPreview(candidate, locator, target, dir)
                        } else if (embedded) {
                            // Embedded candidates always revalidate segment
                            // integrity below; a cached file from an earlier
                            // byte state of the container is never served.
                            producePreview(candidate, locator, target, file, dir)
                        } else {
                            existingPreview(candidate.candidateId, file)
                                ?: producePreview(candidate, locator, target, file, dir)
                        }
                    }
                }
                mine.complete(generated)
                PerformanceMetrics.recordDurationMs(
                    "preview_ms", System.nanoTime() - startedNs,
                )
                finalOutcome = generated
            } catch (e: CancellationException) {
                mine.cancel(e)
                throw e
            } catch (e: Exception) {
                val failure = unavailable(candidate.candidateId, REASON_IO_ERROR)
                mine.complete(failure)
                finalOutcome = failure
            } finally {
                inFlight.remove(key, mine)
            }
        }
        finalOutcome ?: unavailable(candidate.candidateId, REASON_IO_ERROR)
    }

    private fun existingPreview(candidateId: String, file: File): PreviewOutcome? {
        if (!file.exists() || file.length() <= 0L) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        file.inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0) {
            file.delete()
            return null
        }
        return PreviewOutcome(
            candidateId = candidateId,
            available = true,
            filePath = file.absolutePath,
            widthPx = width,
            heightPx = height,
        )
    }

    private fun producePreview(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        file: File,
        dir: File,
    ): PreviewOutcome {
        val candidateId = candidate.candidateId
        val uri = try {
            Uri.parse(locatorUri)
        } catch (e: Exception) {
            return unavailable(candidateId, REASON_IO_ERROR)
        }

        // Phase 3: FILE_PATH candidates carry raw paths, which the
        // ContentResolver cannot open. Open those from the filesystem;
        // media/SAF locators keep the resolver path. Either way the
        // preview is always decoded from the candidate's own bytes.
        val embedded = candidate.locatorKind == LocatorKind.EMBEDDED_IN_CONTAINER

        // Phase 4 integrity gate: reopen the host, stream exactly the
        // validated byte range, and compare its SHA-256 with the
        // candidate's. Deleted containers, revoked grants, ejected
        // storage and changed bytes all fail closed here — a preview is
        // never produced from bytes that are not the validated segment.
        if (embedded && !verifySegmentIntegrity(candidate)) {
            return unavailable(candidateId, REASON_SEGMENT_CHANGED)
        }

        // Phase 4A category dispatch: video previews are genuinely
        // decoded sampled frames (lazy — only ever produced here, when
        // the UI asks); audio has no still preview (playback is offered
        // in the details sheet instead). Never a substitute image.
        if (!embedded && candidate.category == FileCategory.VIDEO) {
            return produceVideoFrame(candidate, locatorUri, targetWidthPx, file, dir)
        }
        if (candidate.category == FileCategory.AUDIO) {
            return unavailable(candidateId, REASON_UNSUPPORTED_FORMAT)
        }

        fun openStream(): InputStream? = when {
            embedded -> openEmbeddedSegment(candidate)
            candidate.locatorKind == LocatorKind.FILE_PATH ->
                runCatching { File(locatorUri).inputStream() }.getOrNull()

            else -> runCatching {
                appContext.contentResolver.openInputStream(uri)
            }.getOrNull()
        }

        // Pass 1: bounds only (no allocation of pixel data).
        var boundsWidth = 0
        var boundsHeight = 0
        try {
            openStream()?.use { input ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, options)
                boundsWidth = options.outWidth
                boundsHeight = options.outHeight
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return unavailable(candidateId, REASON_IO_ERROR)
        }
        if (boundsWidth <= 0 || boundsHeight <= 0) {
            return unavailable(candidateId, REASON_UNSUPPORTED_FORMAT)
        }

        // EXIF orientation from a separate stream (reading it consumes one).
        val orientation = try {
            openStream()?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val sampleSize = ImageSampling.sampleSize(boundsWidth, boundsHeight, targetWidthPx)
        var bitmap: Bitmap? = null
        try {
            openStream()?.use { input ->
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                bitmap = BitmapFactory.decodeStream(input, null, options)
            }
            if (bitmap == null && Build.VERSION.SDK_INT >= 28 && !embedded) {
                // The ImageDecoder fallback decodes a whole source; it is
                // never valid for an embedded byte range.
                bitmap = decodeViaImageDecoder(
                    uri, boundsWidth, boundsHeight, targetWidthPx,
                    filePath = if (candidate.locatorKind == LocatorKind.FILE_PATH) {
                        File(locatorUri)
                    } else {
                        null
                    },
                )
            }
        } catch (e: OutOfMemoryError) {
            return unavailable(candidateId, REASON_OUT_OF_MEMORY)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return unavailable(candidateId, REASON_IO_ERROR)
        }
        val decoded = bitmap ?: return unavailable(candidateId, REASON_DECODE_FAILED)

        val oriented = applyOrientation(decoded, orientation)
        return try {
            file.outputStream().use { out ->
                if (!oriented.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                    file.delete()
                    return unavailable(candidateId, REASON_DECODE_FAILED)
                }
            }
            pruneCache(dir)
            PreviewOutcome(
                candidateId = candidateId,
                available = true,
                filePath = file.absolutePath,
                widthPx = oriented.width,
                heightPx = oriented.height,
            )
        } catch (e: CancellationException) {
            file.delete()
            throw e
        } catch (e: Exception) {
            file.delete()
            unavailable(candidateId, REASON_IO_ERROR)
        } finally {
            if (oriented !== decoded) oriented.recycle()
            decoded.recycle()
        }
    }

    /**
     * Phase 4A video preview: one bounded sampled frame decoded from the
     * candidate's own bytes via [MediaMetadataRetriever], rotation
     * applied, scaled to the requested width, cached as JPEG like photo
     * previews. Lazy (only on demand), bounded (single frame + one
     * scaled copy), and honest: any failure is unavailable with a
     * machine-readable reason — never a poster/stock substitute.
     */
    private fun produceVideoFrame(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        file: File,
        dir: File,
    ): PreviewOutcome {
        val candidateId = candidate.candidateId
        val retriever = MediaMetadataRetriever()
        var frame: Bitmap? = null
        var oriented: Bitmap? = null
        return try {
            if (locatorUri.startsWith("content://")) {
                retriever.setDataSource(appContext, Uri.parse(locatorUri))
            } else {
                val path = if (locatorUri.startsWith("file://")) {
                    Uri.parse(locatorUri).path
                } else {
                    locatorUri
                }
                retriever.setDataSource(path)
            }
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val durationMs = candidate.durationMs
            val timeUs = when (durationMs) {
                null -> 0L
                else -> (durationMs / 10).coerceIn(0L, 1_000L) * 1000L
            }
            frame = retriever.getFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.getFrameAtTime(timeUs)
            val decoded = frame ?: return unavailable(candidateId, REASON_DECODE_FAILED)
            if (decoded.width <= 0 || decoded.height <= 0) {
                return unavailable(candidateId, REASON_DECODE_FAILED)
            }
            val swapDims = rotation == 90 || rotation == 270
            val orientedWidth = if (swapDims) decoded.height else decoded.width
            val scale = if (orientedWidth > targetWidthPx) {
                targetWidthPx.toFloat() / orientedWidth.toFloat()
            } else {
                1f
            }
            val matrix = Matrix()
            if (rotation != 0) matrix.postRotate(rotation.toFloat())
            if (scale != 1f) matrix.postScale(scale, scale)
            oriented = if (rotation == 0 && scale == 1f) {
                decoded
            } else {
                Bitmap.createBitmap(
                    decoded, 0, 0, decoded.width, decoded.height, matrix, true,
                )
            }
            val out = oriented ?: return unavailable(candidateId, REASON_DECODE_FAILED)
            file.outputStream().use { stream ->
                if (!out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)) {
                    file.delete()
                    return unavailable(candidateId, REASON_DECODE_FAILED)
                }
            }
            pruneCache(dir)
            PreviewOutcome(
                candidateId = candidateId,
                available = true,
                filePath = file.absolutePath,
                widthPx = out.width,
                heightPx = out.height,
            )
        } catch (e: CancellationException) {
            file.delete()
            throw e
        } catch (e: OutOfMemoryError) {
            file.delete()
            unavailable(candidateId, REASON_OUT_OF_MEMORY)
        } catch (e: Exception) {
            file.delete()
            unavailable(candidateId, REASON_IO_ERROR)
        } finally {
            try {
                if (oriented != null && oriented !== frame) oriented?.recycle()
                frame?.recycle()
            } catch (e: Exception) {
                // Already recycled.
            }
            try {
                retriever.release()
            } catch (e: Exception) {
                // Best-effort release only.
            }
        }
    }

    /**
     * Opens exactly the candidate's byte range of its host container:
     * content URIs (MediaStore/SAF) via the resolver, raw paths via the
     * filesystem. Returns null when the host is gone or unreadable.
     */
    private fun openEmbeddedSegment(candidate: RecoveryCandidate): InputStream? {
        val host = candidate.hostLocatorUri ?: return null
        val offset = candidate.containerOffset ?: return null
        val length = candidate.containerLength ?: return null
        if (length <= 0L || offset < 0L) return null
        val raw: InputStream = try {
            if (host.startsWith("content://")) {
                appContext.contentResolver.openInputStream(Uri.parse(host))
            } else {
                File(host).inputStream()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        val buffered = BufferedInputStream(raw, 64 * 1024)
        ContainerByteSources.skipFully(buffered, offset)
        return LimitingInputStream(buffered, length)
    }

    /**
     * Streams the candidate's segment and compares its SHA-256 (and exact
     * length) with the validated values. Any failure — missing host,
     * short read, hash mismatch — returns false.
     */
    private fun verifySegmentIntegrity(candidate: RecoveryCandidate): Boolean {
        val expectedLength = candidate.containerLength ?: return false
        val expectedSha = candidate.sha256 ?: return false
        val stream = openEmbeddedSegment(candidate) ?: return false
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                digest.update(buffer, 0, read)
                total += read
                if (total > expectedLength) break
            }
            total == expectedLength &&
                digest.digest().joinToString("") { "%02x".format(it) } == expectedSha
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        } finally {
            try {
                stream.close()
            } catch (e: Exception) {
                // Best-effort close only.
            }
        }
    }

    private fun decodeViaImageDecoder(
        uri: Uri,
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidthPx: Int,
        filePath: File? = null,
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < 28) return null
        val longest = maxOf(sourceWidth, sourceHeight)
        val scale = if (longest > targetWidthPx) {
            targetWidthPx.toFloat() / longest.toFloat()
        } else {
            1f
        }
        val targetW = maxOf(1, (sourceWidth * scale).toInt())
        val targetH = maxOf(1, (sourceHeight * scale).toInt())
        return try {
            val source = if (filePath != null) {
                ImageDecoder.createSource(filePath)
            } else {
                ImageDecoder.createSource(appContext.contentResolver, uri)
            }
            ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(targetW, targetH)
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Phase 5A document/archive previews from the candidate's own bytes:
     * PDF first-page render (bounded), text/CSV/RTF excerpts (bounded,
     * decoded as text, never interpreted as markup), OOXML/ODF package
     * text extraction (tags stripped, nothing executed), and ZIP member
     * listings (names stored as text data — never used as paths).
     * Encrypted or unreadable sources fail honestly with a reason code.
     */
    private fun produceDocumentPreview(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        dir: File,
    ): PreviewOutcome {
        val candidateId = candidate.candidateId
        if (candidate.encrypted) return unavailable(candidateId, REASON_ENCRYPTED)
        return try {
            when (candidate.fileFormat) {
                FileFormat.PDF -> producePdfPage(candidate, locatorUri, targetWidthPx, dir)
                FileFormat.TXT, FileFormat.CSV, FileFormat.RTF ->
                    produceTextExcerpt(candidate, locatorUri, targetWidthPx, dir)

                FileFormat.DOCX, FileFormat.XLSX, FileFormat.PPTX,
                FileFormat.ODT, FileFormat.ODS, FileFormat.ODP ->
                    producePackageText(candidate, locatorUri, targetWidthPx, dir)

                FileFormat.ZIP -> produceArchiveListing(candidate, locatorUri, targetWidthPx, dir)
                else -> unavailable(candidateId, REASON_METADATA_ONLY)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            unavailable(candidateId, REASON_IO_ERROR)
        }
    }

    private fun producePdfPage(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        dir: File,
    ): PreviewOutcome {
        val candidateId = candidate.candidateId
        val file = File(dir, fileNameFor(candidateId, targetWidthPx))
        val pfd = try {
            when {
                candidate.locatorKind == LocatorKind.FILE_PATH ->
                    ParcelFileDescriptor.open(File(locatorUri), ParcelFileDescriptor.MODE_READ_ONLY)

                locatorUri.startsWith("file://") -> {
                    val path = Uri.parse(locatorUri).path
                        ?: return unavailable(candidateId, REASON_IO_ERROR)
                    ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
                }

                else -> appContext.contentResolver.openFileDescriptor(
                    Uri.parse(locatorUri), "r",
                ) ?: return unavailable(candidateId, REASON_IO_ERROR)
            }
        } catch (e: Exception) {
            return unavailable(candidateId, REASON_IO_ERROR)
        }
        return try {
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount < 1) {
                    return@use unavailable(candidateId, REASON_DECODE_FAILED)
                }
                renderer.openPage(0).use { page ->
                    val scale = minOf(
                        1f,
                        targetWidthPx.toFloat() / maxOf(1, page.width).toFloat(),
                    )
                    val w = maxOf(1, (page.width * scale).toInt())
                    val h = maxOf(1, (page.height * scale).toInt())
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(0xFFFFFFFF.toInt())
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val written = file.outputStream().use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                        }
                        if (!written) {
                            file.delete()
                            return@use unavailable(candidateId, REASON_DECODE_FAILED)
                        }
                        pruneCache(dir)
                        PreviewOutcome(
                            candidateId = candidateId,
                            available = true,
                            filePath = file.absolutePath,
                            widthPx = w,
                            heightPx = h,
                        )
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        } catch (e: SecurityException) {
            unavailable(candidateId, REASON_ENCRYPTED)
        } catch (e: Exception) {
            if (e.message?.contains("ncrypt") == true) {
                unavailable(candidateId, REASON_ENCRYPTED)
            } else {
                unavailable(candidateId, REASON_IO_ERROR)
            }
        }
    }

    private fun produceTextExcerpt(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        dir: File,
    ): PreviewOutcome {
        val file = textFileFor(candidate.candidateId, targetWidthPx, dir)
        existingTextPreview(candidate.candidateId, file)?.let { return it }
        val bytes = openBoundedBytes(locatorUri, TEXT_READ_CAP_BYTES)
            ?: return unavailable(candidate.candidateId, REASON_IO_ERROR)
        var text = decodePreviewText(bytes)
        if (candidate.fileFormat == FileFormat.RTF) text = stripRtf(text)
        return writeTextPreview(candidate.candidateId, file, dir, text.take(MAX_TEXT_CHARS))
    }

    private fun producePackageText(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        dir: File,
    ): PreviewOutcome {
        val file = textFileFor(candidate.candidateId, targetWidthPx, dir)
        existingTextPreview(candidate.candidateId, file)?.let { return it }
        val reader = ZipPackageReader(mediaContentOpener(appContext))
        val info = try {
            reader.inspect(locatorUri, candidate.sizeBytes)
        } catch (e: Exception) {
            return unavailable(candidate.candidateId, REASON_IO_ERROR)
        }
        val partName = when (candidate.fileFormat) {
            FileFormat.DOCX -> "word/document.xml"
            FileFormat.XLSX -> "xl/workbook.xml"
            FileFormat.PPTX -> "ppt/presentation.xml"
            FileFormat.ODT, FileFormat.ODS, FileFormat.ODP -> "content.xml"
            else -> return unavailable(candidate.candidateId, REASON_METADATA_ONLY)
        }
        val entry = info.entryNamed(partName)
            ?: return unavailable(candidate.candidateId, REASON_METADATA_ONLY)
        val xmlBytes = reader.readEntryBytes(locatorUri, entry, PACKAGE_TEXT_CAP_BYTES)
            ?: return unavailable(candidate.candidateId, REASON_DECODE_FAILED)
        val xml = String(xmlBytes, Charsets.UTF_8)
        val text = xml
            .replace(Regex("<[^>]*>"), " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (text.isBlank()) return unavailable(candidate.candidateId, REASON_METADATA_ONLY)
        return writeTextPreview(candidate.candidateId, file, dir, text.take(MAX_TEXT_CHARS))
    }

    private fun produceArchiveListing(
        candidate: RecoveryCandidate,
        locatorUri: String,
        targetWidthPx: Int,
        dir: File,
    ): PreviewOutcome {
        val file = textFileFor(candidate.candidateId, targetWidthPx, dir)
        existingTextPreview(candidate.candidateId, file)?.let { return it }
        val reader = ZipPackageReader(mediaContentOpener(appContext))
        val info = try {
            reader.inspect(locatorUri, candidate.sizeBytes)
        } catch (e: Exception) {
            return unavailable(candidate.candidateId, REASON_IO_ERROR)
        }
        val total = info.entries.sumOf { it.uncompressedSize }
        val builder = StringBuilder()
        builder.append("entries=").append(info.entries.size)
            .append(" totalUncompressed=").append(total)
            .append(" encrypted=").append(info.encryptedAny).append('\n')
        for (entry in info.entries.take(MAX_LISTING_ENTRIES)) {
            // Names are data: control characters are flattened so the
            // listing can never masquerade as markup or instructions.
            val safeName = entry.name
                .replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
            val method = when (entry.method) {
                0 -> "stored"
                8 -> "deflate"
                else -> "method-" + entry.method
            }
            builder.append(safeName).append('\t').append(entry.uncompressedSize)
                .append('\t').append(method)
            if (entry.encrypted) builder.append("\tencrypted")
            builder.append('\n')
        }
        if (info.entries.size > MAX_LISTING_ENTRIES) {
            builder.append("… ").append(info.entries.size - MAX_LISTING_ENTRIES)
                .append(" more entries not listed\n")
        }
        return writeTextPreview(candidate.candidateId, file, dir, builder.toString())
    }

    private fun writeTextPreview(
        candidateId: String,
        file: File,
        dir: File,
        text: String,
    ): PreviewOutcome {
        if (text.isBlank()) return unavailable(candidateId, REASON_METADATA_ONLY)
        file.outputStream().use { it.write(text.toByteArray(Charsets.UTF_8)) }
        pruneCache(dir)
        return PreviewOutcome(
            candidateId = candidateId,
            available = true,
            filePath = file.absolutePath,
        )
    }

    private fun existingTextPreview(candidateId: String, file: File): PreviewOutcome? =
        if (file.exists() && file.length() > 0) {
            PreviewOutcome(candidateId = candidateId, available = true, filePath = file.absolutePath)
        } else {
            null
        }

    private fun openBoundedBytes(locatorUri: String, maxBytes: Int): ByteArray? {
        val stream: InputStream = when {
            locatorUri.startsWith("content://") -> runCatching {
                appContext.contentResolver.openInputStream(Uri.parse(locatorUri))
            }.getOrNull()

            locatorUri.startsWith("file://") -> runCatching {
                File(Uri.parse(locatorUri).path ?: return null).inputStream()
            }.getOrNull()

            else -> runCatching { File(locatorUri).inputStream() }.getOrNull()
        } ?: return null
        return stream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var left = maxBytes
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, left))
                if (n < 0) break
                if (n == 0) continue
                out.write(buffer, 0, n)
                left -= n
            }
            out.toByteArray()
        }
    }

    private fun decodePreviewText(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, Charsets.UTF_16BE)
        }
        return try {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (e: Exception) {
            String(bytes, Charsets.ISO_8859_1)
        }
    }

    /** Bounded RTF flattening for preview only (never executed). */
    private fun stripRtf(rtf: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < rtf.length && out.length < MAX_TEXT_CHARS * 2) {
            val c = rtf[i]
            when {
                c == '\\' && i + 1 < rtf.length -> {
                    var j = i + 1
                    if (rtf[j].isLetter()) {
                        while (j < rtf.length && rtf[j].isLetter()) j++
                        if (j < rtf.length && (rtf[j] == '-' || rtf[j].isDigit())) {
                            if (rtf[j] == '-') j++
                            while (j < rtf.length && rtf[j].isDigit()) j++
                        }
                        if (j < rtf.length && rtf[j] == ' ') j++
                        i = j
                    } else {
                        // Escaped literal (\, \{, \}) or \'hh hex char.
                        if (rtf[j] == '\'' && j + 2 < rtf.length) {
                            val hex = rtf.substring(j + 1, j + 3)
                            val code = hex.toIntOrNull(16)
                            if (code != null) out.append(code.toChar())
                            i = j + 3
                        } else {
                            out.append(rtf[j])
                            i = j + 1
                        }
                    }
                }

                c == '{' || c == '}' -> i++
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun textFileFor(candidateId: String, targetWidthPx: Int, dir: File): File {
        val safe = candidateId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(dir, "preview_" + safe + "_" + targetWidthPx + ".txt")
    }

    private fun applyOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return source
        }
        val rotated = Bitmap.createBitmap(
            source, 0, 0, source.width, source.height, matrix, true,
        )
        return rotated
    }

    private fun pruneCache(dir: File) {
        try {
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            val excess = files.size - MAX_CACHED_FILES
            if (excess <= 0) return
            files.sortedBy { it.lastModified() }
                .take(excess)
                .forEach { it.delete() }
        } catch (e: Exception) {
            // Best-effort pruning only.
        }
    }

    private fun unavailable(candidateId: String, reasonCode: String): PreviewOutcome =
        PreviewOutcome(candidateId = candidateId, available = false, reasonCode = reasonCode)

    companion object {
        const val MIN_WIDTH_PX = 96
        const val MAX_WIDTH_PX = 1024
        private const val CACHE_DIR_NAME = "candidate_previews"
        private const val JPEG_QUALITY = 85
        private const val MAX_CACHED_FILES = 150
        /** Phase 9 (§19): simultaneous preview generations. */
        const val MAX_CONCURRENT_GENERATIONS = 3
        /** Phase 9 (§19): waiter retries after an owner cancellation. */
        private const val MAX_COALESCE_RETRIES = 3

        private const val REASON_NO_LOCATOR = "no_locator"
        private const val REASON_IO_ERROR = "io_error"
        private const val REASON_UNSUPPORTED_FORMAT = "unsupported_format"
        private const val REASON_DECODE_FAILED = "decode_failed"
        private const val REASON_SEGMENT_CHANGED = "segment_changed"
        private const val REASON_OUT_OF_MEMORY = "insufficient_memory"
        const val REASON_ENCRYPTED = "encrypted"
        const val REASON_METADATA_ONLY = "metadata_only"
        private const val TEXT_READ_CAP_BYTES = 256 * 1024
        private const val PACKAGE_TEXT_CAP_BYTES = 2L * 1024L * 1024L
        private const val MAX_TEXT_CHARS = 8000
        private const val MAX_LISTING_ENTRIES = 512

        /** Cache-safe file name (candidate ids are never used as raw paths). */
        fun fileNameFor(candidateId: String, targetWidthPx: Int): String {
            val safe = candidateId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "preview_" + safe + "_" + targetWidthPx + ".jpg"
        }
    }
}
