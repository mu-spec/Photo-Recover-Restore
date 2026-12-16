# Phase 15B runtime-correction report

## Status and verification boundary

This report records source corrections only, not a device-verified runtime fix. The latest owner-PC report (after commit `cde4987b1918920afe04cba34e3f95fa2b4f6901`) states: Pigeon regeneration passed with documentation-comment-only generated diffs, Flutter analyze had zero issues, 72 focused UI tests passed and 2 failed, and production Kotlin compilation succeeded. One native test compile blocker and one Kotlin nullability warning remain. No analysis, tests, Kotlin compilation, Gradle/APK build, benchmark, or emulator run was performed in Arena, as instructed. Physical-device verification remains required.

## Source findings and root-cause assessment

### Settings/diagnostics navigation

The pre-correction `_PhotoRecoveryAppState` called `Navigator.of(context)` from the State's `context` to push Settings and Diagnostics. That context belongs to the widget above `MaterialApp`; it is not a descendant of the `MaterialApp`-owned Navigator. This is a source-confirmed invalid Navigator lookup and is the strongest direct explanation for the reported navigation exception. Navigation now uses an app-owned `GlobalKey<NavigatorState>` and reports `root_navigator_unavailable` instead of silently attempting a lookup. An app-root test exercises Settings, Diagnostics, back navigation, folder-grant entry, and category-scoped permission entry, but was not run; the source diagnosis has not been confirmed on the owner's device.

### Flutter-to-Kotlin status transport

Before this correction, Pigeon host methods for capabilities, storage-volume discovery, and SAF-grant enumeration were synchronous Kotlin handlers. The capability snapshot performs permission and storage-volume work; those handlers could therefore execute work on the platform callback/UI thread. The Pigeon schema now marks those reads asynchronous, the Kotlin API uses suspend methods and asynchronous Pigeon handlers, and the bridge moves the actual reads to `Dispatchers.IO`. This removes the identified synchronous-main-thread path, but does not prove it caused any specific reported bridge exception or stall.

Some storage/capability layers previously converted exceptions to empty values without a durable explanation. Volume enumeration now records bounded operation/error-code/exception-type diagnostics at failure boundaries. A SAF persisted-grant security failure is no longer represented as a successful empty grant list; it propagates through the bridge so Flutter can keep the grant state unverified. Capability and grant freshness are separate from cached values; failed/expired reads are not presented as granted.

The exact runtime communication root cause remains unconfirmed because a complete runtime log was unavailable. The Pigeon Kotlin generated counterpart was synchronized manually with the async schema because `dart` is not installed in this Arena environment; run the pinned Pigeon generator and review the generated diff in the owner's development environment before release.

## Bounded terminal-state handling

- Native capability, SAF-grant, and volume reads run via the async bridge path; Dart service limits are 8 seconds, 6 seconds, and 8 seconds respectively. The controller has outer 10/8/10-second bounds as a second guard.
- Permission-result and SAF-picker waits have 120-second native bounds and 125-second Dart bounds. SAF cancellation removes its pending continuation. Permission timeout has the explicit native code `permission_result_timeout`; SAF timeout returns `picker_timeout`.
- The controller marks capability/grant snapshots fresh only after their corresponding reads complete. On failure/timeout, Recovery and Settings show an unverified state and provide a refresh path; unknown is not treated as granted. Volume refresh has a busy state and always clears it in `finally`.
- Dart and Kotlin bridge operation logs are content-free and rate-limited (up to four entries per operation per minute; operation-key maps capped at 48). Logged fields are operation, duration, outcome, stable failure code, exception type, and suppressed-log count; paths, URIs, permission values, and exception messages are excluded.

## Scan and candidate evidence

Added measured counters/durations at active MediaStore index build, file-walk content validation, active-media hash comparison, candidate classification, publication gate, reconciliation, candidate batches, and Flutter event delivery. These are diagnostics for a real-device run, not performance results. They do not establish the 10–15-second target or identify the reported approximately 1,999 candidates.

