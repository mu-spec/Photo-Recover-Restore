# Security & Privacy Audit — Phase 14

**Evidence class:** source inspection and design review only. No merged manifest, resolved dependency graph, binary, runtime or device evidence. Findings below are not a penetration test or legal review.

## Product threat model

Protected interests: original user files, exact restoration authorization, integrity of restored bytes, user-selected scope, private URI/path data, and truthful reporting. Threats include malicious/corrupt media and ZIP input, provider behavior, permission revocation, stale source data, destination collisions, process death, backup/transfer of local locators, and misleading UI/disclosures.

## Permission and access review

The inspected main manifest declares `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `READ_MEDIA_VISUAL_USER_SELECTED`, and `READ_EXTERNAL_STORAGE` capped at API 32, plus `WRITE_EXTERNAL_STORAGE` capped at API 28. There is no `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, accessibility-service permission, location, or main-manifest `INTERNET` declaration in the inspected source. Debug/profile manifests separately declare `INTERNET`; release merge must be inspected. The PermissionManager maps photo/video/audio independently, requests from user-initiated category operations, recomputes OS grants and represents selected access. This source mapping is not proof that Play accepts the selected permissions or that OS dialogs behave as expected on API 24–36. Audit runtime denial, partial grant, revocation, repeated request and lifecycle-result paths.

SAF tree grants are user-selected and persisted for scan access. They are not a restore destination. Do not expand to protected app-private, Android/data, Android/obb, Secure Folder, cross-profile, or arbitrary paths.

## URI, path, bridge and restored-file authorization

Inspected `RestoredAccessResolver` rejects non-`content://` locators and resolves only exact locator matches in the coordinator ledger or COMPLETED journal records. Open/share bridge methods require that record and issue temporary URI read grants. This is a strong source-level boundary; still verify exported components, intent flags, provider exposure, URI permission scope, stale/revoked grants, and malicious caller behavior in a built artifact/runtime. Never accept user-supplied path/URI as a substitute for the restoration ledger.

Path handling in legacy writer uses deterministic private staging names and validated final names. Legacy publication uses `Os.link` with no-replace semantics and fails closed if unsupported; no unsafe rename fallback was found. `WRITE_EXTERNAL_STORAGE` is declared only through API 28, but the inspected PermissionManager does not request it in its category permission list; `hasLegacyWriteAccess()` is exposed but no call site was found in the searched source. Whether legacy writes are granted implicitly for the relevant OS/target combinations is unverified and is an additional API 24–28 restore gate. This creates compatibility blockers, not a justification to use overwrite-prone moves. Preserve originals and no-overwrite behavior.

## Restore transaction and interruption

The journal is app-private at `filesDir/restore_journal.jsonl`; source uses `AtomicFile` and bounded terminal retention, retaining nonterminal records. Reconciliation acts on journal-owned exact locators, rehashes VERIFIED outputs and retains failures for retry. Audit/failure-inject: journal persist failure, power loss at every state transition, duplicate transaction IDs, corrupt/partial JSON lines, cancellation during writes, revoked provider grants, volume removal, cleanup failure and concurrent restore requests. No unsafe cleanup or assumption that an unresolved transaction succeeded.

Phase 14 adds explicit cloud-backup and device-transfer exclusions for the journal. This is not evidence that all eligible Android backup/transfer implementations honor the expected policy on every OS/OEM; verify on API 24–36 and confirm no other app-private state contains user content or sensitive locators.

## Untrusted file formats and previews

ZIP reader source is bounded by tail/central-directory/entry/expanded-byte limits, validates central/local metadata, encryption flags, CRC and expansion, and never extracts entry names to filesystem paths. ZIP64 parsing code exists; Phase 14 adds an in-memory ZIP64 regression fixture and classic multi-disk rejection case, and the parser now rejects multi-disk classic/ZIP64 metadata. These prepared tests were not run, so ZIP64 behavior remains unverified. No archive extraction/execution is authorized. Preview generation must remain bounded, content-derived, and reject malformed/oversized data; review decoders and image/PDF/document parser dependencies for decompression and memory exhaustion. Test truncated, duplicate-name, path-traversal, symlink-like names, overflow, encrypted, ZIP64, bomb and malformed media fixtures without executing tests in this phase.

## Dependency and network review

Source lists `material_ui` at the pubspec level; Gradle lists Kotlin coroutines Android and AndroidX DocumentFile, plus test libraries. Lockfile is untracked in the workspace and no dependency resolution/inspection was run. Review exact direct/transitive versions, licenses, repository provenance, release manifest contributions, native `.so` inventory, update policy, vulnerabilities and 16 KB alignment before publishing. No claim that release has no network capability until merged manifest and all transitive components are inspected. Runtime offline behavior should be verified separately.

## Source-level changes in Phase 14

- Journal excluded from legacy Auto Backup and Android 12+ cloud/device-transfer rules.
- Settings retrieves package version name/code through a native package-info channel, detaching handler on engine cleanup.
- Guidance card uses explicit child semantics to preserve accessible action controls.

These changes were not compiled or executed. Reassess MethodChannel lifecycle across engine recreation and accessibility node behavior.

## Privacy data map — provisional

| Data | Purpose/location | Network/retention position | Evidence gap |
|---|---|---|---|
| Media/document bytes user authorizes | Local scan, validate, preview, verified restore | App says on-device; no account/cloud feature intended | Runtime/merged dependency audit |
| URI, path, metadata, hashes, scan/restore state | Local processing/journal and session state | Journal is now explicitly excluded from backup rules; terminal journal bounded in source | Verify all storage locations, backup/device transfer |
| Permission grants and SAF URI grants | OS permission/persisted user consent | Revoke through Android/Settings; no broader access implied | Device behavior |
| Crash/analytics/ads identifiers | No such feature intentionally present | No collection claim is conditional pending SDK audit | Resolved SDK/Data Safety review |
| App version metadata | PackageManager, displayed in Settings | Not transmitted by new channel | Runtime confirmation |

## High-priority actions

1. Resolve legacy no-overwrite destination path safely (e.g. deliberate SAF `ACTION_CREATE_DOCUMENT` lifecycle with no overwrite, durable ownership and revalidation) or obtain approved scope reduction; do not claim API 24–28 restoration coverage otherwise.
2. Complete package/dependency/license/SBOM and merged-manifest review without indiscriminate upgrades.
3. Prepare and later execute the full API 24–36, permission denial, URI security, journal interruption, malicious input, accessibility and 16 KB artifact matrix under separately authorized verification.
4. Obtain owner-approved Data Safety facts, permission declaration, policy URL/legal operator details through secure owner process—not chat.
