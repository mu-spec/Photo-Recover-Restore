# DESIGN AND UX STANDARDS

> **Status (Phase 12 source):** Permanent charcoal · emerald · champagne-gold identity,
> centralized Flutter tokens/theme and reusable components are applied across Home,
> permissions, scan/results, details, restoration, Settings and Engineering Diagnostics.
> Screen and asset inventories are recorded in `docs/PHASE_12_SCREEN_INVENTORY.md` and
> `docs/PHASE_12_ARTWORK_REVIEW.md`. **No Phase 12 build, test, rendered review, accessibility
> service pass or owner approval is claimed; all remain deferred.**
> **Direction (owner-specified):** charcoal · emerald · restrained champagne gold.
> Earlier navy/blue directions and Phase 0/photo-only planning notes below are
> historical and superseded where they conflict with this current identity and
> the all-file product. Detailed Phase 11 implementation truth is in
> `docs/PHASE_11_DESIGN_SYSTEM.md`.
---

## 1. Design promise

The app must read as a professionally designed commercial product built by specialists —
never as a generic template, a default-Flutter sample, or category-clipart. A user who has
just lost photos is anxious; the interface must feel like a calm, precise instrument:
**“we will show you exactly what still exists, exactly what it is, and exactly what happens next.”**

Non-negotiables: premium restraint over decoration; image-first results; honest labels
(PRD §8) integrated into the visual system (badges are design elements, not afterthoughts);
no cartoon artwork, no placeholder illustrations, no cluttered card-walls. The product must
never look AI-generated, like a generic Flutter template, a developer dashboard, a futuristic
technology demo, or a collection of repetitive decorative cards — it must read as a real
commercial product designed by an experienced mobile UI/UX team, using the approved
reference as guidance (never as a flattened background image).

## 2. Visual identity

| Element | Standard |
|---|---|
| **Palette** | Charcoal surface family — background `#0F1115`, primary surface `#171A20`, elevated `#1E232B`; **emerald `#1FA971`** is the primary interaction colour (pressed `#178A5C`); secondary mint `#7ED9B2` for in-progress accents only; **champagne gold `#D6B36A`** as a subtle supporting highlight only (brand mark, artwork accents — never body text, never a second primary); text `#F5F2EA` / secondary `#A8AFB8`; hairlines `#2B313A`; semantic success `#34C759`, warning `#F4B740`, error `#E56B6F`. On emerald, foreground is near-black green (`#06110D`) so button labels meet WCAG AA (white on `#1FA971` does not at button sizes). Locked as design tokens in `lib/theme/design_tokens.dart`, consumed via `lib/theme/app_theme.dart`; screens/components must not hard-code colours. Semantic colours must remain distinguishable **without colour alone** (icon + text always). No rainbow or decorative gradients (at most a subtle photographic scrim on hero artwork), no glowing effects, glassmorphism, or decorative badge clutter |
| **Typography** | One grotesque family, bundled offline (open-license, e.g. Inter-class) with explicit weights: Display (tight, -1% tracking), Title, Body, Caption/labels in tracked uppercase micro-type for evidence badges. Fallbacks degrade to platform sans without layout shift. Minimum body 14sp; scan-critical labels never below 11sp. Tabular numerals for counts, timings and technical values so figures align and never jitter |
| **Iconography** | Single consistent stroke family (1.75dp stroke, rounded caps, 24dp grid — Material Symbols / custom set drawn to the same spec). Domain icons, evidence-badge icons and nav icons share the system. No mixed emoji/icon-font/illustration mashups |
| **Artwork** | Realistic photographic imagery only, original or appropriately licensed and bundled locally (Phase 1 hero: licensed Unsplash landscapes in `assets/hero/`, see its `SOURCES.md` — landscape backdrop, overlapping framed photos, refined emerald recovery-arrow badge; natural light, believable depth, professional proportions; produced as one colour-graded composite so framing/shadows/grade are consistent at every width — never assembled from live widgets over a backdrop, which reads as pasted stock). **Zero** cheap stock illustrations, emojis, visibly AI-distorted imagery, generic placeholder graphics, cartoon mascots, or stock-photo-of-a-phone-on-a-desk filler. The approved reference is guidance for composition, never a flattened background image to ship |
| **Shape & depth** | Restrained radius scale (12/16/24dp), hairline borders over shadows, elevation only for true overlays (sheets/dialogs). Glassmorphism: effectively banned except a single scrimmed bottom-bar treatment if it survives review. No card-inside-card-inside-card |
| **Motion** | Meaningful only: scan progress tied to real per-source states, result insertion with subtle stagger (≤60ms/item, capped), restore confirmation with integrity check pause. Respect system reduced-motion. No perpetual decorative animation, no fake “scanning…” theatre detached from engine events |

