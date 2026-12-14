# RECOVERY TECHNIQUE MATRIX

> **Phase:** 0 — feasibility design. **No technique here is implemented in Phase 0.**
> Verdict key: **CONFIRMED** = a working path exists via official APIs on supported Android
> versions (API feasibility — **not** a claim of physical-device proof; device proof requires
> owner-run validation, REAL_DEVICE_VALIDATION_PLAN.md) ·
> **CONDITIONAL** = works only under stated conditions (permission/OEM/device) ·
> **UNVERIFIED** = plausible, needs the Phase-1/2 spikes or device evidence ·
> **REJECTED** = impossible for a non-privileged app or violates policy — must never be claimed.

Each technique states: what it is · feasibility · permissions · Android compatibility ·
recovery value · limitations · policy · **verdict**.

---

## T-01 MediaStore trash query + un-trash
- **What:** Query `MediaStore.Images` with `QUERY_ARG_MATCH_TRASHED = MATCH_ONLY` (API 30+); restore via `createTrashRequest(resolver, uris, false)`.
- **Feasibility:** Official API; the only true “deleted but retained” mechanism Android exposes to apps. Per-volume via `getContentUri(volumeName)`.
- **Permissions:** Read: `READ_MEDIA_IMAGES` (API 33+) / `READ_EXTERNAL_STORAGE` (≤32); selected-photos mode limits visibility. Restore: system consent dialog (or media-management special access where eligible — not assumed).
- **Compatibility:** API 30+. API 24–29: no system trash (fall back to T-02/T-03). `DATE_EXPIRES` typically ≈30 days — read it, never promise it. API 36: `createTrashRequest` capped at 2,000 URIs/request → chunking required.
- **Value:** **Highest-integrity recovery in the product** — original file, original location, provable deletion evidence (E1).
- **Limitations:** Only items actually trashed *through MediaStore-aware apps* appear; OEM-private bins may not surface here (see T-02); expiry deletes permanently; consent dialog per restore batch.
- **Policy:** Clean — official API, user consent built in. **Verdict: CONFIRMED (core).**

## T-02 Manufacturer accessible recycle bins
- **What:** Samsung Gallery/My Files Recycle bin, Xiaomi Gallery “Recently deleted” / File Manager, Files by Google Trash, Huawei/OPPO/vivo equivalents — insofar as they are implemented as MediaStore `IS_TRASHED` rows or readable `.trashed-<expiry>-…` files.
- **Feasibility:** *Mixed.* Bins implemented on MediaStore trashed state are covered by T-01 for free. Bins kept as private app data (metadata DB in the gallery app’s sandbox) are **not readable** by a normal app.
- **Permissions:** Same as T-01 for MediaStore-backed bins; readable-file bins need media/storage access to that path. All-Files Access does **not** unlock other apps’ `Android/data` (T-17).
- **Compatibility:** OEM/version-specific; retention commonly 30 days (Samsung Gallery/My Files, Xiaomi unbacked), Google Photos 30/60 days (unbacked/backed-up). Must be probed per device family in validation, never assumed from a table.
- **Value:** High where MediaStore-backed (same E1/E2 integrity); where private, value comes only from **guidance** (Recovery Assistant tells the user the exact bin + retention, optionally deep-links).
- **Limitations:** Fragmented across OEMs; a bin disabled before deletion retains nothing; Files-by-Google trash only covers deletions made *through that app*.
- **Policy:** Official APIs/guidance only; never scrape private OEM databases. **Verdict: CONDITIONAL (MediaStore-backed = confirmed via T-01; private bins = guidance-only).**

## T-03 Legacy Android storage recovery (API 24–29 survivors)
- **What:** On Android 7–10 there is no MediaStore trash; recoverable value is surviving files (T-04–T-08) scanned via `READ_EXTERNAL_STORAGE` + direct paths.
- **Feasibility:** Broad direct-path access exists pre-scoped-storage on many devices, still mediated by permissions and OEM behaviour.
- **Permissions:** `READ_EXTERNAL_STORAGE` (+ write for legacy restore paths pre-API 29 MediaStore patterns).
- **Compatibility:** API 24–29 only (minSdk floor lives here). Scoped storage arrives API 29 (target-gated), enforced API 30+.
- **Value:** Medium — this segment has no E1 mechanism, so *everything* is honestly E3/E4. Retention/evidence labelling must reflect that.
- **Limitations:** No “confirmed deleted” tier exists on these versions; UI copy must not imply otherwise.
- **Policy:** Clean with correct legacy permissions. **Verdict: CONFIRMED for surviving copies; E1 N/A.**

