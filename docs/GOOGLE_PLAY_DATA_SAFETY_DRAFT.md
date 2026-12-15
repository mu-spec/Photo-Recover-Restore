# Google Play Data Safety — Conditional Draft

**Do not copy into Play Console until a release-specific data-flow and SDK audit is complete.** This draft is not legal advice, verified fact, or a completed declaration. App and SDK behaviors must both be represented accurately.

## Provisional product understanding

The product is designed to run scans, validation, preview and restoration locally on user-authorized Android content. It has no intended account, advertising, analytics, cloud processing, or automatic diagnostic upload. These are source/product assertions, not verified release behavior. Main source manifest lacks `INTERNET`, while debug/profile manifests declare it; dependencies and merged release manifest have not been audited.

## Candidate data categories requiring confirmation

| Candidate data | Why processed | Provisional handling | Form decision required |
|---|---|---|---|
| Photos, videos, audio, documents/archives user authorizes | Scan, validate, preview, restore | Local processing intended; user-selected/public destination output | Confirm if collected or shared under current Play definitions; account for any SDK behavior |
| File names, URIs/paths, size/time, hashes, format/provenance and scan/restore records | Indexing, integrity checks, recovery outcomes | Local processing; restore transaction journal in app-private files; journal now explicitly excluded from cloud backup/device transfer | Verify no logs/diagnostics/backup/transfer expose these; determine retention accurately |
| User-generated files produced by restore | User-requested copy/publication | Written to Android-selected/public destination by source implementation | Clarify disclosures; verify no overwrite and retention |
| App version | Settings display, read from PackageManager | Not transmitted by new source path | Verify runtime only |
| Identifiers, location, contacts, account data | No intended feature | None intended | Recheck all SDKs/artifact before declaring none |

## Conditional no-collection hypothesis

A “no data collected / no data shared” declaration may be appropriate only if the final release and every included SDK do not transmit covered user data off-device and no applicable exceptions require a different answer. Local processing may still require accurate privacy disclosures and Play policy review. Do not select answers based solely on the manifest or absence of a backend.

## Required pre-submission evidence

1. Exact resolved dependency graph, release merged manifest, source/network search, SDK behavior and native library inventory.
2. Runtime network observation on release build under relevant flows (only after authorized Phase 15); verify no analytics/crash/diagnostic traffic.
3. Storage/backup/device-transfer verification and retention/deletion model.
4. Owner and privacy/legal review of definitions, security answers, sharing, ephemeral processing, deletion and policy URL.
5. Recheck Play Data Safety form guidance and account-specific Console questions at submission time.

**State:** no Data Safety form has been filled or submitted; accuracy and compliance are unverified.