## 3. Layout & navigation

- **One primary action:** “Recover All Files” dominates Home. Quiet, independently
  accessible category actions follow it; no feature carousel or cross-promotion tiles.
- Keep the customer journey shallow: Home → scan/results → file details → restore/outcome.
  Settings and engineering diagnostics are pushed secondary destinations. Do not add bottom
  navigation or a separate results screen unless it solves a real navigation problem; no screen
  should exist only to increase the screen count.
- **Engineering Diagnostics is a separate destination, never the home surface** (development
  builds and internal verification): it carries API levels, contract versions, volume ids,
  raw capability states, session ids, failure codes and manual reconciliation actions.
  The home surface carries no diagnostics link or technical controls: Engineering
  Diagnostics is reached through **Settings** (header gear) and contextual terminal
  actions only. Advanced folder authorization, manual refresh and storage details likewise
  live in Settings/Diagnostics, never competing with the primary action. Do not expose an
  engineering dashboard as the customer experience at any phase.
- Edge-to-edge correct on API 35/36 (insets-aware bars, gesture-bar clearance), predictive-back
  compatible, large-screen responsive (≥600dp: two-pane results/inspector where it helps;
  never a stretched phone layout). Portrait is the phone default, **not** a lock.
- Spacing on an 8dp grid; screen margins 20–24dp; touch targets ≥48dp; thumb-reach primary actions.

## 4. Screen-by-screen standards (content requirements, not final designs)

### 4.1 Home / Recover entry
- Compact branded header (restrained gold recovery mark, “All File Recovery”, one short honest subtitle) with a refined **Settings** action — the only header action.
- Retain realistic, bundled photography when its provenance is documented; the current local hero is photo-led. Adjacent universal-file copy and genuine category actions establish scope without floating decorative symbols.
- Single prominent emerald **Recover All Files** action appears before secondary access details and category actions. Photos, videos, audio, documents and the implemented ZIP archive scope use compact category actions. First-fold fit is a deferred rendered-review check, not a source-only claim.
- Per-media permission meanings remain independent and customer-readable. Selected-access copy distinguishes a partial selection and offers only a real Android authorization action. Folder access stays user-selected and scoped. No permission wall at cold start.
- Quiet secondary links (future): Restoration history · Recovery Assistant. Nothing else competes. In Phase 1 (no recovery sources registered) the scan ends in a compact honest “Recovery is under development” informational panel (plain hairline surface, one sentence, no failure-code exposition and no diagnostics control on the customer surface); the home surface must never imply recovery is already available.

### 4.2 In-context permission moment
- Request at tap-time with a pre-permission rationale sheet (what we scan, what we never do:
  offline, no upload, originals untouched). System dialog follows. Denial ⇒ graceful reduced-scope
  explanation + still-usable paths (SAF folder scans, assistant). Selected-access ⇒ explicit
  “You chose N photos” state with **Allow photo access** (the system dialog re-offers full access) / **Choose again**.

### 4.3 Scanning
- Per-source honest progress list (Trash · Gallery folders · Messages · SD card · Caches…)
  with real states (queued / running / done N found / skipped — not authorised / failed — reason).
- Clean presentation: a centred indeterminate emerald ring with a photo glyph, the current phase in words, real per-source counts (tabular numerals) when the engine reports them, and a full-width, always-reachable **Stop scan** action. Reduced motion replaces the ring animation with a static ring; all animation stops the moment the authoritative terminal state arrives.
- **No fake percentage.** Unknown totals display as indeterminate activity, not fabricated bars, percentages, elapsed times or source activity.
- First validated results link appears the moment candidates exist (2–5 s target); scan continues in background of the results screen with a persistent status chip; cancel is always reachable and honest about what was kept.
- Battery/heat courtesy line only if a long scan is genuinely running (“Scanning large SD card…”).

### 4.4 Results (image-first)
- Grid-first (configurable list for accessibility), lazy thumbnails, each cell: photo,
  **evidence badge**, true dimensions + size, domain micro-label.
- Domain organisation = segmented control / chips with counts: Gallery/CAMERA · Downloads ·
  Screenshots · Messaging · Cache/Thumbnails · SD Card/Other · Unknown. Counts reconcile with diagnostics.
  Presentation direction (owner-approved reference, for later phases): compact, image-first
  source rows with real previews and accurate counts — never the reference image's illustrative
  numbers, and never existing gallery photos presented as recovered.
