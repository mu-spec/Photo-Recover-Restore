# DEVELOPMENT ROADMAP

> **17 phases numbered 0–16, executed in order, each behind an entry/exit gate.**
> Phase 0 complete; **Phase 1 complete (foundation implemented)**; **Phase 2 implemented in
> source (E1 photo trash engine)**. **Owner-approved workflow (2026-12-14, GLOBAL rules v1.3
> rule 4A, rev. v1.4):** continuous implementation is owner-authorized; execution
> verification is deferred to the final consolidated stage (**Phase 15**). **Phase 10**
> prepares benchmarking/device-validation infrastructure without executing deferred tests.
> Phases 6–9 and 11–14 run continuous implementation with no intermediate execution testing;
> the current checkpoint is Milestone 1 source corrections + the owner APK compilation check.
> Every outstanding check lives in the permanent verification ledger
> (MILESTONE_1_VERIFICATION_PLAN.md §7) — deferred is never passed. Phases 3A–5A were
> implemented in binding order with separate commits/reports.
> **Expansion amendment 2026-12-14:** generalisation + per-category work insert as
> subphases into Phases 3–10 (numbering 0–16 preserved); implementation starts only on
> owner approval of PRODUCT_SCOPE_EXPANSION_REPORT.md. **No phase starts automatically.**
> Builds, analysis, tests and device runs are always **owner-executed**
> (see GLOBAL_DEVELOPMENT_RULES.md); the agent authors code/docs/fixtures only.

---

## Expansion execution sequence (binding order, 2026-12-14)

Subphase placement in the text below follows numbering; **execution order is fixed as
3A → 3 → 4 → 4A → 5 → 5A** (then Phases 6–16 as written). No step starts until its
predecessor's exit gate is owner-signed. Authoring preparation (drafts/fixtures) never
waives a gate, and Phase 3A implementation itself begins only on explicit owner
authorisation after the pre-3A documentation corrections.

| Seq | Phase | Entry criteria | Exit gate (owner-run unless stated) |
|---|---|---|---|
| 1 | **3A** Generalisation | Expansion docs approved incl. 2026-12-14 corrections; Phase 1/2 baseline verification **deferred by owner** to the consolidated milestone (recorded as outstanding in the 3A report — not a pass) | Bridge v3 additive; FR-21 grouping; photo-name regression tests prepared (execution deferred with the milestone); no new recovery claims |
| 2 | **3** Hidden/caches/thumbnails | 3A exit signed | E-03 zero mislabels (hidden/thumb classes) |
| 3 | **4** Carving | Phase 3 exit signed | E-05 fixture suite: valid-only acceptance, byte-identical outputs |
| 4 | **4A** Video/audio E1 + validators | Phase 4 exit signed (executes after Phase 4 despite placement below) + 3A substrate | E-13/E-14: zero active-as-deleted; per-format verdicts correct |
| 5 | **5** Shared/backups/SD | 4A exit signed | E-06/E-07; T-17 private-directory negative test proven empty |
| 6 | **5A** Documents & archives | Phase 5 exit signed (SAF/shared substrate) + 4A validator patterns | E-15/E-16; Files-provider probe recorded per device/OEM before any claim; RAR/7Z remain unclaimed |

### Post-5A verification workflow (binding, 2026-12-14)

| Stage | Phases | Mode |
|---|---|---|
| **Current checkpoint** | Milestone 1 corrections (Phases 1–5A) | Source corrections + **owner APK compilation check**; outstanding checks recorded in the verification ledger |
| Continuous implementation | 6–9 | No intermediate execution-based testing; commits + reports per phase; ledger grows, never shrinks on agent say-so |
| **Verification infrastructure preparation** | **10** | Source/docs/fixture protocols only; no commands or tests executed; adds ledger rows and clears none |
| **Consolidated verification** | **15** | Owner-run: builds, analysis, full Flutter + Kotlin suites, integration, device matrix (Phases 1–14 as authorized) |
| Continuous implementation | 11–14 | No intermediate execution-based testing |
| **Final verification + release** | **15** | Owner-run comprehensive verification; ledger cleared; release preparation |

