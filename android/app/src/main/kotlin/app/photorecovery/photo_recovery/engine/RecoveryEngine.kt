package app.photorecovery.photo_recovery.engine

import android.app.Activity
import android.content.Context
import app.photorecovery.photo_recovery.engine.capability.AndroidPermissionManager
import app.photorecovery.photo_recovery.engine.capability.AndroidSafGrantManager
import app.photorecovery.photo_recovery.engine.capability.AndroidStorageCapabilityResolver
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.coordinator.RecoveryCoordinator
import app.photorecovery.photo_recovery.engine.coordinator.ScanSessionManager
import app.photorecovery.photo_recovery.engine.preview.AndroidCandidatePreviewGenerator
import app.photorecovery.photo_recovery.engine.restore.ActivityTrashConsentLauncher
import app.photorecovery.photo_recovery.engine.restore.AndroidTrashedStateReader
import app.photorecovery.photo_recovery.engine.restore.MediaStoreTrashRestorationService
import app.photorecovery.photo_recovery.engine.restore.RestoreOutcomeCounters
import app.photorecovery.photo_recovery.engine.sources.MediaStoreTrashSource
import app.photorecovery.photo_recovery.engine.sources.RecoverySourceRegistry
import app.photorecovery.photo_recovery.engine.sources.MediaStoreTrashConfigs
import app.photorecovery.photo_recovery.engine.validation.AndroidCandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ImageContentValidatorAdapter
import app.photorecovery.photo_recovery.engine.validation.ValidatorRegistry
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
 * Phase 2 registers the genuine E1 MediaStore trash source
 * ([MediaStoreTrashSource], API 30+). On API 24–29 the capability evaluator
 * marks it UNSUPPORTED (sdk_below_min), so older devices report no
 * authorised source for system-trash recovery — honestly, without ever
 * invoking unavailable trash APIs.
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

    /** Genuine content validation shared by the E1 source and restoration. */
    val contentValidator = AndroidCandidateContentValidator(appContext)

    /**
     * Category content-validator registry (Phase 3A). The shipped photo
     * validator is registered as the first fully implemented validator;
     * video/audio/document/archive validators join in Phases 4A/5A.
     * Unregistered categories honestly report no validator.
     */
    val validatorRegistry = ValidatorRegistry().apply {
        register(ImageContentValidatorAdapter(contentValidator))
    }

    val registry = RecoverySourceRegistry().apply {
        // Phase 3A: only the implemented Images trash config is registered.
        // VIDEO/AUDIO configs are prepared (MediaStoreTrashConfigs) but not
        // registered until their engines land in Phase 4A — registering
        // them now would execute fake recovery.
        register(
            MediaStoreTrashSource(
                contentResolver = appContext.contentResolver,
                contentValidator = contentValidator,
                config = MediaStoreTrashConfigs.IMAGES,
            ),
        )
    }

    val capabilityResolver = AndroidStorageCapabilityResolver(
        permissionManager = permissionManager,
        volumeProvider = volumeProvider,
        safGrantManager = safGrantManager,
        sourceDescriptorsProvider = { registry.descriptors() },
    )

    val candidateStore = CandidateStore()

    /** Cumulative verified/failed restoration outcomes for diagnostics. */
    val restoreCounters = RestoreOutcomeCounters()

    val coordinator = RecoveryCoordinator(
        registry = registry,
        sessionManager = ScanSessionManager(),
        candidateStore = candidateStore,
        capabilityResolver = capabilityResolver,
        validator = InvariantCandidateValidator(),
        restoreCounters = restoreCounters,
        classifier = ConservativeCandidateClassifier(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    /** System-consent launcher for un-trash requests (Activity-bound). */
    val trashConsentLauncher = ActivityTrashConsentLauncher(activityProvider)

    val restorationService = MediaStoreTrashRestorationService(
        candidateStore = candidateStore,
        contentValidator = contentValidator,
        trashedStateReader = AndroidTrashedStateReader(appContext.contentResolver),
        consentLauncher = trashConsentLauncher,
        counters = restoreCounters,
    )

    /** Genuine candidate previews (app-private cache JPEGs). */
    val previewGenerator = AndroidCandidatePreviewGenerator(appContext)

    /** Forwards Activity results to the trash-consent launcher. */
    fun onConsentResult(requestCode: Int, resultCode: Int): Boolean =
        trashConsentLauncher.onConsentResult(requestCode, resultCode)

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
