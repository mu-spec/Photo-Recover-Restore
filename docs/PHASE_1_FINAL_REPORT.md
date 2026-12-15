# Phase 1 Final Report — Core Android Recovery Architecture

**Status:** Implementation complete (source only). **Builds, analysis, and tests were NOT EXECUTED by the agent — reserved for the project owner** (standing constraint). No APK/AAB built, no emulator/device testing, no CI, no GitHub operations performed by the agent.

---

## 1. Documentation corrections applied (Phase 0 → Phase 1 baseline)

All nine Phase 0 documents in `docs/` were corrected before implementation:

- Roadmap corrected to **17 phases numbered 0–16**; raw USB SD-card recovery stays in **Phase 16**.
- Phase 16 described as **conditionally feasible through authorised USB Host communication with an external mass-storage device** (the app must implement USB mass-storage + filesystem logic itself) — explicitly distinguished from inaccessible internal block-device access, which is never claimed.
- Four access planes kept distinct everywhere: **MediaStore**, **legacy filesystem**, **SAF (user-granted folders)**, and future **All Files Access** (not in baseline manifest). A grant in one plane never implies coverage in another.
- Default copied-image restoration destination locked to **`Pictures/Photo Recovery/`**; system-trash restoration preserves the original item/location (un-trash in place).
- Genuine deletion evidence (E1/E2) is **preserved even when an identical active copy exists**; the active-copy relationship is modelled separately (`IDENTICAL_ACTIVE_COPY_EXISTS` + `ELIGIBLE_REDUNDANT`), never by erasing evidence.
- **Pigeon-generated typed bridge + typed scan-event stream** locked (Pigeon 30.0.4); unavoidable limitations documented in `pigeons/recovery_api.dart`.
- Untested recovery methods are never described as proven on physical devices.

## 2. Project and dependency configuration

| Item | Value |
|---|---|
| Flutter | 3.50.3 (scaffold generated with `flutter create --platforms=android`) |
| Dart | 3.14.3 (bundled with Flutter) |
| Gradle / AGP / Kotlin | 9.5.0 / 9.3.1 / 2.4.20 (template defaults; above Flutter 3.50 minimums) |
| JVM target | 17 |
| applicationId | `app.photorecovery.photo_recovery` |
| Pigeon | `^30.0.4` (dev dependency; generated Dart+Kotlin committed) |
| Coroutines | `kotlinx-coroutines-android:1.11.0` |
| UI library | `material_ui: ^1.1.0` (Flutter 3.50 template default; `package:flutter/material.dart` is deprecated in favour of it) |
| Test deps | JUnit 4.13.2, coroutines-test 1.11.0, flutter_test, flutter_lints 6 |

`cupertino_icons` from the template was removed (unused). No other speculative dependencies were added.

## 3. Android compatibility

- **minSdk 24** (Android 7.0), **compileSdk/targetSdk 36**.
- **ABIs restricted in actual packaging**: `abiFilters.addAll(listOf("arm64-v8a", "x86_64"))` in `android/app/build.gradle.kts` — `armeabi-v7a`/`x86` excluded. `useLegacyPackaging = false`.
- **16 KB page size**: the app's own code is pure Kotlin/Dart (no bundled native libraries), compliant by construction. Any `.so` from dependencies/Flutter engine must still be owner-verified at release (see §10).
- **Manifest**: `READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`, legacy `READ_EXTERNAL_STORAGE` (maxSdk 32) / `WRITE_EXTERNAL_STORAGE` (maxSdk 28). **No `INTERNET`, no `MANAGE_EXTERNAL_STORAGE`, no ads/analytics/accounts.** Label: *Photo Recovery*.
- Offline operation by construction (no network permission exists to use).

## 4. Native architecture (Kotlin, `engine/` package)

Manual dependency injection via composition root `RecoveryEngine` (no DI framework, no global state). All models immutable; pipeline stages produce copies.

