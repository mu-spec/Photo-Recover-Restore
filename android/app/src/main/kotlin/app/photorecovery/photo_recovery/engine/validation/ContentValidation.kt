package app.photorecovery.photo_recovery.engine.validation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Genuine content validation for recovery candidates (Phase 2, §4).
 *
 * Every candidate the MediaStore trash source publishes has passed, in order:
 *  1. a streaming SHA-256/size pass over the real bytes (bounded memory —
 *     the stream is hashed in chunks, never held whole);
 *  2. structural header parsing ([ImageHeaderParser]);
 *  3. a sampled decode probe (bounded target size) whose measured
 *     dimensions govern the published facts.
 *
 * Deletion evidence lives on the candidate separately from this outcome:
 * a content failure here only means "not publishable as a photo", it can
 * never upgrade or erase evidence.
 */
data class ContentValidation(
    val status: ValidationStatus,
    val failureReason: FailureReason = FailureReason.NONE,
    val format: ImageFormat = ImageFormat.UNKNOWN,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val sizeBytes: Long = 0L,
    val sha256: String? = null,
) {
    val isValid: Boolean get() = status == ValidationStatus.VALID
}

fun interface CandidateContentValidator {
    fun validate(locatorUri: String): ContentValidation
}

/** Opens authorised content streams. Production uses the ContentResolver. */
fun interface ContentOpener {
    fun open(locatorUri: String): InputStream?
}

data class DecodeProbeResult(
    val success: Boolean,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    /** Normalised format from the decoder MIME type, when known. */
    val format: ImageFormat = ImageFormat.UNKNOWN,
)

fun interface DecodeProber {
    fun probe(
        locatorUri: String,
        header: ParsedHeader?,
    ): DecodeProbeResult
}

/** Power-of-two sampling so a decode probe never allocates a full-res bitmap. */
object ImageSampling {

    /** Largest sampled edge the decode probe will materialise. */
    const val PROBE_MAX_EDGE_PX = 512

    fun sampleSize(widthPx: Int, heightPx: Int, targetMaxEdgePx: Int = PROBE_MAX_EDGE_PX): Int {
        val longest = maxOf(widthPx, heightPx)
        if (longest <= targetMaxEdgePx) return 1
        var sample = 1
        while (longest / (sample * 2) >= targetMaxEdgePx) sample *= 2
        // One extra step down when the halved size still exceeds the target
        // by a wide margin keeps probe allocations tightly bounded.
        if (longest / sample > targetMaxEdgePx * 2) sample *= 2
        return sample
    }
}

data class HashedContent(
    val sizeBytes: Long,
    val sha256Hex: String,
    val headerBytes: ByteArray,
)

/** Streaming hash + bounded header capture (never holds the whole stream). */
object StreamHashing {

    private const val CHUNK_BYTES = 16 * 1024

