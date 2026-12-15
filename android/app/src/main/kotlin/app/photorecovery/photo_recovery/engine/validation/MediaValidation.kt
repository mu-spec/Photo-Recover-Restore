package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Genuine video/audio content validation (Phase 4A, T-30/T-31/T-34).
 *
 * Mirrors the Phase 2 photo validator's discipline behind the generic
 * [ContentValidator] contract:
 *  1. a streaming SHA-256 pass over the real bytes — but ONLY when the
 *     T-34 lazy-hash policy allows it (size known and <= 256 MiB). Larger
 *     media are never streamed whole during scan: the head is captured
 *     bounded, structure is parsed by walking container boxes with
 *     skips, and the hash state is reported DEFERRED (full hash computed
 *     and verified at restore time). A deferred hash is never presented
 *     as verified.
 *  2. structural parsing of the real container/frame structure
 *     (ISO-BMFF boxes, EBML elements, RIFF chunks, audio frame headers).
 *     Classification comes from parsed structure — track handler types,
 *     DocType, stream types, ftyp brands — never from a filename,
 *     extension or provider MIME string alone. An audio-only MP4/M4A is
 *     therefore never classified as video, and a video-bearing MP4 is
 *     never classified as audio.
 *  3. a sampled decode probe (one representative frame for video; first
 *     audio frame through a platform decoder for audio) behind a seam,
 *     so every decision except the platform codecs is JVM-testable.
 *
 * Deletion evidence lives on the candidate (set by its source); a
 * validation failure here only means "not publishable as this category".
 */

/** T-34 large-media lazy hashing policy. */
object LazyHashPolicy {

    /** Files up to this size are fully SHA-256-hashed during scan. */
    const val IN_SCAN_HASH_MAX_BYTES: Long = 256L * 1024L * 1024L

    /**
     * True when the item's size is known and within the in-scan hashing
     * budget. Unknown size is treated conservatively as deferred: the
     * validator must not stream an unbounded file looking for EOF.
     */
    fun shouldHashInScan(sizeBytes: Long?): Boolean =
        sizeBytes != null && sizeBytes in 1L..IN_SCAN_HASH_MAX_BYTES

    /** Hash state for a validation pass given the known size and outcome. */
    fun stateAfterHashPass(sizeBytes: Long?, sha256: String?): HashVerificationState =
        if (sha256 != null) {
            HashVerificationState.VERIFIED
        } else if (shouldHashInScan(sizeBytes)) {
            HashVerificationState.NOT_AVAILABLE
        } else {
            HashVerificationState.DEFERRED
        }
}

/** Bounded head capture shared by the media validators (magic, brands,
 * first frames). Structure beyond the head is reached by box-walking. */
const val MEDIA_HEAD_CAPTURE_BYTES: Int = 256 * 1024

/** Known byte size of a locator (provider SIZE / file length), or null. */
fun interface MediaSizeProvider {
    fun sizeOf(locatorUri: String): Long?
}

/** Probe result for the video sampled-frame decode. */
data class VideoProbeResult(
    val success: Boolean,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val durationMs: Long? = null,
)

/** Sampled video decode probe seam (one bounded frame). */
fun interface VideoDecodeProber {
    fun probe(locatorUri: String): VideoProbeResult
}

/** Probe result for the audio sampled-decode. */
data class AudioProbeResult(
    val success: Boolean,
    val durationMs: Long? = null,
)

/** Sampled audio decode probe seam (first frame through a real decoder). */
fun interface AudioDecodeProber {
    fun probe(locatorUri: String): AudioProbeResult
}

// ---------------------------------------------------------------------------
// Stream helpers (bounded, allocation-light)
// ---------------------------------------------------------------------------

internal fun readExactly(input: InputStream, buffer: ByteArray, offset: Int, length: Int): Boolean {
    var read = 0
    while (read < length) {
        val n = input.read(buffer, offset + read, length - read)
        if (n < 0) return false
        if (n == 0) {
            val single = input.read()
            if (single < 0) return false
            buffer[offset + read] = single.toByte()
            read++
        } else {
            read += n
        }
    }
    return true
}

/** Reads up to buffer.size bytes; returns count (short only at EOF). */
internal fun readUpTo(input: InputStream, buffer: ByteArray): Int {
    var read = 0
    while (read < buffer.size) {
        val n = input.read(buffer, read, buffer.size - read)
        if (n < 0) break
        if (n == 0) {
            val single = input.read()
            if (single < 0) break
            buffer[read] = single.toByte()
            read++
        } else {
            read += n
        }
    }
    return read
}

/** Skips up to [count] bytes; returns bytes actually skipped (< count at EOF). */
internal fun skipFully(input: InputStream, count: Long): Long {
    var remaining = count
    while (remaining > 0) {
        val skipped = input.skip(remaining)
        if (skipped > 0) {
            remaining -= skipped
        } else {
            val read = input.read()
            if (read < 0) break
            remaining--
        }
    }
    return count - remaining
}

/** InputStream wrapper counting total consumed bytes (for EBML framing). */
internal class CountingInputStream(private val inner: InputStream) : InputStream() {
    var count: Long = 0L
        private set

    override fun read(): Int {
        val b = inner.read()
        if (b >= 0) count++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = inner.read(b, off, len)
        if (n > 0) count += n
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = inner.skip(n)
        if (skipped > 0) count += skipped
        return skipped
    }

    override fun close() = inner.close()
}

internal fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

internal fun ByteArray.be32(index: Int): Long =
    (u8(index).toLong() shl 24) or (u8(index + 1).toLong() shl 16) or
        (u8(index + 2).toLong() shl 8) or u8(index + 3).toLong()

internal fun ByteArray.le32(index: Int): Long =
    u8(index).toLong() or (u8(index + 1).toLong() shl 8) or
        (u8(index + 2).toLong() shl 16) or (u8(index + 3).toLong() shl 24)

internal fun ByteArray.ascii(start: Int, endExclusive: Int): String {
    val from = start.coerceIn(0, size)
    val to = endExclusive.coerceIn(from, size)
    return String(this, from, to - from, Charsets.US_ASCII)
}

// ---------------------------------------------------------------------------
// ISO-BMFF (MP4 / MOV / 3GP / M4A) structural walker
// ---------------------------------------------------------------------------

/**
 * Facts measured by walking real BMFF boxes. Track handler types come
 * from each trak's hdlr (never from brands/extensions alone): `vide`
 * proves a video track, `soun` an audio track.
 */
data class BmffFacts(
    val majorBrand: String? = null,
    val compatibleBrands: List<String> = emptyList(),
    val hasFtyp: Boolean = false,
    val hasMoov: Boolean = false,
    /** Handler types observed inside trak boxes ("vide", "soun", ...). */
    val trackHandlers: Set<String> = emptySet(),
    val mvhdDurationMs: Long? = null,
    /** Track durations converted with the movie timescale, when known. */
    val trackDurationsMs: List<Long> = emptyList(),
    /** Width/height from the video trak's tkhd (16.16 fixed point). */
    val videoWidthPx: Int? = null,
    val videoHeightPx: Int? = null,
    /** False when caps/EOF stopped the walk before the structure was whole. */
    val complete: Boolean = true,
) {
    val hasVideoTrack: Boolean get() = "vide" in trackHandlers
    val hasAudioTrack: Boolean get() = "soun" in trackHandlers

    val durationMs: Long?
        get() = mvhdDurationMs ?: trackDurationsMs.maxOrNull()
}

