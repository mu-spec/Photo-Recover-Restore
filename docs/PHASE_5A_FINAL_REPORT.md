# Phase 5A Final Report — All File Recovery & Restore: Genuine Document, Archive and Other File Recovery

- **Base:** Phase 5 commit `e1ea4e2903da599397fa1fd48fd6eedd3828c09a` ("Phase 5: shared files, local backups, surviving media and SD storage (bridge v7)"), continued directly — no completed engine was discarded or rewritten.
- **Bridge contract:** v8 (additive only — see §5). Generated Kotlin/Dart regenerated with the pinned Pigeon toolchain; no generated file was hand-edited.
- **Verification status: DEFERRED — RESERVED FOR PROJECT OWNER.** Per standing milestone workflow, nothing in this phase was compiled, analysed, unit-tested, built (APK/AAB), emulated, device-run, or CI-run. Work below is source-level implementation plus prepared tests. **Implemented source ≠ proven physical-device recovery.**

## 1. Summary of what shipped in source

Phase 5A completes the multi-file promise of Milestone 1: the Phase 5 walk substrate now routes genuine **documents** and **archives** through real structural validators with strict category isolation, a probe-gated MediaStore Files-trash lane (E1, CONDITIONAL), bounded genuine previews, and honest encrypted/unsupported accounting. The OTHER category deliberately publishes **no formats** in this build — "Other files" on the home screen runs the archive scope (ZIP), and OTHER remains honestly unimplemented rather than a dumping ground.

### 1.1 Genuine document validation (`DocumentValidation.kt`)

- **PDF:** header at offset 0 or within the first 1 KiB, tail-window `%%EOF` + `startxref` (offset verified in-size), xref table or xref-stream object header, page count from `/Count` beside `/Pages` (head+tail sample, bounded 1..1,000,000, null when unmeasured). A `/Encrypt` marker yields `encrypted = true` — the file is identified honestly, never presented as a plain readable document.
- **Legacy OLE (DOC/XLS/PPT):** Compound File Binary header, sector-shift/DIFAT/FAT bounds enforced, directory-chain stream names classify `WordDocument` → DOC, `Workbook`/`Book` → XLS, `PowerPoint Document` → PPT. Anything else is UNSUPPORTED/UNKNOWN — a bare OLE header never validates.
- **OOXML / OpenDocument packages (ZIP containers):** central-directory-first package classification — `[Content_Types].xml` + word/xl/ppt main parts → DOCX/XLSX/PPTX; stored first-entry `mimetype` + `META-INF/manifest.xml` + exact MIME → ODT/ODS/ODP. The package-declaring parts are CRC-verified (bounded reads); a corrupt part means a corrupt package, never a pass. A plain ZIP is **not** a document (see §1.3 isolation/fallback).
- **Text:** strict UTF-8, UTF-16 BOM, else Latin-1 with binary rejection (NUL bytes) and a >2% control-byte rejection. Leading `{` non-RTF, `<?xml`, `<!doctype`, `<html` → UNSUPPORTED (never executed or interpreted). `{\rtf` → RTF.
- **CSV heuristic:** ≥2 lines, modal comma count, ≥80% of sampled lines consistent (≤200 lines sampled) → CSV; otherwise TXT. Extension is never trusted; CSV-vs-TXT is a content judgement, disclosed as such.

### 1.2 Strict ZIP archive validation (`ArchiveValidation.kt`)

- Central-directory-first parse with a bounded tail window (EOCD located with comment-length verification), ZIP64 locator/record and extra-field `0x0001` handling, overflow-checked little-endian cursor throughout.
- Safety limits: tail ≤ 1 MiB, central directory ≤ 32 MiB, ≤ 8192 entries, per-entry and total inflated ≤ 512 MiB. Entry-name traversal (ZIP-slip), absolute paths, and hostile names are **data, never paths** — validation writes nothing to disk and extracts nothing.
- Entry reads (used for CRC verification with `retain = false`): local-header recheck, STORED/DEFLATED methods only, exact compressed-stream bounds, CRC-32 + size recomputation; any mismatch → INVALID. Truncation and encryption are reported honestly (`encryptedAny` → UNSUPPORTED with `encrypted = true`).
- **RAR and 7Z signatures return UNSUPPORTED** in both lanes — counted (`unsupportedFormatCount`), never fabricated into a format.

### 1.3 Category isolation and shared-container disambiguation

