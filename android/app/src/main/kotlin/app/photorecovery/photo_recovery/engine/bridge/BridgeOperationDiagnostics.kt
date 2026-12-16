package app.photorecovery.photo_recovery.engine.bridge

import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Bounded, privacy-safe diagnostics for Flutter/Kotlin bridge operations. */
internal object BridgeOperationDiagnostics {
    private const val TAG = "RecoveryBridge"
    private const val WINDOW_MS = 60_000L
    private const val MAX_LOGS_PER_OPERATION = 4
    private const val MAX_OPERATIONS = 48

    private data class Window(
        val startedAtMs: AtomicLong = AtomicLong(System.currentTimeMillis()),
        val emitted: AtomicInteger = AtomicInteger(0),
        val suppressed: AtomicInteger = AtomicInteger(0),
    )

    private val windows = ConcurrentHashMap<String, Window>()

    fun <T> measure(operation: String, block: () -> T): T {
        val started = System.nanoTime()
        return try {
            block().also {
                record(operation, started, outcome = "ok")
            }
        } catch (error: Throwable) {
            record(
                operation = operation,
                startedNs = started,
                outcome = "failed",
                code = (error as? FlutterError)?.code ?: "native_exception",
                exceptionType = error.javaClass.simpleName,
            )
            throw error
        }
    }

    suspend fun <T> measureSuspend(operation: String, block: suspend () -> T): T {
        val started = System.nanoTime()
        return try {
            block().also {
                record(operation, started, outcome = "ok")
            }
        } catch (error: Throwable) {
            record(
                operation = operation,
                startedNs = started,
                outcome = "failed",
                code = (error as? FlutterError)?.code ?: "native_exception",
                exceptionType = error.javaClass.simpleName,
            )
            throw error
        }
    }

    fun failure(operation: String, code: String, error: Throwable? = null) {
        record(
            operation = operation,
            startedNs = System.nanoTime(),
            outcome = "failed",
            code = code,
            exceptionType = error?.javaClass?.simpleName,
        )
    }

    private fun record(
        operation: String,
        startedNs: Long,
        outcome: String,
        code: String = "none",
        exceptionType: String? = null,
    ) {
        val safeOperation = operation.filter { it.isLetterOrDigit() || it == '_' }.take(48)
        if (windows.size >= MAX_OPERATIONS && !windows.containsKey(safeOperation)) {
            // Operation names are static. Refuse new keys if a caller ever
            // violates that invariant; never let diagnostic state grow unbounded.
            return
        }
        val window = windows.computeIfAbsent(safeOperation) { Window() }
        val now = System.currentTimeMillis()
        synchronized(window) {
            if (now - window.startedAtMs.get() >= WINDOW_MS) {
                window.startedAtMs.set(now)
                window.emitted.set(0)
                window.suppressed.set(0)
            }
            if (window.emitted.get() >= MAX_LOGS_PER_OPERATION) {
                window.suppressed.incrementAndGet()
                return
            }
            val suppressed = window.suppressed.getAndSet(0)
            window.emitted.incrementAndGet()
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
            val safeCode = code.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                .take(48).ifEmpty { "unknown" }
            val line = "op=$safeOperation duration_ms=$elapsedMs outcome=$outcome " +
                "code=$safeCode exception_type=${exceptionType ?: "none"} " +
                "suppressed=$suppressed"
            if (outcome == "ok") Log.i(TAG, line) else Log.w(TAG, line)
        }
    }
}