- **`model/`** — 18 enums mirroring the wire schema (names/order), immutable `RecoveryCandidate` with construction-time invariants (blank ids, half-dimension pairs, missing locators, malformed SHA-256 all rejected), `CapabilitySnapshot`/`SourceCapability`/`StorageVolumeInfo`/`PlaneAvailability`/`ScanRequest`, sealed `RecoveryEvent` hierarchy + `SourceOutcome` + `RecoveryDiagnostics`. `RECOVERY_CONTRACT_VERSION = 1`.
- **`capability/`** — pure `PhotoAccessDecider` (whole permission matrix, JVM-testable), Android `PermissionManager`, `SafManager` (persistable read-only grants), pure `SourceCapabilityEvaluator` + Android `AndroidStorageCapabilityResolver`. USB-Host and All-Files planes evaluate to unavailable in the baseline by design.
- **`volumes/`** — real enumeration via `StorageManager.getStorageVolumes()` (primary/removable/emulated, mount states, MediaStore indexing, filesystem readability, SAF association) with `StableVolumeIds` precedence: MediaStore name (`external_primary`→`primary`) → volume UUID → primary → path-hash → labelled unknown. No invented paths.
- **`sources/`** — `RecoverySource` contract + `SourceDescriptor`/`AccessRequirement` + `SourceScanContext` (cancellation/progress callbacks); `RecoverySourceRegistry` filtering by capability (AVAILABLE/LIMITED) and optional requested ids. **Phase 1 registers zero sources** (honest unavailability — see §6).
- **`coordinator/`** — `ScanSessionManager` (single-flight, exactly-one terminal transition), `CancellationController` (flag + owned-job cancel, cooperative `checkActive()`), `CandidateStore` (in-memory source of truth, deterministic `(discoveredAt, candidateId)` paging, domain filter, clamps), `RecoveryCoordinator` (semaphore-bounded concurrency default 3 clamp 1–8, batch clamp 1–500, per-source capability revalidation, exception isolation, exactly-one terminal event always emitted).
- **`validation/`** — `CandidateValidator`/`CandidateClassifier` contracts with Phase 1 `InvariantCandidateValidator` and `ConservativeCandidateClassifier` (implements the locked evidence-preservation rules; never upgrades evidence — filenames/age/hidden paths can never become E1/E2).
- **`restore/`** — `RestoreRequest`/`RestoreReport` contracts, `DefaultCandidateRevalidator` (stale/hash checks), `StoreBackedRestorationService` returning honest per-item `RESTORATION_UNAVAILABLE` in Phase 1.
- **`bridge/`** — generated `RecoveryApi.g.kt`, hand-written exhaustive non-ordinal `DtoMapper` (handles Pigeon's mangled digit-led names e.g. `E1MEDIA_STORE_TRASHED`), `RecoveryHostApiImpl` (contract-version check, typed `FlutterError` codes, paging clamps) + `RecoveryEventBridge` (delivery failures counted as dropped; store stays authoritative).
- **`MainActivity`** — `FlutterActivity`; owns engine lifecycle (create in `onCreate`/`configureFlutterEngine`, detach bridge + shutdown in `cleanUpFlutterEngine`), SAF tree-picker launcher, permission-result forwarding.

## 5. Permissions and capabilities

`PhotoAccessDecider` matrix: API 34+ full > selected > denied; API 33 full > denied; API 24–32 legacy-full > denied; below 24 unsupported (below minSdk anyway). `SourceCapabilityEvaluator` keeps **available / limited / denied / unsupported / inaccessible** distinct per plane (e.g. selected-photos → LIMITED for full-coverage sources, AVAILABLE for enumeration-tolerant ones; legacy FS plane → INACCESSIBLE when unavailable on modern Android). Capability state is a snapshot **separate from scan execution status**; a granted permission never implies complete coverage (unmounted volumes, unselected photos, unindexed files remain out of scope and are reported as such).

## 6. Scan lifecycle and concurrency guarantees

- Unique session ids; **single-flight** (second start rejected with the active id — enforced natively *and* client-side).
- **Exactly one terminal state** per scan: `COMPLETED | PARTIAL | CANCELLED | FAILED`, always emitted (event) and recorded (diagnostics). Duplicate terminal attempts are no-ops.
- **Empty registry → FAILED** with detail `no_sources_registered`; registered-but-unauthorised → FAILED `no_sources_authorised`; all sources failed → FAILED `all_sources_failed`. Never a fabricated success.
- Per-source exception isolation (one throwing source fails alone → PARTIAL when siblings complete); capability revalidation immediately before each source starts; volume/permission loss mid-scan degrades that source only.
- Responsive cooperative cancellation; pre-cancel validated candidates are retained under a CANCELLED terminal (never silently discarded or misreported complete).
- Progressive publication in bounded batches; dropped-event counters in diagnostics; candidates re-readable via deterministic paging (`getCandidatesPage` with optional domain filter).
- All native work runs on injected IO dispatchers — never the main thread.

## 7. Bridge (Pigeon contract v1)

Schema: `pigeons/recovery_api.dart` (`@ConfigurePigeon`, `recoveryContractVersion = 1`). Host API: `getCapabilities`, `requestPhotoAccess`, `requestSafTreeAccess`, `getSafGrants`, `getStorageVolumes`, `startScan`, `cancelScan`, `getDiagnostics`, `getCandidatesPage`, `restoreCandidates`. Event API (native → Dart): `onScanProgress`, `onCandidateBatch`, `onSourceFinished`, `onScanTerminated`. Generated Dart (`lib/bridge/recovery_api.g.dart`) and Kotlin (`engine/bridge/RecoveryApi.g.kt`) by Pigeon 30.0.4 are committed; enum parity verified 18/18/18/18 (schema/native/generated-Kotlin/generated-Dart domain).

Dart side: `lib/domain/recovery_models.dart` (DTO-independent domain types + exhaustive `toDomain()` mapping), `lib/bridge/recovery_service.dart` (`RecoveryHost` interface + `RecoveryService`: contract-version verification, `PlatformException`→`RecoveryBridgeException` translation, active-session correlation with stale-event rejection), `lib/state/scan_controller.dart` (`ChangeNotifier` state machine: capability state separate from scan state, dedupe by candidate id, per-source progress/outcomes, diagnostics reconciliation for missed terminals), `lib/features/verification/verification_screen.dart` (functional owner-verification UI rendering **real** engine state only — no mocks, no fabricated results, no placeholder dashboard), `lib/main.dart` (minimal app entry).

## 8. Files created / modified / deleted

**Created (hand-written):** `pigeons/recovery_api.dart`; `lib/bridge/recovery_service.dart`; `lib/domain/recovery_models.dart`; `lib/state/scan_controller.dart`; `lib/features/verification/verification_screen.dart`; Kotlin engine (21 files under `engine/` + rewritten `MainActivity.kt`); 15 test files (§9); this report.

**Created (generated, committed):** `lib/bridge/recovery_api.g.dart`; `engine/bridge/RecoveryApi.g.kt`; Flutter scaffold (`android/`, `.gitignore`, `.metadata`, `analysis_options.yaml`).

**Modified:** `pubspec.yaml` (description, SDK 3.14.3, dropped `cupertino_icons`, added `pigeon ^30.0.4` dev-dep); `android/app/build.gradle.kts` (SDK 24/36/36, ABI filters, packaging, coroutines + test deps); `android/app/src/main/AndroidManifest.xml` (label, scoped permissions, no INTERNET); `lib/main.dart` (template replaced by verification shell).

**Deleted:** none. (Tooling under `.cache/` is generation scaffolding, not deliverables.)

Non-execution sanity checks performed by the agent: full file inventory; stale-reference greps (no template `MyApp`/counter, no `flutter/material` imports, no TODO/FIXME); manifest/Gradle invariant greps; XML well-formedness parse of all Android XML; brace/paren balance heuristic over 43 hand-written files; enum-parity counts; docs-correction spot checks.

## 9. Tests created (NOT executed)

**Dart** (`test/`): `support/fixtures.dart` (builders); `domain/recovery_models_test.dart` (18-enum exhaustive/bijective mapping, candidate/snapshot/diagnostics field preservation, event mapping, ScanRequest DTO defaults); `bridge/recovery_service_test.dart` (contract-mismatch on capabilities+diagnostics, PlatformException translation, client-side duplicate-start guard, cancel/paging/restore forwarding via fake bridge API); `state/scan_controller_test.dart` (capability separation, lifecycle transitions, duplicate prevention, batch accumulation/dedupe, stale-session rejection, per-source accounting, exactly-once terminal, honest FAILED surfacing, cancellation, diagnostics reconciliation, paging merge, restore shaping).

**Kotlin/JVM** (`android/app/src/test/kotlin/.../engine/`): `TestFixtures.kt`; `capability/PhotoAccessDeciderTest.kt` (full permission matrix); `capability/SourceCapabilityEvaluatorTest.kt` (all statuses × planes); `model/RecoveryCandidateTest.kt` (invariants incl. evidence/relationship independence); `volumes/StableVolumeIdsTest.kt` (precedence + stability); `coordinator/ScanSessionManagerTest.kt` (single-flight, exactly-one terminal); `coordinator/CancellationControllerTest.kt`; `coordinator/CandidateStoreTest.kt` (ordering/paging/filter/clamps); `coordinator/RecoveryCoordinatorTest.kt` (empty registry, unauthorised, duplicate start, exception isolation→PARTIAL, all-fail, cancellation exactly-once, success, requested-subset — deterministic `StandardTestDispatcher`); `sources/RecoverySourceRegistryTest.kt`; `validation/CandidateContractsTest.kt` (validator + evidence-preservation classifier); `bridge/DtoMapperTest.kt` (mangled-name mapping, candidate/snapshot preservation, ScanRequest round-trip).

## 10. Owner verification instructions (exact)

Prerequisites: Flutter 3.50.3 + JDK 17+; first `flutter pub get` needs network access (pub.dev). All steps are the owner's:

1. `flutter pub get`
2. Pigeon consistency: `dart run pigeon --input pigeons/recovery_api.dart` → expect **no diff** against committed generated files (if a diff appears, commit the regeneration and investigate the version drift — both sides must be Pigeon 30.0.4).
3. `flutter analyze` → expect clean; fix anything reported (agent could not run analysis).
4. `flutter test` → Dart tests (§9) should pass.
5. Kotlin unit tests: `cd android && ./gradlew :app:testDebugUnitTest` → should pass.
6. Build: `flutter build apk --debug` (and/or `flutter build appbundle --release` when ready).
7. Device/emulator smoke test (recommend one API 34+ device and one API 26–32 emulator/device):
   - App opens on the verification screen; capabilities load (contract 1, correct SDK level).
   - Photo-access row reflects the real grant state; *Request photo access* shows the system dialog (API 34+: try full, selected, and denied).
   - *Grant SAF folder*: picker opens; grant persists across app restarts and appears in the SAF grants list; volume SAF flags update.
   - Volumes list matches the device (primary always; SD card appears when present/mounted; unmounted state shown honestly).
   - *Start scan* → terminal **FAILED / `no_sources_registered`** banner within ~1s, zero candidates, no crash, app stays responsive. *Refresh diagnostics* agrees. (This is the correct Phase 1 behaviour — no sources exist yet.)
   - Deny permissions and repeat: capability states degrade to denied/limited, scan still terminates FAILED honestly.
8. Release checks (later): verify 16 KB alignment of the AAB (`bundletool` / `zipalign -c -P 16`), Play target-API 36 compliance, Photo/Video permissions declaration justification, data-safety form (no collection, no ads).

## 11. Limitations and risks (honest)

- **Nothing has been compiled, analyzed, or executed by the agent** (prohibited). First owner build may surface minor compile issues (e.g. unused imports, API-level annotations). Risk spots to watch: `RecoveryCoordinatorTest` coroutine-test scheduler usage; internal-visibility of `DtoMapper` extensions from unit tests (AGP normally adds friend-paths); `while(true)` loop in the hanging test source; `Color.withValues` (fine on Flutter 3.50).
- `material_ui ^1.1.0` resolves to the newest 1.x at `pub get` time; only long-stable widget APIs are used, but the resolved version will pin in `pubspec.lock` after the owner's first `pub get`.
- Candidate store is **in-memory only** (Phase 1): process death loses scan results; persistence is a later phase.
- Baseline planes: All Files Access = false, USB Host = false (Phase 16) — by design, and reported as such.
- SAF volume association is best-effort (tree URI → volume matching); grants are listed verbatim regardless.
- Verification UI shows candidate **metadata only** (no thumbnails) — thumbnail loading enters with the Phase 2+ sources/UI work.
- OEM trash bins (E2) have no universal API; Phase 2+ must validate per-OEM behaviour on physical devices before any claim.
- `dart format` was not run (execution restraint); formatting may differ from `dart format` output cosmetically.

## 12. Phase 2 readiness

Ready. Plug-in points require no coordinator/UI changes: implement `RecoverySource` (E1 MediaStore-trash source first), register it in `RecoveryEngine.create(...)`, and it flows through capability evaluation → authorised scheduling → validation/classification → store → bridge events → controller → verification screen automatically. Phase 2 priorities: (1) owner build/test pass (§10), (2) E1 source + physical-device validation of `IS_TRASHED`/`createTrashRequest` behaviour across API 30–36, (3) thumbnail loading pathway for candidates, (4) begin replacing the verification screen with the real product UI per the design standards.

---
*Phase 1 of 0–16 complete. Builds/analysis/tests: NOT EXECUTED — RESERVED FOR PROJECT OWNER.*

---

## Addendum — post-verification corrections (owner build feedback)

Owner verification results: `flutter test` **36 passed / 0 failed**; `flutter analyze` **2 informational findings**; release APK build **failed with 5 Kotlin compilation errors**. Corrections applied by the agent (source only — **NOT recompiled, re-analyzed, or re-tested by the agent; owner rebuild pending**):

1. **`MainActivity.kt`** — `FlutterActivity` → `FlutterFragmentActivity`. Root cause: plain `FlutterActivity` extends `android.app.Activity`, which lacks the Activity Result API (`registerForActivityResult` unresolved; result-type inference and `result.data` errors cascaded from it). `FlutterFragmentActivity` → `FragmentActivity` → `ComponentActivity` provides the API. Verified against this SDK's `flutter_embedding_release` POM: `androidx.fragment:fragment:1.7.1` and `androidx.core:core:1.13.1` are **compile-scope**, and `androidx.activity` already resolved on the compile classpath (the `ActivityResultContracts` import and `SafManager`'s `ActivityResultLauncher` produced no errors), so **no Gradle/dependency changes were needed**. SAF registration (in `onCreate`, before STARTED), picker launch on the main thread via the activity, persistent-permission handling in `SafManager`, permission forwarding, Pigeon registration, and engine lifecycle are unchanged. Manifest unchanged (activity declaration is superclass-agnostic).
2. **`RecoveryCoordinator.kt`** — added missing `import kotlinx.coroutines.launch`. Root cause: `scope.launch { runScan(...) }` had no `launch` import, which also made the compiler reject the suspend `runScan` call. Cancellation, bounded concurrency, exception isolation, and terminal-state logic untouched.
3. **`lib/bridge/recovery_service.dart`** — resolved both analyzer infos without suppression: `sink` is now a public field set via the `this.sink` initializing formal (fixes `prefer_initializing_formals` and `unnecessary_getters_setters`). Public API (`RecoveryService({hostApi, sink, expectedContractVersion})`, read/write `sink`) and callback behaviour are identical; `ScanController`'s sink wiring is source-compatible unchanged.

