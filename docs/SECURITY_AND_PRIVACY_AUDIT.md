# Security & Privacy Audit — Phase 14

**Evidence class:** source inspection and design review only. No merged manifest, resolved dependency graph, binary, runtime or device evidence. Findings below are not a penetration test or legal review.

## Product threat model

Protected interests: original user files, exact restoration authorization, integrity of restored bytes, user-selected scope, private URI/path data, and truthful reporting. Threats include malicious/corrupt media and ZIP input, provider behavior, permission revocation, stale source data, destination collisions, process death, backup/transfer of local locators, and misleading UI/disclosures.

## Permission and access review

The inspected main manifest declares `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`, `READ_MEDIA_VISUAL_USER_SELECTED`, and `READ_EXTERNAL_STORAGE` capped at API 32. The `WRITE_EXTERNAL_STORAGE` declaration was removed because no direct legacy-write restoration operation is supported in this source; API 24–28 verified-copy restoration now attempts only the restricted user-authorized SAF path. There is no `MANAGE_EXTERNAL_STORAGE`, `QUERY_ALL_PACKAGES`, accessibility-service permission, location, or main-manifest `INTERNET` declaration in the inspected source. Debug/profile manifests separately declare `INTERNET`; release merge must be inspected. The PermissionManager maps photo/video/audio independently, requests from user-initiated category operations, recomputes OS grants and represents selected access. This source mapping is not proof that Play accepts the selected permissions or that OS dialogs behave as expected on API 24–36. Audit runtime denial, partial grant, revocation, repeated request and lifecycle-result paths.

SAF tree grants for scanning remain separate from the restore-destination picker. API 24–28 restore source accepts only the system local external-storage provider; it rejects cloud, arbitrary and untrusted provider authorities. Do not expand to protected app-private, Android/data, Android/obb, Secure Folder, cross-profile, or arbitrary paths.

## URI, path, bridge and restored-file authorization

Inspected `RestoredAccessResolver` rejects oversized, non-content, query/fragment-bearing or unsupported-authority locators and resolves only exact locator matches in the coordinator ledger or COMPLETED journal records. Open/share bridge methods require that record, a concrete MIME type, and issue temporary URI read grants via the user-selected VIEW/SEND intent (ClipData included for sharing). This is a source-level boundary only; verify exported components, intent flags, provider exposure, URI grant scope, stale/revoked grants, and malicious callers in a built artifact/runtime. Never accept a user-supplied path/URI as a substitute for the restoration ledger.

The API 24–28 restoration destination source now uses a user-selected SAF tree from the local system external-storage provider only; it rejects other authorities, persists the grant, streams to a created document, verifies the output and does not rename the document. The former direct legacy writer remains only in safe reconciliation of earlier transactions; no `WRITE_EXTERNAL_STORAGE` prompt or check remains. Provider-level atomic no-replace behavior is not established for all races, and a process death after provider creation but before the returned URI is journaled leaves an unresolved record. Such records are retained without name-based search/deletion and may block another restore. No API 24–28 runtime test was executed; this is still a release blocker, not a universal compatibility claim.

## Restore transaction and interruption

The journal is app-private at `filesDir/restore_journal.jsonl`; source uses `AtomicFile`, sync/readback, bounded terminal retention, and retains nonterminal records. A durable PUBLISHING intent now precedes the provider publication call; reconciliation rehashes exact locators and does not delete records that may already be public. SAF documents are visible under their final name from creation, so interrupted WRITING/VERIFIED SAF records are also retained rather than deleted after process death. AWAITING_DESTINATION can be safely cancelled after restart because no child creation started; CREATING_DESTINATION remains unresolved without filename guessing. Audit/failure-inject journal persist/readback failure, power loss at every state transition, duplicate transaction IDs, corrupt/partial JSON lines, cancellation during writes, revoked provider grants, volume removal, cleanup failure and concurrent restore requests. No such Android failure-injection or power-loss test was executed.

