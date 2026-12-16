# Release Configuration Audit — Source Only

**No release build was made.** Source configuration is not artifact verification.

## Observed settings

| Setting | Source observation | State |
|---|---|---|
| Namespace / application ID | `app.photorecovery.photo_recovery` | Source only; ownership/Play registration not checked |
| minSdk | 24 | Source only |
| compileSdk / targetSdk | 36 / 36 | Source only; recheck current Play effective date |
| ABI filters | `arm64-v8a`, `x86_64` | Source only; artifact contents unchecked |
| Version source | Flutter Gradle `versionCode` / `versionName`; pubspec says `1.0.0+1` | Source only; Settings reads installed PackageInfo by source |
| Native packaging | `useLegacyPackaging = false` | Not a 16 KB proof |
| Release signing | Debug signing assignment removed; no owner release signing config supplied | **Release blocker; never distribute unsigned/debug-signed output** |
| Permissions | Main source manifest has media/read permissions; no legacy write permission; debug/profile declare `INTERNET` | Merged release manifest not inspected |
| Backups | `allowBackup=false`, full-domain legacy exclusions, Android 12+ cloud/device-transfer exclusions | Device/OS behavior not verified |
| Dependencies | Direct Gradle coroutines/DocumentFile and pubspec sources inspected only | No resolved graph, SBOM, SDK data-flow or license report |

## Required artifact gate (separately authorized)

1. Owner configures a dedicated release signing setup outside repository secrets and protects the key material. Do not commit secrets or share credentials in chat.
2. Generate only an explicitly authorized release artifact. Record toolchain, source commit, flavor, version code/name and SHA-256.
3. Inspect AAB/APK manifest, merged permissions/components/queries, target/min APIs, signing certificate, ABIs and native libraries.
4. Verify every native library's ELF load-segment alignment and system compatibility on 16 KB page devices. Test the actual artifact, not Gradle comments.
5. Verify dependencies, SBOM/provenance/license inventory, release network behavior and absence of debug-only permissions/tools.
6. Confirm install/upgrade/version-code behavior, app data/backup/transfer exclusions and ABI delivery through Play-generated APKs.

## Release blockers

- No owner-managed release signing configuration is present; debug signing is no longer assigned, but an unsigned artifact is not distributable.
- API 24–28 SAF destination behavior is limited to the local external-storage provider and has not been compiled or tested. Atomic collision guarantees and the provider-create/URI-journal interruption gap remain blockers.
- SAF picker lifecycle, persisted-grant revocation, cancellation/restart, batch behavior, secure Open/Share, and complete readback have no end-to-end evidence.
- Dependency-resolved and merged-manifest audits are absent.
- 16 KB native compatibility, signed artifact and Play delivery are not verified.
- Privacy URL, Data Safety, permission declaration, asset rights and owner listing details remain outstanding.

No APK/AAB or build artifacts were created during this correction. No claim of release readiness is made.
