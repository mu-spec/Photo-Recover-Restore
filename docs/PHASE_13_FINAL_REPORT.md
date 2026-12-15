# Phase 13 — Intelligent Offline Recovery Assistant and Adaptive Customer Guidance

**Status: source implementation committed locally; verification and owner review remain deferred.** This report records the Phase 13 source checkpoint and known limitations. It does not claim that the app compiles, that tests pass, that the UI was rendered, or that recovery behavior was verified on a device.

## 1. Exact source-control checkpoints

- **Required Phase 13 base:** `9804e6720db23afc73c598fbab80f5e58467a001` — Phase 12 report follow-up and accepted Phase 13 starting checkpoint.
- **Phase 13 implementation commit:** `1c7f5f71cfd9c0ceeb4c1771c6da7bc20d156339` — `Implement Phase 13 offline recovery guidance`.
- **Implementation parent:** `9804e6720db23afc73c598fbab80f5e58467a001`.
- **Branch:** `main`. No upstream tracking branch is configured. The implementation commit is local only; no push, fetch, or remote synchronization was attempted. Existing local history was preserved without reset, rebase, or rewrite.
- This report is a documentation follow-up to the implementation commit. The exact Phase 13 implementation hash above is the source implementation checkpoint.

## 2. Architecture and boundaries

Added a reusable, deterministic, offline guidance layer under `lib/assistant/`:

- `recovery_guidance_context.dart` defines an immutable snapshot of existing controller/native capabilities, access states, scan scope/session/terminal/coverage, source outcomes, candidate aggregates, and restoration outcomes. Missing facts remain unknown. Customer guidance uses aggregates rather than file names, paths, URIs, previews, or raw restore errors. Exact-content group keys are retained only transiently in memory so the controller can update duplicate counts incrementally; they are not exposed to the rules or persisted as guidance history.
- `recovery_capability_evaluator.dart` interprets existing independent photo/video/audio access, supported category access, SAF grants, source capability and reported removable-volume state. It distinguishes unknown, selected, limited, denied, unsupported and usable states and maps Android API 24–36 only to bounded storage/access explanations. It does not infer a recovery capability from device or manufacturer identity.
- `recovery_guidance_rules.dart` implements local rules and concise customer copy for access, inaccessible storage, actual incomplete coverage, continuation, eligible recovery actions, empty results, candidate evidence/quality/duplicates, and verified or failed restoration outcomes.
- `recovery_guidance_engine.dart` deduplicates and orders recommendations deterministically, returns one recommendation, and revalidates action availability against a fresh context.
- `recovery_guidance_models.dart`, `recovery_guidance_copy.dart`, and `recovery_guidance_card.dart` provide typed actions/recommendations, shared evidence/outcome wording, and a restrained accessible presentation component. `recovery_assistant.dart` is the reusable export surface.

The rules perform no I/O, scanning, hashing, storage traversal, permission request, recovery work, analytics, network access, or private-data guidance logging. No standalone assistant route, chat surface, floating button, dependency, permission, account, telemetry, or bridge/native contract change was introduced. Existing bridge contract v12 remains unchanged.

## 3. Rules and customer-safety behavior

- **Priority:** integrity/restoration problems first, then authorization and inaccessible storage, actual coverage gaps/continuation, available recovery actions, candidate/result explanations, and optional education. The engine presents one current relevant recommendation rather than a history or feed.
- **Unknowns and stale state:** capability advice waits for capability loading; refresh errors are surfaced only after loading ends. Concurrent capability refreshes are generation-guarded so an older result cannot overwrite a newer snapshot. Actions are compared with the currently selected recommendation and rechecked against the current context before dispatch. Scan/restore state is correlated to the current session; a new scan clears the prior restoration summary.
- **Permissions and SAF:** photo, video and audio access remain independent. Selected-media access is described as limited rather than full. Folder selection is offered only for a supported document/archive scope when the existing SAF state does not show a grant. User consent remains required.
- **Storage and coverage:** removable-storage advice requires an actually reported removable volume; other unavailable-volume results are not relabeled as removable. Retry is tied to an actual failed source; continuation is tied to an explicit `walk_budget_reached` checkpoint. Advice does not create scans or promise additional results. Empty-result explanations require known capabilities, at least one completed source outcome, completed coverage, and no candidates; an empty source-outcome list is not treated as evidence of an empty search.
- **Empty results and permanent deletion:** customer copy says a completed scan neither proves that deleted files are permanently gone nor that they remain recoverable. It explains accessible-source limits and suggests independently checking the original Gallery/Files app or a backup service without scanning backups or claiming OEM support.
- **Evidence and candidates:** copy distinguishes system-trash evidence, surviving copies, thumbnails/cache artifacts, embedded content, encrypted files, unknown active-copy relationships, and exact verified duplicates. Duplicate groups remain explanations only—individual candidate identities remain independently selectable/restorable, and groups are never restore targets or deletion instructions. No missing dimensions, original quality, or fabricated measurements are supplied.
- **Restore outcomes:** unverified, failed, skipped, cancelled, stale, permission, volume, capacity and integrity outcomes are never called successes. Positive guidance requires every reported restored item to be integrity-verified; it defers to the existing secure Open/Share controls and actual item-level restoration method.
- Forbidden recovery recommendations (rooting, reset, formatting/repairing, deleting files, clearing caches, unrestricted deleted-sector access, arbitrary backup/format recovery, or guaranteed outcomes) were not added.