Equivalent-defect audit: a symbol-vs-import audit over all 33 hand-written Kotlin files (main + test) found no other missing imports (single false positive: `ActivityResultLauncher.launch(...)` member call in `SafManager.kt`). No architecture, contract, version, minSdk 24, or ABI changes. Phase 2 not started.

---

## Addendum 2 — Phase 1 complete technical & design corrections (owner device verification)

Owner built/installed/launched on Android 9 (API 28); device verification found: (1) legacy
access reported unavailable despite grants, (2) Start Scan stuck in Running indefinitely,
(3) generic verification-screen design. Corrections applied (source only — **NOT executed:
builds/analysis/tests NOT EXECUTED — RESERVED FOR PROJECT OWNER**):

- **Legacy storage (API 24–29):** `StorageVolumeProvider` rewritten with explicit SDK guards
  (directory/UUID/description/isEmulated are API 30+; MediaStore volume name API 29+ — legacy
  levels now report no per-volume name instead of a hardcoded `external_primary` collection).
  Legacy primary discovery via `Environment.getExternalStorageDirectory()`; removable probe via
  system-provided `getExternalFilesDirs`. `fileSystemReadable` now = legacy grant + mounted +
  probe (pure `LegacyVolumeLogic`, JVM-tested); SAF grants set only `safGranted`, never
  volume-wide readability. PermissionManager audited: already correctly version-guarded.