- Filters: Evidence (Confirmed in Trash / Copies found / Thumbnails / Rebuilt), Type (JPEG/PNG/WebP/HEIC),
  Size, Date found. Sort: Newest/Oldest/Largest. “Hidden by filters” disclosure with counts+reasons, expandable.
- Similar-photo clusters visually grouped (“Similar · 4”) — expandable, never pre-collapsed into one.
- Exact-duplicate groups show one representative + “N identical copies” with sources listed in inspector.
- Selection model: tap toggles (with haptic-free subtle ring), long-press = inspector preview,
  select-all per filter scope is explicit about scope (“Select all 37 in this view”).

### 4.5 Preview / inspector
- Full-bleed image (sampled decode), then the facts panel: classification + evidence explanation
  (“Found in Trash” vs “A copy in WhatsApp Images — we can’t confirm it was deleted”),
  measured dimensions/bytes/format, source path (tap-to-copy), found-via (adapter/host file for carved items),
  thumbnail warning where applicable, restore button. Zoom/pan for inspection. No enhancement/edit tools.

### 4.6 Restore & confirmation
- Review sheet: N items, destinations (“Back to Gallery”, or original folder for un-trash),
  collision policy (“existing files are never overwritten”), integrity promise (“copied byte-for-byte and verified”).
- System consent dialog (un-trash batches) presented as *Android’s* step — copy prepares the user for it.
- Result report per item: Restored ✓ (hash verified) / Failed — reason / Skipped — already in gallery.
  Partial success is a first-class outcome, never rounded up to “Done!”.

### 4.7 History (“Recovered”)
- Chronological on-device log: thumbnail, class, source, destination, date, integrity ✓.
  Tap re-opens in gallery (external) or inspector facts. Clear-history is explicit and separate from deleting photos (we never delete user photos).

### 4.8 Recovery Assistant
- Guidance content, clearly framed as guidance: find-my-bin instructions per OEM (Samsung/Xiaomi/Pixel/…),
  Google Photos trash rules (30/60-day, account-specific), SD-card “stop writing, eject” steps,
  backup locations checklist, “don’t root/flash/clean” warnings, when a professional service is realistic.
- Optional best-effort deep-links to OEM trash screens with graceful fallback to steps (never a broken promise button).

### 4.9 Empty / partial / failed states
- **Nothing found:** say what was searched (sources + access scope), what that means, and the
  next guided step — never a bare “0 photos” dead end, never an invitation to “scan deeper” we don’t have.
- **Partial:** banner naming failed/skipped sources with reasons + Retry-failed action.
- **Denied access:** what remains possible (selected photos, SAF folders, assistant) — sell honesty, not features.

## 5. Copy standards (UI text is a trust surface)
- Plain, calm, precise. Short sentences. Numbers always paired with units and scope.
- Forbidden patterns: “Recover ALL your deleted photos”, “100% recovery”, “Deep scan found N deleted photos” (when N includes copies/thumbnails), invented urgency (“Act now!”), fake percentages, lorem/placeholder strings in any screenshot.
- Evidence badge wording (frozen family): **Confirmed in Trash** · **Copy found** · **Thumbnail copy** · **Rebuilt from cache**, each always accompanied by measured size (and, for thumbnails, the word “smaller” context).
- Counts must reconcile: Home/results/diagnostics/history never disagree.

## 6. Accessibility & responsiveness
WCAG AA-minded contrast on charcoal (phase-13 audit; gold is never the sole carrier of essential text), forced-colour/`prefers-reduced-transparency`
consideration, TalkBack-first badge semantics, **320dp screen widths and 200% text scaling
without overflow, truncation of critical labels, or loss of primary actions**, reduced-motion
support (scan indicators stop/replace animation under system reduced-motion and always stop
at authoritative termination), landscape/tablet/foldable layouts tested at ≥600dp,
edge-to-edge status/navigation bar handling with safe-area insets at every API level,
dark-first design (app is dark-mode native; light theme only if it meets
the same premium bar — no washed-out afterthought). Touch targets ≥48dp even where
visual density is compact.

## 7. Approval gates
0. **Already established (Phase 1 corrections, owner device-verified):** the tokenised design
   system (`lib/theme`), reusable components (`lib/components`), the primary Recovery
   interaction organisation, and the separate Engineering Diagnostics destination. These are
   the permanent foundation; later phases refine tokens/artwork within them rather than
   restructuring. Any change that weakens presentation quality below this bar is a regression.
  The owner-approved charcoal/emerald/gold identity and reference screens (Phase 1 visual
  upgrade) supersede the earlier navy/blue palette within these same token contracts.
1. **Phase 12:** screen/source integration and artwork inventory are implemented locally; rendered
   owner review, accessibility-service review and execution verification remain outstanding.
   Refinement must preserve the token contracts established here or migrate them in one reviewed change.