object BmffParser {

    private const val MAX_BOXES = 16384
    private const val MAX_DEPTH = 6
    private const val MAX_LEAF_CAPTURE = 64 * 1024

    private val CONTAINERS = setOf(
        "moov", "trak", "mdia", "minf", "stbl", "edts", "dinf", "mvex",
        "moof", "traf", "mfra",
    )

    /** Brand -> format for the video family (audio-only BMFF is M4A). */
    fun formatForVideoBrand(major: String?): FileFormat = when (major) {
        "qt  " -> FileFormat.MOV
        "3gp4", "3gp5", "3gp6", "3gp7", "3gp8", "3gp9", "3gpA", "3gpB",
        "3g2a", "3g2b", "3g2c",
        -> FileFormat.THREE_GP
        else -> FileFormat.MP4
    }

    /** True for brands whose containers are audio-only by definition. */
    fun isAudioBrand(major: String?): Boolean =
        major == "M4A " || major == "M4B " || major == "M4P "

    /**
     * Walks the box tree from [input] (positioned at 0) collecting facts.
     * Unknown boxes are skipped by size; parsing is bounded by
     * [MAX_BOXES]/[MAX_DEPTH] so pathological files terminate quickly.
     * Returns null only when the stream does not start with a plausible
     * BMFF box at all (or has no ftyp anywhere at top level).
     */
    fun parse(input: InputStream, fileSizeBytes: Long?): BmffFacts? {
        val state = State()
        val header = ByteArray(8)
        if (readUpTo(input, header) < 8) return null
        val firstType = header.ascii(4, 8)
        if (firstType != "ftyp" && firstType != "styp" && firstType != "free" &&
            firstType != "skip" && firstType != "wide" && firstType != "moov" &&
            firstType != "mdat" && firstType != "moof"
        ) {
            return null
        }
        val replay = SequenceInputStream(ByteArrayInputStream(header), input)
        walk(replay, depth = 0, state = state, inTrak = false)
        if (!state.hasFtyp) return null
        return state.toFacts()
    }

    private class State {
        var majorBrand: String? = null
        var compatibleBrands: List<String> = emptyList()
        var hasFtyp = false
        var hasMoov = false
        val trackHandlers = mutableSetOf<String>()
        var mvhdTimescale: Long = 0L
        var mvhdDurationUnits: Long = 0L
        var mvhdSeen = false
        /** Raw tkhd duration units per track (movie timescale). */
        val trackDurationUnits = mutableListOf<Long>()
        var currentTrackHandler: String? = null
        var currentTrackWidth: Int? = null
        var currentTrackHeight: Int? = null
        var videoWidthPx: Int? = null
        var videoHeightPx: Int? = null
        var boxesSeen = 0
        var complete = true

        fun toFacts(): BmffFacts {
            val timescale = if (mvhdSeen) mvhdTimescale else 0L
            val mvhdMs = if (mvhdSeen && timescale > 0) {
                unitsToMs(mvhdDurationUnits, timescale)
            } else {
                null
            }
            val trackMs = if (timescale > 0) {
                trackDurationUnits.mapNotNull { unitsToMs(it, timescale) }
                    .filter { it > 0 }
            } else {
                emptyList()
            }
            return BmffFacts(
                majorBrand = majorBrand,
                compatibleBrands = compatibleBrands,
                hasFtyp = hasFtyp,
                hasMoov = hasMoov,
                trackHandlers = trackHandlers.toSet(),
                mvhdDurationMs = mvhdMs,
                trackDurationsMs = trackMs,
                videoWidthPx = videoWidthPx,
                videoHeightPx = videoHeightPx,
                complete = complete,
            )
        }
    }

    internal fun unitsToMs(units: Long, timescale: Long): Long? {
        if (timescale <= 0 || units < 0) return null
        val ms = if (units > Long.MAX_VALUE / 1000L) {
            (units.toDouble() * 1000.0 / timescale.toDouble()).toLong()
        } else {
            units * 1000L / timescale
        }
        return ms.takeIf { it >= 0 }
    }

    private fun walk(
        input: InputStream,
        depth: Int,
        state: State,
        inTrak: Boolean,
    ) {
        while (true) {
            if (state.boxesSeen++ > MAX_BOXES) {
                state.complete = false
                return
            }
            val header = ByteArray(8)
            val headerRead = readUpTo(input, header)
            if (headerRead == 0) return // clean EOF at a box boundary
            if (headerRead < 8) {
                state.complete = false
                return
            }
            var boxSize = header.be32(0)
            val type = header.ascii(4, 8)
            var headerBytes = 8L
            if (boxSize == 1L) {
                val large = ByteArray(8)
                if (!readExactly(input, large, 0, 8)) {
                    state.complete = false
                    return
                }
                boxSize = ByteBuffer.wrap(large).order(ByteOrder.BIG_ENDIAN).long
                headerBytes = 16L
            }
            val toEof = boxSize == 0L
            if (!toEof && boxSize < headerBytes) {
                state.complete = false
                return
            }
            val payloadBytes = if (toEof) Long.MAX_VALUE else boxSize - headerBytes
            if (type == "moov") state.hasMoov = true

            var consumed = 0L
            when (type) {
                "ftyp", "styp" -> {
                    val payload = readLeaf(input, payloadBytes)
                    consumed = payload?.size?.toLong() ?: 0L
                    if (payload != null && payload.size >= 8) {
                        state.hasFtyp = true
                        state.majorBrand = payload.ascii(0, 4)
                        val brands = mutableListOf<String>()
                        var i = 8
                        while (i + 4 <= payload.size && brands.size < 32) {
                            brands += payload.ascii(i, i + 4)
                            i += 4
                        }
                        state.compatibleBrands = brands
                    }
                }
                "mvhd" -> {
                    val payload = readLeaf(input, payloadBytes)
                    consumed = payload?.size?.toLong() ?: 0L
                    parseMvhd(payload, state)
                }
                "tkhd" -> {
                    val payload = readLeaf(input, payloadBytes)
                    consumed = payload?.size?.toLong() ?: 0L
                    parseTkhd(payload, state, inTrak)
                }
                "hdlr" -> {
                    val payload = readLeaf(input, payloadBytes)
                    consumed = payload?.size?.toLong() ?: 0L
                    if (payload != null && payload.size >= 12 && inTrak) {
                        val handler = payload.ascii(8, 12)
                        state.currentTrackHandler = handler
                        state.trackHandlers += handler
                    }
                }
                else -> {
                    if (type in CONTAINERS && depth < MAX_DEPTH) {
                        if (type == "trak") {
                            state.currentTrackHandler = null
                            state.currentTrackWidth = null
                            state.currentTrackHeight = null
                        }
                        walk(input, depth + 1, state, inTrak = inTrak || type == "trak")
                        if (type == "trak") finishTrack(state)
                        // The recursive walk consumed the container payload
                        // (honest sizes); nothing left to skip here. When
                        // caps/EOF stopped it early, the stream is at EOF
                        // or unusable and the outer loop ends next read.
                        consumed = payloadBytes
                    }
                }
            }
            if (consumed < payloadBytes) {
                // Leaf not (fully) read, or unknown box: skip the rest.
                skipFully(input, payloadBytes - consumed)
            }
            if (toEof) return
        }
    }

