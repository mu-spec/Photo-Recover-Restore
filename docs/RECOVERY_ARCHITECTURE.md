# RECOVERY ARCHITECTURE — Kotlin Engine + Flutter Shell

> **Phase:** 0 (design only — no production engine code is written in this phase)
> **Companion docs:** MASTER_PRD.md · RECOVERY_TECHNIQUE_MATRIX.md · GLOBAL_DEVELOPMENT_RULES.md

---

## 1. Architectural principles

1. **Evidence before presentation.** Nothing reaches the UI without passing
   validation + classification (§6). The UI renders verdicts; it never invents them.
2. **Native truth, Flutter presentation.** All storage, permission and filesystem
   facts come from the Kotlin engine. Dart owns navigation, rendering and interaction.
3. **Streaming everywhere.** Bounded buffers, paginated cursors, incremental hashing.
   Memory footprint is independent of library size (within sane limits).
4. **Cancellation is a first-class citizen.** Every long operation accepts a cancel
   token and terminates promptly with an honest terminal state.
5. **No silent anything.** No silent truncation, no silent failures, no silent
   deduplication deletes, no silent permission degradation.
6. **Offline by construction.** No network permission exists to abuse; engine modules
   have no dependency on connectivity.
7. **Testability by fixture.** Each pipeline stage is pure enough to test against
   artificial files (`validation/fixtures`) without a device, and against controlled
   device scenarios (REAL_DEVICE_VALIDATION_PLAN.md).

## 2. Module map (Kotlin recovery engine)

Package root (proposed, frozen in Phase 1): `app.photorecovery.engine.*`

| Module | Responsibility | Key outputs |
|---|---|---|
| `capability` | Device/OS capability profile: SDK level, permission states (none/legacy/full/selected), volumes, trash support, HEIF decode support, SAF grants held | `CapabilitySnapshot` (immutable, versioned) |
| `volumes` | Storage-volume discovery via `StorageManager.getStorageVolumes()` + `Environment` roots; state (mounted/read-only), MediaStore volume names, removable flag | `VolumeDescriptor[]` |
| `sources` (registry) | Pluggable recovery-source adapters implementing one interface (§4); registry decides which sources are authorised for the current capability snapshot | `RecoverySource[]` |
| `coordinator` | Unified scan coordinator: single job lifecycle, bounded concurrency, progress events, cancellation, per-source accounting, terminal state computation | `ScanSession`, `ScanProgress`, `ScanResult` |
| `media` | MediaStore access: paginated queries (active + trashed), per-volume collections, cursor hygiene, URI minting | `MediaRow` streams |
| `fs` | Bounded filesystem walk of authorised roots (hidden/`.nomedia`/temp dirs), extensionless sniffing candidates, symlink-cycle and depth/size guards | `FileCandidate` stream |
| `carving` | Streaming structural parsers/carvers for JPEG/PNG/WebP/HEIF inside accessible files & containers; nested-archive extraction; cross-buffer reassembly (§7) | `CarvedCandidate` with validation verdict |
| `validate` | Image structural validation + decode probe + quality assessment (true dimensions, bytes, truncated flag, thumbnail-class flag) | `ValidationVerdict` |
| `classify` | Anti-fake classifier (§6): evidence tiering, active-media exclusion, relevance filtering (icons/stickers/ads), source-domain assignment | `ClassifiedCandidate` |
| `dedup` | SHA-256 exact grouping; perceptual-hash similarity grouping (review-only); active-set intersection | `DedupGroups` |
| `restore` | Byte-preserving restoration (§8), integrity verification, collision handling, history writes | `RestoreReport` |
| `bridge` | Typed Flutter ↔ Kotlin contract (§9) | DTOs + channels |
| `diag` | On-device diagnostics (counts, timings, failure reasons) — local only, exportable only by explicit user action | `DiagnosticsSnapshot` |

**C/C++ note:** permitted only for a proven hot spot (e.g. a JPEG entropy-scan or
perceptual-hash kernel) after Kotlin profiling in Phase 5/10 shows a real need.
Any native code must ship 16 KB-aligned for `arm64-v8a` + `x86_64` and pass the
Play alignment checks. Prefer Kotlin/JVM + platform codecs first.