Source inspection confirms the existing MediaStore trash source rejects rows not independently marked trashed before content validation. The file-walk path checks active paths and bounded same-size hash matches; thumbnail-to-active ties use name plus dimensions. These safeguards were not relaxed. Preview requests are cached/coalesced in `ScanController`. No candidate attribution or scan-duration result can be claimed without the device's diagnostics and a representative dataset. Existing gallery/cache/thumbnail classification should be checked against the owner-reported dataset after device verification.

## Android/API and UI scope

No permission declarations or target/minimum SDK configuration were changed. The project remains configured for Android API 24 minimum and its existing API 36 target; API 24–28 volume behavior was source-reviewed but not run on an Android 9 device. No API 29–36 device verification was performed.

Recovery category cards fall back to one column at narrow widths or larger text scales. Their row height is content-driven, labels and access hints wrap without a line cap or ellipsis, and text is not shrunk to fit. Error banners use less padding and bound visible message lines. Access status no longer stays in “checking” after a failed request. This is a narrow correction, not a redesign. Accessibility and physical layout behavior remain unverified.

## Added regression coverage (not executed)

`test/ui/app_screens_test.dart` covers app-root navigation and back-navigation, SAF/media-access bridge-entry tracking, and a stalled capability-read case that expects an explicit unverified terminal state. Existing tests were not removed or weakened. Latest owner-PC focused run: 72 UI tests passed and 2 failed before this Round 2 correction; the two failures are the route/lazy-target and stalled-check cases described below. No Arena UI test run was performed, so the correction and the complete 231-test suite remain owner-PC verification items.

## Changed source files

