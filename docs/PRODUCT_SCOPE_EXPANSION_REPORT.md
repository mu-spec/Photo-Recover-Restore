# Product Scope Expansion Report — All File Recovery & Restore

> **Type:** Research, planning and documentation only. **No production source, manifest,
> dependency, Gradle or UI-asset change was made in this step; nothing was built, analysed,
> tested, emulated or device-run; nothing was pushed.** All execution remains
> **NOT EXECUTED — RESERVED FOR PROJECT OWNER**.
> **Date:** 2026-12-14 · **Companions:** MASTER_PRD.md §13A, RECOVERY_ARCHITECTURE.md §13,
> RECOVERY_TECHNIQUE_MATRIX.md T-26…T-34, ANDROID_COMPATIBILITY_AND_POLICY.md §4.2A/§4.3A.
> **Gate:** expansion implementation begins only after owner approval of this report and the
> amended documents.
> **Post-approval corrections (2026-12-14):** the owner conditionally approved the expansion
> subject to nine documentation corrections (applied before any Phase 3A work; logged in §9).
> Phase 3A has **not** begun and starts only on explicit owner authorisation.

---

## 1. Previous scope vs new scope

| Aspect | Previous (Phase 0–2 as built) | New (owner-approved expansion 2026-12-14) |
|---|---|---|
| Product | Photo Recovery & Restore — photos only | **All File Recovery & Restore** — photos, videos, audio, documents, archives/other |
| Repo / identity | `mu-spec/Photo-Recover-Restore`, applicationId `app.photorecovery.photo_recovery`, charcoal/emerald/gold | **Unchanged** — same repo, history, applicationId, visual identity |
| Primary action | “Recover Photos” | **“Recover All Files”** + optional per-category entries (Photo/Video/Audio/Document/Other) |
| Scan modes | Single coordinated scan, no mode choice | Same — unified scan + category-scoped scans; **no Standard/Deep modes** |
| Evidence tiers | E1…E4, classes VERIFIED_TRASHED etc. | **Unchanged**, applied per category; zero-tolerance metrics now per-category |
| Photo engine | Phase 2 E1 MediaStore Images trash, validation, previews, un-trash restore, contract v2 | **Preserved as-is**; generalised in Phase 3A/4A without behavioural change to photos |
| Permissions baseline | IMAGES + VISUAL_USER_SELECTED + legacy declarations (≤32) | + `READ_MEDIA_VIDEO` (declared) + `READ_MEDIA_AUDIO` (**dangerous runtime permission**, no Play declaration regime); documents/archives via SAF/files picker. **No manifest change in this planning step** |
| All-Files Access | Out of baseline | **Still out** — reconsidered only on a failed evidence gate (§6) |

## 2. Feasibility by category (evidence class per method)

Confirmed deletion evidence (E1/E2) vs possible surviving copies (E3) vs carved fragments
(E4) vs ordinary existing files (never presented) — the tiers themselves are unchanged;
what differs per category is which tiers are *reachable* on modern non-rooted Android
(min API 24, target 36).

### 2.1 Photos — unchanged, shipped engine
- **E1 MediaStore trash (API 30+):** implemented Phase 2 (T-01). **Formats actually
  implemented (source-audited 2026-12-14): JPEG, PNG, WebP, GIF, HEIF (incl. HEIC brands),
  AVIF** — header-validated by `ImageHeaderParser` with unit tests for each.
  **BMP and RAW (DNG/TIFF) are NOT implemented** (no sniffer, no `ImageFormat` value, no
  test) and carry no claim until a dedicated validator+test gate passes.
- E2 OEM bins: CONDITIONAL, device-probed (E-02). E3 legacy survivors (API 24–29): Phase 3.
  E4 in-stream carving: Phase 4 (T-09…T-14 verdicts stand).

### 2.2 Videos (MP4/MOV/MKV/AVI/WebM/3GP)
- **E1 (T-26): CONFIRMED at API level.** `MediaStore.Video.Media` inherits
  `MediaColumns.IS_TRASHED`/`DATE_EXPIRES` (official reference, verified 2026-12-14);
  `createTrashRequest` is collection-agnostic. Same query/consent machinery as photos.
- **Validation (T-30):** ISO-BMFF/EBML/RIFF structural walk + bounded
  `MediaMetadataRetriever` probe + one sampled frame. Platform decode support varies
  (some MKV/AVI) — container validity remains provable; undecodable previews are honest.
- E3 survivors generalise from T-03/T-05/T-15 (Phase 3/5). E4 carving for video is
  **not** claimed in v1 scope beyond head-structure validation of survivors.