---

## Phase 0 — Research & technical foundation *(complete)*
**Deliverables:** the nine permanent docs (MASTER_PRD, RECOVERY_ARCHITECTURE,
RECOVERY_TECHNIQUE_MATRIX, COMPETITOR_AND_CUSTOMER_ANALYSIS, ANDROID_COMPATIBILITY_AND_POLICY,
DESIGN_AND_UX_STANDARDS, REAL_DEVICE_VALIDATION_PLAN, DEVELOPMENT_ROADMAP, GLOBAL_DEVELOPMENT_RULES).
**Exit gate:** owner reviews locked specs, technique verdicts, open decisions. ✅ Complete.

## Phase 1 — Core recovery architecture *(implemented; owner verification pending)*
Freeze module boundaries, the **Pigeon-generated type-safe bridge** (pigeon 30.0.4) + typed
scan-event stream, capability/permission engine, storage-volume discovery, candidate model,
scan coordinator (coroutines, bounded concurrency, cancellation, terminal-state guarantees),
Flutter foundation with a minimal *capability/lifecycle verification* interface only.
**All-Files spike decision:** baseline excludes `MANAGE_EXTERNAL_STORAGE`; reconsidered only on
proven MediaStore+SAF insufficiency + owner acceptance of the Play declaration risk.
**Gate:** owner-run first build + unit tests pass; registry with no implemented sources reports
recovery *unavailable* (never a fabricated successful scan).

## Phase 2 — Genuine deleted-photo recovery *(E1 engine implemented; verification pending)*
MediaStore trash (T-01) implemented (images, API 30+); legacy survivors (T-03) and OEM-bin
probes (T-02, owner device evidence) still ahead. End-to-end: capabilities → trash scan →
E1 results → un-trash (copy-restore Path B lands in Phase 8). **Gate:** E-01/E-02 owner-run,
zero mislabels on fixtures. *Expansion note:* the generalised E1 adapter (T-26/T-27) is
Phase 4A below — Phase 2 keeps its photo-only scope as built.

### Phase 3A — Candidate & bridge generalisation *(expansion; executes FIRST, before Phase 3 — see sequence table)*
Generic category/format model (FR-19), bridge v3 (additive: category, durationMs,
pageCount, per-category counters), duplicate-rejection → grouping (FR-21), per-type
capability states. Photo pipeline untouched behaviourally. **Gate:** photo regression
tests (authored) run green by owner; E1 photo fixtures unchanged.

## Phase 3 — Hidden images, caches & thumbnails
Bounded walks (T-05/T-06), accessible caches (T-07), EXIF thumbs (T-08), all labelled per §6 rules.
**Gate:** E-03 (hidden/thumb classes) owner-run.
*Expansion:* hidden-file walks generalise per category here (extensionless/sniffed audio,
document temp files) under the same evidence rules.

*Implemented (owner-conditional continuation from 3A commit `a27a2ef`): photo-only
bounded file walks on the Phase 3A substrate — hidden/temp survivors (E3), genuine
thumbnail-store artifacts (E4) and SAF-tree cache survivors (E3/E4) — behind the
shared active-media index and cross-source identity registry, bridge contract v4.
EXIF embedded-thumbnail extraction (T-08) is Phase 4 per owner brief and is **not**
implemented here; no thumbnails are generated from active photos. See
`docs/PHASE_3_FINAL_REPORT.md`. Execution verification remains deferred to the
consolidated owner milestone (3A→3→4→4A→5→5A).

### Phase 4A — Video & audio E1 + validators *(expansion; executes AFTER Phase 4 — see sequence table)*
Collection-parameterised MediaStore trash (T-26/T-27) reusing the Phase-2 pipeline;
video validation + sampled frame (T-30), audio header integrity (T-31), lazy-hash
policy (T-34), category previews (FR-22) and un-trash restore. **Gate:** E-13/E-14
owner-run; zero active-as-deleted presentations.

