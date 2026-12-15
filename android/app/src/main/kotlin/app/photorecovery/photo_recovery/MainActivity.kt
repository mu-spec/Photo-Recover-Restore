package app.photorecovery.photo_recovery

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import app.photorecovery.photo_recovery.engine.RecoveryEngine
import app.photorecovery.photo_recovery.engine.bridge.RecoveryEventBridge
import app.photorecovery.photo_recovery.engine.bridge.RecoveryHostApi
import app.photorecovery.photo_recovery.engine.bridge.RecoveryHostApiImpl
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine

/**
 * Single-activity host. Owns the [RecoveryEngine] lifecycle and the
 * Pigeon bridge registration:
 *  - SAF launcher registered in onCreate (before STARTED, as required);
 *    FlutterFragmentActivity (FragmentActivity -> ComponentActivity) provides
 *    the Activity Result API; plain FlutterActivity does not.
 *  - permission results forwarded to the PermissionManager;
 *  - bridge detached and engine shut down in cleanUpFlutterEngine so no
 *    listener or coroutine outlives the Flutter engine.
 */
class MainActivity : FlutterFragmentActivity() {

    private var engine: RecoveryEngine? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val createdEngine = RecoveryEngine.create(applicationContext) { this }
        engine = createdEngine
        val safLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            createdEngine.safGrantManager.onTreePicked(result.data?.data)
        }
        createdEngine.safGrantManager.attachLauncher(safLauncher)
        super.onCreate(savedInstanceState)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val activeEngine = engine ?: RecoveryEngine.create(applicationContext) { this }
            .also { engine = it }
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        RecoveryHostApi.setUp(messenger, RecoveryHostApiImpl(activeEngine))
        val eventBridge = RecoveryEventBridge(messenger)
        activeEngine.coordinator.eventListener = eventBridge
        // Audio playback lifecycle (Phase 4A) reaches Dart through the
        // same serialised event bridge.
        activeEngine.audioPlayer.onFinished = { reasonCode ->
            eventBridge.dispatchAudioPlaybackFinished(reasonCode)
        }
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        RecoveryHostApi.setUp(messenger, null)
        engine?.shutdown()
        engine = null
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val handled = engine?.onConsentResult(requestCode, resultCode) ?: false
        if (!handled) {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        val handled = engine?.permissionManager?.onRequestPermissionsResult(requestCode) ?: false
        if (!handled) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        }
    }
}
