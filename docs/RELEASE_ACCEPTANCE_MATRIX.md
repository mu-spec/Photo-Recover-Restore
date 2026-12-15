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
| RA-24 | Journal backup/device-transfer exclusion | XML rules added for `restore_journal.jsonl` | Source only; runtime backup verification outstanding |
| RA-25 | Installed package version in Settings | PackageManager channel + Settings source | Not compiled/runtime verified |
| RA-26 | Assistant continuation accessibility | Explicit child semantics source change | TalkBack/keyboard/large text untested |
| RA-27 | Legacy API 24–28 safe publication on unsupported hard-link filesystems | Hard-link-only fail-closed behavior remains | **BLOCKED: no safe destination alternative** |
| RA-28 | SAF restore destination lifecycle | Existing SAF covers read tree grants only | **BLOCKED: no destination lifecycle/collision/reconcile implementation** |
| RA-29 | ZIP64 evidence | Parser source contains ZIP64 paths | Dedicated fixtures and test evidence absent; behavior unverified |
| RA-30 | Dependency/merged-manifest/security audit | Direct source dependencies known; transitive graph absent | **BLOCKED: resolve/audit later** |
| RA-31 | 16 KB ABI artifact verification | Gradle packaging source setting only | **NOT EXECUTED; artifact-level gate** |
| RA-32 | Production signing | Release config uses debug signing | **BLOCKED** |
| RA-33 | Data Safety/privacy/permission declaration | Draft docs only | Owner and release-evidence review required; not submitted |
| RA-34 | Play approval/release readiness | No forms/build/device evidence | Not approved; not release-ready |
| RA-35 | Legacy WRITE permission behavior | Manifest declares WRITE_EXTERNAL_STORAGE through API 28; no category request/call site found in inspected PermissionManager | Runtime grant/write behavior unverified; API 24–28 gate |
