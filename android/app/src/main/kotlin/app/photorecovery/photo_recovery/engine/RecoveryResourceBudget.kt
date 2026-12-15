package app.photorecovery.photo_recovery.engine

import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.atomic.AtomicInteger

/**
 * One process-wide permit budget shared by expensive recovery workloads.
 * Source traversal, preview decode and verified-copy restoration all take
 * a permit here in addition to their lane-specific limits, so independent
 * semaphores cannot add up to an unbounded memory/IO/CPU burst.
 */
object RecoveryResourceBudget {
    const val MAX_CONCURRENT_HEAVY_OPERATIONS = 4
    private val permits = Semaphore(MAX_CONCURRENT_HEAVY_OPERATIONS)
    private val active = AtomicInteger(0)
    private val highWater = AtomicInteger(0)

    val activeOperations: Int get() = active.get()
    val highWaterMark: Int get() = highWater.get()

    suspend fun <T> withPermit(block: suspend () -> T): T {
        permits.acquire()
        val now = active.incrementAndGet()
        while (true) {
            val previous = highWater.get()
            if (now <= previous || highWater.compareAndSet(previous, now)) break
        }
        try {
            return block()
        } finally {
            active.decrementAndGet()
            permits.release()
        }
    }
}
