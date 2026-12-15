# RECOVERY ARCHITECTURE — Kotlin Engine + Flutter Shell

> **Phase:** 0 design, Phases 1–2 implemented (photos); **expansion amendment 2026-12-14** (§13) generalises this architecture to all file categories without renumbering or discarding the photo engine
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
- **Expansion (2026-12-14):** access state is tracked **per media type** — images,
  video (same FULL/SELECTED model via `READ_MEDIA_VIDEO` /
  `READ_MEDIA_VISUAL_USER_SELECTED`), audio (API 33+ `READ_MEDIA_AUDIO`, granted or
  not — no selected variant), plus SAF/document visibility. A source declares the
  exact (type, level) it needs; the coordinator runs it only when that type's state
  authorises it, and diagnostics name the missing type honestly (e.g. “video access
  not granted — photos and audio still scanned”).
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
| `SafTreeSource` (user-granted **subfolder** trees + document-picker grants; API 30+ picker bars internal/SD/Download roots — compat §3.1 fallbacks apply) | mapped by path rules (§5) | T-04/T-15 |

**Expansion registry additions (Phase 3+, §13):** the E1 trash adapter generalises
from Images-only to a **collection-parameterised MediaStore trash source**
(Images/Video/Audio configs sharing the Phase-2 query/evidence/validation pipeline);
new adapters `DocumentsFilesSource` (MediaStore.Files + SAF document trees),
`ArchiveInspectSource` (ZIP directory inspection of trash/survivor archives) and
per-category walk adapters reuse the same `RecoverySource` interface — no new
coordination machinery. Sources remain category-isolated: a video source can never
publish a photo candidate and vice versa (category is asserted by construction and
re-checked by the classifier).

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
  **Expansion correction (FR-21):** byte-identical *distinct* items (two trashed
  copies, or a trashed item + a survivor) are grouped for presentation but **each
  keeps its own evidence and restorability** — group counts must never consume a
  restorable item. (Phase 2 rejected within-source duplicate hashes; Phase 3 replaces
  rejection with grouping.) **Hash grouping is presentation-only:** every distinct
  item keeps its own URI identity, evidence class, expiry and restorability; group
  headers count copies, diagnostics count distinct items, and grouping must never
  discard, merge or rename an independently restorable deleted item.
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
3. Insert under the **category destination** with `IS_PENDING=1`: `Pictures/File Recovery/`
   (Images), `Movies/File Recovery/` (Video), `Music/File Recovery/` (Audio),
   `Documents/File Recovery/` (Files collection; archives/other also land here unless the
   user chose an SAF destination) — or write into a user-granted SAF
   destination, same pending discipline. MIME type is taken from the validated format,
   never from the (possibly wrong) source extension.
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


---

## 13. Expansion architecture — all file categories (amendment, 2026-12-14)

Phase 3 generalises the shipped photo pipeline; nothing in §§1–12 is discarded.
The coordinator, capability model, volumes, bridge discipline, classifier and
restore paths are reused; category handling is added behind the same contracts.

### 13.1 Generic candidate model
`RecoveryCandidate` gains: `category` (PHOTO/VIDEO/AUDIO/DOCUMENT/ARCHIVE/OTHER),
`formatFamily` (e.g. `JPEG`, `MP4`, `MP3`, `PDF`, `ZIP` — extends the existing
`ImageFormat` enum into a format registry, wire-compatible via bridge v3), and
category facts as nullable measured fields: `durationMs` (video/audio),
`pageCount` (documents, only when genuinely measured by a bounded parse — else
null, never guessed). Identity stays **volume + item URI/id** (provider-stable),
never content-derived alone: two trashed items with identical bytes are two
candidates with two identities (FR-21). Content hash remains an attribute used
for grouping/twin detection, not identity.

### 13.2 Generalised E1 trash source
The Phase-2 `MediaStoreTrashSource` was written Images-only; the expansion
refactors it to one collection-parameterised adapter
(`MediaStoreTrashSource` configs for `Images`/`Video`/`Audio`): same
`MATCH_ONLY` query, same independent `IS_TRASHED=1` verification, same expiry
handling, same per-volume failure honesty — with the **category validator** and
**category access requirement** injected per config (`READ_MEDIA_IMAGES` /
`READ_MEDIA_VIDEO` (+selected) / `READ_MEDIA_AUDIO`). Official basis (verified
2026-12-14): `MediaStore.Video.Media` and `MediaStore.Audio.Media` both inherit
`MediaColumns.IS_TRASHED`; `MediaStore.createTrashRequest` is collection-agnostic.

