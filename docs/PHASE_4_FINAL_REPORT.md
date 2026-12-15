# Phase 4 Final Report — Advanced Embedded Binary Image Carving

**Status: IMPLEMENTED (source level). Execution-based verification DEFERRED — RESERVED FOR PROJECT OWNER** (milestone-deferred until after Phase 5A; nothing in this phase has been built, analysed, unit-tested, run on an emulator/device, packaged, or CI-checked).

Phase 4 continues directly from the local Phase 3 commit
`4d028c35235610b5114cbd5bd98073d27171fa9d` (parent
`a27a2ef0d76f7fcfeeef5bdc2c149183969b1e59`, not pushed). The exact Phase 4 commit hash is reported separately in the handover message. No push has been made. Phase 4A (video/audio carving) has **not** been started.

---

## 1. Summary

Phase 4 adds a bounded, streaming binary-artifact carving engine that recovers genuine image data **embedded inside legitimately accessible binary files** — gallery thumbnail databases, cache containers, temp/extensionless artifacts, concatenated streams, and EXIF thumbnails — on top of the existing architecture: the same source registry, capability evaluation, coordinator, candidate store, Phase 2 validation pipeline, preview generator, and bridge.

A carved candidate is published only when **both** gates pass:

1. **Structural parse** — the format-specific parser walks the actual container structure (JPEG markers/entropy, PNG chunks with CRC, GIF sub-blocks, WebP RIFF tiling, ISO-BMFF box tiling) to an exact terminator with measured dimensions.
2. **Genuine decode validation** — the exact `[offset, offset+length)` byte range is reopened from the authorised container and streamed through the unchanged Phase 2 pipeline (SHA-256 + header parse + sampled decode probe).

A signature match alone publishes nothing. Carved evidence is capped at **E3** (`POSSIBLE_SURVIVING_COPY`, "Copy found — deletion not confirmed") or **E4** (`CACHED_OR_THUMBNAIL`, "Thumbnail copy"/"Cache copy" by measured size) — validity alone never mints E1/E2 deletion evidence. Embedded candidates are restore-ineligible until the Phase 8 restoration handler.

## 2. Carving techniques

| Technique | Implementation |
|---|---|
| Streaming signature scan | 256 KiB chunks, 16-byte tail overlap, each signature reported exactly once even across chunk boundaries; byte-exact absolute offsets |
| Signatures | JPEG SOI, PNG signature, GIF87a/89a, WebP `RIFF....WEBP`, HEIF/AVIF `ftyp` brands (hint-carrying) |
| Structural parsers | JPEG marker walk with entropy scan (stuffed bytes, restart markers, progressive rescans); PNG chunk walk with CRC-32 and IEND; GIF block walk to trailer; WebP RIFF/chunk tiling with VP8/VP8L/VP8X measured dimensions; conservative ISO-BMFF box tiling (`ftyp`+`meta`+media) |
| Bounded segment reader | Random-access reopen per parse; at most 128 MiB per segment; absolute positions tracked for every byte |
| Cursor discipline | After a published/active-excluded segment the cursor advances past it (disjoint, non-overlapping publication); after a decode-gate failure it advances one byte so nested candidates remain reachable; identity claims still prevent duplicate publication |
| Multiple images per container | Independent segments at successive offsets in one container publish individually |
| Nested EXIF thumbnails | First APP1/Exif segment captured during JPEG parse; thumbnail extracted and independently validated (see §5) |
| Rejection accounting | Invalid (malformed/self-contradictory), truncated (EOF/bounds before terminator), and valid-but-undecodable outcomes are counted separately — never silently dropped |

Signatures that appear inside other data (false positives) are attempted, fail structural parse or the decode gate, and are counted — they never publish.

## 3. Discovery (authorised lanes only)

The carving source (`binary_artifact_carving_images`) reuses the Phase 3 traversal substrate and probes — never assumes — three lanes:

1. **Legacy volume seeds** (DCIM, Pictures, Android/media) on volumes the platform exposes, probe-gated per seed (`RootProbe`), with seed-root confinement (symlinks escaping the authorised root are rejected and counted).
2. **User-granted SAF trees** — re-listed and re-probed at scan start; revoked/unreadable trees degrade to counted inaccessible locations.
3. **MediaStore-indexed cache/thumbnail media** — a bounded per-volume query (`RELATIVE_PATH LIKE %thumbnails%/%cache%`) opened through content URIs. This is the modern scoped-storage lane: the source uses whatever the platform legitimately indexes instead of assuming raw paths are accessible or inaccessible.