- **Limit:** only provider-trashed items carry E1; large files use the lazy-hash policy
  (T-34) with restore-time hash verification always on.

### 2.3 Audio (MP3/WAV/AAC/M4A/FLAC/OGG/recordings)
- **E1 (T-27): CONFIRMED at API level** (`MediaStore.Audio.Media` trash columns verified).
- **Validation (T-31):** per-format header/frame walks + bounded retriever metadata;
  cheap even on long recordings (sampled windows, labelled).
- **Honest limit:** recordings deleted inside recorder apps often live in app-private
  storage (T-17 REJECTED — never read). Such items are absent, never fabricated (E-14).

### 2.4 Documents (PDF/DOC/DOCX/XLS/XLSX/PPT/PPTX/TXT/CSV/…)
- **Trash columns exist on Files; visibility/restoration is the open question.**
  `MediaStore.Files.FileColumns` implements `MediaColumns`, so `IS_TRASHED`/
  `DATE_EXPIRES` are inherited on the Files API surface (verified 2026-12-14; an earlier
  “not documented” note from an inconclusive extraction is withdrawn). Whether other
  apps' document rows surface under trash matching in our permission plane, and whether
  un-trash restore works on Files URIs, is **CONDITIONAL on E-15 device probes** (T-28).
- **Reachable honestly:** SAF subfolder trees / document-picker grants survivors E3
  (API 30+ picker bars internal/SD/Download roots — fallbacks in compat §3.1);
  app-bin `.trashed-*` files E2-only-with-probe else E3 (T-29); path walks only on the
  API 24–28 legacy band (29 transitional), API 30+ via MediaStore/SAF planes only.
- **Validation (T-32):** PDF xref sanity, OOXML/ODF container checks, OLE2 magic,
  TXT/CSV heuristics (weakest, labelled). Nothing executes file content; password/IRM
  files are opaque-valid byte copies, labelled.
- This is the category where expectation management matters most: copy must say
  “surviving copies and app recycle bins” where that is the truth — never “deleted
  documents recovered from internal storage”.

### 2.5 Other / archives (ZIP/RAR/7Z/…)
- **ZIP (T-33): CONFIRMED design** — central-directory inspection + on-demand member
  extraction with CRC validation and archive-safety caps (zip-slip, bombs, entry caps).
- **RAR/7Z: UNVERIFIED — no claim.** No platform API; a compliant decoder is a dedicated
  spike (complexity, dependency justification, 16 KB, Play scrutiny). Until gated,
  `.rar`/`.7z` may be *listed* with an honest unsupported state only.

### 2.6 What is categorically NOT claimed (any category)
Unrestricted recovery of permanently deleted internal-storage data on modern
non-rooted Android; reading other apps' `Android/data`/`/data/data`; decrypted backups;
root/Shizuku/hidden-API paths. The expansion changes none of the platform physics —
it widens the *legitimate* surface (media trash of three types, SAF, survivors).

## 3. Reusable components (preserve, do not rewrite)

| Component | State | Expansion use |
|---|---|---|
| Scan coordinator + lifecycle/cancellation/terminal states | Shipped Phase 1–2 | Unified + category scans unchanged |
| Capability/volume model | Shipped | Extends to per-type states (IMAGES/VIDEO/AUDIO/SAF) |
| MediaStoreTrashSource pipeline (query, IS_TRASHED verify, expiry, per-volume honesty) | Shipped (Images) | Refactored to collection-parameterised adapter (T-26/T-27) |
| Content validation substrate (streaming SHA-256, sampled probe pattern) | Shipped | Per-category validators plug into same shape |
| Preview generator (bounded app-private JPEGs) | Shipped | Category previews reuse caps/cache (video frame, PDF page) |
| Restore: consent un-trash chunking ≤1000, revalidation, hash verify | Shipped | Video/Audio URIs identical mechanics; Path B per-category folders |
| Pigeon bridge discipline (typed DTOs, versioned) | v2 shipped | v3 additive (category, durationMs, pageCount, counters) |
| Central classifier + evidence tiers + diagnostics reconciliation | Shipped (photo scope) | Category-scoped rules; FR-21 grouping correction replaces Phase-2 duplicate rejection |
| Design system (tokens, components, charcoal/emerald/gold) | Shipped | Categories are content; no identity change |
| Regression tests (authored, owner-run) | Shipped, **not executed by agent** | Photo tests become the Phase-3A regression gate |

## 4. Required architecture changes (planning summary — detail in RECOVERY_ARCHITECTURE §13)