- **Scan lifecycle:** root cause was a startup race (native terminal emitted before Dart
  learned the session id → dropped by session guards) compounded by event sends from IO
  threads. Fixes: bounded early-event buffering + ordered replay in **both** `RecoveryService`
  and `ScanController`; `RecoveryEventBridge` now posts sends to the Android main thread
  (non-blocking); coordinator terminal/batch emission wrapped in `NonCancellable`;
  **automatic diagnostics reconciliation** (immediate + 1s periodic, non-overlapping) with
  unknown/expired-session (`session_not_found`) promotion to an honest FAILED terminal;
  timers/listeners disposed deterministically; consecutive scans supported without restart.
- **Design system & organisation:** tokenised midnight-navy design system
  (`lib/theme/design_tokens.dart`, `app_theme.dart`, app-wide edge-to-edge system bars +
  navy window theme resources), reusable components (`lib/components/app_components.dart`),
  and a reorganised UI: customer-facing **Photo Recovery** screen (compact header, plain-
  language access status, one prominent Recover Photos action, honest scanning/terminal/
  empty states, "under development" honesty for the empty registry) plus a separate
  **Engineering Diagnostics** destination carrying all former verification content (API level,
  contract version, volume ids, raw states, session ids, failure codes, SAF URIs, manual
  actions). Old verification screen removed. Supports 320dp, 200% text scaling, reduced
  motion, ≥48dp targets, screen-reader semantics.
