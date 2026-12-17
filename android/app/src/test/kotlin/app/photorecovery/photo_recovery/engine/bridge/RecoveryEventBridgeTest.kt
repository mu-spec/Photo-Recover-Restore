package app.photorecovery.photo_recovery.engine.bridge

import app.photorecovery.photo_recovery.engine.model.CandidateBatchEvent
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ScanProgressEvent
import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import app.photorecovery.photo_recovery.engine.model.ScanTerminatedEvent
import io.flutter.plugin.common.BinaryMessenger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.coroutines.CoroutineContext

/**
 * [RecoveryEventBridge]: native events are suspending Pigeon sends that must
 * run on the Android main dispatcher and complete only on the Dart
 * acknowledgement. The bridge maps DTOs on the caller (IO) thread, switches
 * with `withContext` to the injected main dispatcher, serialises sends, and
 * reports the *actual* outcome bounded by the delivery timeout — never a
 * fire-and-forget queue submission. These tests pin that contract with a
 * fake [BinaryMessenger] speaking the real wire protocol (valid Pigeon ack
 * replies) and an injected dispatcher, so no Android main looper is needed.
 */
class RecoveryEventBridgeTest {

    /**
     * Fake [BinaryMessenger] implementing the actual Flutter SDK interface
     * (explicitly `open` so tests can subclass it):
     *  - two-arg `send` is `void` in Java — it returns [Unit], not a buffer;
     *  - three-arg `send` receives the reply callback — the fake answers
     *    with a *valid Pigeon acknowledgement* (an encoded empty reply
     *    list, per the generated `RecoveryEventApi` resume rules), an
     *    encoded error list, or nothing at all ([neverReply]).
     *
     * Outgoing payloads are decoded with the production codec so tests can
     * assert DTO contents and session correlation, not just channel names.
     */
    private open class RecordingMessenger : BinaryMessenger {
        val sentChannels = mutableListOf<String>()
        val payloads = mutableListOf<Any?>()

        /** When true, sends are recorded but never acknowledged. */
        var neverReply = false

        /** When true, sends are acknowledged with a Pigeon error reply. */
        var replyWithError = false

        override fun send(channel: String, message: ByteBuffer?) {
            record(channel, message)
        }

        override fun send(
            channel: String,
            message: ByteBuffer?,
            reply: BinaryMessenger.BinaryReply?,
        ) {
            record(channel, message)
            if (neverReply) return
            reply?.reply(if (replyWithError) errorAck() else successAck())
        }

        override fun setMessageHandler(
            channel: String,
            handler: BinaryMessenger.BinaryMessageHandler?,
        ) = Unit

        private fun record(channel: String, message: ByteBuffer?) {
            sentChannels += channel
            if (message != null) {
                // A BinaryMessenger owns its buffer position. Inspect a
                // duplicate rewound to the beginning so the observer does
                // not consume/mutate the exact buffer being sent through
                // the Pigeon channel.
                val payloadBuffer = message.duplicate().apply { position(0) }
                payloads += RecoveryEventApi.codec.decodeMessage(payloadBuffer)
            }
        }

        // Pigeon v30.0.5's Dart wrapResponse(empty: true) is an encoded
        // empty list. Keep the acknowledgement envelope in the same
        // position-zero form the Flutter engine delivers to BasicMessageChannel.
        private fun encodeReply(values: List<Any?>): ByteBuffer =
            requireNotNull(RecoveryEventApi.codec.encodeMessage(values)).apply {
                position(0)
            }

        private fun successAck(): ByteBuffer = encodeReply(emptyList())

        private fun errorAck(): ByteBuffer = encodeReply(
            listOf("bridge_error", "engine gone", null),
        )
    }

    /** Dispatcher that records real queued dispatches on the test scheduler. */
    private class RecordingDispatcher(
        scheduler: TestCoroutineScheduler,
    ) : CoroutineDispatcher() {
        var dispatchCount = 0
            private set

        // UnconfinedTestDispatcher is intentionally not a delegate: its
        // dispatch() is not a general-purpose queue operation and throws
        // when called directly without its YieldContext. StandardTestDispatcher
        // models the injected main queue and lets runTest drive its scheduler.
        private val delegate = StandardTestDispatcher(scheduler)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatchCount++
            delegate.dispatch(context, block)
        }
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

    private fun bridge(
        messenger: BinaryMessenger,
        mainDispatcher: CoroutineDispatcher = UnconfinedTestDispatcher(),
        deliveryTimeoutMs: Long = RecoveryEventBridge.DEFAULT_DELIVERY_TIMEOUT_MS,
    ) = RecoveryEventBridge(
        binaryMessenger = messenger,
        mainDispatcher = mainDispatcher,
        deliveryTimeoutMs = deliveryTimeoutMs,
    )

    private fun singlePayloadDto(messenger: RecordingMessenger, index: Int): Any? =
        (messenger.payloads[index] as List<*>).single()