    private fun finishTrack(state: State) {
        if (state.currentTrackHandler == "vide") {
            if (state.videoWidthPx == null) state.videoWidthPx = state.currentTrackWidth
            if (state.videoHeightPx == null) state.videoHeightPx = state.currentTrackHeight
        }
        state.currentTrackHandler = null
        state.currentTrackWidth = null
        state.currentTrackHeight = null
    }

    private fun parseMvhd(payload: ByteArray?, state: State) {
        if (payload == null || payload.isEmpty()) return
        val version = payload.u8(0)
        try {
            if (version == 1) {
                if (payload.size < 32) return
                state.mvhdTimescale = payload.be32(20)
                state.mvhdDurationUnits = ByteBuffer.wrap(payload, 24, 8)
                    .order(ByteOrder.BIG_ENDIAN).long
            } else {
                if (payload.size < 20) return
                state.mvhdTimescale = payload.be32(12)
                state.mvhdDurationUnits = payload.be32(16)
            }
            state.mvhdSeen = true
        } catch (e: Exception) {
            // Malformed mvhd: duration stays unknown, structure decides.
        }
    }

    private fun parseTkhd(payload: ByteArray?, state: State, inTrak: Boolean) {
        if (payload == null || payload.size < 12) return
        // Duration units (movie timescale): v0 at offset 20 (4B), v1 at 28 (8B).
        val version = payload.u8(0)
        try {
            val units = if (version == 1) {
                if (payload.size >= 36) {
                    ByteBuffer.wrap(payload, 28, 8).order(ByteOrder.BIG_ENDIAN).long
                } else {
                    null
                }
            } else {
                if (payload.size >= 24) payload.be32(20) else null
            }
            if (inTrak && units != null && units > 0) {
                state.trackDurationUnits += units
            }
        } catch (e: Exception) {
            // Duration stays unknown.
        }
        // Width/height are the final 8 bytes (16.16 fixed point each).
        if (payload.size < 8) return
        val wFixed = payload.be32(payload.size - 8)
        val hFixed = payload.be32(payload.size - 4)
        val w = (wFixed shr 16).toInt()
        val h = (hFixed shr 16).toInt()
        if (inTrak && w > 0 && h > 0) {
            state.currentTrackWidth = w
            state.currentTrackHeight = h
        }
    }

    /**
     * Reads a small leaf payload fully. Returns null WITHOUT consuming
     * when the payload exceeds the capture cap (the caller then skips
     * it), or when EOF truncates the read.
     */
    private fun readLeaf(input: InputStream, payloadBytes: Long): ByteArray? {
        if (payloadBytes <= 0L || payloadBytes > MAX_LEAF_CAPTURE.toLong()) return null
        val buf = ByteArray(payloadBytes.toInt())
        return if (readExactly(input, buf, 0, buf.size)) buf else null
    }
}

// ---------------------------------------------------------------------------
// EBML (MKV / WebM) structural walker
// ---------------------------------------------------------------------------

data class EbmlFacts(
    val docType: String? = null,
    val hasVideoTrack: Boolean = false,
    val hasAudioTrack: Boolean = false,
    val videoWidthPx: Int? = null,
    val videoHeightPx: Int? = null,
    val durationMs: Long? = null,
    val complete: Boolean = true,
) {
    val format: FileFormat?
        get() = when (docType) {
            "webm" -> FileFormat.WEBM
            "matroska" -> FileFormat.MKV
            else -> null
        }
}

object EbmlParser {

    private const val MAX_ELEMENTS = 16384
    private const val MAX_DEPTH = 8
    private const val MAX_VALUE_CAPTURE = 64 * 1024

    private const val ID_EBML: Long = 0x1A45DFA3
    private const val ID_SEGMENT: Long = 0x18538067
    private const val ID_INFO: Long = 0x1549A966
    private const val ID_TRACKS: Long = 0x1654AE6B
    private const val ID_TRACK_ENTRY: Long = 0xAE
    private const val ID_DOCTYPE: Long = 0x4282
    private const val ID_TIMESTAMP_SCALE: Long = 0x2AD7B1
    private const val ID_DURATION: Long = 0x4489
    private const val ID_TRACK_TYPE: Long = 0x83
    private const val ID_PIXEL_WIDTH: Long = 0xB0
    private const val ID_PIXEL_HEIGHT: Long = 0xBA

    private val MASTERS = setOf(
        ID_EBML, ID_SEGMENT, ID_INFO, ID_TRACKS, ID_TRACK_ENTRY,
    )

    private class State {
        var docType: String? = null
        var hasVideo = false
        var hasAudio = false
        var videoWidth: Int? = null
        var videoHeight: Int? = null
        var timestampScale: Long = 1_000_000L // default nanoseconds per unit
        var durationValue: Double? = null
        var elements = 0
        var complete = true
        var firstElementSeen = false
        var trackType: Long? = null
        var trackWidth: Long? = null
        var trackHeight: Long? = null

        fun finishTrack() {
            when (trackType) {
                1L -> {
                    hasVideo = true
                    if (videoWidth == null && trackWidth != null && trackWidth!! > 0) {
                        videoWidth = trackWidth!!.toInt()
                    }
                    if (videoHeight == null && trackHeight != null && trackHeight!! > 0) {
                        videoHeight = trackHeight!!.toInt()
                    }
                }
                2L -> hasAudio = true
            }
            trackType = null
            trackWidth = null
            trackHeight = null
        }

        fun toFacts(): EbmlFacts {
            val durationMs = durationValue?.let { value ->
                val ms = value * timestampScale.toDouble() / 1_000_000.0
                if (ms >= 0 && ms.isFinite()) ms.toLong() else null
            }
            return EbmlFacts(
                docType = docType,
                hasVideoTrack = hasVideo,
                hasAudioTrack = hasAudio,
                videoWidthPx = videoWidth,
                videoHeightPx = videoHeight,
                durationMs = durationMs,
                complete = complete,
            )
        }
    }