## 3. Capability and permission management

### 3.1 CapabilitySnapshot (computed at scan start, refreshed on resume)
- `sdkInt`, `brand/model` (for OEM-bin guidance only), 16 KB device page size (diagnostic).
- Photo access state — exactly one of:
  - `LEGACY_FULL` (API ≤ 32 with `READ_EXTERNAL_STORAGE`)
  - `FULL` (API 33+ `READ_MEDIA_IMAGES` granted)
  - `SELECTED` (API 34+ `READ_MEDIA_VISUAL_USER_SELECTED` — user picked a subset)
  - `NONE`
- Trash query support (API 30+ and provider behaves — probed, not assumed).
- Volumes: each with `volumeName` (MediaStore), mounted state, removable, SAF grant?
- All-Files-Access state **only if** the release variant declares it (default: absent).
- HEIF/AVIF decode capability via `ImageDecoder.isMimeTypeSupported(...)` probes.

### 3.2 Rules
- Permissions are requested **in context** (when the user taps Recover Photos), never
  at cold start.
- `SELECTED` is a supported mode, not an error: MediaStore queries return only the
  selected subset; the UI says so plainly (“You selected N photos — recovery covers
  those plus other accessible storage”) and offers “Allow full access” / re-select.
  Filesystem/SAF sources remain available within their own grants.
- Permission changes between `onStart`/`onResume` are re-read; a scan whose capability
  collapses mid-flight ends **Partial** with the reason named, never crashes, never fakes completion.
- Every source adapter declares its required capability; the coordinator simply does
  not schedule unauthorised sources and reports them as `SKIPPED_NOT_AUTHORISED`
  (visible in diagnostics/assistant copy, not hidden).

## 4. Recovery source registry

One interface, many adapters. Each adapter: `id`, `domain(s)`, `requiredCapability`,
`requiresUserGrant`, `scan(ctx, sink): SourceOutcome`.

| Adapter | Domain(s) | Technique ref |
|---|---|---|
| `MediaStoreTrashSource` | its source folder domain (see §5 mapping) | T-01 |
| `OemBinFileSource` | per platform bin location | T-02 |
| `ActiveExclusionIndexer` *(not a result source — builds the exclusion set)* | — | T-19 |
| `MediaStoreSurvivorSource` *(indexed-but-not-active edge cases)* | Multiple | T-03/T-04 |
| `VolumeWalkSource` (hidden/`.nomedia`/temp/extensionless, per volume) | Multiple | T-04–T-06 |
| `SharedMediaSource` (messaging/public folders via MediaStore + paths + SAF) | 4 Messaging | T-15 |
| `CacheThumbnailSource` (accessible caches, `.thumbnails`, EXIF thumbs, cache blobs) | 5 Cache/Thumbnails | T-07/T-08 |
| `CarvingSource` (inside files/containers handed over by other sources) | inherits host domain | T-09–T-14 |
| `ArchiveBackupSource` (user-accessible backups/archives, nested images) | 6 SD/Other or 7 Unknown | T-16 |
| `SafTreeSource` (user-granted trees on any volume) | mapped by path rules (§5) | T-04/T-15 |

Sources stream candidates into the coordinator; none of them decides final labels.
Classification is centralised so labelling rules cannot drift per-source.

## 5. Source-domain assignment (the seven mutually exclusive domains)

Order of precedence (first match wins); every candidate lands in exactly one domain:

1. **Gallery / Camera** — `DCIM/`, `Pictures/` (non-screenshot), camera subfolders; MediaStore `RELATIVE_PATH` under DCIM/Pictures.
2. **Downloads / Saved** — `Download/`, `Documents/` saved images, `Pictures/` saved-export subfolders not covered above.
3. **Screenshots** — `Pictures/Screenshots` (and OEM equivalents, case-insensitive path segment match + `MediaStore` screenshot heuristics only as tie-breaker).
4. **Messaging / Shared Media** — known shared-media roots (`Android/media/<messaging>/…`, `Pictures/Telegram`, `…/WhatsApp Images`, etc. — allow-list maintained from device evidence, not guessed DB paths) and MediaStore rows whose path matches them.
5. **Cache / Thumbnails** — any path segment `cache`, `.thumbnails`, `thumbnail`, or candidate kind `EMBEDDED_EXIF_THUMBNAIL` / `CACHE_BLOB_EXTRACT`.
6. **SD Card / Other Storage** — candidate’s volume is removable/non-primary, or path root is a non-primary volume root.
7. **Unknown Source** — everything else (including extensionless temp files with no better signal).

