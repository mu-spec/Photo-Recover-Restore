package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.validation.AndroidDecodeProber
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentOpener
import app.photorecovery.photo_recovery.engine.validation.DecodeProber
import app.photorecovery.photo_recovery.engine.validation.ResolverCandidateContentValidator
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.CRC32

/**
 * Phase 4 streaming binary carving engine.
 *
 * Containers are never loaded whole into memory: a chunked signature
 * scanner (256 KiB chunks, 16-byte overlap so signatures straddling
 * chunk boundaries are found exactly once) yields candidate offsets;
 * each candidate is then structurally parsed from a bounded segment
 * reader that reopens the container at the offset and can read at most
 * [CarvingBudgets.maxSegmentBytes]. A signature alone is never enough:
 * structure must parse *and* the genuine Phase 2 validation pipeline
 * (streaming hash + header parse + sampled decode) must accept the
 * segment before anything is published. Truncated segments (container
 * EOF or segment bounds reached before the format terminator) are
 * counted separately from merely invalid ones.
 */

data class CarvingBudgets(
    /** Maximum carved segment size (a larger segment counts truncated). */
    val maxSegmentBytes: Long = 128L * 1024 * 1024,
    /** Maximum container bytes scanned for signatures per container. */
    val maxContainerScanBytes: Long = 512L * 1024 * 1024,
    /** Maximum signature attempts per container (budget-reported). */
    val maxSignatureAttemptsPerContainer: Int = 5_000,
    /** Maximum signature offsets retained per container scan. */
    val maxMatchesCollected: Int = 100_000,
    val chunkBytes: Int = 256 * 1024,
)

/** Random-access view of one container (file or stream-backed). */
interface ContainerByteSource {
    /** Total length, or -1 when the backing stream cannot report it. */
    fun length(): Long

    /** Fresh stream positioned at [offset]; caller closes it. */
    fun openAt(offset: Long): InputStream?
}

object ContainerByteSources {

    fun forFile(file: File): ContainerByteSource = object : ContainerByteSource {
        override fun length(): Long = try {
            file.length()
        } catch (e: Exception) {
            -1L
        }

        override fun openAt(offset: Long): InputStream? = try {
            val stream = BufferedInputStream(FileInputStream(file), 64 * 1024)
            skipFully(stream, offset)
            stream
        } catch (e: Exception) {
            null
        }
    }

    fun forStream(opener: () -> InputStream?): ContainerByteSource =
        object : ContainerByteSource {
            override fun length(): Long = -1L

            override fun openAt(offset: Long): InputStream? = try {
                val stream = opener() ?: return null
                val buffered = BufferedInputStream(stream, 64 * 1024)
                skipFully(buffered, offset)
                buffered
            } catch (e: Exception) {
                null
            }
        }

    fun skipFully(stream: InputStream, count: Long) {
        var remaining = count
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (stream.read() < 0) return
                remaining--
            }
        }
    }
}

/** Input stream that yields at most [limit] bytes. */
class LimitingInputStream(input: InputStream, private var remaining: Long) :
    FilterInputStream(input) {

    override fun read(): Int {
        if (remaining <= 0) return -1
        val value = super.read()
        if (value >= 0) remaining--
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining <= 0) return -1
        val toRead = minOf(length.toLong(), remaining).toInt()
        if (toRead <= 0) return -1
        val read = super.read(buffer, offset, toRead)
        if (read > 0) remaining -= read
        return read
    }
}

/**
 * Sequential bounded reader over a container segment. Absolute positions
 * are tracked for every byte so carved lengths/offsets are exact;
 * [resetTo] reopens the container (used by the JPEG entropy scanner when
 * a marker boundary is found inside scan data).
 */