- **Standards updated:** DESIGN_AND_UX_STANDARDS.md (foundation-from-Phase-1, diagnostics
  separation, 320dp/200%/reduced-motion floors, revised gates) and
  GLOBAL_DEVELOPMENT_RULES.md §5 (rules 20–22: premium presentation from the first build,
  diagnostics separation, claims rule renumbered to 22).
- **Tests prepared (not executed):** Dart — service startup-race replay via real Pigeon
  channel injection, controller startup races, immediate/unknown-session reconciliation,
  disposal, consecutive scans, widget tests (320dp/200% no-overflow, loading, scanning→
  honest terminal, diagnostics content). Kotlin — `LegacyVolumeLogicTest` (full API matrix),
  `RecoveryEventBridgeTest` (main-thread posting order/failure), coordinator
  throwing-terminal-listener diagnostics test.
- No dependency/Gradle/version changes; minSdk 24 and arm64-v8a/x86_64 preserved; Phase 2
  not started. Changes are uncommitted pending owner verification.

---

## Addendum 3 — Final API-level compatibility correction (supersedes Addendum 2 level claims)

Owner-verified against official Android documentation; Addendum 2's API-level assumptions for
`getUuid`/`getDescription`/`isEmulated` were incorrect and are corrected here:

| API | Correct level | Handling |
|---|---|---|
| `StorageVolume.getUuid()` | **API 24+** | Used directly on all supported levels (no modern gate) |
| `StorageVolume.getDescription()` | **API 24+** | Platform label used directly; generic fallback only when blank |
| `StorageVolume.isEmulated()` | **API 24+** | Platform value used directly |
| `StorageVolume.getDirectory()` | API 30+ | Explicit `sdk >= 30` guard; legacy discovery (primary dir / `getExternalFilesDirs`) below |
| `StorageVolume.getMediaStoreVolumeName()` | **API 30+** (was wrongly 29+) | Explicit `sdk >= 30` guard |
| `MediaStore.getExternalVolumeNames(Context)` | API 29+ | Used on API 29 to verify indexed volumes; names derived MediaStore-style (primary=`external_primary`, removable=UUID) |