    fun hashAndCaptureHeader(
        input: InputStream,
        headerCapBytes: Int = ImageHeaderParser.HEADER_CAPTURE_BYTES,
    ): HashedContent {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(CHUNK_BYTES)
        val header = java.io.ByteArrayOutputStream(minOf(headerCapBytes, CHUNK_BYTES * 4))
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            digest.update(buffer, 0, read)
            total += read
            val remaining = headerCapBytes - header.size()
            if (remaining > 0) {
                header.write(buffer, 0, minOf(read, remaining))
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return HashedContent(total, hex, header.toByteArray())
    }
}

/**
 * Resolver-backed validator. The [opener] and [prober] seams keep every
 * decision except the platform codecs JVM-testable with fakes.
 */
class ResolverCandidateContentValidator(
    private val opener: ContentOpener,
    private val prober: DecodeProber,
) : CandidateContentValidator {

    override fun validate(locatorUri: String): ContentValidation {
        val hashed = try {
            opener.open(locatorUri)?.use { StreamHashing.hashAndCaptureHeader(it) }
                ?: return ContentValidation(
                    ValidationStatus.INVALID_STRUCTURE,
                    FailureReason.IO_ERROR,
                )
        } catch (e: SecurityException) {
            return ContentValidation(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.PERMISSION_DENIED,
            )
        } catch (e: FileNotFoundException) {
            return ContentValidation(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.IO_ERROR,
            )
        } catch (e: Exception) {
            return ContentValidation(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.IO_ERROR,
            )
        }
        if (hashed.sizeBytes <= 0L) {
            return ContentValidation(
                ValidationStatus.TRUNCATED,
                FailureReason.INVALID_IMAGE,
                sizeBytes = 0L,
            )
        }
        val header = ImageHeaderParser.parse(hashed.headerBytes)
            ?: return ContentValidation(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.INVALID_IMAGE,
                sizeBytes = hashed.sizeBytes,
                sha256 = hashed.sha256Hex,
            )
        val probe = try {
            prober.probe(locatorUri, header)
        } catch (e: Exception) {
            DecodeProbeResult(success = false)
        }
        if (!probe.success) {
            return ContentValidation(
                ValidationStatus.DECODE_FAILED,
                FailureReason.DECODE_FAILED,
                format = header.format,
                sizeBytes = hashed.sizeBytes,
                sha256 = hashed.sha256Hex,
            )
        }
        val width = probe.widthPx ?: header.widthPx
        val height = probe.heightPx ?: header.heightPx
        if (width == null || height == null || width <= 0 || height <= 0) {
            return ContentValidation(
                ValidationStatus.DECODE_FAILED,
                FailureReason.DECODE_FAILED,
                format = header.format,
                sizeBytes = hashed.sizeBytes,
                sha256 = hashed.sha256Hex,
            )
        }
        // A decoder-reported format that contradicts the structural header
        // means the bytes are not what they claim to be: reject honestly.
        if (probe.format != ImageFormat.UNKNOWN &&
            header.format != ImageFormat.UNKNOWN &&
            probe.format != header.format
        ) {
            return ContentValidation(
                ValidationStatus.INVALID_STRUCTURE,
                FailureReason.INVALID_IMAGE,
                format = header.format,
                sizeBytes = hashed.sizeBytes,
                sha256 = hashed.sha256Hex,
            )
        }
        return ContentValidation(
            status = ValidationStatus.VALID,
            failureReason = FailureReason.NONE,
            format = if (header.format != ImageFormat.UNKNOWN) header.format else probe.format,
            widthPx = width,
            heightPx = height,
            sizeBytes = hashed.sizeBytes,
            sha256 = hashed.sha256Hex,
        )
    }
}

/** Production validator wired to the platform ContentResolver + codecs. */
class AndroidCandidateContentValidator(context: Context) :
    CandidateContentValidator by ResolverCandidateContentValidator(
        opener = ContentOpener { locatorUri ->
            context.applicationContext.contentResolver.openInputStream(Uri.parse(locatorUri))
        },
        prober = AndroidDecodeProber(
            opener = ContentOpener { locatorUri ->
                context.applicationContext.contentResolver.openInputStream(Uri.parse(locatorUri))
            },
            // Streaming ImageDecoder source over the authorized content
            // URI (invoked only from the API 28+ HEIF/AVIF branch): the
            // decoder reads through the provider with bounded memory
            // instead of copying whole files into a byte array (§15).
            streamingSource = { locatorUri ->
                try {
                    val uri = Uri.parse(locatorUri)
                    if (uri.scheme == "content") {
                        ImageDecoder.createSource(
                            context.applicationContext.contentResolver,
                            uri,
                        )
                    } else {
                        null
                    }
                } catch (e: Exception) {
                    null
                }
            },
        ),
    )

/** Conservative cap for the last-resort in-memory ImageDecoder
 * source (§15): a fixed limit alone is not memory safety on
 * low-memory devices, so the streaming URI/file source is preferred
 * and this copy path fails closed past 32 MiB rather than risking the
 * process on arbitrarily large allocations. */
private const val MAX_DECODER_SOURCE_BYTES = 32 * 1024 * 1024

/** Reads [input] fully but fails (null) past [maxBytes] instead of allocating without bound. */
private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) return null
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

/**
 * Sampled decode probe: bounds first (true dimensions + MIME), then a
 * power-of-two sampled decode capped at [ImageSampling.PROBE_MAX_EDGE_PX].
 * HEIF/AVIF fall back to [ImageDecoder] (API 28+) with header-listener
 * sampling when BitmapFactory cannot decode them. When no safe dimensions
 * are known, the probe fails closed instead of risking a full-res decode.
 */