- A ZIP container is classified **once**: Office/OpenDocument packages belong to DOCUMENT; a plain ZIP belongs to ARCHIVE. The archive validator refuses document packages (UNSUPPORTED, format unclaimed — the document lane owns DOCX); the document validator refuses plain ZIPs (UNSUPPORTED) which is the walk processor's **only** fallback license: DOCUMENT → ARCHIVE re-validation happens solely when the bytes sniffed as a ZIP container **and** the document lane returned UNSUPPORTED. INVALID never falls back. DOCX can never publish as ZIP, and a plain ZIP can never publish as DOCX.
- Walk routing is by bytes: `WalkMediaSniffer.documentLane` (ZIP sigs → DOCUMENT+`isZipContainer`; PDF at 0/≤1 KiB; OLE signature; RAR/7Z → ARCHIVE; plausible text incl. UTF-16 BOM → DOCUMENT). Photo/media lanes are unchanged and take precedence in their own signatures.
- Validators are plane-agnostic (file path and content-URI locators via the shared `mediaContentOpener`), so SAF, legacy, Downloads, and MediaStore lanes all validate real bytes identically.

### 1.4 Walk integration (`FileWalkEngine`, `WalkSources`)

- DOCUMENT/ARCHIVE branches integrated into the category-general walk processor from Phase 5: measured size/`pageCount`/`encrypted` flow onto candidates; encrypted and unsupported outcomes increment the new counters; `previewAvailable` is honest (DOCUMENT only when not encrypted; ARCHIVE via bounded listings).
- Source descriptors became multi-category (`SourceDescriptor.categories`, default singleton; walk sources declare all five implemented categories) and registry scope matching accepts a source when **any** of its categories is in scope. BACKUP_SHARED provenance, strict STANDARD rejection, per-category active-index, and deferred-hash `UNKNOWN` rules are inherited unchanged — ordinary existing documents never publish as deleted, and folder names alone are never evidence.

### 1.5 MediaStore Files trash — E1 lane, CONDITIONAL (`MediaStoreFilesTrashSource.kt`)

- Per-volume `MediaStore.Files` `IS_TRASHED = 1` probe, fully exception-gated: total probe failure completes honestly with `document_trash_unsupported` and zero candidates; partial failure is disclosed (`document_trash_partial_unsupported`). Rows validate through the document lane, then the archive lane (isolation preserved); encrypted/unsupported rows are counted, not hidden.
- Tri-state active-twin check against the Files active index (bounded comparisons). Candidates are E1/VERIFIED_DELETED with SHA-derived duplicate grouping — but **restoration is INELIGIBLE**: no Files-trash restore handler is established on Android, so this lane is CONDITIONAL (discovery + evidence only) until a genuine handler exists. Physical-device Files-trash visibility remains unconfirmed and is an owner verification item (§7).
- No `MANAGE_EXTERNAL_STORAGE`, root, Shizuku, or hidden APIs anywhere; access is MediaStore/SAF/legacy-probed only.

### 1.6 Access evaluation

- DOCUMENT/ARCHIVE: AVAILABLE only on legacy full access, LIMITED on SAF grants, else DENIED (`no_document_access`) — implemented engines, honest gating. OTHER: DENIED (`no_other_format_engine`) — no published format, no fake scan.
- `StorageCapabilityResolver` returns a non-denied verdict for DOCUMENT/ARCHIVE (the Files-trash probe self-authorizes per volume); `ActiveMediaIndex` gained the `MediaStore.Files` collection for DOCUMENT/ARCHIVE/OTHER identity checks.

### 1.7 Genuine bounded previews (`CandidatePreviewGenerator.kt`)

- Documents/archives bypass the bitmap cache into a dedicated lane: PDF first page rendered with `PdfRenderer` (white background, JPEG, bounded width; encrypted PDFs → unavailable `encrypted`); TXT/CSV/RTF text excerpts (UTF-16-BOM aware, strict-UTF-8→Latin-1 fallback, RTF flattened to plain text, ≤8000 chars); OOXML/ODF package text (`word/document.xml` etc., `content.xml`, tags/entities stripped); ZIP listings (`entries=/totalUncompressed=/encrypted=` + per-entry name/size/method, names flattened, ≤512 entries).
- Encrypted content → `encrypted` unavailable reason; legacy DOC/XLS/PPT and unknown → `metadata_only`; IO failures → `io_error`. Nothing is executed, extracted to user-visible paths, or substituted with stock imagery. Previews remain hash/length-gated against the candidate's own bytes per the Phase 4A rules.

### 1.8 Presentation — complete multi-file home (design preserved)

