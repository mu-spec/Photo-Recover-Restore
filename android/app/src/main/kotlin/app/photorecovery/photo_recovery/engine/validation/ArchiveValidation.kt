package app.photorecovery.photo_recovery.engine.validation

import android.content.Context
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.FileFormatRegistry
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream

/**
 * Phase 5A genuine ZIP package reading + archive validation.
 *
 * Strategy (streaming-safe, bounded, no extraction anywhere):
 *  1. Read the bounded tail window and locate the End Of Central
 *     Directory (EOCD), following the ZIP64 locator/record when the
 *     32-bit fields carry the 0xFFFF/0xFFFFFFFF sentinels.
 *  2. Read the central directory (bounded) and parse every entry with
 *     overflow-checked arithmetic — names, methods, flags (encryption),
 *     CRC-32, compressed/uncompressed sizes (ZIP64 extra field when
 *     present), local-header offsets.
 *  3. Verify entry data by seeking to each local header, re-checking it
 *     against the central record, then inflating exactly the recorded
 *     compressed byte count while recomputing CRC-32 and the expanded
 *     size — under hard entry-count and expanded-size budgets
 *     (decompression-bomb protection). Nothing is ever written out:
 *     entry bytes live only in bounded transient buffers for the CRC
 *     check or for package-marker inspection, and entry *names* are
 *     treated as data, never as filesystem paths (path-traversal names
 *     are listed verbatim in previews and can never escape — there is
 *     no extraction path to escape from).
 *
 * The same reader classifies OOXML (DOCX/XLSX/PPTX) and ODF packages so
 * the document and archive lanes stay strictly isolated: a Word package
 * is never an "ordinary ZIP", and a plain ZIP is never a document.
 */

/** One central-directory entry, bounds-checked at parse time. */
internal data class ZipEntryInfo(
    val name: String,
    val method: Int,
    val flags: Int,
    val crc32: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val localHeaderOffset: Long,
) {
    val encrypted: Boolean get() = flags and 0x0001 != 0
}

/** Parsed ZIP package structure (no entry data retained). */
internal class ZipPackageInfo(
    val entries: List<ZipEntryInfo>,
    val zip64: Boolean,
) {
    val entryNames: Set<String> = entries.map { it.name }.toSet()
    val encryptedAny: Boolean = entries.any { it.encrypted }
    val duplicateNameCount: Int = entries.size - entryNames.size

    fun entryNamed(name: String): ZipEntryInfo? {
        // Ambiguous (duplicated) declared parts resolve to nothing:
        // verification fails closed rather than picking a winner among
        // conflicting entries (Phase 6 hostile-archive hardening).
        val matches = entries.filter { it.name == name }
        return matches.singleOrNull()
    }
}

/** Structural failure of a ZIP package (truncated/corrupt/overflowing). */
internal class ZipFormatException(message: String) : Exception(message)

/** Package classification shared by the document and archive lanes. */
internal enum class ZipPackageKind {
    PLAIN_ZIP,
    DOCX,
    XLSX,
    PPTX,
    ODT,
    ODS,
    ODP,
}

/** Hard bounds for every ZIP inspection (never silently exceeded). */
internal object ZipLimits {
    const val MAX_TAIL_BYTES = 1024 * 1024
    const val MAX_CD_BYTES = 32L * 1024L * 1024L
    const val MAX_ENTRIES = 8192
    const val MAX_TOTAL_INFLATED_BYTES = 512L * 1024L * 1024L
    const val MAX_ENTRY_INFLATED_BYTES = 512L * 1024L * 1024L
}

/** Bounded exact-length substream: reads at most [remaining] bytes. */
private class ExactLengthInputStream(
    private val source: InputStream,
    private var remaining: Long,
) : InputStream() {
    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = source.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining <= 0) return -1
        val want = minOf(length.toLong(), remaining).toInt()
        val n = source.read(buffer, offset, want)
        if (n > 0) remaining -= n
        return n
    }

    override fun available(): Int = minOf(source.available().toLong(), remaining).toInt()

    override fun close() = source.close()
}

