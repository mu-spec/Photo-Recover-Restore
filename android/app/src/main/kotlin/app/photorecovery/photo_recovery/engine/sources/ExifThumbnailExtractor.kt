package app.photorecovery.photo_recovery.engine.sources

/**
 * Pure EXIF/TIFF embedded-thumbnail extraction (Phase 4).
 *
 * Parses the APP1 `Exif\0\0` payload of a JPEG segment: TIFF byte order,
 * IFD0 walk, IFD1 thumbnail tags (`JPEGInterchangeFormat` 0x0201 +
 * `JPEGInterchangeFormatLength` 0x0202) and the IFD0 orientation tag.
 * Every offset/length is bounds- and overflow-checked against the APP1
 * payload; malformed metadata yields null, never a guess. This extractor
 * is deliberately pure (ByteArray in, facts out) so it is JVM-testable
 * with deterministic synthetic fixtures; byte-level validation of the
 * extracted range happens in the carving pipeline's decode gate.
 */
object ExifThumbnailExtractor {

    private const val TIFF_HEADER_BYTES = 8
    private const val EXIF_PREFIX_BYTES = 6
    private const val MAX_IFD_ENTRIES = 256
    private const val TAG_ORIENTATION = 0x0112
    private const val TAG_THUMB_OFFSET = 0x0201
    private const val TAG_THUMB_LENGTH = 0x0202
    private const val TYPE_SHORT = 3
    private const val TYPE_LONG = 4

    data class ExifThumbnail(
        /** Offset of the thumbnail within the APP1 payload (from `Exif\0\0`). */
        val offsetInApp1Payload: Long,
        val lengthBytes: Int,
        /** EXIF orientation (1..8) from IFD0, or 1 when absent/invalid. */
        val orientation: Int,
    )

    /**
     * @param app1Payload APP1 bytes starting at `Exif\0\0` (i.e. the
     *   segment payload after the 2-byte length field).
     */
    fun extract(app1Payload: ByteArray): ExifThumbnail? {
        if (app1Payload.size < EXIF_PREFIX_BYTES + TIFF_HEADER_BYTES) return null
        if (!app1Payload.copyOfRange(0, EXIF_PREFIX_BYTES)
                .contentEquals(EXIF_PREFIX)
        ) {
            return null
        }
        val tiffStart = EXIF_PREFIX_BYTES
        val littleEndian = when {
            app1Payload[tiffStart] == 'I'.code.toByte() &&
                app1Payload[tiffStart + 1] == 'I'.code.toByte() -> true

            app1Payload[tiffStart] == 'M'.code.toByte() &&
                app1Payload[tiffStart + 1] == 'M'.code.toByte() -> false

            else -> return null
        }
        if (u16At(app1Payload, tiffStart + 2, littleEndian) != 42) return null
        val ifd0Offset = u32At(app1Payload, tiffStart + 4, littleEndian) ?: return null
        if (ifd0Offset < TIFF_HEADER_BYTES || ifd0Offset > Int.MAX_VALUE) return null
        val ifd0 = readIfd(app1Payload, tiffStart, ifd0Offset.toInt(), littleEndian)
            ?: return null
        val orientation = (u16Value(ifd0, TAG_ORIENTATION, app1Payload, littleEndian)
            ?.takeIf { it in 1..8 }) ?: 1

        // IFD1 follows IFD0: the next-IFD offset sits right after IFD0's
        // entries.
        val ifd0EntriesEnd = tiffStart + ifd0Offset.toInt() + 2 + ifd0.size * 12
        val ifd1OffsetValue = if (ifd0EntriesEnd + 4 <= app1Payload.size) {
            u32At(app1Payload, ifd0EntriesEnd, littleEndian)
        } else {
            null
        }
        val ifd1 = if (ifd1OffsetValue != null &&
            ifd1OffsetValue >= TIFF_HEADER_BYTES &&
            ifd1OffsetValue <= Int.MAX_VALUE
        ) {
            readIfd(app1Payload, tiffStart, ifd1OffsetValue.toInt(), littleEndian)
        } else {
            null
        } ?: return null

        val thumbOffsetInTiff = u32Value(
            ifd1, TAG_THUMB_OFFSET, app1Payload, littleEndian,
        ) ?: return null
        val thumbLength = u32Value(
            ifd1, TAG_THUMB_LENGTH, app1Payload, littleEndian,
        ) ?: return null
        if (thumbLength <= 0L || thumbLength > Int.MAX_VALUE) return null
        // Overflow-safe bounds: the absolute range must sit inside the
        // payload (all values are Longs here, so no wrap is possible).
        val absoluteStart = EXIF_PREFIX_BYTES + thumbOffsetInTiff
        if (absoluteStart < 0L ||
            absoluteStart + thumbLength > app1Payload.size ||
            absoluteStart + thumbLength < absoluteStart
        ) {
            return null
        }
        return ExifThumbnail(
            offsetInApp1Payload = absoluteStart,
            lengthBytes = thumbLength.toInt(),
            orientation = orientation,
        )
    }

