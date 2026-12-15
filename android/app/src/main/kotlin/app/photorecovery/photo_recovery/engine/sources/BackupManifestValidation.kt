package app.photorecovery.photo_recovery.engine.sources

/**
 * Backup-provenance fail-closed gate. There is no production-accepted
 * vendor/tool-specific backup structure in this build. A generic
 * manifest filename, folder name, or candidate name-and-size listing is
 * not independently authenticated provenance, so the answer remains
 * false until a format-specific parser and candidate-bound proof are
 * implemented and reviewed.
 */
object BackupManifestValidator {
    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_MANIFEST_LINES = 5000

    /** Generic text listings are never accepted as backup proof. */
    @Suppress("UNUSED_PARAMETER")
    fun isProvenManifest(
        lines: List<String>,
        candidateName: String,
        candidateSizeBytes: Long?,
    ): Boolean = false
}
