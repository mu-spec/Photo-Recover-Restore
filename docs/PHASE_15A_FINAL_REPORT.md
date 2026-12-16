# Phase 15A — Final Source Preparation, Safety Closure & Repository Handoff

**Disposition: source-preparation work is complete; release readiness remains blocked.**
**Base:** `main` at `45c1c7c3bbaa3ea4257426f3250712d96531bb0d` (Phase 14 follow-up).

**Phase 15A implementation:** source, prepared tests, ledger, and this report are kept in a separate local commit; identify the exact commit with `git log -1 --format=%H` at handoff.

**Pigeon contract:** v14.

**Evidence status:** source inspection, documentation updates, prepared tests, and Pigeon code generation only. No analysis, tests, build, install, emulator/device, CI, benchmark, artifact inspection, Play submission, or remote synchronization was run.

## 1. Scope and preservation

All local Phase 0–14 history and accepted recovery, integrity, UI/design, offline-guidance, and bridge behavior remain in place. This phase adds a narrow customer-facing review/resolution gate for durable restore transactions whose output might exist but whose exact destination URI was not recorded. It does not redesign the application, relax integrity checks, delete user files, or claim that an unresolved output was found, verified, removed, or rolled back.

Never claim recovery of permanently deleted internal files, overwritten bytes, unsupported OEM/cloud/generic backups, unsupported carving/formats, guaranteed recovery times/accuracy, or unverified success. Physical-device collision checks and owner visual review remain release gates. Signing remains owner-configurable locally; no secret or production identity is requested or included.

## 2. Source changes prepared

### 2.1 Honest unresolved-transaction state and safe retry authorization

- The durable journal now distinguishes `REVIEW_REQUIRED` from ordinary `FAILED` and from a live `CREATING_DESTINATION` operation. If `createDocument` may have completed before its returned URI is durably recorded, exception/cancellation paths do not convert that uncertainty into a terminal failure. Startup reconciliation also converts a persisted `CREATING_DESTINATION` record to `REVIEW_REQUIRED` without filename search, provider listing, or deletion.
- A startup reconciliation barrier prevents restore calls from racing the one-time reconciliation pass. Restore work fails closed if reconciliation cannot produce a report or cannot persist its decisions. The review query waits for the same barrier and reports journal/reconciliation unavailability rather than implying an empty review list. Verified-copy restore checks unresolved durable records by stable candidate ID across scan sessions, and journal `prepared` atomically refuses a second nonterminal transaction for that identity. A new scan therefore cannot silently bypass the earlier review gate or race it into a duplicate.
- The review bridge exposes a bounded list of summary fields only: transaction ID for the guarded action, requested filename (a hint), state/time, a best-effort selected-folder label, and explicit “output may exist”/retry flags. It does **not** send raw SAF URIs, filesystem paths, session IDs, or candidate IDs to Dart.
- `authorizeRetryAfterReview` is journal-locked and accepts only `REVIEW_REQUIRED` or a retained cleanup-failed output state. It changes the journal to `RETRY_AUTHORIZED`; it does not inspect, find, rename, verify, delete, or retry any destination. An ordinary in-flight `CREATING_DESTINATION` record cannot be authorized. The user must separately initiate restoration after the warning, and an additional copy may result.
- Settings provides an on-demand review list and a second explicit confirmation. Copy explains that the requested name may differ from the provider’s actual name, that no output is confirmed or removed, and that retry can leave a duplicate. A best-effort folder label is not an output identity claim. No automatic retry or cleanup is performed.
- Added source tests cover unresolved-create preservation through failure/cancellation, startup reconciliation to review, rejection of authorization before output or while creation is live, proof that review/authorization performs no output search/deletion, and blocking an unresolved stable candidate identity across a later scan session. Dart controller fakes/test sources cover read-only review and the fact that authorization alone starts no restore. All are prepared, not executed.

### 2.2 Pigeon bridge and fixtures

- Contract v14 adds `UnresolvedRestoreDto`, `getUnresolvedRestores`, and `authorizeRestoreRetryAfterReview`. Both generated bindings were regenerated from `pigeons/recovery_api.dart` using Pigeon 30.0.5. `pubspec.yaml` now pins exactly `30.0.5`; the audited `pubspec.lock` records the same hosted package/version and checksum. Other production dependency declarations are unchanged.
- `RecoveryHost`, the production service/controller, and both test fakes implementing `RecoveryHost` were updated. Existing Open/Share, restore, playback, scan, preview, and continuation contracts were left intact.
- The lockfile has hosted pub.dev packages plus Flutter/Dart SDK packages; no path/git package overrides, local filesystem paths, usernames, machine-specific directories, or credentials were found in the audit. The lockfile is intended to be committed with this final handoff.

### 2.3 Destination and journal source audit