1. **Phase 3A generalisation first:** category/format fields on the candidate model
   (identity stays volume+URI; hash is an attribute, never identity), bridge v3 additive,
   per-type capability states, duplicate-rejection → presentation grouping (FR-21:
   distinct trashed items stay individually restorable even if byte-identical).
2. **Generalised E1 adapter:** one MediaStore trash source, three collection configs,
   validator + permission injected per config; category asserted by construction and
   re-checked by the classifier (source/category isolation).
3. **Validator registry:** photo (shipped), video (T-30), audio (T-31), document (T-32),
   archive/ZIP (T-33) — all returning the existing `ContentValidation` shape; failure
   preserves deletion evidence exactly as photos do.
4. **Category previews** (FR-22): video sampled frame + duration; audio metadata +
   tap-to-play own bytes (never autoplay); document first-page/excerpt (never execute);
   archive member listing.
5. **Restore:** Path A un-trash unchanged per collection; Path B destinations per
   category (`Pictures|Movies|Music|Documents/File Recovery/`); MIME from validated
   format; never overwrite; hash-verify always (including lazy-hashed large media, T-34).
6. **Diagnostics:** per-category × per-source counters reconciling with UI (FR-24).

## 5. Permission & policy requirements (detail in ANDROID_COMPATIBILITY_AND_POLICY §3/§4.2A/§4.3A)

- `READ_MEDIA_IMAGES` + `READ_MEDIA_VIDEO`: Play-restricted; one Photo & Video declaration
  arguing picker insufficiency (whole-library + trash enumeration is core functionality),
  demo video, test instructions. **Approval is conditional and never assumed** — if denied
  or delayed, the reduced-access fallbacks (compat §4.2A) are the shipped behaviour.
  Selected-access (API 34+) accommodated per type.
- `READ_MEDIA_AUDIO`: **dangerous runtime permission** (manifest + in-context consent),
  outside Play's Photo & Video declaration regime (official training docs restrict only
  IMAGES/VIDEO to declaration); all-or-nothing; working audio-less path on denial.
- API ≤32: `READ_EXTERNAL_STORAGE`; ≤28 write declaration unchanged. API 24–29 trash is
  UNSUPPORTED honestly (survivors only).
- Documents/archives baseline: SAF subfolder trees / document-picker grants + MediaStore.Files
  where visible (API 30+ root bars and fallbacks: compat §3.1).
- **`MANAGE_EXTERNAL_STORAGE`: remains excluded from the baseline.** Expansion does not
  create necessity: E1 media trash needs no AFA (official AFA page's permitted-use examples
  include backup/restore and document management, but permission necessity is still the test,
  and SAF/MediaStore baseline is fully functional). Reconsideration gate: a device experiment
  proves the SAF/MediaStore baseline cannot reach a *core* technique + owner accepts
  declaration risk. Fallback architecture per category is specified in §4.2A — each category
  has an independent honest reduced path; no category blocks another.
- **No manifest changes were made in this planning step** (per task restriction).
  Permission additions land with their implementation phases + owner-run manifest audit.

## 6. Revised roadmap (detail in DEVELOPMENT_ROADMAP.md)

Numbering **0–16 preserved**; photo milestones intact. **Binding execution order:
3A → 3 → 4 → 4A → 5 → 5A** (full entry/exit gates in DEVELOPMENT_ROADMAP's sequence table):
**3A** candidate/bridge generalisation (first, regression-gated; entry also requires the
Phase 1/2 baseline verification to have been owner-run) → **3** hidden/caches → **4**
carving → **4A** video/audio E1 + validators (T-26/T-27/T-30/T-31/T-34) → **5**
shared/backups/SD → **5A** documents & archives (T-28/T-29/T-32/T-33, RAR/7Z explicitly
spiked separately, unclaimed). No step starts until its predecessor's gate is owner-signed. Phases 6–10 gain per-category scope
(classification, dedup/grouping, Path B restore, performance E-17, validation E-13…E-17);
Phases 11–16 unchanged except listing/declaration scope grows per category. Phase 16 (raw
USB SD, T-25) remains conditional and category-agnostic.

**Recommended next phase:** Phase 3A (generalisation) — smallest-risk step: no new recovery
claims, photo engine protected by its regression suite, unblocks everything after it.
Owner gates before it: (1) approve this report + amended docs; (2) run the pending
Phase 1/2 verification (build/analysis/tests/device E-01/E-02) so the generalisation
baseline is proven, not assumed.

## 7. Risks & limitations

- **Verification debt:** Phases 1–2 are implemented but **not executed** (owner-reserved).
  Generalising on an unverified baseline is the top risk — hence the 3A gate above.
- **Documents expectation risk:** SAF-centric truth may disappoint “deep recovery”
  expectations; copy discipline (PRD §8) is the mitigation, not broader permissions.
- **Files-provider variance:** MediaStore.Files visibility/trash behaviour is OEM-probe
  territory (E-15); no document-trash claim ships before probes.
- **RAR/7Z dependency risk:** decoder choice has Play/16 KB/licensing weight; unclaimed
  until spiked.
- **Declaration risk:** Photo & Video approval is conditional and never assumed (strong
  picker-insufficiency argument, but Play decides);
  §4.2A fallbacks keep every category functional regardless.
- **Performance:** video-heavy libraries stress IO/battery; T-34 lazy hashing + E-17
  budgets are the controls; nothing is silently truncated.
- **Competitor note (advertised only):** DiskDigger's listing (re-inspected 2026-12-14:
  2.9★, ~0.51M reviews, 100M+) itself concedes limited non-root search and All-Files
  dependence — consistent with our physics; mechanisms remain unverified (E-11).

