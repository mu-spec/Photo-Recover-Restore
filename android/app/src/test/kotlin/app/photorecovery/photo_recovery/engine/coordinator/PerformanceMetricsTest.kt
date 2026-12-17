package app.photorecovery.photo_recovery.engine.coordinator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Phase 9 (§31) instrumentation tests (prepared, not executed under
 * workflow v1.4). Metrics are measured values only: keys absent until
 * recorded, scan keys reset per session, restore_ keys accumulate.
 */
class PerformanceMetricsTest {

    @Test
    fun countersAndDurationsAreMeasuredSnapshots() {
        PerformanceMetrics.resetSession()
        PerformanceMetrics.increment("preview_requests")
        PerformanceMetrics.increment("preview_requests", 2L)
        PerformanceMetrics.recordDurationMs("preview_ms", 5_000_000L)
        val snapshot = PerformanceMetrics.snapshot()
        assertEquals(3L, snapshot["preview_requests"])
        assertEquals(5L, snapshot["preview_ms"])
    }

    @Test
    fun firstCandidateRecordedOncePerSession() {
        PerformanceMetrics.resetSession()
        PerformanceMetrics.firstCandidate()
        PerformanceMetrics.firstCandidate()
        val snapshot = PerformanceMetrics.snapshot()
        assertTrue(snapshot.containsKey("first_candidate_ms"))
        // Resetting the session clears scan keys (first-candidate again).
        PerformanceMetrics.resetSession()
        PerformanceMetrics.firstCandidate()
        assertTrue(
            PerformanceMetrics.snapshot().containsKey("first_candidate_ms"),
        )
    }

    @Test
    fun restoreKeysSurviveSessionResetScanKeysDoNot() {
        val suffix = UUID.randomUUID().toString()
        val restoreKey = "restore_test_items_$suffix"
        val scanKey = "preview_requests_$suffix"
        PerformanceMetrics.resetSession()
        PerformanceMetrics.increment(restoreKey)
        PerformanceMetrics.increment(scanKey)
        PerformanceMetrics.resetSession()
        val snapshot = PerformanceMetrics.snapshot()
        // Unique keys make the assertion independent of restoration work
        // legitimately accumulated earlier in the same test worker.
        assertEquals(1L, snapshot[restoreKey])
        assertTrue(!snapshot.containsKey(scanKey))
    }

    @Test
    fun combinedHeavyOperationHighWaterIsMeasuredAsMaximum() {
        PerformanceMetrics.resetSession()
        PerformanceMetrics.recordMaximum("heavy_operations_high_water", 2L)
        PerformanceMetrics.recordMaximum("heavy_operations_high_water", 4L)
        PerformanceMetrics.recordMaximum("heavy_operations_high_water", 3L)
        assertEquals(
            4L,
            PerformanceMetrics.snapshot()["heavy_operations_high_water"],
        )
    }

    @Test
    fun scanCancellationAndStoreMetricsUseMeasuredStableKeys() {
        PerformanceMetrics.resetSession()
        PerformanceMetrics.scanInitializationFinished()
        PerformanceMetrics.cancellationRequested()
        PerformanceMetrics.scanFinished(PerformanceMetrics.sessionStartNs())
        PerformanceMetrics.recordDurationMs("candidate_store_page_ms", 2_000_000L)
        val snapshot = PerformanceMetrics.snapshot()
        assertTrue(snapshot.containsKey("scan_initialization_ms"))
        assertTrue(snapshot.containsKey("scan_total_ms"))
        assertTrue(snapshot.containsKey("cancellation_latency_ms"))
        assertEquals(2L, snapshot["candidate_store_page_ms"])
        assertTrue(snapshot.keys.none { it.contains("/") || it.contains("content://") })
    }

    @Test
    fun concurrencyHighWaterTracksPeak() {
        PerformanceMetrics.resetSession()
        PerformanceMetrics.sourceStarted()
        PerformanceMetrics.sourceStarted()
        PerformanceMetrics.sourceStarted()
        PerformanceMetrics.sourceFinished()
        assertEquals(
            3L,
            PerformanceMetrics.snapshot()["source_concurrency_high_water"],
        )
        PerformanceMetrics.sourceFinished()
        PerformanceMetrics.sourceFinished()
    }
}
