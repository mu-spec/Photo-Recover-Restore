package app.photorecovery.photo_recovery.engine.coordinator

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CancellationController]: cooperative flag + owned-job cancellation.
 * Sources observe prompt cancellation via [CancellationController.checkActive].
 */
class CancellationControllerTest {

    @Test
    fun initiallyActiveCheckActiveDoesNotThrow() {
        val controller = CancellationController()
        assertFalse(controller.isCancelled)
        controller.checkActive() // must not throw
    }

    @Test
    fun cancelFlagsSessionAndCancelsAttachedJob() {
        val controller = CancellationController()
        val job = Job()
        controller.attachJob(job)
        controller.cancel()
        assertTrue(controller.isCancelled)
        assertTrue(job.isCancelled)
        assertThrows(CancellationException::class.java) {
            controller.checkActive()
        }
    }

    @Test
    fun cancelIsIdempotent() {
        val controller = CancellationController()
        val job = Job()
        controller.attachJob(job)
        controller.cancel()
        controller.cancel() // second call is a no-op, not an error
        assertTrue(controller.isCancelled)
        assertTrue(job.isCancelled)
    }

    @Test
    fun attachingJobAfterCancelCancelsItImmediately() {
        val controller = CancellationController()
        controller.cancel()
        val lateJob = Job()
        controller.attachJob(lateJob)
        assertTrue(lateJob.isCancelled)
    }

    @Test
    fun cancelCauseIsScanCancelled() {
        val controller = CancellationController()
        controller.cancel()
        val error = assertThrows(CancellationException::class.java) {
            controller.checkActive()
        }
        assertTrue(error.message?.contains(CancellationController.CANCEL_MESSAGE) == true)
    }
}
