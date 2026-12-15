# Phase 14 — Production Security, Android Compatibility, Privacy & Play Compliance

**Status: source work and audit drafts prepared; release approval NOT granted.**
**Baseline:** Phase 13 follow-up `8947a74a3c09784b76df0241e6f4a4ec960a6b5e`, with Phase 13 implementation `1c7f5f71cfd9c0ceeb4c1771c6da7bc20d156339` in ancestry. Phase 14 is committed separately and locally after that baseline.

## Scope and preserved constraints

Retain the existing Flutter/Kotlin architecture, application ID `app.photorecovery.photo_recovery`, min API 24, source-configured compile/target API 36, ABI filters `arm64-v8a` and `x86_64`, offline/no-account product direction, recovery evidence rules, verified restoration and user-initiated controls. No root, Shizuku, hidden API, unrestricted storage, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, analytics, ads, accounts, cloud processing, arbitrary extraction/execution, or recovery guarantees were added.

## Source changes prepared

- Added explicit Android Auto Backup and device-transfer exclusion rules for `files/restore_journal.jsonl`, whose content includes installation-local transaction state/locators. The manifest references both legacy full-backup rules and Android 12+ data-extraction rules. This is a source change; actual device/OS backup behavior has not been exercised.
- Added an app-info MethodChannel read of `PackageInfo.versionName` and version code, and a Settings row displaying the installed package's values instead of a hardcoded marketing version. Handler is detached during Flutter engine cleanup. Not compiled or runtime verified.
- Made guidance-card child semantics explicit so recommendation text and its action button remain independently exposed to accessibility services. Not accessibility-tested.
- Prepared the eleven Phase 14 policy/security/release documents listed below.

## Findings and unresolved blockers

1. **Legacy API 24–28 output:** the current publication primitive remains atomic hard-link-only. Unsupported filesystems fail closed. `WRITE_EXTERNAL_STORAGE` is manifest-declared through API 28 but the inspected PermissionManager does not request it in the category permission list; the exposed `hasLegacyWriteAccess()` had no searched call site. Actual grant behavior is unverified. No safe SAF destination selection/write/publish lifecycle was implemented; do not claim general legacy restoration works on FAT/exFAT or other unsupported filesystems. A no-overwrite SAF flow needs design, consent/result lifecycle, source/destination revalidation, collision handling and interruption reconciliation before release.
2. **SAF:** current manager persists user-authorized tree grants for reading. This is not a restoration destination implementation. Provider create/rename/collision and partial-write semantics cannot be assumed uniform.
3. **Journal reliability:** Android `AtomicFile`/JSON-lines and reconciliation are present in source, but power-loss, corruption, rollback, storage removal, concurrent ownership and interruption failure-injection evidence is outstanding. Journal retention/backup behavior is not runtime verified.
4. **ZIP64/multi-disk:** inspected parser source contains ZIP64 locator/EOCD and extra-field handling. Added prepared in-memory ZIP64 and classic multi-disk rejection regression cases, and source now explicitly rejects multi-disk EOCD/ZIP64 locator metadata. Neither test was executed; ZIP64 behavior remains **unverified** until the authorized test stage. Correct historic claims conservatively.
5. **App metadata/accessibility:** package-derived version path and child semantics are source-only changes. Flutter/Android runtime, TalkBack and font/display scaling have not been tested.
6. **Permissions/manifest:** source manifest declares media permissions (including broad images/video/audio), legacy external-storage permissions with API caps, and no production-manifest `INTERNET` line in the inspected main manifest. Debug/profile manifests separately declare `INTERNET`. Dependency-merged release manifest, target-policy acceptance and runtime permission behavior remain unverified.
7. **Dependencies/native artifacts:** `pubspec.yaml` lists Flutter and `material_ui`; Gradle declares coroutines and DocumentFile. No resolved/transitive dependency graph, SBOM, merged manifest, AAB/APK, ELF alignment, or 16 KB page-size test was produced.
8. **Google Play:** all policy forms/listing drafts require owner review and current-policy revalidation. No legal identity, hosted privacy URL, asset rights clearance, Play approval, Data Safety accuracy, or release readiness is asserted.

## Mandatory non-execution record

No Flutter analysis/tests, Kotlin tests, Gradle compile, APK/AAB build, emulator/device, CI, benchmark, artifact inspection, or Play submission was performed. No intermediate owner execution was requested. Source correctness and compliance are not established by this report.

## Deliverables

- `docs/SECURITY_AND_PRIVACY_AUDIT.md`
- `docs/GOOGLE_PLAY_COMPLIANCE_CHECKLIST.md`
- `docs/GOOGLE_PLAY_PERMISSION_DECLARATION_DRAFT.md`
- `docs/GOOGLE_PLAY_DATA_SAFETY_DRAFT.md`
- `docs/PRIVACY_POLICY_DRAFT.md`
- `docs/RELEASE_CONFIGURATION_AUDIT.md`
- `docs/ASSET_LICENSE_AUDIT.md`
- `docs/FINAL_CONSOLIDATED_VERIFICATION_PLAN.md`
- `docs/RELEASE_ACCEPTANCE_MATRIX.md`
- updated `docs/MILESTONE_1_VERIFICATION_PLAN.md`

## Exit statement

Phase 14 source and documentation work is bounded by unresolved release-critical checks. Stop after the Phase 14 local commit. Do not start Phase 15, execute prohibited checks, sync remotely, submit Play forms, or state “compliant,” “verified,” “approved,” or “release-ready” without the required evidence and owner decisions.
