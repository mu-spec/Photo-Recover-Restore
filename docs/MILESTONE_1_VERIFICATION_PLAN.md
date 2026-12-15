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
- Backup-folder copies publish as E3 "copy found" with backup provenance + counter; arbitrary duplicates elsewhere do not.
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
| L-05 | Full Gradle build configuration (release/AAB path) | Deferred to Phase 10/15 milestones | **NOT EXECUTED** |
| L-06 | Bridge v8 runtime integration (Pigeon channel on Android runtime) | None reported | **NOT EXECUTED** |
| L-07 | Physical-device matrix configurations A–F (§3) | None reported | **NOT EXECUTED** |
| L-08 | Per-phase device acceptance (§4, incl. Files-trash probe record per OEM, genuine DOC/XLS/PPT fixtures, ZIP64 fixture) | None reported | **NOT EXECUTED** |
| L-09 | Emulator runs (any configuration) | None reported | **NOT EXECUTED** |
| L-10 | CI pipeline | None configured/reported | **NOT EXECUTED** |

Ledger rules: (1) corrections never clear rows — only owner re-runs do; (2) test counts above are
owner-reported at specific commits and must not be restated as current results; (3) Phase 10
clears L-01…L-10 for Phases 1–9 (new rows appended for Phases 6–9 checks); Phase 15 clears all
remaining rows before release.
