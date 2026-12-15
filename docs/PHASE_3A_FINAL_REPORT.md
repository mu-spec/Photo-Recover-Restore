# Phase 3A Final Report — Multi-File Architecture Generalization

> **Status:** Implemented in source. **Execution-based verification DEFERRED —
> RESERVED FOR PROJECT OWNER** (owner-approved milestone workflow, 2026-12-14;
> GLOBAL_DEVELOPMENT_RULES rule 4A). No build, analysis, test, emulator, device
> or CI run was performed by the agent. Nothing in this report claims a passed
> check. Bridge code generation (Pigeon 30.0.4) and source-level inspection
> were performed, as permitted.
> **Baseline:** `532931923c298baa47c47b92fffd9df28aee1825` (approved docs);
> Phase 2 implementation preserved at `27040ad`.
> **Commit hash:** this report is committed as part of the Phase 3A commit
> (resolve with `git log -1 --format=%H` on `main`); local commit only, **not
> pushed** pending owner authorization.

---

## 1. Architecture generalization details

The Phase 1/2 skeleton (coordinator lifecycle, capability snapshots, volumes,
candidate store, classifier, restore/preview pipelines, Pigeon bridge) is
preserved and generalised behind the same contracts:

- **Sources:** new files `sources/MediaStoreTrashConfig.kt` (collection
  configurations) and category/scope fields on `SourceDescriptor`
  (`category`, `implemented`); registry filters by `ScanScope`
  (`authorisedFrom(snapshot, requestedIds, scope)`, `descriptorsForScope`).
- **Content validation:** new generic contract `ContentValidator` +
  `ContentValidationResult` and `ValidatorRegistry` (one validator per
  category; absence = honest unsupported) in `validation/ValidatorRegistry.kt`.
  The shipped photo validator is exposed via `ImageContentValidatorAdapter`
  as the first fully implemented validator; its supported set is exactly the
  audited Phase 2 set (JPEG/PNG/WebP/GIF/HEIF/AVIF).
- **Capability evaluation:** pure `CategoryAccessEvaluator`
  (`capability/CategoryAccessEvaluator.kt`) plus an `implemented` gate in
  `SourceCapabilityEvaluator` (unimplemented sources → UNSUPPORTED
  `source_not_implemented`, never executed).
- **Diagnostics:** per-category published/verified-deleted counts derived
  from the retained candidate store at termination (coordinator), surfaced
  on diagnostics + termination DTOs and in the diagnostics screen.
- **Scan orchestration:** `ScanRequest.scope` (ALL/PHOTO/VIDEO/AUDIO/
  DOCUMENT/OTHER) end-to-end (Dart → bridge → coordinator). A scope with no
  implemented source terminates FAILED with `scan_scope_unsupported` —
  never a fabricated successful scan. Unified ALL executes only registered,
  implemented, authorised sources (photo only in this build).

No fake or placeholder engines were registered: `RecoveryEngine` registers
exactly one source (Images trash) and one validator (photo adapter).

## 2. Preserved photo recovery functionality

Unchanged behaviourally: E1 query (`MATCH_ONLY`), independent `IS_TRASHED=1`
verification, expiry gate, streaming SHA-256 + header parse + sampled decode
validation, identical-active-copy flagging, consent un-trash restore with
pre/post hash verification, bounded previews, single-flight/cancellation/
terminal-state semantics, per-volume failure honesty. Candidate IDs for
photos remain `e1:<volumeId>:<mediaId>`. The photo UI flow is unchanged
(no new buttons; final multi-field interface evolves with real capability).

## 3. Candidate and category models

`RecoveryCandidate` gains (all meaningful-or-null, never fabricated):
`category` (default PHOTO), `fileFormat` (validated generic format,
category-consistency invariant enforced), `mimeType` (canonical for the
validated format only), `durationMs`, `pageCount`, `hashVerificationState`,
`previewAvailable`. New enums: `FileCategory` (PHOTO/VIDEO/AUDIO/DOCUMENT/
ARCHIVE/OTHER), `FileFormat` (32 values incl. future format identities),
`ScanScope`, `HashVerificationState`. `model/FileCategories.kt` holds the
format→category/MIME registry, photo-format mappings, scope inclusion
(OTHER scope = ARCHIVE+OTHER), and `CategoryEngines` (PHOTO implemented;
rest Phase 4A/5A). The photo source now stamps category/format/MIME/
VERIFIED-hash/preview-supported from its genuine validation result.