    fun hasEbmlMagic(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()

    fun parse(input: InputStream): EbmlFacts? {
        val counting = CountingInputStream(input)
        val state = State()
        walkElements(counting, remaining = -1L, depth = 0, state = state, inTrackEntry = false)
        return if (state.firstElementSeen) state.toFacts() else null
    }

    /**
     * Walks sibling elements. [remaining] is the parent payload bytes left
     * (-1 = unknown/unbounded; bounded by [MAX_ELEMENTS] and EOF). The
     * counting stream yields exact framing consumption per element.
     */
    private fun walkElements(
        input: CountingInputStream,
        remaining: Long,
        depth: Int,
        state: State,
        inTrackEntry: Boolean,
    ) {
        var left = remaining
        while (true) {
            if (left == 0L) return
            if (state.elements++ > MAX_ELEMENTS) {
                state.complete = false
                return
            }
            val before = input.count
            val id = readElementId(input) ?: run {
                if (left > 0) state.complete = false
                return
            }
            if (!state.firstElementSeen) {
                state.firstElementSeen = true
                if (id != ID_EBML) return // not an EBML document at all
            }
            val size = readElementSize(input) ?: run {
                state.complete = false
                return
            }
            val unknownSize = size < 0
            val payload = if (unknownSize) Long.MAX_VALUE else size
            when {
                id == ID_TRACK_ENTRY && depth < MAX_DEPTH -> {
                    state.trackType = null
                    state.trackWidth = null
                    state.trackHeight = null
                    walkElements(input, payload, depth + 1, state, inTrackEntry = true)
                    state.finishTrack()
                }
                id in MASTERS && depth < MAX_DEPTH -> {
                    walkElements(input, payload, depth + 1, state, inTrackEntry = inTrackEntry)
                }
                else -> handleLeaf(input, id, payload, state, inTrackEntry)
            }
            val consumed = input.count - before
            if (left > 0) {
                left -= consumed
                if (left < 0) {
                    state.complete = false
                    return
                }
            }
            if (unknownSize && id in MASTERS) {
                // Unknown-size master consumed to an unknowable end; the
                // facts we need (DocType/Tracks) precede Clusters, and
                // caps/EOF terminate the walk. Stop descending siblings.
                return
            }
            // elementStart is retained for readability of the accounting;
            // consumed-bytes is the authoritative deduction above.
            @Suppress("UNUSED_EXPRESSION") elementStart
        }
    }

    private fun handleLeaf(
        input: CountingInputStream,
        id: Long,
        payload: Long,
        state: State,
        inTrackEntry: Boolean,
    ) {
        when (id) {
            ID_DOCTYPE -> {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) {
                    state.docType = bytes.ascii(0, bytes.size)
                } else {
                    skipQuietly(input, payload)
                }
            }
            ID_TIMESTAMP_SCALE -> {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) {
                    readUint(bytes)?.let { state.timestampScale = it }
                } else {
                    skipQuietly(input, payload)
                }
            }
            ID_DURATION -> {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) {
                    state.durationValue = readFloat(bytes)
                } else {
                    skipQuietly(input, payload)
                }
            }
            ID_TRACK_TYPE -> if (inTrackEntry) {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) state.trackType = readUint(bytes) else skipQuietly(input, payload)
            } else {
                skipQuietly(input, payload)
            }
            ID_PIXEL_WIDTH -> if (inTrackEntry) {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) state.trackWidth = readUint(bytes) else skipQuietly(input, payload)
            } else {
                skipQuietly(input, payload)
            }
            ID_PIXEL_HEIGHT -> if (inTrackEntry) {
                val bytes = captureOrNull(input, payload)
                if (bytes != null) state.trackHeight = readUint(bytes) else skipQuietly(input, payload)
            } else {
                skipQuietly(input, payload)
            }
            else -> skipQuietly(input, payload)
        }
    }

    /** Reads a small value without consuming when oversized (caller skips). */
    private fun captureOrNull(input: InputStream, payload: Long): ByteArray? {
        if (payload < 0 || payload > MAX_VALUE_CAPTURE.toLong()) return null
        if (payload == 0L) return ByteArray(0)
        val buf = ByteArray(payload.toInt())
        return if (readExactly(input, buf, 0, buf.size)) buf else null
    }

    private fun skipQuietly(input: InputStream, payload: Long) {
        if (payload > 0) skipFully(input, payload)
    }

    /** Reads one element ID (varint keeping marker bits). Null at EOF. */
    private fun readElementId(input: InputStream): Long? {
        val firstByte = input.read()
        if (firstByte < 0) return null
        val length = leadingOnesLength(firstByte) ?: return null
        var value = (firstByte and 0xFF).toLong()
        var i = 1
        while (i < length) {
            val b = input.read()
            if (b < 0) return null
            value = (value shl 8) or (b and 0xFF).toLong()
            i++
        }
        return value
    }

    /** Reads one element size. -1 = unknown size; null = malformed/EOF. */
    private fun readElementSize(input: InputStream): Long? {
        val firstByte = input.read()
        if (firstByte < 0) return null
        val length = leadingOnesLength(firstByte) ?: return null
        var value = (firstByte and 0xFF).toLong()
        var i = 1
        while (i < length) {
            val b = input.read()
            if (b < 0) return null
            value = (value shl 8) or (b and 0xFF).toLong()
            i++
        }
        val marker = 1L shl (7 * length)
        val data = value and (marker - 1)
        val allOnes = marker - 1
        return if (data == allOnes) -1L else data
    }

    private fun leadingOnesLength(firstByte: Int): Int? {
        var mask = 0x80
        var length = 1
        while (length <= 8) {
            if (firstByte and mask != 0) return length
            mask = mask shr 1
            length++
        }
        return null
    }

    private fun readUint(bytes: ByteArray): Long? {
        if (bytes.isEmpty() || bytes.size > 8) return null
        var value = 0L
        for (b in bytes) value = (value shl 8) or (b.toInt() and 0xFF).toLong()
        return value
    }

    private fun readFloat(bytes: ByteArray): Double? = try {
        when (bytes.size) {
            4 -> ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).float.toDouble()
            8 -> ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).double
            else -> null
        }
    } catch (e: Exception) {
        null
    }
}

// ---------------------------------------------------------------------------
// RIFF (AVI video / WAV audio) structural walker
// ---------------------------------------------------------------------------

data class RiffFacts(
    val formType: String? = null,
    val hasVideoStream: Boolean = false,
    val hasAudioStream: Boolean = false,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
    val durationMs: Long? = null,
    val hasFmtChunk: Boolean = false,
    val hasDataChunk: Boolean = false,
    val complete: Boolean = true,
)

object RiffParser {

    private const val MAX_CHUNKS = 16384
    private const val MAX_DEPTH = 4
    private const val MAX_CAPTURE = 64 * 1024

