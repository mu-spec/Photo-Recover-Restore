# MASTER PRD — Photo Recovery & Restore (expanding to All File Recovery & Restore)

> **Status:** Phases 1–2 implemented in source (photo engine; execution verification
> owner-reserved and pending). **Scope expansion to all supported file categories
> approved by the project owner on 2026-12-14** — this revision is the planning
> amendment; expanded implementation does not begin until the revised architecture
> and roadmap are owner-approved (see PRODUCT_SCOPE_EXPANSION_REPORT.md).
> **Version:** 0.2.0-expansion · **Date:** 2026-12-14 (supersedes 0.1.0-phase0; Phase 0/1/2 history preserved in §13A)
> **Phase rule:** No production recovery engine and no final UI are implemented in
> Phase 0. This document is the permanent product contract that later phases build against.

---

## 1. Product definition in one paragraph

A fully offline, on-device Android application that finds **genuinely recoverable
file evidence across all supported categories — photos, videos, audio, documents,
archives and other supported files** — items still sitting in the system/OEM trash,
surviving accessible copies, and accurately-labelled cached copies — validates and
classifies every candidate honestly, excludes files that are still active on the
device, and restores the user's chosen files byte-for-byte. It never presents an
existing file as "deleted", never presents a thumbnail/fragment as an original, and
never claims to read permanently-deleted internal-storage blocks that Android does
not expose to a normal app. Photos — **implemented in Phase 2 (source-audited 2026-12-14):
JPEG/PNG/WebP/GIF/HEIF (incl. HEIC brands)/AVIF**; BMP and RAW (DNG/TIFF) have no parser,
`ImageFormat` value or test in the Phase 2 source and are **not implemented** — no claim
until a future validator+test gate passes,
videos (MP4/MOV/MKV/AVI/WebM/3GP and other technically supported formats), audio
(MP3/WAV/AAC/M4A/FLAC/OGG and supported recordings), documents
(PDF/DOC/DOCX/XLS/XLSX/PPT/PPTX/TXT/CSV and others) and archives (ZIP; RAR/7Z only if a
future evidence gate proves them — see feasibility notes) are **target** categories:
each format is claimed only where its technique has passed validation gates, never by
aspiration.

**Permanent standard:** *Maximum genuine recovery, zero misleading results,
exceptional engineering, ultra-premium design, professional organisation, outstanding usability.*

**Design identity (owner-approved, Phase 1 visual upgrade):** premium charcoal
(`#0F1115`–`#1E232B`) surfaces with emerald (`#1FA971`) as the primary interaction
colour and champagne gold (`#D6B36A`) as a restrained highlight only — details in
DESIGN_AND_UX_STANDARDS.md. The approved reference screens set the organisation:
compact branded header + Settings gear, photographic hero, compact access panel, one
prominent emerald Recover Photos action, honest indeterminate scanning, and (in later
phases) compact image-first results across the seven source domains. The reference's
counts, percentages, thumbnails and completion times are illustrative only and must
never be implemented as hardcoded or simulated data. Presentation must remain that of
a real commercial product — never generic, template-like, dashboard-like, or visibly
AI-generated — and Engineering Diagnostics stays behind Settings, off the home surface.

## 2. Locked technical specifications (non-negotiable)

| Item | Locked decision |
|---|---|
| UI toolkit | Flutter + Dart |
| Recovery engine | Native Kotlin (modular, see RECOVERY_ARCHITECTURE.md) |
| C/C++ | Only where technically justified (e.g. a proven hot parser), never by default |
| minSdk | **24 — Android 7.0** |
| targetSdk / compileSdk | **36** at launch (see §9 — Play already requires API 36 for new apps/updates from 31 Aug 2026) |
| ABIs | **64-bit only:** `arm64-v8a`, `x86_64`. All 32-bit ABIs excluded |
| 16 KB pages | Supported (mandatory for Play updates targeting API 35+; see ANDROID_COMPATIBILITY_AND_POLICY.md) |
| Network | **Fully offline.** No `INTERNET` permission, no ads, no analytics, no accounts at initial release |
| Privilege | No root, no Shizuku, no ADB, no security bypasses |
| Scope | **All supported file categories** (photos, videos, audio, documents, archives/other) — expanded 2026-12-14. No vaults, cleaners, contacts/messages or unrelated utilities. A format/category is shipped only behind its validation gate (§5.1, §11) |
| Session model | **One primary action: “Recover All Files”** plus optional category entries (Photo / Video / Audio / Document / Other Recovery). No “standard vs deep scan” choice for the user; all authorised engines for the chosen scope run automatically |

