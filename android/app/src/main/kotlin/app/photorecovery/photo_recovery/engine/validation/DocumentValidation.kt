package app.photorecovery.photo_recovery.engine.validation

import android.content.Context
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Phase 5A genuine document validation (PDF, legacy OLE Office,
 * OOXML/ODF packages, RTF/plain-text/CSV).
 *
 * Every verdict is structural: PDF header + xref/trailer + EOF with
 * incremental-update handling; OLE compound-file header/FAT/directory
 * with named-stream identity; OOXML/ODF required package parts with
 * CRC-verified key parts (via [ZipPackageReader]); conservative text
 * plausibility with binary rejection. Structural validity is never
 * presented as semantic usability, macros/scripts/embedded programs
 * are never executed (nothing here executes document content at all),
 * and encrypted documents are identified honestly (`encrypted=true`)
 * rather than guessed at. Formats without genuine structure evidence
 * (RAR/7Z in the archive lane; any unrecognised bytes here) return
 * UNSUPPORTED — never a fabricated format.
 */
class DocumentContentValidator(
    private val opener: ContentOpener,
    private val sizeProvider: MediaSizeProvider,
) : ContentValidator {

    override val category: FileCategory = FileCategory.DOCUMENT

    override val supportedFormats: Set<FileFormat> =
        FileFormatRegistry.implementedDocumentFormats

    override fun validate(locatorUri: String): ContentValidationResult {
        val knownSize = try {
            sizeProvider.sizeOf(locatorUri)
        } catch (e: Exception) {
            null
        }
        val capture = try {
            captureHeadOrHash(opener, locatorUri, knownSize)
        } catch (e: Exception) {
            null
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
        fun invalid(reason: FailureReason = FailureReason.INVALID_IMAGE) =
            ContentValidationResult(
                status = ValidationStatus.INVALID_STRUCTURE,
                failureReason = reason,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        fun unsupported(
            format: FileFormat = FileFormat.UNKNOWN,
            encrypted: Boolean = false,
        ) = ContentValidationResult(
            status = ValidationStatus.UNSUPPORTED_FORMAT,
            failureReason = FailureReason.INVALID_IMAGE,
            fileFormat = format,
            mimeType = FileFormatRegistry.mimeTypeOf(format),
            sizeBytes = sizeBytes,
            sha256 = capture.sha256,
            hashVerificationState = capture.hashState,
            encrypted = encrypted,
        )
        fun valid(
            format: FileFormat,
            pageCount: Int? = null,
            encrypted: Boolean = false,
        ) = ContentValidationResult(
            // §7: an identified-but-encrypted structure is unreadable,
            // never "content-validated". Encrypted results carry
            // UNSUPPORTED_FORMAT with the genuine format identity.
            status = if (encrypted) {
                ValidationStatus.UNSUPPORTED_FORMAT
            } else {
                ValidationStatus.VALID
            },
            fileFormat = format,
            mimeType = FileFormatRegistry.mimeTypeOf(format),
            sizeBytes = sizeBytes,
            pageCount = pageCount,
            sha256 = capture.sha256,
            hashVerificationState = capture.hashState,
            encrypted = encrypted,
        )

        val head = capture.headBytes
        if (head.isEmpty()) {
            return ContentValidationResult(
                status = ValidationStatus.TRUNCATED,
                failureReason = FailureReason.INVALID_IMAGE,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        return when {
            startsWith(head, PDF_HEADER) || pdfMagicWithin(head) ->
                validatePdf(locatorUri, head, sizeBytes, capture, ::valid, ::invalid)

            startsWith(head, OLE_HEADER) ->
                validateOle(locatorUri, sizeBytes, capture, ::valid, ::invalid, ::unsupported)

            startsWith(head, ZIP_LOCAL) || startsWith(head, ZIP_EMPTY) ->
                validateZipPackage(locatorUri, sizeBytes, capture, ::valid, ::invalid, ::unsupported)

            startsWith(head, RAR_HEADER) || startsWith(head, SEVEN_ZIP_HEADER) ->
                unsupported()

            // A broken signature must not let an otherwise recognisable PDF
            // byte structure fall through and be relabelled as plain text.
            looksLikePdfBody(head) -> invalid()

            else -> validateText(head, capture, ::valid, ::invalid, ::unsupported)
        }
    }

    // -- PDF ---------------------------------------------------------------

    private fun validatePdf(
        locatorUri: String,
        head: ByteArray,
        sizeBytes: Long,
        capture: HeadCapture,
        valid: (FileFormat, Int?, Boolean) -> ContentValidationResult,
        invalid: (FailureReason) -> ContentValidationResult,
    ): ContentValidationResult {
        val tail = BoundedStreamReader.captureTail(
            opener, locatorUri, if (sizeBytes > 0) sizeBytes else null, PDF_TAIL_BYTES,
        ) ?: return invalid(FailureReason.IO_ERROR)
        val tailText = String(tail, Charsets.ISO_8859_1)

        val eofIndex = tailText.lastIndexOf("%%EOF")
        if (eofIndex < 0) return invalid(FailureReason.INVALID_IMAGE)

        val sxIndexRel = tailText.lastIndexOf("startxref", eofIndex)
        if (sxIndexRel < 0) return invalid(FailureReason.INVALID_IMAGE)
        val offset = parseLongAfter(tailText, sxIndexRel + "startxref".length)
            ?: return invalid(FailureReason.INVALID_IMAGE)
        if (offset < 0 || (sizeBytes > 0 && offset >= sizeBytes)) return invalid(FailureReason.INVALID_IMAGE)

        val xrefHead = BoundedStreamReader.captureRange(opener, locatorUri, offset, 64)
            ?: return invalid(FailureReason.IO_ERROR)
        val xrefText = String(xrefHead, Charsets.ISO_8859_1)
        val isXrefTable = xrefText.startsWith("xref")
        val isXrefStream = XREF_OBJECT_HEADER.matches(
            xrefText.takeWhile { it != '\n' && it != '\r' }.trim(),
        )
        if (!isXrefTable && !isXrefStream) return invalid(FailureReason.INVALID_IMAGE)

        val encrypted = tailText.contains("/Encrypt")

        // Page count (§4 corrections): established through the
        // file's own cross-reference chain — last trailer /Root →
        // catalog /Pages → that object's written /Count. A heuristic
        // maximum over scanned /Count tokens is NOT a proven root
        // count and is never presented as one; any broken link
        // (xref streams, compressed object streams, absent trailer)
        // honestly reports null.
        val pageCount = if (isXrefTable) {
            pageCountFromXref(locatorUri, offset, tailText)
        } else {
            null
        }

        return valid(FileFormat.PDF, pageCount, encrypted)
    }

    /**
     * Page count established through the cross-reference chain (§4):
     * last trailer's /Root → catalog object's /Pages reference → that
     * object's written /Count. Latest-revision sections win via the
     * /Prev chain (incremental updates). Any missing link — absent
     * trailer, unfetchable objects, generation/header mismatch,
     * absent or implausible count — yields null. Reads are a handful
     * of bounded ranges; no full-document scan is performed.
     */
    private fun pageCountFromXref(
        locatorUri: String,
        startxrefOffset: Long,
        tailText: String,
    ): Int? {
        val trailerAt = tailText.lastIndexOf("trailer")
        if (trailerAt < 0) return null
        val trailerWindow = tailText.substring(
            trailerAt, minOf(tailText.length, trailerAt + 8192),
        )
        val rootRef = parseReferenceAfter(trailerWindow, "/Root") ?: return null

        // Object offsets from the xref chain: newest section first;
        // /Prev sections only fill gaps (incremental updates).
        val entries = HashMap<Int, Long>()
        var sectionOffset: Long? = startxrefOffset
        var sections = 0
        while (sectionOffset != null && sections < MAX_XREF_SECTIONS) {
            sections++
            val chunk = BoundedStreamReader.captureRange(
                opener, locatorUri, sectionOffset, MAX_XREF_TABLE_BYTES,
            ) ?: return null
            sectionOffset = parseXrefSection(
                String(chunk, Charsets.ISO_8859_1), entries,
            )
        }
        if (entries.isEmpty()) return null

        fun objectDictionary(ref: Pair<Int, Int>): String? {
            val objectOffset = entries[ref.first] ?: return null
            val raw = BoundedStreamReader.captureRange(
                opener, locatorUri, objectOffset, MAX_PDF_OBJECT_BYTES,
            ) ?: return null
            val text = String(raw, Charsets.ISO_8859_1)
            // The xref offset must land on this object's own header.
            if (!text.startsWith("${ref.first} ${ref.second} obj")) return null
            val dictStart = text.indexOf("<<")
            if (dictStart < 0) return null
            val dictEnd = text.indexOf(">>", dictStart)
            if (dictEnd < 0) return null
            return text.substring(dictStart, dictEnd + 2)
        }

        val catalog = objectDictionary(rootRef) ?: return null
        val pagesRef = parseReferenceAfter(catalog, "/Pages") ?: return null
        val pages = objectDictionary(pagesRef) ?: return null
        val typeAt = pages.indexOf("/Type")
        if (typeAt < 0) return null
        if (!pages.substring(typeAt + 5).trimStart().startsWith("/Pages")) return null
        val countAt = pages.indexOf("/Count")
        if (countAt < 0) return null
        val count = parseLongAfter(pages, countAt + "/Count".length) ?: return null
        return count.takeIf { it in 1..1_000_000L }?.toInt()
    }

    /** Parses an indirect reference `N G R` written after [key]. */
    private fun parseReferenceAfter(text: String, key: String): Pair<Int, Int>? {
        val at = text.indexOf(key)
        if (at < 0) return null
        var i = at + key.length
        fun nextLong(): Long? {
            while (i < text.length && text[i].isWhitespace()) i++
            var value = 0L
            var digits = 0
            while (i < text.length && text[i].isDigit()) {
                value = value * 10 + (text[i] - '0')
                i++
                digits++
                if (value > 100_000_000L) return null
            }
            return if (digits == 0) null else value
        }
        val obj = nextLong() ?: return null
        val gen = nextLong() ?: return null
        while (i < text.length && text[i].isWhitespace()) i++
        if (i >= text.length || text[i] != 'R') return null
        return obj.toInt() to gen.toInt()
    }

    /**
     * Parses one classic xref table section into [entries] (existing
     * newest-revision entries win) and returns its trailer /Prev
     * offset, if any.
     */
    private fun parseXrefSection(
        text: String,
        entries: MutableMap<Int, Long>,
    ): Long? {
        val lines = text.split("\n")
        var i = 0
        while (i < lines.size && lines[i].trim() != "xref") i++
        if (i >= lines.size) return null
        i++
        var prev: Long? = null
        while (i < lines.size) {
            val header = lines[i].trim()
            i++
            if (header.startsWith("trailer")) {
                val region = lines.subList(i - 1, lines.size).joinToString("\n")
                val prevAt = region.indexOf("/Prev")
                prev = if (prevAt >= 0) {
                    parseLongAfter(region, prevAt + "/Prev".length)
                } else {
                    null
                }
                break
            }
            val parts = header.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (parts.size != 2) return prev
            val first = parts[0].toIntOrNull() ?: return prev
            val count = parts[1].toIntOrNull() ?: return prev
            if (count < 0 || count > 10_000_000) return prev
            repeat(count) { k ->
                if (i < lines.size) {
                    val entry = lines[i].trimEnd('\r')
                    i++
                    // "%010d %05d n/f ..." — type flag at index 17.
                    if (entry.length > 17 && entry[17] == 'n') {
                        val off = entry.substring(0, 10).toLongOrNull()
                        if (off != null && first + k !in entries) {
                            entries[first + k] = off
                        }
                    }
                }
            }
        }
        return prev
    }

    private fun parseLongAfter(text: String, fromIndex: Int): Long? {
        var i = fromIndex
        while (i < text.length && text[i].isWhitespace()) i++
        var value = 0L
        var digits = 0
        while (i < text.length && text[i].isDigit()) {
            value = value * 10 + (text[i] - '0')
            if (value > 10_000_000_000L) return null
            i++
            digits++
        }
        return if (digits == 0) null else value
    }

    // -- OLE compound files (legacy DOC/XLS/PPT) ---------------------------

    private fun validateOle(
        locatorUri: String,
        sizeBytes: Long,
        capture: HeadCapture,
        valid: (FileFormat, Int?, Boolean) -> ContentValidationResult,
        invalid: (FailureReason) -> ContentValidationResult,
        unsupported: (FileFormat, Boolean) -> ContentValidationResult,
    ): ContentValidationResult {
        val streamNames = try {
            OleDirectoryReader(opener).streamNames(locatorUri, sizeBytes)
        } catch (e: Exception) {
            return invalid(FailureReason.IO_ERROR)
        } ?: return invalid(FailureReason.INVALID_IMAGE)
        val format = when {
            "WordDocument" in streamNames -> FileFormat.DOC
            "Workbook" in streamNames || "Book" in streamNames -> FileFormat.XLS
            "PowerPoint Document" in streamNames -> FileFormat.PPT
            else -> return unsupported(FileFormat.UNKNOWN, false)
        }
        return valid(format, null, false)
    }

    // -- OOXML / ODF packages ----------------------------------------------

    private fun validateZipPackage(
        locatorUri: String,
        sizeBytes: Long,
        capture: HeadCapture,
        valid: (FileFormat, Int?, Boolean) -> ContentValidationResult,
        invalid: (FailureReason) -> ContentValidationResult,
        unsupported: (FileFormat, Boolean) -> ContentValidationResult,
    ): ContentValidationResult {
        val reader = ZipPackageReader(opener)
        val info = try {
            reader.inspect(locatorUri, if (sizeBytes > 0) sizeBytes else null)
        } catch (e: ZipFormatException) {
            return invalid(FailureReason.INVALID_IMAGE)
        } catch (e: Exception) {
            return invalid(FailureReason.IO_ERROR)
        }
        val kind = reader.classifyPackage(locatorUri, info)
        if (kind == ZipPackageKind.PLAIN_ZIP) {
            // A structurally plain ZIP: not a document. UNSUPPORTED here
            // lets the walk processor fall back to the archive lane.
            return unsupported(FileFormat.UNKNOWN, false)
        }
        val format = when (kind) {
            ZipPackageKind.DOCX -> FileFormat.DOCX
            ZipPackageKind.XLSX -> FileFormat.XLSX
            ZipPackageKind.PPTX -> FileFormat.PPTX
            ZipPackageKind.ODT -> FileFormat.ODT
            ZipPackageKind.ODS -> FileFormat.ODS
            ZipPackageKind.ODP -> FileFormat.ODP
            ZipPackageKind.PLAIN_ZIP -> return unsupported(FileFormat.UNKNOWN, false)
        }
        if (info.encryptedAny) {
            return ContentValidationResult(
                status = ValidationStatus.UNSUPPORTED_FORMAT,
                failureReason = FailureReason.INVALID_IMAGE,
                fileFormat = format,
                mimeType = FileFormatRegistry.mimeTypeOf(format),
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
                encrypted = true,
            )
        }
        // CRC-verify the package-declaring parts (bounded reads). A
        // corrupt declared part means a corrupt package — never a pass.
        // §6: mandatory parts resolve individually — a missing or
        // duplicated (ambiguous) mandatory part is a genuine rejection,
        // never silently filtered away by listOfNotNull.
        val mainPartName = when (kind) {
            ZipPackageKind.DOCX -> "word/document.xml"
            ZipPackageKind.XLSX -> "xl/workbook.xml"
            ZipPackageKind.PPTX -> "ppt/presentation.xml"
            else -> null
        }
        val requiredPartNames: List<String> = when (kind) {
            ZipPackageKind.DOCX, ZipPackageKind.XLSX, ZipPackageKind.PPTX ->
                listOfNotNull("[Content_Types].xml", mainPartName)
            ZipPackageKind.ODT, ZipPackageKind.ODS, ZipPackageKind.ODP ->
                listOf("mimetype", "META-INF/manifest.xml")
            ZipPackageKind.PLAIN_ZIP -> emptyList() // unreachable (returned above)
        }
        val partsToVerify = mutableListOf<ZipEntryInfo>()
        for (name in requiredPartNames) {
            partsToVerify += info.entryNamed(name)
                ?: return invalid(FailureReason.INVALID_IMAGE)
        }
        // OOXML packages may also carry a manifest: verify it too when
        // unambiguously present. (Optional part — ambiguity only loses
        // this extra verification, never admits the package on it.)
        if (mainPartName != null) {
            info.entryNamed("META-INF/manifest.xml")?.let { partsToVerify += it }
        }
        for (part in partsToVerify) {
            reader.readEntryBytes(locatorUri, part, MAX_PACKAGE_PART_BYTES, retain = false)
                ?: return invalid(FailureReason.INVALID_IMAGE)
        }
        return valid(format, null, false)
    }

    // -- Text / CSV / RTF ----------------------------------------------------

    private fun validateText(
        head: ByteArray,
        capture: HeadCapture,
        valid: (FileFormat, Int?, Boolean) -> ContentValidationResult,
        invalid: (FailureReason) -> ContentValidationResult,
        unsupported: (FileFormat, Boolean) -> ContentValidationResult,
    ): ContentValidationResult {
        val text = decodePlausibleText(head) ?: return invalid(FailureReason.INVALID_IMAGE)
        val firstNonWhitespace = text.firstOrNull { !it.isWhitespace() }
        if (firstNonWhitespace == '{' && !text.trimStart().startsWith("{\\rtf")) {
            // JSON-shaped or brace-led content: not a plain-text document
            // we can honestly label TXT.
            return unsupported(FileFormat.UNKNOWN, false)
        }
        val trimmedLower = text.trimStart().lowercase()
        if (trimmedLower.startsWith("<?xml") || trimmedLower.startsWith("<!doctype") ||
            trimmedLower.startsWith("<html")
        ) {
            // Markup is never reinterpreted as text (and never executed).
            return unsupported(FileFormat.UNKNOWN, false)
        }
        if (text.trimStart().startsWith("{\\rtf")) {
            return valid(FileFormat.RTF, null, false)
        }
        return valid(if (looksLikeCsv(text)) FileFormat.CSV else FileFormat.TXT, null, false)
    }

    private fun looksLikeCsv(text: String): Boolean {
        val lines = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(200)
            .toList()
        if (lines.size < 2) return false
        val commaCounts = lines.map { line -> line.count { it == ',' } }
        val mode = commaCounts.groupingBy { it }.eachCount().maxByOrNull { it.value }
            ?: return false
        if (mode.key < 1) return false
        val consistent = commaCounts.count { it == mode.key }
        return consistent * 100 >= lines.size * 80
    }

    private fun decodePlausibleText(sample: ByteArray): String? {
        if (sample.isEmpty()) return null
        // Binary rejection: NUL bytes never occur in text we label.
        if (sample.any { it == 0.toByte() } &&
            !(sample.size >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) &&
            !(sample.size >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte())
        ) {
            // UTF-16 text is full of NULs; BOM-marked samples decode below.
            // Everything else with NULs is binary.
            if (!hasUtf16Bom(sample)) return null
        }
        decodeStrict(sample, StandardCharsets.UTF_8)?.let { return it }
        if (hasUtf16Bom(sample)) {
            val charset = if (sample[0] == 0xFF.toByte()) {
                StandardCharsets.UTF_16LE
            } else {
                StandardCharsets.UTF_16BE
            }
            decodeStrict(sample, charset)?.let { return it }
        }
        // Latin-1 plausibility: almost no C0 controls besides tab/LF/CR,
        // no DEL, no NUL (checked above).
        var controls = 0
        for (byte in sample) {
            val b = byte.toInt() and 0xFF
            if ((b < 0x09 || (b in 0x0E..0x1F) || b == 0x7F)) controls++
        }
        if (controls * 50 > sample.size) return null // >2% controls: binary
        return String(sample, Charsets.ISO_8859_1)
    }

    private fun hasUtf16Bom(sample: ByteArray): Boolean =
        sample.size >= 2 &&
            ((sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) ||
                (sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()))

    private fun decodeStrict(bytes: ByteArray, charset: java.nio.charset.Charset): String? {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            val buffer: CharBuffer = decoder.decode(ByteBuffer.wrap(bytes))
            buffer.toString()
        } catch (e: CharacterCodingException) {
            null
        }
    }

    private fun startsWith(bytes: ByteArray, prefix: ByteArray): Boolean {
        if (bytes.size < prefix.size) return false
        for (i in prefix.indices) if (bytes[i] != prefix[i]) return false
        return true
    }

    private fun looksLikePdfBody(head: ByteArray): Boolean {
        val sample = String(head, Charsets.ISO_8859_1)
        return sample.contains("xref") && sample.contains("trailer") &&
            sample.contains("startxref") && sample.contains("%%EOF")
    }

    private fun pdfMagicWithin(head: ByteArray): Boolean {
        val limit = minOf(head.size - PDF_HEADER.size, 1024)
        if (limit < 0) return false
        for (i in 0..limit) {
            var matches = true
            for (j in PDF_HEADER.indices) {
                if (head[i + j] != PDF_HEADER[j]) {
                    matches = false
                    break
                }
            }
            if (matches) return true
        }
        return false
    }

    private companion object {
        val PDF_HEADER = "%PDF-".toByteArray(Charsets.US_ASCII)
        val OLE_HEADER = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
        )
        val ZIP_LOCAL = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        val ZIP_EMPTY = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
        val RAR_HEADER = byteArrayOf(
            'R'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte(), '!'.code.toByte(),
        )
        val SEVEN_ZIP_HEADER = byteArrayOf(
            0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C,
        )
        val XREF_OBJECT_HEADER = Regex("""^\d+ \d+ obj$""")
        const val PDF_TAIL_BYTES = 256 * 1024
        const val MAX_PACKAGE_PART_BYTES = 16L * 1024L * 1024L
        /** Bounds for xref-chain page-count reads (a few KB in practice). */
        const val MAX_XREF_TABLE_BYTES = 1024 * 1024
        const val MAX_PDF_OBJECT_BYTES = 256 * 1024
        const val MAX_XREF_SECTIONS = 16
    }
}

/**
 * Minimal bounded OLE/CFB directory reader: validates the compound-file
 * header and FAT chain integrity, then returns the directory stream
 * names — enough to identify Word/Excel/PowerPoint structurally without
 * ever interpreting document contents.
 */
internal class OleDirectoryReader(private val opener: ContentOpener) {

    fun streamNames(locatorUri: String, sizeBytes: Long): Set<String>? {
        if (sizeBytes in 1..511) return null
        val header = BoundedStreamReader.captureRange(opener, locatorUri, 0, 512)
            ?: return null
        if (header.size < 512) return null
        val cursor = LeCursor(header)
        cursor.skip(24) // signature + CLSID
        cursor.skip(6) // minor/major versions + byte order
        val sectorShift = cursor.u16() // @30
        if (sectorShift != 9 && sectorShift != 12) return null
        val sectorSize = 1 shl sectorShift
        cursor.skip(2) // mini sector shift
        cursor.skip(6) // reserved
        cursor.u32() // number of directory sectors (@40, v4 only)
        val numFatSectors = cursor.u32() // @44
        val firstDirSector = cursor.u32() // @48
        cursor.u32() // transaction signature (@52)
        cursor.u32() // mini stream cutoff (@56)
        cursor.u32() // first mini FAT sector (@60)
        cursor.u32() // number of mini FAT sectors (@64)
        cursor.u32() // first DIFAT sector (@68)
        cursor.u32() // number of DIFAT sectors (@72); DIFAT[109] follows @76
        if (sizeBytes > 0) {
            // sectorCount derived from file size; guard all chains by it.
        }
        val maxSectors = if (sizeBytes > 0) {
            (sizeBytes / sectorSize + 1).coerceAtMost(MAX_SECTORS.toLong())
        } else {
            MAX_SECTORS.toLong()
        }
        if (numFatSectors > maxSectors) return null

        // DIFAT: 109 header entries + chained DIFAT sectors (bounded).
        val difat = mutableListOf<Long>()
        repeat(109) {
            val sector = cursor.u32()
            if (sector != FREE_SECTOR) difat.add(sector)
        }
        var nextDifat = cursor.u32()
        var difatGuard = 0
        while (nextDifat != END_OF_CHAIN && difatGuard++ < MAX_DIFAT_SECTORS) {
            val sectorBytes = readSector(locatorUri, nextDifat, sectorSize) ?: return null
            val sc = LeCursor(sectorBytes)
            val entriesPerSector = sectorSize / 4 - 1
            repeat(entriesPerSector) {
                val sector = sc.u32()
                if (sector != FREE_SECTOR) difat.add(sector)
            }
            nextDifat = sc.u32()
        }
        if (difat.size.toLong() < numFatSectors) return null

        // FAT: the sector-id table.
        val fat = LongArray((difat.size * (sectorSize / 4)).coerceAtMost(1_000_000))
        var fatPos = 0
        for (fatSector in difat) {
            val bytes = readSector(locatorUri, fatSector, sectorSize) ?: return null
            val sc = LeCursor(bytes)
            repeat(sectorSize / 4) {
                if (fatPos < fat.size) fat[fatPos++] = sc.u32()
            }
        }

        // Directory chain.
        val names = mutableSetOf<String>()
        var sector = firstDirSector
        var guard = 0
        val seen = mutableSetOf<Long>()
        while (sector != END_OF_CHAIN) {
            if (sector >= maxSectors || !seen.add(sector) || guard++ > MAX_DIR_SECTORS) {
                return null
            }
            val bytes = readSector(locatorUri, sector, sectorSize) ?: return null
            val sc = LeCursor(bytes)
            val entriesInSector = sectorSize / 128
            repeat(entriesInSector) {
                val entry = try {
                    sc.bytes(128)
                } catch (e: ZipFormatException) {
                    return null
                }
                val nameLen = u16At(entry, 64)
                val type = u16At(entry, 66)
                if (type == ENTRY_STREAM && nameLen in 2..64 && nameLen % 2 == 0) {
                    val name = String(entry, 0, nameLen - 2, Charsets.UTF_16LE)
                    if (name.isNotBlank()) names.add(name)
                }
            }
            sector = fatNext(fat, sector) ?: return null
        }
        return names
    }

    private fun fatNext(fat: LongArray, sector: Long): Long? {
        if (sector < 0 || sector >= fat.size) return null
        return fat[sector.toInt()]
    }

    private fun readSector(locatorUri: String, sector: Long, sectorSize: Int): ByteArray? {
        val offset = (sector + 1) * sectorSize
        return BoundedStreamReader.captureRange(opener, locatorUri, offset, sectorSize)
    }

    private fun u16At(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val FREE_SECTOR = 0xFFFFFFFFL
        const val END_OF_CHAIN = 0xFFFFFFFEL
        const val ENTRY_STREAM = 2
        const val MAX_SECTORS = 4_000_000
        const val MAX_DIFAT_SECTORS = 1024
        const val MAX_DIR_SECTORS = 4096
    }
}

/** Production document validator (PDF/OLE/OOXML/ODF/RTF/TXT/CSV). */
fun androidDocumentContentValidator(context: Context): DocumentContentValidator =
    DocumentContentValidator(
        opener = mediaContentOpener(context),
        sizeProvider = AndroidMediaSizeProvider(context),
    )