class BoundedSegmentReader(
    val source: ContainerByteSource,
    val startOffset: Long,
    private val maxLength: Long,
) {
    private var stream: InputStream? = null
    var position: Long = startOffset
        private set
    private var failed = false

    private fun ensureOpen(): Boolean {
        if (failed) return false
        if (stream == null) {
            stream = source.openAt(position)
            if (stream == null) {
                failed = true
                return false
            }
        }
        return true
    }

    fun resetTo(absolutePosition: Long) {
        try {
            stream?.close()
        } catch (e: Exception) {
            // Closing a stale segment stream must never fail a parse.
        }
        stream = null
        failed = false
        position = absolutePosition
    }

    /** Next byte or -1 at EOF/limit. */
    fun read(): Int {
        if (position - startOffset >= maxLength) return -1
        if (!ensureOpen()) return -1
        val value = try {
            stream!!.read()
        } catch (e: Exception) {
            return -1
        }
        if (value >= 0) position++
        return value
    }

    /** Exactly [count] bytes, or null when EOF/limit intervenes. */
    fun readBytes(count: Int): ByteArray? {
        if (count < 0 || position - startOffset + count > maxLength) return null
        if (!ensureOpen()) return null
        val out = ByteArray(count)
        var read = 0
        while (read < count) {
            val n = try {
                stream!!.read(out, read, count - read)
            } catch (e: Exception) {
                return null
            }
            if (n < 0) return null
            read += n
        }
        position += count
        return out
    }

    /** Skips [count] bytes; false when EOF/limit intervenes. */
    fun skip(count: Long): Boolean {
        if (count < 0 || position - startOffset + count > maxLength) return false
        if (!ensureOpen()) return false
        var remaining = count
        while (remaining > 0) {
            val skipped = try {
                stream!!.skip(remaining)
            } catch (e: Exception) {
                return false
            }
            if (skipped > 0) {
                remaining -= skipped
                position += skipped
            } else {
                if (read() < 0) return false
                remaining--
            }
        }
        return true
    }

    fun u16be(): Int? {
        val a = read()
        val b = read()
        return if (a < 0 || b < 0) null else (a shl 8) or b
    }

    fun u16le(): Int? {
        val a = read()
        val b = read()
        return if (a < 0 || b < 0) null else a or (b shl 8)
    }

    fun u24le(): Int? {
        val a = read()
        val b = read()
        val c = read()
        return if (a < 0 || b < 0 || c < 0) null else a or (b shl 8) or (c shl 16)
    }

    fun u32be(): Long? {
        val bytes = readBytes(4) ?: return null
        return ((bytes[0].toLong() and 0xFF) shl 24) or
            ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or
            (bytes[3].toLong() and 0xFF)
    }

    fun u32le(): Long? {
        val bytes = readBytes(4) ?: return null
        return (bytes[0].toLong() and 0xFF) or
            ((bytes[1].toLong() and 0xFF) shl 8) or
            ((bytes[2].toLong() and 0xFF) shl 16) or
            ((bytes[3].toLong() and 0xFF) shl 24)
    }

    fun close() {
        try {
            stream?.close()
        } catch (e: Exception) {
            // Best-effort cleanup only.
        }
        stream = null
    }
}

/** Outcome of one structural parse attempt at a signature offset. */
sealed interface SegmentParseOutcome {
    data class Valid(
        val format: ImageFormat,
        /** Segment length in bytes from the signature offset. */
        val length: Long,
        val widthPx: Int? = null,
        val heightPx: Int? = null,
        /** Absolute container offset + length of the first APP1/Exif segment. */
        val app1Offset: Long? = null,
        val app1Length: Int = 0,
    ) : SegmentParseOutcome

    /** Bytes exist but the structure is malformed or self-contradictory. */
    data object Invalid : SegmentParseOutcome

    /** Container EOF or segment bounds reached before the terminator. */
    data object Truncated : SegmentParseOutcome
}

/** Streaming signature scanner (chunk-boundary safe). */
object SignatureScanner {