Any change to this table requires a written amendment to this PRD approved by the project owner.

## 3. Problem statement

Users who delete a photo and regret it face a market of “recovery” apps that mostly
re-display photos which are **still on the phone**, re-display them repeatedly, or pass
off low-resolution thumbnails as originals. Underneath genuine frustration there are
real, solvable problems:

1. Photos deleted through the gallery often survive for a retention window in a
   system or manufacturer trash — but each app/OEM exposes it differently, and many
   users never find the right bin.
2. Surviving copies (messaging-app folders, downloads, screenshots, backups,
   `.nomedia` folders, SD-card media) are invisible in the gallery yet fully valid.
3. Cached copies and embedded EXIF thumbnails often survive after the original is
   gone — valuable if labelled honestly, deceptive if sold as full resolution.
4. Existing gallery photos are falsely counted as “recovered”, inflating result
   numbers (“47 photos recovered!” where 47 were never deleted).
5. Duplicates, app icons, stickers and ad creatives swamp real results.
6. Scans that are slow, endless, silent about partial failures, or that corrupt
   files on restore destroy trust at the exact moment the user is distressed.
7. Excessive permissions, ads and confusing flows exploit a user who is least able
   to evaluate them.

This product exists to solve 1–7 with verified evidence, not larger numbers.

## 4. Target users and core jobs-to-be-done

| User | Job to be done |
|---|---|
| “I deleted it yesterday in my Gallery” | Find it in the correct trash before the retention window expires and put it back exactly as it was |
| “I lost photos when I changed phones / reset an app” | Find surviving accessible copies (shared media, downloads, SD card, backups) that Android still holds |
| “The original is gone but I need *something*” | Get the best honestly-labelled surviving copy — thumbnail included — knowing its exact resolution before restoring |
| “Recovery apps showed me 300 photos I never lost” | See only candidates that are **not** in my active gallery, grouped by source, with duplicates controlled |

Non-goals (unchanged in spirit): recovering permanently deleted internal-storage files
(technically unavailable to a non-privileged app — see §7), cloud-account recovery
inside Google Photos/Drive APIs (guidance only), contacts/messages recovery, and any
form of device “cleaning”, vaulting or optimisation. Category scope is now photos,
videos, audio, documents and archives/other as target categories (§5), each gated by
per-format feasibility — never claimed blanket-wide.

## 5. Scope

### 5.1 In scope (expanded product; phased rollout per roadmap)
- MediaStore trash discovery and consent-based un-trashing (API 30+) for **images,
  videos and audio** collections, with honest per-item evidence (Phase 2 shipped
  images; video/audio follow in the expansion phases). Documents/other files have
  no equivalent universal system trash — their recovery rests on SAF-granted trees,
  MediaStore.Files visibility, surviving copies and (where probe-proven) provider
  trash rows (§7 point 6).
- Accessible manufacturer trash **only where the OS exposes it through official APIs
  or readable files**; otherwise Recovery-Assistant guidance (deep-link/instructions),
  never a fabricated result list (see RECOVERY_TECHNIQUE_MATRIX.md, T-02).
- Surviving-copy discovery across all mounted volumes: hidden and `.nomedia`
  directories, temporary/abandoned/extensionless files, downloads, screenshots,
  messaging/shared-media folders reachable via MediaStore, direct paths, or a
  user-granted Storage Access Framework (SAF) tree.
- Cache/thumbnail and embedded-EXIF-thumbnail extraction from **accessible** files,
  always labelled with true available resolution.
- Structural binary carving **inside accessible files and containers** (cache blobs,
  archives, databases the user owns/has granted) for JPEG/PNG/WebP/HEIF — see §7 limits.
