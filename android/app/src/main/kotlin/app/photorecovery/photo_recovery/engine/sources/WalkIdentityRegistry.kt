package app.photorecovery.photo_recovery.engine.sources

import java.util.concurrent.ConcurrentHashMap

/**
 * Cross-source, per-scan identity claims for Phase 3 walk sources.
 *
 * The same underlying file can be reachable through several planes at
 * once — a raw path on the legacy plane and a SAF document id inside a
 * user-granted tree, or a `.thumbnails` directory reached from two seed
 * roots. [tryClaim] gives the first publisher ownership of the item's
 * identity keys; later rediscoveries are suppressed and counted as
 * identity duplicates (never presented twice).
 *
 * Crucially, claims are keyed on *item identity* (canonical path, SAF
 * document identity, MediaStore URI) — never on content hash. Two
 * distinct files with identical bytes keep separate identities and both
 * publish (FR-21); hash equality remains presentation-only grouping.
 *
 * Self-scoping: [beginSession] resets the registry whenever the session
 * id changes, so consecutive scans never suppress each other's finds.
 */
class WalkIdentityRegistry {

    private val claimed = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var sessionId: String? = null

    /** Starts a fresh claim set when [newSessionId] differs from the current one. */
    fun beginSession(newSessionId: String) {
        if (sessionId != newSessionId) {
            synchronized(this) {
                if (sessionId != newSessionId) {
                    claimed.clear()
                    sessionId = newSessionId
                }
            }
        }
    }

    /**
     * Atomically claims all [keys] for this scan. Returns false (claiming
     * nothing) when any key is already owned — the caller counts an
     * identity duplicate. Empty key sets never claim.
     */
    fun tryClaim(keys: Collection<String>): Boolean {
        if (keys.isEmpty()) return false
        synchronized(claimed) {
            if (keys.any { it in claimed }) return false
            claimed.addAll(keys)
            return true
        }
    }

    fun isClaimed(key: String): Boolean = key in claimed

    /** Number of identity keys claimed in the current scan session. */
    val claimedCount: Int
        get() = claimed.size

    companion object {
        /** Canonical-path identity (shared across legacy + SAF-normalised paths). */
        fun pathKey(canonicalPath: String): String = "p:$canonicalPath"

        /** SAF document identity: volume id + provider document id. */
        fun safKey(volumeId: String, documentId: String): String = "s:$volumeId:$documentId"

        /** MediaStore content-URI identity. */
        fun mediaKey(contentUri: String): String = "m:$contentUri"
    }
}
