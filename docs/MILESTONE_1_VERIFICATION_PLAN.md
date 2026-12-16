# Milestone 1 Consolidated Verification Plan — Phases 1–5A

- **Scope:** everything implemented in source from Phase 1 (photo trash recovery) through Phase 5A (documents/archives); bridge contract v9 since Phase 6 (publication-gate counters).
- **Current checkpoint (2026-12-14, owner-approved workflow v1.4):** continuous implementation of all remaining phases is authorized. The pre-Phase-6 **APK compilation gate is DEFERRED by owner decision** — native Kotlin corrections are preserved in local commit `6d3ef5b` (unpushed; push blocked on GitHub authorization, never reset/overwritten). Execution-based verification is deferred to the final consolidated verification stage (**Phase 15**); **Phase 10** prepares benchmarking/device-validation infrastructure **without executing** deferred tests. One phase at a time: source inspections, prepared-not-executed tests, separate commits, detailed report, then wait for authorization.
- **Status of all phases:** source-implemented + tests prepared by the agent (the agent has executed **nothing** — no analysis, tests, builds, emulators or CI). The owner has run intermediate checks during the correction rounds; owner-reported results are recorded in the §7 ledger exactly as reported, and every post-correction re-run remains outstanding until the owner reports it. Implemented source ≠ proven physical-device recovery.
- **Companion:** `docs/REAL_DEVICE_VALIDATION_PLAN.md` holds device/evidence procedures; this plan is the consolidated owner checklist (build → unit tests → device matrix → per-phase acceptance).

## 1. Build & static checks (owner)