## T-04 Multi-volume & mounted SD-card scanning (file-level)
- **What:** Enumerate `StorageManager.getStorageVolumes()`; query MediaStore **per volume name**; walk/SAF-scan removable volumes that are mounted.
- **Feasibility:** Official APIs (`StorageVolume.getMediaStoreVolumeName()`, `isRemovable`, state checks). Portable (FAT32/exFAT) cards are file-visible; **adopted/internalised cards are device-encrypted** and unreadable elsewhere (and largely to apps beyond granted paths).
- **Permissions:** Media permission for indexed media; SAF tree grant for arbitrary files on a volume; direct paths where the permission model allows.
- **Compatibility:** API 24+ (volume APIs refined over versions; guard by SDK checks and probes).
- **Value:** High for the classic “photos were on the SD card” case — surviving files are common on portable cards.
- **Limitations:** Unmounted/ejected cards are invisible (tell the user); adopted storage restrictions; SAF cannot be requested for volume roots/`Android/data` on API 30+ (system picker restrictions) — request the *specific folder* the user needs.
- **Policy:** Clean via MediaStore/SAF. **Verdict: CONFIRMED (file-level). Raw-sector variant = T-25.**

## T-05 Hidden & `.nomedia` directory discovery
- **What:** Bounded walk of authorised roots including dot-directories and folders containing `.nomedia`, which the gallery indexer skips.
- **Feasibility:** Trivially feasible where the root is readable (T-03/T-04/T-15 grants). Walk guards: depth cap, per-volume entries cap, symlink-cycle detection, skip our own dirs.
- **Permissions:** Follows the root’s access model (above).
- **Compatibility:** All API levels, subject to scoped storage.
- **Value:** Medium-high — messaging saves, app exports and screenshots often hide here. **But: hidden ⇒ E3 maximum, never “deleted”.**
- **Limitations:** Must not trawl the entire shared storage byte-by-byte (perf/privacy); root list is curated (DCIM, Pictures, Download, Documents, Android/media, chosen SAF trees).
- **Policy:** Clean. **Verdict: CONFIRMED (bounded, curated roots).**

## T-06 Temporary, abandoned & extensionless image discovery
- **What:** Files with temp patterns (`tmp_*`, `IMG_*` orphans, `.jpg.tmp`), missing/wrong extensions, or zero MediaStore presence — identified by **content sniffing** (magic bytes) of small candidate headers, then full validation.
- **Feasibility:** Feasible within readable roots. Sniff-first (first ≤64 KB) keeps this cheap; full parse only on magic match.
- **Permissions:** Same as T-05.
- **Compatibility:** All levels (subject to roots readable).
- **Value:** Medium — abandoned editor exports and interrupted-save leftovers are real.
- **Limitations:** Sniffing every file in a huge tree is a battery/IO tax → curated roots + size caps + early magic gates. Extensionless ≠ deleted (E3 max).
- **Policy:** Clean. **Verdict: CONFIRMED (with caps).**

## T-07 Accessible cache & thumbnail extraction
- **What:** Read gallery thumbnail caches that are user-visible files (e.g. `DCIM/.thumbnails` on devices exposing it), plus app cache files **in accessible shared locations**.
- **Feasibility:** Device-dependent. Many thumbnail stores are app-private databases (unreadable); where they are plain files in shared storage, readable with media/all-files/SAF access as applicable.
- **Permissions:** Legacy: storage read. Modern: MediaStore may not index `.thumbnails` → needs direct-path access, i.e. SAF grant or (conditional) All-Files Access. **Baseline must not depend on it.**
- **Compatibility:** Varies wildly by OEM/API. Probe, don’t assume.
- **Value:** Medium — often the *only* surviving evidence — but quality is small (commonly ≤512 px longest edge, frequently much less). Always `CACHED_OR_THUMBNAIL`.
- **Limitations:** Thumbnail caches are regenerated/deleted freely; a thumbnail proves a picture existed, not that the user deleted the original (it may still exist → active-exclusion + hash/dimension matching decides).
- **Policy:** Clean if access is legitimately granted. **Verdict: CONDITIONAL (device-dependent).**