    fun isAvi(head: ByteArray): Boolean =
        head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 12) == "AVI "

    fun isWave(head: ByteArray): Boolean =
        head.size >= 12 && head.ascii(0, 4) == "RIFF" && head.ascii(8, 12) == "WAVE"

    fun parse(input: InputStream): RiffFacts? {
        val header = ByteArray(12)
        if (!readExactly(input, header, 0, 12)) return null
        if (header.ascii(0, 4) != "RIFF") return null
        val form = header.ascii(8, 12)
        if (form != "AVI " && form != "WAVE") return null
        val state = State(form)
        val riffSize = header.le32(4)
        val bodyBytes = if (riffSize == 0xFFFFFFFFL) {
            Long.MAX_VALUE
        } else {
            (riffSize - 4).coerceAtLeast(0)
        }
        walk(input, bodyBytes, depth = 0, state = state)
        return state.toFacts()
    }

    private class State(private val form: String) {
        var hasVideo = false
        var hasAudio = false
        var width: Int? = null
        var height: Int? = null
        var durationMs: Long? = null
        var hasFmt = false
        var hasData = false
        var chunks = 0
        var complete = true
        var fmtChunk: ByteArray? = null

        fun toFacts(): RiffFacts = RiffFacts(
            formType = form,
            hasVideoStream = hasVideo,
            hasAudioStream = hasAudio,
            widthPx = width,
            heightPx = height,
            durationMs = durationMs,
            hasFmtChunk = hasFmt,
            hasDataChunk = hasData,
            complete = complete,
        )
    }

    private fun walk(input: InputStream, bodyBytes: Long, depth: Int, state: State) {
        var remaining = bodyBytes
        while (remaining > 0) {
            if (state.chunks++ > MAX_CHUNKS) {
                state.complete = false
                return
            }
            val chunkHeader = ByteArray(8)
            if (!readExactly(input, chunkHeader, 0, 8)) {
                state.complete = false
                return
            }
            remaining -= 8
            val id = chunkHeader.ascii(0, 4)
            val size = chunkHeader.le32(4)
            val unknownSize = size == 0xFFFFFFFFL
            val payload = if (unknownSize) Long.MAX_VALUE else size
            var consumed = 0L
            when (id) {
                "LIST" -> {
                    val formBytes = ByteArray(4)
                    if (!readExactly(input, formBytes, 0, 4)) {
                        state.complete = false
                        return
                    }
                    consumed = 4
                    val listForm = formBytes.ascii(0, 4)
                    val inner = (payload - 4).coerceAtLeast(0)
                    if ((listForm == "hdrl" || listForm == "strl") && depth < MAX_DEPTH) {
                        walk(input, inner, depth + 1, state)
                        consumed = payload
                    }
                }
                "avih" -> {
                    val bytes = capture(input, payload)
                    consumed = bytes?.size?.toLong() ?: 0L
                    if (bytes != null && bytes.size >= 40) {
                        val w = bytes.le32(32).toInt()
                        val h = bytes.le32(36).toInt()
                        if (w > 0 && h > 0) {
                            state.width = w
                            state.height = h
                        }
                    }
                }
                "strh" -> {
                    val bytes = capture(input, payload)
                    consumed = bytes?.size?.toLong() ?: 0L
                    if (bytes != null && bytes.size >= 36) {
                        val fccType = bytes.ascii(0, 4)
                        val scale = bytes.le32(20)
                        val rate = bytes.le32(24)
                        val length = bytes.le32(32)
                        if (fccType == "vids") {
                            state.hasVideo = true
                            if (rate > 0 && scale > 0 && state.durationMs == null) {
                                state.durationMs = length * scale * 1000L / rate
                            }
                        } else if (fccType == "auds") {
                            state.hasAudio = true
                        }
                    }
                }
                "fmt " -> {
                    val bytes = capture(input, payload)
                    consumed = bytes?.size?.toLong() ?: 0L
                    if (bytes != null && bytes.size >= 16 && wavFormatValid(bytes)) {
                        state.hasFmt = true
                        state.fmtChunk = bytes
                    }
                }
                "data" -> {
                    state.hasData = true
                    val fmt = state.fmtChunk
                    if (state.form == "WAVE" && fmt != null && !unknownSize) {
                        val sampleRate = fmt.le32(4)
                        val blockAlign = fmt.le32(12)
                        val channels = fmt.le32(2)
                        val bytesPerSecond = if (blockAlign > 0) {
                            sampleRate * blockAlign
                        } else {
                            sampleRate * channels * 2
                        }
                        if (bytesPerSecond > 0) {
                            state.durationMs = size * 1000L / bytesPerSecond
                        }
                    }
                    // payload skipped by the unified path below.
                }
                else -> {
                    // skipped by the unified path below.
                }
            }
            if (unknownSize) return
            if (consumed < payload) {
                skipFully(input, payload - consumed)
            }
            // RIFF chunks are word-aligned: odd payloads carry a pad byte.
            if ((size and 1L) == 1L) {
                input.read()
            }
            if (remaining != Long.MAX_VALUE) {
                val advance = 8 + payload + (size and 1L)
                remaining -= advance
                if (remaining < 0) remaining = 0
            }
        }
    }

    private fun wavFormatValid(fmt: ByteArray): Boolean {
        val formatTag = fmt.le32(0)
        val channels = fmt.le32(2)
        val sampleRate = fmt.le32(4)
        val tagOk = formatTag == 1L || formatTag == 3L || formatTag == 6L ||
            formatTag == 7L || formatTag == 0xFFFE_L
        return tagOk && channels in 1..64 && sampleRate > 0
    }

    /** Captures a small chunk payload; null (unconsumed) when oversized. */
    private fun capture(input: InputStream, payload: Long): ByteArray? {
        if (payload <= 0 || payload > MAX_CAPTURE) return null
        val buf = ByteArray(payload.toInt())
        return if (readExactly(input, buf, 0, buf.size)) buf else null
    }
}

// ---------------------------------------------------------------------------
// Audio head parsers (pure, over the bounded head capture)
// ---------------------------------------------------------------------------

object AudioHeadParser {

    data class HeadFacts(
        val format: FileFormat = FileFormat.UNKNOWN,
        val durationMs: Long? = null,
        val structurallyValid: Boolean = false,
    )

    /**
     * Parses the container magic / first frames from [head]. Format order
     * is magic-driven; MP3 sync scanning runs last because ADTS also
     * starts with 0xFFF sync (distinguished by layer bits == 00).
     */
    fun parse(head: ByteArray): HeadFacts {
        if (head.size < 4) return HeadFacts()
        if (head.size >= 8 && head.ascii(0, 4) == "fLaC") {
            return parseFlac(head)
        }
        if (head.size >= 27 && head.ascii(0, 4) == "OggS" && head.u8(4) == 0) {
            return parseOgg(head)
        }
        if (head.size >= 6 && head.ascii(0, 6) == "#!AMR\n") {
            return HeadFacts(FileFormat.AMR, structurallyValid = amrFrameOk(head, awb = false))
        }
        if (head.size >= 6 && head.ascii(0, 6) == "#!AWB\n") {
            return HeadFacts(FileFormat.AWB, structurallyValid = amrFrameOk(head, awb = true))
        }
        if (RiffParser.isWave(head)) {
            return HeadFacts(FileFormat.WAV, structurallyValid = wavHeadOk(head))
        }
        if (head.size >= 7 && head.u8(0) == 0xFF && (head.u8(1) and 0xF0) == 0xF0 &&
            ((head.u8(1) shr 1) and 0x3) == 0
        ) {
            val facts = parseAdts(head)
            if (facts.structurallyValid) return facts
            return HeadFacts(FileFormat.AAC)
        }
        return parseMp3(head)
    }

    /** True when [head] starts with an ISO-BMFF ftyp box. */
    fun isBmff(head: ByteArray): Boolean =
        head.size >= 8 && (head.ascii(4, 8) == "ftyp" || head.ascii(4, 8) == "styp")

    private fun parseFlac(head: ByteArray): HeadFacts {
        // First metadata block must be STREAMINFO (type 0, length 34).
        val blockType = head.u8(4) and 0x7F
        val blockLen = (head.u8(5) shl 16) or (head.u8(6) shl 8) or head.u8(7)
        if (blockType != 0 || blockLen != 34 || head.size < 8 + 34) {
            return HeadFacts(FileFormat.FLAC)
        }
        // STREAMINFO: block/frame sizes occupy 10 bytes, then at byte 18:
        // sampleRate(20 bits) channels(3) bps(5) totalSamples(36 bits).
        val s = 8 + 10
        val sampleRate = (head.u8(s).toLong() shl 12) or
            (head.u8(s + 1).toLong() shl 4) or (head.u8(s + 2).shr(4).toLong())
        if (sampleRate <= 0) return HeadFacts(FileFormat.FLAC)
        val totalSamples = ((head.u8(s + 2) and 0x0F).toLong() shl 32) or
            (head.u8(s + 3).toLong() shl 24) or (head.u8(s + 4).toLong() shl 16) or
            (head.u8(s + 5).toLong() shl 8) or head.u8(s + 6).toLong()
        val durationMs = if (totalSamples > 0) {
            totalSamples * 1000L / sampleRate
        } else {
            null
        }
        return HeadFacts(FileFormat.FLAC, durationMs, structurallyValid = true)
    }

