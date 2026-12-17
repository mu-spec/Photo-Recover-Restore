package app.photorecovery.photo_recovery.engine.coordinator

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAdder

/**
 * Low-overhead genuine performance instrumentation (Phase 9 §31).
 *
 * Monotonic-clock durations and counters collected at real work sites
 * (scan setup, first candidate/batch, per-source execution, invariant
 * validation, reconciliation, hashing, previews, restoration,
 * cancellation). Keys are stable and documented; values are MEASURED
 * milliseconds/counts only — unavailable metrics are absent from the
 * snapshot, never estimated. No paths or candidate content are logged.
 *
 * Session semantics: [resetSession] clears at scan start; restoration
 * keys accumulate across scans (they describe restore operations, not
 * scan sessions) — diagnostics labels state this precisely.
 */
object PerformanceMetrics {

    private val counters = ConcurrentHashMap<String, LongAdder>()
    private val maxima = ConcurrentHashMap<String, AtomicLong>()
    private val durationsMs = ConcurrentHashMap<String, LongAdder>()

    @Volatile
    private var sessionStartNs: Long = 0L
    private val firstCandidateRecorded = AtomicBoolean(false)
    private val firstBatchRecorded = AtomicBoolean(false)
    private val sourceConcurrency = AtomicLong(0L)
    private val sourceConcurrencyHighWater = AtomicLong(0L)
    private val cancelRequestedAtNs = AtomicLong(0L)

    fun resetSession() {
        // Restore measurements outlive scan sessions regardless of metric
        // kind; clearing only the counter map silently discarded restore
        // durations/maxima and made snapshot semantics inconsistent.
        for (key in durationsMs.keys.toList()) {
            if (!key.startsWith(RESTORE_PREFIX)) durationsMs.remove(key)
        }
        for (key in maxima.keys.toList()) {
            if (!key.startsWith(RESTORE_PREFIX)) maxima.remove(key)
        }
        for (key in counters.keys.toList()) {
            if (!key.startsWith(RESTORE_PREFIX)) counters.remove(key)
        }
        sessionStartNs = System.nanoTime()
        sourceConcurrency.set(0L)
        sourceConcurrencyHighWater.set(0L)
        firstCandidateRecorded.set(false)
        firstBatchRecorded.set(false)
        cancelRequestedAtNs.set(0L)
    }

    fun scanInitializationFinished() {
        if (sessionStartNs > 0L) {
            recordDurationMs("scan_initialization_ms", System.nanoTime() - sessionStartNs)
        }
    }

    fun scanFinished(startedNs: Long) {
        recordDurationMs("scan_total_ms", System.nanoTime() - startedNs)
        val cancelAt = cancelRequestedAtNs.getAndSet(0L)
        if (cancelAt > 0L) {
            recordDurationMs("cancellation_latency_ms", System.nanoTime() - cancelAt)
        }
    }

    fun cancellationRequested() {
        cancelRequestedAtNs.compareAndSet(0L, System.nanoTime())
    }

    fun sessionStartNs(): Long = sessionStartNs

    fun recordMaximum(key: String, value: Long) {
        val maximum = maxima.computeIfAbsent(key) { AtomicLong(0L) }
        while (true) {
            val current = maximum.get()
            if (value <= current || maximum.compareAndSet(current, value)) break
        }
    }

    fun increment(key: String, delta: Long = 1L) {
        counters.computeIfAbsent(key) { LongAdder() }.add(delta)
    }

    /** Records a measured duration in whole milliseconds (min 0). */
    fun recordDurationMs(key: String, durationNs: Long) {
        val ms = (durationNs / 1_000_000L).coerceAtLeast(0L)
        durationsMs.computeIfAbsent(key) { LongAdder() }.add(ms)
    }

    fun recordDurationMs(key: String, startedNs: Long, endedNs: Long) {
        recordDurationMs(key, endedNs - startedNs)
    }

    /** First genuine candidate of the session (latency from scan start). */
    fun firstCandidate() {
        if (firstCandidateRecorded.compareAndSet(false, true) &&
            sessionStartNs > 0L
        ) {
            recordDurationMs("first_candidate_ms", System.nanoTime() - sessionStartNs)
        }
    }

    /** First published batch of the session. */
    fun firstBatch() {
        if (firstBatchRecorded.compareAndSet(false, true) &&
            sessionStartNs > 0L
        ) {
            recordDurationMs("first_batch_ms", System.nanoTime() - sessionStartNs)
        }
    }

    fun sourceStarted() {
        val nowActive = sourceConcurrency.incrementAndGet()
        while (true) {
            val current = sourceConcurrencyHighWater.get()
            if (nowActive <= current) break
            if (sourceConcurrencyHighWater.compareAndSet(current, nowActive)) break
        }
    }

    fun sourceFinished() {
        sourceConcurrency.decrementAndGet()
    }

    /** Stable-key snapshot for diagnostics (measured values only). */
    fun snapshot(): Map<String, Long> {
        val out = linkedMapOf<String, Long>()
        for ((key, adder) in durationsMs) out[key] = adder.sum()
        for ((key, adder) in counters) out[key] = adder.sum()
        for ((key, maximum) in maxima) out[key] = maximum.get()
        val highWater = sourceConcurrencyHighWater.get()
        if (highWater > 0L) out["source_concurrency_high_water"] = highWater
        return out
    }

    private const val RESTORE_PREFIX = "restore_"
}

/** Inline measured-duration helper (monotonic). */
inline fun <T> measuredMs(key: String, block: () -> T): T {
    val started = System.nanoTime()
    try {
        return block()
    } finally {
        PerformanceMetrics.recordDurationMs(key, System.nanoTime() - started)
    }
}