- SAF for API 24–28 remains restricted to Android’s external-storage DocumentsProvider and the user-selected tree. The journal records the parent and `CREATING_DESTINATION` intent before provider creation, and the exact returned child URI before any bytes are written. Provider-confirmed names and independent output hashing remain in the existing restoration path.
- SAF preflight is UX only. An AOSP source inspection shows `FileSystemProvider.createDocument` uses unique-name construction and file creation; that is not runtime evidence for this app, every OEM/provider, or universal atomic no-replace behavior. The source comment was corrected to avoid asserting cross-provider atomic collision semantics. The actual provider name can be suffixed; no filename search is used to infer ownership.
- API 29+ continues to use app-owned MediaStore pending rows, exact row URIs, verification, and provider update confirmation. The source’s bounded collision-name attempts and returned filename are not a physical-device collision proof. Unknown publication state is retained rather than rolled back by guessing.
- Journal storage remains app-private `AtomicFile` with sync/readback, strict decoding, bounded retention (at most 1000 records), and preservation of nonterminal records. Completed records and the coordinator’s in-memory success map have different lifetimes: the success map is process-local; the durable journal is the cross-process record used for reconciliation/access authorization.
- A process-wide four-permit budget is shared across scan traversal, preview generation, and copy restoration in source. This is not memory, battery, thermal, or performance measurement evidence.

AOSP source inspected (design context only): [ExternalStorageProvider.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/packages/ExternalStorageProvider/src/com/android/externalstorage/ExternalStorageProvider.java) and [FileSystemProvider.java](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/com/android/internal/content/FileSystemProvider.java). These upstream files do not establish runtime behavior on this application’s devices or all OEM providers.

## 3. Compatibility, configuration, claims, and fixtures audit

- Source configuration inspected: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`, Java/Kotlin 17, `arm64-v8a` and `x86_64`, and uncompressed native-library packaging. No APK/AAB, merged manifest, ABI contents, dependency/SBOM, 16 KB alignment, or current Play-policy check was produced.
- Manifest source declares media read permissions and legacy `READ_EXTERNAL_STORAGE` only through API 32. No `INTERNET`, `MANAGE_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, root, Shizuku, hidden API, or unrestricted file permission was found in the inspected manifest. This is source inspection only; the merged release manifest remains unverified.
- Release signing is owner-controlled and local. `android/app/build.gradle.kts` reads ignored `android/key.properties`, configures release signing only when all four fields and the referenced keystore exist, and has no debug-signing fallback. Release packaging tasks have an explicit missing-signing failure; debug builds remain independent. No owner key was generated/replaced and no signing secret is committed. Exact Windows setup and local protection steps are in `docs/ANDROID_RELEASE_SIGNING_SETUP.md`. This is source/config inspection only; passwords, certificate identity, and artifact signature have not been verified.
- Source/UI copy inspected remains bounded: accessible data only, no guarantee for permanently deleted files, surviving-copy/cache/thumbnail provenance remains differentiated, manufacturer/cloud/private backup access is not claimed, and unavailable formats/sources remain unsupported. Draft privacy/Play claims and asset-source notes are not legal clearance, independent provenance evidence, or Play approval.
- Android restore journal regression sources and the Dart review fake/test were updated. `test/state/scan_controller_test.dart` and `test/ui/app_screens_test.dart` remain the two `RecoveryHost` test fakes. Additional prepared Settings widget cases now cover successful empty review, journal failure and retry, interrupted transaction warning, explicit confirmation, cancellation, stale authorization rejection, no restore after authorization, semantics exposure, and 320dp at 200% text scale. These test sources have **not been executed**; no screenshot or synthetic device result was created.

## 4. Owner visual-inspection checklist (not performed)

Capture only genuine application screens on a real emulator/device or owner-run build. Record device/model, Android/API, app commit, font scale, and actual result. Do not fabricate screenshots or treat source previews as visual approval.

### A. General navigation and responsive layout
- [ ] Home → Recovery → Settings → Diagnostics navigation remains reachable; no clipped content at 320, 360, and 390 dp widths.
- [ ] Check normal, 150%, and 200% text scale; scrolling and system back remain usable.
- [ ] TalkBack/focus order announces the review heading, explanation, folder/name hint, warning, and confirmation choices clearly.

### B. Interrupted restore review (Settings)
- [ ] Before pressing **Check interrupted restores**, the screen does not claim the journal is empty or reviewed.
- [ ] Successful empty result appears only after the native query finishes; journal read/reconciliation failure shows an error and retry action, not a false empty state.
- [ ] A review card says “may exist”; provider filename is visibly described as a hint. Folder label absence is handled honestly. No raw URI/path, candidate ID, or session ID is displayed.
- [ ] Confirmation dialog clearly says the actual provider name may differ, no output is identified/deleted, and a retry may create a duplicate. Cancel leaves the journal gate untouched.
- [ ] Confirming only records retry authorization. No file operation or restore starts until the user separately chooses Restore. The success/failure snackbar is truthful.
- [ ] A stale card cannot authorize a record that became terminal or otherwise unreviewable; the action fails closed.