API 24–28 keeps the legitimate legacy path: single external MediaStore collection
(`MediaStore.Images.Media.EXTERNAL_CONTENT_URI`), no fabricated per-volume collection name.
No supported capability is disabled by incorrect guards anymore.

**Reconciliation audit (source inspection):** a genuinely active scan could previously be
misclassified — `diagnosticsBySession` only gained an entry at terminal time, so
`getDiagnostics()` during a long running scan threw `session_not_found`, which the Dart
reconciler could promote to FAILED. Fixed at the root: the coordinator now creates a
**RUNNING** diagnostics entry synchronously in `start()` (before the `Started` reply) and
returns live elapsed/candidate counts for active sessions; `session_not_found` now occurs
only for genuinely unknown/expired sessions (never started, pruned by a newer scan, or from
a previous engine lifetime). Dart reconciliation logic is unchanged and now sound: it
finalizes on terminal states or genuine unknown-session errors only.

Tests corrected/added (not executed): `LegacyVolumeLogicTest` expectations rewritten to the
official levels (UUID/description/emulated at every level; MediaStore name 30+ platform /
29 derived+enumerated / <29 none; indexed rules per level); `RecoveryCoordinatorTest` gains
`diagnosticsReportRunningWhileScanIsActive` and `diagnosticsForUnknownSessionIsNull`.
No architecture, UI/design, lifecycle-buffering, or dependency changes. **NOT EXECUTED —
RESERVED FOR PROJECT OWNER.**

