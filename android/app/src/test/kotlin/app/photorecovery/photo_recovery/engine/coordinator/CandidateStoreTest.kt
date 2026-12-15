package app.photorecovery.photo_recovery.engine.coordinator

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CandidateStore]: deterministic paging (discoveredAt, candidateId),
 * domain filtering, clamping, session retention.
 */
class CandidateStoreTest {

    private fun candidate(
        id: String,
        discoveredAtMs: Long,
        sessionId: String = "s1",
        domain: SourceDomain = SourceDomain.GALLERY_CAMERA,
    ): RecoveryCandidate = TestFixtures.candidate(
        candidateId = id,
        sessionId = sessionId,
        discoveredAtEpochMs = discoveredAtMs,
        domain = domain,
    )

    @Test
    fun exactReplayByIdentityIsSuppressed() {
        val store = CandidateStore()
        val candidate = candidate("c1", 100L)
        assertTrue(store.add(candidate))
        assertFalse(store.add(candidate))
        assertEquals(1, store.count("s1"))
    }

    @Test
    fun identicalContentDistinctItemsAreBothRetained() {
        // FR-21: two distinct trashed items with identical bytes have
        // different identities and must both remain stored/restorable.
        val store = CandidateStore()
        val sha = "a".repeat(64)
        assertTrue(
            store.add(
                TestFixtures.candidate(
                    candidateId = "trash-1",
                    sha256 = sha,
                ),
            ),
        )
        assertTrue(
            store.add(
                TestFixtures.candidate(
                    candidateId = "trash-2",
                    sha256 = sha,
                ),
            ),
        )
        assertEquals(2, store.count("session-1"))
        assertEquals(
            listOf("trash-1", "trash-2"),
            store.candidates("session-1").map { it.candidateId },
        )
    }

    @Test
    fun pageOrdersByDiscoveryThenId() {
        val store = CandidateStore()
        store.add(candidate("c3", 300L))
        store.add(candidate("c1", 100L))
        store.add(candidate("c2", 100L))
        val page = store.page("s1", null, offset = 0, limit = 10)
        assertEquals(listOf("c1", "c2", "c3"), page.candidates.map { it.candidateId })
        assertEquals(3, page.totalMatching)
        assertEquals(false, page.hasMore)
    }

    @Test
    fun pagingIsDeterministicAndReportsHasMore() {
        val store = CandidateStore()
        for (i in 1..5) store.add(candidate("c$i", i * 100L))
        val first = store.page("s1", null, offset = 0, limit = 2)
        val second = store.page("s1", null, offset = 2, limit = 2)
        val third = store.page("s1", null, offset = 4, limit = 2)
        assertEquals(listOf("c1", "c2"), first.candidates.map { it.candidateId })
        assertTrue(first.hasMore)
        assertEquals(listOf("c3", "c4"), second.candidates.map { it.candidateId })
        assertTrue(second.hasMore)
        assertEquals(listOf("c5"), third.candidates.map { it.candidateId })
        assertEquals(false, third.hasMore)
    }

    @Test
    fun offsetBeyondEndReturnsEmptyPage() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L))
        val page = store.page("s1", null, offset = 99, limit = 10)
        assertEquals(0, page.candidates.size)
        assertEquals(1, page.totalMatching)
        assertEquals(false, page.hasMore)
    }

    @Test
    fun domainFilterNarrowsResults() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L, domain = SourceDomain.SCREENSHOTS))
        store.add(candidate("c2", 200L, domain = SourceDomain.GALLERY_CAMERA))
        store.add(candidate("c3", 300L, domain = SourceDomain.SCREENSHOTS))
        val page = store.page("s1", SourceDomain.SCREENSHOTS, offset = 0, limit = 10)
        assertEquals(listOf("c1", "c3"), page.candidates.map { it.candidateId })
        assertEquals(2, page.totalMatching)
    }

    @Test
    fun unknownSessionPagesEmptyAndCountsZero() {
        val store = CandidateStore()
        assertEquals(0, store.count("nope"))
        assertNull(store.find("nope", "c1"))
        assertEquals(0, store.page("nope", null, 0, 10).totalMatching)
    }

    @Test
    fun negativeOffsetAndOversizedLimitAreClamped() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L))
        val page = store.page("s1", null, offset = -5, limit = 10_000)
        assertEquals(0, page.offset)
        assertEquals(1, page.candidates.size)
    }

    @Test
    fun findLocatesBySessionAndId() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L))
        assertEquals("c1", store.find("s1", "c1")?.candidateId)
        assertNull(store.find("s1", "missing"))
        assertNull(store.find("other-session", "c1"))
    }

    @Test
    fun retainOnlyDropsOtherSessions() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L, sessionId = "s1"))
        store.add(candidate("c2", 100L, sessionId = "s2"))
        store.retainOnly("s2")
        assertEquals(0, store.count("s1"))
        assertEquals(1, store.count("s2"))
    }

    @Test
    fun clearRemovesOneSession() {
        val store = CandidateStore()
        store.add(candidate("c1", 100L, sessionId = "s1"))
        store.add(candidate("c2", 100L, sessionId = "s2"))
        store.clear("s1")
        assertEquals(0, store.count("s1"))
        assertEquals(1, store.count("s2"))
    }

    // -- Phase 9 (§18) indexed store ----------------------------------------

    @Test
    fun versionAdvancesOnlyOnMutationAndPagesStayConsistent() {
        val store = CandidateStore()
        val v0 = store.version()
        store.add(candidate("c1", 300L))
        store.add(candidate("c2", 100L))
        store.add(candidate("c3", 200L))
        val v1 = store.version()
        assertTrue(v1 > v0)

        // Repeated paging returns the same deterministic order.
        val first = store.page("s1", null, 0, 2)
        val again = store.page("s1", null, 0, 2)
        assertEquals(listOf("c2", "c3"), first.candidates.map { it.candidateId })
        assertEquals(first.candidates.map { it.candidateId }, again.candidates.map { it.candidateId })
        assertEquals(3, first.totalMatching)
        assertTrue(first.hasMore)

        // A suppressed replay does not advance the version.
        assertFalse(store.add(candidate("c1", 300L)))
        assertEquals(v1, store.version())

        // Replace updates the indexed row in place; paging follows.
        val replacement = candidate("c2", 100L).copy(displayName = "new.jpg")
        assertTrue(store.replace(replacement))
        assertEquals("new.jpg", store.find("s1", "c2")?.displayName)
        assertEquals(
            "new.jpg",
            store.page("s1", null, 0, 1).candidates.single().displayName,
        )
        assertTrue(store.version() > v1)
        assertFalse(store.replace(candidate("missing", 1L)))
    }
}