**Artifact-provenance eligibility** is applied before a single byte is scanned. A file is opened for carving only when its name/location plausibly marks it as a recovery artifact: binary container extensions (`.db`, `.dat`, `.bin`, `.blob`, `.cache`, `.idx`, `.thumb*`), no usable extension, `.nomedia` trees, dot-directories, temp directories, or thumbnail/cache path segments or name tokens. Package/archive/document/other-media extensions (`.apk`, `.zip`, `.pdf`, `.mp4`, …) are excluded outright, as are restored-output trees. Ordinary gallery files are never carved: a container whose canonical path is itself active gallery media is excluded before scanning, and whole-file segments are never published by the carving source (the Phase 3 file lanes own whole images).

Explicitly excluded, as required: private app directories, `Android/data`/`obb`, system partitions, installation resources, the app's own preview cache, prior restored outputs, unrelated graphical assets, and encrypted containers without legitimate access. No security boundary is bypassed; no `MANAGE_EXTERNAL_STORAGE`, root, Shizuku, or elevated ADB is used or requested. No claim of unrestricted recovery from deleted internal-storage blocks is made anywhere in the product.

## 4. Formats

| Format | Structural validation | Dimensions | Notes |
|---|---|---|---|
| JPEG | SOI, marker lengths, SOF ≥1 frame, SOS entropy termination at EOI | SOF | Progressive multi-scan supported; restart markers and stuffed bytes handled |
| PNG | Signature, IHDR-first, per-chunk CRC-32, zero-length IEND | IHDR | Chunk lengths overflow-guarded |
| GIF | GIF87a/89a header, LSD, GCT/LCT sizing, extension/image sub-block walk, trailer `0x3B` | LSD | LZW minimum-code sanity (2–8) |
| WebP | RIFF/WEBP, RIFF length tiling, chunk bounds, odd-size padding | VP8/VP8L/VP8X bitstream read (best effort; decode gate authoritative) | Animated/chunk variants tile identically |
| HEIF/HEIC/AVIF | ISO-BMFF: `ftyp` with compatible major brand, box tiling to a clean boundary, `meta` + `mdat` required | — (decode gate measures) | Conservative: published only when the decode gate accepts the segment on-device; otherwise rejected honestly, never implied |

BMP and RAW are not implemented and not advertised. Video/audio embedded recovery is Phase 4A, deliberately not begun.

Every format passes the same Phase 2 decode gate (sampled bounds + decode probe, HEIF/AVIF via the existing ImageDecoder fallback inside the validator). A structurally valid segment the platform cannot decode is counted and rejected — never published as recoverable.

## 5. EXIF embedded thumbnails

For eligible JPEG hosts (embedded segments and whole-file artifacts), the first APP1 `Exif\0\0` segment captured during structural parsing is handed to a pure, bounds-checked EXIF/TIFF extractor:

- TIFF byte order (`II`/`MM`), magic 42, IFD0 walk, IFD1 `JPEGInterchangeFormat` (0x0201) + `JPEGInterchangeFormatLength` (0x0202) as LONG scalars, IFD0 orientation (SHORT, defaulting to 1 when absent/invalid).
- Every offset/length is overflow-safe checked against the APP1 payload; malformed metadata yields no extraction — never a guess.
- The extracted byte range is then decode-validated through the same pipeline and published as **E4 at its true measured dimensions** (never upscaled, never presented as an original).

**Active-photo safeguards (layered):** an active-path container is excluded before scanning; a host segment that byte-matches active media suppresses its own EXIF extraction; whole-file hosts with a same-size active bucket must pass a hash comparison before any derived thumbnail publishes; the thumbnail's own hash is checked against the active index; and the Phase 3 name/dimension thumbnail tie still applies. A full image is never disguised as its own thumbnail (thumbnail must be strictly smaller than its host), and an active gallery photo's thumbnail is never presented as recovered.

## 6. Validation, evidence, and identity

