# Phase 5 Final Report — Shared Files, Local Backups, Surviving Media and SD Storage

- **Base:** Phase 4A commit `601517d5442e7d7e13566ea56930f9403e7f7f07` ("Phase 4A: genuine video and audio recovery (bridge v6)"), continued directly — no completed engine was discarded or rewritten.
- **Bridge contract:** v7 (additive only — see §5). Generated Kotlin/Dart regenerated with the pinned Pigeon toolchain; no generated file was hand-edited.
- **Verification status: DEFERRED — RESERVED FOR PROJECT OWNER (after Phase 5A).** Per standing milestone workflow, nothing in this phase was compiled, analysed, unit-tested, built (APK/AAB), emulated, device-run, or CI-run. Work below is source-level implementation plus prepared tests. **Implemented source ≠ proven physical-device recovery.**

## 1. Summary of what shipped in source

Phase 5 generalises the Phase 3 bounded file-walk substrate (E3/E4 only — walks never claim deletion) from photos to validated video/audio, and expands legitimate discovery across shared/messaging locations, user backup locations, and every mounted volume (including removable SD) — preparing the reusable substrate Phase 5A (documents/archives) will consume.

### 1.1 Category-general surviving-copy walks (E3/E4, photos + video + audio)

- `WalkFileProcessor` is now category-routed by **bytes, never names**: a ≤64 KiB magic sniff (`ImageHeaderParser` for photos, new pure-JVM `WalkMediaSniffer` for BMFF/EBML/RIFF/FLAC/Ogg/ADTS/MP3) selects exactly one lane — photo, video, or audio — and only that category's validator may validate the file (strict category isolation; an MP4 can never publish through the audio lane, and vice versa).
- Photos keep the Phase 2 pipeline unchanged (measured dimensions + verified SHA-256 always, photo relevance rules photo-scoped, ≤512 px thumbnail quality class photo-scoped). Video/audio validate through the Phase 4A category validators (genuine structure parse + sampled decode probe; audio requires real decode, never metadata alone), publish with measured `durationMs`/dimensions, `QualityClass.UNKNOWN` (no borrowed photo classes), and honest `previewAvailable` (video only when a frame was genuinely decoded; audio never — explicit playback only).
- **No speculative video/audio binary carving** was added. Carving remains photo-only (embedded segments + EXIF thumbnails), disclosed honestly; A/V recovery of deleted data beyond file-level surviving copies remains unsupported in this build (raw USB deleted-sector recovery stays the Phase 16 conditional).
- Size policy: a category-agnostic prefilter (min size, 16 GiB media ceiling) runs before sniffing; the Phase 3 256 MiB ceiling still applies to photos after routing. Large recordings validate by structure + sampled decode with **deferred** hashing under the existing T-34 lazy-hash policy — never by forced full reads.

### 1.2 Per-category active-media exclusion (tri-state preserved)

- `ActiveMediaIndexer` now builds one index per category (Images/Video/Audio collections, same bounded buckets and strict `ActiveMediaIndexLogic.isComplete` completeness rule). `SharedActiveMediaIndex` caches lazily per category and invalidates all three together at scan start.
- Walk publication checks active identity **within the candidate's own category**: canonical path identity, then bounded same-size SHA-256 comparison (photo lane via the photo validator, A/V lanes via the generic category validator).
- Honesty rules preserved and extended: a deferred (null) hash proves nothing — the candidate publishes (when location provenance qualifies) with `existingMediaRelationship = UNKNOWN`, never "no active copy"; budget-exhausted comparisons behave the same and stay disclosed in diagnostics (`activeComparisonBudgetExhausted`). Equality is only ever claimed on verified full hashes.

### 1.3 Shared / messaging discovery (ordinary files never shown as deleted)

- New probed legacy seeds: WhatsApp and WhatsApp Business `Android/media/.../WhatsApp/Media`, Telegram `Android/media/org.telegram.messenger/Telegram` (legacy `WhatsApp/Media` layouts remain covered by the existing `Android/media` seed), plus `Movies`/`Music` homes. Seeds are existence-probed — absent locations are silent, never assumed. The same trees are reachable through user-granted SAF (the modern scoped-storage plane), which already walks granted trees.
- Domain classifier tokens extended (messenger/orca/viber/threema added to whatsapp/telegram/signal/kakao/wechat). **Ordinary visible messaging files are rejected by the publication gate** (`RejectOrdinary`, counted) — being in a messaging folder is never deletion evidence. Genuine artifact provenance inside messaging locations (hidden/temp/`.nomedia`/cache/thumbnail, e.g. `.Statuses`) publishes as E3/E4 and is counted separately (`messagingArtifactsValidated`).
- Hard boundaries untouched: no private app directories (`Android/data`, `/data/data`), no message databases, no encrypted backups (`.crypt*` never opened as media — magic sniff + validation reject them as a matter of course), no decryption, no cloud/network.

### 1.4 Local backup discovery