## T-08 EXIF embedded-thumbnail extraction
- **What:** Extract the EXIF IFD1 preview JPEG embedded inside an accessible JPEG (often 160×120).
- **Feasibility:** Fully feasible with a streaming EXIF parser (Kotlin, no native needed initially). The host JPEG must be accessible (any source above).
- **Permissions:** Follows host-file access.
- **Compatibility:** All levels; parse ourselves, don’t depend on `ExifInterface` thumbnail APIs’ quirks alone (still fine as cross-check).
- **Value:** Low-medium alone, but decisive in one scenario: the surviving host file is a *different* (e.g. edited/exported) JPEG whose embedded thumb is the only copy of the pre-edit original pixels at thumbnail size. Labelled thumbnail-class, always.
- **Limitations:** Embedded thumbs are tiny and JPEG-only; extraction must not mutate the host file; a thumb inside an *active* gallery photo is excluded with its host (same SHA/dimension logic + host-active rule).
- **Policy:** Clean. **Verdict: CONFIRMED (labelled thumbnail).**

## T-09 JPEG binary carving (in accessible streams)
- **What:** In a readable file/container, locate JPEG structure (SOI `FFD8` … marker walk … EOI `FFD9`), extract candidate byte range, fully validate.
- **Feasibility:** Feasible and well-understood; structure-based (segment lengths) beats footer-search. False positives (FFD8 inside compressed data) are killed by the decode-validation gate.
- **Permissions:** Follows host-stream access (cache blob, downloaded file, archive member…).
- **Compatibility:** All levels; pure Kotlin streaming parser (≤ a few hundred KB/scan-stream budget with caps).
- **Value:** Medium-high inside cache blobs/databases-on-file where images are concatenated/embedded.
- **Limitations:** Fragmented JPEGs across non-contiguous free space are **not** attempted except the bounded T-13 reassembly; truncated candidates rejected.
- **Policy:** Clean. **Verdict: CONFIRMED (in-stream).**

## T-10 PNG binary carving
- **What:** Signature + chunk walk (`IHDR…IEND`) with CRC validation per chunk; exact end from structure.
- **Feasibility:** Straightforward; CRC failures reject. `IHDR` gives true dimensions pre-decode.
- **Permissions / Compatibility:** As T-09.
- **Value:** Medium (screenshots, stickers-that-are-real-photos, editor exports inside blobs). Sticker/icon relevance filtering (§6.2 of architecture) applies downstream.
- **Limitations:** Text-chunk-embedded base64 images are *encoding* extraction, not carving — handled under T-13 only if a concrete accessible source is proven; otherwise rejected to avoid inventing a feature.
- **Policy:** Clean. **Verdict: CONFIRMED (in-stream).**

## T-11 WebP binary carving
- **What:** RIFF header (`RIFF< size >WEBP`) + chunk walk (`VP8 `, `VP8L`, `VP8X`, `ANIM`…); RIFF size gives exact candidate length.
- **Feasibility:** Feasible; animated WebP → first-frame validation must be honest (a still extracted from an animation is labelled as such if shown at all — default: reject animated candidates unless the still is the resting frame the user would expect… *simpler and safer: reject `ANIM`’s frame assumptions; validate decoded still dimensions*).
- **Permissions / Compatibility:** As T-09. Decode probe via platform codecs.
- **Value:** Medium (messaging stickers are WebP — most will be relevance-filtered; photo WebPs in caches are the real prize).
- **Limitations:** Lossless/lossy both fine; extended features (alpha/EXIF/XMP chunks) preserved by byte-copy restore.
- **Policy:** Clean. **Verdict: CONFIRMED (in-stream).**