- Validation, anti-fake classification, SHA-256 exact deduplication, perceptual
  *similarity grouping* (never silent merging), active-gallery exclusion, relevance
  filtering (icons/stickers/ads), seven-domain source organisation.
- Byte-preserving restoration with pre/post SHA-256 integrity verification,
  restoration history, and a Recovery Assistant for cases automatic recovery cannot solve.
- Per-category content validation and previews: image decode probes (shipped);
  video container/metadata + sampled frame; audio header/metadata integrity;
  document structural validation and safe preview (rendered page/text excerpt —
  never macro/script execution); archive central-directory inspection with
  member-level validation on demand.
- Unified scan across authorised categories with category filters; optional
  category-specific entry points run the same engines scoped to one category.

### 5.2 Out of scope (still excluded)
- Root/Shizuku/ADB-assisted recovery; reading other apps’ private `/data/data` or
  `Android/data` sandboxes (Android blocks this even for All-Files-Access apps).
- Decrypting WhatsApp `.crypt*` backups or any encrypted chat database.
- Contacts and messages; photo/video “enhancement”, upscaling or AI regeneration of
  missing detail (would fabricate content — prohibited); executing document macros,
  scripts or archive-embedded code during preview/validation (validation is structural
  and sandboxed by design — previews never execute file content).
- Uploading photos anywhere; advertising; accounts; cloud sync.
- Raw deleted-sector carving of *removable* cards via authorised USB Host mass-storage
  communication — **conditional research in Phase 16 only** (distinct from inaccessible
  internal block devices; see Technique T-25). No v1 claim.

## 6. Functional requirements

