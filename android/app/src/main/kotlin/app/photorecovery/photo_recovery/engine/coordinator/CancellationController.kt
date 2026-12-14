package app.photorecovery.photo_recovery.engine.coordinator

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cooperative cancellation for one scan session.
 *
 * Cancellation is prompt without being destructive: [cancel] flags the
 * session and cancels the owning coroutine job; sources observe it through
 * [checkActive] between units of work. Already-validated candidates found
 * before cancellation are retained and labelled as such by the terminal
 * CANCELLED state — never silently discarded or misreported as complete.
 */
class CancellationController {

    private val cancelled = AtomicBoolean(false)

    @Volatile
    private var job: Job? = null

    val isCancelled: Boolean
        get() = cancelled.get()

    /** Binds the owning scan job so [cancel] stops in-flight children promptly. */
    fun attachJob(job: Job) {
        this.job = job
        if (cancelled.get()) job.cancel(CancellationException(CANCEL_MESSAGE))
    }

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) {
            job?.cancel(CancellationException(CANCEL_MESSAGE))
        }
    }

    /** Throws [CancellationException] when this session was cancelled. */
    fun checkActive() {
        if (cancelled.get()) throw CancellationException(CANCEL_MESSAGE)
    }

    companion object {
        const val CANCEL_MESSAGE = "scan_cancelled"
    }
}