Domain ≠ evidence tier. A trashed camera photo is domain 1 **and** tier E1; a cached
screenshot thumbnail is domain 5 (cache wins over screenshot by precedence above,
because its *available quality* is the more important truth for the user) — precedence
table is frozen here to prevent per-adapter drift. Note the deliberate choice: **cache/thumbnail
outranks content category**, because “this is only a thumbnail” matters more than “this was a screenshot”.

## 6. Anti-fake classification pipeline

Stages run in this order for every candidate; a candidate exits at the first terminal verdict:

```
discover ─▶ structural validate ─▶ decode probe ─▶ relevance filter ─▶ evidence tier ─▶ existing-media relationship ─▶ dedup grouping ─▶ present
                 │ fail                  │ fail            │ icon/sticker/ad          │                          │
                 ▼                       ▼                 ▼                          ▼                         ▼
            REJECTED_INVALID      REJECTED_INVALID   FILTERED_IRRELEVANT   E3+identical-to-active ⇒   (1 of 4 classes below;
                                                                      EXCLUDED_EXISTING only      E1/E2 keep their class +
                                                                      (E1/E2 evidence preserved)  identicalActiveCopy flag)
```

### 6.1 The four presentable classes (+ two non-presentable verdicts)
| Class | Meaning | UI badge copy (plain language, frozen wording family) |
|---|---|---|
| `VERIFIED_TRASHED` | E1 (IS_TRASHED=1) or E2 (documented OEM bin file) | “Confirmed in Trash” |
| `POSSIBLE_SURVIVING_COPY` | Valid image, exists on storage, not active-gallery, no deletion evidence | “Copy found — deletion not confirmed” |
| `CACHED_OR_THUMBNAIL` | Thumbnail-class quality (measured), whatever the path evidence | “Thumbnail copy · 160×120” (true size always shown) |
| `RECONSTRUCTED_CARVED` | Structurally rebuilt from inside a file/container and fully decode-validated | “Rebuilt from a cache file” (+ host source) |
| `EXCLUDED_EXISTING` | Matches active gallery (URI/id, canonical path, or SHA-256) | not shown; counted in diagnostics |
| `FILTERED_IRRELEVANT` / `REJECTED_INVALID` | Icon/sticker/ad heuristics, or undecodable/truncated structure | not shown as photos; counts + reasons in a “hidden by filters” disclosure the user can expand |

Rules that may never be bent:
- Hidden folder / old date / odd name / not-in-MediaStore ⇒ **maximum** tier E3. Never E1/E2.
- A thumbnail-class image is **never** labelled `VERIFIED_TRASHED` without the thumbnail qualifier: class becomes `CACHED_OR_THUMBNAIL` with evidence tier shown secondarily (“…in Trash, thumbnail quality”).
- EXIF-derived dimensions are advisory; the *decoded* dimensions govern the quality label.
- Carved candidates are shown only on full structural validation + successful decode of the reconstructed byte stream. Partial/fragmentary carves are rejected, however disappointing (a half photo presented as recovered is a fake).
- Metadata is never invented: restored files keep original bytes; if a name must be synthesised for a carved item, it is visibly synthetic (`recovered-…`) and dated by recovery date, never back-dated.

### 6.2 Relevance filtering (icons / stickers / ads)
Heuristic signals, combined — never a single brittle rule:
- Very small dimensions (e.g. longest edge ≤ 256 px) **and** (path/name suggests icon/sticker/cache-asset, or asset-like square with transparency PNG/WebP, or inside an APK/archive asset tree).
- Known asset path segments (`res/drawable`, `stickers`, `…/ads/…`) when reachable.
- User override: filtered items remain listable under an expandable disclosure with reasons; counts are always honest (“143 items hidden by filters — mostly app icons”). Genuine small photos (e.g. an old 640×480 camera shot) must survive: size alone never filters a ≥480 px-long-edge image.