| ID | Requirement | Priority |
|---|---|---|
| FR-01 | Single “Recover All Files” action starts one coordinated scan across all authorised sources/categories; optional category entries scope the same engines to one category; no scan-type (standard/deep) choice is presented | Must |
| FR-02 | Capability detection before scanning: OS version, permission state (full / selected / denied / legacy), mounted volumes, trash availability — shown honestly, with a working reduced-scope path for every denial | Must |
| FR-03 | MediaStore trashed-items query (`QUERY_ARG_MATCH_TRASHED = MATCH_ONLY`) on API 30+ for Images, Video and Audio collections, paginated, per volume, with independent `IS_TRASHED=1` verification per row; results classified VERIFIED TRASHED (E1). Documents/other files join only where provider trash rows are probe-proven (device gate), else honest E3 recovery | Must |
| FR-04 | Bounded discovery of accessible surviving copies: hidden/`.nomedia` dirs, temp/abandoned/extensionless candidates, downloads, screenshots, messaging folders, SD/other volumes | Must |
| FR-05 | Cache/thumbnail + EXIF-thumbnail extraction from accessible files only | Must (Phase 4) |
| FR-06 | Streaming structural carving in accessible files/containers with full decode validation before any candidate is shown | Must (Phase 5) |
| FR-07 | Every candidate carries provenance: classification, source domain, source path/URI, evidence type, true dimensions/bytes, quality label | Must |
| FR-08 | Anti-fake classification into exactly: Verified deleted / Possible surviving copy / Cached or thumbnail copy / Existing media (excluded) / Invalid-irrelevant (rejected) — see RECOVERY_ARCHITECTURE.md §6 | Must |
| FR-09 | Active-gallery relationship computed from a fresh MediaStore index (URI/id, path, and SHA-256) re-checked immediately before restore. **Genuine deletion evidence is preserved when an identical active copy exists**: E1/E2 class is retained and flagged `identicalActiveCopyExists` (shown, never silently erased, never counted as a newly recovered photo); E3 copies matching active media are excluded as existing media | Must |
| FR-10 | SHA-256 exact deduplication (grouping, representative choice, counts shown; identical-active-copy groups keep their deletion evidence per FR-09); perceptual similarity grouping for review only — distinct photos are never deleted or merged | Must |
| FR-11 | Relevance filtering of icons/stickers/ad creatives with transparent filtered counts and reasons | Must |
| FR-12 | Image-first results in the seven source domains, with classification badges, true resolution, filters/sort, multi-select and batch restore | Must |
| FR-13 | Restoration: MediaStore items un-trashed via `createTrashRequest(..., false)` (system consent); file copies written byte-for-byte to **`Pictures/File Recovery/`** (IS_PENDING insert → stream copy → fsync → SHA-256 verify → publish), never overwriting an existing file, never re-encoding; system-trash items are un-trashed in place so the original item/location is preserved | Must |
| FR-14 | Restoration history (what was restored, from where, when, integrity result) stored on-device only | Must |
| FR-15 | Scan lifecycle always terminates with an accurate state: **Completed / Partial / Cancelled / Failed**, with per-source outcomes; never silent truncation, never an endless scan | Must |
| FR-16 | Recovery Assistant guidance when automatic recovery fails (correct OEM bin, Google Photos trash rules, SD-card stop-writing advice, backup locations) — guidance is labelled guidance, not results | Must |
| FR-17 | Fully offline operation; no network permission in the release manifest | Must |
| FR-18 | Accessible, responsive premium UI per DESIGN_AND_UX_STANDARDS.md in the approved charcoal/emerald identity (diagnostics behind Settings); final screens require visual approval before production implementation | Must |
| FR-19 | **Category-generalised candidate model**: every candidate carries a file category (photo/video/audio/document/archive/other), format family, and category facts (image dimensions; video duration/dimensions; audio duration; document name/format/size) measured from the real bytes/metadata — never invented | Must (expansion Phase 3) |
| FR-20 | **Format-specific validators** behind per-source integrity gates: video container walk + bounded metadata/frame probe; audio header/frame integrity + metadata; document structural validation (PDF, OOXML/ODF zip containers, OLE2 legacy, text heuristics honestly labelled weakest); archive directory inspection (ZIP first; RAR/7Z only behind a dedicated feasibility gate — no claim until then) | Must (expansion, per format gates) |
| FR-21 | **Distinct trashed items remain individually restorable even when byte-identical**: identical-content groups are *grouped for presentation* with per-item evidence preserved; deduplication must never silently drop a restorable trashed item (supersedes the Phase-2 within-source duplicate rejection — see §13A) | Must (expansion Phase 3) |
| FR-22 | **Category-aware previews**: photos as shipped; video sampled frame + duration; audio metadata with playback of the candidate's own bytes only on explicit user tap (never autoplay); documents safe preview (first rendered page / text excerpt, no execution); archives member listing. Unavailable previews are honest tiles — never substitutes | Must |
| FR-23 | **Per-category restoration destinations** with the same never-overwrite + hash-verify discipline: un-trash in place (MediaStore items, any media collection); copy-restore to `Pictures/File Recovery/`, `Movies/File Recovery/`, `Music/File Recovery/`, `Documents/File Recovery/` (or user SAF destination) by category — **File Recovery branding** throughout (corrected 2026-12-14; supersedes earlier “Photo Recovery” folder naming in forward-looking docs) | Must |
| FR-24 | **Category-level diagnostics**: records inspected / verified-deleted / rejected / duplicates / invalid / published / restoration outcomes broken down per category and per source, reconciling with UI counts | Must |

## 7. The hard technical truth this product is built on

These are constraints of Android’s security model, not product choices. Marketing,
UI copy and store listing must never contradict them:

1. **Permanently deleted files on modern internal storage are not recoverable by an
   ordinary app.** Scoped storage + file-based encryption + flash TRIM mean the bytes
   are not exposed through any public API. Any app claiming otherwise on a non-rooted
   phone is either showing surviving copies or misleading the user.
2. **Trash is real but fragmented.** API 30+ MediaStore has an `IS_TRASHED` state
   (typically ~30 days, system-defined, read from `DATE_EXPIRES` — never hard-coded).
   OEM galleries (Samsung, Xiaomi, …) and Google Photos each add their own bins with
   their own retention (e.g. Google Photos: 30 days unbacked / 60 days backed-up).
   There is no single universal recycle bin.
