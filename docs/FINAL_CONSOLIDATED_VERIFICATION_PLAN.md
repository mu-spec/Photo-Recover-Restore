# Final Consolidated Verification Plan (Owner-Authorized, Deferred)

**Status: NOT EXECUTED.** This is a future procedure for the owner's
Windows development environment. Do not execute any command below until
the owner explicitly authorizes the consolidated verification pass.
No step is performed in Phase 10. Exact project tool versions should be
reconfirmed from repository configuration at execution time.

## 1. Synchronization and workspace prerequisites

1. Preserve the full local history. Do not reset to remote `main`, rebase
   away local milestones, or discard unpushed commits.
2. Owner reviews `git status`, verifies Phase 10 commit and expected local
   chain, records `git rev-parse HEAD`, and fetches remote refs only if
   authorized. Compare `git log --graph --oneline --decorate --all`;
   resolve changes by explicit review, not force-reset.
3. Ensure `.dart-tool`, `.local`, `uploads`, local credentials and
   customer data are not staged. No credentials are required by this
   plan; do not paste secrets into logs.
4. Use a clean Windows clone/worktree or a reviewed clean branch; record
   disk free space, Flutter/Dart versions, JDK, Android SDK/build tools,
   Gradle wrapper, NDK (if used), Windows version and environment.
5. Do not modify real customer files. Prepare synthetic fixture scratch
   data and device permissions exactly per ground-truth spec.

## 2. Dependency preparation (deferred)

From PowerShell in repository root, after owner authorization:

```powershell
flutter --version
flutter pub get
```

Use the project's pinned Gradle wrapper and local Android SDK; do not
upgrade dependencies or toolchains as part of verification without
separate review. Record resolved dependency lockfiles and hashes. Network
access is only for ordinary package resolution; no personal information
or credentials are to be sent to URLs.

## 3. Static analysis and automated suites (deferred)

```powershell
flutter analyze
flutter test
cd android
.\gradlew.bat :app:testDebugUnitTest
cd ..
```

Record full command, exit code, tool versions, complete logs, test counts,
and failures. Run focused new test classes first only as triage, then the
full suites. Focused green results do not replace full suite execution.
Do not mark a ledger item passed until owner returns actual evidence.

## 4. Release builds and ABI/16 KB checks (deferred)

```powershell
flutter build apk --release --target-platform android-arm64,android-x64
flutter build appbundle --release
```

Review APK/AAB manifest target/min APIs, signed artifact identity, ABI
contents (`arm64-v8a`, `x86_64`), native library page alignment / 16 KB
compatibility using the current Android tooling, package application ID,
offline operation, permission declarations, and Play policy. Preserve
build logs and artifact SHA-256. A build success does not prove physical
recovery behavior or Play approval.

## 5. Device installation and physical scenario order (deferred)

1. Install a recorded debug/release candidate on a reference Pixel/AOSP
   device and the owner's Samsung Galaxy A06 **after recording its actual
   OS/API/One UI**; then add Samsung/Xiaomi/Oppo/Vivo/Realme/OnePlus/
   Motorola devices as available. Never assume an unavailable device was
   tested.
2. Start with permission/security denial and SAF-only access; verify no
   prohibited locations are accessed.
3. Verify active-file exclusions and anti-fake negative controls before
   seeding trash positives.
4. Verify MediaStore trash by independently checking `IS_TRASHED` rows,
   expiry, multiple volumes and conditional document/audio availability.
5. Verify survivors, thumbnails, exact embedded images and changed-host
   continuation; do not expect unsupported backup recovery or video/audio
   carving.
6. Verify category-scope isolation and independent identical candidates.
7. Verify restoration routes one at a time, then mixed batches; compare
   actual output bytes, source preservation and collision sentinels.
8. Run permission revocation, cancellation, backgrounding, rotation,
   process interruption and journal cut points on disposable fixtures.
9. Run workload tiers and UI/accessibility matrix after correctness gates.
10. Run competitor protocol only as a separately recorded study.

## 6. Benchmark and failure reporting (deferred)

Use the report templates in this documentation set. Every first copy
starts NOT EXECUTED / NOT MEASURED. Archive fixture manifest hash,
device identity, build hash, permission state, raw counts, complete logs,
failures verbatim and sanitized screenshots. On failure: preserve
artifacts, stop the affected release gate, reproduce once on unchanged
state, file a precise source/test reference, and never edit expected
results post hoc to force a pass. Re-run after a fix as a new run; retain
both failures and retests.

## 7. Release acceptance review

Review `RELEASE_ACCEPTANCE_MATRIX.md` row by row. Release only when every
critical gate for every advertised capability is PASS with evidence, or
remove/degrade the capability and repeat affected tests. Any NOT
EXECUTED/NOT MEASURED/FAILED critical gate blocks release. Code presence,
unit test preparation, synthetic design, or a passing build is not
physical-device proof. No phase 11+ visual redesign is part of this plan.

## Phase 14 Security, Privacy & Play Addendum — Prepared, Not Executed

This additive section preserves all earlier phase-specific procedures and evidence ledgers above. It does not authorize builds, analysis, tests, devices, CI, benchmarks or Play submission.

| Gate | Future procedure | Current status |
|---|---|---|
| Permission/runtime matrix | API 24–36 category-separated grants, denial, selected access, revocation and lifecycle | Source reviewed; no runtime evidence |
| Merged manifest & dependencies | Inspect release merged manifest, transitive SDKs, permissions/components/network and native libraries | Not resolved/built |
| URI/bridge authorization | Hostile arbitrary URI/path, exact restoration-ledger matching, open/share grants and revocation | Source gate observed; runtime test outstanding |
| Restoration safety | Collisions, hard-link-unsupported legacy storage, full storage, cancellation, provider failure, no original mutation | API 24–28 unsupported-filesystem fallback remains blocked |
| SAF destination | User picker lifecycle, collision/no-overwrite, write-close-readback, ownership, interruption/revocation | Not implemented |
| Journal durability | AtomicFile rollback, corrupt/partial record, crash/power loss, concurrency and backup/transfer | Source rules added; execution outstanding |
| ZIP64 and hostile archives | Dedicated ZIP64 fixture plus malformed extras, duplicate names, overflow, encryption, traversal and expansion limits | ZIP64 parser code seen; behavior unverified |
| Accessibility | Assistant continuation text/action separately available via TalkBack, keyboard and large text | Explicit-child semantics source change; untested |
| Installed version | Compare Settings name/code against PackageManager artifact metadata | Source MethodChannel added; untested |
| Privacy/Play | Resolve SDK data flows, owner privacy policy, Data Safety, permission declaration, listing/asset review | Drafts only; no submission |
| ABI/16 KB/release | Signed artifact contents, ABI delivery, ELF alignment, runtime on 16 KB devices | Not built or verified |

Detailed new material: `SECURITY_AND_PRIVACY_AUDIT.md`, `GOOGLE_PLAY_COMPLIANCE_CHECKLIST.md`, `GOOGLE_PLAY_PERMISSION_DECLARATION_DRAFT.md`, `GOOGLE_PLAY_DATA_SAFETY_DRAFT.md`, `PRIVACY_POLICY_DRAFT.md`, `RELEASE_CONFIGURATION_AUDIT.md`, and `ASSET_LICENSE_AUDIT.md`. The release remains blocked by legacy destination compatibility, absent SAF destination lifecycle, debug signing configuration, unverified journal durability/dependencies/merged manifest/16 KB artifacts, and owner/legal/policy input.
