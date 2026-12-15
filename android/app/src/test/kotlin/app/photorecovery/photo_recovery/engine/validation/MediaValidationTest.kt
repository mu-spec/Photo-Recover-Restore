package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 4A video/audio validators over hand-built minimal containers.
 * Classification must come from parsed structure (hdlr handler types,
 * DocType + track types, RIFF stream headers, audio frame headers),
 * never from the locator name — these fixtures are all served under
 * one meaningless locator on purpose.
 *
 * Platform decode probes are fakes behind the same seams production
 * uses; every structural decision runs the real parsers.
 */
class MediaValidationTest {

    private val locator = "content://media/external/media/42"

    // -- validator factories ----------------------------------------------------

    private fun videoValidator(
        bytes: ByteArray,
        declaredSize: Long? = null,
        probe: VideoProbeResult = VideoProbeResult(
            success = true,
            widthPx = 1920,
            heightPx = 1080,
            durationMs = 2_000L,
        ),
    ): VideoContentValidator = VideoContentValidator(
        opener = ContentOpener { ByteArrayInputStream(bytes) },
        sizeProvider = MediaSizeProvider { declaredSize ?: bytes.size.toLong() },
        prober = VideoDecodeProber { probe },
    )

    private fun audioValidator(
        bytes: ByteArray,
        declaredSize: Long? = null,
        probe: AudioProbeResult = AudioProbeResult(success = true, durationMs = 1_234L),
    ): AudioContentValidator = AudioContentValidator(
        opener = ContentOpener { ByteArrayInputStream(bytes) },
        sizeProvider = MediaSizeProvider { declaredSize ?: bytes.size.toLong() },
        prober = AudioDecodeProber { probe },
    )

    // -- byte fixture builders ----------------------------------------------------