3. **Other apps’ private storage is off-limits.** `Android/data` and `/data/data` of
   other apps cannot be read by a normal app — *including* All-Files-Access apps.
   Reachable shared media means MediaStore-indexed media, `Android/media/<pkg>`
   shared folders, public folders, and anything the user explicitly grants via SAF.
4. **Thumbnails are not originals.** A 160×120 `.thumbnails` file or EXIF preview is a
   different, smaller image. It may be the only evidence left, and it will be labelled
   as exactly what it is.
5. **Metadata is not deletion evidence.** A hidden folder, an old timestamp, an odd
   filename or absence from MediaStore proves nothing about deletion (see §8.2).
6. **Trash columns are universal; trash *visibility/restoration* is not.**
   `MediaStore.Files.FileColumns` **implements `MediaColumns`** (verified against the
   official FileColumns reference, 2026-12-14 — superseding an earlier inconclusive
   extraction), so `IS_TRASHED`/`DATE_EXPIRES` exist on the Files API surface too, not
   only on Images/Video/Audio. What remains unproven — and probe-gated (E-15) — is
   whether other apps' *document* rows are visible with trash matching under our
   permissions, and whether `createTrashRequest` restore works on Files URIs.
   Until device proof: document/archive recovery stays SAF- and surviving-copy-centric
   on modern Android (with the API 30+ SAF root restrictions of compat §3.1), and any
   provider-trash support is CONDITIONAL (E1 only on probe evidence, else E3).

## 8. Anti-fake recovery promise (product-level)

### 8.1 Result honesty rules
- Existing (active-gallery) media is **excluded by construction**, never counted,
  never badged as recovered.
- Every shown candidate states **why** it is shown (evidence type + source) and its
  **true quality** (measured dimensions and bytes).
- Exact duplicates are grouped and counted transparently; visually similar but
  distinct photos are preserved and merely grouped for review.
- Corrupted/truncated candidates that fail structural decode validation are not shown
  as recoverable photos (carved fragments are only shown if they fully validate and
  are labelled as reconstructed).

### 8.2 Evidence hierarchy (strongest → weakest)
| Tier | Evidence | Label shown to user |
|---|---|---|
| E1 | MediaStore `IS_TRASHED=1` row for that URI (API 30+) | “Confirmed in Trash” |
| E2 | File inside a documented, readable OEM/system bin location reserved for trashed items, matching that platform’s trash naming/metadata | “Confirmed in <bin>” (OEM-specific wording per device) |
| E3 | Valid image file that exists on storage but is **not** in the active gallery index and not trashed | “Copy found on this device — deletion not confirmed” |
| E4 | Cache/thumbnail/EXIF copy (any of E1–E3 paths, thumbnail-class quality) | “Thumbnail copy — smaller than the original” |
| — | Anything failing validation, or matching the active-gallery set | Excluded / filtered with reason |

Hidden location, age, filename shape and MediaStore absence are **never** promoted
above E3.

## 9. Platform and policy baseline (summary)

Full detail: ANDROID_COMPATIBILITY_AND_POLICY.md.

- **targetSdk 36 is mandatory at launch**: from 31 Aug 2026 Play accepts only new
  apps/updates targeting API 36+ (phones/tablets). The plan must also absorb the
  annual +1 pattern (API 37 expected Aug 2027 — treat as a scheduled upgrade, not a surprise).
- **16 KB page support** is mandatory for Play updates targeting API 35+ (from
  1 Feb 2027 non-compliant updates are blocked; the build must be compliant from day one).
- **Photo/video permission:** `READ_MEDIA_IMAGES` **and `READ_MEDIA_VIDEO`** are
  *restricted* permissions under Play’s Photo & Video policy — broad access requires a
  Play Console declaration showing the Photo Picker cannot serve core functionality.
  For a recovery app whose core job is enumerating whole libraries **and their trash**,
  that case is strong for both but must still be declared and evidenced; **approval is conditional and never assumed** — if denied or delayed, the reduced-access fallbacks (compat §4.2A) are the shipped behaviour (re-verified
  against current official training/policy pages 2026-12-14: Android training docs flag
  exactly these two as restricted; `READ_MEDIA_AUDIO` carries no such declaration
  regime — it remains a **dangerous runtime permission** requiring in-context consent, simply outside that declaration regime). Design must also work gracefully under
  Android 14+ *selected* access for images+video; audio has no selected variant
  (all-or-nothing) and the UI must say so honestly.