    /** Tail overlap retained between chunks (and across a continuation
     * resume point) so signatures straddling a boundary are found
     * exactly once. Exposed for the carving continuation store. */
    const val OVERLAP_BYTES = 16

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
    private val GIF87 = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val GIF89 = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val RIFF = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WEBP = "WEBP".toByteArray(Charsets.US_ASCII)
    private val FTYP = "ftyp".toByteArray(Charsets.US_ASCII)
    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heif", "heim", "heis", "hevc", "hevx",
        "mif1", "mif2", "msf1", "avif", "avis", "avci", "avcs",
    )

    data class ScannedMatch(val offset: Long, val formatHint: ImageFormat)

    data class ScanResult(
        /** Signature starts found at or after the resume point, excluding
         * [priorOffsets] already processed by an earlier partial scan. */
        val matches: List<ScannedMatch>,
        /** Bytes read by THIS run (from the resume point). */
        val bytesScanned: Long,
        val budgetLimited: Boolean,
        /** True when the returned-match cap stopped collection and
         * endOffset points at the first pending, unreturned signature. */
        val matchLimitReached: Boolean,
        /** Absolute container offset just past the last byte read by
         * this run, or the first pending match when capped. */
        val endOffset: Long,
    )
    private val AVIF_BRANDS = setOf("avif", "avis", "avci", "avcs")

    /**
     * Scans [input] sequentially. [checkActive] runs per chunk; a match is
     * reported exactly once even when its signature straddles a chunk
     * boundary (16-byte tail overlap + "ends after previous chunk" rule).
     *
     * Phase 9 (§16) continuation: [startOffset] is the absolute container
     * offset [input] is positioned at (callers open the byte source at
     * `nextOffset - OVERLAP_BYTES`); [priorOffsets] are signature starts
     * an earlier partial scan already processed and must never be
     * reported again. Byte budgets apply to this run's reads; a partial
     * scan stopped by budget or cancellation resumes from
     * [ScanResult.endOffset] with no segment published twice and no
     * boundary signature lost.
     */
    fun scan(
        input: InputStream,
        budgets: CarvingBudgets,
        checkActive: () -> Unit,
        startOffset: Long = 0L,
        priorOffsets: Set<Long> = emptySet(),
    ): ScanResult {
        val safeStart = startOffset.coerceAtLeast(0L)
        val matches = ArrayList<ScannedMatch>()
        val seenOffsets = HashSet(priorOffsets)
        var budgetLimited = false
        var matchLimitReached = false
        var window = ByteArray(0)
        var windowStart = safeStart // absolute offset of window[0]
        var prevEnd = safeStart // absolute offset just past the previous chunk
        var totalRead = 0L // bytes read by this run
        val chunk = ByteArray(budgets.chunkBytes)
        var done = false
        while (!done) {
            checkActive()
            var filled = 0
            var zeroStreak = 0
            while (filled < chunk.size && totalRead < budgets.maxContainerScanBytes) {
                val remainingBudget = budgets.maxContainerScanBytes - totalRead
                val requested = minOf(
                    (chunk.size - filled).toLong(),
                    remainingBudget,
                ).toInt()
                val n = input.read(chunk, filled, requested)
                if (n < 0) {
                    done = true
                    break
                }
                if (n == 0) {
                    // A stream returning 0 forever must not spin the scan.
                    if (++zeroStreak > 1000) {
                        done = true
                        break
                    }
                    continue
                }
                zeroStreak = 0
                filled += n
                totalRead += n
            }
            if (filled == 0) break
            val data = if (window.isEmpty()) chunk.copyOf(filled) else window + chunk.copyOf(filled)
            collectMatches(data, windowStart, prevEnd, matches, seenOffsets, budgets)
            if (matches.size > budgets.maxMatchesCollected) {
                budgetLimited = true
                break
            }
            if (totalRead >= budgets.maxContainerScanBytes) {
                budgetLimited = true
                done = true
            }
            val carry = minOf(OVERLAP_BYTES, data.size)
            window = data.copyOfRange(data.size - carry, data.size)
            windowStart = (prevEnd + filled) - carry
            prevEnd += filled
            if (done && filled < chunk.size) break
            if (budgetLimited) break
        }
        matches.sortBy { it.offset }
        var endOffset = safeStart + totalRead
        val matchCap = budgets.maxMatchesCollected.coerceAtLeast(1)
        if (matches.size > matchCap) {
            // Preserve the first signature not returned to the processor.
            // Resume there (with overlap), rather than advancing to the
            // chunk end and silently losing matches collected past the cap.
            endOffset = matches[matchCap].offset
            while (matches.size > matchCap) matches.removeAt(matches.lastIndex)
            budgetLimited = true
            matchLimitReached = true
        }
        return ScanResult(matches, totalRead, budgetLimited, matchLimitReached, endOffset)
    }

    private fun collectMatches(
        data: ByteArray,
        windowStart: Long,
        prevEnd: Long,
        out: MutableList<ScannedMatch>,
        seenOffsets: MutableSet<Long>,
        budgets: CarvingBudgets,
    ) {
        fun report(startAbs: Long, patternLength: Int, hint: ImageFormat) {
            // Report only matches using at least one byte past the
            // previous chunk: older matches were already reported.
            if (startAbs + patternLength > prevEnd && seenOffsets.add(startAbs)) {
                out.add(ScannedMatch(startAbs, hint))
            }
        }
        // JPEG SOI.
        var i = 0
        while (i + 1 < data.size) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) {
                report(windowStart + i, 2, ImageFormat.JPEG)
            }
            i++
        }
        // PNG signature.
        findAll(data, PNG_SIGNATURE) {
            report(windowStart + it, PNG_SIGNATURE.size, ImageFormat.PNG)
        }
        // GIF headers.
        findAll(data, GIF87) { report(windowStart + it, GIF87.size, ImageFormat.GIF) }
        findAll(data, GIF89) { report(windowStart + it, GIF89.size, ImageFormat.GIF) }
        // WebP: RIFF....WEBP (12 bytes, middle 4 are the RIFF size).
        findAll(data, RIFF) { index ->
            if (index + 12 <= data.size &&
                data.copyOfRange(index + 8, index + 12).contentEquals(WEBP)
            ) {
                report(windowStart + index, 12, ImageFormat.WEBP)
            }
        }
        // HEIF/AVIF: ftyp box, candidate starts 4 bytes earlier.
        findAll(data, FTYP) { index ->
            val candidate = index - 4
            if (candidate >= 0 && index + 8 <= data.size) {
                val brand = data.copyOfRange(index + 4, index + 8)
                    .toString(Charsets.US_ASCII).lowercase()
                if (brand in HEIF_BRANDS) {
                    val hint = if (brand in AVIF_BRANDS) {
                        ImageFormat.AVIF
                    } else {
                        ImageFormat.HEIF
                    }
                    report(windowStart + candidate, 12, hint)
                }
            }
        }
    }

    private fun findAll(data: ByteArray, pattern: ByteArray, onMatch: (Int) -> Unit) {
        if (pattern.isEmpty() || data.size < pattern.size) return
        var i = 0
        val last = data.size - pattern.size
        while (i <= last) {
            var matched = true
            for (j in pattern.indices) {
                if (data[i + j] != pattern[j]) {
                    matched = false
                    break
                }
            }
            if (matched) onMatch(i)
            i++
        }
    }
}