class AndroidDecodeProber(
    private val opener: ContentOpener,
    /**
     * Optional streaming [ImageDecoder.Source] factory (authorized
     * content URI or file). Preferred over copying bytes into memory;
     * null falls back to the strictly bounded buffer path. Invoked
     * only from the API 28+ HEIF/AVIF branch.
     */
    private val streamingSource: ((String) -> ImageDecoder.Source?)? = null,
) : DecodeProber {

    override fun probe(locatorUri: String, header: ParsedHeader?): DecodeProbeResult {
        // Bounds pass.
        var boundsWidth = 0
        var boundsHeight = 0
        var mime: String? = null
        try {
            opener.open(locatorUri)?.use { input ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(input, null, options)
                boundsWidth = options.outWidth
                boundsHeight = options.outHeight
                mime = options.outMimeType
            }
        } catch (e: Exception) {
            // Fall through to header-guided sampled attempts below.
        }
        val mimeFormat = mimeTypeToFormat(mime)
        val knownWidth = if (boundsWidth > 0) boundsWidth else header?.widthPx
        val knownHeight = if (boundsHeight > 0) boundsHeight else header?.heightPx
        if (knownWidth == null || knownHeight == null || knownWidth <= 0 || knownHeight <= 0) {
            return DecodeProbeResult(success = false, format = mimeFormat)
        }
        val sampleSize = ImageSampling.sampleSize(knownWidth, knownHeight)

        // Sampled BitmapFactory decode.
        try {
            val decoded = opener.open(locatorUri)?.use { input ->
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeStream(input, null, options)
            }
            if (decoded != null) {
                val w = decoded.width
                val h = decoded.height
                decoded.recycle()
                if (w > 0 && h > 0) {
                    return DecodeProbeResult(
                        success = true,
                        widthPx = knownWidth,
                        heightPx = knownHeight,
                        format = mimeFormat,
                    )
                }
            }
        } catch (e: OutOfMemoryError) {
            return DecodeProbeResult(success = false, format = mimeFormat)
        } catch (e: Exception) {
            // Try ImageDecoder below for HEIF-family content.
        }

        // HEIF/AVIF via ImageDecoder (API 28+), sampled from header info so
        // a huge image is never fully decoded.
        val format = header?.format ?: mimeFormat
        if (Build.VERSION.SDK_INT >= 28 &&
            (format == ImageFormat.HEIF || format == ImageFormat.AVIF)
        ) {
            return try {
                fun decodeWith(decoderSource: ImageDecoder.Source): DecodeProbeResult {
                    var decodedWidth = 0
                    var decodedHeight = 0
                    val bitmap = ImageDecoder.decodeBitmap(decoderSource) { decoder, info, _ ->
                        val size = info.size
                        decodedWidth = size.width
                        decodedHeight = size.height
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize(
                            ImageSampling.sampleSize(size.width, size.height),
                        )
                    }
                    val result = if (bitmap.width > 0 && bitmap.height > 0) {
                        DecodeProbeResult(
                            success = true,
                            widthPx = if (decodedWidth > 0) decodedWidth else knownWidth,
                            heightPx = if (decodedHeight > 0) decodedHeight else knownHeight,
                            format = format,
                        )
                    } else {
                        DecodeProbeResult(success = false, format = format)
                    }
                    bitmap.recycle()
                    return result
                }
                // Prefer the streaming source (authorized content URI /
                // file): the decoder reads through the provider/file
                // with bounded memory regardless of file size (§15).
                // ImageDecoder has no InputStream source overload, so
                // the fallback copies a strictly bounded byte buffer
                // and fails closed beyond the conservative cap.
                val streamed = streamingSource?.invoke(locatorUri)
                    ?.let { decodeWith(it) }
                if (streamed != null) {
                    streamed
                } else {
                    val source = opener.open(locatorUri)?.use { input ->
                        val bytes = readBoundedBytes(input, MAX_DECODER_SOURCE_BYTES)
                            ?: return DecodeProbeResult(success = false, format = format)
                        decodeWith(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
                    }
                    source ?: DecodeProbeResult(success = false, format = format)
                }
            } catch (e: OutOfMemoryError) {
                DecodeProbeResult(success = false, format = format)
            } catch (e: Exception) {
                DecodeProbeResult(success = false, format = format)
            }
        }
        return DecodeProbeResult(success = false, format = mimeFormat)
    }

    private fun mimeTypeToFormat(mime: String?): ImageFormat = when (mime?.lowercase()) {
        "image/jpeg" -> ImageFormat.JPEG
        "image/png" -> ImageFormat.PNG
        "image/webp" -> ImageFormat.WEBP
        "image/heif", "image/heic" -> ImageFormat.HEIF
        "image/avif" -> ImageFormat.AVIF
        "image/gif" -> ImageFormat.GIF
        else -> ImageFormat.UNKNOWN
    }
}
