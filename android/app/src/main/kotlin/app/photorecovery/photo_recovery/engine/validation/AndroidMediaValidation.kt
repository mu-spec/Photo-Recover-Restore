package app.photorecovery.photo_recovery.engine.validation

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/**
 * Production wiring for the Phase 4A media validators: ContentResolver
 * streams, provider/file sizes, and genuine platform decode probes.
 *
 * Locator forms handled here are exactly the engine's authorised
 * references: `content://` URIs (MediaStore/SAF) via the resolver, and
 * filesystem paths / `file://` URIs (walk discoveries) via files. The
 * probers fail closed (success = false) on any platform error — a video
 * whose frame cannot be decoded, or audio whose first frame cannot be
 * decoded, is never published as valid.
 */

/** Stream opener for media locators (content URIs and file paths). */
fun mediaContentOpener(context: Context): ContentOpener {
    val appContext = context.applicationContext
    return ContentOpener { locatorUri ->
        when {
            locatorUri.startsWith("content://") ->
                appContext.contentResolver.openInputStream(Uri.parse(locatorUri))
            locatorUri.startsWith("file://") ->
                File(Uri.parse(locatorUri).path ?: return@ContentOpener null).inputStream()
            else -> File(locatorUri).inputStream()
        }
    }
}

/** Size provider: provider SIZE for content URIs, file length for paths. */
class AndroidMediaSizeProvider(context: Context) : MediaSizeProvider {

    private val appContext: Context = context.applicationContext

    override fun sizeOf(locatorUri: String): Long? = try {
        when {
            locatorUri.startsWith("content://") -> {
                appContext.contentResolver.query(
                    Uri.parse(locatorUri),
                    arrayOf(OpenableColumns.SIZE),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (index >= 0 && !cursor.isNull(index)) {
                            cursor.getLong(index).takeIf { it > 0 }
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                }
            }
            locatorUri.startsWith("file://") -> {
                val path = Uri.parse(locatorUri).path
                path?.let { File(it).length().takeIf { len -> len > 0 } }
            }
            else -> File(locatorUri).length().takeIf { it > 0 }
        }
    } catch (e: Exception) {
        null
    }
}

private fun filePathOf(locatorUri: String): String? = when {
    locatorUri.startsWith("content://") -> null
    locatorUri.startsWith("file://") -> Uri.parse(locatorUri).path
    else -> locatorUri
}

/**
 * Sampled video decode probe (T-30): metadata dimensions/duration plus
 * one genuinely decoded frame near the start via
 * [MediaMetadataRetriever]. The frame is bounded and recycled; only its
 * existence matters here (thumbnails are produced lazily by the preview
 * pipeline, never during scan).
 */
class AndroidVideoDecodeProber(context: Context) : VideoDecodeProber {

    private val appContext: Context = context.applicationContext

    override fun probe(locatorUri: String): VideoProbeResult {
        val retriever = MediaMetadataRetriever()
        var frame: android.graphics.Bitmap? = null
        return try {
            val path = filePathOf(locatorUri)
            if (path != null) {
                retriever.setDataSource(path)
            } else {
                retriever.setDataSource(appContext, Uri.parse(locatorUri))
            }
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 }
            val rotation = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            var width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull()?.takeIf { it > 0 }
            var height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull()?.takeIf { it > 0 }
            if (rotation == 90 || rotation == 270) {
                val swap = width
                width = height
                height = swap
            }
            // One bounded frame: ~10% in, never past the first second, so
            // a pathological timestamp cannot force a huge seek/decode.
            val timeUs = when (durationMs) {
                null -> 0L
                else -> (durationMs / 10).coerceIn(0L, 1_000L) * 1000L
            }
            frame = retriever.getFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            ) ?: retriever.getFrameAtTime(timeUs)
            val decoded = frame != null &&
                (frame?.width ?: 0) > 0 && (frame?.height ?: 0) > 0
            VideoProbeResult(
                success = decoded,
                widthPx = width,
                heightPx = height,
                durationMs = durationMs,
            )
        } catch (e: Exception) {
            VideoProbeResult(success = false)
        } finally {
            try {
                frame?.recycle()
            } catch (e: Exception) {
                // already recycled/released
            }
            try {
                retriever.release()
            } catch (e: Exception) {
                // release is best-effort
            }
        }
    }
}