Manifest disables backup and Phase 14 adds full-domain exclusions for root/files/database/shared-preferences/external storage in legacy backup and Android 12+ cloud/device-transfer rules. This covers the journal and AtomicFile companions plus future private files. This is not evidence that all eligible Android backup/transfer implementations honor the expected policy on every OS/OEM; verify on API 24–36 and confirm no other persisted state contains user content or sensitive locators.

## Untrusted file formats and previews

ZIP reader source is bounded by tail/central-directory/entry/expanded-byte limits, validates central/local metadata, encryption flags, CRC and expansion, and never extracts entry names to filesystem paths. ZIP64 parsing code exists; tests include a valid in-memory ZIP64 fixture, malformed ZIP64 locator disk counts, nonzero ZIP64 EOCD disk numbers and classic multi-disk rejection. None were executed, so ZIP64 behavior remains unverified. No archive extraction/execution is authorized. Preview generation must remain bounded, content-derived, and reject malformed/oversized data; review decoders and image/PDF/document parser dependencies for decompression and memory exhaustion. Test truncated, duplicate-name, path-traversal, symlink-like names, overflow, encrypted, ZIP64, bomb and malformed media fixtures without executing tests in this phase.

## Dependency and network review

Source lists `material_ui` at the pubspec level; Gradle lists Kotlin coroutines Android and AndroidX DocumentFile, plus test libraries. Lockfile is untracked in the workspace and no dependency resolution/inspection was run. Review exact direct/transitive versions, licenses, repository provenance, release manifest contributions, native `.so` inventory, update policy, vulnerabilities and 16 KB alignment before publishing. No claim that release has no network capability until merged manifest and all transitive components are inspected. Runtime offline behavior should be verified separately.

## Source-level changes in Phase 14

- Backup disabled with full-domain exclusions for legacy Auto Backup and Android 12+ cloud/device-transfer rules.
- API 24–28 restore-only local SAF destination picker/writer and provider-confirmed filename/URI wiring; no legacy WRITE permission path.
- Durable PUBLISHING journal state and non-deleting reconciliation for uncertain/published output.
- Bounded bridge request inputs, restricted restored-URI authorization, concrete MIME checks and VIEW/SEND read-grant source.
- Settings retrieves package version name/code through a native package-info channel; continuation remains separately reachable beneath higher-priority guidance.

These changes were not compiled or executed. Reassess ActivityResult/MethodChannel lifecycle across engine recreation, provider grant behavior, bridge intent grants and accessibility node behavior.

## Privacy data map — provisional

| Data | Purpose/location | Network/retention position | Evidence gap |
|---|---|---|---|
| Media/document bytes user authorizes | Local scan, validate, preview, verified restore | App says on-device; no account/cloud feature intended | Runtime/merged dependency audit |
| URI, path, metadata, hashes, scan/restore state | Local processing/journal and session state | All app-private backup domains excluded in source; terminal journal bounded | Verify OS backup/device transfer and all storage locations |
| Permission grants and SAF URI grants | OS permission/persisted user consent | Revoke through Android/Settings; no broader access implied | Device behavior |
| Crash/analytics/ads identifiers | No such feature intentionally present | No collection claim is conditional pending SDK audit | Resolved SDK/Data Safety review |
| App version metadata | PackageManager, displayed in Settings | Not transmitted by new channel | Runtime confirmation |

## High-priority actions

1. Verify the restricted API 24–28 local SAF path on authorized Android providers, prove collision behavior and provide a customer-safe resolution for unresolved CREATING/PUBLISHING journal records; otherwise reduce the restoration claim. Do not claim arbitrary-provider or universal API 24–28 coverage.
2. Complete package/dependency/license/SBOM and merged-manifest review without indiscriminate upgrades.
3. Prepare and later execute the full API 24–36, permission denial, URI security, journal interruption, malicious input, accessibility and 16 KB artifact matrix under separately authorized verification.
4. Obtain owner-approved Data Safety facts, permission declaration, policy URL/legal operator details through secure owner process—not chat.