## T-12 HEIC/HEIF container analysis
- **What:** ISO-BMFF box walk of accessible `.heic/.heif` files and in-stream candidates (`ftyp` brands `heic/heix/mif1/msf1/hevc/heim…`, `meta → iprp → ipco(ispe)`, `iloc` item extents into `mdat`); validate by platform decode.
- **Feasibility:** Container parsing feasible; *reconstruction* of a fragmented HEIF (items split across extents) is the hard part — bounded to single-stream candidates whose `iloc` extents resolve contiguously in the host stream.
- **Permissions:** Host access as T-09.
- **Compatibility:** Decode capability is **device-optional** (`ImageDecoder.isMimeTypeSupported("image/heif")`; 8-bit API 28+/HEIF decoder where present, 10-bit optional). Structure-parse and dimension-read (`ispe`) work regardless; **show-as-recoverable only if this device can decode-validate it**, else classify `REJECTED_INVALID` with reason `HEIF_DECODE_UNAVAILABLE` in diagnostics (counted honestly in Partial states).
- **Value:** Medium-high on Samsung/Pixel-class devices where HEIC is the camera default.
- **Limitations:** Multi-image HEIF (burst/sequence) — surface the primary item only, labelled; never fabricate a merged image.
- **Policy:** Clean. **Verdict: CONDITIONAL (decode capability per device).**

## T-13 Nested extraction & cross-buffer reconstruction
- **What:** (a) Images nested inside containers: ZIP/local-file entries, cache `.dat`/blob files with concatenated JPEGs, user-owned backup archives. (b) Cross-buffer: a header segment and a later segment in the same host stream reassembled into one candidate.
- **Feasibility:** (a) Confirmed patterns only (ZIP entries, concatenated-image blobs). (b) Bounded trial reassembly with full re-validation as the acceptance test (architecture §7); hard caps on attempts/file/scan.
- **Permissions:** Host access + SAF where the container lives behind a grant.
- **Compatibility:** All levels.
- **Value:** Medium — this is where “rebuilt pictures” marketing claims become either real (validated) or rejected.
- **Limitations:** Combinatorial blow-up risk → caps are a correctness feature, not a speed shortcut; every accepted reconstruction must decode perfectly or it does not exist for the user.
- **Policy:** Clean. **Verdict: CONDITIONAL (only validated reconstructions).**

## T-14 Streaming binary analysis & structural validation
- **What:** The shared streaming-parser + decode-probe substrate under T-09–T-13 (bounded buffers, incremental SHA-256, sampled decode for probes, full decode only at the validation gate).
- **Feasibility:** Core engineering; no exotic dependency needed in v1.
- **Permissions/Compatibility:** N/A (internal).
- **Value:** Enables everything above without loading files into memory.
- **Limitations:** `BitmapFactory/ImageDecoder` quirks per OEM must be absorbed by the validation layer with fixture coverage.
- **Policy:** Clean. **Verdict: CONFIRMED (design).**

## T-15 WhatsApp / Telegram / other shared-media recovery
- **What:** Surviving media in *shared* locations: `Android/media/com.whatsapp/…` (Images, WhatsApp Images/Images Sent, Statuses), `Android/media/org.telegram.messenger/…`, `Pictures/Telegram`, and MediaStore-indexed equivalents; plus SAF-granted trees.
- **Feasibility:** Shared-media folders are reachable via MediaStore (indexed) and, for un-indexed remnants, direct paths/SAF subject to scoped storage. `.nomedia`/private subfolders inside those trees are walkable where readable.
- **Permissions:** Media permission (indexed) → direct path → SAF grant, in that preference order.
- **Compatibility:** API 24+ with per-level access rules; WhatsApp moved media under `Android/media` on modern versions (legacy `/sdcard/WhatsApp` on old installs — discovery must check both, by existence probe only).
- **Value:** High — “sent/received copies survive after gallery deletion” is a top real-world case.
- **Limitations:** **Hard boundary:** private app sandboxes (`/data/data/com.whatsapp…`, other apps’ `Android/data`) and encrypted `.crypt*` backups/databases are **never** read or decrypted. Statuses expire (24 h) — reported as sampled, not promised.
- **Policy:** Clean within shared/SAF access. **Verdict: CONFIRMED (shared media only).**

