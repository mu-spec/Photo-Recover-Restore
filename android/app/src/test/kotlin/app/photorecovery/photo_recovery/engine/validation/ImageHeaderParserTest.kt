package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.ImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageHeaderParserTest {

    private fun jpeg(width: Int, height: Int): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
        (height shr 8).toByte(), height.toByte(),
        (width shr 8).toByte(), width.toByte(),
        0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
    )

    private fun png(width: Int, height: Int): ByteArray {
        fun be32(value: Int): List<Byte> = listOf(
            (value shr 24).toByte(), (value shr 16).toByte(),
            (value shr 8).toByte(), value.toByte(),
        )
        val bytes = mutableListOf<Byte>(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 13,
        )
        bytes += "IHDR".toByteArray(Charsets.US_ASCII).toList()
        bytes += be32(width)
        bytes += be32(height)
        return bytes.toByteArray()
    }

    private fun webpVp8x(width: Int, height: Int): ByteArray {
        val out = mutableListOf<Byte>()
        out += "RIFF".toByteArray(Charsets.US_ASCII).toList()
        out += byteArrayOf(22, 0, 0, 0).toList()
        out += "WEBPVP8X".toByteArray(Charsets.US_ASCII).toList()
        out += byteArrayOf(10, 0, 0, 0, 0, 0, 0, 0).toList()
        val w = width - 1
        val h = height - 1
        out += byteArrayOf(w.toByte(), (w shr 8).toByte(), (w shr 16).toByte()).toList()
        out += byteArrayOf(h.toByte(), (h shr 8).toByte(), (h shr 16).toByte()).toList()
        return out.toByteArray()
    }

    private fun webpVp8l(width: Int, height: Int): ByteArray {
        val packed = (width - 1) or ((height - 1) shl 14)
        val out = mutableListOf<Byte>()
        out += "RIFF".toByteArray(Charsets.US_ASCII).toList()
        out += byteArrayOf(17, 0, 0, 0).toList()
        out += "WEBPVP8L".toByteArray(Charsets.US_ASCII).toList()
        // VP8L chunk header declares a five-byte payload: signature + dims.
        out += byteArrayOf(5, 0, 0, 0).toList()
        out += byteArrayOf(0x2F).toList()
        out += byteArrayOf(
            packed.toByte(), (packed shr 8).toByte(),
            (packed shr 16).toByte(), (packed shr 24).toByte(),
        ).toList()
        return out.toByteArray()
    }

    private fun gif(width: Int, height: Int): ByteArray {
        val out = mutableListOf<Byte>()
        out += "GIF89a".toByteArray(Charsets.US_ASCII).toList()
        out += byteArrayOf(width.toByte(), (width shr 8).toByte()).toList()
        out += byteArrayOf(height.toByte(), (height shr 8).toByte()).toList()
        return out.toByteArray()
    }

    private fun heif(brand: String): ByteArray {
        val out = mutableListOf<Byte>(0, 0, 0, 24)
        out += "ftyp".toByteArray(Charsets.US_ASCII).toList()
        out += brand.toByteArray(Charsets.US_ASCII).toList()
        out += byteArrayOf(0, 0, 0, 0).toList()
        return out.toByteArray()
    }

    @Test
    fun parsesJpegSofDimensions() {
        val parsed = ImageHeaderParser.parse(jpeg(4000, 3000))
        assertEquals(ImageFormat.JPEG, parsed?.format)
        assertEquals(4000, parsed?.widthPx)
        assertEquals(3000, parsed?.heightPx)
    }

    @Test
    fun parsesPngIhdrDimensions() {
        val parsed = ImageHeaderParser.parse(png(4000, 3000))
        assertEquals(ImageFormat.PNG, parsed?.format)
        assertEquals(4000, parsed?.widthPx)
        assertEquals(3000, parsed?.heightPx)
    }

    @Test
    fun parsesWebpVariants() {
        val vp8x = ImageHeaderParser.parse(webpVp8x(1920, 1080))
        assertEquals(ImageFormat.WEBP, vp8x?.format)
        assertEquals(1920, vp8x?.widthPx)
        assertEquals(1080, vp8x?.heightPx)

        val vp8l = ImageHeaderParser.parse(webpVp8l(301, 201))
        assertEquals(ImageFormat.WEBP, vp8l?.format)
        assertEquals(301, vp8l?.widthPx)
        assertEquals(201, vp8l?.heightPx)
    }

    @Test
    fun parsesGifDimensions() {
        val parsed = ImageHeaderParser.parse(gif(320, 240))
        assertEquals(ImageFormat.GIF, parsed?.format)
        assertEquals(320, parsed?.widthPx)
        assertEquals(240, parsed?.heightPx)
    }

    @Test
    fun parsesHeifAndAvifBrands() {
        assertEquals(ImageFormat.HEIF, ImageHeaderParser.parse(heif("heic"))?.format)
        assertEquals(ImageFormat.HEIF, ImageHeaderParser.parse(heif("mif1"))?.format)
        assertEquals(ImageFormat.AVIF, ImageHeaderParser.parse(heif("avif"))?.format)
        assertNull(ImageHeaderParser.parse(heif("xxxx")))
    }

    @Test
    fun rejectsGarbageEmptyAndTruncated() {
        assertNull(ImageHeaderParser.parse(byteArrayOf()))
        assertNull(ImageHeaderParser.parse("not an image at all".toByteArray()))
        assertNull(
            ImageHeaderParser.parse(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08),
            ),
        )
        // SOS before any SOF proves nothing.
        assertNull(
            ImageHeaderParser.parse(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 0x00, 0x08),
            ),
        )
    }
}
