// All File Recovery — application entry point.
//
// Owns the single ScanController for the app's lifetime (the primary
// Recovery screen, Settings, and the Engineering Diagnostics destination
// share it), applies edge-to-edge system bars, and installs the
// charcoal/emerald theme.
// Phase 12 production surfaces consume the Phase 11 token/component system.
// The Android splash and in-app mark share the authored local recovery icon.
import 'dart:async';
import 'dart:developer' as developer;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'bridge/recovery_service.dart';
import 'features/diagnostics/diagnostics_screen.dart';
import 'features/recovery/recovery_screen.dart';
import 'features/settings/settings_screen.dart';
import 'state/scan_controller.dart';
import 'theme/app_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  unawaited(SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge));
  SystemChrome.setSystemUIOverlayStyle(AppSystemBars.overlay);
  runApp(const PhotoRecoveryApp());
}

class PhotoRecoveryApp extends StatefulWidget {
  const PhotoRecoveryApp({super.key, this.host});

  /// Optional bridge injection for app-root integration tests. Production
  /// defaults to the registered Kotlin Pigeon host.
  final RecoveryHost? host;

  @override
  State<PhotoRecoveryApp> createState() => _PhotoRecoveryAppState();
}

class _PhotoRecoveryAppState extends State<PhotoRecoveryApp>
    with WidgetsBindingObserver {
  late final ScanController _controller;
  final GlobalKey<NavigatorState> _navigatorKey = GlobalKey<NavigatorState>();

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _controller = ScanController(host: widget.host);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      unawaited(_controller.refreshCapabilities());
    });
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      // Permission revocation and SAF changes made in Android Settings are
      // re-read from the existing capability bridge on return to the app.
      unawaited(_controller.refreshCapabilities());
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _controller.dispose();
    super.dispose();
  }

  void _pushRootRoute(String operation, WidgetBuilder builder) {
    final navigator = _navigatorKey.currentState;
    if (navigator == null) {
      developer.log(
        'op=$operation outcome=failed code=root_navigator_unavailable',
        name: 'photo_recovery.navigation',
      );
      return;
    }
    unawaited(navigator.push<void>(MaterialPageRoute<void>(builder: builder)));
  }

  void _openDiagnostics() => _pushRootRoute(
        'open_diagnostics',
        (_) => DiagnosticsScreen(controller: _controller),
      );

  void _openSettings() => _pushRootRoute(
        'open_settings',
        (_) => SettingsScreen(
          controller: _controller,
          onOpenDiagnostics: _openDiagnostics,
        ),
      );

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      navigatorKey: _navigatorKey,
      debugShowCheckedModeBanner: false,
      title: 'All File Recovery',
      theme: buildAppTheme(),
      home: RecoveryScreen(
        controller: _controller,
        onOpenSettings: _openSettings,
        onOpenDiagnostics: _openDiagnostics,
      ),
    );
  }
}