### 13.3 Validator registry (category isolation by construction)
Each source config binds exactly one `CandidateContentValidator` family:
- **Photo:** shipped pipeline (streaming SHA-256 + `ImageHeaderParser` + sampled
  decode). **Source audit (2026-12-14):** the implemented+tested set is exactly
  JPEG/PNG/WebP/GIF/HEIF (incl. HEIC brands)/AVIF. **BMP and RAW (DNG/TIFF-family)
  are NOT implemented** — no sniffer, no `ImageFormat` value, no test — and must not
  be described as supported until a dedicated validator+test gate lands (any future
  RAW support would validate structurally with embedded-JPEG preview, honestly labelled).
- **Video:** ISO-BMFF box walk (`ftyp/moov/mdat`; MP4/MOV/3GP brands), EBML
  header (MKV/WebM), RIFF (AVI); bounded `MediaMetadataRetriever` probe
  (duration/dimensions/rotation) + sampled first-frame decode. Full transcode
  decode is never attempted in-scan.
- **Audio:** MP3 (ID3v2 + frame-sync walk), WAV (RIFF/fmt/data), AAC (ADTS
  sync / MP4 audio track), M4A (ISO-BMFF), FLAC (`fLaC` + STREAMINFO), OGG
  (capture pattern + Vorbis/Opus id headers); bounded retriever metadata.
  Integrity verdict = structural parse success; bit-level perfection of long
  recordings is sampled (head/mid/tail windows), honestly reported.
- **Document:** PDF (`%PDF-` + xref/trailer sanity, bounded), OOXML/ODF (ZIP
  container + `[Content_Types].xml`/`mimetype` checks), legacy Office (OLE2
  `D0CF11E0` magic + stream sanity), TXT/CSV (charset/text heuristics — weakest
  tier, labelled as such). Macros/scripts are never executed.
- **Archive:** ZIP central-directory parse + per-member CRC spot validation on
  demand; RAR/7Z unclaimed pending their own gates (§13.8).

Every validator returns the same `ContentValidation` shape; failure preserves
deletion evidence exactly as photos do (evidence ≠ readability).

### 13.4 Previews per category
Photo: shipped. Video: sampled frame JPEG (rotation-applied) + duration badge.
Audio: metadata tile (title/artist/album/duration from retriever) and — only on
explicit user tap — playback of the candidate's own bytes via a bounded player;
no autoplay, ever. Document: first-page render (`PdfRenderer`, API 21+) for PDF,
bounded text excerpt for TXT/CSV, format tile for Office (no conversion
pretence). Archive: member listing sheet. All previews are generated natively,
cached app-privately with caps, and honest when unavailable.

### 13.5 Dedup, restore, diagnostics per category
- **Dedup:** SHA-256 grouping is category-scoped **presentation only** (FR-21);
  identical trashed items stay individually restorable (un-trash is per-URI). Group
  counts display copies; they never reduce the distinct-item count, an item's
  evidence, or its restore eligibility.
  Large-media hashing policy (§13.7) keeps scan cost bounded.
- **Restore Path A** (un-trash) is unchanged mechanically for Video/Audio URIs.
  **Path B** destinations are per-category (§8 edit). Collision policy identical.
- **Diagnostics:** every counter gains a category breakdown
  (`recordsInspectedByCategory` etc. as structured per-source fields in bridge
  v3); UI/engine/diagnostics counts must reconcile per category.

### 13.6 Bridge v3 (planned, Phase 3A)
Additive, versioned: `category` on candidate DTOs; `durationMs`/`pageCount`
nullable; per-source counter breakdowns; `getCandidatePreview` unchanged
(category preview is still a bounded JPEG path + facts). Old sessions remain
readable under v2 rules; no field is repurposed.

### 13.7 Large-file hashing policy
Hashing a multi-gigabyte video during discovery is an IO/battery tax with
diminishing value. Policy: files ≤256 MB are content-hashed in-scan (dedup +
twin detection as today); larger media use size+duration+collection-id
fingerprints for grouping hints, labelled weaker in diagnostics, and are
hash-verified at restore time (pre/post) regardless — integrity at restore is
never weakened. Nothing is silently skipped: the policy and counts are visible
in diagnostics.

### 13.8 Deferred formats (no claim until gated)
RAR and 7Z recovery/inspection: no platform API exists; a supported decoder is a
dedicated feasibility spike (format complexity, dependency justification,
16 KB/alignment, Play SDK scrutiny). Until that gate passes, `.rar`/`.7z` items
may be *listed* from trash/SAF with an honest “archive type not yet supported
for inspection” state — never presented as recoverable archives.

