package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import io.flutter.plugin.common.BinaryMessenger
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * [RecoveryEventBridge]: native events must be dispatched on the Android
 * main thread. The coordinator runs on IO; the bridge maps DTOs there but
 * posts the actual platform-channel send to the main thread and returns
 * immediately (never blocking the scan on the UI thread). These tests pin
 * that contract with a capturing poster + fake messenger.
 */
class RecoveryEventBridgeTest {

    private class RecordingMessenger : BinaryMessenger {
        val sentChannels = mutableListOf<String>()

        override fun send(channel: String, message: ByteBuffer?): ByteBuffer? {
            sentChannels += channel
            return null
        }

        override fun send(
            channel: String,
            message: ByteBuffer?,
            reply: BinaryMessenger.BinaryReply?,
        ) {
            sentChannels += channel
        }

        override fun setMessageHandler(
            channel: String,
            handler: BinaryMessenger.BinaryMessageHandler?,
        ) = Unit
    }

    private fun terminatedEvent() = ScanTerminatedEvent(
        sessionId = "session-1",
        state = ScanTerminalState.FAILED,
        totalCandidates = 0,
        sources = emptyList(),
        failureReason = FailureReason.SOURCE_FAILED,
        detailCode = "no_sources_registered",
    )

    private fun progressEvent() = ScanProgressEvent(
        sessionId = "session-1",
        sourceId = "src-a",
        itemsScanned = 3,
        candidatesFound = 1,
    )

    @Test
    fun sendsArePostedNotSentSynchronously() = runTest {
        val messenger = RecordingMessenger()
        val posted = mutableListOf<Runnable>()
        val bridge = RecoveryEventBridge(messenger) { runnable ->
            posted.add(runnable)
            true
        }

        assertTrue(bridge.onTerminated(terminatedEvent()))
        assertEquals(1, posted.size)
        // Nothing reached the platform channel from the IO thread.
        assertTrue(messenger.sentChannels.isEmpty())

        posted.single().run()
        assertEquals(1, messenger.sentChannels.size)
        assertTrue(
            messenger.sentChannels.single().contains("onScanTerminated"),
        )
    }

    @Test
    fun posterRejectionReportsDroppedDelivery() = runTest {
        val messenger = RecordingMessenger()
        val bridge = RecoveryEventBridge(messenger) { false }
        assertFalse(bridge.onProgress(progressEvent()))
        assertTrue(messenger.sentChannels.isEmpty())
    }

    @Test
    fun eventOrderPreservedThroughMainQueue() = runTest {
        val messenger = RecordingMessenger()
        val posted = mutableListOf<Runnable>()
        val bridge = RecoveryEventBridge(messenger) { runnable ->
            posted.add(runnable)
            true
        }

        assertTrue(bridge.onProgress(progressEvent()))
        assertTrue(bridge.onTerminated(terminatedEvent()))
        posted.forEach { it.run() }

        assertEquals(2, messenger.sentChannels.size)
        assertTrue(messenger.sentChannels[0].contains("onScanProgress"))
        assertTrue(messenger.sentChannels[1].contains("onScanTerminated"))
    }

    @Test
    fun failingSendDoesNotThrowIntoEngine() = runTest {
        val messenger = object : RecordingMessenger() {
            override fun send(channel: String, message: ByteBuffer?): ByteBuffer? {
                throw RuntimeException("engine gone")
            }

            override fun send(
                channel: String,
                message: ByteBuffer?,
                reply: BinaryMessenger.BinaryReply?,
            ) {
                throw RuntimeException("engine gone")
            }
        }
        val posted = mutableListOf<Runnable>()
        val bridge = RecoveryEventBridge(messenger) { runnable ->
            posted.add(runnable)
            true
        }
        assertTrue(bridge.onTerminated(terminatedEvent()))
        // Running the posted send must swallow the failure: delivery
        // loss is reconciled Dart-side via diagnostics, never a crash here.
        posted.single().run()
    }
}