    private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.US_ASCII)

    private fun be32(v: Int): ByteArray = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )

    private fun le32(v: Int): ByteArray = byteArrayOf(
        v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
    )

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(be32(payload.size + 8))
        out.write(ascii(type))
        out.write(payload)
        return out.toByteArray()
    }

    private fun chunk(id: String, payload: ByteArray): ByteArray =
        ascii(id) + le32(payload.size) + payload

    /** Minimal BMFF: ftyp + moov>trak>mdia>hdlr with the given handler. */
    private fun bmff(handler: String, majorBrand: String = "isom"): ByteArray {
        val ftyp = box(
            "ftyp",
            ascii(majorBrand) + be32(0) + ascii("isomiso2"),
        )
        val hdlrPayload = ByteArray(24)
        System.arraycopy(ascii(handler), 0, hdlrPayload, 8, 4)
        val moov = box("moov", box("trak", box("mdia", box("hdlr", hdlrPayload))))
        return ftyp + moov
    }

    private fun ebmlElement(id: ByteArray, payload: ByteArray): ByteArray {
        require(payload.size < 127)
        return id + byteArrayOf((0x80 or payload.size).toByte()) + payload
    }

    /** Minimal EBML: header(DocType) + Segment>Tracks>TrackEntry(TrackType). */
    private fun ebml(docType: String, trackType: Int): ByteArray {
        val header = ebmlElement(
            byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()),
            ebmlElement(byteArrayOf(0x42, 0x82.toByte()), ascii(docType)),
        )
        val trackEntry = ebmlElement(
            byteArrayOf(0xAE.toByte()),
            ebmlElement(
                byteArrayOf(0x83.toByte()),
                byteArrayOf(trackType.toByte()),
            ),
        )
        val tracks = ebmlElement(
            byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B),
            trackEntry,
        )
        val segment = ebmlElement(
            byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67),
            tracks,
        )
        return header + segment
    }

    private fun avi(): ByteArray {
        val avih = ByteArray(40)
        System.arraycopy(le32(640), 0, avih, 32, 4)
        System.arraycopy(le32(480), 0, avih, 36, 4)
        val strh = ByteArray(36)
        System.arraycopy(ascii("vids"), 0, strh, 0, 4)
        System.arraycopy(le32(1), 0, strh, 20, 4)
        System.arraycopy(le32(25), 0, strh, 24, 4)
        System.arraycopy(le32(50), 0, strh, 32, 4)
        val hdrl = chunk("LIST", ascii("hdrl") + chunk("avih", avih))
        val strl = chunk("LIST", ascii("strl") + chunk("strh", strh))
        val body = ascii("AVI ") + hdrl + strl
        return ascii("RIFF") + le32(body.size) + body
    }

    private fun wav(): ByteArray {
        val fmt = ByteArray(16)
        fun le16(off: Int, v: Int) {
            fmt[off] = v.toByte()
            fmt[off + 1] = (v shr 8).toByte()
        }
        le16(0, 1)
        le16(2, 2)
        System.arraycopy(le32(44100), 0, fmt, 4, 4)
        System.arraycopy(le32(176400), 0, fmt, 8, 4)
        le16(12, 4)
        le16(14, 16)
        val body = ascii("WAVE") + chunk("fmt ", fmt) + chunk("data", ByteArray(17640))
        return ascii("RIFF") + le32(body.size) + body
    }

    private fun mp3(): ByteArray {
        // MPEG1 Layer III, 128 kbps, 44.1 kHz: frame length 417 bytes.
        val header = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)
        return (header + ByteArray(417 - 4)) + (header + ByteArray(120))
    }

    private fun adts(): ByteArray {
        // Declared frameLength 20 (7 header + 13 payload), two frames.
        fun frame(): ByteArray = byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x00, 0x02, 0x80.toByte(), 0x00,
        ) + ByteArray(13)
        return frame() + frame()
    }

    private fun flac(): ByteArray {
        val bytes = ByteArray(8 + 34 + 16)
        System.arraycopy(ascii("fLaC"), 0, bytes, 0, 4)
        bytes[4] = 0 // first metadata block: STREAMINFO (type 0)
        bytes[7] = 34
        // Sample rate 48000 (20 bits) at offset 18.
        bytes[18] = 0x0B
        bytes[19] = 0xB8.toByte()
        bytes[20] = 0x00
        return bytes
    }

    private fun amr(): ByteArray =
        ascii("#!AMR\n") + byteArrayOf(0x38) + ByteArray(24)

    private fun oggVorbis(): ByteArray {
        val header = ByteArray(28)
        System.arraycopy(ascii("OggS"), 0, header, 0, 4)
        header[4] = 0
        header[26] = 1 // segment count
        header[27] = 7 // segment size
        val packet = byteArrayOf(1) + ascii("vorbis") + ByteArray(20)
        return header + packet
    }

    // -- BMFF ---------------------------------------------------------------------

    @Test
    fun bmffWithVideoTrackValidatesAsVideo() {
        val result = videoValidator(bmff("vide")).validate(locator)
        assertTrue(result.isValid)
        assertEquals(ValidationStatus.VALID, result.status)
        assertEquals(FileFormat.MP4, result.fileFormat)
        assertTrue(result.sampledFrameDecoded)
        assertEquals(HashVerificationState.VERIFIED, result.hashVerificationState)
        assertEquals(64, result.sha256?.length)
    }

    @Test
    fun audioOnlyBmffIsRejectedAsVideo() {
        val result = videoValidator(bmff("soun")).validate(locator)
        assertFalse(result.isValid)
        assertEquals(FileFormat.M4A, result.fileFormat)
    }

    @Test
    fun bmffWithVideoTrackIsRejectedAsAudio() {
        val result = audioValidator(bmff("vide")).validate(locator)
        assertFalse(result.isValid)
    }

    @Test
    fun audioOnlyBmffValidatesAsAudio() {
        val result = audioValidator(bmff("soun")).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.M4A, result.fileFormat)
    }

    @Test
    fun largeVideoDefersHashButStillValidates() {
        val huge = 300L * 1024 * 1024
        val result = videoValidator(bmff("vide"), declaredSize = huge).validate(locator)
        assertTrue(result.isValid)
        assertEquals(HashVerificationState.DEFERRED, result.hashVerificationState)
        assertNull(result.sha256)
        assertEquals(huge, result.sizeBytes)
        assertTrue(result.sampledFrameDecoded)
    }

    @Test
    fun videoProbeFailureIsDecodeFailedNotValid() {
        val result = videoValidator(
            bmff("vide"),
            probe = VideoProbeResult(success = false),
        ).validate(locator)
        assertEquals(ValidationStatus.DECODE_FAILED, result.status)
        assertFalse(result.sampledFrameDecoded)
    }

    // -- EBML -----------------------------------------------------------------------

    @Test
    fun ebmlWebmVideoValidates() {
        val result = videoValidator(ebml("webm", trackType = 1)).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.WEBM, result.fileFormat)
    }

    @Test
    fun ebmlAudioOnlyMatroskaIsUnsupportedForAudio() {
        val result = audioValidator(ebml("matroska", trackType = 2)).validate(locator)
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, result.status)
        assertFalse(result.isValid)
    }

    // -- RIFF -----------------------------------------------------------------------

    @Test
    fun aviValidatesAsVideo() {
        // Probe without dimensions so the avih measurements surface.
        val result = videoValidator(
            avi(),
            probe = VideoProbeResult(success = true),
        ).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.AVI, result.fileFormat)
        assertEquals(640, result.widthPx)
        assertEquals(480, result.heightPx)
    }

    @Test
    fun wavValidatesAsAudio() {
        val result = audioValidator(wav()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.WAV, result.fileFormat)
        assertEquals(100L, result.durationMs)
    }

    @Test
    fun wavIsRejectedAsVideo() {
        val result = videoValidator(wav()).validate(locator)
        assertFalse(result.isValid)
    }

    // -- head-parsed audio formats ----------------------------------------------------

    @Test
    fun mp3TwoConsistentFramesValidateAsAudio() {
        val result = audioValidator(mp3()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.MP3, result.fileFormat)
    }

    @Test
    fun adtsAacValidatesAsAudio() {
        val result = audioValidator(adts()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.AAC, result.fileFormat)
    }

    @Test
    fun flacStreaminfoValidatesAsAudio() {
        val result = audioValidator(flac()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.FLAC, result.fileFormat)
    }

    @Test
    fun amrValidatesAsAudio() {
        val result = audioValidator(amr()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.AMR, result.fileFormat)
    }

    @Test
    fun oggVorbisValidatesAsAudio() {
        val result = audioValidator(oggVorbis()).validate(locator)
        assertTrue(result.isValid)
        assertEquals(FileFormat.OGG, result.fileFormat)
    }

    @Test
    fun audioProbeFailureIsDecodeFailedNotValid() {
        val result = audioValidator(
            mp3(),
            probe = AudioProbeResult(success = false),
        ).validate(locator)
        assertEquals(ValidationStatus.DECODE_FAILED, result.status)
    }

    // -- negatives ----------------------------------------------------------------------

    @Test
    fun garbageBytesAreRejectedByBothValidators() {
        val garbage = ByteArray(512) { (it * 37 % 251).toByte() }
        assertFalse(videoValidator(garbage).validate(locator).isValid)
        assertFalse(audioValidator(garbage).validate(locator).isValid)
    }

    @Test
    fun lazyHashPolicyBoundaries() {
        val limit = LazyHashPolicy.IN_SCAN_HASH_MAX_BYTES
        assertEquals(256L * 1024 * 1024, limit)
        assertTrue(LazyHashPolicy.shouldHashInScan(limit))
        assertTrue(LazyHashPolicy.shouldHashInScan(1L))
        assertFalse(LazyHashPolicy.shouldHashInScan(limit + 1))
        assertFalse(LazyHashPolicy.shouldHashInScan(0L))
        assertFalse(LazyHashPolicy.shouldHashInScan(null))
    }
}
