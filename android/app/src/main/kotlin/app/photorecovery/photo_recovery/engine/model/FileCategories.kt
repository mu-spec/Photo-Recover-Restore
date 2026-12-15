package app.photorecovery.photo_recovery.engine.model

/**
 * Category/format registry helpers (Phase 3A multi-file generalisation).
 *
 * These mappings are the single authority for:
 *  - which [FileCategory] a validated [FileFormat] belongs to;
 *  - the canonical MIME type reported for a *validated* format (never
 *    inferred from a filename/extension);
 *  - which categories a [ScanScope] includes;
 *  - which categories have a genuinely implemented engine in this build.
 *
 * Nothing here fabricates metadata: unknown/unmapped values stay null or
 * UNKNOWN so callers must report absence honestly.
 */
object FileFormatRegistry {

    fun categoryOf(format: FileFormat): FileCategory = when (format) {
        FileFormat.UNKNOWN -> FileCategory.OTHER
        FileFormat.JPEG, FileFormat.PNG, FileFormat.WEBP, FileFormat.HEIF,
        FileFormat.AVIF, FileFormat.GIF,
        -> FileCategory.PHOTO

        FileFormat.MP4, FileFormat.MOV, FileFormat.MKV, FileFormat.AVI,
        FileFormat.WEBM, FileFormat.THREE_GP,
        -> FileCategory.VIDEO

        FileFormat.MP3, FileFormat.WAV, FileFormat.AAC, FileFormat.M4A,
        FileFormat.FLAC, FileFormat.OGG, FileFormat.AMR, FileFormat.AWB,
        -> FileCategory.AUDIO

        FileFormat.PDF, FileFormat.DOC, FileFormat.DOCX, FileFormat.XLS,
        FileFormat.XLSX, FileFormat.PPT, FileFormat.PPTX, FileFormat.TXT,
        FileFormat.CSV, FileFormat.RTF, FileFormat.ODT, FileFormat.ODS,
        FileFormat.ODP,
        -> FileCategory.DOCUMENT

        FileFormat.ZIP, FileFormat.RAR, FileFormat.SEVEN_ZIP,
        -> FileCategory.ARCHIVE

        FileFormat.OTHER -> FileCategory.OTHER
    }

    /** Canonical MIME type for a validated format; null when none is known. */
    fun mimeTypeOf(format: FileFormat): String? = when (format) {
        FileFormat.UNKNOWN, FileFormat.OTHER -> null
        FileFormat.JPEG -> "image/jpeg"
        FileFormat.PNG -> "image/png"
        FileFormat.WEBP -> "image/webp"
        FileFormat.HEIF -> "image/heif"
        FileFormat.AVIF -> "image/avif"
        FileFormat.GIF -> "image/gif"
        FileFormat.MP4 -> "video/mp4"
        FileFormat.MOV -> "video/quicktime"
        FileFormat.MKV -> "video/x-matroska"
        FileFormat.AVI -> "video/x-msvideo"
        FileFormat.WEBM -> "video/webm"
        FileFormat.THREE_GP -> "video/3gpp"
        FileFormat.MP3 -> "audio/mpeg"
        FileFormat.WAV -> "audio/wav"
        FileFormat.AAC -> "audio/aac"
        FileFormat.M4A -> "audio/mp4"
        FileFormat.FLAC -> "audio/flac"
        FileFormat.OGG -> "audio/ogg"
        FileFormat.AMR -> "audio/amr"
        FileFormat.AWB -> "audio/amr-wb"
        FileFormat.PDF -> "application/pdf"
        FileFormat.DOC -> "application/msword"
        FileFormat.DOCX ->
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        FileFormat.XLS -> "application/vnd.ms-excel"
        FileFormat.XLSX ->
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        FileFormat.PPT -> "application/vnd.ms-powerpoint"
        FileFormat.PPTX ->
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        FileFormat.TXT -> "text/plain"
        FileFormat.CSV -> "text/csv"
        FileFormat.RTF -> "application/rtf"
        FileFormat.ODT -> "application/vnd.oasis.opendocument.text"
        FileFormat.ODS -> "application/vnd.oasis.opendocument.spreadsheet"
        FileFormat.ODP -> "application/vnd.oasis.opendocument.presentation"
        FileFormat.ZIP -> "application/zip"
        FileFormat.RAR -> "application/vnd.rar"
        FileFormat.SEVEN_ZIP -> "application/x-7z-compressed"
    }

    /** Photo formats with a genuine Phase 2 header validator. */
    val implementedPhotoFormats: Set<FileFormat> = setOf(
        FileFormat.JPEG,
        FileFormat.PNG,
        FileFormat.WEBP,
        FileFormat.HEIF,
        FileFormat.AVIF,
        FileFormat.GIF,
    )