### 13.9 Candidate identity, physical deduplication and grouping (Phase 7 — permanent)

Four concepts are kept strictly separate and must never be conflated:

- **Candidate identity** — the stable id of one independently recoverable
  item. Derived per source from reliable identity material only:
  MediaStore collection + volume + row id (`e1:...`), Files-trash volume +
  row id (`e1f:...`), canonical path digest for walk discoveries
  (`e3h:`/`e4t:`/`e3c:`), host identity + exact byte range for carved
  artifacts (`carve:`). Never derived from filenames, timestamps,
  dimensions, sizes, or content hash alone.
- **Physical artifact identity** — proof that two discoveries are the same
  actual file/byte range. Established only by namespaced locator identity:
  volume + MediaStore/SAF URI, volume + canonical file path, or volume +
  host locator + offset + length for embedded ranges. The centralized
  `CandidateReconciler` (post-`PublicationGate`, pre-store) is the single
  authority: proven repeats are suppressed; stronger-evidence
  rediscoveries of the *same* artifact update the retained row in place
  (candidate id and discovery order preserved). Cross-plane equivalence
  (content URI vs raw path) is never inferred from names/hashes/metadata —
  the walk plane's active-index URI mapping remains the one index-backed
  proof. Unproven discoveries are retained independently.
- **Content identity** — complete verified SHA-256 + measured length.
  Establishes presentation grouping only (`sha256:<hash>:<size>`), assigned
  by the reconciler solely for `VERIFIED` hashes. Deferred/unverified/
  missing hashes and size-only similarity never group. Content equality
  never establishes physical identity, never transfers evidence (an E1
  trash row never upgrades a surviving copy), and never merges candidates:
  two identical trashed rows keep two ids, two locators, two expiries and
  independent restorability (FR-21).
- **Presentation grouping** — display-only clusters of retained candidates
  sharing a verified content group id. Groups are never restoration
  targets; totals always count distinct candidates.

**Category isolation.** Every candidate carries exactly one validated
primary category, decided by parsed structure (track handlers for BMFF/EBML
video-vs-audio — brands/extensions are hints only; package manifests for
OOXML/ODF vs plain ZIP; stream names for OLE DOC/XLS/PPT). The publication
gate enforces candidate-level scan scope; walk media lanes resolve shared
containers by trying the sibling lane once on rejection, failing closed if
neither validates. `OTHER` is reserved for genuinely supported future
formats — unsupported generic files never publish under it.

**Source-domain precedence (deterministic, single authority
`WalkDomainClassifier`).** Cache/thumbnails > Backup > Screenshots >
Downloads/Saved > Messaging/Shared > Gallery/Camera > SD/other (removable
residue) > Unknown. Domain is independent of category and evidence; ambiguous
provenance is `UNKNOWN_SOURCE`, never invented. Backup-domain publication
additionally requires (Phase 7 §17): a complete-segment backup token
(`backup`/`backups`/`migration`/`backup<digits>`), proven-complete active
index coverage of the volume, and a verified hash proving the bytes are not
an active copy — misleading folder names alone never publish.

**Counters (contract v10).** `rawDiscoveries` (pre-gate emissions),
`validatedDiscoveries` (gate-accepted), `uniquePublishedCandidates`
(authoritative store size), `repeatedPhysicalDiscoveriesSuppressed`
(reconciler-level; walk-plane registry suppressions remain in
`identityDuplicatesSuppressed`), `exactContentGroupCount` (verified groups
with 2+ retained members), `identicalContentRetainedCopies` (retained beyond
first per verified group), `categoryConflictsRejected`,
`sourceDomainConflicts`, `unresolvedIdentityRelationships`,
`candidateUpdates`, plus the store-derived `deferredHashCount`. Per-source
outcome counters remain source-reported; session published/unique totals are
always the retained-store size.

### 13.10 Phase 8 — universal restoration (contract v11)

All restoration flows through `UniversalRestorationCoordinator`: handler
registry routing (un-trash, surviving/SAF copy, thumbnail/cache copy,
Files-trash copy-recovery, embedded byte-range extraction), verified
byte-copy engine with independent destination re-read, category
File Recovery destinations, safe naming, transaction stages, bounded
batch concurrency, duplicate ledger, and single-owner outcome
accounting. PublicationGate copy eligibility is handler-bound and never
-alters evidence class/tier (§24); backup publication additionally
requires positive manifest/index-sibling provenance (§23). See
`docs/PHASE_8_FINAL_REPORT.md` §§1–27 for the full matrix and limits.