### 6.3 Deduplication and similarity
- **Exact:** SHA-256 over bytes (incremental, streamed). Groups share one preview;
  group header shows “3 identical copies” with per-copy source list. **Evidence preservation rule:**
  an E1/E2 candidate whose bytes also exist in the active gallery **keeps its verified-deleted
  class** and is flagged `identicalActiveCopyExists` — shown with that fact, excluded from
  “newly recovered” headline counts, and restorable only as a deliberate, warned action.
  Only E3/E4 candidates identical to active media become `EXCLUDED_EXISTING`. Restoring a
  non-active exact group restores one byte-copy (per-copy restore remains possible; history records it).
- **Similar (perceptual):** dHash/average-hash on a ≤32×32 luma thumb (decode-once,
  memory-bounded). Clusters are *review groupings only* (“Similar photos”), each member
  individually selectable; burst shots and near-identical frames are **preserved**.
  Similarity never triggers exclusion or auto-selection.

## 7. Carving and structural validation (design)

Applies **inside accessible byte streams only**: files handed over by sources, cache
blobs, archives, databases the user granted. It does **not** read raw internal-storage
blocks (impossible without privileges — see PRD §7).

- **Streaming readers:** JPEG (SOI/EOI + marker-segment walk + entropy-scan sanity),
  PNG (signature + chunk walk with CRC checks), WebP (RIFF size field + chunk walk),
  HEIF/HEIF-sequence (ISO-BMFF box walk: `ftyp/meta/iprp/mdat`, brands `heic/heix/mif1/hevc`…).
  Each parser computes exact end-offset from structure, not footer-guessing alone.
- **Cross-buffer reconstruction:** where a candidate image is split across buffers in a
  cache file, try bounded reassembly (header segment + later segment) and accept **only**
  if the reassembled stream fully decode-validates. Bounded attempts + hard caps keep
  this from becoming an endless combinatorial scan; diagnostics record attempts.
- **Validation gate:** structural parse → platform decode probe (`BitmapFactory` /
  `ImageDecoder` with sampling, HEIF via `ImageDecoder` where supported) → dimensions
  measured from the actual decode → quality class. Any failure ⇒ rejected with reason.
- **Fragmentation reality (internal/shared storage):** a photo fragmented across non-contiguous
  storage with no container to reassemble from is not reconstructible through file APIs; carving
  claims stop at what the accessible bytes prove. (Removable-card raw-cluster recovery via authorised
  USB Host mass-storage communication is the separate, conditional Phase-16 research topic — it does
  not imply internal block-device access.)

## 8. Safe restoration

Two distinct paths, never mixed:

**Path A — Un-trash (E1 MediaStore items):**
`MediaStore.createTrashRequest(resolver, uris, false)`; chunk requests to ≤2,000 URIs
(API 36 limit) with an explicit continuation plan; system consent dialog is never bypassed;
cancellation ⇒ nothing further is requested and the report says exactly what completed.
Re-verify each URI is still trashed immediately before requesting (stale selections are dropped with a note).

**Path B — Byte-preserving copy (surviving copies, thumbnails, carved items):**
1. Re-resolve source; recompute SHA-256; abort if changed/unreadable since scan.
2. Re-check active-exclusion (file may have been restored by the user meanwhile).
3. Insert into `MediaStore.Images` under **`Pictures/Photo Recovery/`** with `IS_PENDING=1`
   (or write into a user-granted SAF destination, same pending discipline).
4. Stream-copy bytes verbatim (no decode/re-encode, no EXIF rewrite), `fsync`.
5. Verify SHA-256(copied) == SHA-256(source). Mismatch ⇒ delete the pending copy, report failure.
6. Publish (`IS_PENDING=0`), collision-safe naming (`name`, `name (1)`, …), never overwrite.
7. Append history record (source provenance, class, hash, timestamp, destination URI).

Restoration never modifies or deletes the source. “Restore and remove original” does not exist.

## 9. Flutter ↔ Kotlin bridge (typed contract)

**Locked in Phase 1: Pigeon-generated type-safe APIs** (`pigeon 30.0.4`, schema
`pigeons/recovery_api.dart`) — `@HostApi` for commands, `@FlutterApi` for the typed
scan-event stream. The contract is:

- **Versioned schema** (`contractVersion` in every message); unknown fields ignored, missing required fields ⇒ typed error, never a crash.
- **Commands (Dart → Kotlin):** `getCapabilities`, `startScan(scanId, options)`, `cancelScan`, `getResultsPage(cursor, filter)`, `restore(ids)`, `getHistory`, `getDiagnostics`. Calls are idempotent where sensible (restore is guarded per-item, see §8).
- **Events (Kotlin → Dart):** `ScanProgress` (per-source + totals, throttled), `CandidateAdded` (batched), `SourceFinished`, `ScanTerminated(state, perSourceOutcomes)`, `RestoreProgress/Report`.
- **Result paging:** results are queryable by domain/class/filter with stable cursors; previews are lazy (thumbnail bytes/decoded sampled bitmaps generated natively, cached in app-private cache with size caps, never full-res residency in Dart).
- **Errors are typed:** `PERMISSION_DENIED`, `VOLUME_UNMOUNTED`, `SOURCE_FAILED(sourceId, reason)`, `USER_CANCELLED`, `INTERNAL` — surfaced verbatim in diagnostics and as plain-language UI states.
- **Threading:** engine work on bounded executors/coroutine dispatchers (IO + limited CPU parallelism); UI thread only receives DTOs. Back-pressure: candidate channel is bounded; producers block/coalesce rather than balloon memory.

## 10. Scan coordinator lifecycle

```
IDLE ──start──▶ RUNNING ──┬─ all sources finished ───────▶ COMPLETED
                          ├─ ≥1 source failed/skipped ────▶ PARTIAL (completed sources’ results kept, failures named)
                          ├─ user cancels ───────────────▶ CANCELLED (kept results labelled “found before you stopped”)
                          └─ capability collapse/fatal ──▶ FAILED (nothing presented as a result set)
```

- Sources run with bounded concurrency (initial proposal: 2–4 workers, tuned in Phase 10;
  MediaStore queries serialised per volume to respect provider limits).
- Progress is truthful: sources report items-scanned where meaningful; unknown totals
  are shown as unknown (“Scanning SD card…”) — never a fake percentage bar derived from invented denominators.
- **Early results:** validated candidates stream in as soon as any source produces them (target 2–5 s first-results on Phase-0 reference corpus); the scan is not “done” until terminal state.
- Re-scan replaces the previous session atomically; in-flight restores are never tied to a stale session without re-validation (§8 step 1–2).

## 11. Performance budget (design targets, validated in Phase 10)

| Budget | Target |
|---|---|
| First validated results | 2–5 s on reference corpus (10k-image library device) |
| Typical full scan | 10–15 s on reference corpus |
| Heap during scan | < 256 MB on a 4 GB device; graceful on 2 GB (probes sampled) |
| Candidate channel / indexes | streaming; SHA-256 incremental; active-set as hash set of (id, path-hash, sha256) |
| Carving | only over candidate streams above size/path heuristics; hard per-file and per-scan caps with diagnostics |
| Battery | no wakelock abuse; work stops with the screen-lock lifecycle unless a foreground scan is explicitly justified and designed (Phase 2 decision) |

## 12. Proposed repository layout (greenfield — created from Phase 1, not Phase 0)

```
docs/                      ← this Phase-0 set (permanent)
lib/                       ← Flutter UI (screens per DESIGN_AND_UX_STANDARDS.md)
android/app/src/main/kotlin/app/photorecovery/engine/
  capability/  volumes/  sources/  coordinator/  media/  fs/
  carving/     validate/ classify/ dedup/        restore/  bridge/  diag/
android/app/src/main/cpp/  ← only if a Phase-5/10 profiling gate justifies it
test/  (Dart)              ← owner-run only (agent does not execute)
android/app/src/test/      ← owner-run only
android/app/src/androidTest/ ← owner-run, physical devices (see validation plan)
validation/fixtures/       ← artificial parser fixtures + manifest (no real user photos)
```

Phase 0 creates **documents only** (plus this layout as a plan). No code skeleton is
generated in Phase 0, per the phase restrictions.
