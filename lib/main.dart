// All File Recovery — application entry point.
//
// Owns the single ScanController for the app's lifetime (the primary
// Recovery screen, Settings, and the Engineering Diagnostics destination
// share it), applies edge-to-edge system bars, and installs the
// charcoal/emerald theme.
// Phase 12 production surfaces consume the Phase 11 token/component system.
// The Android splash and in-app mark share the authored local recovery icon.
import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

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
  const PhotoRecoveryApp({super.key});

  @override
  State<PhotoRecoveryApp> createState() => _PhotoRecoveryAppState();
}

class _PhotoRecoveryAppState extends State<PhotoRecoveryApp>
    with WidgetsBindingObserver {
  late final ScanController _controller;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _controller = ScanController();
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

  void _openDiagnostics() {
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => DiagnosticsScreen(controller: _controller),
      ),
    );
  }

  void _openSettings() {
    Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => SettingsScreen(
          controller: _controller,
          onOpenDiagnostics: _openDiagnostics,
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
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