## T-16 Local backup & archive discovery
- **What:** User-accessible backups/archives (ZIP backups, exported photo folders, device-transfer folders) found via MediaStore/SAF/filesystem walk; nested images extracted per T-13.
- **Feasibility:** Feasible for plain, user-accessible containers. **Encrypted** archives/backups (WhatsApp `.crypt14`, passworded ZIPs) are out — no decryption, no password guessing.
- **Permissions:** Follows container location access.
- **Compatibility:** All levels.
- **Value:** Medium — often the best-quality surviving copy when it exists.
- **Limitations:** Archives found ≠ photos deleted (E3 max); huge archives need entry-count/size caps with Partial-state honesty.
- **Policy:** Clean. **Verdict: CONFIRMED (plain accessible containers).**

## T-17 Other apps’ private directories (`Android/data`, `/data/data`)
- **What:** Would-be reading of Telegram/browser/gallery private caches under `Android/data/<pkg>` or internal app-private storage.
- **Feasibility:** **Blocked by scoped storage for normal apps — including All-Files-Access apps** (official docs: apps with `MANAGE_EXTERNAL_STORAGE` still cannot access other apps’ app-specific directories under `Android/data`). file-path access is denied/redacted by FUSE/MediaProvider.
- **Permissions:** None legitimately grants this to a Play app.
- **Compatibility:** API 30+ enforcement (earlier levels were looser, still permission-bound).
- **Value:** — (unavailable)
- **Limitations:** Any competitor claim to read these “with Shizuku” relies on a privileged helper process outside normal app sandboxing.
- **Policy:** Circumventing requires Shizuku/root/ADB — **excluded by locked spec**, and pursuing it would breach the no-bypass rule. **Verdict: REJECTED (never claim, never attempt).** *Note for competitor analysis: at least one rival advertises exactly this via Shizuku — we deliberately do not follow.*

## T-18 SHA-256 exact deduplication
- **What:** Incremental SHA-256 over candidate bytes; group identical files; intersect with active-gallery hash set.
- **Feasibility:** Trivial, streaming, exact. This is the *only* mechanism allowed to suppress a candidate as “the same file”.
- **Permissions/Compatibility:** Internal; all levels.
- **Value:** High — kills the infamous “same photo shown 3× as recovered” failure honestly (grouped + counted, and excluded entirely if active).
- **Limitations:** Same pixels, different bytes (re-export) are *not* exact dups → handled (as review grouping only, never exclusion) by perceptual similarity, T-20. **Evidence preservation:** an exact-duplicate group containing both a verified-trashed copy and an identical active-gallery copy does **not** erase the trashed copy’s deletion evidence — it is retained, flagged `identicalActiveCopyExists`, shown with that fact, and excluded from “newly recovered” counts (see T-19).
- **Policy:** Clean. **Verdict: CONFIRMED.**

## T-19 Active-gallery exclusion
- **What:** Build the exclusion set from a *fresh* MediaStore active query (ids/URIs, canonical paths, SHA-256 of indexed files streamed lazily) and subtract candidates matching any key; re-check at restore time.
- **Feasibility:** Core to the anti-fake promise. Hashing the whole gallery every scan is the perf-sensitive part → incremental: id/path keys first (cheap), SHA-256 only for candidates that pass id/path checks *or* path-less carved items, cached (app-private, hash-only) across sessions with invalidation on MediaStore changes.
- **Permissions:** Media permission (or selected subset — exclusion then covers only the visible subset, and UI must say recovery scope is limited accordingly).
- **Compatibility:** All levels (API-gated trash handling separate).
- **Value:** **Decisive** — this is the difference between “recovery” and re-displaying the gallery. **Preservation rule:** exclusion removes *presentation as a new recovery*, not evidence — E1/E2 items with an identical active twin keep `VERIFIED_TRASHED`/OEM class plus `identicalActiveCopyExists=true` (inspectable, warned restore, not counted as new); only E3/E4 items matching active media are fully `EXCLUDED_EXISTING`.
- **Limitations:** Under `SELECTED` access the exclusion set is partial → labelling copy adapts (“based on the photos you allowed”). Unindexed active files (`.nomedia` gallery-hidden but user-considered live) are E3 copies by design — that is honest, and the user can see their path.
- **Policy:** Clean. **Verdict: CONFIRMED (core).**

