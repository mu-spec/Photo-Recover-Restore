# GLOBAL DEVELOPMENT RULES

Permanent working rules for this project. They bind the agent, contributors and any future
automation — including in later phases. Amendments require owner approval and a version bump here.
**Amendment log:** v1.1 (2026-12-14) — owner-approved All-Files scope expansion (rules 5, 12,
18, 19 amended; new rule 28A). v1.2 (2026-12-14) — milestone-based verification workflow
(new rule 4A): the Phase 1/2 execution gate is owner-deferred to the consolidated
milestone after Phase 5A; deferred verification is recorded as outstanding, never passed.
v1.3 (2026-12-14) — revised verification workflow (rule 4A rewritten; new rule 26A):
current checkpoint is source corrections plus the owner APK compilation check; Phases 6–9
are continuous implementation without intermediate execution testing; Phase 10 is the
consolidated recovery-engine verification; Phases 11–14 are continuous implementation;
Phase 15 is final comprehensive verification and release preparation. A permanent
verification ledger (MILESTONE_1_VERIFICATION_PLAN.md §7) records every outstanding check.
v1.4 (2026-12-14) — owner-authorized continuous implementation of all remaining phases
(Phase 6 brief; rule 4A rewritten): the pre-Phase-6 APK-compilation gate is
owner-deferred; execution-based verification is deferred to the final consolidated
verification stage; Phase 10 prepares benchmarking/device-validation infrastructure
without executing deferred tests; Phase 15 completes release preparation and actual
release remains prohibited until final verification succeeds.
All other rules unchanged and binding.

## 1. Phase & execution discipline
1. **Phase order is sacred.** Work happens in the roadmap’s 17 steps, in order, behind gates.
   Phase 0 produced documents only — no production engine, no final UI.
2. **The owner executes:** all GitHub operations, builds (APK/AAB), Flutter/Dart analysis,
   Gradle, automated tests, emulators, CI and physical-device verification are **reserved for the project owner**.
3. The agent **may author** code, tests and fixtures in later phases but must **never run**
   builds/tests/analysis/emulators/CI, and must label every such artefact
   `NOT EXECUTED — RESERVED FOR PROJECT OWNER`.
4. Never claim a result (pass, metric, recovery rate, screenshot) that was not actually produced
   by the owner’s run or a cited official source. “Should work” is not evidence.
4A. **Continuous implementation workflow (owner-approved 2026-12-14, Phase 6 brief;
   supersedes the v1.3 checkpoint wording).** The owner authorizes continuous
   implementation of all remaining production phases before execution-based
   verification. The previous requirement of a successful APK compilation before
   Phase 6 is **deferred by owner decision** (native compilation corrections are
   preserved in commit `6d3ef5b`; no local work is discarded, reset or overwritten).
   Workflow, one phase at a time: implement; comprehensive source-level inspections;
   prepare meaningful regression tests without executing them; separate implementation
   commits; a detailed completion report; then wait for the next phase authorization.
   Execution-based verification (analysis, unit tests, builds, emulator/device runs,
   benchmarks, CI) is deferred to the final consolidated verification stage and remains
   **reserved for the project owner**. **Phase 10** prepares the complete benchmarking
   infrastructure, fixtures, protocols and device-validation tools **without executing
   the deferred tests**. **Phase 15** completes release preparation; actual release
   remains **prohibited until final verification succeeds**. Every outstanding check
   lives in the **permanent verification ledger** (`docs/MILESTONE_1_VERIFICATION_PLAN.md`
   §7) and moves only on owner-reported evidence. **Deferred is never passed:** no
   report, commit message or conversation may represent deferred checks as run or
   green, and agent-authored tests remain labelled NOT EXECUTED until the owner runs them.

## 2. Truth rules (anti-fake charter)
5. Maximum genuine recovery; **zero misleading results**. Existing/active files of any
   category are never presented as deleted. Category never substitutes for evidence:
   a video/audio/document/archive is presented as deleted only on its own tier proof.
6. Labels follow evidence tiers E1–E4 (PRD §8.2). Hidden location, age, filename or MediaStore
   absence never prove deletion. Thumbnails are labelled thumbnails with measured dimensions — always.
7. No invented metadata, no regenerated/AI-upscaled pixels presented as originals, no back-dated synthetic names.
8. Competitor claims (advertised) are never repeated as verified without device evidence (E-11).
   Reviews/ratings are reported with sample sizes and dates — never cherry-picked or fabricated.
9. Technique verdicts (CONFIRMED / CONDITIONAL / UNVERIFIED / REJECTED) live in
   RECOVERY_TECHNIQUE_MATRIX.md and change **only** on evidence, recorded with the experiment ID.

## 3. Locked product boundaries
10. Flutter+Dart UI; Kotlin engine; C/C++ only behind a profiling justification. Offline-only:
    **no INTERNET permission**, no ads, no analytics, no accounts in initial release.