    private data class IfdEntry(
        val tag: Int,
        val type: Int,
        /** Absolute payload offset of the entry's 4-byte value field. */
        val valueOffsetInPayload: Int,
    )

    private fun readIfd(
        payload: ByteArray,
        tiffStart: Int,
        ifdOffsetInTiff: Int,
        littleEndian: Boolean,
    ): List<IfdEntry>? {
        val base = tiffStart + ifdOffsetInTiff
        val count = u16At(payload, base, littleEndian) ?: return null
        if (count > MAX_IFD_ENTRIES) return null
        // Entries (12 bytes each) + the next-IFD pointer must fit.
        val entriesEnd = base + 2 + count * 12
        if (entriesEnd < base || entriesEnd + 4 > payload.size) return null
        val entries = ArrayList<IfdEntry>(count)
        for (i in 0 until count) {
            val entryPos = base + 2 + i * 12
            val tag = u16At(payload, entryPos, littleEndian) ?: return null
            val type = u16At(payload, entryPos + 2, littleEndian) ?: return null
            entries.add(IfdEntry(tag, type, entryPos + 8))
        }
        return entries
    }

    private fun u16At(payload: ByteArray, offset: Int, littleEndian: Boolean): Int? {
        if (offset < 0 || offset + 2 > payload.size) return null
        val a = payload[offset].toInt() and 0xFF
        val b = payload[offset + 1].toInt() and 0xFF
        return if (littleEndian) a or (b shl 8) else (a shl 8) or b
    }

    private fun u32At(payload: ByteArray, offset: Int, littleEndian: Boolean): Long? {
        if (offset < 0 || offset + 4 > payload.size) return null
        val b0 = payload[offset].toLong() and 0xFF
        val b1 = payload[offset + 1].toLong() and 0xFF
        val b2 = payload[offset + 2].toLong() and 0xFF
        val b3 = payload[offset + 3].toLong() and 0xFF
        return if (littleEndian) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    /** SHORT scalar (type 3) from an entry's value field, when typed so. */
    private fun u16Value(
        entries: List<IfdEntry>,
        tag: Int,
        payload: ByteArray,
        littleEndian: Boolean,
    ): Int? {
        val entry = entries.firstOrNull { it.tag == tag } ?: return null
        if (entry.type != TYPE_SHORT) return null
        val pos = entry.valueOffsetInPayload
        // SHORT values occupy the field's first two bytes in file order.
        return u16At(payload, pos, littleEndian)
    }

    /** LONG scalar (type 4) from an entry's value field, when typed so. */
    private fun u32Value(
        entries: List<IfdEntry>,
        tag: Int,
        payload: ByteArray,
        littleEndian: Boolean,
    ): Long? {
        val entry = entries.firstOrNull { it.tag == tag } ?: return null
        if (entry.type != TYPE_LONG) return null
        return u32At(payload, entry.valueOffsetInPayload, littleEndian)
    }

    private val EXIF_PREFIX = "Exif\u0000\u0000".toByteArray(Charsets.US_ASCII)
}
