package app.photorecovery.photo_recovery.engine.playback

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import java.io.File

/**
 * Genuine, user-initiated audio playback for recovered audio candidates
 * (Phase 4A). Plays the candidate's own bytes through a platform
 * [MediaPlayer] — never autoplay, never a substitute stream.
 *
 * Lifecycle honesty:
 *  - [play] is only ever invoked from an explicit user action (the
 *    details-sheet Play control via the bridge);
 *  - [stop] is called when the sheet closes, when a new item is played,
 *    on engine shutdown, and whenever playback is no longer valid;
 *  - completion/error/unavailability are reported through [onFinished]
 *    with a machine-readable reason so the UI can never show a stale
 *    "playing" state.
 *
 * All entry points are synchronised: the bridge may call from binder
 * threads while MediaPlayer callbacks arrive on its own threads.
 */
class CandidateAudioPlayer(context: Context) {

    private val appContext: Context = context.applicationContext
    private val lock = Any()

    /** Reason codes in this build. */
    var onFinished: ((reasonCode: String) -> Unit)? = null

    private var player: MediaPlayer? = null
    private var currentLocator: String? = null

    /** True while audio is actually playing. */
    val isPlaying: Boolean
        get() = synchronized(lock) {
            try {
                player?.isPlaying == true
            } catch (e: Exception) {
                false
            }
        }

    /** Locator currently loaded (playing or paused at player level). */
    val playingLocator: String?
        get() = synchronized(lock) { currentLocator }

    /**
     * Starts playback of [locatorUri] (content URI or file path).
     * Returns true only when playback genuinely started; on any failure
     * the player is released, [onFinished] fires `unavailable`, and
     * false is returned.
     */
    fun play(locatorUri: String): Boolean {
        synchronized(lock) {
            stopLocked(notifyFinished = false)
            val mediaPlayer = MediaPlayer()
            player = mediaPlayer
            currentLocator = locatorUri
            return try {
                mediaPlayer.setOnCompletionListener {
                    synchronized(lock) {
                        releaseLocked()
                        onFinished?.invoke(REASON_COMPLETED)
                    }
                }
                mediaPlayer.setOnErrorListener { _, _, _ ->
                    synchronized(lock) {
                        releaseLocked()
                        onFinished?.invoke(REASON_ERROR)
                    }
                    true
                }
                if (locatorUri.startsWith("content://")) {
                    mediaPlayer.setDataSource(appContext, Uri.parse(locatorUri))
                } else {
                    val path = if (locatorUri.startsWith("file://")) {
                        Uri.parse(locatorUri).path
                    } else {
                        locatorUri
                    }
                    if (path.isNullOrBlank()) {
                        throw IllegalArgumentException("empty path")
                    }
                    mediaPlayer.setDataSource(File(path).absolutePath)
                }
                mediaPlayer.prepare()
                mediaPlayer.start()
                true
            } catch (e: Exception) {
                releaseLocked()
                onFinished?.invoke(REASON_UNAVAILABLE)
                false
            }
        }
    }

    /**
     * Stops playback and releases the player. Fires [onFinished] with
     * `stopped` only when something was actually loaded — callers use
     * this on sheet close / revoke / shutdown paths.
     */
    fun stop() {
        synchronized(lock) {
            val wasLoaded = player != null
            stopLocked(notifyFinished = false)
            if (wasLoaded) onFinished?.invoke(REASON_STOPPED)
        }
    }

    private fun stopLocked(notifyFinished: Boolean) {
        val current = player ?: return
        try {
            if (current.isPlaying) current.stop()
        } catch (e: Exception) {
            // Already stopped/released by the platform; release below.
        }
        releaseLocked()
        if (notifyFinished) onFinished?.invoke(REASON_STOPPED)
    }

    private fun releaseLocked() {
        try {
            player?.release()
        } catch (e: Exception) {
            // Best-effort release only.
        }
        player = null
        currentLocator = null
    }

    companion object {
        const val REASON_COMPLETED = "completed"
        const val REASON_STOPPED = "stopped"
        const val REASON_UNAVAILABLE = "unavailable"
        const val REASON_ERROR = "error"
    }
}
