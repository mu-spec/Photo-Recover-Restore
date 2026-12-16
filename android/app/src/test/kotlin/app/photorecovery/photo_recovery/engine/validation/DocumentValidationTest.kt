package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Phase 5A: genuine document/archive structure validation and strict
 * category isolation.
 *
 * Document fixtures are built with java.util.zip (in-memory); PDF/text/
 * RTF fixtures are hand-built minimal byte streams. Legacy OLE formats
 * and RAR/7Z are covered at the classification level: a genuine OLE
 * directory fixture is impractical to synthesise by hand here, so the
 * tests assert (a) the OLE signature routes to the OLE lane and never
 * validates as a random document, (b) classification helpers agree
 * with the FileCategories registry without claiming formats that are
 * not implemented, and (c) encrypted/unsupported honesty counters.
 *
 * Nothing in this file executes document content; all validators read
 * bytes only.
 */
class DocumentValidationTest {

    private val locator = "content://media/external/media/1"

    private fun validator(bytes: ByteArray): DocumentContentValidator =
        DocumentContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(bytes) },
            sizeProvider = MediaSizeProvider { bytes.size.toLong() },
        )

    /** Minimal structurally-valid PDF (header + xref table + trailer). */
    private fun pdfBytes(pages: Int = 3, encrypted: Boolean = false, omitRoot: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val objects = mutableListOf<Pair<Int, ByteArray>>()
        fun obj(body: String) { objects += (0 to body.toByteArray(Charsets.US_ASCII)) }
        obj("<< /Type /Catalog /Pages 2 0 R >>")
        val kids = (0 until pages).joinToString(" ") { "${3 + it} 0 R" }
        obj("<< /Type /Pages /Kids [$kids] /Count $pages >>")
        repeat(pages) { i ->
            obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >>")
        }
        out.write("%PDF-1.4\n".toByteArray(Charsets.US_ASCII))
        val offsets = mutableListOf<Int>()
        var pos = 9
        objects.forEachIndexed { idx, (_, body) ->
            offsets += pos
            val header = "${idx + 1} 0 obj\n".toByteArray(Charsets.US_ASCII)
            out.write(header); out.write(body); out.write("\nendobj\n".toByteArray(Charsets.US_ASCII))
            pos += header.size + body.size + 8
        }
        val xrefPos = pos
        val sb = StringBuilder("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        // xref entry offsets must be exact for strict parsers, but our
        // validator only requires the xref keyword + startxref honesty;
        // compute them properly anyway from recorded positions.
        var p = 9
        objects.forEachIndexed { idx, (_, body) ->
            sb.append("${p.toString().padStart(10, '0')} 00000 n \n")
            p += "${idx + 1} 0 obj\n".length + body.size + 8
        }
        sb.append("trailer\n<< /Size ${objects.size + 1}")
        if (!omitRoot) sb.append(" /Root 1 0 R")
        if (encrypted) sb.append(" /Encrypt 5 0 R")
        sb.append(" >>\n")
        sb.append("startxref\n$xrefPos\n%%EOF\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    private fun zipBytes(entries: Map<String, ByteArray>, stored: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                val e = ZipEntry(name)
                if (stored) { e.method = ZipEntry.STORED; e.size = data.size.toLong(); val c = CRC32(); c.update(data); e.crc = c.value }
                zip.putNextEntry(e); zip.write(data); zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Hand-built single-entry ZIP64 fixture; never writes or extracts an entry. */
    private fun zip64Bytes(name: String, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun u16(value: Int) {
            out.write(value and 0xff)
            out.write((value ushr 8) and 0xff)
        }
        fun u32(value: Long) {
            repeat(4) { index -> out.write(((value ushr (8 * index)) and 0xff).toInt()) }
        }
        fun u64(value: Long) {
            repeat(8) { index -> out.write(((value ushr (8 * index)) and 0xff).toInt()) }
        }
        val encodedName = name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(data) }.value
        val localOffset = out.size().toLong()
        // Local header uses ordinary sizes; ZIP64 values are authoritative in
        // the central-directory extra field under test.
        u32(0x04034b50L); u16(20); u16(0); u16(0); u16(0); u16(0)
        u32(crc); u32(data.size.toLong()); u32(data.size.toLong())
        u16(encodedName.size); u16(0); out.write(encodedName); out.write(data)
        val centralOffset = out.size().toLong()
        val zip64Extra = ByteArrayOutputStream().apply {
            write(0x01); write(0x00); write(24); write(0)
            repeat(3) { index ->
                val value = when (index) {
                    0, 1 -> data.size.toLong()
                    else -> localOffset
                }
                repeat(8) { byte -> write(((value ushr (8 * byte)) and 0xff).toInt()) }
            }
        }.toByteArray()
        u32(0x02014b50L); u16(45); u16(45); u16(0); u16(0); u16(0); u16(0)
        u32(crc); u32(0xffffffffL); u32(0xffffffffL)
        u16(encodedName.size); u16(zip64Extra.size); u16(0); u16(0); u16(0); u32(0)
        u32(0xffffffffL); out.write(encodedName); out.write(zip64Extra)
        val centralSize = out.size().toLong() - centralOffset
        val zip64EocdOffset = out.size().toLong()
        u32(0x06064b50L); u64(44); u16(45); u16(45); u32(0); u32(0)
        u64(1); u64(1); u64(centralSize); u64(centralOffset)
        u32(0x07064b50L); u32(0); u64(zip64EocdOffset); u32(1)
        u32(0x06054b50L); u16(0); u16(0); u16(0xffff); u16(0xffff)
        u32(0xffffffffL); u32(0xffffffffL); u16(0)
        return out.toByteArray()
    }

    private fun docxBytes() = zipBytes(mapOf(
        "[Content_Types].xml" to "<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>".toByteArray(),
        "word/document.xml" to "<?xml version=\"1.0\"?><w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body/></w:document>".toByteArray(),
    ))

    private fun odtBytes() = zipBytes(mapOf(
        "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(),
        "content.xml" to "<?xml version=\"1.0\"?><office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\"><office:body/></office:document-content>".toByteArray(),
        "META-INF/manifest.xml" to "<?xml version=\"1.0\"?><manifest/>".toByteArray(),
    ), stored = true)

    private fun plainZipBytes() = zipBytes(mapOf(
        "notes.txt" to "hello world".toByteArray(),
        "folder/data.bin" to byteArrayOf(1, 2, 3, 4),
    ))

    // -- PDF -----------------------------------------------------------------

    @Test
    fun genuinePdfValidatesWithPageCount() {
        val r = validator(pdfBytes(pages = 3)).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.PDF, r.fileFormat)
        assertEquals(3, r.pageCount)
        assertFalse(r.encrypted)
    }

    @Test
    fun corruptedPdfHeaderIsInvalid() {
        val bytes = pdfBytes().copyOf()
        bytes[1] = 'X'.code.toByte()
        val r = validator(bytes).validate(locator)
        assertEquals(ValidationStatus.INVALID_STRUCTURE, r.status)
    }

    @Test
    fun truncatedPdfWithoutEofIsInvalidOrTruncated() {
        val bytes = pdfBytes().copyOfRange(0, 40)
        val r = validator(bytes).validate(locator)
        assertTrue(
            "truncated PDF must not validate: $r",
            r.status == ValidationStatus.INVALID_STRUCTURE ||
                r.status == ValidationStatus.TRUNCATED,
        )
    }

    @Test
    fun encryptedPdfIsIdentifiedHonestly() {
        val r = validator(pdfBytes(encrypted = true)).validate(locator)
        assertTrue("encrypted PDF must be flagged: $r", r.encrypted)
        assertEquals(FileFormat.PDF, r.fileFormat)
        // §7: an encrypted file is identified but NEVER presented as
        // content-validated — status must be UNSUPPORTED_FORMAT and
        // the validation verdict must not pass.
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, r.status)
        assertFalse(r.isValid)
    }

    // -- §4 xref-chain page counts --------------------------------------------

    @Test
    fun pdfPageCountFollowsRootPagesNotSubtreeMaximum() {
        // Root /Pages declares /Count 2; a subtree node declares 999.
        // The proven root count (2) is reported — never a token maximum.
        val r = validator(pdfWithSubtreeCounts()).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(2, r.pageCount)
    }

    @Test
    fun pdfWithoutTrailerRootReportsNullPageCount() {
        val r = validator(pdfBytes(pages = 4, omitRoot = true)).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(null, r.pageCount)
    }

    @Test
    fun pdfXrefStreamReportsNullPageCount() {
        // Xref-stream PDFs have no classic trailer to follow (§4):
        // the count is honestly null, never estimated. (The stream
        // bytes here are placeholders — they are never parsed.)
        val head = "%PDF-1.5\n" +
            "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n" +
            "2 0 obj\n<< /Type /Pages /Kids [] /Count 7 >>\nendobj\n"
        val xrefObjAt = head.length
        val bytes = (head +
            "9 0 obj\n<< /Type /XRef /Size 13 /Root 1 0 R /W [1 4 2] /Length 4 >>\n" +
            "stream\nXXXX\nendstream\nendobj\n" +
            "startxref\n$xrefObjAt\n%%EOF\n").toByteArray(Charsets.US_ASCII)
        val r = validator(bytes).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.PDF, r.fileFormat)
        assertEquals(null, r.pageCount)
    }

    /** PDF whose root /Pages /Count (2) disagrees with a subtree /Count (999). */
    private fun pdfWithSubtreeCounts(): ByteArray {
        val bodies = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 2 >>",
            "<< /Type /Pages /Parent 2 0 R /Kids [4 0 R] /Count 999 >>",
            "<< /Type /Page /Parent 3 0 R /MediaBox [0 0 612 792] >>",
        )
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(Charsets.US_ASCII))
        var pos = 9
        val offsets = mutableListOf<Int>()
        bodies.forEachIndexed { idx, body ->
            offsets += pos
            val header = "${idx + 1} 0 obj\n".toByteArray(Charsets.US_ASCII)
            val bodyBytes = body.toByteArray(Charsets.US_ASCII)
            out.write(header); out.write(bodyBytes)
            out.write("\nendobj\n".toByteArray(Charsets.US_ASCII))
            pos += header.size + bodyBytes.size + 8
        }
        val xrefPos = pos
        val sb = StringBuilder("xref\n0 ${bodies.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        offsets.forEach { sb.append("${it.toString().padStart(10, '0')} 00000 n \n") }
        sb.append("trailer\n<< /Size ${bodies.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xrefPos\n%%EOF\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    // -- §6 mandatory package parts ---------------------------------------------

    @Test
    fun docxWithDuplicateMainPartIsRejected() {
        val bytes = rawZipBytes(listOf(
            "[Content_Types].xml" to "<Types/>".toByteArray(),
            "word/document.xml" to "<doc>one</doc>".toByteArray(),
            "word/document.xml" to "<doc>two</doc>".toByteArray(),
        ))
        val r = validator(bytes).validate(locator)
        assertFalse("ambiguous main part must reject: $r", r.isValid)
        assertTrue(r.status != ValidationStatus.VALID)
    }

    @Test
    fun docxMissingMainPartIsNotValidDocument() {
        val bytes = zipBytes(mapOf(
            "[Content_Types].xml" to "<Types/>".toByteArray(),
            "word/styles.xml" to "<styles/>".toByteArray(),
        ))
        val r = validator(bytes).validate(locator)
        assertFalse(r.isValid)
        assertEquals(FileFormat.UNKNOWN, r.fileFormat)
    }

    @Test
    fun odtMissingManifestIsNotValidDocument() {
        val bytes = zipBytes(mapOf(
            "mimetype" to "application/vnd.oasis.opendocument.text".toByteArray(),
            "content.xml" to "<office/>".toByteArray(),
        ), stored = true)
        val r = validator(bytes).validate(locator)
        assertFalse(r.isValid)
    }

    @Test
    fun ambiguousEntryNameResolvesToNothing() {
        fun entry(name: String) = ZipEntryInfo(
            name = name, method = 0, flags = 0, crc32 = 0L,
            compressedSize = 1L, uncompressedSize = 1L, localHeaderOffset = 0L,
        )
        val info = ZipPackageInfo(
            entries = listOf(entry("a.txt"), entry("a.txt"), entry("b.txt")),
            zip64 = false,
        )
        assertEquals(1, info.duplicateNameCount)
        assertEquals(null, info.entryNamed("a.txt"))
        assertNotNull(info.entryNamed("b.txt"))
        assertEquals(null, info.entryNamed("missing.txt"))
    }

    /**
     * Minimal stored-entry ZIP built by hand (ZipOutputStream refuses
     * duplicate names, which this fixture exists to produce).
     */
    private fun rawZipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        fun u16(buf: ByteArrayOutputStream, v: Int) {
            buf.write(v and 0xFF); buf.write((v shr 8) and 0xFF)
        }
        fun u32(buf: ByteArrayOutputStream, v: Long) {
            buf.write((v and 0xFF).toInt()); buf.write(((v shr 8) and 0xFF).toInt())
            buf.write(((v shr 16) and 0xFF).toInt()); buf.write(((v shr 24) and 0xFF).toInt())
        }
        for ((name, data) in entries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val crc = CRC32().apply { update(data) }.value
            val offset = out.size().toLong()
            u32(out, 0x04034b50L); u16(out, 20); u16(out, 0); u16(out, 0)
            u16(out, 0); u16(out, 0)
            u32(out, crc); u32(out, data.size.toLong()); u32(out, data.size.toLong())
            u16(out, nameBytes.size); u16(out, 0)
            out.write(nameBytes); out.write(data)
            u32(central, 0x02014b50L); u16(central, 20); u16(central, 20)
            u16(central, 0); u16(central, 0); u16(central, 0); u16(central, 0)
            u32(central, crc); u32(central, data.size.toLong()); u32(central, data.size.toLong())
            u16(central, nameBytes.size); u16(central, 0); u16(central, 0)
            u16(central, 0); u16(central, 0); u32(central, 0L); u32(central, offset)
            central.write(nameBytes)
        }
        val cdOffset = out.size().toLong()
        val cdSize = central.size().toLong()
        out.write(central.toByteArray())
        u32(out, 0x06054b50L); u16(out, 0); u16(out, 0)
        u16(out, entries.size); u16(out, entries.size)
        u32(out, cdSize); u32(out, cdOffset); u16(out, 0)
        return out.toByteArray()
    }

    // -- OOXML / ODF packages (ZIP containers) --------------------------------

    @Test
    fun docxPackageValidatesAsDocumentNotPlainZip() {
        val r = validator(docxBytes()).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.DOCX, r.fileFormat)
    }

    @Test
    fun odtPackageValidatesAsOdtDocument() {
        val r = validator(odtBytes()).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.ODT, r.fileFormat)
    }

    @Test
    fun plainZipIsNotADocument() {
        // UNSUPPORTED in the document lane (format not claimed here) is
        // the walk processor's license to fall back to the archive lane.
        val r = validator(plainZipBytes()).validate(locator)
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, r.status)
        assertEquals(FileFormat.UNKNOWN, r.fileFormat)
    }

    @Test
    fun zipWithCorruptedEntryIsInvalidNotValidDocument() {
        val bytes = docxBytes()
        // Corrupt compressed data in the middle of the archive.
        val mid = bytes.size / 2
        bytes[mid] = (bytes[mid].toInt() xor 0xFF).toByte()
        val r = validator(bytes).validate(locator)
        assertTrue("corrupt package must not validate: $r", r.status != ValidationStatus.VALID)
    }

    // -- Text / CSV / RTF ------------------------------------------------------

    @Test
    fun plainTextValidatesAsTxt() {
        val bytes = "Meeting notes\nDiscuss the quarterly budget.\n".toByteArray()
        val r = validator(bytes).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.TXT, r.fileFormat)
    }

    @Test
    fun csvShapedTextValidatesAsCsv() {
        val bytes = "name,amount,date\nalice,10,2024-01-01\nbob,20,2024-01-02\n".toByteArray()
        val r = validator(bytes).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.CSV, r.fileFormat)
    }

    @Test
    fun rtfValidatesAsRtf() {
        val bytes = "{\\rtf1\\ansi Hello}".toByteArray()
        val r = validator(bytes).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.RTF, r.fileFormat)
    }

    @Test
    fun binaryBytesAreNotTextDocuments() {
        val bytes = ByteArray(256) { (it * 37).toByte() }
        val r = validator(bytes).validate(locator)
        assertTrue(r.status != ValidationStatus.VALID)
    }

    @Test
    fun emptyFileIsTruncated() {
        val r = validator(ByteArray(0)).validate(locator)
        assertEquals(ValidationStatus.TRUNCATED, r.status)
    }

    // -- Isolation / OLE / unsupported -----------------------------------------

    @Test
    fun oleSignatureWithNoDirectoryNeverValidatesAsRandomDoc() {
        val header = ByteArray(512)
        byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
        ).copyInto(header)
        val r = validator(header.copyOf()).validate(locator)
        assertTrue(
            "bare OLE header must not validate: $r",
            r.status != ValidationStatus.VALID,
        )
    }

    @Test
    fun randomBytesAreUnsupportedNotFabricated() {
        val bytes = "not a document at all \u0000\u0001\u0002".toByteArray()
        val r = validator(bytes).validate(locator)
        assertTrue(
            r.status == ValidationStatus.UNSUPPORTED_FORMAT ||
                r.status == ValidationStatus.INVALID_STRUCTURE,
        )
    }

    // -- Archive lane isolation -------------------------------------------------

    @Test
    fun archiveValidatorRejectsDocumentPackages() {
        val arch = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(docxBytes()) },
            sizeProvider = MediaSizeProvider { docxBytes().size.toLong() },
        )
        val r = arch.validate(locator)
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, r.status)
        // The archive lane refuses to claim a document format: the
        // document lane owns DOCX. Format stays unclaimed here.
        assertEquals(FileFormat.UNKNOWN, r.fileFormat)
    }

    @Test
    fun archiveValidatorAcceptsGenuinePlainZip() {
        val bytes = plainZipBytes()
        val arch = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(bytes) },
            sizeProvider = MediaSizeProvider { bytes.size.toLong() },
        )
        val r = arch.validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(FileFormat.ZIP, r.fileFormat)
    }

    @Test
    fun zip64EntryAndEndRecordsAreRecognizedAndValidated() {
        val bytes = zip64Bytes("notes.txt", "ZIP64 content".toByteArray())
        val opener = ContentOpener { java.io.ByteArrayInputStream(bytes) }
        val info = ZipPackageReader(opener).inspect(locator, bytes.size.toLong())
        assertTrue(info.zip64)
        assertEquals(1, info.entries.size)
        assertEquals("notes.txt", info.entries.single().name)
        val report = ArchiveContentValidator(
            opener = opener,
            sizeProvider = MediaSizeProvider { bytes.size.toLong() },
        ).validate(locator)
        assertEquals(ValidationStatus.VALID, report.status)
        assertEquals(FileFormat.ZIP, report.fileFormat)
    }

    @Test
    fun multiDiskClassicZipIsRejected() {
        val bytes = zipBytes(mapOf("notes.txt" to byteArrayOf(7)))
        val eocd = bytes.size - 22
        bytes[eocd + 4] = 1 // disk number (non-zero means a split archive)
        assertThrows(ZipFormatException::class.java) {
            ZipPackageReader(ContentOpener { java.io.ByteArrayInputStream(bytes) })
                .inspect(locator, bytes.size.toLong())
        }
    }

    @Test
    fun zip64LocatorRejectsMultiDiskAndInvalidDiskCount() {
        val bytes = zip64Bytes("notes.txt", byteArrayOf(1, 2, 3))
        // ZIP64 locator is 20 bytes immediately before the classic EOCD;
        // its final u32 is the number of disks. A split archive is out of scope.
        bytes[bytes.size - 42 + 16] = 2
        assertThrows(ZipFormatException::class.java) {
            ZipPackageReader(ContentOpener { java.io.ByteArrayInputStream(bytes) })
                .inspect(locator, bytes.size.toLong())
        }

        val invalidCount = zip64Bytes("notes.txt", byteArrayOf(1, 2, 3))
        val locatorOffset = invalidCount.size - 42
        for (i in 16..19) invalidCount[locatorOffset + i] = 0
        assertThrows(ZipFormatException::class.java) {
            ZipPackageReader(ContentOpener { java.io.ByteArrayInputStream(invalidCount) })
                .inspect(locator, invalidCount.size.toLong())
        }
    }

    @Test
    fun zip64EndRecordRejectsNonzeroDiskNumbers() {
        val bytes = zip64Bytes("notes.txt", byteArrayOf(1, 2, 3))
        val signature = byteArrayOf(0x50, 0x4b, 0x06, 0x06)
        val eocd64 = (0..bytes.size - signature.size).first { offset ->
            signature.indices.all { i -> bytes[offset + i] == signature[i] }
        }
        // Disk number field in ZIP64 EOCD follows signature, record-size,
        // made-by and needed-version fields.
        bytes[eocd64 + 16] = 1
        assertThrows(ZipFormatException::class.java) {
            ZipPackageReader(ContentOpener { java.io.ByteArrayInputStream(bytes) })
                .inspect(locator, bytes.size.toLong())
        }
    }

    @Test
    fun rarAnd7zSignaturesAreUnsupportedHonestly() {
        val rar = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00) + ByteArray(64)
        val arch = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(rar) },
            sizeProvider = MediaSizeProvider { rar.size.toLong() },
        )
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, arch.validate(locator).status)
        val sevenZip = byteArrayOf(
            0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C,
        ) + ByteArray(64)
        val arch2 = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(sevenZip) },
            sizeProvider = MediaSizeProvider { sevenZip.size.toLong() },
        )
        assertEquals(ValidationStatus.UNSUPPORTED_FORMAT, arch2.validate(locator).status)
    }

    @Test
    fun zipSlipEntryNamesDoNotMatterValidationIsContentOnly() {
        // Validation never writes entries to disk; a traversal-named
        // entry is data, not a path. The archive still validates as a
        // container (extraction is out of scope and never performed).
        val bytes = zipBytes(mapOf("../../etc/passwd" to "x".toByteArray()))
        val r = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(bytes) },
            sizeProvider = MediaSizeProvider { bytes.size.toLong() },
        ).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
    }

    // -- Registry honesty -------------------------------------------------------

    @Test
    fun implementedFormatSetsMatchValidatorSupport() {
        val doc = validator(ByteArray(0))
        assertEquals(
            app.photorecovery.photo_recovery.engine.model.FileFormatRegistry.implementedDocumentFormats,
            doc.supportedFormats,
        )
        val arch = ArchiveContentValidator(
            opener = ContentOpener { java.io.ByteArrayInputStream(ByteArray(0)) },
            sizeProvider = MediaSizeProvider { 0L },
        )
        assertEquals(
            app.photorecovery.photo_recovery.engine.model.FileFormatRegistry.implementedArchiveFormats,
            arch.supportedFormats,
        )
        assertTrue(
            FileFormat.RAR !in arch.supportedFormats &&
                FileFormat.SEVEN_ZIP !in arch.supportedFormats,
        )
    }

    // -- PDF page-count measurement (Phase 6 §10) -----------------------------

    /**
     * PDF whose Pages dictionary sits between two 700KB comment pads:
     * beyond any head/tail capture window, so only a complete scan can
     * measure its written /Count. Xref offsets remain exact.
     */
    private fun pdfWithPaddedPages(pages: Int, withCount: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(Charsets.US_ASCII))
        val pad = ByteArray(700_000) { 'a'.code.toByte() }
        out.write(byteArrayOf('%'.code.toByte()))
        out.write(pad)
        out.write(byteArrayOf('\n'.code.toByte()))
        var pos = 9 + 1 + pad.size + 1
        val countPart = if (withCount) " /Count $pages" else ""
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids []$countPart >>",
        )
        val offsets = mutableListOf<Int>()
        objects.forEachIndexed { idx, body ->
            offsets += pos
            val header = "${idx + 1} 0 obj\n".toByteArray(Charsets.US_ASCII)
            val bodyBytes = body.toByteArray(Charsets.US_ASCII)
            out.write(header)
            out.write(bodyBytes)
            out.write("\nendobj\n".toByteArray(Charsets.US_ASCII))
            pos += header.size + bodyBytes.size + 8
        }
        out.write(byteArrayOf('%'.code.toByte()))
        out.write(pad)
        out.write(byteArrayOf('\n'.code.toByte()))
        pos += 1 + pad.size + 1
        val xrefPos = pos
        val sb = StringBuilder("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        offsets.forEach { sb.append("${it.toString().padStart(10, '0')} 00000 n \n") }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\n")
        sb.append("startxref\n$xrefPos\n%%EOF\n")
        out.write(sb.toString().toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    @Test
    fun pdfPageCountFollowsXrefChainBeyondCaptureWindows() {
        // The written /Count is beyond every capture window: a partial
        // inference would report null (or worse, a subtree count).
        // The xref chain (trailer /Root -> catalog /Pages) reaches the
        // root Pages object directly and measures its total exactly.
        val r = validator(pdfWithPaddedPages(pages = 7)).validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(7, r.pageCount)
    }

    @Test
    fun pdfWithoutWrittenCountReportsNullPageCount() {
        val r = validator(pdfWithPaddedPages(pages = 7, withCount = false))
            .validate(locator)
        assertEquals(ValidationStatus.VALID, r.status)
        assertEquals(null, r.pageCount)
    }
}
