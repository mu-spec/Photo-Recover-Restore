package app.photorecovery.photo_recovery.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryResourceBudgetTest {

    @Test
    fun cancelledWorkReleasesItsSharedPermit() = runTest {
        val job = launch {
            RecoveryResourceBudget.withPermit { awaitCancellation() }
        }
        testScheduler.runCurrent()
        assertEquals(1, RecoveryResourceBudget.activeOperations)
        job.cancelAndJoin()
        assertEquals(0, RecoveryResourceBudget.activeOperations)
    }

    @Test
    fun combinedHeavyOperationsNeverExceedSharedBudget() = runTest {
        val workers = (0 until 12).map {
            async {
                RecoveryResourceBudget.withPermit {
                    delay(10L)
                }
            }
        }
        workers.forEach { it.await() }

        assertEquals(0, RecoveryResourceBudget.activeOperations)
        assertTrue(
            RecoveryResourceBudget.highWaterMark <=
                RecoveryResourceBudget.MAX_CONCURRENT_HEAVY_OPERATIONS,
        )
        assertTrue(RecoveryResourceBudget.highWaterMark > 0)
    }
}