    private fun parseOgg(head: ByteArray): HeadFacts {
        // Page header: 27 bytes + segment table; the first packet follows.
        val segmentCount = head.u8(26)
        val headerSize = 27 + segmentCount
        if (head.size < headerSize + 7) return HeadFacts(FileFormat.OGG)
        val vorbis = head.ascii(headerSize, headerSize + 7) == "\u0001vorbis"
        val opus = head.size >= headerSize + 8 &&
            head.ascii(headerSize, headerSize + 8) == "OpusHead"
        return HeadFacts(FileFormat.OGG, structurallyValid = vorbis || opus)
    }

    private val AMR_FRAME_BYTES = intArrayOf(12, 13, 15, 17, 19, 20, 26, 31, 5)
    private val AWB_FRAME_BYTES = intArrayOf(9, 14, 17, 21, 24, 30, 35, 6)

    private fun amrFrameOk(head: ByteArray, awb: Boolean): Boolean {
        if (head.size < 7) return false
        val frameType = (head.u8(6) shr 3) and 0x0F
        val table = if (awb) AWB_FRAME_BYTES else AMR_FRAME_BYTES
        return frameType in table.indices
    }

    private fun wavHeadOk(head: ByteArray): Boolean {
        // Walk chunk headers inside the head looking for a sane fmt chunk.
        var offset = 12
        while (offset + 8 <= head.size) {
            val id = head.ascii(offset, offset + 4)
            val size = head.le32(offset + 4)
            if (id == "fmt ") {
                if (offset + 8 + 16 <= head.size) {
                    val fmt = head.copyOfRange(offset + 8, offset + 8 + 16)
                    val tag = fmt.le32(0)
                    val channels = fmt.le32(2)
                    val sampleRate = fmt.le32(4)
                    val tagOk = tag == 1L || tag == 3L || tag == 6L ||
                        tag == 7L || tag == 0xFFFE_L
                    return tagOk && channels in 1..64 && sampleRate > 0
                }
                return false
            }
            if (size < 0 || size > Int.MAX_VALUE) return false
            offset += 8 + size.toInt() + (size.toInt() and 1)
        }
        return false
    }

    private fun parseAdts(head: ByteArray): HeadFacts {
        if (head.size < 7) return HeadFacts(FileFormat.AAC)
        val protectionAbsent = head.u8(1) and 0x01
        val headerBytes = if (protectionAbsent == 1) 7 else 9
        val samplingIndex = (head.u8(2) shr 2) and 0x0F
        if (samplingIndex > 11) return HeadFacts(FileFormat.AAC)
        val frameLength = ((head.u8(3) and 0x03) shl 11) or
            (head.u8(4) shl 3) or (head.u8(5) shr 5)
        if (frameLength < headerBytes) return HeadFacts(FileFormat.AAC)
        var valid = true
        val second = frameLength
        if (second + 2 <= head.size) {
            valid = head.u8(second) == 0xFF &&
                (head.u8(second + 1) and 0xF0) == 0xF0 &&
                ((head.u8(second + 1) shr 1) and 0x3) == 0
        }
        return HeadFacts(FileFormat.AAC, structurallyValid = valid)
    }

    private data class Mp3Frame(
        val versionBits: Int,
        val layerBits: Int,
        val frameLength: Int,
        val sampleRate: Int,
    )

    private fun parseMp3(head: ByteArray): HeadFacts {
        var start = 0
        if (head.size >= 10 && head.ascii(0, 3) == "ID3") {
            val sizeBytes = intArrayOf(head.u8(6), head.u8(7), head.u8(8), head.u8(9))
            if (sizeBytes.any { it and 0x80 != 0 }) return HeadFacts(FileFormat.MP3)
            val tagSize = (sizeBytes[0] shl 21) or (sizeBytes[1] shl 14) or
                (sizeBytes[2] shl 7) or sizeBytes[3]
            start = 10 + tagSize
            if (head.u8(5) and 0x10 != 0) start += 10 // footer present
        }
        val scanLimit = minOf(head.size - 4, start + 256 * 1024)
        var offset = start
        var first: Mp3Frame? = null
        var firstOffset = -1
        while (offset + 4 <= scanLimit) {
            val frame = parseMp3FrameAt(head, offset)
            if (frame != null) {
                first = frame
                firstOffset = offset
                break
            }
            offset++
        }
        val f = first ?: return HeadFacts(FileFormat.MP3)
        val secondOffset = firstOffset + f.frameLength
        var valid = true
        if (secondOffset + 4 <= head.size) {
            val second = parseMp3FrameAt(head, secondOffset)
            valid = second != null &&
                second.versionBits == f.versionBits &&
                second.layerBits == f.layerBits &&
                second.sampleRate == f.sampleRate
        }
        return HeadFacts(FileFormat.MP3, structurallyValid = valid)
    }

    private fun parseMp3FrameAt(bytes: ByteArray, offset: Int): Mp3Frame? {
        if (offset + 4 > bytes.size) return null
        if (bytes.u8(offset) != 0xFF) return null
        val b1 = bytes.u8(offset + 1)
        if ((b1 and 0xE0) != 0xE0) return null
        val versionBits = (b1 shr 3) and 0x03
        if (versionBits == 1) return null // reserved
        val layerBits = (b1 shr 1) and 0x03
        if (layerBits == 0) return null // reserved (also excludes ADTS)
        val b2 = bytes.u8(offset + 2)
        val bitrateIndex = (b2 shr 4) and 0x0F
        if (bitrateIndex == 0 || bitrateIndex == 15) return null
        val sampleIndex = (b2 shr 2) and 0x03
        if (sampleIndex == 3) return null
        val padding = (b2 shr 1) and 0x01
        val bitrateKbps = mp3BitrateKbps(versionBits, layerBits, bitrateIndex) ?: return null
        val sampleRate = mp3SampleRate(versionBits, sampleIndex) ?: return null
        val frameLength = mp3FrameLength(versionBits, layerBits, bitrateKbps, sampleRate, padding)
            ?: return null
        if (frameLength < 4) return null
        return Mp3Frame(versionBits, layerBits, frameLength, sampleRate)
    }

    private fun mp3BitrateKbps(versionBits: Int, layerBits: Int, index: Int): Int? {
        // versionBits: 3=MPEG1, 2=MPEG2, 0=MPEG2.5 ; layerBits: 3=I, 2=II, 1=III
        val table = when {
            versionBits == 3 && layerBits == 3 ->
                intArrayOf(0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448)
            versionBits == 3 && layerBits == 2 ->
                intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
            versionBits == 3 && layerBits == 1 ->
                intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            layerBits == 3 ->
                intArrayOf(0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256)
            else ->
                intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
        }
        return table.getOrNull(index)?.takeIf { it > 0 }
    }

    private fun mp3SampleRate(versionBits: Int, index: Int): Int? = when (versionBits) {
        3 -> intArrayOf(44100, 48000, 32000, 0).getOrNull(index)
        2 -> intArrayOf(22050, 24000, 16000, 0).getOrNull(index)
        else -> intArrayOf(11025, 12000, 8000, 0).getOrNull(index)
    }?.takeIf { it > 0 }

    private fun mp3FrameLength(
        versionBits: Int,
        layerBits: Int,
        bitrateKbps: Int,
        sampleRate: Int,
        padding: Int,
    ): Int? {
        val frameLength = when (layerBits) {
            3 -> (12 * bitrateKbps * 1000 / sampleRate + padding) * 4 // Layer I
            2 -> 144 * bitrateKbps * 1000 / sampleRate + padding // Layer II
            1 -> {
                val coefficient = if (versionBits == 3) 144 else 72
                coefficient * bitrateKbps * 1000 / sampleRate + padding // Layer III
            }
            else -> return null
        }
        return frameLength
    }
}