### C. Destination, source preservation, and collision checks (owner device gate)
- [ ] On API 24–28, select a real local SAF folder; test existing same-name and race/collision conditions, actual provider suffix/name, grant persistence/revocation, cancellation, and restart.
- [ ] Interrupt after provider create but before URI journaling using a controlled owner procedure. Confirm the app neither searches by filename nor deletes the unknown document; the transaction appears as `REVIEW_REQUIRED` and retry is blocked until explicit confirmation.
- [ ] Inspect original and unrelated files before/after. Filename preflight is not atomic collision proof; verify original bytes with owner-controlled copies/hashes where the OS permits.
- [ ] On API 29+, exercise MediaStore pending publication, collision suffix behavior, cancellation, storage removal, and resulting actual name/URI.
- [ ] For both paths, verify the final output bytes/hash and destination remain intact after publication; do not infer success from a dialog or a visible filename alone.

### D. Existing functionality and release-specific UI
- [ ] Confirm previews derive from candidate bytes, restoration reports provider-confirmed names, Open/Share are user initiated, and unverified/incomplete output never receives a success label.
- [ ] Confirm no UI copy implies permanent deletion recovery, unsupported backup/OEM access, guaranteed accuracy/time, or rollback of an unknown output.
- [ ] Repeat owner-approved design and accessibility review after any visual correction; commit actual review evidence separately from agent source inspection.

## 5. Exact Windows PowerShell owner verification commands (not run here)

Run from a clean owner-controlled checkout after local review. `flutter`, `dart`, Android SDK/JDK, and Gradle versions must be recorded. Keep release-signing material local; do not paste or commit credentials.

```powershell
Set-Location 'C:\path\to\Photo-Recover-Restore'

git status --short --branch
git log --graph --decorate --oneline -60
git remote -v
git branch -avv
flutter --version
dart --version

flutter pub get
dart run pigeon --input pigeons/recovery_api.dart
Select-String -Path 'lib\bridge\recovery_api.g.dart', 'android\app\src\main\kotlin\app\photorecovery\photo_recovery\engine\bridge\RecoveryApi.g.kt' -Pattern 'recoveryContractVersion.*14'
git diff --check
flutter analyze
flutter test

Push-Location android
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
Pop-Location
```

Only after owner-managed release signing is configured locally and audited, run:

```powershell
flutter build apk --release --target-platform android-arm64
flutter build appbundle --release
```

Then inspect the merged release manifest, artifact ABIs, native-library alignment, signing identity, dependency/license inventory, and required Play declarations; record results in the permanent ledger with exact commit/tool/device evidence. No command above was run in Arena. Source generation is not compilation or runtime verification.

## 6. Repository history and synchronization handoff

The complete local history is preserved, including its two original roots joined by the existing merge commit. The owner explicitly authorized a safe GitHub fetch and conditional fast-forward push for this handoff only. The current `main` history must not be squashed, reset, rebased away, or used to overwrite independent remote commits. Phase 14 implementation: `97b10510f68c63dc25c9355b4ed84c6abc6268a0`; Phase 14 correction: `88b68bc9cea2207378a34c08b27d8fb901558af4`; Phase 15A implementation: `fca3ecabe1e0f13b4155500aebb5e9c43d6703db`. The separate final handoff commit and final HEAD are identified after commit in the handoff summary.

A fresh authenticated `git fetch origin` succeeded without requesting credentials. Fetched `origin/main` was `4588bcb98b5d87e2cf68ab15c959d0c32812d5a8`; it was an ancestor of local `main` (`0` behind, `19` ahead at the pre-handoff HEAD), so the required ancestry condition was satisfied. The final handoff commit will be pushed only as a normal fast-forward, then remote `main` will be independently read back and compared with intended HEAD. If the remote moves or authentication fails, stop without rewriting history; do not force-push, reset, rebase, discard history, or overwrite independent work.

## 7. Verification disposition and stop point

- Pigeon generation succeeded as source generation; no Flutter analysis, Dart/Kotlin tests, Gradle build, APK/AAB, emulator/device, runtime, CI, benchmark, or Play action was performed.
- New Kotlin and Dart test cases are prepared but **not run**. No compilation success is claimed.
- Physical-device SAF/MediaStore collision behavior, provider URI/name behavior, source preservation, restart/power-loss cases, owner visual review, accessibility, and signing/artifact checks remain outstanding release gates.
- Update to `docs/MILESTONE_1_VERIFICATION_PLAN.md` is additive. Existing ledger rows L-01–L-37 and their evidence/statuses are preserved; this report does not mark any test or release gate passed.
- Stop after this final handoff. No prohibited analysis/tests/builds/device checks/CI/benchmarks/Play submission were run. Do not begin another phase without owner authorization.
