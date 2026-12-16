package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.ImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.CRC32

/**
 * Phase 4 carving engine over deterministic synthetic fixtures: exact
 * offsets/lengths, chunk-boundary signatures, structural validity per
 * format, truncation vs corruption discrimination, and bounded segment
 * reads. These fixtures prove parser behaviour only — synthetic coverage
 * is not device evidence, and no test here executes Android decoders.
 */
class BinaryCarvingEngineTest {

    // -- fixtures ---------------------------------------------------------------

    private class BytesSource(private val bytes: ByteArray) : ContainerByteSource {
        override fun length(): Long = bytes.size.toLong()
        override fun openAt(offset: Long): InputStream? {
            if (offset < 0 || offset > bytes.size) return null
            return ByteArrayInputStream(bytes, offset.toInt(), (bytes.size - offset).toInt())
        }
    }

    private fun u16be(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u16le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun u24le(v: Int) =
        byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte())
    private fun u32be(v: Long) = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )
    private fun u32le(v: Long) = byteArrayOf(
        v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
    )

    /** Minimal structurally sound JPEG (SOI + SOF0 + SOS + entropy + EOI). */
    private fun jpeg(
        width: Int = 640,
        height: Int = 480,
        entropy: ByteArray = byteArrayOf(0x11, 0x22, 0xFF.toByte(), 0x00, 0x33),
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        // SOF0: length 17 (incl. length field), precision, H, W, 3 comps.
        out.write(byteArrayOf(0xFF.toByte(), 0xC0.toByte()))
        out.write(u16be(17))
        out.write(0x08)
        out.write(u16be(height))
        out.write(u16be(width))
        out.write(byteArrayOf(0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01))
        // SOS: length 12, header 10 bytes, then entropy data.
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte()))
        out.write(u16be(12))
        out.write(byteArrayOf(0x03, 0x01, 0x00, 0x02, 0x11, 0x03, 0x11, 0x00, 0x3F, 0x00))
        out.write(entropy)
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        return u32be(data.size.toLong()) + typeBytes + data + u32be(crc.value)
    }

    /** Minimal structurally sound PNG (IHDR + IDAT junk + IEND, real CRCs). */
    private fun png(width: Int = 4, height: Int = 3): ByteArray {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        val ihdr = u32be(width.toLong()) + u32be(height.toLong()) +
            byteArrayOf(8, 2, 0, 0, 0)
        return signature +
            pngChunk("IHDR", ihdr) +
            pngChunk("IDAT", byteArrayOf(0x78, 0x01, 0x02, 0x03)) +
            pngChunk("IEND", ByteArray(0))
    }

    private fun gif(width: Int = 7, height: Int = 5): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        out.write(u16le(width))
        out.write(u16le(height))
        out.write(byteArrayOf(0x70, 0, 0)) // packed (no GCT), bg, aspect
        // Image descriptor + LZW min code 2 + one sub-block + terminator.
        out.write(0x2C)
        out.write(u16le(0))
        out.write(u16le(0))
        out.write(u16le(width))
        out.write(u16le(height))
        out.write(0) // packed: no LCT
        out.write(0x02)
        out.write(byteArrayOf(0x02, 0x4C, 0x01))
        out.write(0x00)
        out.write(0x3B)
        return out.toByteArray()
    }

    private fun riffChunk(fourCc: String, data: ByteArray): ByteArray {
        var chunk = fourCc.toByteArray(Charsets.US_ASCII) +
            u32le(data.size.toLong()) + data
        if (data.size % 2 == 1) chunk += byteArrayOf(0)
        return chunk
    }

    private fun webpVp8l(width: Int = 5, height: Int = 7): ByteArray {
        val packed = (width - 1) or ((height - 1) shl 14)
        val data = byteArrayOf(0x2F) + u32le(packed.toLong())
        val body = riffChunk("VP8L", data)
        return "RIFF".toByteArray(Charsets.US_ASCII) +
            u32le((4 + body.size).toLong()) +
            "WEBP".toByteArray(Charsets.US_ASCII) + body
    }

    private fun webpVp8(width: Int = 640, height: Int = 480): ByteArray {
        val data = byteArrayOf(0x10, 0x00, 0x00, 0x9D.toByte(), 0x01, 0x2A) +
            u16le(width) + u16le(height)
        val body = riffChunk("VP8 ", data)
        return "RIFF".toByteArray(Charsets.US_ASCII) +
            u32le((4 + body.size).toLong()) +
            "WEBP".toByteArray(Charsets.US_ASCII) + body
    }

    private fun webpVp8x(width: Int = 300, height: Int = 200): ByteArray {
        val data = byteArrayOf(0, 0, 0, 0) + u24le(width - 1) + u24le(height - 1)
        val body = riffChunk("VP8X", data)
        return "RIFF".toByteArray(Charsets.US_ASCII) +
            u32le((4 + body.size).toLong()) +
            "WEBP".toByteArray(Charsets.US_ASCII) + body
    }

    private fun box(type: String, payload: ByteArray): ByteArray =
        u32be((8 + payload.size).toLong()) +
            type.toByteArray(Charsets.US_ASCII) + payload

    private fun heif(brand: String = "heic", withMeta: Boolean = true): ByteArray {
        val ftypPayload = brand.toByteArray(Charsets.US_ASCII) +
            u32be(0) + brand.toByteArray(Charsets.US_ASCII)
        var out = box("ftyp", ftypPayload)
        if (withMeta) out += box("meta", byteArrayOf(0, 0, 0, 0))
        out += box("mdat", ByteArray(16) { it.toByte() })
        return out
    }

    private fun junk(size: Int, seed: Int = 0x41): ByteArray =
        ByteArray(size) { (seed + it % 13).toByte() }

    private fun parseAt(
        bytes: ByteArray,
        offset: Long,
        hint: ImageFormat,
        budgets: CarvingBudgets = CarvingBudgets(),
    ) = SegmentParsers.parse(BytesSource(bytes), offset, budgets, hint)

    // -- JPEG -------------------------------------------------------------------

    @Test
    fun jpegParsesWithExactLengthAndDimensions() {
        val container = junk(37) + jpeg(640, 480) + junk(11)
        val outcome = parseAt(container, 37, ImageFormat.JPEG)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(ImageFormat.JPEG, outcome.format)
        assertEquals(jpeg().size.toLong(), outcome.length)
        assertEquals(640, outcome.widthPx)
        assertEquals(480, outcome.heightPx)
    }

    @Test
    fun jpegWithoutEoiIsTruncated() {
        val bytes = jpeg().copyOfRange(0, jpeg().size - 2)
        assertEquals(SegmentParseOutcome.Truncated, parseAt(bytes, 0, ImageFormat.JPEG))
    }

    @Test
    fun jpegWithZeroDimensionIsInvalid() {
        assertEquals(
            SegmentParseOutcome.Invalid,
            parseAt(jpeg(width = 0), 0, ImageFormat.JPEG),
        )
    }

    @Test
    fun jpegSignatureInsideEntropyIsNotAValidSegmentEnd() {
        // A raw FF D8 inside scan data ends the entropy scan as a new
        // marker, which the marker loop then rejects (duplicate SOI).
        val bytes = jpeg(entropy = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01))
        assertEquals(SegmentParseOutcome.Invalid, parseAt(bytes, 0, ImageFormat.JPEG))
    }

    @Test
    fun falseJpegSignatureInTextIsInvalidNotTruncated() {
        val bytes = 0xFF.toByteArray() + "not an image at all........".toByteArray()
        assertEquals(SegmentParseOutcome.Invalid, parseAt(bytes, 0, ImageFormat.JPEG))
    }

    // -- PNG --------------------------------------------------------------------

    @Test
    fun pngParsesWithCrcAndExactLength() {
        val container = junk(9) + png(4, 3) + junk(4)
        val outcome = parseAt(container, 9, ImageFormat.PNG)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(png().size.toLong(), outcome.length)
        assertEquals(4, outcome.widthPx)
        assertEquals(3, outcome.heightPx)
    }

    @Test
    fun pngWithCorruptCrcIsInvalid() {
        val bytes = png()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        assertEquals(SegmentParseOutcome.Invalid, parseAt(bytes, 0, ImageFormat.PNG))
    }

    @Test
    fun pngCutBeforeIendIsTruncated() {
        val bytes = png().copyOfRange(0, png().size - 6)
        assertEquals(SegmentParseOutcome.Truncated, parseAt(bytes, 0, ImageFormat.PNG))
    }

    @Test
    fun pngWithoutIhdrFirstIsInvalid() {
        val signature = png().copyOfRange(0, 8)
        val bytes = signature + pngChunk("IDAT", byteArrayOf(1, 2, 3))
        assertEquals(SegmentParseOutcome.Invalid, parseAt(bytes, 0, ImageFormat.PNG))
    }

    // -- GIF / WebP ---------------------------------------------------------------

    @Test
    fun gifParsesToTrailer() {
        val container = junk(5) + gif(7, 5)
        val outcome = parseAt(container, 5, ImageFormat.GIF)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(gif().size.toLong(), outcome.length)
        assertEquals(7, outcome.widthPx)
        assertEquals(5, outcome.heightPx)
    }

    @Test
    fun gifWithoutTrailerIsTruncated() {
        val bytes = gif().copyOfRange(0, gif().size - 1)
        assertEquals(SegmentParseOutcome.Truncated, parseAt(bytes, 0, ImageFormat.GIF))
    }

    @Test
    fun webpVp8lDimensionsAndLength() {
        val container = junk(3) + webpVp8l(5, 7) + junk(2)
        val outcome = parseAt(container, 3, ImageFormat.WEBP)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(webpVp8l().size.toLong(), outcome.length)
        assertEquals(5, outcome.widthPx)
        assertEquals(7, outcome.heightPx)
    }

    @Test
    fun webpVp8AndVp8xDimensions() {
        val vp8 = parseAt(webpVp8(640, 480), 0, ImageFormat.WEBP)
        assertTrue(vp8 is SegmentParseOutcome.Valid)
        vp8 as SegmentParseOutcome.Valid
        assertEquals(640, vp8.widthPx)
        assertEquals(480, vp8.heightPx)

        val vp8x = parseAt(webpVp8x(300, 200), 0, ImageFormat.WEBP)
        assertTrue(vp8x is SegmentParseOutcome.Valid)
        vp8x as SegmentParseOutcome.Valid
        assertEquals(300, vp8x.widthPx)
        assertEquals(200, vp8x.heightPx)
    }

    @Test
    fun webpWithUnknownFirstChunkIsInvalid() {
        val body = riffChunk("JUNK", byteArrayOf(1, 2, 3, 4))
        val bytes = "RIFF".toByteArray() + u32le((4 + body.size).toLong()) +
            "WEBP".toByteArray() + body
        assertEquals(SegmentParseOutcome.Invalid, parseAt(bytes, 0, ImageFormat.WEBP))
    }

    @Test
    fun webpRiffSizeBeyondContainerIsTruncated() {
        val bytes = webpVp8l()
        val cut = bytes.copyOfRange(0, bytes.size - 3)
        assertEquals(SegmentParseOutcome.Truncated, parseAt(cut, 0, ImageFormat.WEBP))
    }

    // -- HEIF/AVIF ----------------------------------------------------------------

    @Test
    fun heifBoxesTileExactlyToValidSegment() {
        // Non-printable tail cannot be mistaken for a plausible ISO-BMFF
        // box header after the valid HEIF boxes.
        val container = junk(6) + heif() + junk(9, seed = 0x01)
        val outcome = parseAt(container, 6, ImageFormat.HEIF)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(ImageFormat.HEIF, outcome.format)
        assertEquals(heif().size.toLong(), outcome.length)
    }

    @Test
    fun avifBrandYieldsAvifFormat() {
        val outcome = parseAt(heif(brand = "avif"), 0, ImageFormat.AVIF)
        assertTrue(outcome is SegmentParseOutcome.Valid)
        outcome as SegmentParseOutcome.Valid
        assertEquals(ImageFormat.AVIF, outcome.format)
    }

    @Test
    fun heifWithoutMetaIsInvalid() {
        assertEquals(
            SegmentParseOutcome.Invalid,
            parseAt(heif(withMeta = false), 0, ImageFormat.HEIF),
        )
    }

    // -- scanner ------------------------------------------------------------------

    @Test
    fun scannerFindsSignaturesAcrossChunkBoundariesExactlyOnce() {
        // 64-byte chunks; PNG signature starts at 60 (straddles 64),
        // JPEG SOI at 127/128 (straddles the second boundary).
        val budgets = CarvingBudgets(chunkBytes = 64)
        // Pad the middle junk so the JPEG SOI lands at 127 (FF at the
        // last byte of chunk [64,128), D8 at the first of the next).
        val padNeeded = (127 - (60 + png().size)).toInt()
        val padded = junk(60) + png() + junk(padNeeded) + jpeg()
        val expectedJpeg = (60 + png().size + padNeeded).toLong()
        assertEquals(127L, expectedJpeg)

        val result = SignatureScanner.scan(
            input = ByteArrayInputStream(padded),
            budgets = budgets,
            checkActive = {},
        )
        val offsets = result.matches.map { it.offset }
        assertEquals(listOf(60L, expectedJpeg), offsets)
        assertEquals(1, offsets.count { it == 60L })
        assertEquals(padded.size.toLong(), result.bytesScanned)
        assertTrue(!result.budgetLimited)
    }

    @Test
    fun scannerLocatesMultipleImagesInOneContainerInOrder() {
        val container = junk(10) + jpeg() + junk(20) + png() + junk(4) + gif()
        val result = SignatureScanner.scan(
            input = ByteArrayInputStream(container),
            budgets = CarvingBudgets(),
            checkActive = {},
        )
        val expected = listOf(
            10L,
            10L + jpeg().size + 20,
            10L + jpeg().size + 20 + png().size + 4,
        )
        assertEquals(expected, result.matches.map { it.offset })
        assertEquals(
            listOf(ImageFormat.JPEG, ImageFormat.PNG, ImageFormat.GIF),
            result.matches.map { it.formatHint },
        )
    }

    @Test
    fun scannerResumeSkipsPriorOffsetsAndPositionsAbsolutely() {
        // Phase 9 (§16): a continued scan starts at an absolute offset,
        // never re-reports offsets an earlier partial scan processed,
        // and reports an absolute end position for the next resume.
        val jpegAt = 40L
        val pngAt = jpegAt + jpeg().size + 30
        val container = junk(40) + jpeg() + junk(30) + png() + junk(10)
        val resumePoint = pngAt - SignatureScanner.OVERLAP_BYTES

        val resumed = SignatureScanner.scan(
            ByteArrayInputStream(
                container,
                resumePoint.toInt(),
                container.size - resumePoint.toInt(),
            ),
            CarvingBudgets(),
            {},
            startOffset = resumePoint,
            priorOffsets = setOf(jpegAt),
        )
        assertEquals(listOf(pngAt), resumed.matches.map { it.offset })
        assertEquals(
            container.size - resumePoint,
            resumed.bytesScanned,
        )
        assertEquals(container.size.toLong(), resumed.endOffset)
        assertTrue(!resumed.budgetLimited)

        // Same exclusion when scanning from the start with prior offsets.
        val fromStart = SignatureScanner.scan(
            ByteArrayInputStream(container),
            CarvingBudgets(),
            {},
            priorOffsets = setOf(jpegAt),
        )
        assertEquals(listOf(pngAt), fromStart.matches.map { it.offset })
        assertEquals(container.size.toLong(), fromStart.endOffset)
    }

    @Test
    fun matchRetentionLimitReturnsCursorAtFirstPendingSignature() {
        val one = junk(9) + jpeg()
        val twoAt = one.size + 7
        val container = one + junk(7) + png() + junk(11) + gif()
        val budgets = CarvingBudgets(
            maxMatchesCollected = 1,
            maxContainerScanBytes = container.size.toLong(),
            chunkBytes = 1024,
        )
        val first = SignatureScanner.scan(
            input = ByteArrayInputStream(container),
            budgets = budgets,
            checkActive = {},
        )
        assertEquals(listOf(9L), first.matches.map { it.offset })
        assertTrue(first.budgetLimited)
        // The cursor is the first unreturned match, not the scanner's
        // read-ahead chunk end; that pending signature cannot be skipped.
        assertEquals(twoAt.toLong(), first.endOffset)

        val resume = maxOf(0L, first.endOffset - SignatureScanner.OVERLAP_BYTES)
        val second = SignatureScanner.scan(
            ByteArrayInputStream(container, resume.toInt(), container.size - resume.toInt()),
            budgets,
            {},
            startOffset = resume,
            priorOffsets = first.matches.map { it.offset }.toSet(),
        )
        assertEquals(twoAt.toLong(), second.matches.first().offset)
        assertTrue(second.endOffset > first.endOffset)
    }

    @Test
    fun continuationRequiresExactContentFingerprintNotSizeOrTimestamp() {
        val store = CarvingContinuationStore()
        val contentHash = "ab".repeat(32)
        store.save(
            "ALL|volume|host",
            CarvingContinuationStore.State(
                nextOffset = 4096L,
                containerLength = 8192L,
                lastModifiedMs = 1234L,
                contentSha256 = contentHash,
                processedOffsets = setOf(10L, 20L),
            ),
        )
        // Matching length and mtime cannot authorize reuse; only complete
        // byte-for-byte-equivalent SHA-256 does.
        assertNull(store.load("ALL|volume|host", "cd".repeat(32)))
        assertNull(store.peek("ALL|volume|host"))
        store.save(
            "ALL|volume|host",
            CarvingContinuationStore.State(
                nextOffset = 4096L,
                containerLength = 8192L,
                lastModifiedMs = 1234L,
                contentSha256 = contentHash,
                processedOffsets = setOf(10L, 20L),
            ),
        )
        assertEquals(4096L, store.load("ALL|volume|host", contentHash)?.nextOffset)
        // Scope-specific keying cannot transfer another scope's offsets.
        assertNull(store.peek("PHOTO|volume|host"))
        assertEquals(8192, CarvingContinuationStore.MAX_PROCESSED_OFFSETS)

        val bounded = CarvingContinuationStore()
        repeat(CarvingContinuationStore.MAX_CONTAINER_CHECKPOINTS) { index ->
            assertTrue(
                bounded.save(
                    "host-$index",
                    CarvingContinuationStore.State(
                        nextOffset = 1L,
                        containerLength = 2L,
                        lastModifiedMs = 1L,
                        contentSha256 = contentHash,
                        processedOffsets = emptySet(),
                    ),
                ),
            )
        }
        assertTrue(
            !bounded.save(
                "overflow",
                CarvingContinuationStore.State(
                    nextOffset = 1L,
                    containerLength = 2L,
                    lastModifiedMs = 1L,
                    contentSha256 = contentHash,
                    processedOffsets = emptySet(),
                ),
            ),
        )
        assertEquals(CarvingContinuationStore.MAX_CONTAINER_CHECKPOINTS, bounded.size)
    }

    @Test
    fun scannerReportsBudgetLimitInsteadOfSilentlyTruncating() {
        val container = junk(500) + jpeg()
        val budgets = CarvingBudgets(maxContainerScanBytes = 100)
        val result = SignatureScanner.scan(
            input = ByteArrayInputStream(container),
            budgets = budgets,
            checkActive = {},
        )
        assertTrue(result.budgetLimited)
        assertEquals(100L, result.bytesScanned)
    }

    // -- bounded segment validation ----------------------------------------------

    @Test
    fun openSegmentYieldsExactlyTheBoundedRange() {
        val source = BytesSource(junk(100))
        val stream = SegmentValidation.openSegment(source, 90, 25)!!
        val read = stream.readBytes()
        // Only 10 bytes remain in the container; the limiter never
        // fabricates the missing 15.
        assertEquals(10, read.size)
    }
}

private fun Int.toByteArray(): ByteArray = byteArrayOf(toByte())
