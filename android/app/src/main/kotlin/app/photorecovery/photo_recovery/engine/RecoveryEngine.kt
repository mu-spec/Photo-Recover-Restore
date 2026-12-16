package app.photorecovery.photo_recovery.engine

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.photorecovery.photo_recovery.engine.capability.AndroidPermissionManager
import app.photorecovery.photo_recovery.engine.capability.AndroidSafGrantManager
import app.photorecovery.photo_recovery.engine.capability.AndroidStorageCapabilityResolver
import app.photorecovery.photo_recovery.engine.coordinator.CandidateStore
import app.photorecovery.photo_recovery.engine.coordinator.RecoveryCoordinator
import app.photorecovery.photo_recovery.engine.coordinator.ScanSessionManager
import app.photorecovery.photo_recovery.engine.playback.CandidateAudioPlayer
import app.photorecovery.photo_recovery.engine.preview.AndroidCandidatePreviewGenerator
import app.photorecovery.photo_recovery.engine.restore.ActivityTrashConsentLauncher
import app.photorecovery.photo_recovery.engine.restore.AndroidTrashedStateReader
import app.photorecovery.photo_recovery.engine.restore.AndroidOwnedDestinationInspector
import app.photorecovery.photo_recovery.engine.restore.AndroidSourceFreshnessProbe
import app.photorecovery.photo_recovery.engine.restore.MediaStoreRestoreDestinationWriter
import app.photorecovery.photo_recovery.engine.restore.MediaStoreTrashRestorationService
import app.photorecovery.photo_recovery.engine.restore.RestoreTransactionJournal
import app.photorecovery.photo_recovery.engine.restore.RestoreSafDestinationPicker
import app.photorecovery.photo_recovery.engine.restore.ReconcileReport
import app.photorecovery.photo_recovery.engine.restore.TransactionReconciler
import app.photorecovery.photo_recovery.engine.restore.UniversalRestorationCoordinator
import app.photorecovery.photo_recovery.engine.restore.RestoreOutcomeCounters
import app.photorecovery.photo_recovery.engine.sources.MediaStoreTrashSource
import app.photorecovery.photo_recovery.engine.sources.RecoverySourceRegistry
import app.photorecovery.photo_recovery.engine.sources.MediaStoreTrashConfigs
import app.photorecovery.photo_recovery.engine.sources.ActiveMediaIndexer
import app.photorecovery.photo_recovery.engine.sources.AndroidVolumeRoots
import app.photorecovery.photo_recovery.engine.sources.BinaryArtifactCarvingSource
import app.photorecovery.photo_recovery.engine.sources.CacheSurvivorWalkSource
import app.photorecovery.photo_recovery.engine.sources.MediaStoreFilesTrashSource
import app.photorecovery.photo_recovery.engine.sources.HiddenSurvivorWalkSource
import app.photorecovery.photo_recovery.engine.sources.SharedActiveMediaIndex
import app.photorecovery.photo_recovery.engine.sources.ThumbnailStoreWalkSource
import app.photorecovery.photo_recovery.engine.sources.WalkCheckpointStore
import app.photorecovery.photo_recovery.engine.sources.WalkIdentityRegistry
import app.photorecovery.photo_recovery.engine.sources.filePathContentValidator
import app.photorecovery.photo_recovery.engine.validation.AndroidCandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ImageContentValidatorAdapter
import app.photorecovery.photo_recovery.engine.validation.ValidatorRegistry
import app.photorecovery.photo_recovery.engine.validation.ConservativeCandidateClassifier
import app.photorecovery.photo_recovery.engine.validation.InvariantCandidateValidator
import app.photorecovery.photo_recovery.engine.validation.androidAudioContentValidator
import app.photorecovery.photo_recovery.engine.validation.androidVideoContentValidator
import app.photorecovery.photo_recovery.engine.validation.androidDocumentContentValidator
import app.photorecovery.photo_recovery.engine.validation.androidArchiveContentValidator
import app.photorecovery.photo_recovery.engine.validation.hashFully
import app.photorecovery.photo_recovery.engine.validation.mediaContentOpener
import app.photorecovery.photo_recovery.engine.volumes.AndroidStorageVolumeProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Composition root for the native recovery engine (manual dependency
 * injection — no framework, no global state). One engine instance is bound
 * to the FlutterActivity lifecycle by MainActivity.
 *
 * Phase 2 registers the genuine E1 MediaStore trash source
 * ([MediaStoreTrashSource], API 30+). On API 24–29 the capability evaluator
 * marks it UNSUPPORTED (sdk_below_min).
 *
 * Phase 3 adds the bounded file-walk sources (hidden survivors and
 * thumbnail stores on the legacy plane, cache survivors inside
 * user-granted SAF trees), all sharing one per-scan active-media index
 * and one cross-source identity registry so the same underlying item is
 * never presented twice and active gallery media is never mislabelled.
 *
 * Phase 4 adds the binary-artifact carving source: bounded streaming
 * signature carving inside legitimately accessible containers (legacy
 * seeds, user-granted SAF trees, MediaStore-indexed cache/thumbnail
 * media) with structural parsing, genuine decode validation, EXIF
 * thumbnail extraction, and checkpointed continuation of incomplete
 * walks. Carved candidates stay restore-ineligible until Phase 8.
 */