/** Format-specific structural parsers over [BoundedSegmentReader]. */
object SegmentParsers {

    const val MAX_DIMENSION_PX = 100_000

    fun parse(
        source: ContainerByteSource,
        offset: Long,
        budgets: CarvingBudgets,
        formatHint: ImageFormat,
    ): SegmentParseOutcome {
        val reader = BoundedSegmentReader(source, offset, budgets.maxSegmentBytes)
        return try {
            when (formatHint) {
                ImageFormat.JPEG -> parseJpeg(reader, offset)
                ImageFormat.PNG -> parsePng(reader, offset)
                ImageFormat.GIF -> parseGif(reader, offset)
                ImageFormat.WEBP -> parseWebp(reader, offset)
                ImageFormat.HEIF, ImageFormat.AVIF -> parseHeif(reader, offset)
                else -> {
                    // Unknown hint (e.g. plain "ftyp" brand): decide by
                    // major brand bytes, then parse as HEIF-family.
                    parseHeif(reader, offset)
                }
            }
        } finally {
            reader.close()
        }
    }

    // -- JPEG -------------------------------------------------------------------

    private val SOF_MARKERS = setOf(
        0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF,
    )

    private fun parseJpeg(reader: BoundedSegmentReader, start: Long): SegmentParseOutcome {
        if (reader.read() != 0xFF || reader.read() != 0xD8) {
            return SegmentParseOutcome.Invalid
        }
        var width: Int? = null
        var height: Int? = null
        var app1Offset: Long? = null
        var app1Length = 0
        while (true) {
            // Find marker prefix.
            var byte = reader.read()
            if (byte < 0) return SegmentParseOutcome.Truncated
            if (byte != 0xFF) return SegmentParseOutcome.Invalid
            val markerStart = reader.position - 1
            var marker = reader.read()
            while (marker == 0xFF) marker = reader.read() // fill bytes
            if (marker < 0) return SegmentParseOutcome.Truncated
            when {
                marker == 0xD9 -> {
                    // EOI: valid only after a frame + at least one scan.
                    return if (width != null && height != null) {
                        SegmentParseOutcome.Valid(
                            ImageFormat.JPEG, reader.position - start, width, height,
                            app1Offset, app1Length,
                        )
                    } else {
                        SegmentParseOutcome.Invalid
                    }
                }

                marker == 0x01 || marker in 0xD0..0xD8 -> {
                    // Standalone markers (TEM/RSTn/duplicate SOI is not
                    // standalone-traditional but carries no length here
                    // only for D0-D7; a second D8 is structural noise).
                    if (marker == 0xD8) return SegmentParseOutcome.Invalid
                    continue
                }

                else -> Unit
            }
            val length = reader.u16be() ?: return SegmentParseOutcome.Truncated
            if (length < 2) return SegmentParseOutcome.Invalid
            val payloadLength = (length - 2).toLong()
            when {
                marker in SOF_MARKERS -> {
                    if (payloadLength < 5) return SegmentParseOutcome.Invalid
                    val precision = reader.read()
                    if (precision < 0) return SegmentParseOutcome.Truncated
                    val h = reader.u16be() ?: return SegmentParseOutcome.Truncated
                    val w = reader.u16be() ?: return SegmentParseOutcome.Truncated
                    if (w <= 0 || h <= 0 || w > MAX_DIMENSION_PX || h > MAX_DIMENSION_PX) {
                        return SegmentParseOutcome.Invalid
                    }
                    if (width == null) {
                        width = w
                        height = h
                    }
                    val rest = payloadLength - 5
                    if (rest > 0 && !reader.skip(rest)) {
                        return SegmentParseOutcome.Truncated
                    }
                }

                marker == 0xDA -> {
                    // Start of scan: skip scan header, then entropy data.
                    if (!reader.skip(payloadLength)) return SegmentParseOutcome.Truncated
                    val outcome = scanEntropyData(reader, start)
                    return when (outcome) {
                        EntropyOutcome.EOI -> {
                            if (width != null && height != null) {
                                SegmentParseOutcome.Valid(
                                    ImageFormat.JPEG, reader.position - start, width, height,
                                    app1Offset, app1Length,
                                )
                            } else {
                                SegmentParseOutcome.Invalid
                            }
                        }

                        EntropyOutcome.NEXT_MARKER -> {
                            // Progressive scans: loop back to marker
                            // parsing, positioned at the marker's 0xFF.
                            reader.resetTo(reader.position - 2)
                            continue
                        }

                        EntropyOutcome.TRUNCATED -> SegmentParseOutcome.Truncated
                        EntropyOutcome.INVALID -> SegmentParseOutcome.Invalid
                    }
                }

                marker == 0xE1 -> {
                    if (app1Offset == null && payloadLength >= 6) {
                        val prefix = reader.readBytes(6)
                            ?: return SegmentParseOutcome.Truncated
                        if (prefix.contentEquals(EXIF_PREFIX)) {
                            app1Offset = markerStart
                            app1Length = (2 + length).coerceAtMost(Int.MAX_VALUE)
                        }
                        val rest = payloadLength - 6
                        if (rest > 0 && !reader.skip(rest)) {
                            return SegmentParseOutcome.Truncated
                        }
                    } else if (!reader.skip(payloadLength)) {
                        return SegmentParseOutcome.Truncated
                    }
                }

                else -> {
                    if (!reader.skip(payloadLength)) return SegmentParseOutcome.Truncated
                }
            }
        }
    }