    @Test
    fun successfulDeliveryWaitsForAckOnInjectedMainDispatcher() = runTest {
        val messenger = RecordingMessenger()
        val mainDispatcher = RecordingDispatcher(testScheduler)
        val bridge = bridge(messenger, mainDispatcher = mainDispatcher)

        // Returns true only after the Dart ack resumes the suspend send.
        assertTrue(bridge.onTerminated(terminatedEvent()))
        assertEquals(1, messenger.sentChannels.size)
        assertTrue(
            messenger.sentChannels.single().contains("onScanTerminated"),
        )
        // The send really switched to the injected main dispatcher.
        assertTrue(mainDispatcher.dispatchCount >= 1)
        // Session correlation: the wire DTO carries this event's session.
        val dto = singlePayloadDto(messenger, 0) as ScanTerminatedDto
        assertEquals("session-1", dto.sessionId)
        assertEquals("no_sources_registered", dto.detailCode)
    }

    @Test
    fun eventOrderAndSessionCorrelationPreserved() = runTest {
        val messenger = RecordingMessenger()
        val bridge = bridge(
            messenger,
            mainDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        assertTrue(bridge.onProgress(progressEvent()))
        assertTrue(
            bridge.onCandidateBatch(
                CandidateBatchEvent(sessionId = "session-1", candidates = emptyList()),
            ),
        )
        assertTrue(bridge.onTerminated(terminatedEvent()))

        assertEquals(3, messenger.sentChannels.size)
        assertTrue(messenger.sentChannels[0].contains("onScanProgress"))
        assertTrue(messenger.sentChannels[1].contains("onCandidateBatch"))
        assertTrue(messenger.sentChannels[2].contains("onScanTerminated"))
        val progress = singlePayloadDto(messenger, 0) as ScanProgressDto
        assertEquals("session-1", progress.sessionId)
        assertEquals("src-a", progress.sourceId)
        val batch = singlePayloadDto(messenger, 1) as CandidateBatchDto
        assertEquals("session-1", batch.sessionId)
        val terminated = singlePayloadDto(messenger, 2) as ScanTerminatedDto
        assertEquals("session-1", terminated.sessionId)
    }

    @Test
    fun missingAckTimesOutReturnsFalseAndLaterDeliveryStillWorks() = runTest {
        val messenger = RecordingMessenger().apply { neverReply = true }
        val bridge = bridge(
            messenger,
            mainDispatcher = UnconfinedTestDispatcher(testScheduler),
            deliveryTimeoutMs = 100,
        )

        // Bounded wait: no ack within the timeout => reported lost delivery.
        assertFalse(bridge.onProgress(progressEvent()))
        assertEquals(1, messenger.sentChannels.size)

        // The delivery slot was released: a later acked delivery succeeds
        // (consecutive events/scans are never wedged by a missing ack).
        messenger.neverReply = false
        assertTrue(bridge.onProgress(progressEvent()))
        assertEquals(2, messenger.sentChannels.size)
    }

    @Test
    fun errorAcknowledgementReturnsFalse() = runTest {
        val messenger = RecordingMessenger().apply { replyWithError = true }
        val bridge = bridge(messenger)

        // The generated send resumes with FlutterError; the bridge reports
        // the failed delivery instead of claiming success.
        assertFalse(bridge.onTerminated(terminatedEvent()))
        assertEquals(1, messenger.sentChannels.size)
    }

    @Test
    fun throwingSendReturnsFalseDoesNotThrowIntoEngine() = runTest {
        val messenger = object : RecordingMessenger() {
            override fun send(channel: String, message: ByteBuffer?) {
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
        val bridge = bridge(messenger)

        // A broken bridge must never crash the scan: delivery loss is
        // reported (false) and reconciled Dart-side via diagnostics.
        assertFalse(bridge.onTerminated(terminatedEvent()))
    }

    @Test
    fun cancellationPropagatesAndReleasesDeliverySlot() = runTest {
        val messenger = RecordingMessenger().apply { neverReply = true }
        val bridge = bridge(
            messenger,
            mainDispatcher = UnconfinedTestDispatcher(testScheduler),
        )

        val deferred = async(UnconfinedTestDispatcher(testScheduler)) {
            bridge.onTerminated(terminatedEvent())
        }
        // Eagerly started: the send was attempted and suspends awaiting ack.
        assertEquals(1, messenger.sentChannels.size)

        deferred.cancel()
        testScheduler.advanceUntilIdle()
        var cancelled = false
        try {
            deferred.await()
        } catch (e: CancellationException) {
            cancelled = true
        }
        // Caller cancellation propagates (not converted to a timeout/false).
        assertTrue(cancelled)

        // Mutex released despite cancellation: later delivery works.
        messenger.neverReply = false
        assertTrue(bridge.onProgress(progressEvent()))
    }
}
