package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.FileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 5A: the walk substrate's document/archive sniffing lane.
 *
 * Classification is by content bytes only (never file name): ZIP
 * signatures route to DOCUMENT flagged as a container (Office and
 * OpenDocument packages are documents; plain ZIPs fall back to the
 * archive lane only after the document validator rejects them as
 * UNSUPPORTED), RAR/7Z route straight to ARCHIVE (unsupported formats,
 * counted honestly), PDF/OLE signatures and plausible text route to
 * DOCUMENT, and binary junk routes nowhere.
 */
class WalkDocumentLaneTest {

    private fun head(vararg bytes: Int): ByteArray =
        ByteArray(64).also { out ->
            bytes.forEachIndexed { i, b -> out[i] = b.toByte() }
        }

    private fun asciiHead(text: String): ByteArray {
        val out = ByteArray(64) { ' '.code.toByte() }
        val src = text.toByteArray(Charsets.US_ASCII)
        src.copyInto(out)
        return out
    }

    @Test
    fun zipLocalHeaderIsDocumentContainer() {
        val lane = WalkMediaSniffer.documentLane(
            head(0x50, 0x4B, 0x03, 0x04),
        )
        assertEquals(FileCategory.DOCUMENT, lane?.category)
        assertTrue(lane!!.isZipContainer)
    }

    @Test
    fun zipEmptyArchiveEndRecordIsDocumentContainer() {
        val lane = WalkMediaSniffer.documentLane(
            head(0x50, 0x4B, 0x05, 0x06),
        )
        assertEquals(FileCategory.DOCUMENT, lane?.category)
        assertTrue(lane!!.isZipContainer)
    }

    @Test
    fun rarAnd7zRouteToArchiveLaneWithoutContainerFlag() {
        val rar = WalkMediaSniffer.documentLane(
            head(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00),
        )
        assertEquals(FileCategory.ARCHIVE, rar?.category)
        assertFalse(rar!!.isZipContainer)

        val sevenZip = WalkMediaSniffer.documentLane(
            head(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C),
        )
        assertEquals(FileCategory.ARCHIVE, sevenZip?.category)
        assertFalse(sevenZip!!.isZipContainer)
    }

    @Test
    fun pdfSignatureAtStartIsDocument() {
        val lane = WalkMediaSniffer.documentLane(asciiHead("%PDF-1.7"))
        assertEquals(FileCategory.DOCUMENT, lane?.category)
        assertFalse(lane!!.isZipContainer)
    }

    @Test
    fun pdfSignatureWithinPrefixToleranceIsDocument() {
        val out = ByteArray(64)
        "%PDF-1.4".toByteArray(Charsets.US_ASCII).copyInto(out, 16)
        val lane = WalkMediaSniffer.documentLane(out)
        assertEquals(FileCategory.DOCUMENT, lane?.category)
    }

    @Test
    fun oleSignatureIsDocument() {
        val lane = WalkMediaSniffer.documentLane(
            head(0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1),
        )
        assertEquals(FileCategory.DOCUMENT, lane?.category)
        assertFalse(lane!!.isZipContainer)
    }

    @Test
    fun plausiblePlainTextIsDocument() {
        val lane = WalkMediaSniffer.documentLane(
            asciiHead("Meeting notes from last week\nSecond line here\n"),
        )
        assertEquals(FileCategory.DOCUMENT, lane?.category)
    }

    @Test
    fun utf16LeBomTextIsDocument() {
        val out = ByteArray(64)
        out[0] = 0xFF.toByte()
        out[1] = 0xFE.toByte()
        "Hi".toByteArray(Charsets.UTF_16LE).copyInto(out, 2)
        val lane = WalkMediaSniffer.documentLane(out)
        assertEquals(FileCategory.DOCUMENT, lane?.category)
    }

    @Test
    fun binaryJunkAndShortHeadsRouteNowhere() {
        assertNull(WalkMediaSniffer.documentLane(ByteArray(64)))
        assertNull(WalkMediaSniffer.documentLane(byteArrayOf(1, 2, 3)))
        assertNull(
            WalkMediaSniffer.documentLane(
                ByteArray(64) { (it * 37).toByte() },
            ),
        )
    }

    @Test
    fun mediaSignaturesStillRouteThroughMediaLane() {
        // Regression guard: the document lane must not steal media
        // signatures that categoryOf already claims.
        val mp3 = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
        ) + ByteArray(61)
        assertEquals(FileCategory.AUDIO, WalkMediaSniffer.categoryOf(mp3))
    }
}