    private enum class EntropyOutcome { EOI, NEXT_MARKER, TRUNCATED, INVALID }

    private fun scanEntropyData(reader: BoundedSegmentReader, start: Long): EntropyOutcome {
        while (true) {
            val byte = reader.read()
            if (byte < 0) return EntropyOutcome.TRUNCATED
            if (byte != 0xFF) continue
            val next = reader.read()
            if (next < 0) return EntropyOutcome.TRUNCATED
            when {
                next == 0x00 -> continue // stuffed FF
                next == 0xFF -> {
                    // Fill byte: step back one so FF FF xx resolves at xx.
                    reader.resetTo(reader.position - 1)
                    continue
                }

                next == 0xD9 -> return EntropyOutcome.EOI
                next in 0xD0..0xD7 -> continue // restart marker
                else -> return EntropyOutcome.NEXT_MARKER // positioned past marker byte
            }
        }
    }

    private val EXIF_PREFIX = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)

    // -- PNG --------------------------------------------------------------------

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    private fun parsePng(reader: BoundedSegmentReader, start: Long): SegmentParseOutcome {
        val signature = reader.readBytes(8) ?: return SegmentParseOutcome.Truncated
        if (!signature.contentEquals(PNG_SIGNATURE)) return SegmentParseOutcome.Invalid
        var width: Int? = null
        var height: Int? = null
        var first = true
        val crc = CRC32()
        while (true) {
            val length = reader.u32be() ?: return SegmentParseOutcome.Truncated
            if (length > Int.MAX_VALUE - 12) return SegmentParseOutcome.Invalid
            val type = reader.readBytes(4) ?: return SegmentParseOutcome.Truncated
            if (!type.all {
                    val b = it.toInt() and 0xFF
                    b in 0x41..0x5A || b in 0x61..0x7A
                }) {
                return SegmentParseOutcome.Invalid
            }
            val typeName = type.toString(Charsets.US_ASCII)
            if (first && typeName != "IHDR") return SegmentParseOutcome.Invalid
            if (typeName == "IHDR" && length != 13L) return SegmentParseOutcome.Invalid
            crc.reset()
            crc.update(type)
            var remaining = length
            var dimsParsed = false
            while (remaining > 0) {
                val step = minOf(remaining, 8192L).toInt()
                val data = reader.readBytes(step) ?: return SegmentParseOutcome.Truncated
                crc.update(data)
                if (typeName == "IHDR" && !dimsParsed && data.size >= 8) {
                    val w = ((data[0].toLong() and 0xFF) shl 24) or
                        ((data[1].toLong() and 0xFF) shl 16) or
                        ((data[2].toLong() and 0xFF) shl 8) or (data[3].toLong() and 0xFF)
                    val h = ((data[4].toLong() and 0xFF) shl 24) or
                        ((data[5].toLong() and 0xFF) shl 16) or
                        ((data[6].toLong() and 0xFF) shl 8) or (data[7].toLong() and 0xFF)
                    if (w <= 0 || h <= 0 || w > MAX_DIMENSION_PX || h > MAX_DIMENSION_PX) {
                        return SegmentParseOutcome.Invalid
                    }
                    width = w.toInt()
                    height = h.toInt()
                    dimsParsed = true
                }
                remaining -= step
            }
            val storedCrc = reader.u32be() ?: return SegmentParseOutcome.Truncated
            if (storedCrc != crc.value) return SegmentParseOutcome.Invalid
            first = false
            if (typeName == "IEND") {
                if (length != 0L) return SegmentParseOutcome.Invalid
                val w = width ?: return SegmentParseOutcome.Invalid
                val h = height ?: return SegmentParseOutcome.Invalid
                return SegmentParseOutcome.Valid(
                    ImageFormat.PNG, reader.position - start, w, h,
                )
            }
        }
    }

    // -- GIF --------------------------------------------------------------------

    private fun parseGif(reader: BoundedSegmentReader, start: Long): SegmentParseOutcome {
        val header = reader.readBytes(6) ?: return SegmentParseOutcome.Truncated
        val magic = header.toString(Charsets.US_ASCII)
        if (magic != "GIF87a" && magic != "GIF89a") return SegmentParseOutcome.Invalid
        val width = reader.u16le() ?: return SegmentParseOutcome.Truncated
        val height = reader.u16le() ?: return SegmentParseOutcome.Truncated
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION_PX || height > MAX_DIMENSION_PX) {
            return SegmentParseOutcome.Invalid
        }
        val packed = reader.read()
        if (packed < 0) return SegmentParseOutcome.Truncated
        if (reader.read() < 0 || reader.read() < 0) return SegmentParseOutcome.Truncated
        if (packed and 0x80 != 0) {
            val gctSize = 3 shl ((packed and 0x07) + 1)
            if (!reader.skip(gctSize.toLong())) return SegmentParseOutcome.Truncated
        }
        while (true) {
            val introducer = reader.read()
            if (introducer < 0) return SegmentParseOutcome.Truncated
            when (introducer) {
                0x3B -> return SegmentParseOutcome.Valid(
                    ImageFormat.GIF, reader.position - start, width, height,
                )

                0x21 -> {
                    // Extension: label + sub-blocks.
                    if (reader.read() < 0) return SegmentParseOutcome.Truncated
                    if (!skipGifSubBlocks(reader)) return SegmentParseOutcome.Truncated
                }

                0x2C -> {
                    // Image descriptor: 9 bytes.
                    val fields = reader.readBytes(9) ?: return SegmentParseOutcome.Truncated
                    val imgPacked = fields[8].toInt() and 0xFF
                    if (imgPacked and 0x80 != 0) {
                        val lctSize = 3 shl ((imgPacked and 0x07) + 1)
                        if (!reader.skip(lctSize.toLong())) {
                            return SegmentParseOutcome.Truncated
                        }
                    }
                    val lzwMinCode = reader.read()
                    if (lzwMinCode < 0) return SegmentParseOutcome.Truncated
                    if (lzwMinCode < 2 || lzwMinCode > 8) return SegmentParseOutcome.Invalid
                    if (!skipGifSubBlocks(reader)) return SegmentParseOutcome.Truncated
                }

                else -> return SegmentParseOutcome.Invalid
            }
        }
    }

    private fun skipGifSubBlocks(reader: BoundedSegmentReader): Boolean {
        while (true) {
            val size = reader.read()
            if (size < 0) return false
            if (size == 0) return true
            if (!reader.skip(size.toLong())) return false
        }
    }

    // -- WebP -------------------------------------------------------------------

    private fun parseWebp(reader: BoundedSegmentReader, start: Long): SegmentParseOutcome {
        val header = reader.readBytes(12) ?: return SegmentParseOutcome.Truncated
        if (!header.copyOfRange(0, 4).contentEquals("RIFF".toByteArray(Charsets.US_ASCII)) ||
            !header.copyOfRange(8, 12).contentEquals("WEBP".toByteArray(Charsets.US_ASCII))
        ) {
            return SegmentParseOutcome.Invalid
        }
        val riffSize = (header[4].toLong() and 0xFF) or
            ((header[5].toLong() and 0xFF) shl 8) or
            ((header[6].toLong() and 0xFF) shl 16) or
            ((header[7].toLong() and 0xFF) shl 24)
        if (riffSize < 4) return SegmentParseOutcome.Invalid
        val segmentLength = riffSize + 8
        val segmentEnd = start + segmentLength
        var firstChunk = true
        var width: Int? = null
        var height: Int? = null
        while (reader.position < segmentEnd) {
            val chunkHeader = reader.readBytes(8) ?: return SegmentParseOutcome.Truncated
            val fourCc = chunkHeader.copyOfRange(0, 4).toString(Charsets.US_ASCII)
            val chunkSize = (chunkHeader[4].toLong() and 0xFF) or
                ((chunkHeader[5].toLong() and 0xFF) shl 8) or
                ((chunkHeader[6].toLong() and 0xFF) shl 16) or
                ((chunkHeader[7].toLong() and 0xFF) shl 24)
            val dataStart = reader.position
            if (dataStart + chunkSize > segmentEnd) return SegmentParseOutcome.Invalid
            if (firstChunk && fourCc !in setOf("VP8 ", "VP8L", "VP8X")) {
                return SegmentParseOutcome.Invalid
            }
            if (firstChunk) {
                // Best-effort measured dimensions from the bitstream;
                // the decode gate remains authoritative.
                val dims = readWebpDimensions(reader, fourCc, chunkSize)
                width = dims?.first
                height = dims?.second
                val consumed = reader.position - dataStart
                val rest = chunkSize - consumed
                if (rest < 0) return SegmentParseOutcome.Invalid
                if (rest > 0 && !reader.skip(rest)) return SegmentParseOutcome.Truncated
            } else if (!reader.skip(chunkSize)) {
                return SegmentParseOutcome.Truncated
            }
            if (chunkSize % 2L == 1L) {
                if (reader.position >= segmentEnd) {
                    // Pad byte belongs to the RIFF chunk when present.
                    if (reader.position == segmentEnd - 1) {
                        if (!reader.skip(1)) return SegmentParseOutcome.Truncated
                    }
                } else if (!reader.skip(1)) {
                    return SegmentParseOutcome.Truncated
                }
            }
            firstChunk = false
        }
        if (reader.position != segmentEnd) return SegmentParseOutcome.Invalid
        return SegmentParseOutcome.Valid(ImageFormat.WEBP, segmentLength, width, height)
    }

    private fun readWebpDimensions(
        reader: BoundedSegmentReader,
        fourCc: String,
        chunkSize: Long,
    ): Pair<Int, Int>? {
        fun u24leAt(buf: ByteArray, off: Int) =
            (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8) or
                ((buf[off + 2].toInt() and 0xFF) shl 16)
        fun u16leAt(buf: ByteArray, off: Int) =
            (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)
        return try {
            when (fourCc) {
                "VP8X" -> {
                    if (chunkSize < 10) return null
                    val buf = reader.readBytes(10) ?: return null
                    Pair(u24leAt(buf, 4) + 1, u24leAt(buf, 7) + 1)
                }

                "VP8L" -> {
                    if (chunkSize < 5) return null
                    val buf = reader.readBytes(5) ?: return null
                    if ((buf[0].toInt() and 0xFF) != 0x2F) return null
                    val packed = (buf[1].toInt() and 0xFF) or
                        ((buf[2].toInt() and 0xFF) shl 8) or
                        ((buf[3].toInt() and 0xFF) shl 16) or
                        ((buf[4].toInt() and 0xFF) shl 24)
                    Pair((packed and 0x3FFF) + 1, ((packed ushr 14) and 0x3FFF) + 1)
                }

                "VP8 " -> {
                    if (chunkSize < 10) return null
                    val buf = reader.readBytes(10) ?: return null
                    if ((buf[3].toInt() and 0xFF) != 0x9D ||
                        (buf[4].toInt() and 0xFF) != 0x01 ||
                        (buf[5].toInt() and 0xFF) != 0x2A
                    ) {
                        return null
                    }
                    Pair(u16leAt(buf, 6) and 0x3FFF, u16leAt(buf, 8) and 0x3FFF)
                }

                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    // -- HEIF/AVIF (ISO-BMFF) ------------------------------------------------------

    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heif", "heim", "heis", "hevc", "hevx",
        "mif1", "mif2", "msf1", "avif", "avis", "avci", "avcs",
    )

    /**
     * Conservative ISO-BMFF carving: boxes must tile exactly from the
     * candidate start; a complete `ftyp` (compatible major brand) +
     * `meta` + media payload (`mdat` or sequence items) must be present.
     * The decode gate in the validation pipeline still decides — many
     * devices cannot decode AVIF/HEIC sampled, and those segments are
     * rejected honestly rather than published undecodable.
     */
    private fun parseHeif(reader: BoundedSegmentReader, start: Long): SegmentParseOutcome {
        var boxCount = 0
        var sawMeta = false
        var sawMedia = false
        var first = true
        var majorBrand: String? = null
        while (true) {
            val size32 = reader.u32be() ?: break
            val typeBytes = reader.readBytes(4) ?: break
            val type = typeBytes.toString(Charsets.US_ASCII)
            var headerSize = 8L
            var boxSize: Long = size32
            if (size32 == 1L) {
                val large = reader.u32be() ?: break
                val largeHigh = reader.u32be() ?: break
                boxSize = (largeHigh shl 32) or large
                headerSize = 16L
            }
            if (boxSize == 0L) {
                // Extends to EOF: only acceptable as the final box.
                if (!first && sawMeta && sawMedia) {
                    while (reader.read() >= 0) {
                        // Consume to container EOF as the segment end.
                    }
                    return SegmentParseOutcome.Valid(
                        formatForBrand(majorBrand),
                        (reader.position - start).coerceAtLeast(1),
                    )
                }
                return SegmentParseOutcome.Invalid
            }
            if (boxSize < headerSize) return SegmentParseOutcome.Invalid
            val remaining = boxSize - headerSize
            if (first) {
                if (type != "ftyp") return SegmentParseOutcome.Invalid
                if (remaining < 8) return SegmentParseOutcome.Invalid
                val brandBytes = reader.readBytes(8) ?: return SegmentParseOutcome.Truncated
                val major = brandBytes.copyOfRange(0, 4)
                    .toString(Charsets.US_ASCII).lowercase()
                if (major !in HEIF_BRANDS) return SegmentParseOutcome.Invalid
                majorBrand = major
                if (remaining - 8 > 0 && !reader.skip(remaining - 8)) {
                    return SegmentParseOutcome.Truncated
                }
            } else {
                if (!reader.skip(remaining)) {
                    // EOF inside a box: the segment is truncated.
                    return SegmentParseOutcome.Truncated
                }
            }
            boxCount++
            if (type == "meta") sawMeta = true
            if (type == "mdat" || type == "mif1") sawMedia = true
            first = false
            // Segment ends at a clean box boundary when the following
            // bytes cannot start another box of a plausible image file:
            // peek the next header; EOF or garbage ends the segment.
            val nextStart = reader.position
            val peek = BoundedSegmentReader(
                // Reopen via the same source at the peek position.
                reader.source, nextStart, 8,
            )
            val peekSize = peek.u32be()
            val peekType = peek.readBytes(4)
            peek.close()
            val plausible = peekSize != null && peekType != null &&
                peekSize >= 8 &&
                peekType.all { (it.toInt() and 0xFF) in 0x20..0x7E }
            if (!plausible) {
                return if (boxCount >= 2 && sawMeta && sawMedia) {
                    SegmentParseOutcome.Valid(
                        formatForBrand(majorBrand), reader.position - start,
                    )
                } else {
                    SegmentParseOutcome.Invalid
                }
            }
            // Continue walking from reader.position (peek did not consume).
        }
        // EOF reached while expecting another box header.
        return if (boxCount >= 2 && sawMeta && sawMedia) {
            SegmentParseOutcome.Valid(formatForBrand(majorBrand), reader.position - start)
        } else {
            SegmentParseOutcome.Truncated
        }
    }

    private fun formatForBrand(brand: String?): ImageFormat = when (brand) {
        "avif", "avis", "avci", "avcs" -> ImageFormat.AVIF
        else -> ImageFormat.HEIF
    }

}

/**
 * Bridges carved segments into the genuine Phase 2 validation pipeline:
 * the validator hashes and decode-probes exactly [length] bytes starting
 * at [offset], reopened from the authorised container on every open.
 * Stale offsets simply fail validation (short reads), never substitute
 * different bytes.
 */
object SegmentValidation {

    fun openSegment(
        source: ContainerByteSource,
        offset: Long,
        length: Long,
    ): InputStream? {
        val stream = source.openAt(offset) ?: return null
        return LimitingInputStream(stream, length)
    }

    fun validator(
        source: ContainerByteSource,
        offset: Long,
        length: Long,
        prober: DecodeProber? = null,
    ): CandidateContentValidator {
        val opener = ContentOpener { _ -> openSegment(source, offset, length) }
        return ResolverCandidateContentValidator(
            opener = opener,
            // Exact-range carving (§5): streamingSource stays null
            // explicitly — the prober may only ever see this segment's
            // bounded opener, never a whole-host URI/file source.
            prober = prober ?: AndroidDecodeProber(
                opener = opener,
                streamingSource = null,
            ),
        )
    }

    /** Production validator factory used by the carving source. */
    fun productionValidator(
        source: ContainerByteSource,
    ): (offset: Long, length: Long) -> CandidateContentValidator = { offset, length ->
        validator(source, offset, length)
    }
}