## T-20 Perceptual similarity grouping
- **What:** dHash/average-hash over sampled luma; cluster near-identical images for grouped review.
- **Feasibility:** Easy on sampled decodes (≤32×32). Threshold tuned on fixtures (burst shots must cluster; similar-but-distinct scenes must not vanish — they never do: grouping ≠ removal).
- **Permissions/Compatibility:** Internal.
- **Value:** Medium (usability; tames burst duplicates without lying).
- **Limitations:** Hash collisions/grouping judgement are UX aids only; **never** used for exclusion, auto-selection or deletion. Distinct similar photos are preserved byte-for-byte.
- **Policy:** Clean, provided grouping is labelled “Similar” and collapsible. **Verdict: CONFIRMED (review-aid only).**

## T-21 Deletion-evidence verification
- **What:** The central classifier (architecture §6): assign E1–E4/none from *provable* signals only (IS_TRASHED flag, documented bin-file provenance, path semantics), with hidden/old/odd-name signals capped at E3.
- **Feasibility:** Rules-engine over verified signals; every rule fixture-tested.
- **Permissions/Compatibility:** Internal.
- **Value:** The product’s licence to operate — it is what every label in the UI means.
- **Limitations:** Evidence quality is capped by what the OS exposes (T-02 gaps) — the classifier must say “don’t know” rather than guess.
- **Policy:** Directly supports Play deceptive-behaviour compliance. **Verdict: CONFIRMED (design; rules frozen in architecture §6).**

## T-22 Image quality assessment
- **What:** Measured truth per candidate: decoded width×height, byte size, format, thumbnail-class flag (≤512 px longest edge or embedded/cache provenance), truncation flag from structural parse.
- **Feasibility:** From parser headers + decode probe (architecture §6/§7). No subjective “quality score”, no AI upscaling, no synthetic sharpness claims.
- **Permissions/Compatibility:** Internal; HEIF decode caveat (T-12).
- **Value:** High for honesty — the user sees “160×120 · 6 KB” before restoring, not after disappointment.
- **Limitations:** Dimensions ≠ perceived sharpness; we report measurements, not adjectives.
- **Policy:** Clean. **Verdict: CONFIRMED.**

## T-23 Source provenance & domain isolation
- **What:** Every candidate records source adapter, volume, path/URI, host container (if carved/nested), and is assigned exactly one of the seven domains by the frozen precedence rules (architecture §5).
- **Feasibility:** Record-keeping + path rules; fixture-tested per domain.
- **Permissions/Compatibility:** Internal.
- **Value:** High — “where did this come from?” is the user’s main trust question; isolation stops cross-domain duplicate confusion.
- **Limitations:** Path-less carved items may only reach Unknown/Cache — accepted and labelled.
- **Policy:** Clean. **Verdict: CONFIRMED (design).**

## T-24 Safe byte-preserving restoration & integrity verification
- **What:** Path A un-trash / Path B copy-verify-publish (architecture §8), with SHA-256 equality as the definition of success.
- **Feasibility:** Official APIs throughout (`createTrashRequest`, MediaStore pending inserts, SAF streams).
- **Permissions:** Media write via MediaStore needs no broad write permission on modern API; SAF destinations need the user’s grant; un-trash needs system consent.
- **Compatibility:** API 24+ (pending-insert pattern API 29+; legacy file-write fallback pre-29 behind permission).
- **Value:** High — a restore that silently corrupts is worse than no restore.
- **Limitations:** Cross-volume moves are copies (bytes still verified); SD restore destinations follow the same pending discipline per volume.
- **Policy:** Clean; never overwrites, never deletes sources. **Verdict: CONFIRMED (core).**

