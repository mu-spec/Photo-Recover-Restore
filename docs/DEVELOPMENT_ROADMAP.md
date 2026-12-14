# DEVELOPMENT ROADMAP

> **17 phases numbered 0–16, executed in order, each behind an entry/exit gate.**
> Phase 0 is complete (owner-approved document foundation). Phase 1 (core architecture
> foundation) is in progress. **No phase starts automatically** — the owner approves each transition.
> Builds, analysis, tests and device runs are always **owner-executed**
> (see GLOBAL_DEVELOPMENT_RULES.md); the agent authors code/docs/fixtures only.

---

## Phase 0 — Research & technical foundation *(complete)*
**Deliverables:** the nine permanent docs (MASTER_PRD, RECOVERY_ARCHITECTURE,
RECOVERY_TECHNIQUE_MATRIX, COMPETITOR_AND_CUSTOMER_ANALYSIS, ANDROID_COMPATIBILITY_AND_POLICY,
DESIGN_AND_UX_STANDARDS, REAL_DEVICE_VALIDATION_PLAN, DEVELOPMENT_ROADMAP, GLOBAL_DEVELOPMENT_RULES).
**Exit gate:** owner reviews locked specs, technique verdicts, open decisions. ✅ Complete.

## Phase 1 — Core recovery architecture *(current)*
Freeze module boundaries, the **Pigeon-generated type-safe bridge** (pigeon 30.0.4) + typed
scan-event stream, capability/permission engine, storage-volume discovery, candidate model,
scan coordinator (coroutines, bounded concurrency, cancellation, terminal-state guarantees),
Flutter foundation with a minimal *capability/lifecycle verification* interface only.
**All-Files spike decision:** baseline excludes `MANAGE_EXTERNAL_STORAGE`; reconsidered only on
proven MediaStore+SAF insufficiency + owner acceptance of the Play declaration risk.
**Gate:** owner-run first build + unit tests pass; registry with no implemented sources reports
recovery *unavailable* (never a fabricated successful scan).

## Phase 2 — Genuine deleted-photo recovery
MediaStore trash (T-01) + legacy survivors (T-03) + OEM-bin probes (T-02, owner device evidence).
End-to-end: capabilities → trash scan → E1 results → un-trash / copy-restore to
`Pictures/Photo Recovery/`. **Gate:** E-01/E-02 owner-run, zero mislabels on fixtures.

## Phase 3 — Hidden images, caches & thumbnails
Bounded walks (T-05/T-06), accessible caches (T-07), EXIF thumbs (T-08), all labelled per §6 rules.
**Gate:** E-03 (hidden/thumb classes) owner-run.

## Phase 4 — Advanced binary carving
Streaming parsers + validation substrate (T-14), JPEG/PNG/WebP (T-09–T-11), HEIC (T-12),
nested/cross-buffer (T-13) behind the decode gate; C/C++ only on a profiling gate.
**Gate:** E-05 fixture suite owner-run — valid-only acceptance, byte-identical outputs.

## Phase 5 — Shared media, backups & SD storage
T-15 shared folders, T-16 plain archives/backups, T-04 multi-volume file-level scans, SAF trees.
**Gate:** E-06/E-07 owner-run; private-directory negative test (T-17) proven empty.

## Phase 6 — Anti-fake classification
Central classifier (T-21): evidence tiers, thumbnail-class rules, carved-item rules, relevance
filtering — including the rule that **genuine deletion evidence is preserved even when an
identical active copy exists** (flagged redundant, never silently erased, never counted as new).
**Gate:** E-03 full gauntlet zero-tolerance metrics (owner-run).

## Phase 7 — Filtering, deduplication & source isolation
SHA-256 groups (T-18), similarity clusters (T-20), active-exclusion hardness incl. SELECTED mode
(T-19), seven-domain assignment (T-23), quality facts (T-22).
**Gate:** counts reconcile across UI/engine/diagnostics in E-03/E-04.

## Phase 8 — Restoration & integrity verification
Path B copy-verify-publish (T-24) for all classes to `Pictures/Photo Recovery/`, collision policy,
history, partial-failure reporting. System-trash items are un-trashed in place (original preserved).
**Gate:** E-08 integrity suite 100%-or-reported (owner-run).

## Phase 9 — Performance optimisation
Profile on Tier-A + low-end (E-09): concurrency tuning, hash-cache strategy, IO scheduling,
carving caps — never by silent truncation. **Gate:** §11 budgets met or formally revised with evidence.

## Phase 10 — Scientific validation & competitor benchmarking
Full E-01…E-12 owner-run campaign incl. E-11 same-device rival comparison on identical fixtures.
Downgrade any failed technique in the matrix. **Gate:** validation-plan exit criteria.

## Phase 11 — Ultra-premium visual identity
Identity board (palette/typography/icons/artwork per standards §2) as production assets.
**Gate:** owner visual approval. *No production screens before this.*

## Phase 12 — Production screens & animations
All screens (standards §4) implemented to approved designs; motion tied to real engine events.
**Gate:** owner approval per screen + E-12 accessibility pass (owner-run).

## Phase 13 — Recovery Assistant
OEM-bin guides (from E-02 evidence), Google Photos rules, SD stop-writing guidance, backup checklist,
professional-service realism. Guidance visually and verbally distinct from results.
**Gate:** copy audited against policy §4.4 + device evidence.

## Phase 14 — Security & policy compliance
Merged-manifest audit, Photo/Video declaration pack (video + test instructions), privacy policy,
Data Safety (none collected/shared), deceptive-claims review of every user-facing string.
**Gate:** owner-run compliance checklist (compatibility §9) fully green.

## Phase 15 — Release preparation
targetSdk 36 final verification, ABI/16 KB checks, signed AAB, listing (real screenshots only),
internal→closed→production rollout. Annual API bump becomes a standing task.
**All release operations owner-executed.**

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
- Any scope addition (video, vault, ads, accounts, network) requires a PRD amendment — silently never.
- “NOT EXECUTED — RESERVED FOR PROJECT OWNER” marks every build/test/device claim until the owner reports otherwise.