- `lib/main.dart`
- `lib/bridge/recovery_service.dart`
- `lib/state/scan_controller.dart`
- `lib/features/recovery/recovery_screen.dart`
- `lib/features/settings/settings_screen.dart`
- `lib/features/diagnostics/diagnostics_screen.dart`
- `lib/components/app_components.dart`
- `test/ui/app_screens_test.dart`
- `pigeons/recovery_api.dart`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/MainActivity.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryApi.g.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryBridge.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/BridgeOperationDiagnostics.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/capability/SafManager.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/capability/StorageCapabilityResolver.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/coordinator/RecoveryCoordinator.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/sources/ActiveMediaIndex.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/sources/FileWalkEngine.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/volumes/StorageVolumeProvider.kt`
- `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/model/CapabilitySnapshot.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/bridge/DtoMapperTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryEventBridgeTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/restore/MediaStoreTrashRestorationTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/restore/RestoreTransactionJournalTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/sources/BinaryCarvingEngineTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/sources/BinaryCarvingProcessorTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/sources/MediaStoreTrashLogicTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/sources/WalkFileProcessorTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/validation/DocumentValidationTest.kt`
- `android/app/src/test/kotlin/app/photorecovery/photo_recovery/engine/validation/ImageHeaderParserTest.kt`

## Finalization audit update

### Native Fix Round 2 status

Round 2 source corrections have now been applied to the ten affected Kotlin test files, based on the attached Windows compiler output. Fixes cover Pigeon/native contract version and constructor fields, nullable encoded messenger replies, nested fixture scope and state, restore journal fixture signatures, required scanner callbacks, candidate-ID parameters, typed fixture collections, ZIP fixture locator/byte types, and mutable byte-list fixture construction. The native model contract constant was also brought from v13 to v14 to match the pinned Pigeon schema and generated bindings; this is required because capability/diagnostic DTOs default to that model constant and the Dart service checks v14. Assertions and restoration safeguards were retained; assertions were updated only where the tested API contract had changed (for example the collection-qualified candidate ID). These are source corrections only: the test compiler was not run in Arena, so successful compilation remains unconfirmed until owner-PC verification.

### Pigeon source/generated-code audit

The schema's three newly asynchronous host reads (`getCapabilities`, `getStorageVolumes`, `getSafGrants`) map to Kotlin `suspend` interface methods. Their handlers use the same `CoroutineScope(Dispatchers.Main).launch`/`try`/`reply` shape already used by neighboring asynchronous Pigeon handlers. The channel names and suffix handling are unchanged; the reply success envelope remains `listOf(value)`, and failures still use `RecoveryApiPigeonUtils.wrapError`. These DTOs and their codec/serialization cases were not changed. The Dart generated host methods were already `Future`-returning and retain their existing channel names, codecs, and error extraction. This is a source comparison only: regeneration could not be run because Dart is unavailable here, so the exact generator diff remains to be checked on the PC.

Windows regeneration command (run in PowerShell from the repository root; `pubspec.yaml` pins Pigeon 30.0.5 and `pubspec.lock` locks that exact version):

```powershell
Set-Location 'C:\path\to\Photo-Recover-Restore'
flutter pub get --enforce-lockfile
dart run pigeon --input .\pigeons\recovery_api.dart
```

Configured outputs are `lib/bridge/recovery_api.g.dart` and `android/app/src/main/kotlin/app/photorecovery/photo_recovery/engine/bridge/RecoveryApi.g.kt`. Review the generated diff and do not hand-edit those generated files afterward.

### Performance claim boundary and source review

The added scan-stage counters/timers are **diagnostic instrumentation only**. The `Dispatchers.IO` change moves capability/volume/SAF reads off the platform UI dispatcher and addresses main-thread blocking risk, but it is not a measured scan-speed improvement. No scan-validation algorithm was accelerated, no eligible files were skipped, and no scan duration or ~1,999-candidate outcome is claimed. Source-level review covered constructor/callback use, lifecycle refresh and disposal guards, model-copy constructor fields, Pigeon method shape, and performance instrumentation call sites. This does not replace Dart/Kotlin compiler checks. No permission declarations, restore authorization/integrity logic, candidate publication gates, duplicate handling, or source-isolation safeguards were loosened.

The final source-only audit also added finite controller-level bounds to permission request calls, latest-request guards to volume refresh, and preserves a failed post-action status read rather than overwriting that access-verification failure with an earlier request error. Diagnostic key-count limiting now enforces the 48-key bound exactly.

## Phase 15B regression correction (source-only; owner verification pending)

Starting from `7834048fc6db7d1026af53de6dd54b90eccaa1eb`, this correction makes the following focused edits without changing Pigeon-generated outputs, dependency versions, SDK settings, or recovery/restoration safeguards:

- `BridgeOperationDiagnostics.kt` now uses explicit `windows.containsKey(safeOperation)` for concurrent-map key membership. A source audit of the production `ConcurrentHashMap` uses found no other key-membership expressions requiring correction: other membership checks were on ordinary sets/maps, and concurrent maps use keyed access, `containsKey`, or key/value iteration.
- Recovery category rows are built as organized equal-height-per-row layouts with `IntrinsicHeight` and a minimum height rather than a fixed height. The labels/access hints are allowed to wrap naturally; no max-line/ellipsis clipping or text shrink was introduced. Layout and accessibility still need device verification.
- Root-navigation diagnosis for the remaining failure: after Diagnostics was popped, Settings retained a near-bottom position; the earlier correction's `ensureVisible` could not work because the folder-grant button belongs to a lazy `ListView` child not yet built. Recovery, Settings, and Diagnostics root scroll views now have stable route keys. The UI-test helper resolves only the active route's root vertical `Scrollable` and supports signed deltas, so it scrolls upward from the saved position to materialize “Grant folder access,” and downward for targets below. It then preserves the actual button tap, SAF bridge-call count, video-permission bridge call, and both back-navigation assertions.
- Stalled-check diagnosis: “Checking photo access…” is the correct Recovery access-row title while `capabilitiesLoading` is true, but that row lives in a later lazy sliver, so neither `find.text` nor `ensureVisible` could resolve it before scrolling built that sliver. The test now verifies the root's post-frame capability request reached the fake host, scrolls the active Recovery route until the checking row is materialized, waits beyond the controller's 10-second read bound, and scrolls to the replacement `Photo access status unverified` title. Existing assertions for disappearance of the checking title, the explicit “Couldn’t verify current access” UI, and no widget exception remain intact.
- `BinaryCarvingProcessorTest.Harness` is now an `inner` class because its default URI validator is an inner fake owned by the test class. The compiler error was an ownership mismatch, not a test expectation issue. Audit of nested test fixtures found `WalkPhase5Test.Harness` already correctly `inner`; `WalkFileProcessorTest.Harness` injects its validators and has no enclosing-instance dependency, and the restore `Fixture` classes use only fixture-local or top-level/object dependencies. No assertions or fixture behavior were removed.
- `FileWalkEngine` now gives `directoryPath` a non-null `String` type after the existing null branch continues. A genuinely unavailable platform/app-specific path is handled exactly as before; no recovery candidate or volume path is newly filtered, and classification is unchanged.

Arena execution remains prohibited: no Flutter analysis/tests, Kotlin compilation, Gradle/APK builds, benchmarks, or emulators were run. The source changes are unverified until the owner repeats focused UI tests and native test compilation; production Kotlin had passed owner-side compilation before this warning-only correction, but this latest source edit was not compiled in Arena.

## Regression correction Round 2 (source-only; owner verification pending)

Continued from owner-verified source commit `cde4987b1918920afe04cba34e3f95fa2b4f6901`. The owner reported Pigeon regeneration with documentation-only output differences, zero Flutter analyze issues, 72 focused UI passes / 2 failures, and successful production Kotlin compilation; the two UI failures, native-test compiler error, and Kotlin nullability warning were investigated here. No Arena execution was performed.

- `BinaryCarvingProcessorTest.Harness` now has the enclosing test instance because it constructs an inner `FakeUriValidator` in a default argument. The similar `WalkPhase5Test.Harness` already uses `inner`; other audited nested fixtures do not capture enclosing test members and remain unchanged.
- Recovery, Settings, and Diagnostics root scroll views now have stable keys. The test helper selects exactly the active route's root vertical `Scrollable` (not the last Scaffold in tree order) and accepts positive or negative scroll deltas. This materializes lazy children while navigating in either direction. The folder action test scrolls upward from the saved Settings offset; the access test scrolls the Recovery lazy sliver into view before checking the actual loading text and after timeout. A fake-host call counter guards the initialization path; the explicit terminal-state/error assertions remain.
- `AndroidVolumeRoots.resolve` now types the path as non-null only after its existing Elvis/`continue` guard. A missing path still follows the exact prior branch; volume matching, source classification, and candidate publication logic are unchanged.
- No generated Pigeon output, dependencies, Gradle configuration, SDK targets, recovery classification, or restoration integrity logic changed.

The new source was not compiled or tested in Arena. Owner-PC must rerun the two focused UI cases, all 231 Flutter tests, and native test compilation; successful results are not claimed in this report.

## Remaining work before calling Phase 15B complete

1. Regenerate and review both Pigeon outputs using the pinned generator in a Dart-enabled environment.
2. Run the added/app-root and complete Flutter tests, Kotlin compilation, and required API matrix checks outside Arena, respecting the owner's verification policy.
3. Install on the physical OPPO CPH2083 / Android 9 device; capture the new bounded diagnostics and establish any remaining transport/permission/volume failure cause.
4. Verify Settings/Diagnostics/folder grant/back navigation, lifecycle refresh, volume discovery and SAF behavior; repeat on representative API 24–28 and newer devices.
5. Measure representative full scans against 10–15 seconds, inspect actual source/outcome counts for the ~1,999 photo candidates, and verify ordinary gallery media vs verified-deleted, surviving-copy, cache, and thumbnail labeling.
6. Recheck narrow-width and large-text accessibility on devices. Do not claim runtime success before these checks.
