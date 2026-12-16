package app.photorecovery.photo_recovery

import android.content.Intent
import android.os.Bundle
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import app.photorecovery.photo_recovery.engine.RecoveryEngine
import app.photorecovery.photo_recovery.engine.bridge.RecoveryEventBridge
import app.photorecovery.photo_recovery.engine.bridge.RecoveryHostApi
import app.photorecovery.photo_recovery.engine.bridge.RecoveryHostApiImpl
import app.photorecovery.photo_recovery.engine.bridge.BridgeOperationDiagnostics
import io.flutter.embedding.android.FlutterFragmentActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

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
        val restoreDestinationLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val data = result.data
            createdEngine.restoreSafDestinationPicker.onTreePicked(
                resultUri = if (result.resultCode == RESULT_OK) data?.data else null,
                resultFlags = data?.flags ?: 0,
            )
        }
        createdEngine.restoreSafDestinationPicker.attachLauncher(restoreDestinationLauncher)
        super.onCreate(savedInstanceState)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val activeEngine = engine ?: RecoveryEngine.create(applicationContext) { this }
            .also { engine = it }
        val messenger = flutterEngine.dartExecutor.binaryMessenger
        BridgeOperationDiagnostics.measure("registerPigeonHostApi") {
            RecoveryHostApi.setUp(messenger, RecoveryHostApiImpl(activeEngine))
        }
        MethodChannel(messenger, APP_INFO_CHANNEL).setMethodCallHandler { call, result ->
            if (call.method != "getAppVersion") {
                result.notImplemented()
            } else {
                try {
                    @Suppress("DEPRECATION")
                    val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        packageManager.getPackageInfo(
                            packageName,
                            android.content.pm.PackageManager.PackageInfoFlags.of(0),
                        )
                    } else {
                        packageManager.getPackageInfo(packageName, 0)
                    }
                    @Suppress("DEPRECATION")
                    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        packageInfo.longVersionCode
                    } else {
                        packageInfo.versionCode.toLong()
                    }
                    result.success(
                        mapOf(
                            "versionName" to packageInfo.versionName,
                            "versionCode" to versionCode,
                        ),
                    )
                } catch (error: Exception) {
                    result.error("APP_INFO_UNAVAILABLE", "Package version unavailable", null)
                }
            }
        }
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
        MethodChannel(messenger, APP_INFO_CHANNEL).setMethodCallHandler(null)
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

    companion object {
        private const val APP_INFO_CHANNEL = "app.photorecovery/app_info"
    }
}
