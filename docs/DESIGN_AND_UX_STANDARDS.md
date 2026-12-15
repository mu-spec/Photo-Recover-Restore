# DESIGN AND UX STANDARDS

> **Phase:** 0 — standards only. **No final screens or production UI are designed/built in
> Phase 0.** Final screen designs require explicit visual approval by the project owner
> before production implementation (Roadmap step 13 gate).
> **Direction (locked):** midnight navy · precision blue · restrained icy cyan.

---

## 1. Design promise

The app must read as a professionally designed commercial product built by specialists —
never as a generic template, a default-Flutter sample, or category-clipart. A user who has
just lost photos is anxious; the interface must feel like a calm, precise instrument:
**“we will show you exactly what still exists, exactly what it is, and exactly what happens next.”**

Non-negotiables: premium restraint over decoration; image-first results; honest labels
(PRD §8) integrated into the visual system (badges are design elements, not afterthoughts);
no cartoon artwork, no placeholder illustrations, no cluttered card-walls.

## 2. Visual identity

| Element | Standard |
|---|---|
| **Palette** | Midnight navy surface family (deep blue-black, not purple); precision blue primary action; icy cyan reserved for highlights/progress/success-state accents. Locked as design tokens in `lib/theme/design_tokens.dart` and consumed via `lib/theme/app_theme.dart`; screens/components must not hard-code colours. Semantic colours (verified/copy/thumbnail) must remain distinguishable **without colour alone** (icon + text always). No rainbow gradients; at most a single restrained navy→blue gradient on the hero/empty-state artwork where it earns its place |
| **Typography** | One grotesque family, bundled offline (open-license, e.g. Inter-class) with explicit weights: Display (tight, -1% tracking), Title, Body, Caption/labels in tracked uppercase micro-type for evidence badges. Fallbacks degrade to platform sans without layout shift. Minimum body 14sp; scan-critical labels never below 11sp |
| **Iconography** | Single consistent stroke family (1.75dp stroke, rounded caps, 24dp grid — Material Symbols / custom set drawn to the same spec). Domain icons, evidence-badge icons and nav icons share the system. No mixed emoji/icon-font/illustration mashups |
| **Artwork** | Realistic, high-resolution professional imagery only where artwork is needed (onboarding-empty state, assistant illustrations). Photographic/3D-render quality, navy/blue graded. **Zero** cartoon mascots, zero stock-photo-of-a-phone-on-a-desk filler |
| **Shape & depth** | Restrained radius scale (12/16/24dp), hairline borders over shadows, elevation only for true overlays (sheets/dialogs). Glassmorphism: effectively banned except a single scrimmed bottom-bar treatment if it survives review. No card-inside-card-inside-card |
| **Motion** | Meaningful only: scan progress tied to real per-source states, result insertion with subtle stagger (≤60ms/item, capped), restore confirmation with integrity check pause. Respect system reduced-motion. No perpetual decorative animation, no fake “scanning…” theatre detached from engine events |

## 3. Layout & navigation

- **One primary action:** “Recover Photos” dominates Home. No secondary scan-type choices,
  no feature carousel, no cross-promotion tiles.
- Bottom navigation (max 3–4 destinations): **Recover** · **Recovered** (history) ·
  **Assistant** · (Settings folded into Assistant/overflow if needed). Results appear as a
  pushed flow from Recover, not a tab.
- **Engineering Diagnostics is a separate destination, never the home surface** (development
  builds and internal verification): it carries API levels, contract versions, volume ids,
  raw capability states, session ids, failure codes and manual reconciliation actions.
  The primary surface links to it quietly (header action + one settings-style row) and shows
  plain-language access/scan states only. Do not expose an engineering dashboard as the
  customer experience at any phase.
- Edge-to-edge correct on API 35/36 (insets-aware bars, gesture-bar clearance), predictive-back
  compatible, large-screen responsive (≥600dp: two-pane results/inspector where it helps;
  never a stretched phone layout). Portrait is the phone default, **not** a lock.
- Spacing on an 8dp grid; screen margins 20–24dp; touch targets ≥48dp; thumb-reach primary actions.

## 4. Screen-by-screen standards (content requirements, not final designs)

### 4.1 Home / Recover entry
- Calm hero: product statement in user language (“Find photos you thought were gone — see exactly what still exists”), single **Recover Photos** button (precision blue).
- Permission/capability summary only when relevant (full/selected/legacy in one honest line + “What access enables” affordance). No permission wall at cold start.
- Quiet secondary links: Restoration history · Recovery Assistant. Nothing else competes.

### 4.2 In-context permission moment
- Request at tap-time with a pre-permission rationale sheet (what we scan, what we never do:
  offline, no upload, originals untouched). System dialog follows. Denial ⇒ graceful reduced-scope
  explanation + still-usable paths (SAF folder scans, assistant). Selected-access ⇒ explicit
  “You chose N photos” state with **Allow full access** / **Choose again**.

### 4.3 Scanning
- Per-source honest progress list (Trash · Gallery folders · Messages · SD card · Caches…)
  with real states (queued / running / done N found / skipped — not authorised / failed — reason).
- **No fake percentage.** Unknown totals display as determinate steps, not fabricated bars.
- First validated results link appears the moment candidates exist (2–5 s target); scan continues in background of the results screen with a persistent status chip; cancel is always reachable and honest about what was kept.
- Battery/heat courtesy line only if a long scan is genuinely running (“Scanning large SD card…”).

### 4.4 Results (image-first)
- Grid-first (configurable list for accessibility), lazy thumbnails, each cell: photo,
  **evidence badge**, true dimensions + size, domain micro-label.
- Domain organisation = segmented control / chips with counts: Gallery/CAMERA · Downloads ·
  Screenshots · Messaging · Cache/Thumbnails · SD Card/Other · Unknown. Counts reconcile with diagnostics.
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
WCAG AA-minded contrast on navy (phase-13 audit), forced-colour/`prefers-reduced-transparency`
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
1. **Phase 12:** visual identity board (palette/type/icon/art direction refinement, bundled
   typeface, final artwork direction) → owner approval. Refinement must preserve the token
   contracts established here or migrate them in one reviewed change.
2. **Phase 13:** production screens + motion prototypes (static fidelity first) → owner approval per screen.
3. No *final production* screen enters implementation without its gate. Store screenshots (Phase 16) must be
   captures of approved screens — never mocks that overstate behaviour (Play deceptive-behaviour risk).