- **All-Files Access is conditional, never assumed (unchanged by expansion).** It is
  only added if Phase-gated experiments prove MediaStore+SAF insufficient for a core
  technique, and only with an approved Play declaration. The expansion strengthens the
  *argument surface* (Google's own permitted-use examples include backup/restore apps,
  document-management apps and on-device search — training page, updated 2026-12-04) but
  does **not** make it necessary: E1 trash paths need no AFA, and document/archive
  discovery is SAF-centric by design. Baseline ships without it; fallback architecture
  in ANDROID_COMPATIBILITY_AND_POLICY.md §4.3A.
- **Deceptive-behaviour policy:** store listing, screenshots and in-app counts must
  accurately describe functionality; impossible claims (“recover every deleted photo”)
  are prohibited. Honest labelling in §8 is therefore both an ethical and a policy requirement.
- **Data safety:** with no network, no ads and no analytics, the declaration is
  “no data collected / no data shared” — provided the merged manifest and SDKs stay clean.

## 10. Non-functional requirements

| Area | Target |
|---|---|
| Scan speed | Photos: first validated results **2–5 s**, typical complete **10–15 s** (reference corpus). Videos/audio: first results target **3–8 s**; completion scales with library size (metadata/header-first passes; byte hashing of large media is lazy and size-capped — §10A). Documents/archives: directory/header passes target photo-like times on ≤10 MB files; archive *member* validation is on-demand, never a full-scan tax. Speed never bought by silently truncating coverage |
| Termination | Every scan ends Completed / Partial / Cancelled / Failed with per-source accounting |
| Memory | Streaming/bounded pipelines; no full-library bitmap residency; lazy thumbnails; graceful behaviour on 2 GB RAM devices at API 24–29 |
| Battery/heat | Bounded concurrency, cancellable work, no busy polling; foreground-service only if a scan legitimately outlives the screen (decision in Phase 2) |
| Storage | Scan writes nothing except user-initiated restores + small on-device history; no hidden caches of user photos |
| Integrity | 100% of restores byte-identical (SHA-256 before == after) or reported failed — never “mostly restored” |
| Privacy | Photos and metadata never leave the device; EXIF is read locally for thumbnails/quality only and is never uploaded or rewritten into restored files (bytes preserved) |
| Accessibility | WCAG-conscious contrast, touch targets ≥48dp, TalkBack labels, reduced-motion respect (see standards doc) |

## 11. Success metrics (measured on controlled experiments, never on marketing counts)

- **Precision of “Confirmed in Trash”** = 100% on fixtures (nothing mislabelled as deleted).
- **Existing-media false-presentation rate** = 0 (active gallery photos shown as candidates).
- **Thumbnail mislabelling rate** = 0 (every thumbnail-class item labelled thumbnail-class).
- **Restore integrity** = 100% SHA-256-identical restores; failures reported, never faked.
- **Per-category precision/recall** (expansion): the zero-tolerance metrics above apply
  independently per category (photo/video/audio/document/archive) — a category ships
  only when its own false-presentation and mislabel rates are 0 on fixtures; recall
  targets per category are set in the validation plan (E-13…E-17), never averaged away.
- **Genuine recall** on E1/E2 fixtures (trashed items present in the bin/media store): ≥98% (device/OEM variance investigated, not hidden).
- **Scan termination accuracy**: 100% of runs end in a truthful terminal state with per-source counts reconciling to the UI.

## 12. Roadmap at a glance

The 17-phase roadmap, numbered **0–16**, is specified in DEVELOPMENT_ROADMAP.md.
**Current state (2026-12-14):** Phase 0 complete; Phase 1 (foundation) and Phase 2
(E1 photo trash engine) implemented in source with owner execution verification
pending; expansion inserts generalisation + per-category work into Phases 3–10 in binding execution order **3A → 3 → 4 → 4A → 5 → 5A** with per-phase owner gates (DEVELOPMENT_ROADMAP)
without renumbering (subphases 3A/3B…), preserving photo milestones. No phase
starts automatically — each transition is owner-approved.