## 4. Validator and source contracts

- **Validator registry:** photo adapter registered in `RecoveryEngine`;
  `validatorFor(category/format)` returns null for unimplemented categories.
  Interfaces are ready for video (T-30), audio (T-31), document (T-32) and
  archive (T-33) validators in Phases 4A/5A.
- **MediaStore trash configs:** `IMAGES` (implemented), `VIDEO`/`AUDIO`
  (prepared, `implemented=false`). The source resolves its collection URI
  from config and uses generic `MediaColumns` columns; an unimplemented
  config refuses to scan (`collection_not_implemented`) as defence in depth.
  Only the photo engine is registered/operational in Phase 3A; video/audio
  recovery remains Phase 4A work. All Phase 2 safeguards listed in §2 are
  preserved verbatim in the shared pipeline.

## 5. Duplicate identity corrections (mandatory, FR-21)

- `MediaStoreTrashLogic.decidePublication` no longer takes a duplicate
  input and `REJECT_DUPLICATE_SHA256` is removed: identical bytes never
  reject a distinct trashed item.
- The source publishes every verified row, stamps the deterministic
  presentation key `sha256:<hash>` (`exactDuplicateGroupId`), and counts
  extra copies in the renamed counter `identicalContentExtraCopies`
  (presentation grouping only).
- `CandidateStore.add` gained identity-based suppression (exact
  session+candidateId replay ignored) while distinct identities — including
  identical-hash items — are always retained. Dart controller grouping
  (`groupIdenticalContent`, `identicalContentGroups`) is presentation-only;
  counts everywhere remain distinct-item counts.

## 6. Permission capability changes

Independent per-category states (`CategoryAccess`: status + reason +
`engineImplemented`) plus SAF-plane and removable-plane states on
`CapabilitySnapshot`, computed by `CategoryAccessEvaluator`:
PHOTO mirrors the existing photo access (AVAILABLE/LIMITED/DENIED/
UNSUPPORTED, engine implemented); VIDEO/AUDIO report UNSUPPORTED
(`*_engine_not_implemented`, permissions not yet declared or requested —
no new runtime requests, no manifest change, no
`MANAGE_EXTERNAL_STORAGE`); DOCUMENT/ARCHIVE/OTHER follow SAF-grant
readiness with `engineImplemented=false`. Photo permission behaviour is
unchanged; Play declaration readiness is unaffected (conditional approval
model of compat §4.2A stands).

## 7. Pigeon v3 implementation

Schema (`pigeons/recovery_api.dart`, `recoveryContractVersion = 3`)
regenerated with pinned Pigeon 30.0.4 on both sides together (Dart
`lib/bridge/recovery_api.g.dart`, Kotlin `.../bridge/RecoveryApi.g.kt`);
generated files were not hand-edited. Changes: `FileCategory`, `FileFormat`,
`ScanScope`, `HashVerificationState` enums; candidate category/format/MIME/
duration/pageCount/hash-state/preview fields; snapshot category/plane
access DTOs; request scope; per-category count DTOs; counter rename
`duplicateCandidates → identicalContentExtraCopies`. `DtoMapper` translates
all new enums exhaustively (never by ordinal); Dart domain mirrors with
exhaustive switches. Source-level checks performed: generated enum names
(e.g. `THREE_GP`, `SEVEN_ZIP`), DTO constructors, mapper coverage, residual
grep for old names (clean outside the schema changelog comment), and brace/
paren balance on every touched source file.

## 8. Regression tests prepared (none executed)