2. **Phase 13:** Recovery Assistant only after the Phase 12 review/verification gates; do not begin it here.
3. No *final production* screen enters implementation without its gate. Store screenshots (Phase 16) must be
   captures of approved screens — never mocks that overstate behaviour (Play deceptive-behaviour risk).


---

## 11. Expansion UX planning — all file categories (amendment 2026-12-14)

Original 2026-12-14 planning amendment; Phase 12 source integration is recorded in
`docs/PHASE_12_SCREEN_INVENTORY.md`. The charcoal/emerald/restrained-gold identity is
unchanged — categories are *content*, not a new identity. Planned copy below remains subject
to the actual engine capability boundary; in particular, the shipped archive action is labeled
ZIP archives and does not claim RAR/7-Zip support.

### 11.1 Home (information hierarchy)
- Primary action: **Recover All Files** (one unified scan across authorised
  categories). Below it, quiet category entries — Photo Recovery, Video
  Recovery, Audio Recovery, Document Recovery, Other File Recovery — each
  scoping the same engines to one category (same lifecycle, same honesty rules).
- Settings stays a secondary destination; Engineering Diagnostics remains
  behind Settings, never a home surface.
- Every entry names what it can reach given *current* permission state
  (e.g. “Video access not granted”) — never a dead-end promise.

### 11.2 Scan behaviour (all categories)
- One tap starts; progressive results; honest progress (items examined per
  category, no fake percentages); responsive cancel; terminal states
  Completed / Partial / Cancelled / Failed exactly as shipped for photos.
- No “Standard/Deep” modes, ever. Depth differences come only from permission
  state and evidence availability, stated plainly.

### 11.3 Results per category (planning)
- **Photos:** shipped grid/previews; groups for identical copies (FR-21) with
  per-item evidence preserved.
- **Videos:** thumbnails (sampled frame, labelled as frame) + measured duration
  + dimensions; corrupt/undecodable videos are rejected with reason, never
  shown with fake thumbnails.
- **Audio:** metadata tiles (title/artist/album/duration measured); playback
  preview only on explicit tap of the candidate's own bytes; no autoplay.
- **Documents:** name + format + size; safe preview (first page render for PDF,
  text excerpt for TXT/CSV, honest tile otherwise); never execute content.
- **Archives/other:** member listing on tap; RAR/7Z carry an honest
  “not yet supported for inspection” state until gated (T-33).

### 11.4 Selection & restore (unchanged rules)
Per-category selection with category subtotals; restore button states exactly
what will happen per item (un-trash in place — original location preserved — vs copy to the category `*File Recovery*` folder: `Pictures|Movies|Music|Documents/File Recovery/`);
collisions named, never overwritten; per-item outcomes reported. Honest
classification wording (“Verified deleted”, “Possible surviving copy”, …) is
policy-relevant copy — changes need the same review as recovery claims.

### 11.5 Anti-patterns (expansion-specific)
No fake “deep scan” percentage theatre; no audio autoplay; no document
“conversion” pretence; no archive member counts before inspection; no category
badge implying a format was validated when only listed. Category icons must be
one consistent set (line style), drawn from the existing system — no emoji, no
stock icon packs.


## 12. Phase 11–12 implementation baseline

The authoritative design foundation is `lib/theme/design_tokens.dart`,
`lib/theme/app_theme.dart` and `lib/components/app_components.dart`. Production
features consume semantic tokens and ThemeData; Phase 12 refines the recovery,
settings and diagnostics surfaces while preserving the single palette. Use
`RecoveryEvidenceBadge` for evidence, `PermissionAccessRow` for authorization
meaning, `CandidateSelectionControl` for candidate identity, `PrimaryButton`
for context-primary actions and the controller's authoritative filtered view
for result search/sort. See `docs/PHASE_11_DESIGN_SYSTEM.md` and
`docs/PHASE_12_SCREEN_INVENTORY.md` for implementation and remaining visual
review requirements.


## 13. Phase 12 production integration note (2026-12-14)

Phase 12 introduces two-column, lazy photo/video browsing for ordinary text
scale and falls back to flexible list rows as text scaling increases; the single
results sliver continues to preserve candidate identity. Search, source/category
filters and sort operate over the controller's retained candidate collection
and remain presentation-only. Select-all scope is named “in this view”;
selection and restore counts remain global across filters. The native restore
bridge supplies no reliable per-stage percentage, so restore progress stays
indeterminate with cancellation rather than synthesizing stages. Phase 12's
artwork inventory records that the photo-led hero was retained and still needs
owner visual review for universal-file suitability.
