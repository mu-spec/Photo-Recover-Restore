# Release Acceptance Matrix

**Overall status: NOT EXECUTED / NOT DETERMINED.** No release gate is
passed by documentation or source inspection alone. A critical **FAILED**
or **NOT EXECUTED** item blocks release for any functionality advertised
as supported. Unavailable capabilities must be removed or clearly
qualified, then affected gates rerun.

| Gate ID | Mandatory gate | Evidence required | Severity | Status |
|---|---|---|---|---|
| RA-01 | Flutter static analysis | Full `flutter analyze` log at release commit | Critical | NOT EXECUTED |
| RA-02 | Full Flutter regression suite | Full `flutter test`, counts and logs | Critical | NOT EXECUTED |
| RA-03 | Full Kotlin regression suite | `:app:testDebugUnitTest`, counts and logs | Critical | NOT EXECUTED |
| RA-04 | Release APK compilation | Release APK build log and artifact SHA-256 | Critical | NOT EXECUTED |
| RA-05 | Release AAB compilation | Release AAB build log and artifact SHA-256 | Critical | NOT EXECUTED |
| RA-06 | Bridge v12 integration | Runtime scan/diagnostic/terminal DTO round-trip on Android | Critical | NOT EXECUTED |
| RA-07 | Ground-truth recovery accuracy | Synthetic fixture run records; separate E1/artifact precision-recall | Critical | NOT EXECUTED |
| RA-08 | Ordinary-file exclusion | Zero active ordinary files presented as verified deleted | Critical | NOT EXECUTED |
| RA-09 | Restoration integrity | Independent output existence/filename/length/hash/source preservation per success | Critical | NOT EXECUTED |
| RA-10 | Storage permission compliance | API 24–36 permission, selected media, SAF-only and revocation evidence | Critical | NOT EXECUTED |
| RA-11 | Legacy destination compatibility | API 24–28 hard-link supported/unsupported + FAT/exFAT/collision race evidence; safe authorized alternative or documented capability removal | Critical blocker | NOT EXECUTED |
| RA-12 | Modern Android compatibility | API 29–36 physical permission/storage/trash coverage for advertised functions | Critical | NOT EXECUTED |
| RA-13 | OEM trash visibility | Per-device public API observation; no inferred Samsung/Xiaomi/etc bin support | Critical for OEM claims | NOT EXECUTED |
| RA-14 | Transaction/journal safety | AtomicFile recovery, corruption, capacity, interruption and no-unrelated-delete evidence | Critical | NOT EXECUTED |
| RA-15 | Deferred-hash correctness | Source anchor + copy hash + destination hash under change/revocation scenarios | Critical | NOT EXECUTED |
| RA-16 | Cancellation/lifecycle | Cancellation, background, rotation, process interruption and stale-session tests | Critical | NOT EXECUTED |
| RA-17 | Responsive UI / large lists | 320 dp–tablet, 200% text, accessibility, large store scrolling, dropped-event reconciliation | Critical | NOT EXECUTED |
| RA-18 | Accessibility | TalkBack/screen reader and focus/order/error states | Critical | NOT EXECUTED |
| RA-19 | ABI | Release APK/AAB contains `arm64-v8a` and `x86_64` | Critical | NOT EXECUTED |
| RA-20 | 16 KB native compatibility | Native page-alignment inspection and 16 KB environment install/run where applicable | Critical | NOT EXECUTED |
| RA-21 | Offline/security policy | No accounts, ads, analytics, unauthorized network or access; offline core flow verified | Critical | NOT EXECUTED |
| RA-22 | Google Play policy | Current target SDK, media declaration/permissions, privacy and policy review | Critical | NOT EXECUTED |
| RA-23 | Performance targets | Workload-specific values reported honestly; misses disclosed; no premature termination | Critical for claims | NOT MEASURED |
| RA-24 | Stability/resource bounds | Low-memory/large/malformed/slow-provider stress without OOM, ANR or corruption | Critical | NOT EXECUTED |
| RA-25 | Capability claim audit | No generic backup support or unverified OEM/private-bin claims | Critical | NOT EXECUTED |

Reviewer signoff requires commit, artifact hashes, date, test evidence,
open deviations, and explicit supported-function scope. A “PASS” must
reference preserved actual run evidence; otherwise leave status unchanged.

## Phase 14 Additive Security & Play Gates

| ID | Gate | Evidence now | Status / decision |
|---|---|---|---|
| RA-24 | Journal and all sensitive app-private backup/device-transfer exclusion | Backup disabled plus root/files/database/shared-preference/external exclusions in legacy and Android 12+ rules | Source only; runtime backup verification outstanding |
| RA-25 | Installed package version in Settings | PackageManager channel + Settings source | Not compiled/runtime verified |
| RA-26 | Assistant continuation reachability/accessibility | Separate continuation action below higher-priority guidance when a genuine checkpoint exists; explicit child semantics source | Widget, TalkBack/keyboard/large text untested |
| RA-27 | API 24–28 explicit restore authorization and no legacy write prompt | No `WRITE_EXTERNAL_STORAGE` declaration/request/check; restore-only local SAF tree route in source | **NOT EXECUTED; Android authorization/provider tests required** |
| RA-28 | SAF restore destination lifecycle and batch use | Picker, persisted grant, streaming create/write/readback, provider name/URI and journal reconciliation source; only local system provider accepted | **PARTIAL SOURCE; provider atomic collision guarantee/create-return crash gap are blockers** |
| RA-29 | ZIP64 evidence | Valid ZIP64 fixture plus malformed locator-count/EOCD disk and classic multi-disk rejection cases prepared | **NOT EXECUTED; behavior unverified** |
| RA-30 | Dependency/merged-manifest/security audit | Direct source dependencies known; transitive graph absent | **BLOCKED: resolve/audit later** |
| RA-31 | 16 KB ABI artifact verification | Gradle packaging source setting only | **NOT EXECUTED; artifact-level gate** |
| RA-32 | Production signing | Debug signing assignment removed; no dedicated owner release signing configuration provided | **BLOCKED; unsigned/debug-signed release must not ship** |
| RA-33 | Data Safety/privacy/permission declaration | Draft docs only | Owner and release-evidence review required; not submitted |
| RA-34 | Play approval/release readiness | No forms/build/device evidence | Not approved; not release-ready |
| RA-35 | Legacy WRITE permission behavior | Manifest declaration and PermissionManager check removed; no direct legacy-write restoration operation remains | **Source path absent by design; no permission prompt; SAF route still needs API 24–28 verification** |
| RA-36 | Secure restored-file Open/Share | Exact completed URI authorization, concrete MIME, temporary read grants and ClipData source | **NOT EXECUTED; intent/provider grant testing required** |
| RA-37 | PUBLISHING and post-publication journal ownership | Durable intent before provider call; uncertain/published records preserved instead of deletion | **Source + unit cases prepared; no execution** |
| RA-38 | Provider collision and unresolved-output customer experience | Local provider restriction, no rename, actual-name persistence; no unsafe filename cleanup | **BLOCKED pending provider guarantee and user-facing unresolved-transaction handling** |
| RA-39 | Correction commit/source integration | Local Phase 14 commits `88b68bc` and `e2aa3d9` on `main`; ledger update `08df207`; no remote sync; diff whitespace check only | **Committed; compile/test/runtime verification outstanding** |
