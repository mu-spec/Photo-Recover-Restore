package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.SourceOutcome
import app.photorecovery.photo_recovery.engine.model.CapabilitySnapshot
import app.photorecovery.photo_recovery.engine.model.FileCategory

/**
 * Phase 9 (§6) source scheduling tiers, cheapest/most-certain planes
 * first. The coordinator launches authorised sources in tier order
 * (registration order within a tier) under the bounded-concurrency
 * semaphore; FIFO permit admission means no tier can starve another —
 * every authorised source runs to completion unless cancelled.
 * Tier assignment by each source's distinguishing coverage:
 *  - MEDIASTORE_TRASH: MediaStore IS_TRASHED rows (single query plane).
 *  - KNOWN_ARTIFACT_LOCATIONS: discovered thumbnail stores (known,
 *    bounded locations under DCIM/Pictures/Android/media).
 *  - CACHE_AND_THUMBNAILS: cache-survivor artifacts inside user-granted
 *    SAF trees.
 *  - MESSAGING_AND_BACKUP: curated seed roots incl. verified messaging
 *    media roots and conventional backup roots (hidden survivors).
 *  - BROADER_WALKS: default for any other bounded walk source.
 *  - BINARY_CARVING: signature carving inside containers (most
 *    expensive; always last among authorised sources).
 */
enum class SourceSchedulingPriority {
    MEDIASTORE_TRASH,
    KNOWN_ARTIFACT_LOCATIONS,
    CACHE_AND_THUMBNAILS,
    MESSAGING_AND_BACKUP,
    BROADER_WALKS,
    BINARY_CARVING,
}

/** What photo-access a source needs beyond its plane being available. */
enum class AccessRequirement {
    /** No photo permission needed (e.g. a SAF-only source). */
    NONE,

    /** Any of full / legacy-full / selected access suffices. */
    ANY_PHOTO_ACCESS,

    /** Unrestricted library access required; selected access yields LIMITED. */
    FULL_PHOTO_ACCESS,

    /** Legacy-full (API <= 32) or full access; selected access yields LIMITED. */
    LEGACY_OR_FULL_PHOTO_ACCESS,

    /** Unrestricted media-library access (video/audio collections, Phase 4A);
     * selected access yields LIMITED. Same strength as FULL_PHOTO_ACCESS. */
    FULL_MEDIA_ACCESS,
}

/**
 * Static description of a recovery source. Capability evaluation
 * ([app.photorecovery.photo_recovery.engine.capability.SourceCapabilityEvaluator])
 * turns descriptors + live planes into a CapabilityStatus.
 */
data class SourceDescriptor(
    val sourceId: String,
    val plane: AccessPlane,
    val minSdk: Int = 24,
    val accessRequirement: AccessRequirement = AccessRequirement.ANY_PHOTO_ACCESS,
    /** Primary category this source publishes candidates for (Phase 3A).
     * Category-isolated sources emit only their own category. */
    val category: FileCategory = FileCategory.PHOTO,
    /** Every category this source may publish (Phase 5A: the generalised
     * walk substrate serves photo/video/audio/document/archive through
     * one descriptor; scan-scope filtering matches ANY of these). */
    val categories: Set<FileCategory> = setOf(category),
    /** False for prepared-but-unimplemented sources. The capability
     * evaluator reports these UNSUPPORTED and the coordinator must never
     * execute them as if they could recover anything. */
    val implemented: Boolean = true,
    /** Phase 9 (§6) scheduling tier: coordinator launch/admission order. */
    val priority: SourceSchedulingPriority = SourceSchedulingPriority.BROADER_WALKS,
)

/**
 * Per-scan context handed to a source. Cancellation is exposed as plain
 * callbacks so sources never depend on coordinator internals.
 * [capabilities] is the snapshot revalidated immediately before this source
 * started; sources must still tolerate permission/volume loss mid-scan
 * (checked via [checkActive] and their own I/O guards).
 */
class SourceScanContext(
    val sessionId: String,
    val capabilities: CapabilitySnapshot,
    private val cancelledProvider: () -> Boolean,
    private val activeChecker: () -> Unit,
    private val progressEmitter: suspend (itemsScanned: Int, candidatesFound: Int, messageCode: String?) -> Unit,
    /** Phase 4: resume walk sources from saved traversal checkpoints. */
    val continueIncomplete: Boolean = false,
    /** Phase 9 (§17): the scan's requested category scope. Sources key
     * continuation checkpoints by scope so resuming under a different
     * scope never skips files that scope would have newly examined. */
    val scanScope: app.photorecovery.photo_recovery.engine.model.ScanScope =
        app.photorecovery.photo_recovery.engine.model.ScanScope.ALL,
) {
    val isCancelled: Boolean
        get() = cancelledProvider()

    /** Throws CancellationException when the scan was cancelled. Call between units of work. */
    fun checkActive() = activeChecker()

    suspend fun emitProgress(
        itemsScanned: Int = -1,
        candidatesFound: Int = 0,
        messageCode: String? = null,
    ) = progressEmitter(itemsScanned, candidatesFound, messageCode)
}

/**
 * A pluggable recovery source. Implementations stream validated-shape
 * candidates via [emit]; the coordinator owns validation/classification,
 * storage, dedup inputs and event publication. Sources must:
 *  - run all storage I/O off the main thread (the coordinator calls scan()
 *    on an IO dispatcher);
 *  - respect [SourceScanContext.checkActive] between units of work;
 *  - never invent deletion evidence (see EvidenceTier rules);
 *  - throw only for source-level failure — the coordinator isolates it.
 */
interface RecoverySource {
    val descriptor: SourceDescriptor

    suspend fun scan(
        context: SourceScanContext,
        emit: suspend (RecoveryCandidate) -> Unit,
    ): SourceOutcome
}