## 4. Integration and regression coverage prepared

- `RecoveryScreen` displays one guidance card within the existing scan/recovery flow, below the primary action. The legacy standalone continuation button was removed; the existing one-tap primary recovery and category scan entry points remain. Guidance actions delegate to existing controller/settings/SAF flows and are revalidated immediately before dispatch.
- `ScanController` supplies current capabilities, volume/source/scan/restore data and privacy-safe candidate summaries. Candidate and exact-content group aggregates update incrementally when retained candidates are inserted or replaced; terminal authoritative reconciliation refreshes the summary cache when already initialized. Restoration guidance is suppressed while a restore is in flight and is correlated to the reported session.
- `test/assistant/recovery_guidance_test.dart` prepares tests for unknown/loading/error capability states; independent and selected access; API 24–36 interpretation; continuation, incomplete/unsupported scans and empty-source coverage; exact-content duplicate aggregation; thumbnail explanation; restore-in-progress suppression; integrity/verified restore priority; deterministic one-card selection; and stale permission/continuation actions.
- `test/assistant/recovery_guidance_card_test.dart` prepares widget checks for a 320dp/200%-text layout, the existing 48dp button target, and screen-reader semantics.
- `test/state/scan_controller_test.dart` adds a stale concurrent-capability-refresh regression case. Existing meaningful controller, bridge, domain, design-system and recovery-screen tests were preserved. Existing recovery-screen tests continue to cover the primary one-tap `Recover All Files` interaction and explicit continuation action through the UI.

These are **prepared tests, not executed tests**. Their syntax, assertions, widget finders, controller interactions and runtime behavior remain unverified.

## 5. Verification and known limitations

**Not run, by instruction:** Flutter/Dart analyze; Flutter/Dart tests (including all newly prepared tests); Kotlin tests; Gradle tasks; APK/AAB builds; emulator/device execution; CI; benchmarks; rendered screenshots; accessibility-service testing; or release verification. Manual source inspection and `git diff --check` were performed; neither establishes compilation or runtime correctness. No dependency refresh or code generation was performed for verification.

Compilation, Dart/API compatibility, native lifecycle behavior, Android-version behavior, action reachability, rendering, screen-reader announcements, reduced-motion behavior and performance remain open. This implementation adds no native capability and does not change the recovery engine; every recommendation depends on the existing controller/native state being correct and current.

## 6. Phase 14 and release carry-forward

Phase 13 does **not** complete or claim Phase 14. Carry forward at least:

- the safe legacy Files-app destination alternative;
- durable restoration-journal verification;
- ZIP64 reconciliation and its existing coverage/limitation review;
- installed app-version presentation;
- Android/Google Play policy and compliance review;
- asset provenance/license review;
- production release configuration; and
- every outstanding Phase 10 verification-ledger entry, including applicable Android API, ABI, 16 KB native-page, build, device and release gates.

No major recovery-engine rewrite was attempted or authorized. Do not begin Phase 14 without explicit authorization.

## 7. Workspace and sync notes

The implementation commit contains only the Phase 13 assistant source, its Recovery screen/controller/application integration, and the intended regression tests. Workspace-only `.dart-tool/`, `.local/`, `pubspec.lock` and `uploads/Photo Recovery App Screens.png` were not included; they were left untouched. No GitHub credentials were requested. No upstream tracking branch is configured and no remote sync was attempted, so the Phase 13 implementation is local only.

**Phase 13 is source-implemented and locally committed, but unverified and unapproved. Stop here pending the deferred verification gates and owner review.**