---

## Addendum — Approved premium visual-identity upgrade (supersedes navy/blue direction)

Owner-approved reference screens replace the midnight-navy/electric-blue identity
throughout tokens, theme, components, system bars and Android window resources:
charcoal `#0F1115`/`#171A20`/`#1E232B`, emerald `#1FA971` (pressed `#178A5C`, dark
on-emerald foreground `#06110D` for AA contrast), mint `#7ED9B2`, gold `#D6B36A`
(highlight only), text `#F5F2EA`/`#A8AFB8`, borders `#2B313A`.

Home reorganised: compact branded header with Settings gear, bundled licensed
photographic hero (`assets/hero/`, see `SOURCES.md`), compact access panel with only
the in-context permission action, one prominent Recover Photos, honest scanning
presentation (indeterminate emerald ring, real counts only, full-width Stop scan), and
no diagnostics link. SAF folder access, manual refresh and the diagnostics route moved
to the new Settings destination; Engineering Diagnostics remains separate behind it.
All responsive/accessibility corrections, lifecycle guarantees and regression tests
preserved/updated in source. **NOT EXECUTED — RESERVED FOR PROJECT OWNER.**


---

## Addendum — Final premium visual refinement (owner APK review)

Owner installed and reviewed the charcoal/emerald build and approved the palette
and organisation, but found the widget-assembled hero read as ordinary
photographs placed over one another. Refinements in source (not executed):

- **Hero artwork:** the three loose photographs and live framed-photo widgets are
  replaced by one professionally produced, colour-graded composite
  (`assets/hero/hero_artwork.jpg`, 1600×833) — misty valley backdrop, two
  overlapping framed prints with thin warm frames, inner contact shadows and
  two-layer drop shadows, subtle sheen on the main print, and an emerald
  recovery badge straddling the main frame's lower-right corner. Provenance and
  production notes in `assets/hero/SOURCES.md`; old loose files no longer bundled.
- **Header:** refined brand tile (44dp, diagonal raised gradient, stronger
  hairline, balanced gold glyph), matched 13dp-radius Settings button at the
  same 48dp target, adjusted logo/title spacing and title/subtitle rhythm.
- **Photo access:** all customer states rewritten in plain language with no
  Android terminology on Home (“Photo access enabled” / “Ready to search
  accessible photos.” for full and legacy grants alike; equally clear denied,
  selected-only and unavailable states; technical terms remain only in
  Engineering Diagnostics). Access panel made more compact.
- **Recover Photos:** larger, better-spaced icon, 16dp radius, stronger pressed
  overlay; emerald identity and AA foreground unchanged.
- **Terminal state:** the gold-bordered “under development” panel replaced by a
  compact hairline informational panel (“Recovery features are not available in
  this build yet.”) with no diagnostics control; verified-foundations claims
  removed. Other terminal panels keep the default hairline border and their
  diagnostics route.
- **Spacing/consistency:** tightened Home vertical rhythm (hero/access/action
  gaps, compact idle empty state), aligned Settings spacing and icon tiles;
  Diagnostics verified already consistent and unchanged. Responsive behaviour preserved.
- **Tests:** updated wording assertions in source and added a legacy-access
  customer-wording regression test. **NOT EXECUTED — RESERVED FOR PROJECT OWNER**
  (no analysis, tests, builds or device checks by the agent; no push without
  owner authorisation; Phase 2 not started).
