# Phase 14 — Mandatory Final Implementation Corrections & Release Readiness

**Status: source corrections prepared; release readiness is BLOCKED.**
**Phase 14 baseline implementation commit:** `97b10510f68c63dc25c9355b4ed84c6abc6268a0`.
**Separate local correction commits:** `88b68bc` (`Complete Phase 14 SAF restore corrections`) and follow-up `e2aa3d9` (`Preserve interrupted SAF restore documents`); ledger/report synchronization is in `08df207`. All are local on `main`; no remote sync was attempted. The correction commits have not been compiled or tested. This report describes source inspection only and is not execution evidence.

## Scope and preserved constraints

Retain the Flutter/Kotlin architecture, application ID `app.photorecovery.photo_recovery`, min API 24, configured compile/target API 36, ABI filters `arm64-v8a` and `x86_64`, offline/no-account direction, evidence rules, verified restoration, and user-initiated controls. No root, Shizuku, hidden API, unrestricted storage, `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, analytics, ads, account, automatic cloud destination, arbitrary extraction/execution, or recovery guarantee was added.

No Phase 15 work is started. No intermediate owner testing is requested. The prohibited execution list below remains binding.

## Source implementation prepared

- **API 24–28 SAF destination path:** a restore request uses `ACTION_OPEN_DOCUMENT_TREE` only when restoration reaches a verified-copy destination, requests read/write/persistable grant flags, accepts only the system external-storage DocumentsProvider, persists user-selected tree ownership in the journal, and may reuse a still-persisted prior user grant. Writes stream to provider output; each created URI is journaled, re-read, length/SHA-256 verified, and reported with its provider-confirmed name and URI. SAF creates the selected final display name before writing, so partial output can be visible until verification. Cancellation, lost picker state, and the unknown-create window have explicit source handling. No legacy storage permission is needed for scanning or SAF. This is deliberately not claimed to work with cloud, arbitrary, or untrusted providers.
- **Collision and interruption boundary:** local provider selection, free-name preflight, `createDocument`, exact returned URI/parent validation, and no rename are implemented in source. They reduce risk but do **not** constitute executed proof of atomic no-replace semantics. SAF creates the chosen final display name before bytes are written, so a partial document may be visible until verification. There remains an unresolvable process-death window after a provider creates a child and before its returned URI is durably journaled. The app retains that transaction and never searches/deletes by filename; after process death it also conservatively retains incomplete or changed SAF documents because the chosen final name was visible from creation. This can leave an orphan/partial file and block another restore of that candidate pending a safe review/resolution path. Do not claim arbitrary-provider or universal collision safety.
- **Journal and backup:** the app-private journal uses `AtomicFile`, sync, strict decoding and durable readback for file storage; a durable PUBLISHING intent separates verified-but-unpublished cleanup from uncertain/already-published outputs, which reconciliation preserves rather than deletes. Backup is disabled and root/files/database/shared-preference/external domains are excluded in legacy and Android 12+ cloud/device-transfer rules, covering AtomicFile companions within those domains. These are source-level measures, not OS backup, power-loss or device verification.
- **Bridge and UI:** Pigeon v13 carries provider-confirmed `savedFileName`; native restore, Dart service/controller, and UI expose actual name/URI and user-triggered Open/Share. Bridge IDs and page/preview/restore request sizes are bounded. Open/Share resolve only an exact successful-ledger or completed-journal locator on supported provider authorities, require a content URI and known MIME, and grant read access to a single VIEW/SEND intent/chooser. Share includes ClipData. A separate continuation action remains reachable under a higher-priority assistant recommendation when an explicit continuation checkpoint exists.
- **Legacy write permission:** no `WRITE_EXTERNAL_STORAGE` declaration/request/check remains. Current API 24–28 output is SAF, not direct legacy filesystem writing. No write permission is requested on newer APIs or for scan/SAF.
- **ZIP and dependencies:** valid ZIP64 and malformed/multi-disk regression fixtures are prepared at source level. Release configuration no longer signs a release build with the debug key; owner-controlled release signing is intentionally absent. Source still configures API 36, min API 24, arm64-v8a/x86_64, and uncompressed native libraries. A dependency/license/SBOM, merged-manifest, ELF alignment or 16 KB check has not been produced.
- **Assets and claims:** source inventory records the locally composed hero artwork and the original-mark/launcher resource provenance notes. Those notes are not independent provenance evidence or legal clearance. Privacy and Play drafts remain drafts; no owner identity, legal contact, hosted privacy URL, asset permission, Data Safety accuracy, or Play approval is invented or asserted.

## Prepared regression coverage (not executed)

Existing tests are preserved. The final verification plan now enumerates concrete cases for journal durability/failure/readback and ownership/reconciliation; API 24–28 picker and permission lifecycle; SAF transaction cancellation, collision and interruption; completed-locator and provider-authority boundaries; bridge input validation; Open/Share intent grants; continuation reachability; backup companions; and valid/malformed ZIP64. Source test additions in this correction cover resolver authority/query restrictions, interrupted picker/create reconciliation, publication-intent preservation, and malformed ZIP64 locator/EOCD and multi-disk fixtures. These tests are prepared but unrun. Platform-specific SAF/permission, Activity Result, Open/Share grant, Android AtomicFile/backup and UI-accessibility cases still need executable platform harnesses and evidence; the written scenarios do not count as passing tests.

## Readiness matrix

| Area | Source implementation | Incomplete / unsupported | Execution verification | Owner approval or input |
|---|---|---|---|---|
| API 24–28 restore destination | Restricted local SAF tree picker, persisted grant, streaming output and verification source | Provider collision guarantees and the create-return/journal interruption window; non-local providers rejected | None: no compile, tests, API 24–28 device/provider tests | Owner must accept the restricted provider support and decide how unresolved create-window records are surfaced/resolved |
| API 29+ restore | Existing MediaStore pending-row pipeline; actual provider name carried through | Platform/provider behavior and all failure windows remain unverified | None | Release acceptance after permitted verification |
| Bridge/controller/UI | Contract v13, restore path, actual output name, Open/Share and continuation action source | Lifecycle/rotation, authorization, accessibility and cancellation end-to-end not verified | None | Owner review of customer-facing wording/flow |
| Journal/privacy | AtomicFile readback source; backup disabled and explicit exclusions | No failure injection, power-loss, OS backup/device-transfer or restart test | None | Owner privacy/retention review |
| ZIP64 | Parser and valid/malformed fixtures | ZIP64 not runtime-verified; multi-disk unsupported/rejected | None | No owner approval substitutes for test evidence |
| Release configuration | API/ABI/package settings source; debug-key release signing removed | Dedicated release signing, dependency/SBOM, merged manifest and native 16 KB artifact evidence absent | No Gradle/build/artifact check | Owner supplies signing setup and release decisions locally; do not send signing credentials here |
| Privacy, Play and assets | Draft materials and provenance inventory | No legal/asset clearance, hosted privacy URL, accurate owner Data Safety confirmation, or Play acceptance | None | Owner/legal review and current policy confirmation required |

## Release-critical blockers

1. No compile, analysis, unit test, build, merged-manifest, dependency, artifact, 16 KB, runtime, device, CI, benchmark or Play evidence exists for the current correction tree.
2. SAF API 24–28 collision semantics are restricted to the local system external-storage provider but are not demonstrated atomically by source-level inspection alone. A process death between provider creation and URI journaling can leave an unowned-by-URI child. The app deliberately does not guess or delete it; the unresolved transaction can prevent another restore of that candidate.
3. Activity-result picker behavior, persisted-grant lifecycle/revocation, batch creation, cancellation/restart handling, actual filename/URI output and secure Open/Share have not been exercised end-to-end.
4. Journal readback, `AtomicFile` companion recovery, corruption, storage loss, backup exclusion behavior and concurrent/interrupted operations are unverified on Android.
5. No production release signing configuration is present. Do not distribute a debug-signed or unsigned artifact.
6. Merged release manifest, resolved/transitive dependency and SDK behavior, native-library inventory, ABI contents, and 16 KB page-size compatibility are unknown.
7. Owner inputs remain outstanding: legal entity/contact, public privacy-policy URL, Data Safety and permission declarations, release signing, and independent asset/license provenance and clearance. Draft documents do not establish compliance or approval.
8. Non-local/cloud SAF destinations, generic backup recovery, multi-disk ZIP, RAR/7z, unsupported/encrypted formats and unimplemented source classes remain unsupported; no universal recovery claim is allowed.

## Mandatory non-execution record

No Flutter analysis/tests, Dart tests, Kotlin tests, Gradle compilation, APK/AAB build, emulator, physical-device check, CI, benchmark, artifact inspection, or Google Play submission was performed. Pigeon regeneration and source-level inspection are permitted; generated bindings were regenerated with the project's compatible bundled Dart SDK. No intermediate owner test was requested. Source implementation is not proof of compilation, runtime behavior, safety, privacy-policy accuracy, legal clearance, Play acceptance, or release readiness.

## Related deliverables

- `docs/SECURITY_AND_PRIVACY_AUDIT.md`
- `docs/GOOGLE_PLAY_COMPLIANCE_CHECKLIST.md`
- `docs/GOOGLE_PLAY_PERMISSION_DECLARATION_DRAFT.md`
- `docs/GOOGLE_PLAY_DATA_SAFETY_DRAFT.md`
- `docs/PRIVACY_POLICY_DRAFT.md`
- `docs/RELEASE_CONFIGURATION_AUDIT.md`
- `docs/ASSET_LICENSE_AUDIT.md`
- `docs/FINAL_CONSOLIDATED_VERIFICATION_PLAN.md`
- `docs/RELEASE_ACCEPTANCE_MATRIX.md`
- `docs/MILESTONE_1_VERIFICATION_PLAN.md` (permanent verification ledger)

## Exit statement

Phase 14 source corrections only. All required execution checks and owner decisions remain outstanding as specified above. Preserve the local correction commit, do not sync remotely, do not submit Play forms, and do not start Phase 15.