// ---------------------------------------------------------------------------
// Shared validator plumbing
// ---------------------------------------------------------------------------

internal class HeadCapture(
    val headBytes: ByteArray,
    val countedSizeBytes: Long,
    val sha256: String?,
    val hashState: HashVerificationState,
)

/**
 * One bounded pass over the stream honouring the T-34 policy:
 *  - hash-eligible: full streaming SHA-256 + head capture (photo rules);
 *  - deferred: reads ONLY the bounded head, never the whole file.
 * Returns null when the stream cannot be opened at all.
 */
internal fun captureHeadOrHash(
    opener: ContentOpener,
    locatorUri: String,
    knownSizeBytes: Long?,
): HeadCapture? {
    val hashInScan = LazyHashPolicy.shouldHashInScan(knownSizeBytes)
    val input = opener.open(locatorUri) ?: return null
    input.use { stream ->
        return if (hashInScan) {
            val hashed = StreamHashing.hashAndCaptureHeader(stream, MEDIA_HEAD_CAPTURE_BYTES)
            HeadCapture(
                headBytes = hashed.headerBytes,
                countedSizeBytes = hashed.sizeBytes,
                sha256 = hashed.sha256Hex,
                hashState = HashVerificationState.VERIFIED,
            )
        } else {
            val head = ByteArray(MEDIA_HEAD_CAPTURE_BYTES)
            var total = 0
            while (total < head.size) {
                val n = stream.read(head, total, head.size - total)
                if (n < 0) break
                if (n == 0) {
                    val single = stream.read()
                    if (single < 0) break
                    head[total] = single.toByte()
                    total++
                } else {
                    total += n
                }
            }
            HeadCapture(
                headBytes = head.copyOf(total),
                countedSizeBytes = knownSizeBytes ?: total.toLong(),
                sha256 = null,
                hashState = HashVerificationState.DEFERRED,
            )
        }
    }
}

/**
 * Restore-time full SHA-256 (T-34): streams the item's real bytes once,
 * uncapped by the in-scan lazy-hash budget. Returns the lowercase hex
 * digest, or null when the bytes cannot be read. Used by restoration so
 * deferred-hash media is always fully hash-verified before/un-trash and
 * re-verified after, never presented as verified on a deferred basis.
 */
fun hashFully(opener: ContentOpener, locatorUri: String): String? = try {
    opener.open(locatorUri)?.use { stream ->
        StreamHashing.hashAndCaptureHeader(stream, 0).sha256Hex
    }
} catch (e: Exception) {
    null
}

internal fun openFailure(
    e: Exception,
    sizeBytes: Long,
    hashState: HashVerificationState,
): ContentValidationResult {
    val failure = when (e) {
        is SecurityException -> FailureReason.PERMISSION_DENIED
        else -> FailureReason.IO_ERROR
    }
    return ContentValidationResult(
        status = ValidationStatus.INVALID_STRUCTURE,
        failureReason = failure,
        sizeBytes = sizeBytes,
        hashVerificationState = hashState,
    )
}

// ---------------------------------------------------------------------------
// Video validator (T-30): BMFF / EBML / AVI structure + sampled frame
// ---------------------------------------------------------------------------

