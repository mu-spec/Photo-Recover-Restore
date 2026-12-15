package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.ScanScope
import app.photorecovery.photo_recovery.engine.model.includes

/**
 * Registry of recovery sources. Phase 1 registers none: an empty registry is
 * an honest state (the coordinator reports recovery unavailable) rather than
 * a fabricated successful scan. Phase 2+ registers real sources here.
 *
 * Authorisation is capability-driven: a source runs only when the current
 * snapshot marks it AVAILABLE or LIMITED.
 */
class RecoverySourceRegistry {

    private val sourcesById = LinkedHashMap<String, RecoverySource>()

    val isEmpty: Boolean
        get() = synchronized(sourcesById) { sourcesById.isEmpty() }

    val size: Int
        get() = synchronized(sourcesById) { sourcesById.size }

    /** Registers [source]. Duplicate ids are a programming error. */
    fun register(source: RecoverySource) {
        val id = source.descriptor.sourceId
        require(id.isNotBlank()) { "sourceId must not be blank" }
        synchronized(sourcesById) {
            require(id !in sourcesById) { "duplicate recovery source id: $id" }
            sourcesById[id] = source
        }
    }

    fun descriptors(): List<SourceDescriptor> = synchronized(sourcesById) {
        sourcesById.values.map { it.descriptor }
    }

    fun source(sourceId: String): RecoverySource? = synchronized(sourcesById) {
        sourcesById[sourceId]
    }

    /** Descriptors whose category falls inside [scope] (registration order). */
    fun descriptorsForScope(scope: ScanScope): List<SourceDescriptor> =
        descriptors().filter { descriptor ->
            descriptor.categories.any { scope.includes(it) }
        }

    /**
     * Sources authorised by [snapshot] (AVAILABLE or LIMITED), in
     * registration order, optionally narrowed to a scan [scope]. When
     * [requestedIds] is non-null only those ids are considered; unknown
     * requested ids are the caller's diagnostics concern. Unimplemented
     * descriptors never appear here because the evaluator marks them
     * UNSUPPORTED.
     */
    fun authorisedFrom(
        snapshot: CapabilitySnapshot,
        requestedIds: Set<String>? = null,
        scope: ScanScope = ScanScope.ALL,
    ): List<RecoverySource> {
        val authorisedIds = snapshot.sources
            .filter {
                it.status == CapabilityStatus.AVAILABLE ||
                    it.status == CapabilityStatus.LIMITED
            }
            .map { it.sourceId }
            .toSet()
        return synchronized(sourcesById) {
            sourcesById.values.filter { source ->
                source.descriptor.sourceId in authorisedIds &&
                    source.descriptor.categories.any { scope.includes(it) } &&
                    (requestedIds == null || source.descriptor.sourceId in requestedIds)
            }
        }
    }
}