- New `BACKUP_SHARED` source domain (bridge v7): classifier matches backup-location provenance (`backup`/`backups`/`migration` path segments — gallery backup folders, file-manager backups, migration copies, shared backup exports conventionally live there; `Download/Backup` is reached by the existing Download seed).
- The publication gate has exactly one deliberate exception: a validated file in a **backup location** publishes as **E3 possible surviving copy** ("copy found — deletion not confirmed"), counted as `backupArtifactsValidated`. Arbitrary existing duplicates elsewhere are never classified this way — meaningful backup-location provenance is mandatory. Cache/thumbnail truth still outranks backup provenance in classification.
- Archive *contents* are not inspected in this phase (Phase 5A owns document/archive validation); plain media files inside backup folders validate like any walk file.

### 1.5 Removable SD cards / multi-volume

- Walks already enumerate every platform volume via `AndroidVolumeRoots` (stable volume ids; removable never confused with emulated primary). Phase 5 makes this a first-class, measured surface: every file inspected on a removable volume increments `removableVolumeFilesInspected` (per-source and aggregated diagnostics), and candidate `volumeId`/domain already distinguish SD-card provenance in the UI.
- Dynamic mount state is honoured by the existing substrate: seeds are re-probed per scan, unreadable locations count `locationsInaccessible`, a volume removed mid-scan degrades to counted inaccessible locations (never a crash, never fabricated coverage), and per-source detail codes (`partial_location_inaccessible`, `walk_budget_reached`) report partial coverage honestly. MediaStore volume enumeration covers system trash on SD (E1) and thumbnail/cache artifacts via all existing lanes.
- Carving legacy seeds and thumbnail-store parents gained `Movies`/`Music` (and messaging media roots for carving containers), all probed.

### 1.6 Independent storage access — carving-gate correction

- Inherited Phase 4 restriction corrected: `BinaryArtifactCarvingSource` no longer requires photo permission. Its descriptor is now plane `SAF` + `AccessRequirement.NONE` (mirroring the SAF walk source), so an authorized SAF grant alone permits carving-source execution; the MediaStore-indexed lane simply degrades when media access is absent. SAF recovery remains independent of photo/video/audio permissions across all walk sources; API 24–28 legacy and scoped-storage behaviour is unchanged (readability is probed, never assumed). No `MANAGE_EXTERNAL_STORAGE`, root, Shizuku, ADB, or hidden APIs anywhere.

### 1.7 Secure traversal (unchanged substrate, widened seeds only)

Canonical-root confinement, symlink/cycle prevention (`WalkTraversalState` visited set), cross-plane identity suppression (`WalkIdentityRegistry`), restricted-directory exclusion (`Android/data`/`obb` pruned), restored-output exclusion, and own-cache exclusion were audited and are inherited unchanged by every new lane — including messaging/backup seeds, which are confined to the probed volume roots.

### 1.8 Continuation audit

`BaseWalkPhotoSource.scan` continuation was audited, not replaced: `continueIncomplete` resumes from the per-source traversal checkpoint (`resumedFrom + filesSeen`); clean completions clear it; cancelled/budget-truncated walks save it. Published results are retained in the candidate store regardless (continuation only skips already-traversed files in deterministic order; identity claims prevent duplicates). Intra-container carving continuation remains the tracked Phase 9 item — unchanged by this phase.

### 1.9 Restoration (unchanged honesty)

Genuine MediaStore trash restore-in-place with post-restore hash verification (Phases 2/4A) is untouched. Walk-surfaced copies (surviving/backup/cache/thumbnail/carved) remain honestly **ineligible** — no restore action is offered without an implemented safe handler; general copy restore stays Phase 8.

### 1.10 Presentation & diagnostics

- Approved home and charcoal/emerald/champagne design preserved. Candidates now carry honest provenance: category filter/sort (existing), domain label gains **Backup** (messaging already labelled), SD-card domain/volume separation already present. No new placeholder categories; nothing nonfunctional was added.
- Diagnostics screen gains real measured rows: per-source `messaging=`, `backupCopies=`, `removableFiles=` and aggregate "Messaging artifacts validated", "Backup copies validated", "Files inspected on SD / removable volumes". All values are genuinely reported counters (zero when a lane never ran) — no fabricated progress, no silent truncation; the 10–15 s target is neither claimed nor faked (execution verification deferred).

## 2. Evidence and honesty rules (unchanged vocabulary)

E1 "Confirmed in Trash" (MediaStore `IS_TRASHED=1` + expiry) remains the only verified-deleted tier. Walks publish only E3 "Copy found" (`POSSIBLE_SURVIVING_COPY`, deletion NOT confirmed) or E4 thumbnail/cache classes. Ordinary existing files — explicitly including ordinary messaging media and existing A/V recordings — never appear as recovered. Deferred hashes and incomplete active checks never imply absence of an active copy (`UNKNOWN` relationship + disclosed counters).

## 3. Known limitations (honest, carried forward)