/**
 * Sampled audio decode probe (T-31): extracts the first audio track with
 * [MediaExtractor] and runs one real decoded frame through a platform
 * [MediaCodec]. Bounded by iteration caps and dequeue timeouts; every
 * codec is released deterministically. Metadata-only acceptance (a
 * parser that lists a duration but cannot decode) does NOT pass.
 */
class AndroidAudioDecodeProber(context: Context) : AudioDecodeProber {

    private val appContext: Context = context.applicationContext

    override fun probe(locatorUri: String): AudioProbeResult {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            val path = filePathOf(locatorUri)
            if (path != null) {
                extractor.setDataSource(path)
            } else {
                extractor.setDataSource(appContext, Uri.parse(locatorUri), emptyMap())
            }
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    trackFormat = format
                    break
                }
            }
            val format = trackFormat ?: return AudioProbeResult(success = false)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: return AudioProbeResult(success = false)
            val durationMs = format
                .takeIf { it.containsKey(MediaFormat.KEY_DURATION) }
                ?.getLong(MediaFormat.KEY_DURATION)
                ?.let { it / 1000L }
                ?.takeIf { it > 0 }
                ?: retrieverDurationMs(locatorUri)

            extractor.selectTrack(trackIndex)
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            var decoded = false
            var inputEos = false
            val info = MediaCodec.BufferInfo()
            var iterations = 0
            while (!decoded && iterations++ < MAX_ITERATIONS) {
                if (!inputEos) {
                    val inIndex = decoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = decoder.getInputBuffer(inIndex)
                        if (inBuffer != null) {
                            val sampleSize = extractor.readSampleData(inBuffer, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                                )
                                inputEos = true
                            } else {
                                decoder.queueInputBuffer(
                                    inIndex, 0, sampleSize,
                                    extractor.sampleTime, 0,
                                )
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        if (info.size > 0) decoded = true
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            break
                        }
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        // New format: keep decoding toward the first frame.
                    }
                    else -> {
                        // INFO_TRY_AGAIN_LATER (-1): loop with caps.
                        if (inputEos && iterations > MAX_IDLE_ITERATIONS) break
                    }
                }
            }
            AudioProbeResult(success = decoded, durationMs = durationMs)
        } catch (e: Exception) {
            AudioProbeResult(success = false)
        } finally {
            try {
                codec?.stop()
            } catch (e: Exception) {
                // stop is best-effort before release
            }
            try {
                codec?.release()
            } catch (e: Exception) {
                // release is best-effort
            }
            try {
                extractor.release()
            } catch (e: Exception) {
                // release is best-effort
            }
        }
    }

    private fun retrieverDurationMs(locatorUri: String): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            val path = filePathOf(locatorUri)
            if (path != null) {
                retriever.setDataSource(path)
            } else {
                retriever.setDataSource(appContext, Uri.parse(locatorUri))
            }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 }
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // best-effort
            }
        }
    }

    companion object {
        private const val MAX_ITERATIONS = 100
        private const val MAX_IDLE_ITERATIONS = 40
        private const val INPUT_TIMEOUT_US = 10_000L
        private const val OUTPUT_TIMEOUT_US = 50_000L
    }
}

/** Production video validator (T-30). */
fun androidVideoContentValidator(context: Context): VideoContentValidator =
    VideoContentValidator(
        opener = mediaContentOpener(context),
        sizeProvider = AndroidMediaSizeProvider(context),
        prober = AndroidVideoDecodeProber(context),
    )

/** Production audio validator (T-31). */
fun androidAudioContentValidator(context: Context): AudioContentValidator =
    AudioContentValidator(
        opener = mediaContentOpener(context),
        sizeProvider = AndroidMediaSizeProvider(context),
        prober = AndroidAudioDecodeProber(context),
    )
