package app.photorecovery.photo_recovery.engine.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Phase 4 EXIF thumbnail extraction over synthetic TIFF payloads in both
 * byte orders. Every malformed variant must yield null (never a guessed
 * range); only exact, in-bounds IFD1 ranges extract.
 */
class ExifThumbnailExtractorTest {

    private fun u16le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun u16be(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u32le(v: Long) = byteArrayOf(
        v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
    )
    private fun u32be(v: Long) = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )

    /**
     * Builds an APP1 payload: "Exif\0\0" + TIFF with IFD0 (orientation)
     * and IFD1 (thumbnail offset/length), then the thumbnail bytes.
     * [thumbLengthOverride] / [thumbOffsetDelta] craft malformed ranges.
     */
    private fun exifPayload(
        littleEndian: Boolean = true,
        orientation: Int = 6,
        thumbBytes: ByteArray = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte(),
        ),
        thumbOffsetDelta: Long = 0,
        thumbLengthOverride: Long? = null,
        withIfd1: Boolean = true,
        offsetTypeIsShort: Boolean = false,
    ): ByteArray {
        fun u16(v: Int) = if (littleEndian) u16le(v) else u16be(v)
        fun u32(v: Long) = if (littleEndian) u32le(v) else u32be(v)

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(
            'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(),
            'f'.code.toByte(), 0, 0,
        ))
        // TIFF header (offsets are TIFF-relative from here).
        out.write(if (littleEndian) "II".toByteArray() else "MM".toByteArray())
        out.write(u16(42))
        out.write(u32(8)) // IFD0 at 8
        // IFD0: one entry (orientation SHORT) + next-IFD pointer.
        val ifd0Entries = 1
        val ifd0Size = 2 + ifd0Entries * 12 + 4
        val ifd1Offset = 8 + ifd0Size
        out.write(u16(ifd0Entries))
        out.write(u16(0x0112)) // orientation
        out.write(u16(3)) // SHORT
        out.write(u32(1)) // count
        out.write(u16(orientation))
        out.write(byteArrayOf(0, 0)) // value-field padding
        out.write(u32(if (withIfd1) ifd1Offset.toLong() else 0))
        if (withIfd1) {
            val ifd1Entries = 2
            val ifd1Size = 2 + ifd1Entries * 12 + 4
            val thumbOffsetInTiff = (ifd1Offset + ifd1Size + thumbOffsetDelta)
            val thumbLength = thumbLengthOverride ?: thumbBytes.size.toLong()
            out.write(u16(ifd1Entries))
            // Thumbnail offset tag.
            out.write(u16(0x0201))
            out.write(u16(if (offsetTypeIsShort) 3 else 4))
            out.write(u32(1))
            if (offsetTypeIsShort) {
                out.write(u16(thumbOffsetInTiff.toInt()))
                out.write(byteArrayOf(0, 0))
            } else {
                out.write(u32(thumbOffsetInTiff))
            }
            // Thumbnail length tag.
            out.write(u16(0x0202))
            out.write(u16(4)) // LONG
            out.write(u32(1))
            out.write(u32(thumbLength))
            out.write(u32(0)) // no further IFD
        }
        out.write(thumbBytes)
        return out.toByteArray()
    }

    // Layout arithmetic (TIFF-relative): IFD0 at 8, size 18 → IFD1 at 26,
    // IFD1 size 30 → thumbnail at 56; payload offset = 6 + 56 = 62.

    @Test
    fun littleEndianThumbnailExtractsWithOrientation() {
        val payload = exifPayload(littleEndian = true, orientation = 6)
        val thumb = ExifThumbnailExtractor.extract(payload)
        assertNotNull(thumb)
        thumb!!
        assertEquals(62L, thumb.offsetInApp1Payload)
        assertEquals(4, thumb.lengthBytes)
        assertEquals(6, thumb.orientation)
    }

    @Test
    fun bigEndianThumbnailExtractsWithOrientation() {
        val payload = exifPayload(littleEndian = false, orientation = 3)
        val thumb = ExifThumbnailExtractor.extract(payload)
        assertNotNull(thumb)
        thumb!!
        assertEquals(62L, thumb.offsetInApp1Payload)
        assertEquals(4, thumb.lengthBytes)
        assertEquals(3, thumb.orientation)
    }

    @Test
    fun missingIfd1YieldsNull() {
        assertNull(ExifThumbnailExtractor.extract(exifPayload(withIfd1 = false)))
    }

    @Test
    fun outOfBoundsThumbnailLengthYieldsNull() {
        assertNull(
            ExifThumbnailExtractor.extract(
                exifPayload(thumbLengthOverride = 10_000),
            ),
        )
    }

    @Test
    fun outOfBoundsThumbnailOffsetYieldsNull() {
        assertNull(
            ExifThumbnailExtractor.extract(exifPayload(thumbOffsetDelta = 500)),
        )
    }

    @Test
    fun shortTypedThumbnailOffsetYieldsNull() {
        // Strict typing: offset/length must be LONGs (EXIF spec); a
        // SHORT-typed offset is malformed metadata, never guessed at.
        assertNull(
            ExifThumbnailExtractor.extract(exifPayload(offsetTypeIsShort = true)),
        )
    }

    @Test
    fun badPrefixAndBadMagicYieldNull() {
        val payload = exifPayload()
        val badPrefix = payload.copyOf()
        badPrefix[0] = 'X'.code.toByte()
        assertNull(ExifThumbnailExtractor.extract(badPrefix))

        val badMagic = payload.copyOf()
        badMagic[6 + 2] = 0xFF.toByte()
        assertNull(ExifThumbnailExtractor.extract(badMagic))
    }

    @Test
    fun truncatedPayloadYieldsNull() {
        // Cut inside IFD1: the IFD walk must fail bounds checks.
        val payload = exifPayload().copyOfRange(0, 40)
        assertNull(ExifThumbnailExtractor.extract(payload))
    }

    @Test
    fun invalidOrientationFallsBackToNormalButThumbnailStillExtracts() {
        val thumb = ExifThumbnailExtractor.extract(exifPayload(orientation = 99))
        assertNotNull(thumb)
        assertEquals(1, thumb!!.orientation)
    }
}