## 13. Key assumptions and open decisions (Phase 0)

| # | Assumption / decision | Status |
|---|---|---|
| A-01 | `READ_MEDIA_IMAGES` **and `READ_MEDIA_VIDEO`** declarations will be submitted for approval (**conditional — approval never assumed; reduced-access fallbacks ship if denied/delayed**); the in-app UX must still degrade honestly under partial access. `READ_MEDIA_AUDIO` needs no Play declaration but **is a dangerous runtime permission** (in-context consent) | To confirm with owner before release planning |
| A-02 | All-Files Access is **excluded from the baseline manifest**; inclusion is a separate, evidence-gated decision (Phase 2 spike + Play declaration) | **Locked for Phase 0/1** |
| A-03 | Restore destination: system Trash un-trash **in place** for E1 items (original preserved); otherwise **`Pictures/File Recovery/`** (MediaStore; branding corrected 2026-12-14 — Phase 1/2 reports retain the historical “Photo Recovery” naming as records) with collision-safe ` (1)`, ` (2)` naming — never overwrite | **Locked (Phase 1 correction), branding amended 2026-12-14** |
| A-04 | Flutter↔Kotlin bridge: **Pigeon-generated type-safe APIs** (pigeon 30.0.4) + typed FlutterApi event stream; schema in `pigeons/recovery_api.dart` | **Locked (Phase 1)** |
| A-05 | OEM bin deep-links: intents to OEM gallery trash screens are fragile across versions; Recovery Assistant will use *guided manual steps* with optional best-effort intent, never a promise to open it | Proposed |
| A-06 | Advanced raw USB SD recovery (Phase 16): **conditionally feasible via authorised USB Host mass-storage communication** with a removable card/reader (app speaks BOT/SCSI and parses FAT32/exFAT itself). This is *not* internal block-device access. Research spike with evidence gate; no v1 claim | Open (Phase 16) |
| A-07 | **Expansion decisions (2026-12-14):** (a) All-Files Access stays out of the baseline — reconsidered only on a failed evidence gate (§9); (b) documents/archives on API 33+ are SAF-centric by design; (c) distinct trashed items stay individually restorable even when byte-identical — **hash equality creates a presentation group only; it never merges identities or discards a distinct item's evidence/restorability, and diagnostics count distinct items** (FR-21) — the Phase-2 within-source duplicate rejection is replaced by grouping in Phase 3; (d) RAR/7Z carry **no recovery claim** until a dedicated parser feasibility gate passes | Owner-approved with expansion |

## 13A. Amendment record — scope expansion (2026-12-14)

- **Owner decision:** expand from photos-only to All File Recovery & Restore
  (photos, videos, audio, documents, archives/other) as one unified product;
  same repository, applicationId, history and visual identity. Planning and
  documentation only in this step; implementation awaits approval of the
  revised architecture/roadmap (PRODUCT_SCOPE_EXPANSION_REPORT.md).
- **Preserved:** Phase 1 architecture and Phase 2 E1 photo engine (implemented,
  execution-unverified), genuine validation/previews/restore, lifecycle and
  storage corrections, Pigeon bridge (versioned; v3 planned for categories),
  design system, regression tests.
- **Superseded by this amendment:** “Photos only” scope row (§2), FR-01/FR-03
  wording, Phase-2 duplicate-rejection behaviour (→ FR-21 grouping), policy
  baseline now covering `READ_MEDIA_VIDEO` declaration. Everything else in the
  evidence/truth rules (§7, §8) is unchanged and now applies per category.

## 14. Sources

Official references are collected in ANDROID_COMPATIBILITY_AND_POLICY.md §10 and
COMPETITOR_AND_CUSTOMER_ANALYSIS.md §7. Key ones for this PRD: Android MediaStore
trash API, Selected Photos Access (API 34), scoped storage, Play target-API and
Photo/Video-permissions policies, and 16 KB page-size requirements.