/** Little-endian cursor over a bounded byte window (all reads checked). */
internal class LeCursor(private val bytes: ByteArray) {
    var pos: Int = 0
        private set

    /** Bounds-checked repositioning (the only external way to move [pos]). */
    fun seek(newPos: Int) {
        require(newPos in 0..bytes.size) {
            "cursor seek out of bounds: $newPos of ${bytes.size}"
        }
        pos = newPos
    }

    fun remaining(): Int = bytes.size - pos

    fun u16(): Int {
        requireBytes(2)
        val v = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
        pos += 2
        return v
    }

    fun u32(): Long {
        requireBytes(4)
        var v = 0L
        for (i in 0 until 4) v = v or ((bytes[pos + i].toLong() and 0xFF) shl (8 * i))
        pos += 4
        return v
    }

    fun u64(): Long {
        requireBytes(8)
        var v = 0L
        for (i in 0 until 8) {
            val b = bytes[pos + i].toLong() and 0xFF
            if (i == 7 && b >= 0x80) throw ZipFormatException("u64 overflow")
            v = v or (b shl (8 * i))
        }
        pos += 8
        return v
    }

    fun bytes(count: Int): ByteArray {
        requireBytes(count)
        val out = bytes.copyOfRange(pos, pos + count)
        pos += count
        return out
    }

    fun skip(count: Int) {
        requireBytes(count)
        pos += count
    }

    fun atEnd(): Boolean = pos == bytes.size

    private fun requireBytes(count: Int) {
        if (count < 0 || pos > bytes.size - count) throw ZipFormatException("truncated")
    }
}

internal object ZipSignatures {
    const val LOCAL_HEADER = 0x04034b50L
    const val CENTRAL_HEADER = 0x02014b50L
    const val EOCD = 0x06054b50L
    const val ZIP64_EOCD = 0x06064b50L
    const val ZIP64_LOCATOR = 0x07064b50L
}

internal object BoundedStreamReader {

    /** Reads up to [length] bytes starting at [offset] (fewer at EOF). */
    fun captureRange(
        opener: ContentOpener,
        locatorUri: String,
        offset: Long,
        length: Int,
    ): ByteArray? {
        if (offset < 0 || length < 0) return null
        val stream = try {
            opener.open(locatorUri)
        } catch (e: Exception) {
            null
        } ?: return null
        return stream.use { input ->
            if (!skipFully(input, offset)) return@use null
            val out = ByteArrayOutputStream(minOf(length, 64 * 1024))
            val buffer = ByteArray(8192)
            var left = length
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, left))
                if (n < 0) break
                out.write(buffer, 0, n)
                left -= n
            }
            out.toByteArray()
        }
    }

    /**
     * Captures the last [maxTailBytes] of the file. With a known size this
     * is a single range read; without one it streams once retaining only
     * a bounded rolling window.
     */
    fun captureTail(
        opener: ContentOpener,
        locatorUri: String,
        sizeBytes: Long?,
        maxTailBytes: Int,
    ): ByteArray? {
        if (sizeBytes != null && sizeBytes >= 0) {
            val length = minOf(sizeBytes, maxTailBytes.toLong()).toInt()
            return captureRange(opener, locatorUri, sizeBytes - length, length)
        }
        val stream = try {
            opener.open(locatorUri)
        } catch (e: Exception) {
            null
        } ?: return null
        return stream.use { input ->
            var window = ByteArray(0)
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) continue
                val merged = window + buffer.copyOf(n)
                window = if (merged.size > maxTailBytes) {
                    merged.copyOfRange(merged.size - maxTailBytes, merged.size)
                } else {
                    merged
                }
            }
            window
        }
    }

    internal fun skipFully(input: InputStream, count: Long): Boolean {
        var left = count
        val buffer = ByteArray(8192)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
            if (n < 0) return false
            left -= n
        }
        return true
    }
}