class RecoveryEngine(
    context: Context,
    val activityProvider: () -> Activity?,
) {

    private val appContext: Context = context.applicationContext

    /** Best-effort user-selected SAF folder label for a local review screen.
     * Never returns the URI/path and never infers which child output exists. */
    fun selectedRestoreFolderLabel(treeUriString: String?): String? {
        if (treeUriString.isNullOrBlank() || treeUriString.length > 4096) return null
        return try {
            val treeUri = Uri.parse(treeUriString)
            if (treeUri.scheme != "content" ||
                treeUri.authority != RestoreSafDestinationPicker.EXTERNAL_STORAGE_AUTHORITY ||
                treeUri.query != null || treeUri.fragment != null
            ) return null
            val documentUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )
            appContext.contentResolver.query(
                documentUri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column < 0) return@use null
                cursor.getString(column)
                    ?.filterNot { it.isISOControl() }
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?.take(128)
            }
        } catch (_: Exception) {
            null
        }
    }

    val permissionManager = AndroidPermissionManager(appContext, activityProvider)

    val safGrantManager = AndroidSafGrantManager(appContext, activityProvider)

    val volumeProvider = AndroidStorageVolumeProvider(
        context = appContext,
        photoAccessProvider = { permissionManager.currentPhotoAccess() },
        safGrantManager = safGrantManager,
    )

    /** Genuine content validation shared by the E1 source and restoration. */
    val contentValidator = AndroidCandidateContentValidator(appContext)

    /** Photo validator behind the generic contract (Phase 2 engine). */
    val photoContentValidator = ImageContentValidatorAdapter(contentValidator)

    /** Video validator: BMFF/EBML/AVI structure + sampled frame (Phase 4A). */
    val videoContentValidator = androidVideoContentValidator(appContext)

    /** Audio validator: header integrity + sampled decode (Phase 4A). */
    val audioContentValidator = androidAudioContentValidator(appContext)

    /** Document validator: PDF/OLE/OOXML/ODF/RTF/text structure (Phase 5A). */
    val documentContentValidator = androidDocumentContentValidator(appContext)

    /** Archive validator: bounded ZIP central-directory + CRC (Phase 5A). */
    val archiveContentValidator = androidArchiveContentValidator(appContext)

    /** Shared media stream opener (restore-time full hashing). */
    val mediaStreamOpener = mediaContentOpener(appContext)

    /**
     * Category content-validator registry (Phase 3A; video/audio join in
     * Phase 4A). Unregistered categories (documents/archives until Phase
     * 5A) honestly report no validator.
     */
    val validatorRegistry = ValidatorRegistry().apply {
        register(photoContentValidator)
        register(videoContentValidator)
        register(audioContentValidator)
        register(documentContentValidator)
        register(archiveContentValidator)
    }

    /** Genuine user-initiated audio playback (Phase 4A). */
    val audioPlayer = CandidateAudioPlayer(appContext)

    /** Genuine content validation over raw file bytes (Phase 3 walks). */
    val fileContentValidator = filePathContentValidator()

    /**
     * Per-scan active-media index shared by the walk sources and the
     * coordinator classifier (Phase 3). Invalidated at every scan start.
     */
    val sharedActiveMediaIndex = SharedActiveMediaIndex { category ->
        ActiveMediaIndexer.build(
            contentResolver = appContext.contentResolver,
            volumes = volumeProvider.listVolumes(),
            category = category,
        )
    }

    /** Cross-source identity claims for walk discoveries (per scan). */
    val walkIdentityRegistry = WalkIdentityRegistry()

    /**
     * Phase 4 continuation checkpoints: per-source traversal positions
     * held for the engine lifetime so a budget-truncated or cancelled
     * walk can resume ("continue incomplete scan") without silently
     * losing coverage.
     */
    val walkCheckpointStore = WalkCheckpointStore()

    val registry = RecoverySourceRegistry().apply {
        // Phase 4A: all three implemented trash configs are registered,
        // each paired with its own category validator (photo/video/audio
        // structural parse + sampled decode) and permission plane.
        register(
            MediaStoreTrashSource(
                contentResolver = appContext.contentResolver,
                contentValidator = photoContentValidator,
                config = MediaStoreTrashConfigs.IMAGES,
            ),
        )
        register(
            MediaStoreTrashSource(
                contentResolver = appContext.contentResolver,
                contentValidator = videoContentValidator,
                config = MediaStoreTrashConfigs.VIDEO,
            ),
        )
        register(
            MediaStoreTrashSource(
                contentResolver = appContext.contentResolver,
                contentValidator = audioContentValidator,
                config = MediaStoreTrashConfigs.AUDIO,
            ),
        )
        // Phase 5A E1 document/archive trash (MediaStore.Files,
        // probe-gated CONDITIONAL — see the source's class doc).
        register(
            MediaStoreFilesTrashSource(
                contentResolver = appContext.contentResolver,
                documentValidator = documentContentValidator,
                archiveValidator = archiveContentValidator,
                sharedActiveIndex = sharedActiveMediaIndex,
            ),
        )
        // Phase 3 bounded file walks (E3/E4). Each capability-gates on its
        // own plane: legacy walks need the legacy grant (API 24–32 window,
        // readability probed per seed), the SAF walk needs a user grant.
        val volumeRoots: (List<app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo>) ->
            List<app.photorecovery.photo_recovery.engine.sources.VolumeRoot> =
            { snapshotVolumes -> AndroidVolumeRoots.resolve(appContext, snapshotVolumes) }
        register(
            HiddenSurvivorWalkSource(
                sharedActiveIndex = sharedActiveMediaIndex,
                identityRegistry = walkIdentityRegistry,
                uriValidator = contentValidator,
                fileValidator = fileContentValidator,
                volumeRootsProvider = volumeRoots,
                checkpointStore = walkCheckpointStore,
                videoValidator = videoContentValidator,
                audioValidator = audioContentValidator,
                documentValidator = documentContentValidator,
                archiveValidator = archiveContentValidator,
            ),
        )
        register(
            ThumbnailStoreWalkSource(
                sharedActiveIndex = sharedActiveMediaIndex,
                identityRegistry = walkIdentityRegistry,
                uriValidator = contentValidator,
                fileValidator = fileContentValidator,
                volumeRootsProvider = volumeRoots,
                checkpointStore = walkCheckpointStore,
                videoValidator = videoContentValidator,
                audioValidator = audioContentValidator,
                documentValidator = documentContentValidator,
                archiveValidator = archiveContentValidator,
            ),
        )
        register(
            CacheSurvivorWalkSource(
                sharedActiveIndex = sharedActiveMediaIndex,
                identityRegistry = walkIdentityRegistry,
                uriValidator = contentValidator,
                fileValidator = fileContentValidator,
                volumeRootsProvider = volumeRoots,
                checkpointStore = walkCheckpointStore,
                contentResolver = appContext.contentResolver,
                safGrantManager = safGrantManager,
                videoValidator = videoContentValidator,
                audioValidator = audioContentValidator,
                documentValidator = documentContentValidator,
                archiveValidator = archiveContentValidator,
            ),
        )
        // Phase 4 bounded binary-artifact carving (E3/E4): streams
        // signatures inside legitimately accessible containers and
        // publishes only structurally valid, decode-validated embedded
        // segments (plus genuine EXIF thumbnails). Gated on the shared
        // media plane; every lane is probed at scan time.
        register(
            BinaryArtifactCarvingSource(
                sharedActiveIndex = sharedActiveMediaIndex,
                identityRegistry = walkIdentityRegistry,
                uriValidator = contentValidator,
                fileValidator = fileContentValidator,
                volumeRootsProvider = volumeRoots,
                checkpointStore = walkCheckpointStore,
                contentResolver = appContext.contentResolver,
                safGrantManager = safGrantManager,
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
        classificationContextProvider = { sharedActiveMediaIndex.classificationContext() },
        onScanStarting = { sharedActiveMediaIndex.invalidate() },
        // Phase 8: genuine copy/embedded restoration handlers are wired
        // below, so the gate may mark handler-backed candidates eligible
        // (without ever altering their evidence class or tier).
        copyRestorationAvailable = true,
    )

    /** System-consent launcher for un-trash requests (Activity-bound). */
    val trashConsentLauncher = ActivityTrashConsentLauncher(activityProvider)

    /** Genuine system-trash pipeline (delegated subset only). */
    val trashRestorationService = MediaStoreTrashRestorationService(
        candidateStore = candidateStore,
        contentValidators = { category ->
            validatorRegistry.validatorFor(category)
        },
        restoreHasher = { locator ->
            hashFully(mediaStreamOpener, locator)
        },
        trashedStateReader = AndroidTrashedStateReader(appContext.contentResolver),
        consentLauncher = trashConsentLauncher,
        counters = restoreCounters,
    )

    /**
     * The single authoritative restoration coordinator (Phase 8): every
     * restoration — un-trash included — flows through it; the trash
     * pipeline above serves only as its delegated MEDIASTORE_TRASH
     * handler, and verified copies/embedded extraction run through the
     * same safeguards and accounting.
     */
    /** Durable restoration transaction journal (Phase 8 corrections §1). */
    val restoreTransactionJournal = RestoreTransactionJournal.fileBacked(
        java.io.File(appContext.filesDir, "restore_journal.jsonl"),
    )
    val restoreSafDestinationPicker = RestoreSafDestinationPicker(
        context = appContext,
        journal = restoreTransactionJournal,
        activityProvider = activityProvider,
    )

    val restorationService = UniversalRestorationCoordinator(
        candidateStore = candidateStore,
        trashService = trashRestorationService,
        sourceOpener = mediaStreamOpener,
        destinationOpener = mediaStreamOpener,
        destinationWriter = MediaStoreRestoreDestinationWriter(
            context = appContext,
            safPicker = restoreSafDestinationPicker,
            journal = restoreTransactionJournal,
        ),
        contentValidators = { category ->
            validatorRegistry.validatorFor(category)
        },
        counters = restoreCounters,
        transactionJournal = restoreTransactionJournal,
        freshnessProbe = AndroidSourceFreshnessProbe(appContext),
        trashedStateReader = AndroidTrashedStateReader(appContext.contentResolver),
        restoreHasher = { locator -> hashFully(mediaStreamOpener, locator) },
    )

    /** Engine-owned scope for cancellable restoration work (§7). */
    private val restoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Restore/review calls wait until startup reconciliation has made durable decisions. */
    private val startupReconciliation = CompletableDeferred<ReconcileReport?>()

    suspend fun awaitStartupReconciliation(): ReconcileReport? =
        startupReconciliation.await()

    @Volatile
    private var restorationDeferred: Deferred<app.photorecovery.photo_recovery.engine.restore.RestoreReport>? =
        null

    /** Launches a restoration the bridge can cancel via [cancelRestoration]. */
    fun launchRestore(
        block: suspend () -> app.photorecovery.photo_recovery.engine.restore.RestoreReport,
    ): Deferred<app.photorecovery.photo_recovery.engine.restore.RestoreReport> {
        val deferred = restoreScope.async {
            val reconciled = startupReconciliation.await()
            check(reconciled != null && !reconciled.journalPersistenceFailed) {
                "restore_reconciliation_unavailable"
            }
            block()
        }
        restorationDeferred = deferred
        return deferred
    }

    /** Cancels the in-flight restoration, if any (§7). Committed system
     * operations are never rolled back; their actual state is reported. */
    fun cancelRestoration() {
        restorationDeferred?.cancel()
    }

    init {
        // Startup reconciliation (§1): bounded, fail-retaining, never
        // crashes engine creation; runs off the main thread.
        restoreScope.launch {
            val report = try {
                TransactionReconciler.reconcile(
                    restoreTransactionJournal,
                    AndroidOwnedDestinationInspector(appContext, mediaStreamOpener),
                )
            } catch (e: Exception) {
                // Records remain journaled non-terminal for the next pass;
                // restore/review remains unavailable rather than racing them.
                null
            }
            startupReconciliation.complete(report)
        }
    }

    /** Genuine candidate previews (app-private cache JPEGs). */
    val previewGenerator = AndroidCandidatePreviewGenerator(appContext)

    /** Forwards Activity results to the trash-consent launcher. */
    fun onConsentResult(requestCode: Int, resultCode: Int): Boolean =
        trashConsentLauncher.onConsentResult(requestCode, resultCode)

    /** Cancels any active scan and tears down engine-scoped coroutines. */
    fun shutdown() {
        coordinator.shutdown()
        cancelRestoration()
        restoreScope.cancel()
        coordinator.eventListener = null
    }

    companion object {
        fun create(context: Context, activityProvider: () -> Activity?): RecoveryEngine =
            RecoveryEngine(context, activityProvider)
    }
}
