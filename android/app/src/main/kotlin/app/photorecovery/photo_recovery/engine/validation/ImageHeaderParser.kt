package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.ImageFormat

/** Parsed structural header facts for one image byte stream. */
data class ParsedHeader(
    val format: ImageFormat,
    val widthPx: Int? = null,
    val heightPx: Int? = null,
)

/**
 * Pure, bounded structural header parsing for supported still-image formats.
 *
 * This reads only the leading bytes already captured by the streaming
 * validator (at most a few hundred KiB): signatures alone are never enough
 * to publish a candidate — dimensions here are advisory until the sampled
 * decode probe confirms them — but a missing/contradictory signature or a
 * truncated segment walk rejects the content before any decode is attempted.
 * No allocation scales with the source image size.
 */
object ImageHeaderParser {

    /** Maximum header bytes the streaming validator captures for parsing. */
    const val HEADER_CAPTURE_BYTES = 256 * 1024

    fun parse(bytes: ByteArray): ParsedHeader? {
        if (bytes.isEmpty()) return null
        sniffJpeg(bytes)?.let { return it }
        sniffPng(bytes)?.let { return it }
        sniffWebP(bytes)?.let { return it }
        sniffGif(bytes)?.let { return it }
        sniffHeifFamily(bytes)?.let { return it }
        return null
    }

    private fun sniffJpeg(b: ByteArray): ParsedHeader? {
        if (b.size < 4 || b.u8(0) != 0xFF || b.u8(1) != 0xD8) return null
        var offset = 2
        while (offset + 1 < b.size) {
            // Find marker prefix, skipping fill bytes.
            if (b.u8(offset) != 0xFF) return null
            var markerIndex = offset + 1
            while (markerIndex < b.size && b.u8(markerIndex) == 0xFF) markerIndex++
            if (markerIndex >= b.size) return null
            val marker = b.u8(markerIndex)
            offset = markerIndex + 1
            when (marker) {
                0xD9 -> return null // EOI before any SOF.
                0xDA -> return null // SOS before any SOF: no dimensions proven.
                0x01, in 0xD0..0xD8 -> continue // Standalone markers carry no length.
                else -> Unit
            }
            if (offset + 1 >= b.size) return null
            val segmentLength = b.u16be(offset)
            if (segmentLength < 2) return null
            val segmentEnd = offset + segmentLength
            if (marker in SOF_MARKERS) {
                if (segmentLength < 7 || segmentEnd > b.size) return null
                val height = b.u16be(offset + 3)
                val width = b.u16be(offset + 5)
                if (width <= 0 || height <= 0) return null
                return ParsedHeader(ImageFormat.JPEG, width, height)
            }
            if (segmentEnd > b.size) return null // Truncated segment.
            offset = segmentEnd
        }
        return null
    }

    private fun sniffPng(b: ByteArray): ParsedHeader? {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        if (b.size < 24 || !signature.indices.all { b[it] == signature[it] }) return null
        if (b.ascii(12, 4) != "IHDR") return null
        val width = b.u32be(16)
        val height = b.u32be(20)
        if (width <= 0 || height <= 0 || width > MAX_DIMENSION_PX || height > MAX_DIMENSION_PX) {
            return null
        }
        return ParsedHeader(ImageFormat.PNG, width, height)
    }

    private fun sniffWebP(b: ByteArray): ParsedHeader? {
        if (b.size < 21 || b.ascii(0, 4) != "RIFF" || b.ascii(8, 4) != "WEBP") return null
        return when (b.ascii(12, 4)) {
            "VP8X" -> {
                if (b.size < 30) return null
                val width = b.u24le(24) + 1
                val height = b.u24le(27) + 1
                if (width <= 0 || height <= 0) return null
                ParsedHeader(ImageFormat.WEBP, width, height)
            }
            "VP8 " -> {
                if (b.size < 30) return null
                if (!(b.u8(23) == 0x9D && b.u8(24) == 0x01 && b.u8(25) == 0x2A)) return null
                val width = b.u16le(26) and 0x3FFF
                val height = b.u16le(28) and 0x3FFF
                if (width <= 0 || height <= 0) return null
                ParsedHeader(ImageFormat.WEBP, width, height)
            }
            "VP8L" -> {
                if (b.size < 25 || b.u8(20) != 0x2F) return null
                val packed = b.u32le(21)
                val width = (packed and 0x3FFF) + 1
                val height = ((packed shr 14) and 0x3FFF) + 1
                ParsedHeader(ImageFormat.WEBP, width, height)
            }
            else -> ParsedHeader(ImageFormat.WEBP)
        }
    }

    private fun sniffGif(b: ByteArray): ParsedHeader? {
        if (b.size < 10) return null
        val magic = b.ascii(0, 6)
        if (magic != "GIF87a" && magic != "GIF89a") return null
        val width = b.u16le(6)
        val height = b.u16le(8)
        if (width <= 0 || height <= 0) return null
        return ParsedHeader(ImageFormat.GIF, width, height)
    }

    private fun sniffHeifFamily(b: ByteArray): ParsedHeader? {
        if (b.size < 12 || b.ascii(4, 4) != "ftyp") return null
        val brand = b.ascii(8, 4)
        val format = when (brand) {
            in HEIF_BRANDS -> ImageFormat.HEIF
            in AVIF_BRANDS -> ImageFormat.AVIF
            else -> return null
        }
        // Best-effort ispe dimensions: <size>"ispe"<ver/flags><width><height>.
        // The decode probe remains authoritative when this is absent.
        var i = 8
        while (i + 16 <= b.size) {
            if (b.ascii(i, 4) == "ispe") {
                val width = b.u32be(i + 8)
                val height = b.u32be(i + 12)
                if (width in 1..MAX_DIMENSION_PX && height in 1..MAX_DIMENSION_PX) {
                    return ParsedHeader(format, width, height)
                }
                return ParsedHeader(format)
            }
            i++
        }
        return ParsedHeader(format)
    }

    private val SOF_MARKERS = setOf(
        0xC0, 0xC1, 0xC2, 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF,
    )
    private val HEIF_BRANDS = setOf(
        "heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "mif2", "msf1",
    )
    private val AVIF_BRANDS = setOf("avif", "avis", "avci", "avcs")

    private const val MAX_DIMENSION_PX = 100_000

    private fun ByteArray.u8(index: Int): Int = this[index].toInt() and 0xFF

    private fun ByteArray.u16be(index: Int): Int =
        (u8(index) shl 8) or u8(index + 1)

    private fun ByteArray.u16le(index: Int): Int =
        u8(index) or (u8(index + 1) shl 8)

    private fun ByteArray.u24le(index: Int): Int =
        u8(index) or (u8(index + 1) shl 8) or (u8(index + 2) shl 16)

    private fun ByteArray.u32be(index: Int): Int =
        (u8(index) shl 24) or (u8(index + 1) shl 16) or
            (u8(index + 2) shl 8) or u8(index + 3)

    private fun ByteArray.u32le(index: Int): Int =
        u8(index) or (u8(index + 1) shl 8) or (u8(index + 2) shl 16) or
            (u8(index + 3) shl 24)

    private fun ByteArray.ascii(start: Int, length: Int): String {
        if (start < 0 || start + length > size) return ""
        return String(this, start, length, Charsets.US_ASCII)
    }
}