## T-25 Raw USB SD-card recovery & FAT32/exFAT deleted-sector carving *(Phase 16, conditional)*
- **What:** Reading a **removable** card/reader over USB as raw clusters (filesystem structures + unallocated space) and carving deleted files filesystem-blind — achieved by the app speaking the USB Mass Storage protocol itself.
- **Feasibility (corrected Phase 1):** **Conditionally feasible through authorised USB Host communication.** Android USB Host APIs (`UsbManager`, `UsbDeviceConnection`, bulk transfers) let a user-granted app claim a card reader/mass-storage interface and implement Bulk-Only Transport + SCSI READ/WRITE(10) + a FAT32/exFAT parser in-app, yielding sector/cluster access to the *removable* medium — including unallocated clusters. This is categorically different from internal-storage block devices (`/dev/block/*`), which a normal app still cannot open. Conditions/risks: explicit per-device user permission; OEM USB-host support (`android.hardware.usb.host` feature); conflict handling if Android/vold also mounts the volume; reader bridge quirks; exFAT patent/licence handling for a from-scratch parser.
- **Permissions:** No storage permission grants this; access is via `UsbManager.requestPermission()` per device at runtime (Phase 16 only). Not in the v1 baseline.
- **Compatibility:** USB-Host-capable devices (most phones/tablets with OTG); Android 12+ (API 31) is where `UsbManager` host APIs are fully modern — exact floor set by the Phase-16 spike.
- **Value:** Potentially the only route to *truly* deleted-but-not-overwritten photos on portable cards (FAT32/exFAT cards are not device-encrypted when used as portable storage) — including formatted cards where structures survive.
- **Limitations:** Adopted/encrypted cards remain unreadable; fragmented deleted files still face T-13 limits; writing anything back to the source card is forbidden (read-only carving, restore elsewhere); host/mount exclusivity must be proven per device.
- **Policy:** Legitimate if implemented via official USB Host APIs with user permission; no privilege escalation. Must never be marketed as internal-storage recovery.
- **Verdict: CONDITIONAL (Phase-16 research spike with evidence gate; excluded from all v1 claims).** A rival’s USB-reader claim is therefore *plausible as a technique class* — its actual mechanism remains unverified without device evidence.

---

## Summary table

| ID | Technique | Verdict | Phase |
|---|---|---|---|
| T-01 | MediaStore trash + un-trash | **CONFIRMED** | 3 |
| T-02 | OEM accessible bins | CONDITIONAL | 3 |
| T-03 | Legacy (API 24–29) survivors | CONFIRMED | 3 |
| T-04 | Multi-volume / SD file-level | CONFIRMED | 6 |
| T-05 | Hidden / `.nomedia` discovery | CONFIRMED | 4 |
| T-06 | Temp / extensionless sniffing | CONFIRMED | 4 |
| T-07 | Accessible cache thumbnails | CONDITIONAL | 4 |
| T-08 | EXIF thumbnail extraction | CONFIRMED | 4 |
| T-09 | JPEG carving (in-stream) | CONFIRMED | 5 |
| T-10 | PNG carving (in-stream) | CONFIRMED | 5 |
| T-11 | WebP carving (in-stream) | CONFIRMED | 5 |
| T-12 | HEIC/HEIF container analysis | CONDITIONAL | 5 |
| T-13 | Nested + cross-buffer reconstruction | CONDITIONAL | 5 |
| T-14 | Streaming validation substrate | CONFIRMED | 5 |
| T-15 | Shared-media (WhatsApp/Telegram/…) | CONFIRMED | 6 |
| T-16 | Backups & plain archives | CONFIRMED | 6 |
| T-17 | Private app dirs (`Android/data` etc.) | **REJECTED** | — |
| T-18 | SHA-256 exact dedup | CONFIRMED | 8 |
| T-19 | Active-gallery exclusion | CONFIRMED | 7–8 |
| T-20 | Perceptual similarity grouping | CONFIRMED (aid only) | 8 |
| T-21 | Deletion-evidence verification | CONFIRMED | 7 |
| T-22 | Image quality assessment | CONFIRMED | 7 |
| T-23 | Provenance & domain isolation | CONFIRMED | 8 |
| T-24 | Byte-preserving restore + verify | CONFIRMED | 9 |
| T-25 | Raw USB/FAT/exFAT sector carving (USB Host mass storage, removable media only) | CONDITIONAL (Phase-16 spike) | 16 |

**The one-sentence version:** Everything labelled CONFIRMED is reachable with official APIs
and permissions a Play app may legitimately hold; everything else is either conditional on
device behaviour we will probe, or explicitly rejected/unproven — and the product claims
will never run ahead of this table.