- Approved charcoal/emerald/champagne home preserved. **Recover All Files** remains dominant. Entries: Photos, Videos, Audio, **Documents**, **Other files** (archive scope), and the existing **Settings** access (header + documents access row routes to Settings for folder grants).
- Results organisation: filter chips gain **Documents** and **Archives**; rows show format-icon tiles for documents/archives (PDF rows render the genuine first page), page counts, and an "Encrypted" tag; details sheets show Type/Category (incl. Document/Archive), Pages, and Encryption ("Password-protected") facts, plus the genuine bounded text excerpt or ZIP listing for document/archive candidates. Type labels cover PDF/DOC/DOCX/XLS/XLSX/PPT/PPTX/TXT/CSV/RTF/ODT/ODS/ODP/ZIP.
- Diagnostics: per-source rows gain `encrypted=`/`unsupported=`; aggregate rows "Encrypted files identified" and "Unsupported formats rejected". All values are measured counters (zero when a lane never ran); the coordinator aggregates both counters into `RecoveryDiagnostics` and `ScanTerminatedEvent`.

### 1.9 Restoration (unchanged honesty)

General copy restore remains Phase 8. Walk-surfaced documents/archives are ineligible with no restore action offered; the Files-trash lane is discovery-only (CONDITIONAL, §1.5). Only the established MediaStore trash restore-in-place (photos/video/audio, Phases 2/4A) offers restoration in this build.

## 2. Evidence and honesty rules (unchanged vocabulary)

E1 "Confirmed in Trash" (MediaStore `IS_TRASHED = 1`) remains the only verified-deleted tier — now also probed for Files, with restoration honestly withheld where no handler is established. Walks publish only E3 "Copy found" (`POSSIBLE_SURVIVING_COPY`, deletion NOT confirmed) for backup-provenance documents/archives, or E4 thumbnail/cache classes. Ordinary existing files — including ordinary documents in Downloads, messaging folders, or backup folders without qualifying provenance — never appear as recovered. Encrypted files are identified as encrypted, unsupported formats (RAR/7Z/DDOC-style unknowns) are counted as unsupported, and neither is ever dressed up as a recovered readable file.

## 3. Known limitations (honest, carried forward)

- **E1 Files-trash visibility unconfirmed on physical devices** — the lane is probe-gated and CONDITIONAL (discovery only, INELIGIBLE restore). Owner verification item §7.
- **Legacy OLE (DOC/XLS/PPT) validation is structural** (header + directory names). A genuine synthesized OLE directory fixture is impractical in unit tests, so prepared tests cover signature routing and non-validation of bare headers; full DOC/XLS/PPT fixtures are an owner/device verification item.
- **RAR/7Z unsupported** (counted honestly); ZIP encryption identified but never decrypted; PDF encryption identified but never opened.
- **CSV/TXT boundary is heuristic** (content-based modal-comma rule) — disclosed, never extension-based.
- **Intra-container carving continuation** remains Phase 9 work; **binary carving stays photo-only**.
- **Execution verification deferred** (below): source ≠ proven device recovery.

## 4. Tests (prepared — none executed)

Previously valid tests preserved; constructions updated only where v8 required new DTO fields (same zero values they asserted before). Evaluator tests updated for the implemented DOCUMENT/ARCHIVE engines (Phase 5A semantics: DENIED without access, LIMITED on SAF, engineImplemented = true; OTHER still unimplemented).

New Kotlin:
- `DocumentValidationTest` — genuine PDF with measured page count; corrupted header rejected; truncated PDF rejected; encrypted PDF flagged honestly; DOCX validates as document (never plain ZIP); ODT validates as document; plain ZIP is not a document; corrupted ZIP entry never validates; TXT/CSV/RTF content classification; binary bytes are not text; empty file truncated; bare OLE header never validates; random bytes unsupported (never fabricated); archive lane rejects document packages; archive lane accepts genuine ZIP; RAR/7Z signatures unsupported; ZIP-slip entry names are data only (validation writes nothing); registry format sets match validator support exactly.
- `WalkDocumentLaneTest` — ZIP local-header/empty-archive → DOCUMENT container; RAR/7Z → ARCHIVE lane; PDF at offset 0 and within prefix tolerance → DOCUMENT; OLE signature → DOCUMENT; plausible text and UTF-16LE-BOM text → DOCUMENT; binary junk and short heads route nowhere; media signatures still route through the media lane (regression guard).
- BACKUP_SHARED regression coverage remains in `WalkPhase5Test` (unchanged).

New Dart (`phase5a_v8_models_test`): contract version 8 consistency; RTF/ODT/ODS/ODP bridge↔domain mapping; candidate `encrypted` round-trip (true and false); diagnostics encrypted/unsupported counters flow DTO→domain; absent counters stay zero. The Phase 5 v7 test's literal contract expectation was updated to assert agreement with the live bridge version.

## 5. Bridge contract v8 (additive; full audit)

Changed because encrypted identification, unsupported-format accounting, and the RTF/OpenDocument formats cannot be represented honestly in v7:

