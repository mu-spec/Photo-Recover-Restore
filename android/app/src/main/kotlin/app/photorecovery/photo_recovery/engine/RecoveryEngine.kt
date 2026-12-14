package app.photorecovery.photo_recovery.engine

import android.app.Activity
import android.content.Context
import app.photorecovery.photo_recovery.engine.capability.AndroidPermissionManager
import app.photorecovery.photo_recovery.engine.capability.AndroidSafGrantManager
import app.photorecovery.photo_recovery.engine.capability.AndroidStorageCapabilityResolver
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.coordinator.RecoveryCoordinator
import app.photorecovery.photo_recovery.engine.coordinator.ScanSessionManager
import app.photorecovery.photo_recovery.engine.restore.StoreBackedRestorationService
import app.photorecovery.photo_recovery.engine.sources.RecoverySourceRegistry
import app.photorecovery.photo_recovery.engine.validation.ConservativeCandidateClassifier
import app.photorecovery.photo_recovery.engine.validation.InvariantCandidateValidator
import app.photorecovery.photo_recovery.engine.volumes.AndroidStorageVolumeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Composition root for the native recovery engine (manual dependency
 * injection — no framework, no global state). One engine instance is bound
 * to the FlutterActivity lifecycle by MainActivity.
 *
 * Phase 1 registers **no** recovery sources: the registry is intentionally
 * empty, so scans report "recovery unavailable" (FAILED /
 * no_sources_registered) instead of fabricating results. Real sources are
 * registered here from Phase 2 onward.
 */
class RecoveryEngine(
    context: Context,
    activityProvider: () -> Activity?,
) {

    private val appContext: Context = context.applicationContext

    val permissionManager = AndroidPermissionManager(appContext, activityProvider)

    val safGrantManager = AndroidSafGrantManager(appContext, activityProvider)

    val volumeProvider = AndroidStorageVolumeProvider(
        context = appContext,
        photoAccessProvider = { permissionManager.currentPhotoAccess() },
        safGrantManager = safGrantManager,
    )

    val registry = RecoverySourceRegistry()

    val capabilityResolver = AndroidStorageCapabilityResolver(
        permissionManager = permissionManager,
        volumeProvider = volumeProvider,
        safGrantManager = safGrantManager,
        sourceDescriptorsProvider = { registry.descriptors() },
    )

    val candidateStore = CandidateStore()

    val coordinator = RecoveryCoordinator(
        registry = registry,
        sessionManager = ScanSessionManager(),
        candidateStore = candidateStore,
        capabilityResolver = capabilityResolver,
        validator = InvariantCandidateValidator(),
        classifier = ConservativeCandidateClassifier(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    val restorationService = StoreBackedRestorationService(candidateStore)

    /** Cancels any active scan and tears down engine-scoped coroutines. */
    fun shutdown() {
        coordinator.shutdown()
        coordinator.eventListener = null
    }

    companion object {
        fun create(context: Context, activityProvider: () -> Activity?): RecoveryEngine =
            RecoveryEngine(context, activityProvider)
    }
}
