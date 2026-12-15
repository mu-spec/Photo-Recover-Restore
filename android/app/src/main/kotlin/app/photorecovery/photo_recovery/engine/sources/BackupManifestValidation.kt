package app.photorecovery.photo_recovery.engine.sources

/**
 * Bounded backup-manifest provenance validation (Phase 8 corrections §5).
 *
 * A manifest-NAMED sibling proves nothing by itself. Publication as a
 * backup artifact additionally requires bounded inspection establishing
 * an actual relationship between the manifest's recorded entries and
 * the specific candidate:
 *
 *  - the manifest is readable, non-empty, bounded (byte/line caps),
 *    and text (binary content is malformed for this purpose);
 *  - at least one entry line references the candidate by its exact
 *    file name as a delimited token (substring tricks like
 *    `MY<candidate>` or `<candidate>.bak` do not count);
 *  - an entry line whose size field contradicts the candidate's known
 *    size never counts;
 *  - provenance requires an entry line containing the candidate name
 *    AND its exact size as a standalone integer (Phase 9 §28: an
 *    arbitrary index-like file merely listing filenames — however
 *    many — never establishes provenance on its own).
 *
 * Empty files, arbitrary manifest-named files, malformed/binary
 * structures, manifests about OTHER files, and prose merely mentioning
 * a filename all fail closed. This validator is deliberately
 * format-generic over line-oriented index/manifest text (the common
 * shapes simple backup tools and exporters write); where no supported
 * structure can be validated, the backup lane excludes the candidate
 * rather than inflating results.
 */
object BackupManifestValidator {

    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_MANIFEST_LINES = 5000

    /**
     * Pure provenance decision over already-bounded text lines.
     * [candidateName] is the candidate's exact display/file name;
     * [candidateSizeBytes] the declared size when known.
     */
    fun isProvenManifest(
        lines: List<String>,
        candidateName: String,
        candidateSizeBytes: Long?,
    ): Boolean {
        if (lines.isEmpty() || candidateName.isBlank()) return false
        if (lines.size > MAX_MANIFEST_LINES) return false
        if (lines.any { it.contains('\u0000') }) return false

        val entryLines = lines.filter { containsDelimitedName(it, candidateName) }
        if (entryLines.isEmpty()) return false

        // Standalone integers in the line, excluding any that are part
        // of the candidate name itself (e.g. the year in IMG_2023.jpg).
        // Handles TSV/CSV fields and JSON-ish "size":4242 shapes alike.
        fun numericFields(line: String): List<Long> =
            INTEGER_TOKEN.findAll(line.replace(candidateName, ""))
                .mapNotNull { it.value.toLongOrNull() }
                .toList()

        fun contradicted(line: String): Boolean {
            if (candidateSizeBytes == null) return false
            val numbers = numericFields(line)
            return numbers.isNotEmpty() && candidateSizeBytes !in numbers
        }

        val cleanEntries = entryLines.filterNot { contradicted(it) }
        if (cleanEntries.isEmpty()) return false

        // Strong proof only (§28): exact name + exact size on one
        // non-contradicted entry line. Name-only listings, however
        // index-like, are ambiguous and excluded.
        if (candidateSizeBytes == null) return false
        return cleanEntries.any { candidateSizeBytes in numericFields(it) }
    }

    /** True when [line] contains [name] as a delimited token. */
    internal fun containsDelimitedName(line: String, name: String): Boolean {
        var from = 0
        while (true) {
            val idx = line.indexOf(name, from)
            if (idx < 0) return false
            val beforeOk = idx == 0 || line[idx - 1] in DELIMITERS
            val afterIdx = idx + name.length
            val afterOk = afterIdx >= line.length || line[afterIdx] in DELIMITERS
            if (beforeOk && afterOk) return true
            from = idx + 1
        }
    }

    private val INTEGER_TOKEN = Regex("\\d+")
    private val DELIMITERS = setOf('\t', ',', ';', ' ', '"', '\'', '[', ']', '{', '}')
}