- **Binary carving is photo-only** (video/audio deleted-bytes carving deliberately not attempted; Phase 16 conditional for raw removable access).
- **Legacy-plane walks** (hidden/thumbnail sources) need the legacy capability window; on modern scoped storage the SAF walk + MediaStore lanes carry coverage — unreadable seeds report `locations_inaccessible`/`partial_location_inaccessible` instead of pretending coverage.
- **Archive/document contents** inside backups await Phase 5A validators; Phase 5 validates plain media files only.
- **Intra-container carving continuation** remains Phase 9 work.
- **Execution verification deferred** (below): source ≠ proven device recovery.

## 4. Tests (prepared — none executed)

Previously valid tests preserved; constructions updated only where v7 required new DTO fields (same zero values they asserted before).

New Kotlin (`WalkPhase5Test`): media magic routing by bytes; hidden video publishing with measured facts; deferred-hash audio publishing with `UNKNOWN` relationship (never verified); audio immune to photo relevance rules; category isolation (video bytes never publish via audio lane); ordinary messaging file rejected; hidden messaging artifact publishes with messaging provenance + counter; backup-folder file publishes E3 as possible backup copy (never deleted) + counter; removable-volume inspection counted with correct volume id; domain classifier backup/messaging tokens incl. cache precedence; publication-gate backup-vs-messaging STANDARD decisions; per-category shared-index build/invalidate semantics.

New Dart (`phase5_v7_models_test`): `backupShared` bridge↔domain round-trip; diagnostics counters flow DTO→domain; absent counters stay zero; contract version 7 consistency.

Updated Dart fixtures/tests: required v7 fields on `SourceOutcomeDto`/`DiagnosticsDto`/`ScanTerminatedDto` constructions; `bridgeDiagnosticsDto` helper gained the three counter parameters.

## 5. Bridge contract v7 (additive; full audit)

Changed because `BACKUP_SHARED` provenance and the three new measured counters cannot be represented honestly in v6:

- Schema (`pigeons/recovery_api.dart`): `SourceDomain.backupShared` added; `messagingArtifactsValidated`, `backupArtifactsValidated`, `removableVolumeFilesInspected` added (required `int`) to `SourceOutcomeDto`, `ScanTerminatedDto`, `DiagnosticsDto`; `recoveryContractVersion` 6 → 7.
- Regenerated both sides with pinned Pigeon (`dart run pigeon --input pigeons/recovery_api.dart`); generated diffs audited (+104/−21 across the two generated files at first regen — enum + fields only).
- Kotlin: `RECOVERY_CONTRACT_VERSION = 7`; `SourceDomain.BACKUP_SHARED`; counters on `SourceOutcome`, `RecoveryDiagnostics`, `ScanTerminatedEvent` (all defaulted); `WalkCounters` + `toOutcome`; coordinator aggregation at finish and in the terminated event; `DtoMapper` enum branch + all three DTO mappings.
- Dart: domain enum + both conversion switches; fields on `SourceOutcome`/`Diagnostics`/`ScanTerminatedEvent` (defaulted) with `fromDto` wiring; diagnostics rows; `_domainLabel` "Backup".
- Negative audit: no other exhaustive `SourceDomain` switch exists in Kotlin or Dart (both grepped); candidate domain-filter name mapping is value-based and covers the new value by construction.

## 6. Files changed

26 files including this report. Production: `WalkLogic.kt` (backup domain, gate exception, media sniffer, budgets), `FileWalkEngine.kt` (category-general processor, per-category exclusion, Phase 5 counters), `ActiveMediaIndex.kt` (per-category indexes), `WalkSources.kt` (validators + seeds), `CarvingSource.kt` (SAF-independent gating, seeds), `RecoveryEngine.kt` (wiring), `RecoveryCoordinator.kt` (aggregation), `Enums.kt`/`RecoveryEvent.kt`/`CapabilitySnapshot.kt` (model v7), `DtoMapper.kt`, `pigeons/recovery_api.dart` + regenerated `RecoveryApi.g.kt`/`recovery_api.g.dart`, Dart `recovery_models.dart`, `recovery_service.dart`, `recovery_screen.dart` (Backup label), `diagnostics_screen.dart` (new measured rows). Tests: new `WalkPhase5Test.kt`, new `phase5_v7_models_test.dart`; v7 field updates in `recovery_service_test.dart`, `media_v6_models_test.dart`, `multi_file_models_test.dart`, `recovery_models_test.dart`, `support/fixtures.dart`. Untracked exclusions untouched (`.dart-tool/`, `.local/`, `pubspec.lock`, `uploads/`).

## 7. Outstanding verification (DEFERRED — project owner, after Phase 5A)

Execution verification is reserved for the project owner and deferred until after Phase 5A, per standing milestone workflow. Nothing was compiled, analysed, unit-tested, built, emulated, or device-run in this phase. Source-level audits performed instead: import/API-guard checks, exhaustive-switch audits for the new enum value, DTO required-field sweep across Kotlin/Dart tests and fixtures, validator-plane compatibility (file-path and content-URI locators), continuation/checkpoint review, and traversal-confinement review. Prepared tests must be run by the owner together with the full historical suite; physical-device recovery on emulated-primary, removable-SD, SAF-only, and permission-denied configurations remains to be proven by the owner. This report distinguishes implemented source from proven recovery throughout; Phase 5A (documents/archives) has **not** been started.