/** Central-directory-first ZIP package reader (see file header). */
internal class ZipPackageReader(
    private val opener: ContentOpener,
) {

    fun inspect(locatorUri: String, sizeBytes: Long?): ZipPackageInfo {
        val tail = BoundedStreamReader.captureTail(
            opener, locatorUri, sizeBytes, ZipLimits.MAX_TAIL_BYTES,
        ) ?: throw ZipFormatException("unreadable tail")
        if (tail.size < 22) throw ZipFormatException("too small for EOCD")

        val eocdRel = findEocd(tail)
        val eocd = LeCursor(tail)
        eocd.seek(eocdRel)
        if (eocd.u32() != ZipSignatures.EOCD) throw ZipFormatException("bad EOCD signature")
        val diskNumber = eocd.u16()
        val centralDirectoryDisk = eocd.u16()
        var entriesOnDisk = eocd.u16().toLong()
        var entriesTotal = eocd.u16().toLong()
        var cdSize = eocd.u32()
        var cdOffset = eocd.u32()
        if (diskNumber != 0 || centralDirectoryDisk != 0) {
            throw ZipFormatException("multi-disk archives unsupported")
        }
        var zip64 = false

        if (entriesTotal == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) {
            zip64 = true
            if (eocdRel < 20) throw ZipFormatException("zip64 locator missing")
            val locator = LeCursor(tail)
            locator.seek(eocdRel - 20)
            if (locator.u32() != ZipSignatures.ZIP64_LOCATOR) {
                throw ZipFormatException("bad zip64 locator")
            }
            val zip64RecordDisk = locator.u32()
            val recordOffset = locator.u64()
            val totalDisks = locator.u32()
            if (zip64RecordDisk != 0L || totalDisks != 1L) {
                throw ZipFormatException("multi-disk ZIP64 archives unsupported")
            }
            val recordBytes = BoundedStreamReader.captureRange(
                opener, locatorUri, recordOffset, 56,
            ) ?: throw ZipFormatException("zip64 record unreadable")
            val record = LeCursor(recordBytes)
            if (record.u32() != ZipSignatures.ZIP64_EOCD) {
                throw ZipFormatException("bad zip64 record")
            }
            record.skip(12) // size + versions
            val zip64DiskNumber = record.u32()
            val zip64CentralDirectoryDisk = record.u32()
            entriesOnDisk = record.u64()
            entriesTotal = record.u64()
            cdSize = record.u64()
            cdOffset = record.u64()
            if (zip64DiskNumber != 0L || zip64CentralDirectoryDisk != 0L) {
                throw ZipFormatException("multi-disk ZIP64 archives unsupported")
            }
        }

        if (entriesOnDisk != entriesTotal) {
            throw ZipFormatException("multi-disk archives unsupported")
        }
        if (entriesTotal < 0 || entriesTotal > ZipLimits.MAX_ENTRIES) {
            throw ZipFormatException("entry count out of bounds")
        }
        if (cdSize < 0 || cdSize > ZipLimits.MAX_CD_BYTES) {
            throw ZipFormatException("central directory too large")
        }
        if (sizeBytes != null && sizeBytes >= 0) {
            if (cdOffset < 0 || cdOffset > sizeBytes || cdSize > sizeBytes - cdOffset) {
                throw ZipFormatException("central directory out of file bounds")
            }
        }
        val cdBytes = if (cdSize == 0L) {
            ByteArray(0)
        } else {
            BoundedStreamReader.captureRange(opener, locatorUri, cdOffset, cdSize.toInt())
                ?: throw ZipFormatException("central directory unreadable")
        }
        if (cdBytes.size.toLong() < cdSize) throw ZipFormatException("truncated central directory")

        val cursor = LeCursor(cdBytes)
        val entries = ArrayList<ZipEntryInfo>(minOf(entriesTotal.toInt(), 1024))
        while (!cursor.atEnd()) {
            if (cursor.u32() != ZipSignatures.CENTRAL_HEADER) {
                throw ZipFormatException("bad central header signature")
            }
            cursor.skip(4) // versions made/needed
            val flags = cursor.u16()
            val method = cursor.u16()
            cursor.skip(4) // time/date
            val crc = cursor.u32()
            var compressed = cursor.u32()
            var uncompressed = cursor.u32()
            val nameLen = cursor.u16()
            val extraLen = cursor.u16()
            val commentLen = cursor.u16()
            cursor.skip(4) // disk start + internal attrs
            cursor.skip(4) // external attrs
            var localOffset = cursor.u32()
            val name = String(cursor.bytes(nameLen), Charsets.UTF_8)
            val extra = cursor.bytes(extraLen)
            cursor.skip(commentLen)

            if (compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL ||
                localOffset == 0xFFFFFFFFL
            ) {
                zip64 = true
                val extraCursor = LeCursor(extra)
                while (!extraCursor.atEnd()) {
                    val tag = extraCursor.u16()
                    val size = extraCursor.u16()
                    val field = extraCursor.bytes(size)
                    if (tag == 0x0001) {
                        val fieldCursor = LeCursor(field)
                        if (uncompressed == 0xFFFFFFFFL) uncompressed = fieldCursor.u64()
                        if (compressed == 0xFFFFFFFFL) compressed = fieldCursor.u64()
                        if (localOffset == 0xFFFFFFFFL) localOffset = fieldCursor.u64()
                    }
                }
                if (compressed == 0xFFFFFFFFL || uncompressed == 0xFFFFFFFFL ||
                    localOffset == 0xFFFFFFFFL
                ) {
                    throw ZipFormatException("unresolved zip64 entry fields")
                }
            }
            if (compressed < 0 || uncompressed < 0 || localOffset < 0) {
                throw ZipFormatException("negative entry field")
            }
            entries.add(
                ZipEntryInfo(
                    name = name,
                    method = method,
                    flags = flags,
                    crc32 = crc,
                    compressedSize = compressed,
                    uncompressedSize = uncompressed,
                    localHeaderOffset = localOffset,
                ),
            )
            if (entries.size > ZipLimits.MAX_ENTRIES) {
                throw ZipFormatException("entry count out of bounds")
            }
        }
        if (entries.size.toLong() != entriesTotal) {
            throw ZipFormatException("entry count mismatch")
        }
        return ZipPackageInfo(entries, zip64)
    }

    /**
     * Classifies OOXML/ODF packages by their required parts. [PLAIN_ZIP]
     * means "a structurally read ZIP with no document package markers" —
     * the archive lane owns it; every other kind is a document package.
     * ODF identity follows the spec: the FIRST entry is `mimetype`,
     * stored uncompressed, carrying the exact ODF media type.
     */
    fun classifyPackage(locatorUri: String, info: ZipPackageInfo): ZipPackageKind {
        val names = info.entryNames
        if ("[Content_Types].xml" in names) {
            return when {
                "word/document.xml" in names -> ZipPackageKind.DOCX
                "xl/workbook.xml" in names -> ZipPackageKind.XLSX
                "ppt/presentation.xml" in names -> ZipPackageKind.PPTX
                else -> ZipPackageKind.PLAIN_ZIP
            }
        }
        val first = info.entries.firstOrNull()
        if (first != null && first.name == "mimetype" && first.method == 0 &&
            first.uncompressedSize in 1..128 && "META-INF/manifest.xml" in names
        ) {
            val mime = readEntryBytes(locatorUri, first, 128)
                ?.toString(Charsets.UTF_8)
            return when (mime) {
                "application/vnd.oasis.opendocument.text" -> ZipPackageKind.ODT
                "application/vnd.oasis.opendocument.spreadsheet" -> ZipPackageKind.ODS
                "application/vnd.oasis.opendocument.presentation" -> ZipPackageKind.ODP
                else -> ZipPackageKind.PLAIN_ZIP
            }
        }
        return ZipPackageKind.PLAIN_ZIP
    }

    /**
     * Recomputes one entry's CRC-32 and expanded size from its real
     * bytes (bounded local-header re-check first). Returns the expanded
     * bytes when [retain] is set and within [maxOutputBytes]; otherwise
     * returns an empty byte array on verified success and null on any
     * mismatch, overflow, unsupported method, or budget breach.
     */
    fun readEntryBytes(
        locatorUri: String,
        entry: ZipEntryInfo,
        maxOutputBytes: Long,
        retain: Boolean = true,
    ): ByteArray? {
        if (entry.uncompressedSize > maxOutputBytes) return null
        if (entry.method != 0 && entry.method != 8) return null
        val stream = try {
            opener.open(locatorUri)
        } catch (e: Exception) {
            null
        } ?: return null
        return stream.use { input ->
            if (!BoundedStreamReader.skipFully(input, entry.localHeaderOffset)) return@use null
            val header = ByteArray(30)
            if (!readFully(input, header)) return@use null
            val cursor = LeCursor(header)
            if (cursor.u32() != ZipSignatures.LOCAL_HEADER) return@use null
            cursor.skip(22)
            val nameLen = cursor.u16()
            val extraLen = cursor.u16()
            val headerName = ByteArray(nameLen)
            if (nameLen > 0 && !readFully(input, headerName)) return@use null
            if (String(headerName, Charsets.UTF_8) != entry.name) return@use null
            if (!BoundedStreamReader.skipFully(input, extraLen.toLong())) return@use null

            val exact = ExactLengthInputStream(input, entry.compressedSize)
            val crc = CRC32()
            var produced = 0L
            val collected = if (retain) ByteArrayOutputStream() else null
            val buffer = ByteArray(8192)
            val inflater = if (entry.method == 8) java.util.zip.Inflater(true) else null
            try {
                val data: InputStream = if (inflater != null) {
                    // ZIP method 8 stores raw DEFLATE streams (RFC 1951),
                    // not the zlib-wrapped format assumed by Inflater's default.
                    java.util.zip.InflaterInputStream(exact, inflater)
                } else {
                    exact
                }
                val withinLimit = data.use dataUse@{ inflated ->
                    while (true) {
                        val n = inflated.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        produced += n
                        if (produced > maxOutputBytes) return@dataUse false
                        crc.update(buffer, 0, n)
                        collected?.write(buffer, 0, n)
                    }
                    true
                }
                if (!withinLimit) return@use null
            } catch (e: Exception) {
                return@use null
            } finally {
                // InflaterInputStream only ends an internally-created
                // Inflater; release the native inflater we constructed.
                inflater?.end()
            }
            if (produced != entry.uncompressedSize) return null
            if (crc.value != entry.crc32) return null
            collected?.toByteArray() ?: ByteArray(0)
        }
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var read = 0
        while (read < target.size) {
            val n = input.read(target, read, target.size - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun findEocd(tail: ByteArray): Int {
        val earliest = maxOf(0, tail.size - 22 - 65536)
        var pos = tail.size - 22
        while (pos >= earliest) {
            if (tail[pos] == 0x50.toByte() && tail[pos + 1] == 0x4B.toByte() &&
                tail[pos + 2] == 0x05.toByte() && tail[pos + 3] == 0x06.toByte()
            ) {
                val commentLen = (tail[pos + 20].toInt() and 0xFF) or
                    ((tail[pos + 21].toInt() and 0xFF) shl 8)
                if (pos + 22 + commentLen == tail.size) return pos
            }
            pos--
        }
        throw ZipFormatException("end of central directory not found")
    }
}

/**
 * Production ZIP archive validator (Phase 5A): central-directory parse +
 * bounded full-data CRC verification. OOXML/ODF packages are refused as
 * archives (UNSUPPORTED) so categories stay isolated; encrypted
 * archives are identified honestly and never published as intact.
 */
class ArchiveContentValidator(
    private val opener: ContentOpener,
    private val sizeProvider: MediaSizeProvider,
) : ContentValidator {

    override val category: FileCategory = FileCategory.ARCHIVE

    override val supportedFormats: Set<FileFormat> =
        FileFormatRegistry.implementedArchiveFormats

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
        fun result(
            status: ValidationStatus,
            failure: FailureReason = FailureReason.NONE,
            hashState: HashVerificationState = capture.hashState,
            encrypted: Boolean = false,
        ) = ContentValidationResult(
            status = status,
            failureReason = failure,
            fileFormat = FileFormat.ZIP,
            mimeType = FileFormatRegistry.mimeTypeOf(FileFormat.ZIP),
            sizeBytes = sizeBytes,
            sha256 = capture.sha256,
            hashVerificationState = hashState,
            encrypted = encrypted,
        )

        val head = capture.headBytes
        val looksZip = head.size >= 4 && (
            (head[0] == 0x50.toByte() && head[1] == 0x4B.toByte() &&
                ((head[2] == 0x03.toByte() && head[3] == 0x04.toByte()) ||
                    (head[2] == 0x05.toByte() && head[3] == 0x06.toByte()) ||
                    (head[2] == 0x07.toByte() && head[3] == 0x08.toByte())))
            )
        if (!looksZip) {
            return result(ValidationStatus.UNSUPPORTED_FORMAT, FailureReason.INVALID_IMAGE)
        }

        val reader = ZipPackageReader(opener)
        val info = try {
            reader.inspect(locatorUri, if (sizeBytes > 0) sizeBytes else knownSize)
        } catch (e: ZipFormatException) {
            return result(ValidationStatus.INVALID_STRUCTURE, FailureReason.INVALID_IMAGE)
        } catch (e: Exception) {
            return result(ValidationStatus.INVALID_STRUCTURE, FailureReason.IO_ERROR)
        }

        // Category isolation: Office/OpenDocument packages are documents.
        if (reader.classifyPackage(locatorUri, info) != ZipPackageKind.PLAIN_ZIP) {
            return ContentValidationResult(
                status = ValidationStatus.UNSUPPORTED_FORMAT,
                failureReason = FailureReason.INVALID_IMAGE,
                sizeBytes = sizeBytes,
                sha256 = capture.sha256,
                hashVerificationState = capture.hashState,
            )
        }

        if (info.encryptedAny) {
            // Contents cannot be verified without decryption (never
            // attempted); never advertise as an intact archive.
            return result(
                ValidationStatus.UNSUPPORTED_FORMAT,
                FailureReason.INVALID_IMAGE,
                encrypted = true,
            )
        }

        var totalInflated = 0L
        for (entry in info.entries) {
            totalInflated += entry.uncompressedSize
            if (totalInflated > ZipLimits.MAX_TOTAL_INFLATED_BYTES ||
                entry.uncompressedSize > ZipLimits.MAX_ENTRY_INFLATED_BYTES
            ) {
                return result(ValidationStatus.INVALID_STRUCTURE, FailureReason.INVALID_IMAGE)
            }
        }
        for (entry in info.entries) {
            val verified = reader.readEntryBytes(
                locatorUri, entry, ZipLimits.MAX_ENTRY_INFLATED_BYTES, retain = false,
            ) ?: return result(ValidationStatus.INVALID_STRUCTURE, FailureReason.INVALID_IMAGE)
            check(verified.isEmpty())
        }
        return result(ValidationStatus.VALID)
    }
}

/** Production archive validator (ZIP; RAR/7Z honestly unsupported). */
fun androidArchiveContentValidator(context: Context): ArchiveContentValidator =
    ArchiveContentValidator(
        opener = mediaContentOpener(context),
        sizeProvider = AndroidMediaSizeProvider(context),
    )