## Phase 4 — Advanced binary carving
Streaming parsers + validation substrate (T-14), JPEG/PNG/WebP (T-09–T-11), HEIC (T-12),
nested/cross-buffer (T-13) behind the decode gate; C/C++ only on a profiling gate.
**Gate:** E-05 fixture suite owner-run — valid-only acceptance, byte-identical outputs.

## Phase 5 — Shared media, backups & SD storage
T-15 shared folders, T-16 plain archives/backups, T-04 multi-volume file-level scans, SAF trees.
**Gate:** E-06/E-07 owner-run; private-directory negative test (T-17) proven empty.
*Expansion:* T-15/T-16 generalise to video/audio/document survivors in shared/backup
locations (same domains, same tiers).

### Phase 5A — Documents & archives *(expansion; executes AFTER Phase 5 — see sequence table)*
Documents via Files/SAF + app bins (T-28/T-29, honest tiering), document validation
+ safe previews (T-32), ZIP inspection with archive-safety defences (T-33);
RAR/7Z explicitly unclaimed pending a separate spike. **Gate:** E-15/E-16 owner-run;
Files-provider probe recorded per device/OEM before any claim.

## Phase 6 — Anti-fake classification *(per-category from expansion)*
Category-scoped classification rules (evidence tiers unchanged; validators per category);
the FR-21 grouping correction lands here if not in 3A.
Central classifier (T-21): evidence tiers, thumbnail-class rules, carved-item rules, relevance
filtering — including the rule that **genuine deletion evidence is preserved even when an
identical active copy exists** (flagged redundant, never silently erased, never counted as new).
**Gate:** E-03 full gauntlet zero-tolerance metrics (owner-run).

## Phase 7 — Filtering, deduplication & source isolation
SHA-256 groups (T-18; presentation grouping only — FR-21, never discards a distinct item), similarity clusters (T-20), active-exclusion hardness incl. SELECTED mode
(T-19), seven-domain assignment (T-23), quality facts (T-22).
**Gate:** counts reconcile across UI/engine/diagnostics in E-03/E-04.

## Phase 8 — Restoration & integrity verification
Path B copy-verify-publish (T-24) for all classes to the per-category **`Pictures|Movies|Music|Documents/File Recovery/`**
folders (File Recovery branding, corrected 2026-12-14), collision policy,
history, partial-failure reporting. System-trash items are un-trashed in place (original preserved).
**Gate:** E-08 integrity suite 100%-or-reported (owner-run).

## Phase 9 — Performance optimisation
Profile on Tier-A + low-end (E-09): concurrency tuning, hash-cache strategy, IO scheduling,
carving caps — never by silent truncation. **Gate:** §11 budgets met or formally revised with evidence.

## Phase 10 — Benchmarking & device-validation infrastructure preparation (no execution)
Prepare the complete benchmarking infrastructure, fixtures, protocols and
device-validation tools for everything implemented in Phases 1–9 — builds (APK/AAB),
analysis, full Flutter + Kotlin suites, bridge integration, the physical-device matrix
and the E-01…E-12 scientific campaign incl. E-11 same-device rival comparison —
**without executing the deferred tests** (owner Phase 6 brief; rules v1.4). Execution
itself is deferred to the Phase 15 final consolidated verification; Phase 10 clears
nothing in the ledger. **Gate:** infrastructure complete and reviewed; no deferred
check represented as passed.

## Phase 11 — Ultra-premium design system and visual identity
Implement the permanent charcoal/emerald/champagne identity, centralized Flutter tokens/theme,
reusable accessible components, category/recovery-evidence semantics, responsive foundations,
original local launcher mark and representative Home/results/Settings/restoration integration.
This is a design-foundation phase, not a screen-by-screen redesign. Source implementation and
prepared tests are documented in `docs/PHASE_11_FINAL_REPORT.md`; build, tests, rendered review,
physical accessibility and owner visual approval remain unverified/deferred.
**Gate:** design foundation committed; owner review remains before release.