class VideoContentValidator(
    private val opener: ContentOpener,
    private val sizeProvider: MediaSizeProvider,
    private val prober: VideoDecodeProber,
) : ContentValidator {

    override val category: FileCategory = FileCategory.VIDEO

    override val supportedFormats: Set<FileFormat> =
        FileFormatRegistry.implementedVideoFormats

    override fun validate(locatorUri: String): ContentValidationResult {
        val knownSize = try {
            sizeProvider.sizeOf(locatorUri)
        } catch (e: Exception) {
            null
        }
        val capture = try {
            captureHeadOrHash(opener, locatorUri, knownSize)
        } catch (e: Exception) {
            return openFailure(e, knownSize ?: 0L, HashVerificationState.UNVERIFIED)
        } ?: return ContentValidationResult(
            status = ValidationStatus.INVALID_STRUCTURE,
            failureReason = FailureReason.IO_ERROR,
            sizeBytes = knownSize ?: 0L,
            hashVerificationState = HashVerificationState.UNVERIFIED,
        )
        val sizeBytes = if (capture.sha256 != null) {
            capture.countedSizeBytes
        } else {
            knownSize ?: capture.countedSizeBytes
        }
        if (capture.headBytes.isEmpty() || sizeBytes <= 0L) {
            return ContentValidationResult(
                status = ValidationStatus.TRUNCATED,
                failureReason = FailureReason.INVALID_IMAGE,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        val structure = try {
            parseStructure(locatorUri, capture.headBytes, sizeBytes)
        } catch (e: Exception) {
            null
        } ?: return ContentValidationResult(
            status = ValidationStatus.INVALID_STRUCTURE,
            failureReason = FailureReason.INVALID_IMAGE,
            sizeBytes = sizeBytes,
            sha256 = capture.sha256,
            hashVerificationState = capture.hashState,
        )
        if (!structure.hasVideoTrack) {
            // Audio-only container (incl. M4A-labelled MP4): genuinely not
            // video, whatever the name or provider MIME claimed.
            return ContentValidationResult(
                status = ValidationStatus.INVALID_STRUCTURE,
                failureReason = FailureReason.INVALID_IMAGE,
                fileFormat = structure.format,
                mimeType = FileFormatRegistry.mimeTypeOf(structure.format),
                sizeBytes = sizeBytes,
                durationMs = structure.durationMs,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        val probe = try {
            prober.probe(locatorUri)
        } catch (e: Exception) {
            VideoProbeResult(success = false)
        }
        if (!probe.success) {
            return ContentValidationResult(
                status = ValidationStatus.DECODE_FAILED,
                failureReason = FailureReason.DECODE_FAILED,
                fileFormat = structure.format,
                mimeType = FileFormatRegistry.mimeTypeOf(structure.format),
                widthPx = structure.widthPx,
                heightPx = structure.heightPx,
                sizeBytes = sizeBytes,
                durationMs = structure.durationMs ?: probe.durationMs,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }
        return ContentValidationResult(
            status = ValidationStatus.VALID,
            failureReason = FailureReason.NONE,
            fileFormat = structure.format,
            mimeType = FileFormatRegistry.mimeTypeOf(structure.format),
            widthPx = probe.widthPx ?: structure.widthPx,
            heightPx = probe.heightPx ?: structure.heightPx,
            sizeBytes = sizeBytes,
            durationMs = structure.durationMs ?: probe.durationMs,
            sha256 = capture.sha256,
            hashVerificationState = capture.hashState,
            sampledFrameDecoded = true,
        )
    }

    private data class VideoStructure(
        val format: FileFormat,
        val hasVideoTrack: Boolean,
        val widthPx: Int? = null,
        val heightPx: Int? = null,
        val durationMs: Long? = null,
    )

    private fun parseStructure(
        locatorUri: String,
        head: ByteArray,
        sizeBytes: Long,
    ): VideoStructure? {
        if (AudioHeadParser.isBmff(head)) {
            val facts = opener.open(locatorUri)?.use { stream ->
                BmffParser.parse(stream, sizeBytes)
            } ?: return null
            val format = when {
                BmffParser.isAudioBrand(facts.majorBrand) -> FileFormat.M4A
                facts.hasAudioTrack && !facts.hasVideoTrack -> FileFormat.M4A
                else -> BmffParser.formatForVideoBrand(facts.majorBrand)
            }
            if (!facts.hasMoov && facts.trackHandlers.isEmpty()) return null
            return VideoStructure(
                format = format,
                hasVideoTrack = facts.hasVideoTrack,
                widthPx = facts.videoWidthPx,
                heightPx = facts.videoHeightPx,
                durationMs = facts.durationMs,
            )
        }
        if (EbmlParser.hasEbmlMagic(head)) {
            val facts = opener.open(locatorUri)?.use { stream ->
                EbmlParser.parse(stream)
            } ?: return null
            val format = facts.format ?: return null
            return VideoStructure(
                format = format,
                hasVideoTrack = facts.hasVideoTrack,
                widthPx = facts.videoWidthPx,
                heightPx = facts.videoHeightPx,
                durationMs = facts.durationMs,
            )
        }
        if (RiffParser.isAvi(head)) {
            val facts = opener.open(locatorUri)?.use { stream ->
                RiffParser.parse(stream)
            } ?: return null
            return VideoStructure(
                format = FileFormat.AVI,
                hasVideoTrack = facts.hasVideoStream,
                widthPx = facts.widthPx,
                heightPx = facts.heightPx,
                durationMs = facts.durationMs,
            )
        }
        return null
    }
}

// ---------------------------------------------------------------------------
// Audio validator (T-31): header integrity + sampled decode
// ---------------------------------------------------------------------------

class AudioContentValidator(
    private val opener: ContentOpener,
    private val sizeProvider: MediaSizeProvider,
    private val prober: AudioDecodeProber,
) : ContentValidator {

    override val category: FileCategory = FileCategory.AUDIO

    override val supportedFormats: Set<FileFormat> =
        FileFormatRegistry.implementedAudioFormats

    override fun validate(locatorUri: String): ContentValidationResult {
        val knownSize = try {
            sizeProvider.sizeOf(locatorUri)
        } catch (e: Exception) {
            null
        }
        val capture = try {
            captureHeadOrHash(opener, locatorUri, knownSize)
        } catch (e: Exception) {
            return openFailure(e, knownSize ?: 0L, HashVerificationState.UNVERIFIED)
        } ?: return ContentValidationResult(
            status = ValidationStatus.INVALID_STRUCTURE,
            failureReason = FailureReason.IO_ERROR,
            sizeBytes = knownSize ?: 0L,
            hashVerificationState = HashVerificationState.UNVERIFIED,
        )
        val sizeBytes = if (capture.sha256 != null) {
            capture.countedSizeBytes
        } else {
            knownSize ?: capture.countedSizeBytes
        }
        if (capture.headBytes.isEmpty() || sizeBytes <= 0L) {
            return ContentValidationResult(
                status = ValidationStatus.TRUNCATED,
                failureReason = FailureReason.INVALID_IMAGE,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        // BMFF audio (M4A): structure decides — soun track required, any
        // vide track disqualifies it as audio (it is a video MP4).
        if (AudioHeadParser.isBmff(capture.headBytes)) {
            val facts = try {
                opener.open(locatorUri)?.use { stream ->
                    BmffParser.parse(stream, sizeBytes)
                }
            } catch (e: Exception) {
                null
            }
            if (facts == null || !facts.hasMoov) {
                return invalid(FileFormat.M4A, sizeBytes, capture, durationMs = null)
            }
            if (facts.hasVideoTrack || !facts.hasAudioTrack) {
                return ContentValidationResult(
                    status = ValidationStatus.INVALID_STRUCTURE,
                    failureReason = FailureReason.INVALID_IMAGE,
                    fileFormat = if (facts.hasVideoTrack) {
                        BmffParser.formatForVideoBrand(facts.majorBrand)
                    } else {
                        FileFormat.M4A
                    },
                    sizeBytes = sizeBytes,
                    durationMs = facts.durationMs,
                    sha256 = capture.sha256,
                    hashVerificationState = capture.hashState,
                )
            }
            return finishWithProbe(
                locatorUri, FileFormat.M4A, facts.durationMs, sizeBytes, capture,
            )
        }

        // EBML audio (audio-only MKV) has no audio-category format
        // identity in this build (MKA is unclaimed): refuse honestly
        // rather than mislabelling container audio as a named format.
        if (EbmlParser.hasEbmlMagic(capture.headBytes)) {
            return ContentValidationResult(
                status = ValidationStatus.UNSUPPORTED_FORMAT,
                failureReason = FailureReason.INVALID_IMAGE,
                fileFormat = FileFormat.UNKNOWN,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        // WAV: streaming RIFF walker (fmt/data structure + duration).
        if (RiffParser.isWave(capture.headBytes)) {
            val facts = try {
                opener.open(locatorUri)?.use { stream -> RiffParser.parse(stream) }
            } catch (e: Exception) {
                null
            }
            if (facts == null || !facts.hasFmtChunk || !facts.hasDataChunk) {
                return invalid(FileFormat.WAV, sizeBytes, capture, facts?.durationMs)
            }
            return finishWithProbe(
                locatorUri, FileFormat.WAV, facts.durationMs, sizeBytes, capture,
            )
        }

        // Remaining formats are decided from the bounded head.
        val facts = AudioHeadParser.parse(capture.headBytes)
        if (!facts.structurallyValid || facts.format == FileFormat.UNKNOWN) {
            return invalid(facts.format, sizeBytes, capture, facts.durationMs)
        }
        return finishWithProbe(
            locatorUri, facts.format, facts.durationMs, sizeBytes, capture,
        )
    }

    private fun invalid(
        format: FileFormat,
        sizeBytes: Long,
        capture: HeadCapture,
        durationMs: Long?,
    ): ContentValidationResult = ContentValidationResult(
        status = ValidationStatus.INVALID_STRUCTURE,
        failureReason = FailureReason.INVALID_IMAGE,
        fileFormat = format,
        mimeType = FileFormatRegistry.mimeTypeOf(format),
        sizeBytes = sizeBytes,
        durationMs = durationMs,
        sha256 = capture.sha256,
        hashVerificationState = capture.hashState,
    )

    private fun finishWithProbe(
        locatorUri: String,
        format: FileFormat,
        structuralDurationMs: Long?,
        sizeBytes: Long,
        capture: HeadCapture,
    ): ContentValidationResult {
        val probe = try {
            prober.probe(locatorUri)
        } catch (e: Exception) {
            AudioProbeResult(success = false)
        }
        if (!probe.success) {
            return ContentValidationResult(
                status = ValidationStatus.DECODE_FAILED,
                failureReason = FailureReason.DECODE_FAILED,
                fileFormat = format,
                mimeType = FileFormatRegistry.mimeTypeOf(format),
                sizeBytes = sizeBytes,
                durationMs = structuralDurationMs ?: probe.durationMs,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }
        return ContentValidationResult(
            status = ValidationStatus.VALID,
            failureReason = FailureReason.NONE,
            fileFormat = format,
            mimeType = FileFormatRegistry.mimeTypeOf(format),
            sizeBytes = sizeBytes,
            durationMs = structuralDurationMs ?: probe.durationMs,
            sha256 = capture.sha256,
            hashVerificationState = capture.hashState,
        )
    }
}