- **Pipeline reuse:** carved ranges are validated by the genuine Phase 2 validator (`ResolverCandidateContentValidator` over a range-limited opener): streaming SHA-256, header parse, sampled decode. The validator measures size/dimensions; nothing is assumed from container names.
- **Evidence:** cache/thumbnail-provenance segments → E4 `CACHED_OR_THUMBNAIL`; other artifact-provenance segments → E3 `POSSIBLE_SURVIVING_COPY`. The coordinator's conservative classifier remains a backstop (invalid → INVALID; byte-identical to active → EXISTING_MEDIA).
- **Embedded locators:** `(host locator, containerOffset, containerLength)` with `LocatorKind.EMBEDDED_IN_CONTAINER`. Candidate invariants require host + non-negative offset + positive length together.
- **Identity (FR-21 preserved):** publication identity is container identity + validated byte range; claims go through the shared cross-source `WalkIdentityRegistry`, so the same segment rediscovered via overlapping lanes (legacy/SAF/MediaStore) publishes once. Distinct artifacts with identical bytes are preserved and grouped by SHA-256 as before (`identicalContentExtraCopies` counts presentation-independent extra copies). Category, source, location, evidence, and content identity remain independent fields.
- **Classification vocabulary:** complete decodable embedded images, genuine embedded thumbnails, and cache copies publish (E3/E4 as above); incomplete/corrupt fragments and active/ordinary material never publish as recoverable.

## 7. Inherited Phase 3 corrections (all nine, verified in source)

1. **Active index completeness:** `ActiveMediaIndex.complete` is computed only when every indexable volume is covered and no truncation occurred; the API 24–28 legacy fallback must cover the primary collection or completeness is false. Capped/interrupted/partial/failed indexes are never "complete".
2. **MediaStore absence ≠ deletion:** the coverage-gated `STANDARD`-location publication path was **abolished** — `WalkPublicationLogic.decide` no longer takes a coverage flag and always rejects STANDARD locations for hidden/cache walk sources. Meaningful artifact provenance is required for E3/E4.
3. **Explicit partial-coverage reporting:** budgets (directory entries, files inspected, files traversed, active-hash comparisons, container bytes, signature attempts) set explicit truncation flags and counters surfaced in outcomes/diagnostics.
4. **Continuation:** `WalkCheckpointStore` persists per-source traversal positions in-memory; a budget-truncated or cancelled walk saves its position, a completed walk clears it, and a fresh scan clears stale state. `ScanRequest.continueIncomplete` (bridge v5) resumes without silently losing coverage. The results UI offers "Continue incomplete scan" only when a terminal explicitly reports `walk_budget_reached`.
5. **Root confinement:** the legacy walker tracks the canonical seed root; symlinked directories/files escaping it are rejected and counted inaccessible.
6. **Exhausted active comparisons:** when the same-size hash budget is spent, the relationship is recorded as unknown (`activeComparisonBudgetExhausted`) in both the walk processor and carving processor — never assumed absent.
7. **Traversal accounting:** both walkers count `filesSeen`, enforce `maxFilesTraversed`, honour skip-remaining on continuation, and the SAF walker filters `.`/`..` document segments.
8. **Modern shared-media access reviewed:** the MediaStore content-URI lane (above) replaces any blanket assumption about raw-path accessibility under scoped storage; pre-API-29 fallbacks use the deprecated no-arg collection URI with isolated failure.
9. **Prepared vs executed tests:** all Phase 4 tests are prepared JVM/Dart tests with deterministic synthetic fixtures; none have been executed (see §11). Prior Phase 3 tests were updated for the changed publication gate (STANDARD always rejects; `ordinaryVisibleFileIsRejectedEvenWithCoverage`).

Deletion-evidence and identity safeguards were not weakened anywhere: E1/E2 paths are untouched, and the coordinator classifier backstop still demotes byte-identical actives.

## 8. Performance and budgets

Background I/O only (coordinator IO scope), streaming everywhere — containers are never loaded whole:

| Budget | Value |
|---|---|
| Signature scan chunk | 256 KiB (16-byte overlap) |
| Max container bytes scanned | 512 MiB per container (budget-reported) |
| Max segment size | 128 MiB |
| Signature attempts per container | 5,000 (budget-reported) |
| Matches retained per container | 100,000 |
| Walk depth / inspected / traversed (carving source) | 6 / 5,000 / 80,000 |
| Active-hash comparisons | shared Phase 3 budgets (100/scan/source, ≤3 rows/candidate) |
| EXIF APP1 extraction cap | 70,000 bytes |

