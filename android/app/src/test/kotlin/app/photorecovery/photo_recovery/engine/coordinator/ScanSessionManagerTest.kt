package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.model.ScanTerminalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ScanSessionManager]: single-flight creation, exactly-one terminal
 * transition, stale-session detection.
 */
class ScanSessionManagerTest {

    private fun manager(vararg ids: String): ScanSessionManager {
        val iterator = ids.iterator()
        return ScanSessionManager(
            idGenerator = { iterator.next() },
            clockMs = { 42L },
        )
    }

    @Test
    fun firstSessionCreatedWithInjectedIdAndClock() {
        val manager = manager("s1")
        val session = manager.tryCreateSession()
        assertEquals("s1", session?.sessionId)
        assertEquals(42L, session?.startedAtEpochMs)
        assertEquals("s1", manager.activeSessionId())
        assertTrue(manager.isActive("s1"))
        assertFalse(manager.isActive("other"))
        assertFalse(manager.isTerminal("s1"))
    }

    @Test
    fun secondConcurrentSessionRejected() {
        val manager = manager("s1", "s2")
        assertEquals("s1", manager.tryCreateSession()?.sessionId)
        assertNull(manager.tryCreateSession())
        assertEquals("s1", manager.activeSessionId())
    }

    @Test
    fun exactlyOneTerminalTransition() {
        val manager = manager("s1", "s2")
        manager.tryCreateSession()
        assertTrue(manager.markTerminal("s1", ScanTerminalState.COMPLETED))
        assertTrue(manager.isTerminal("s1"))
        assertEquals(ScanTerminalState.COMPLETED, manager.terminalState("s1"))
        assertNull(manager.activeSession())
        // Duplicate terminal attempts are no-ops and keep the first state.
        assertFalse(manager.markTerminal("s1", ScanTerminalState.FAILED))
        assertEquals(ScanTerminalState.COMPLETED, manager.terminalState("s1"))
    }

    @Test
    fun slotFreedAfterTerminal() {
        val manager = manager("s1", "s2")
        manager.tryCreateSession()
        manager.markTerminal("s1", ScanTerminalState.CANCELLED)
        assertEquals("s2", manager.tryCreateSession()?.sessionId)
        assertTrue(manager.isTerminal("s1"))
        assertFalse(manager.isTerminal("s2"))
    }

    @Test
    fun terminalForUnknownOrStaleSessionIsNoOp() {
        val manager = manager("s1")
        assertFalse(manager.markTerminal("ghost", ScanTerminalState.FAILED))
        manager.tryCreateSession()
        assertFalse(manager.markTerminal("ghost", ScanTerminalState.FAILED))
        assertTrue(manager.isActive("s1"))
        assertFalse(manager.isTerminal("ghost"))
    }

    @Test
    fun runningStateCannotBeTerminal() {
        val manager = manager("s1")
        manager.tryCreateSession()
        assertThrows(IllegalArgumentException::class.java) {
            manager.markTerminal("s1", ScanTerminalState.RUNNING)
        }
        // The rejected call must not corrupt the active session.
        assertTrue(manager.isActive("s1"))
    }

    @Test
    fun forgetClearsTerminalMemory() {
        val manager = manager("s1")
        manager.tryCreateSession()
        manager.markTerminal("s1", ScanTerminalState.PARTIAL)
        manager.forget("s1")
        assertFalse(manager.isTerminal("s1"))
        assertNull(manager.terminalState("s1"))
    }
}