- Schema (`pigeons/recovery_api.dart`): `FileFormat` gains `rtf`, `odt`, `ods`, `odp`; `CandidateDto.encrypted` (required `bool`); `encryptedFileCount` + `unsupportedFormatCount` (required `int`) on `SourceOutcomeDto`, `ScanTerminatedDto`, `DiagnosticsDto`; `recoveryContractVersion` 7 → 8.
- Regenerated both sides with pinned Pigeon (`dart run pigeon --input pigeons/recovery_api.dart`); generated files not hand-edited (Dart side verified: `recoveryContractVersion = 8`).
- Kotlin: `RECOVERY_CONTRACT_VERSION = 8`; RTF/ODT/ODS/ODP in model enums + `FileCategories` (MIME: `application/rtf`, `application/vnd.oasis.opendocument.text/spreadsheet/presentation`); `CategoryEngines.isImplemented` DOCUMENT/ARCHIVE = true, OTHER = false; `implementedDocumentFormats={PDF,DOC,DOCX,XLS,XLSX,PPT,PPTX,TXT,CSV,RTF,ODT,ODS,ODP}`, `implementedArchiveFormats={ZIP}`; `ContentValidationResult.encrypted`; `RecoveryCandidate.encrypted`; counters on `SourceOutcome`/`RecoveryDiagnostics`/`ScanTerminatedEvent` with coordinator aggregation; `DtoMapper` format branches + candidate/outcome/diagnostics/terminated mappings.
- Dart: domain `FileFormat` + both conversion switches; `RecoveryCandidate.encrypted`; counter fields on `SourceOutcome`/`Diagnostics`/`ScanTerminatedEvent` with `fromDto` wiring; multi-file home entries, filter chips, type labels, document facts, text-preview hero, diagnostics rows.
- Negative audits: exhaustive `FileFormat` switches grepped on both sides (Kotlin `toDto`, Dart `toDomain`, UI type-label switch extended); DTO required-field sweep across Kotlin/Dart tests and fixtures (v8 fields added with the same values the tests asserted); duplicated-argument scan of regex-patched Dart test files.

## 6. Files changed

Production: new `engine/validation/ArchiveValidation.kt` (strict ZIP/ZIP64 central-directory validator + shared `ZipPackageReader`), new `engine/validation/DocumentValidation.kt` (PDF/OLE/OOXML/ODF/text/RTF/CSV), new `engine/sources/MediaStoreFilesTrashSource.kt` (E1 Files lane, CONDITIONAL); modified `Enums.kt`, `FileCategories.kt`, `CapabilitySnapshot.kt`, `RecoveryCandidate.kt`, `RecoveryEvent.kt`, `ValidatorRegistry.kt` (model v8), `WalkLogic.kt` (document lane sniffer), `FileWalkEngine.kt` (document/archive branches + fallback rule + counters), `WalkSources.kt` (validator pass-throughs, multi-category descriptors), `RecoverySource.kt`/`RecoverySourceRegistry.kt` (multi-category descriptors + ANY-category scope matching), `ActiveMediaIndex.kt` (Files collection), `CategoryAccessEvaluator.kt`, `StorageCapabilityResolver.kt` (access gating), `CandidatePreviewGenerator.kt` (document/archive preview lane), `RecoveryEngine.kt` (wiring), `RecoveryCoordinator.kt` (counter aggregation), `DtoMapper.kt`, `pigeons/recovery_api.dart` + regenerated `RecoveryApi.g.kt`/`recovery_api.g.dart`, Dart `recovery_models.dart`, `recovery_screen.dart`, `diagnostics_screen.dart`. Tests: new `DocumentValidationTest.kt`, `WalkDocumentLaneTest.kt`, `phase5a_v8_models_test.dart`; v8 field updates in `DtoMapperTest.kt`, `CategoryAccessEvaluatorTest.kt`, `MediaCategoryEvaluationTest.kt`, Dart service/model tests and `support/fixtures.dart`; this report and `docs/MILESTONE_1_VERIFICATION_PLAN.md`. Untracked exclusions untouched (`.dart-tool/`, `.local/`, `pubspec.lock`, `uploads/`).

## 7. Outstanding verification (DEFERRED — project owner)

Execution verification is reserved for the project owner. Nothing was compiled, analysed, unit-tested, built, emulated, or device-run in this phase. Source-level audits performed instead: anchor-counted patches, DTO required-field sweeps, exhaustive-switch audits, duplicate-argument scans of patched test files, escape-sequence review of the preview lane, coordinator aggregation wiring review, and category-isolation/fallback-rule review. The consolidated owner plan — build steps, the full prepared test suites, and the physical-device matrix (emulated primary, removable SD, SAF-only, permission-denied, no-trash configurations) — is in **`docs/MILESTONE_1_VERIFICATION_PLAN.md`**. Phase 6 (any further scope) remains forbidden until that verification passes. This report distinguishes implemented source from proven recovery throughout.