Cancellation is cooperative (`checkActive` per chunk, per match, per validated segment) with reliable terminal states from the coordinator. Publication is progressive (candidates emit as segments validate). No progress is fabricated: progress events carry real inspected counts only. The ~10–15 s typical-scan target is a design aspiration for credentialed devices, not a measured claim; budgeted truncation is always disclosed rather than papered over by timing tricks. Consecutive scans are safe: identity claims are session-scoped and the index invalidates per scan.

## 9. Preview and results presentation

**Preview reopening (Phase 4):** embedded candidates are decoded from their actual byte range — the host is reopened (file path or content URI by scheme), skipped to the exact offset, and length-limited. Before any decode, the preview generator streams the range and verifies its SHA-256 and exact length against the candidate; deleted containers, revoked SAF grants, ejected storage, short reads, and changed bytes all fail closed with an honest `segment_changed`/`io_error` reason. The preview cache fast-path is bypassed for embedded candidates so a stale byte state can never be served. The whole-source ImageDecoder fallback is never used for embedded ranges (it would decode the wrong bytes). Orientation, sampling, cache pruning, and honest unavailable reasons are unchanged from Phase 2/3.

**Results UI (charcoal/emerald/champagne-gold, unchanged design system):** carved candidates integrate into the genuine results grid with the frozen evidence badges (Confirmed in Trash · Copy found · Thumbnail copy · Cache copy · …), true measured dimensions, and a domain micro-label plus an `Embedded` token. The details sheet adds "Recovered from — Inside another file". Byte offsets appear **only** in Diagnostics. Carved candidates are restore-ineligible (Phase 8), so no restore affordance is offered. The empty-result copy now also covers the carving source honestly, and the "Continue incomplete scan" affordance appears only after a budget-reached terminal with explanatory copy.

## 10. Diagnostics (bridge contract v5)

Contract version 4 → **5** (Pigeon schema regenerated; Kotlin model, DTO mapper, Dart domain, and the pinning test all updated). New per-source and aggregated counters, summed by the coordinator into both `RecoveryDiagnostics` and `ScanTerminatedEvent`:

`containersDiscovered`, `containersInspected`, `bytesScanned`, `signatureMatches`, `structurallyValidSegments`, `invalidSegments`, `truncatedSegments`, `embeddedImagesValidated`, `embeddedThumbnailsValidated`, `activeComparisonBudgetExhausted`, `budgetLimitEvents`.

The Diagnostics screen shows a Phase 4 section (labelled rows incl. actual bytes scanned and elapsed time from the existing snapshot) **only when carving actually ran**, plus per-source finished lines. No sensitive contents or paths are ever sent or displayed; offsets exist only inside candidates/diagnostics numerics, never host paths in UI text.

Also fixed while wiring v5: the Dart diagnostics-reconciliation backstop (`_finalizeFromDiagnostics`) now forwards Phase 3 walk counters and the new carving counters into the terminal event instead of zeroing them.

## 11. Tests (prepared — none executed)

**New Kotlin (JVM) suites:**
- `BinaryCarvingEngineTest` — JPEG/PNG/GIF/WebP (VP8/VP8L/VP8X)/HEIF-AVIF structural fixtures with exact lengths/dimensions; truncated vs invalid discrimination; CRC corruption; false signatures; chunk-boundary signatures exactly once (64-byte chunks); multiple images per container in order; budget-limit reporting; bounded segment reads.
- `ExifThumbnailExtractorTest` — LE/BE extraction with orientation; missing IFD1, out-of-bounds offset/length, SHORT-typed offset, bad prefix/magic, truncation → null; invalid orientation falls back to 1.
- `BinaryCarvingProcessorTest` — E3 hidden-DB publication with exact range; E4 thumbnail-store publication; ordinary gallery JPEG and `.apk` ineligibility; active container path pre-scan exclusion; active hash match excludes segment **and** skips its EXIF lane; whole-file JPEG publishes only its genuine EXIF thumbnail; decode-gate failure advances cursor to the next segment; multiple segments + identity-claim dedup on rescan; exhausted active-comparison budget disclosed; false-signature accounting.
- `RecoveryCoordinatorTest` (extended) — carving counters aggregate into both the terminal event and diagnostics; `continueIncomplete` threading.

**Updated existing suites:** `WalkLogicTest` (coverage parameter removed; STANDARD always rejects), `WalkFileProcessorTest` (ordinary visible file rejected even with coverage), `DtoMapperTest` (contract pin 5; `continueIncomplete` mapping both ways).

