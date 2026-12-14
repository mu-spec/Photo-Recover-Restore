// Photo Recovery — Phase 1 entry point.
//
// Minimal functional shell only: the real product UI arrives in the later
// premium design phases. Phase 1 ships this owner-verification screen so
// the native engine contract (capabilities, volumes, scan lifecycle,
// candidates, honest terminal reporting) can be exercised on a device.
import 'package:material_ui/material_ui.dart';

import 'features/verification/verification_screen.dart';

void main() {
  runApp(const PhotoRecoveryApp());
}

class PhotoRecoveryApp extends StatelessWidget {
  const PhotoRecoveryApp({super.key});

  @override
  Widget build(BuildContext context) {
    return const MaterialApp(
      debugShowCheckedModeBanner: false,
      title: 'Photo Recovery',
      home: VerificationScreen(),
    );
  }
}