11. minSdk 24 · targetSdk/compileSdk 36 · ABIs `arm64-v8a` + `x86_64` only · 16 KB supported.
12. **All file categories** (photos, videos, audio, documents, archives/other) under the
   expansion amendment (PRD §13A). One primary action (“Recover All Files”) plus optional
   per-category entries; no Standard/Deep modes. Seven result domains preserved. Per-format
   claims only behind their validator gates (RAR/7Z unclaimed until gated). No root/Shizuku/ADB/bypasses — ever.
13. Other apps’ private storage (`Android/data`, `/data/data`) and encrypted backups are never read/decrypted (T-15/T-17).

## 4. Engineering standards
14. Streaming/bounded pipelines; paginated MediaStore; incremental SHA-256; lazy previews;
    sampled decode probes; hard caps with diagnostics (caps are correctness features).
15. Cancellation and honest terminal states (Completed/Partial/Cancelled/Failed) are mandatory in every long operation.
16. Byte-preserving restore with SHA-256 verification; never overwrite; never modify/delete sources;
    system consent dialogs (un-trash) are never bypassed or simulated.
17. Typed, versioned Flutter↔Kotlin contract; DTOs only across the bridge; errors are typed values, not crashes.
18. Permissions requested in context, minimally scoped per API level, re-read on resume;
    every denial has a working reduced path. `MANAGE_EXTERNAL_STORAGE` stays out of the baseline manifest.
19. No candidate bytes leave the device; metadata read locally only; diagnostics local-only
   (export = explicit user action). Document/archive content is never executed, converted or
   uploaded — previews are renders/excerpts, restore is a byte copy.

## 5. Design standards
20. Charcoal / emerald / restrained champagne gold (owner-approved identity, superseding navy/blue); consistent icon system; realistic photographic artwork; premium restraint. The app must never resemble a generic AI-generated product, a Flutter template, or a developer dashboard.
    The tokenised design system (`lib/theme`), reusable components (`lib/components`) and a
    compact, professionally organised primary experience are established **from the first
    functional build** and are permanent: refined headers, logical grouping, meaningful
    icons/status indicators, controlled density, honest loading/empty/failure/completion
    states, edge-to-edge bar handling. Final branding/artwork refinement is scheduled for
    Phases 11–12 and final production screens need owner visual approval (steps 12–13 gates),
    but presentation quality is never deferred — a generic template/dashboard appearance at
    any phase is a defect. Standards: DESIGN_AND_UX_STANDARDS.md.
21. Engineering Diagnostics (API levels, contract versions, volume/session identifiers, raw
    capability/failure codes, manual reconciliation) is a **separate destination, never the
    primary customer surface**. The primary surface shows plain-language access and scan
    states, one prominent recovery action, and honest availability — reached via Settings
    (header gear) and contextual terminal actions, with no diagnostics link or technical
    controls cluttering the home surface; no engineering dashboard as the customer
    experience, no fake progress/percentages/statistics.
    Accessibility floor at every phase: 320dp widths, 200% text scaling, ≥48dp touch
    targets, screen-reader semantics, reduced-motion support.
22. Every recovery claim in UI copy (badges, counts, listing, screenshots) obeys PRD §8 and Play
    deceptive-behaviour limits — copy changes touching claims are policy changes.

## 6. Documentation & provenance
22. The nine Phase-0 documents are permanent. New phase outputs update them (version + date + change note) rather than forking truths into chat/code comments.
23. Research cites official sources with access dates; assumptions are labelled (PRD §13);
    unresolved risks stay visible in the phase report — never resolved by assertion.
24. Synthetic fixtures only for tests (generated images, embedded IDs). No real user photos in the repo, ever.

## 7. Quality gates recap
25. Zero-tolerance metrics (validation plan §1) are release blockers: false presentations = 0,
    mislabels = 0, restore integrity = 100%-or-reported. A failed technique is downgraded, not hidden.
26. Release checklist (compatibility §9) must be fully green — owner-run — before any submission.
26A. **Verification ledger.** Every deferred execution check lives in the permanent ledger
    (MILESTONE_1_VERIFICATION_PLAN.md §7) with exactly one status: NOT EXECUTED,
    OWNER-REPORTED (with result, date and commit), or WAIVED by the owner (with reason).
    Phase 10 prepares verification infrastructure and adds ledger rows but clears none.
    Only owner-reported execution evidence at the final consolidated stage (Phase 15, or
    another explicitly authorized verification stage) may update a row. An unlisted check
    is still outstanding — absence from the ledger never implies a pass.

## 8. Change control
27. Deviations from locked specs (PRD §2), evidence rules (§2 above) or scope (§3) require a
    written amendment: rationale, evidence, policy impact, owner sign-off. Convenience is not rationale.
28. When in doubt, choose the honest label, the smaller permission, the validated candidate,
    and the slower-but-true scan. **Truth is the feature.**
28A. **Expansion truth rules (2026-12-14):** (a) never claim unrestricted recovery of
    permanently deleted internal-storage data on modern non-rooted Android, for any
    category; (b) distinct trashed items stay individually restorable even if
    byte-identical — hash grouping is presentation-only and must never discard,
    merge or rename a distinct item or its evidence (FR-21);
    (c) every category meets the zero-tolerance false-presentation bar independently
    (PRD §11) — recall averages across categories are forbidden in reporting.