    /** Video formats with a genuine structural + sampled-decode validator
     * (Phase 4A). Classification is by parsed container/track structure,
     * never by extension or provider MIME alone. */
    val implementedVideoFormats: Set<FileFormat> = setOf(
        FileFormat.MP4,
        FileFormat.MOV,
        FileFormat.MKV,
        FileFormat.AVI,
        FileFormat.WEBM,
        FileFormat.THREE_GP,
    )

    /** Audio formats with a genuine structural + sampled-decode validator
     * (Phase 4A), including voice-note containers (AMR/AWB) and Opus-in-Ogg
     * (reported at container level as OGG). */
    val implementedAudioFormats: Set<FileFormat> = setOf(
        FileFormat.MP3,
        FileFormat.WAV,
        FileFormat.AAC,
        FileFormat.M4A,
        FileFormat.FLAC,
        FileFormat.OGG,
        FileFormat.AMR,
        FileFormat.AWB,
    )

    /** Document formats with a genuine Phase 5A structural validator.
     * Classification is by parsed structure (PDF xref/trailer, OLE
     * compound streams, OOXML/ODF package parts, text plausibility),
     * never by extension. RAR/7Z are deliberately absent everywhere. */
    val implementedDocumentFormats: Set<FileFormat> = setOf(
        FileFormat.PDF,
        FileFormat.DOC,
        FileFormat.DOCX,
        FileFormat.XLS,
        FileFormat.XLSX,
        FileFormat.PPT,
        FileFormat.PPTX,
        FileFormat.TXT,
        FileFormat.CSV,
        FileFormat.RTF,
        FileFormat.ODT,
        FileFormat.ODS,
        FileFormat.ODP,
    )

    /** Archive formats with a genuine Phase 5A validator (streaming-safe
     * central-directory parse + bounded CRC verification). RAR and 7Z
     * remain unsupported: no reliable licensed pure-JVM validator is
     * justified in this build, and unsupported stays unsupported. */
    val implementedArchiveFormats: Set<FileFormat> = setOf(
        FileFormat.ZIP,
    )
}

/** Implemented photo formats stay in [ImageFormat] for the photo validator;
 * generic candidates carry [FileFormat]. Mapping is exhaustive, never ordinal. */
fun ImageFormat.toFileFormat(): FileFormat = when (this) {
    ImageFormat.JPEG -> FileFormat.JPEG
    ImageFormat.PNG -> FileFormat.PNG
    ImageFormat.WEBP -> FileFormat.WEBP
    ImageFormat.HEIF -> FileFormat.HEIF
    ImageFormat.AVIF -> FileFormat.AVIF
    ImageFormat.GIF -> FileFormat.GIF
    ImageFormat.UNKNOWN -> FileFormat.UNKNOWN
}

/** Inverse of [toFileFormat]; non-photo formats map to UNKNOWN honestly. */
fun FileFormat.toImageFormat(): ImageFormat = when (this) {
    FileFormat.JPEG -> ImageFormat.JPEG
    FileFormat.PNG -> ImageFormat.PNG
    FileFormat.WEBP -> ImageFormat.WEBP
    FileFormat.HEIF -> ImageFormat.HEIF
    FileFormat.AVIF -> ImageFormat.AVIF
    FileFormat.GIF -> ImageFormat.GIF
    else -> ImageFormat.UNKNOWN
}

/** Whether [scope] includes candidates/sources of [category]. OTHER scope is
 * the "other files" family: archives plus genuinely-other files. */
fun ScanScope.includes(category: FileCategory): Boolean = when (this) {
    ScanScope.ALL -> true
    ScanScope.PHOTO -> category == FileCategory.PHOTO
    ScanScope.VIDEO -> category == FileCategory.VIDEO
    ScanScope.AUDIO -> category == FileCategory.AUDIO
    ScanScope.DOCUMENT -> category == FileCategory.DOCUMENT
    ScanScope.OTHER ->
        category == FileCategory.ARCHIVE || category == FileCategory.OTHER
}

/**
 * Which categories have a genuinely implemented recovery engine in this
 * build. Photos since Phase 2; video/audio E1 engines in Phase 4A;
 * documents/archives genuine validators + walks in Phase 5A. OTHER has
 * no published format in this build and stays unimplemented — the home
 * "Other files" surface scans the ARCHIVE scope, never a fabricated
 * generic format. Capability/scan surfaces must report unimplemented
 * categories honestly — never as scannable.
 */
object CategoryEngines {
    fun isImplemented(category: FileCategory): Boolean = when (category) {
        FileCategory.PHOTO, FileCategory.VIDEO, FileCategory.AUDIO,
        FileCategory.DOCUMENT, FileCategory.ARCHIVE,
        -> true

        FileCategory.OTHER -> false
    }
}
