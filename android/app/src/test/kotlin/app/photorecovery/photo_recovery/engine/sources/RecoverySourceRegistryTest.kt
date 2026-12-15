package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.ScanScope
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.SourceScanStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [RecoverySourceRegistry]: Phase 1 starts empty (honest unavailability),
 * duplicate ids are programming errors, authorisation is capability-driven
 * (AVAILABLE/LIMITED only) with optional requested-id restriction.
 */
class RecoverySourceRegistryTest {

    private class StubSource(
        override val descriptor: SourceDescriptor,
    ) : RecoverySource {
        override suspend fun scan(
            context: SourceScanContext,
            emit: suspend (RecoveryCandidate) -> Unit,
        ): SourceOutcome = SourceOutcome(
            sessionId = context.sessionId,
            sourceId = descriptor.sourceId,
            status = SourceScanStatus.COMPLETED,
        )
    }

    private fun source(
        id: String,
        plane: AccessPlane = AccessPlane.MEDIA_STORE,
    ): StubSource = StubSource(
        SourceDescriptor(sourceId = id, plane = plane),
    )

    @Test
    fun freshRegistryIsEmpty() {
        val registry = RecoverySourceRegistry()
        assertTrue(registry.isEmpty)
        assertEquals(0, registry.size)
        assertEquals(emptyList<SourceDescriptor>(), registry.descriptors())
        assertNull(registry.source("anything"))
    }

    @Test
    fun registerAndLookupRoundTripPreservesOrder() {
        val registry = RecoverySourceRegistry()
        registry.register(source("src-b"))
        registry.register(source("src-a"))
        assertEquals(2, registry.size)
        assertEquals(
            listOf("src-b", "src-a"),
            registry.descriptors().map { it.sourceId },
        )
        assertEquals("src-a", registry.source("src-a")?.descriptor?.sourceId)
    }

    @Test
    fun duplicateSourceIdRejected() {
        val registry = RecoverySourceRegistry()
        registry.register(source("src-a"))
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(source("src-a"))
        }
        assertEquals(1, registry.size)
    }

    @Test
    fun blankSourceIdRejected() {
        val registry = RecoverySourceRegistry()
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(source(" "))
        }
    }

    @Test
    fun authorisedFromKeepsAvailableAndLimitedOnly() {
        val registry = RecoverySourceRegistry()
        registry.register(source("src-available"))
        registry.register(source("src-limited"))
        registry.register(source("src-denied"))
        registry.register(source("src-unsupported"))
        val snapshot = TestFixtures.snapshot(
            sources = listOf(
                TestFixtures.sourceCapability("src-available", CapabilityStatus.AVAILABLE),
                TestFixtures.sourceCapability("src-limited", CapabilityStatus.LIMITED),
                TestFixtures.sourceCapability("src-denied", CapabilityStatus.DENIED),
                TestFixtures.sourceCapability("src-unsupported", CapabilityStatus.UNSUPPORTED),
                // Registered nowhere: must not conjure a source into existence.
                TestFixtures.sourceCapability("src-ghost", CapabilityStatus.AVAILABLE),
            ),
        )
        val authorised = registry.authorisedFrom(snapshot)
        assertEquals(
            listOf("src-available", "src-limited"),
            authorised.map { it.descriptor.sourceId },
        )
    }

    @Test
    fun authorisedFromRespectsRequestedIds() {
        val registry = RecoverySourceRegistry()
        registry.register(source("src-a"))
        registry.register(source("src-b"))
        val snapshot = TestFixtures.snapshot(
            sources = listOf(
                TestFixtures.sourceCapability("src-a", CapabilityStatus.AVAILABLE),
                TestFixtures.sourceCapability("src-b", CapabilityStatus.AVAILABLE),
            ),
        )
        val authorised = registry.authorisedFrom(snapshot, requestedIds = setOf("src-b"))
        assertEquals(listOf("src-b"), authorised.map { it.descriptor.sourceId })
    }

    @Test
    fun authorisedFromEmptySnapshotIsEmpty() {
        val registry = RecoverySourceRegistry()
        registry.register(source("src-a"))
        val snapshot = TestFixtures.snapshot(sources = emptyList())
        assertTrue(registry.authorisedFrom(snapshot).isEmpty())
    }
    // -- Phase 3A scan scopes ----------------------------------------------------

    private fun categorisedSource(id: String, category: FileCategory): StubSource =
        StubSource(
            SourceDescriptor(
                sourceId = id,
                plane = AccessPlane.MEDIA_STORE,
                category = category,
            ),
        )

    private fun availableSnapshotFor(vararg ids: String) = TestFixtures.snapshot(
        sources = ids.map { id ->
            app.photorecovery.photo_recovery.engine.model.SourceCapability(
                sourceId = id,
                status = CapabilityStatus.AVAILABLE,
                plane = AccessPlane.MEDIA_STORE,
            )
        },
    )

    @Test
    fun authorisedFromFiltersByScanScope() {
        val registry = RecoverySourceRegistry()
        registry.register(categorisedSource("photos", FileCategory.PHOTO))
        registry.register(categorisedSource("videos", FileCategory.VIDEO))
        registry.register(categorisedSource("archives", FileCategory.ARCHIVE))
        val snapshot = availableSnapshotFor("photos", "videos", "archives")

        fun ids(scope: ScanScope) = registry
            .authorisedFrom(snapshot, scope = scope)
            .map { it.descriptor.sourceId }

        assertEquals(listOf("photos", "videos", "archives"), ids(ScanScope.ALL))
        assertEquals(listOf("photos"), ids(ScanScope.PHOTO))
        assertEquals(listOf("videos"), ids(ScanScope.VIDEO))
        assertEquals(emptyList<String>(), ids(ScanScope.AUDIO))
        // OTHER scope is the other-files family: archives + other.
        assertEquals(listOf("archives"), ids(ScanScope.OTHER))
    }

    @Test
    fun descriptorsForScopeReportsRegisteredCategoriesHonestly() {
        val registry = RecoverySourceRegistry()
        registry.register(categorisedSource("photos", FileCategory.PHOTO))
        assertEquals(
            true,
            registry.descriptorsForScope(ScanScope.PHOTO).isNotEmpty(),
        )
        assertEquals(
            emptyList<SourceDescriptor>(),
            registry.descriptorsForScope(ScanScope.VIDEO),
        )
    }
}
