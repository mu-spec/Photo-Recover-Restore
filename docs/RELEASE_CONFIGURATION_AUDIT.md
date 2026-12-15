# Release Configuration Audit — Source Only

**No release build was made.** Source configuration is not artifact verification.

## Observed settings

| Setting | Source observation | State |
|---|---|---|
| Namespace / application ID | `app.photorecovery.photo_recovery` | Confirmed in Gradle source; ownership/Play registration not checked |
| minSdk | 24 | Source only |
| compileSdk / targetSdk | 36 / 36 | Source only; recheck current Play effective date |
| ABI filters | `arm64-v8a`, `x86_64` | Source only; artifact contents unchecked |
| Version source | Flutter Gradle `versionCode` / `versionName`; pubspec says `1.0.0+1` | Source only; Settings now reads installed PackageInfo |
| Native packaging | `useLegacyPackaging = false`, comment references 16 KB alignment | Not a 16 KB proof |
| Release signing | Release build currently selects debug signing config | **Must replace with owner-controlled release signing before publishing** |
| Permissions | Main source manifest lists media/legacy storage permissions; debug/profile declare `INTERNET` | Merged release manifest not inspected |
| Backups | Explicit full-backup and data-extraction exclusion for `restore_journal.jsonl` | Device behavior not verified |

## Required artifact gate (separately authorized)

1. Ensure release signing is configured outside repository secrets; protect key material. Do not commit or ask for passwords in chat.
2. Generate only the authorized release artifact. Record toolchain, source commit, flavor, version code/name and SHA-256.
3. Inspect AAB/APK manifest, merged permissions/components/queries, target/min APIs, signing certificate, ABIs and native libraries.
4. Verify every native library's ELF load segment alignment and system compatibility on 16 KB page devices. Test actual artifact, not Gradle comments.
5. Verify dependencies, SBOM/provenance/license inventory, release network behavior and absence of debug-only permissions/tools.
6. Confirm install/upgrade/version-code behavior, app data/backup/transfer exclusions and ABI delivery through Play's generated APKs.

## Release blockers

- Debug signing configuration remains in the release block.
- Safe API 24–28 restoration on hard-link-unsupported filesystems has no implemented fallback.
- SAF destination create/write/rename/collision/interruption flow is absent.
- Dependency-resolved and merged-manifest audits are absent.
- 16 KB native compatibility, signed artifact and Play delivery are not verified.
- Policy forms, privacy URL, asset rights and owner listing details remain outstanding.

No APK/AAB or build artifacts were created during Phase 14. No claim of release readiness is made.