## 8. What this step did not do

No code, manifest, dependency, Gradle or asset changes. No builds/tests/analysis/emulators/
device runs/CI. No push. Phase 1/2 reports preserved untouched as historical records.
Implementation of the expansion awaits owner approval of the revised architecture/roadmap.


## 9. Post-approval documentation corrections (2026-12-14, §1–§8 as corrected)

Applied to the nine permanent docs + this report, before any Phase 3A work. Documentation
only — no code, manifest, dependency, asset or build change; nothing executed.

1. **Audio permission classification:** `READ_MEDIA_AUDIO` corrected everywhere from
   “normal/ordinary” to **dangerous runtime permission**, distinguished from Play's
   Photo & Video *declaration* regime (IMAGES/VIDEO only).
2. **SAF access:** API 30+ picker bars internal-storage root, reliable SD roots and the
   Download directory as `ACTION_OPEN_DOCUMENT_TREE` targets (and `Android/data`/`obb`
   file picks) — documented in compat §3.1 with fallbacks (subfolder trees,
   document-picker grants, MediaStore.Downloads/Files plane, legacy bands); all
   “pick Downloads/the SD card” assumptions corrected (T-28, E-15, §2.4/§5 above).
3. **Files trash columns:** `MediaStore.Files.FileColumns` **implements `MediaColumns`** —
   `IS_TRASHED`/`DATE_EXPIRES` are inherited on the Files surface (earlier inconclusive
   extraction withdrawn). T-28 remains CONDITIONAL on E-15 *behaviour* probes
   (visibility of other apps' document rows, owner enforcement, restore on Files URIs).
4. **API bands separated:** 24–28 legacy traversal, 29 transitional (target-29 opt-out
   only), 30+ scoped enforced — with the explicit rule that `READ_EXTERNAL_STORAGE` on
   API 30–32 grants MediaStore media reads only, never unrestricted traversal.
5. **Format audit vs Phase 2 source:** implemented = JPEG/PNG/WebP/GIF/HEIF (incl. HEIC
   brands)/AVIF (parser + tests). **BMP and RAW are not implemented** (no sniffer/enum/
   test) — all “implemented” descriptions corrected; future support needs its own gate.
6. **Restore destinations:** per-category `Pictures|Movies|Music|Documents/File Recovery/`
   (File Recovery branding, superseding “Photo Recovery” folder names in forward docs;
   Phase 1/2 reports keep historical naming). Genuine system-trash items still restore
   **in place** at their original location.
7. **Distinct identities:** hash grouping is presentation-only (FR-21 strengthened in
   PRD/architecture/rules/roadmap §7) — identical-byte trashed items keep separate
   identities, evidence and restorability; diagnostics count distinct items.
8. **Execution order:** binding sequence **3A → 3 → 4 → 4A → 5 → 5A** with entry criteria
   and exit gates (roadmap sequence table; §6 above; PRD §12). 3A entry additionally
   requires the Phase 1/2 baseline verification to be owner-run first.
9. **Play approval conditional:** declaration approval treated as conditional/never
   assumed in PRD A-01, compat §4.2/§4.2A and §5/§7 above; independent reduced-access
   fallbacks preserved; All-Files Access remains gated on device evidence + owner risk
   acceptance (§4.3A), unchanged by this correction round.

**Status after corrections:** expansion remains *conditionally approved*; Phase 3A has not
begun and begins only on explicit owner authorisation.
