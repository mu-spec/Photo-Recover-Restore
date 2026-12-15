// Photo Recovery — application entry point.
//
// Owns the single ScanController for the app's lifetime (the primary
// Recovery screen and the Engineering Diagnostics destination share it),
// applies edge-to-edge system bars, and installs the midnight-navy theme.
// Final branding/artwork refinement arrives in Phases 11–12; the design
// system itself is established now (lib/theme, lib/components).
import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'features/diagnostics/diagnostics_screen.dart';
import 'features/recovery/recovery_screen.dart';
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

class _PhotoRecoveryAppState extends State<PhotoRecoveryApp> {
  late final ScanController _controller;

  @override
  void initState() {
    super.initState();
    _controller = ScanController();
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _controller.refreshCapabilities();
    });
  }

  @override
  void dispose() {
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

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      title: 'Photo Recovery',
      theme: buildAppTheme(),
      home: RecoveryScreen(
        controller: _controller,
        onOpenDiagnostics: _openDiagnostics,
      ),
    );
  }
}