## Phase 12 — Complete production UI and user experience
Apply the Phase 11 system across Home, permissions/SAF, scanning, progressive results, filters,
selection, file details/previews, restoration, Settings and Engineering Diagnostics. Preserve
real engine outcomes and Phase 9 lazy/progressive behavior; use local source-domain/category
filtering, stable candidate IDs, candidate-specific previews, and only genuine native progress.
Screen inventory: `docs/PHASE_12_SCREEN_INVENTORY.md`; artwork review: `docs/PHASE_12_ARTWORK_REVIEW.md`;
final source report: `docs/PHASE_12_FINAL_REPORT.md`.
Phase 12 source changes are locally committed when their implementation/report hashes are recorded.
No Flutter/Kotlin/Gradle/build/device/CI/benchmark verification is executed in this phase. Rendered
artwork/launcher/screen approval remains deferred to owner review; Phase 13 has not begun.
**Gate:** source inventory and tests prepared; owner rendered review + owner-run accessibility and
final verification gates remain outstanding.

## Phase 13 — Recovery Assistant
OEM-bin guides (from E-02 evidence), Google Photos rules, SD stop-writing guidance, backup checklist,
professional-service realism. Guidance visually and verbally distinct from results.
**Gate:** copy audited against policy §4.4 + device evidence.

## Phase 14 — Security & policy compliance
Merged-manifest audit, Photo/Video declaration pack (video + test instructions), privacy policy,
Data Safety (none collected/shared), deceptive-claims review of every user-facing string.
**Gate:** owner-run compliance checklist (compatibility §9) fully green.

## Phase 15 — Final comprehensive verification & release preparation
Owner-run final comprehensive verification of the complete product (all phases): full builds,
analysis, complete test suites, device matrix, security/policy audits — ledger fully cleared.
Then targetSdk 36 final verification, ABI/16 KB checks, signed AAB, listing (real screenshots
only), internal→closed→production rollout. Annual API bump becomes a standing task.
**All release operations owner-executed. Actual release is prohibited until final verification succeeds** (rules v1.4); release preparation alone never implies verification passed.

## Phase 16 — Advanced raw USB SD recovery *(conditional research phase)*
**Conditionally feasible through authorised USB Host communication** — distinct from inaccessible
internal block devices. A USB mass-storage card/reader attached via USB‑OTG can be spoken to
directly by the app (user-granted `UsbManager` permission → USB Mass Storage Bulk-Only Transport /
SCSI READ(10) → app-side FAT32/exFAT parser reading raw clusters, including unallocated space),
opening genuine deleted-sector carving for *removable* cards. This is **not** internal-storage
block access and needs no root/Shizuku. Spike scope: device/HID-claim conflicts when Android also
mounts the volume, FAT32/exFAT parsing, fragmented-file limits, `uses-feature android.hardware.usb.host`.
**Gate:** off-device card-image prototype + physical USB-reader evidence (owner-run); proceeds to
product only if a legitimate, Play-compliant path exists. T-25 remains CONDITIONAL and unclaimed in v1.

---

## Standing rules across all phases
- Technique verdicts only move **down** on failed evidence without a fix + re-run; moving up requires passing fixtures/devices. “CONFIRMED” = official-API feasibility, never a claim of physical-device proof until owner validation passes.
- Any scope addition (vault, ads, accounts, network) requires a PRD amendment — silently never.
  (Multi-category expansion itself was effected by the owner-approved PRD §13A amendment, 2026-12-14.)
- “NOT EXECUTED — RESERVED FOR PROJECT OWNER” marks every build/test/device claim until the owner reports otherwise.
- Verification workflow (owner-approved 2026-12-14, rules v1.4): continuous implementation of all remaining phases is authorized; the pre-Phase-6 APK-compilation gate is owner-deferred (corrections preserved in commit `6d3ef5b`); one phase at a time with source inspections, prepared-not-executed tests, separate commits and detailed reports; execution verification deferred to the final consolidated stage (Phase 15); Phase 10 prepares infrastructure without executing; actual release prohibited until final verification succeeds. All outstanding checks live in the permanent verification ledger and are never represented as passed.