Kotlin: updated `MediaStoreTrashLogicTest` (duplicate rejection replaced by
publish-distinct-items + group-key assertions; other assertions preserved),
`DtoMapperTest` (v3 version, scope mapping, multi-file candidate mapping,
format exhaustiveness, category-access snapshot mapping),
`RecoveryCandidateTest` (defaults + category/format/duration/pageCount/MIME
invariants), `CandidateStoreTest` (identity suppression, identical-content
distinct retention), `RecoverySourceRegistryTest` (scope filtering),
`RecoveryCoordinatorTest` (unsupported scope, photo-scope isolation,
per-category distinct counts). New: `ValidatorRegistryTest`,
`CategoryAccessEvaluatorTest`, `MediaStoreTrashConfigTest`.
Dart: fixtures updated to v3 (DTO defaults, category-aware candidate
builder, renamed counter); `recovery_models_test` updated (v3 expectations,
renamed counters, category counts) and new `test/domain/multi_file_models_test.dart`
(enum exhaustiveness, nullable facts, capability mapping, grouping);
`scan_controller_test` (scope pass-through, grouping, consecutive scopes);
`recovery_service_test` (v3 DTO payload); `app_screens_test` (diagnostics
v3 rows). Assertions encoding the old duplicate-rejection behaviour were
replaced with stronger FR-21 assertions, not deleted or weakened.

## 9. Modified files

Production: `pigeons/recovery_api.dart`; generated
`lib/bridge/recovery_api.g.dart`,
`android/.../engine/bridge/RecoveryApi.g.kt`; Kotlin model
(`Enums.kt`, `FileCategories.kt`*, `RecoveryCandidate.kt`,
`CapabilitySnapshot.kt`, `RecoveryEvent.kt`), sources
(`RecoverySource.kt`, `RecoverySourceRegistry.kt`,
`MediaStoreTrashConfig.kt`*, `MediaStoreTrashSource.kt`), validation
(`ValidatorRegistry.kt`*), capability (`StorageCapabilityResolver.kt`,
`CategoryAccessEvaluator.kt`*), coordinator (`RecoveryCoordinator.kt`,
`CandidateStore.kt`), bridge (`DtoMapper.kt`), `RecoveryEngine.kt`;
Dart (`lib/domain/recovery_models.dart`, `lib/bridge/recovery_service.dart`,
`lib/state/scan_controller.dart`,
`lib/features/diagnostics/diagnostics_screen.dart`).
Tests: `TestFixtures.kt`, `DtoMapperTest.kt`, `CandidateStoreTest.kt`,
`RecoveryCoordinatorTest.kt`, `RecoveryCandidateTest.kt`,
`MediaStoreTrashLogicTest.kt`, `RecoverySourceRegistryTest.kt`,
`ValidatorRegistryTest.kt`*, `CategoryAccessEvaluatorTest.kt`*,
`MediaStoreTrashConfigTest.kt`*, Dart fixtures + 4 test files +
`test/domain/multi_file_models_test.dart`* (* = new).
Docs: `docs/DEVELOPMENT_ROADMAP.md`, `docs/GLOBAL_DEVELOPMENT_RULES.md`
(workflow), this report. No manifest/dependency/Gradle/asset changes.

## 10. Outstanding verification requirements (DEFERRED — owner milestone)

All of the following remain **NOT EXECUTED** and first run at the
consolidated milestone after Phase 5A (or earlier at owner discretion):
Flutter/Dart analysis; Dart unit/widget tests (incl. all updated/new 3A
tests above); Kotlin/JVM unit tests; Gradle builds; APK/AAB builds;
emulator and physical-device runs (E-01/E-02 and onward). Known compile-risk
areas for that first run are limited to ordinary signature fallout the
agent could not execute here (no analysis was permitted); source-level
checks in §7 stand in until then.

## 11. Known limitations

- Only photos are recoverable in this build; video/audio/document/archive
  contracts are prepared and honestly report unsupported — by design.
- Unified scans execute the photo engine only until Phase 4A/5A register
  more sources; diagnostics show exactly what ran.
- `previewAvailable` is a pipeline-capability fact (photo formats), not a
  guarantee a preview file exists before lazy generation.
- Large-media lazy hashing (T-34) arrives with the video engine (4A);
  photo validation still hashes every candidate in-scan.
- RAR/7Z remain unclaimed (no validator, no registration), per T-33.

## 12. Commit

Separate local commit on `main` containing exactly this Phase 3A change set
(parent `5329319…`). **Not pushed** — awaiting owner authorization. Phase 3
does not begin without owner approval.
