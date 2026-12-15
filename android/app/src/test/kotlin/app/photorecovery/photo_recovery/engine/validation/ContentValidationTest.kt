package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentValidationTest {

    private fun pngBytes(width: Int = 4000, height: Int = 3000): ByteArray {
        fun be32(value: Int) = byteArrayOf(
            (value shr 24).toByte(), (value shr 16).toByte(),
            (value shr 8).toByte(), value.toByte(),
        )
        return byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0, 0, 0, 13,
        ) + "IHDR".toByteArray(Charsets.US_ASCII) + be32(width) + be32(height) +
            ByteArray(64) // trailing payload so size/hash are non-trivial
    }

    private fun validator(
        opener: ContentOpener,
        prober: DecodeProber = DecodeProber { _, header ->
            DecodeProbeResult(
                success = true,
                widthPx = header?.widthPx,
                heightPx = header?.heightPx,
                format = header?.format ?: ImageFormat.UNKNOWN,
            )
        },
    ): CandidateContentValidator = ResolverCandidateContentValidator(opener, prober)

    @Test
    fun validPngPassesWithMeasuredFacts() {
        val bytes = pngBytes()
        val result = validator(ContentOpener { ByteArrayInputStream(bytes) })
            .validate("content://media/external/images/media/1")
        assertEquals(ValidationStatus.VALID, result.status)
        assertEquals(ImageFormat.PNG, result.format)
        assertEquals(4000, result.widthPx)
        assertEquals(3000, result.heightPx)
        assertEquals(bytes.size.toLong(), result.sizeBytes)
        assertEquals(
            StreamHashing.hashAndCaptureHeader(ByteArrayInputStream(bytes)).sha256Hex,
            result.sha256,
        )
    }

    @Test
    fun missingStreamIsInvalidStructureIoError() {
        val result = validator(ContentOpener { null }).validate("content://x/1")
        assertEquals(ValidationStatus.INVALID_STRUCTURE, result.status)
        assertEquals(FailureReason.IO_ERROR, result.failureReason)
    }

    @Test
    fun permissionDeniedStreamMapsToPermissionReason() {
        val result = validator(
            ContentOpener { throw SecurityException("no access") },
        ).validate("content://x/1")
        assertEquals(ValidationStatus.INVALID_STRUCTURE, result.status)
        assertEquals(FailureReason.PERMISSION_DENIED, result.failureReason)
    }

    @Test
    fun nonImageBytesFailSignatureCheck() {
        val bytes = "definitely not an image".toByteArray()
        val result = validator(ContentOpener { ByteArrayInputStream(bytes) })
            .validate("content://x/1")
        assertEquals(ValidationStatus.INVALID_STRUCTURE, result.status)
        assertEquals(FailureReason.INVALID_IMAGE, result.failureReason)
        assertEquals(bytes.size.toLong(), result.sizeBytes)
    }

    @Test
    fun emptyStreamIsTruncated() {
        val result = validator(ContentOpener { ByteArrayInputStream(ByteArray(0)) })
            .validate("content://x/1")
        assertEquals(ValidationStatus.TRUNCATED, result.status)
    }

    @Test
    fun decodeProbeFailureIsDecodeFailed() {
        val result = validator(
            opener = ContentOpener { ByteArrayInputStream(pngBytes()) },
            prober = DecodeProber { _, header ->
                DecodeProbeResult(success = false, format = header?.format ?: ImageFormat.UNKNOWN)
            },
        ).validate("content://x/1")
        assertEquals(ValidationStatus.DECODE_FAILED, result.status)
        assertEquals(FailureReason.DECODE_FAILED, result.failureReason)
        assertEquals(ImageFormat.PNG, result.format)
    }

    @Test
    fun decoderFormatContradictingHeaderIsRejected() {
        val result = validator(
            opener = ContentOpener { ByteArrayInputStream(pngBytes()) },
            prober = DecodeProber { _, header ->
                DecodeProbeResult(
                    success = true,
                    widthPx = header?.widthPx,
                    heightPx = header?.heightPx,
                    format = ImageFormat.JPEG, // header says PNG: contradiction
                )
            },
        ).validate("content://x/1")
        assertEquals(ValidationStatus.INVALID_STRUCTURE, result.status)
        assertEquals(FailureReason.INVALID_IMAGE, result.failureReason)
    }

    @Test
    fun streamingHashMatchesKnownVector() {
        val hashed = StreamHashing.hashAndCaptureHeader(
            ByteArrayInputStream("abc".toByteArray(Charsets.UTF_8)),
        )
        assertEquals(3L, hashed.sizeBytes)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            hashed.sha256Hex,
        )
    }

    @Test
    fun headerCaptureIsBounded() {
        val big = ByteArray(600 * 1024) { (it % 251).toByte() }
        val hashed = StreamHashing.hashAndCaptureHeader(ByteArrayInputStream(big))
        assertEquals(big.size.toLong(), hashed.sizeBytes)
        assertEquals(ImageHeaderParser.HEADER_CAPTURE_BYTES, hashed.headerBytes.size)
    }

    @Test
    fun samplingIsPowerOfTwoAndBounded() {
        assertEquals(1, ImageSampling.sampleSize(512, 512))
        assertEquals(1, ImageSampling.sampleSize(320, 240))
        assertEquals(4, ImageSampling.sampleSize(4000, 3000))
        assertEquals(2, ImageSampling.sampleSize(1024, 100))
        assertEquals(8, ImageSampling.sampleSize(8000, 6000))
    }

    @Test
    fun openerStreamIsClosedAfterValidation() {
        var closed = false
        val tracking = object : InputStream() {
            private val delegate = ByteArrayInputStream(pngBytes())
            override fun read(): Int = delegate.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                delegate.read(b, off, len)
            override fun close() {
                closed = true
            }
        }
        validator(ContentOpener { tracking }).validate("content://x/1")
        assertTrue(closed)
        assertNull(null)
    }
}