**New/updated Dart tests:** DTO→domain mapping asserts for all eleven carving counters (outcome + terminated), `ScanRequest.continueIncomplete` DTO forwarding, controller forwarding to the host request, MediaStore-lane-independent diagnostics rows shown/hidden, embedded candidate labelled `Embedded` with no offset text anywhere in row or details, and the continue-incomplete affordance appearing only after `walk_budget_reached` and forwarding the flag on tap. Test fixtures were updated for the v5 DTOs (carving counter parameters, locator-aware candidate builder).

Synthetic fixtures use known byte layouts and (where asserted) hashes computed in-test; they prove parser/processor logic only. **No test has been executed**; synthetic coverage is not device evidence.

## 12. Files changed

**New (engine):** `sources/BinaryCarvingEngine.kt` (scanner, segment parsers, bounded reader, segment-validation bridge), `sources/CarvingSource.kt` (source + processor + MediaStore lane + eligibility), `sources/ExifThumbnailExtractor.kt`.
**New (tests):** `BinaryCarvingEngineTest.kt`, `BinaryCarvingProcessorTest.kt`, `ExifThumbnailExtractorTest.kt`.
**Modified (Kotlin):** `model/RecoveryEvent.kt`, `model/CapabilitySnapshot.kt` (contract v5, `continueIncomplete`), `sources/WalkLogic.kt` (STANDARD abolition), `sources/ActiveMediaIndex.kt` (complete semantics), `sources/FileWalkEngine.kt` (carving counters, checkpoint store, exhausted-budget accounting, root confinement, traversal/skip accounting), `sources/WalkSources.kt` (handler hook, checkpoint resume/save/clear), `sources/RecoverySource.kt` (context flag), `coordinator/RecoveryCoordinator.kt` (counter aggregation, flag threading), `preview/CandidatePreviewGenerator.kt` (embedded reopening + integrity gate), `bridge/DtoMapper.kt` (v5 mappings), `RecoveryEngine.kt` (composition), generated `bridge/RecoveryApi.g.kt`.
**Modified (bridge/Dart):** `pigeons/recovery_api.dart` (v5 schema), generated `lib/bridge/recovery_api.g.dart`, `lib/domain/recovery_models.dart`, `lib/state/scan_controller.dart`, `lib/features/diagnostics/diagnostics_screen.dart`, `lib/features/recovery/recovery_screen.dart`.
**Modified (tests):** list in §11 plus `test/support/fixtures.dart`, `test/bridge/recovery_service_test.dart`, `test/domain/multi_file_models_test.dart`, `test/state/scan_controller_test.dart`, `test/ui/app_screens_test.dart`.

## 13. Limitations and outstanding verification

- **Verification is DEFERRED — RESERVED FOR PROJECT OWNER** until after Phase 5A: no compile, analysis, test execution, emulator/device run, APK/AAB build, or CI has occurred at any point in Phase 4. All results above are source-level only; compile defects (imports, coroutine signatures, Pigeon generation consistency, Dart widget expectations) may still exist and must be caught by the owner's execution milestones.
- HEIF/AVIF carving is deliberately conservative: box tiling + decode gate. On devices whose sampled HEIF/AVIF decode fails, such segments are rejected and counted, not published. Animated HEIF sequences and multi-image HEIF files are out of scope.
- The MediaStore lane can only reach files the platform indexes and the app may read with its granted photo access; unindexed scoped-storage cache files remain reachable only via user-granted SAF trees or the legacy plane where available. The carving source is gated on the media plane (`ANY_PHOTO_ACCESS`); a SAF-only user without photo permission still gets the Phase 3 SAF walk source, but not carving.
- Per-container caps (512 MiB scanned, 5,000 attempts) are disclosed via `budgetLimitEvents`; continuation resumes traversal-level checkpoints and does not re-scan a capped container beyond its caps.
- Whole-file images inside eligible containers are intentionally not published by the carving source (Phase 3 file lanes own them); their EXIF thumbnails may still publish under the active-match guards.
- EXIF extraction requires spec-typed LONG offset/length; non-conforming writers that use SHORT scalars yield no extraction (safe-direction miss).
- Restoration of carved candidates remains ineligible until the Phase 8 restoration handler; previews are available now, restore is not implied anywhere in UI or copy.

**Phase 4 stops here. Phase 4A has not been started.**