1. `flutter pub get` (network-enabled environment; the sandbox's offline cache cannot resolve `pigeon` — use `dart run pigeon --input pigeons/recovery_api.dart` only for regeneration, never hand-edit generated files).
2. Regenerate bridge if the schema changed since last generation; confirm `recoveryContractVersion = 9` on both generated sides.
3. `flutter analyze` — expect zero errors; triage warnings.
4. `./gradlew :app:assembleDebug` (Android toolchain/SDK 36 as per project setup) and `:app:testDebugUnitTest`. **The APK compilation check is owner-DEFERRED (2026-12-14, rules v1.4)** — Kotlin corrections are preserved in commit `6d3ef5b` (local, unpushed); no compilation success may be claimed for the corrected tree until the owner runs this check at the final consolidated verification (ledger L-04).
5. `flutter test` (full Dart suite).
6. Record exact tool versions, device model, Android version, and build flavour in the verification log.

## 2. Prepared unit test suites (owner executes all)

Kotlin (`android/app/src/test/...`):
- Phase 1–2: `ImageHeaderParserTest`, `ContentValidationTest`, `CandidateContractsTest`, `ValidatorRegistryTest`, MediaStore trash config/logic tests, preview/restoration contract tests.
- Phase 3: `WalkLogicTest`, `WalkFileProcessorTest`, `WalkSubstrateTest`, `LegacyTreeWalkerTest`, `RecoverySourceRegistryTest`.
- Phase 4: `BinaryCarvingEngineTest`, `BinaryCarvingProcessorTest`, `ExifThumbnailExtractorTest`.
- Phase 4A: `MediaValidationTest`, `MediaAccessDeciderTest`, `MediaCategoryEvaluationTest`, `DtoMapperV6Test` (v6 naming; DTO assertions now v8-current).
- Phase 5: `WalkPhase5Test` (media magic routing, BACKUP_SHARED E3 provenance, messaging ordinary-rejection, removable-volume counting, deferred-hash UNKNOWN relationships, category isolation).
- Phase 5A: `DocumentValidationTest` (PDF/OLE-signature/OOXML/ODF/text/RTF/CSV, ZIP safety, isolation, RAR/7Z unsupported, encrypted honesty), `WalkDocumentLaneTest` (document-lane sniffing + media regression guard), updated `CategoryAccessEvaluatorTest` + `MediaCategoryEvaluationTest` (DOCUMENT/ARCHIVE implemented, OTHER not), updated `DtoMapperTest` (v8 fields).

Dart (`test/`):
- `test/domain/recovery_models_test.dart`, `media_v6_models_test.dart`, `multi_file_models_test.dart`, `phase5_v7_models_test.dart`, `phase5a_v8_models_test.dart`.
- `test/bridge/recovery_service_test.dart`, controller/service/coordinator tests, `test/support/fixtures.dart` (v8-current).
- `test/ui/app_screens_test.dart` (widget matrix incl. multi-file home, per-category scopes/permissions/filters, details-sheet bounds at 320/360/390dp × 100/150/200%).

Any failure: fix forward in a new commit; do not weaken honesty assertions (no fake counters, no relaxed isolation) to make suites pass.

## 3. Physical-device matrix (owner)

Run the acceptance checks in §4 on each configuration that applies:

| # | Configuration | Why |
|---|---|---|
| A | Emulated primary storage, API 30+ (system trash present) | E1 trash lanes (photo/video/audio + Files probe), expiry display |
| B | Removable SD card (volume ≠ emulated primary) | Removable-volume counting, E1 on SD, walk seeds + `volumeId` provenance |
| C | SAF-only (no media permissions; grant Doc/Download/picture folders) | SAF walks + carving independence, documents/archives LIMITED access |
| D | Permissions denied entirely | Honest DENIED states, no fabricated results, no crashes |
| E | Device/API without system trash (pre-API 30 or OEM-disabled) | Honest "confirmed in trash unavailable" reporting; walks still labelled E3/E4 only |
| F | Legacy full-access device (granted broad file access where applicable) | DOCUMENT/ARCHIVE AVAILABLE path, legacy walk planes |

## 4. Per-phase acceptance checks

### Phase 1–2 — Photos (E1 trash + walks)
- Trash a photo → scan shows E1 "Confirmed in Trash" with expiry; restore returns the byte-identical file (post-restore hash verification) and the candidate leaves results.
- Ordinary gallery photos never appear as recovered; surviving copies labelled "Copy found" (E3), thumbnails "Thumbnail copy" (≤512 px), caches "Cache copy" (E4) — never as confirmed deletions.

### Phase 3 — Walk substrate (E3/E4)
- Seeded surviving copies/thumbnails/caches on primary + SD are found with correct provenance; hidden files (`.nomedia` dirs) publish; ordinary visible files do not.
- Results organisation: category filters and counts agree with the candidates actually shown.

### Phase 4 — Photo carving
- Deleted JPEG embedded in a container file is carved + validated (EXIF thumbnails included); carved fragments that fail validation never publish; no carving of video/audio claimed.

### Phase 4A — Video & audio
- Trashed video restores through the same verified path (sampled-frame preview genuine; no preview claim without a decoded frame).
- Trashed audio restores; playback is explicit-user-action only (native player); audio never shows a fake image preview.
- Per-category permission independence: denying video/audio grants degrades only those categories (LIMITED/selected-access), photos unaffected.

### Phase 5 — Shared/backup/SD
- Messaging-folder ordinary files are **rejected** (counted `filteredIrrelevant`); hidden messaging artifacts publish with messaging provenance.
- **Superseded by Phase 9 correction:** all generic backup-folder and manifest candidates are rejected; no recognized backup structure is implemented. Historical Phase 5/8 test descriptions below refer to prior source behavior and are not current acceptance criteria. Archive inspection under T-33 does not establish backup provenance.
- SD-card inspections increment `removableVolumeFilesInspected`; removing the card mid-scan degrades to counted inaccessible locations (no crash).

### Phase 5A — Documents & archives
- Fixture files (create on device): valid PDF (page count shown; first-page preview), password-protected PDF (flagged Encrypted, no preview, counted), DOCX/XLSX/PPTX (document lane, package-text preview; ZIP listing never offered), ODT/ODS/ODP, TXT/CSV/RTF (text excerpt preview), plain ZIP (archive lane, listing preview), password-protected ZIP (flagged encrypted), RAR/7Z (unsupported — counted, never shown as recovered), corrupt/truncated files (absent, counters honest).
- ZIP with `../` entry names: validation/listing only — confirm **nothing is extracted** anywhere.
- Home: Recover All Files dominant; Photos/Videos/Audio/Documents/Other files entries all functional; Documents/Archives filter chips correct; Settings reachable; diagnostics show `encrypted=`/`unsupported=` per source and aggregate rows.
- Trash a document → Files-trash lane: record whether `IS_TRASHED` Files rows are visible on this device/OEM (expected possibly CONDITIONAL). Honest outcomes: candidate shown E1 with INELIGIBLE restore, or `document_trash_unsupported` with zero candidates — **unacceptable:** fabricated candidates or a restore action for this lane.
- SAF-only folder grant: documents/archives scan LIMITED via granted folders; without grant: DENIED with "Grant folders in Settings" guidance.

### Cross-cutting honesty checks (all configs)
- No stock imagery as previews; every thumbnail/frame/text excerpt derives from the candidate's own bytes.
- Zero counters stay zero when a lane never ran; no progress/count is ever invented.
- No `MANAGE_EXTERNAL_STORAGE`, root, Shizuku, ADB, or hidden-API usage in the built APK (verify manifest + permission list list: `READ_MEDIA_IMAGES/VIDEO/AUDIO` only, no INTERNET).
- 10–15 s scan target: measure and record actual times per configuration; do not claim the target unless measured.

## 5. Audit trail & sign-off

- [ ] §1 build steps pass; versions logged.
- [ ] §2 full Kotlin + Dart suites pass (list counts).
- [ ] §3 matrix configurations A–F covered or explicitly waived with reason.
- [ ] §4 per-phase checks recorded with device/API/commit per row.
- [ ] Phase 5A Files-trash visibility recorded (device, OEM, Android version, observed behaviour).
- [ ] Known-limitation fixtures verified on device: genuine DOC/XLS/PPT files, ZIP64 archive (>4 GiB or forced ZIP64), encrypted PDF/ZIP.
- [ ] Sign-off: Milestone 1 verified (or residual risks listed) → Phase 6 may be scoped.
- [ ] Ledger (§7) updated with owner-reported evidence only; no entry marked passed on agent assertion. Phase 10 clears ledger items for Phases 1–9; Phase 15 clears the remainder.

## 6. Residual risks carried into verification

- OLE (DOC/XLS/PPT) directory parsing has no synthesized-fixture unit coverage — device fixtures required (§4, Phase 5A).
- Files-trash (`MediaStore.Files` IS_TRASHED) visibility is OEM/Android-version dependent — the lane is probe-gated and honest either way, but E1 document **restore** remains unavailable until a handler is established (general copy restore = Phase 8).
- CSV/TXT classification is a content heuristic; adversarial mixed files may classify either way — bounded and disclosed.
- Emulator-only verification is insufficient for SD/removable and trash behaviours; at least one physical device per §3 rows A+B is required for sign-off.

## 7. Permanent verification ledger (binding — GLOBAL rules §26A)

Every deferred execution check for Milestone 1 lives here permanently. Statuses: **NOT EXECUTED**
(agent has run nothing), **OWNER-REPORTED** (owner result recorded verbatim with date/commit), or
**WAIVED** (owner, with reason). An entry moves only on owner-reported evidence. Deferred is
never passed. Owner runs during correction rounds are recorded below; each correction commit
returns the affected rows to outstanding until the owner re-runs and reports.

| ID | Check | Owner-reported evidence so far | Status |
|---|---|---|---|
| L-01 | `flutter analyze` (full project) | Owner runs: R1 = 13 issues (10 errors, 1 warning, 2 lints) at `37a59a6`; R2/R3 = clean except 2 lint notices (private-helper names) at `14132ec`/`f0a279f` | **OUTSTANDING re-run** after Round 4 renames |
| L-02 | `flutter test` (full Dart suite) | Owner runs: 62 passed/3 suites compile-failed (R1) → 114/31 (R2) → 149/4 of 153 (R3) → 152/7 of 159, all `Bad state: No element` (R4 pre-fix at `f0a279f`) | **OUTSTANDING re-run** after Round 4 fixes |
| L-03 | Kotlin unit tests (`:app:testDebugUnitTest`, all prepared suites §2) | None reported. Phase 6 suites prepared (`PublicationGateTest`, gate-counter mapper tests, PDF complete-scan page-count tests) — NOT EXECUTED | **NOT EXECUTED** |
| L-04 | **APK compilation check** (`flutter build apk --release --target-platform android-arm64`; Kotlin compile of all sources) | Owner run on pre-correction tree: **FAILED** — 62 errors/13 Kotlin files. Corrections committed `6d3ef5b` (local, unpushed — push blocked on GitHub authorization). **Pre-Phase-6 compile gate DEFERRED by owner decision 2026-12-14 (rules v1.4)**; check deferred to final consolidated verification | **NOT EXECUTED** (deferred by owner) |
| L-05 | Full Gradle build configuration (release/AAB path) | Phase 10 procedure prepared; no release APK/AAB build executed | **NOT EXECUTED** |
| L-06 | Bridge runtime integration (Pigeon v12 channel on Android runtime; historical v8 row superseded by current contract) | v12 schema/bindings regenerated and domain source prepared; no runtime call reported | **NOT EXECUTED** |
| L-07 | Physical-device matrix configurations A–F (§3) | None reported | **NOT EXECUTED** |
| L-08 | Per-phase device acceptance (§4, incl. Files-trash probe record per OEM, genuine DOC/XLS/PPT fixtures, ZIP64 fixture) | None reported | **NOT EXECUTED** |
| L-09 | Emulator runs (any configuration) | None reported | **NOT EXECUTED** |
| L-10 | CI pipeline | None configured/reported | **NOT EXECUTED** |
| L-11 | API 24–36 + manufacturer physical compatibility, including Galaxy A06 with actual OS recorded at run time | Phase 10 inventory prepared; no emulator or device run reported | **NOT EXECUTED** |
| L-12 | Legacy API 24–28 non-overwriting publication on hard-link-capable and unsupported filesystems, including FAT/exFAT and authorized SAF alternative | Phase 9 correction fails closed when hard links unsupported; safe compatible destination alternative not implemented; Phase 14 gate required unless owner authorizes contained implementation | **RELEASE BLOCKER** |
| L-13 | AtomicFile journal rollback/corrupt recovery/power-loss durability and interruption matrix | Source uses Android AtomicFile + sync and strict decoding; no failure injection, device power-loss, readback or API runtime evidence | **NOT EXECUTED; durability release blocker** |
| L-14 | Production backup-format support | No recognized vendor/tool-specific structure implemented; generic manifests are rejected | **UNSUPPORTED BY DESIGN; no backup recovery claim** |
| L-15 | Manufacturer recycle-bin visibility (Samsung, Pixel, Xiaomi, Oppo, Vivo, Realme, OnePlus, Motorola) | Compatibility protocols prepared; OEM probes unavailable | **NOT EXECUTED; OEM-specific claims blocked** |
| L-16 | Carving continuation pending signatures, attempts, content freshness, scope, bounded checkpoints, inaccessible hosts | SHA-256-bound continuation source + prepared tests; no scanner or device test executed | **NOT EXECUTED** |
| L-17 | Progressive time/size flush and authoritative store reconciliation after dropped/terminal notifications | 100 ms flush + Flutter paged-store reconciliation source; prepared tests; no execution/runtime integration | **NOT EXECUTED** |
| L-18 | Combined scanning/preview/restoration resource budget and memory/OOM ceiling | Shared four-operation semaphore source + prepared regression; no device memory stress | **NOT EXECUTED** |
| L-19 | Deferred-hash source anchoring, change-during-copy, final-output hash, destination preservation | Source paths and regression prepared; no test execution | **NOT EXECUTED** |
| L-20 | Performance metrics v12 runtime/semantics, first visible UI, memory/battery/thermal and actual targets | Monotonic source metrics partly implemented; no full runtime integration/device trace or measurements | **NOT MEASURED** |
| L-21 | Previous Flutter analysis/test failures re-run at current head | Historical Flutter results preserved under L-01/L-02; current tree has not been executed | **NOT EXECUTED** |
| L-22 | Previous 62 Kotlin compile failures re-run at current head | Historical pre-correction failure (62 errors / 13 Kotlin files) and source correction commit `6d3ef5b3249d5d27e7757f00178beef66f04b2c6` retained under L-04; current Phase 10 tree uncompiled | **NOT EXECUTED** |
| L-23 | Bridge v12 Pigeon/runtime integration, including `performanceCounts` round-trip and old/new method compatibility | Schema/bindings/domain/tests are source-prepared; no Android runtime call executed | **NOT EXECUTED** |
| L-24 | Ground-truth anti-fake precision/recall, category isolation, independent identity and trash row state | Fixture spec and test utility prepared; accuracy benchmark not run | **NOT MEASURED** |
| L-25 | Universal restoration integrity and journal interruption safety | Validation plan/prepared tests; no device/file byte comparisons or interruption runs | **NOT EXECUTED** |
| L-26 | AAB/APK, ABI, target/min API, 16 KB native alignment and current Play policy | Configuration inspected only (`minSdk 24`, `targetSdk 36`, arm64-v8a/x86_64); artifacts and native libraries not built/checked | **NOT EXECUTED** |
| L-27 | Customer-facing backup/OEM/private-storage capability claim audit | Phase 10 updates technique matrix and plans; verify all app copy/screens/prd at final release review | **NOT EXECUTED** |

Ledger rules: (1) corrections never clear rows — only owner re-runs with preserved evidence do; (2) historical owner-reported test counts above are tied to their stated commits and are not current results; (3) Phase 10 does not clear L-01…L-10. It adds L-11 onward and prepares procedures only. Every Phase 1–10 gate remains outstanding until actually run and reported by the owner; final consolidated verification clears only the rows its evidence covers. NOT EXECUTED / NOT MEASURED is never PASS.

## Phase 14 additive verification gates (prepared; not executed)

This addendum preserves the historical owner-reported ledger above. It does not clear any item or supersede its status. Phase 14 adds `docs/FINAL_CONSOLIDATED_VERIFICATION_PLAN.md` and `docs/RELEASE_ACCEPTANCE_MATRIX.md` for security, privacy, backup, Play and artifact requirements.

- Verify explicit backup exclusions for all app-private domains and AtomicFile companions on applicable cloud backup and device-transfer paths.
- Verify the Settings package version against installed PackageManager version name/code.
- Verify recommendation text and continuation action are separately reachable through TalkBack, keyboard/switch access and large text, including when a higher-priority recommendation is present.
- Audit merged release manifest, permission usage, resolved/transitive dependencies, SDK network/data behavior and native libraries.
- Prepare API 24–36 permission and restoration matrix. API 24–28 uses a restricted local SAF tree path in source; test absence of legacy write permission, picker lifecycle, persisted grants, collisions, interruption and provider behavior. No direct legacy-write path is currently supported.
- Reconcile ZIP64 documentation with parser source; valid/malformed ZIP64 and multi-disk fixtures are prepared but remain unexecuted.
- Complete journal durability/failure-injection, readback, transaction ownership, collision, cancellation and power-loss verification.
- Verify release artifact ABI content, owner-managed signing, target API and native ELF 16 KB alignment.
- Review Play Photo/Video permission declaration, Data Safety, privacy policy, App Content/listing and licensing only after evidence and owner input.

No Phase 14 item is marked passed merely because source or documentation was added. No prohibited analysis, tests, compilation, build, device, CI, benchmark or Play submission was run in Phase 14.

### Phase 14 correction ledger additions (source-prepared; no execution)

These rows are additive. They preserve every historical ledger result above and do not clear a prior release blocker. Scenario inventory is maintained in `docs/FINAL_CONSOLIDATED_VERIFICATION_PLAN.md`.

| ID | Gate | Source / prepared evidence | Status |
|---|---|---|---|
| L-28 | API 24–28 explicit SAF restore authorization and permission separation | Restricted local external-storage tree picker, durable grant selection/reuse, streaming writer source; legacy write permission absent | **NOT EXECUTED; provider and lifecycle blocker** |
| L-29 | SAF collisions, actual names/URIs, complete output verification and transaction interruption | Provider create/no-rename strategy, independent destination rehash, PUBLISHING marker, interrupted visible SAF docs retained, unknown create-return window retained without filename cleanup | **PARTIAL SOURCE; atomic collision, visible partial and resolution blockers** |
| L-30 | Journal readback, AtomicFile companions, corruption/failure, recovery and concurrent mutation | Sync/readback/strict decode source and prepared failure/reconciliation tests | **NOT EXECUTED; durability release blocker** |
| L-31 | Backup privacy across sensitive app-private domains and AtomicFile companions | `allowBackup=false`, legacy backup exclusions, cloud/device-transfer exclusions | **SOURCE ONLY; OS behavior not verified** |
| L-32 | Continuation reachability below higher-priority guidance | Separate UI continuation action when genuine checkpoint exists; pre-existing guidance/controller cases retained | **NOT EXECUTED; widget/accessibility verification outstanding** |
| L-33 | Every exposed recovery bridge operation and request authorization | Bounded opaque IDs/restore counts/page/preview sizes, resolver authority restriction, user-grant Open/Share source | **SOURCE ONLY; bridge/runtime grant tests outstanding** |
| L-34 | Secure Open/Share authorization and temporary URI grants | Exact successful-ledger/completed-journal check, supported content authorities, MIME requirement, ClipData + read grant source | **NOT EXECUTED; platform intent/grant tests outstanding** |
| L-35 | Valid and malformed ZIP64, ZIP64 multi-disk and classic multi-disk | Valid ZIP64 fixture retained; malformed locator-count, ZIP64 EOCD disk and classic multi-disk cases prepared in source | **NOT EXECUTED; ZIP64 remains unverified** |
| L-36 | Release signing, merged manifest, dependency graph, ABI and 16 KB native support | Correction commit `88b68bc` removes debug signing assignment; configured API/ABI/native packaging settings are source only | **RELEASE BLOCKER; owner signing and artifact evidence absent** |
| L-37 | Asset provenance/legal clearance and privacy/Play owner input | Repository source notes inventoried; no independent rights or policy verification | **OWNER/LEGAL INPUT REQUIRED; not cleared** |

No row above may be marked PASS from source inspection or test preparation. No Phase 15 work is included or authorized by this addendum.

## Phase 15A additive source-preparation ledger (not executed)

This addendum is additive. Historical rows L-01–L-37, including owner-reported results, remain unchanged and are not cleared. Phase 15A prepared the durable unresolved-restore review/resolution source path, Pigeon v14 bindings, audit/report, and test sources. Source inspection/code generation is not build, analysis, test, device, visual, or release evidence.

| ID | Gate | Source / prepared evidence | Status |
|---|---|---|---|
| L-38 | Interrupted SAF provider-create/URI-journal window, durable REVIEW_REQUIRED state, no name search/delete | Journal preserves uncertainty through failure/cancellation and startup reconciliation; explicit review summary excludes raw URI and IDs; prepared regression tests | **SOURCE PREPARED; Kotlin tests/device interruption not executed** |
| L-39 | Customer review and explicit retry authorization; no silent retry/cleanup or duplicate claim | Settings review panel, two-step confirmation, journal-guarded `RETRY_AUTHORIZED`; journal atomically blocks another nonterminal transaction for the same stable candidate ID across scan sessions until explicit review; authorization alone does not restore. May leave duplicate by explicit warning | **SOURCE PREPARED; widget/accessibility/runtime verification outstanding** |
| L-40 | Startup reconciliation ordering and journal-failure fail-closed behavior | Restore calls and review query await reconciliation; failed report/persistence prevents restore and does not show a false empty review list | **SOURCE ONLY; concurrency/restart/failure injection not executed** |
| L-41 | Pigeon v14 DTO/host methods and generated Dart/Kotlin bridge | Schema and both generated bindings updated; two `RecoveryHost` fake implementations updated | **GENERATED SOURCE ONLY; no analyze, tests, native compile, or runtime round-trip** |
| L-42 | SAF and MediaStore provider collision/name/URI semantics, exact output integrity, preservation of originals/unrelated files | Source inspection confirms scoped authorities, preflight limitations, exact journal locator policy, provider names, and retained unknown outputs; AOSP context is non-runtime evidence | **NOT EXECUTED; physical-device collision check remains a release gate** |
| L-43 | Visual design, layout, large text, TalkBack/focus, customer-facing wording | Organized owner checklist in `docs/PHASE_15A_FINAL_REPORT.md`; no screenshot or owner visual review was made | **OWNER VISUAL REVIEW REQUIRED; not performed** |
| L-44 | API/manifest/signing/dependencies/ABI/16 KB/artifact/Play audit | Source inspected: API 24–36 config, 64-bit filters, permissions; owner-local release signing and explicit missing-signing guard configured; Windows owner steps in `docs/ANDROID_RELEASE_SIGNING_SETUP.md`; artifacts and signing identity not tested | **SOURCE ONLY; no artifact or owner evidence** |
| L-45 | Full-history synchronization to `mu-spec/Photo-Recover-Restore` | Authorized handoff-only fetch/ancestry inspection and conditional fast-forward push or verified bundle fallback; exact disposition/hash in final handoff summary | **HANDOFF RESULT; no history rewrite or overwrite** |
| L-46 | Pigeon generator and generated v14 binding consistency | Exact `pigeon: 30.0.5` pin, audited pub.dev-only lockfile, regenerated Dart/Kotlin bindings from the schema | **SOURCE GENERATED; no compilation/runtime verification** |
| L-47 | Settings interrupted-restore review widget/accessibility regressions | Prepared coverage: loaded empty state, journal failure/retry, warning text, explicit confirmation, cancellation, stale native authorization rejection, no auto-restore after authorization, semantics exposure, 320dp/200% text scale | **PREPARED; NOT EXECUTED** |
| L-48 | Production source/assets/dependency/tests/docs/history included in final handoff | Intended commit includes required project source/generated bindings/asset/config/tests/docs; excludes credentials, caches, telemetry, uploads, and unrelated local files | **SOURCE COMMITTED; no build or test claim** |

Phase 15A final handoff details are in `docs/PHASE_15A_FINAL_REPORT.md`; Windows signing setup is in `docs/ANDROID_RELEASE_SIGNING_SETUP.md`. No row above is a PASS for runtime/build/release evidence. Preserve complete local history; do not force-push, reset, rebase-away, or overwrite.
