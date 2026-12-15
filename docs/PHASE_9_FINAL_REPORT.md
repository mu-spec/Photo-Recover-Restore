# Phase 9 Final Report — Advanced Performance, Scan Speed and Resource Optimization

**Status:** Implemented at source level from Phase 8-corrections commit
`1c1f9ab`. Local Phase 9 commit created separately; not pushed.
**No execution verification performed** (workflow v1.4: compile, tests,
builds, emulator/device runs and benchmarks are all deferred to the
owner's consolidated verification pass). No timing below is a claim —
the targets in the phase brief (first genuine results in ~2–5s,
typical scans ~10–15s) remain **targets**, and Phase 9 ships the
measured instrumentation (§31) needed to evaluate them honestly on
real devices.

One unified **Recover All Files** experience throughout: no
Standard/Deep Scan modes were introduced; every genuine technique from
Phases 1–8 is retained internally.

## 1. Bottleneck audit (§5) — what was actually slow, by inspection

| # | Bottleneck found | Correction |
|---|---|---|
| B1 | `CandidateStore` identity ops were O(n) linear scans; mass insertion quadratic in session size | §18 indexed store (below) |
| B2 | `page()` re-filtered **and re-sorted the whole session on every call** | Version-cached sorted snapshot |
| B3 | Coordinator recomputed group/hash/category aggregates by full store scans on every diagnostics read | §18 single-pass aggregates cached by store version |
| B4 | All sources launched simultaneously under one semaphore with **no priority order**; expensive carving could occupy all permits before MediaStore trash started | §6 scheduling tiers |
| B5 | Same physical file reachable via two planes was fully re-validated (sniff + decode + hash) before identity suppression | §13 pre-validation identity pre-check in walk pipeline |
| B6 | Active-media same-size hash comparisons re-hashed the same active rows for every candidate | §14 per-index/per-scan hash memoization (walk index + MediaStore trash twin check) |
| B7 | Carving rescanned containers from byte 0 on every continued scan; budget-truncated containers lost all progress | §§15–17 intra-container continuation store |
| B8 | Walk checkpoints were keyed by source only: continuing under a different category scope could skip files that scope never examined | §17 scope-keyed checkpoints |
| B9 | Preview requests for the same candidate raced through a per-key mutex queue and re-checked the cache serially; the lock map grew unboundedly | §19 deferred coalescing + bounded generation semaphore; in-flight entries removed on completion |
| B10 | Flutter candidate list built **every row eagerly** inside the page `ListView` | §21 lazy `SliverList.builder` |
| B11 | No measured latency data existed anywhere: "fast" was unverifiable | §31 `PerformanceMetrics` + §32 diagnostics surface |
| B12 | Journal writes were best-effort in-memory-fallback: a failed disk write still allowed destination creation | §25 durable-or-refuse |
| B13 | Legacy publication used rename-onto-existing semantics that could overwrite a same-name user file in a race | §26 atomic hard-link claim |

## 2. Priority scheduling (§6)

`SourceDescriptor` gains a `priority: SourceSchedulingPriority`
(default `BROADER_WALKS` for unregistered/fake sources). Tiers, in
launch order: `MEDIASTORE_TRASH` (all four MediaStore trash sources) →
`KNOWN_ARTIFACT_LOCATIONS` (thumbnail-store walk) →
`CACHE_AND_THUMBNAILS` (SAF cache-survivor walk) →
`MESSAGING_AND_BACKUP` (hidden-survivor seeds incl. verified
WhatsApp/Telegram media roots and backup roots) → `BROADER_WALKS` →
`BINARY_CARVING` (always last).

The coordinator stable-sorts authorised sources by tier (registration
order preserved within a tier) and launches in that order under the
existing bounded semaphore (default 3, clamped 1–8). Admission through
the semaphore queue is FIFO, so priority orders **starts** — it never
excludes, delays past completion, or starves any tier: with finite
sources every authorised source is admitted. PublicationGate is
unchanged; scheduling cannot make an unvalidated candidate publish.

## 3. Progressive bounded batches (§7)

Unchanged pipeline, verified: sources stream validated candidates;
the coordinator flushes bounded batches (request `batchSize`, clamped
1–500) to the UI as they fill; the candidate store is the source of
truth behind every batch (dropped notifications can lose nothing);
terminal counts are store-derived, not source-summed. No candidate is
published before full validation + PublicationGate + reconciliation.

## 4. MediaStore plane (§8)

Audit outcome: already a single query per volume with
`QUERY_ARG_MATCH_TRASHED = MATCH_ONLY`, a minimal projection
(`_ID, DISPLAY_NAME, SIZE, DATE_ADDED, DATE_EXPIRES, IS_TRASHED,
RELATIVE_PATH, DATE_TAKEN`), cheap row-level `IS_TRASHED`/expiry
rejection **before** any content I/O, and independent row-level
`IS_TRASHED` re-verification that never trusts the query filter alone.
Phase 9 change: the identical-active-twin comparison now memoizes
active-row SHA-256 values per scan (§14), so repeated same-size
comparisons do not re-read active files; the per-scan hash-check
budget is consumed only by genuine new hashes.

## 5. Shared active index (§9)

Unchanged: one `SharedActiveMediaIndex` per engine, built once per
scan per category, invalidated at scan start. Added per-index
active-hash memoization (bounded 20,000 entries, successes only).

## 6. Unified traversal (§10) and SAF (§11)

One shared `WalkIdentityRegistry` already served every walk/carving
source from `RecoveryEngine`. Phase 9 adds the pre-validation claim
pre-check (§13): an item already claimed by an earlier plane is
suppressed before sniff/decode/hash; unclaimed items follow the
identical pipeline and claim at publication exactly as before.
SAF enumeration remains grant-scoped, re-probed per scan, with
revocation degrading to counted inaccessible locations.

## 7. Bounded concurrency & backpressure (§12)

Source concurrency stays semaphore-bounded (default 3, clamp 1–8) on
`Dispatchers.IO` — no main-thread work was added anywhere. Preview
generation additionally gains a global semaphore (3 concurrent decodes,
§19). Candidate delivery remains notification-only over the store.

## 8. Validation-evidence reuse (§13)

- **Coordinator:** scoped cache of invariant-validation outcomes keyed
  by validator version + session + volume + locator kind/URI + host
  locator + container range + size + SHA-256 + category + the exact
  candidate fields the validator contract reads (accessibility,
  validation status, failure reason). Never filename/size-only.
  Session-scoped, bounded (16,384 entries, cleared on overflow/session
  change). Repeat emissions of one physical item in a scan validate
  once.
- **Walk pipeline:** identity pre-check before expensive validation
  (above). Claims still occur only after full validation + publish
  decision, so a claimed key always denotes a genuinely validated item.
- Classifier results are deliberately **not** cached (they depend on
  live active-index context).

## 9. Hashing (§14)

Complete SHA-256 semantics unchanged everywhere — no sampled
fingerprints were introduced for identity. Deferred (T-34) large-media
hashing remains deferred to restore time and is never labelled
verified. Reuse is memoization of *already computed complete hashes*
(active-twin comparisons, §4/§5), never hash substitution.

## 10. Carving optimisation & continuation (§§15–17)

- **§15:** streaming signature scan retained (bounded chunks, overlap,
  structural parse before decode); eligible-container prefilter
  unchanged. The scanner now works **from an absolute resume offset**:
  `SignatureScanner.scan(..., startOffset, priorOffsets)` reports only
  unprocessed matches, budgets this run's reads, and returns the
  absolute `endOffset`.
- **§16:** new `CarvingContinuationStore` (engine-lifetime, like walk
  checkpoints): per host identity (volume + canonical path/locator) it
  keeps next offset, container length + mtime freshness evidence, and
  every processed signature offset (bounded 8,192/container). A
  budget-truncated or cancelled partial scan saves its resume position
  (cancellation saves the first unprocessed cursor after fully handled
  segments only — an offset is marked processed only after its segment
  was completely handled). Continuation resumes at
  `nextOffset − 16` (overlap, so boundary-straddling signatures are
  found) with prior offsets seeded into the scanner, so **no segment
  publishes twice** (coordinator reconciliation remains the backstop).
  Length/mtime change — or no usable freshness evidence — invalidates
  the entry and rescans honestly from byte 0. Completed containers
  clear their entry.
- **§17:** walk checkpoints are now keyed by `sourceId|scope`
  (`SourceScanContext.scanScope`, set from the request), so continuing
  under a different category scope never skips files that scope did
  not examine. Carving continuation engages only when the caller
  requested continuation, exactly like walk checkpoints.

## 11. Candidate store (§18)

`CandidateStore` rewritten around indexes: `candidateId → candidate`
map and `candidateId → position` map make `add`/`replace`/`find` O(1)
under a per-session lock (previously O(n) scans). A monotonic store
`version()` increments only on real mutations. `page()` reuses a
version-cached deterministically sorted snapshot (references only) —
filtering per page is O(n) slice work, sorting is amortised across
pages until the next mutation. Coordinator diagnostics aggregates
(group counts, retained copies, deferred/verified hash counts,
category counts) are computed in **one pass** and cached by store
version. Semantics are unchanged: identity replay suppression,
distinct identical-bytes items retained (FR-21), deterministic
`(discoveredAt, candidateId)` paging, session retention.

## 12. Previews (§19)

On-demand only (nothing pre-generates for off-screen rows). Concurrent
requests for the same cache key now **coalesce**: the first caller
owns generation behind a `CompletableDeferred`; same-key callers await
that one outcome instead of queueing through a mutex and re-checking.
If the owner is cancelled, a still-active waiter retries as the next
owner (bounded ×3) — one caller's cancellation never fails another's
preview. A global semaphore bounds simultaneous generations to 3.
In-flight entries are removed on completion (the old per-key lock map
grew for the engine's lifetime). Cache-file names, integrity gates
(embedded segment revalidation), document/video lanes and the
150-file pruning policy are unchanged.

## 13. Memory (§20)

Streaming throughout: scanner reads bounded chunks; validators stream;
preview decode uses sampled bounds; the store holds candidate records
only (no bytes); sorted-cache holds references. New bounds: preview
concurrency 3, validation cache 16k entries, active-hash caches 20k,
continuation offsets 8,192/container. Flutter rows are now built
lazily (§21), so off-screen candidates cost no widget/memory.

## 14. Flutter UI (§21)

`recovery_screen` body is now a `CustomScrollView` composition:
header sections keep their exact previous box layout; the candidate
rows move to `SliverList.builder` inside a cross-axis-constrained
(max-content-width) group. Only visible rows are built. Row content,
selection, filter chips, restore controls and wording are unchanged;
panel chrome is applied per row (first/last rounded corners, hairline
dividers, surface/border colors from the existing design tokens).

## 15. Progress honesty (§22)

Audited unchanged: progress is indeterminate (no invented percent);
`itemsScanned = −1` renders as "items unknown"; only measured
per-source scanned/found counts are shown. Phase 9 adds measured
latency keys in Engineering Diagnostics (§32), never on the customer
surface.

## 16. Cancellation (§23)

Audited and completed: coordinator loops, MediaStore cursor loops
(per row), walk traversals and per-file pipelines (`checkActive`
between units of work), carving scanner (per chunk) and segment loop
(now also saving continuation state), preview generation (waiter/owner
cancellation semantics above), and restoration streaming hashes
(`ensureActive()` per chunk). Cancelled work publishes nothing stale:
the coordinator's session binding and PublicationGate are unchanged,
and carving continuation cannot resurrect cancelled-session candidates
(checkpoints carry no candidates — only traversal positions).

## 17. Restoration (§24)

Integrity pipeline unchanged (journal → copy → independent re-hash →
confirmed publication; never overwrite). Phase 9 adds only measured
instrumentation (§31) around copy restoration and restore-time
hashing. Bounded copy concurrency retained.

## 18. Durable journal or refuse (§25)

`RestoreJournalStorage.writeLines` now returns `Boolean`. The file
storage writes a temp file, `fsync`s it (`channel.force(true)`), then
atomically renames (synced direct-write fallback). `prepared()`
returns false — and retains **no** record — when the durable write
fails or when retained non-terminal records reach capacity
(non-terminal records are never evicted to make room; new transactions
are refused instead). `VerifiedCopyRestoration` refuses destination
creation on `prepared() == false` (`DESTINATION_UNAVAILABLE`), cleans
up and fails honestly when `allocated`/`verified` cannot be made
durable, and treats `published`/`completed` lag as
reconciler-completable (the confirmed published file is preserved).
There is no in-memory fallback for ownership of a persistent
destination.

## 19. Non-overwriting publication (§26)

Legacy staging publication now claims the final name with an atomic
hard link (`Files.createLink` fails if the name exists → next free
suffix; a pre-existing user file is never touched or replaced).
Fallback claims an empty placeholder with `createNewFile` (fails if
present) and atomically moves onto **its own** placeholder. MediaStore
publication keeps the pending-row + rename protocol. Interruption
matrix (crash points): before journal ⇒ nothing created; after journal,
before allocation ⇒ reconciler finds no staging file, record closes;
during copy ⇒ owned `frtxn-` staging deleted by reconciler; after
verified, before publish ⇒ staging deleted, never published under a
final name; after link/rename, before `completed` journal ⇒ reconciler
completes from the verified record, file preserved. Reconciliation
never deletes valid committed outputs or unrelated same-name files.

## 20. Deferred-hash anchoring (§27)

Size/timestamp equality is not treated as content proof. Every
deferred-hash candidate now requires a **complete pre-copy SHA-256**
of the live source stream as its restoration-time anchor: the copy
stream must hash identically to the anchor, match the candidate size
when known, and survive probe-drift checks. This proves the bytes
anchored are the bytes copied; it is never represented as scan-time
equality, and deferred results are never labelled verified against
discovery (no discovery hash existed).

## 21. Backup provenance (§28)

`BackupManifestValidator` now requires **strong proof only**: an entry
line containing the candidate's exact delimited name **and** its exact
size as a standalone integer, non-contradicted. The former
"≥3 index-like filename lines" rule is deleted (along with its dead
counter): an arbitrary index-like file listing names never proves
provenance, counts are never inflated, and ambiguous structures keep
excluding the candidate. The coupled walk test
(`indexLikeNameOnlyListingNeverProves`) was flipped accordingly.

## 22. Untrash cancellation (§29)

When cancellation races a MediaStore un-trash that the system already
completed, the coordinator re-reads `IS_TRASHED` (unchanged) and —
new — continues integrity verification where feasible: category
validator acceptance plus complete-hash comparison against the
scan-time anchor (validator result or a full restore-time hash via the
engine's `hashFully`). Only then is the outcome `VERIFIED`; a bare
state change reports `NOT_AVAILABLE`, never verified success. The
recovery screen's restore summary now surfaces restored-unverified
items separately from verified restorations.

## 23. Bridge contract (§30)

Audit found one essential additive need: carrying measured performance
instrumentation to Engineering Diagnostics. Contract bumped **v11 →
v12** (additive only): `DiagnosticsDto` and `ScanTerminatedDto` gain
`performanceCounts: Map<String, Long>`; Pigeon schema updated and
Kotlin/Dart bindings regenerated with `dart run pigeon` (permitted
under workflow v1.4); no generated internals were hand-patched.
Kotlin `RECOVERY_CONTRACT_VERSION`, Dart domain models, DTO mapper,
test fixtures and version assertions updated consistently. No other
DTO shapes changed.

## 24. Instrumentation & diagnostics (§§31–32)

New `PerformanceMetrics` (lock-free counters/`LongAdder`s, monotonic
clock): `first_candidate_ms`, `first_batch_ms` (once per session, from
scan start), `invariant_validation_ms`, validation reuse hit/miss
counters, per-source `source:<id>_ms` execution totals, source
concurrency high-water, preview request/coalesced counts and measured
`preview_ms`, `restore_copy_ms` / `restore_hash_ms` / `restore_items`
(restore keys deliberately accumulate across scans; scan keys reset
per session and are labelled as such). Only genuinely measured values
are recorded — an absent key means "not measured", which the
diagnostics UI renders by omission, never as an estimate. No paths,
locators, or candidate content enter metrics.

Engineering Diagnostics gains a "Measured performance" block inside
the last-diagnostics-snapshot panel: known keys get human labels
(first candidate/batch latency, concurrency peak, preview coalescing,
validation reuse, restoration totals), `*_ms` values show their unit,
unknown future keys fall back to their raw sorted key. Keys only —
no sensitive data.

## 25. Tests prepared (§33)

All prepared, none executed (workflow v1.4):

- `RestoreTransactionJournalTest`: failing-storage refusal (no record
  retained), non-terminal capacity refusal without eviction + slot
  freeing on completion, honest transition durability.
- `BackupManifestValidatorTest`: §28 flip — name-only index listings
  never prove (with and without known candidate size).
- `PerformanceMetricsTest` (new): measured snapshots, once-per-session
  first-candidate, restore-key persistence across session resets,
  concurrency high-water.
- `BinaryCarvingEngineTest`: scanner resume — absolute offsets, prior
  offset exclusion, `endOffset`, run-local byte accounting.
- `CandidateStoreTest`: version advances only on mutation; paging
  consistency across repeated calls and in-place replace.
- `RecoveryCoordinatorTest`: tier-ordered starts at concurrency 1
  under reverse registration; repeat emission reuses validation
  evidence exactly once (counting validator + metric assertion).
- `test/domain/phase9_v12_models_test.dart` (new): v12 mapping of
  performance counts; absent metrics stay absent. Existing Dart DTO
  fixtures/constructions updated for the additive v12 field; contract
  assertions updated 11 → 12.

## 26. Source audit (§34)

- Brace/paren balance compared against base commit for every touched
  Kotlin/Dart file: deltas identical to baseline (nonzero baselines
  are string-interpolation artifacts of the crude checker, unchanged).
- One defect caught and fixed during audit: a dropped `return` before
  `try` in `RecoveryCoordinator.runSource`.
- Journal API change audited against all callers/fakes: production
  callers updated; test callers ignore the new return values safely
  (expression-statement position); the sole storage fake
  (`InMemoryRestoreJournalStorage`) updated.
- Dead code removed: pre-§28 index-like entry counter; superseded
  coordinator aggregate helpers; preview per-key lock map.
- No speculative candidates, no sampled-hash identity, no weakened
  PublicationGate, no new permissions or modes anywhere in the diff.

## 27. Verification status and remaining risks

Nothing was compiled or executed in this phase (workflow v1.4). The
owner's consolidated verification pass must still: compile Kotlin +
Flutter, run the prepared test suites, and benchmark on device to
evaluate §31 metrics against the brief's targets. Known residual
risks for that pass: coroutine scheduling order under the real IO
dispatcher (tier launch order is deterministic; permit admission
order follows launch order but is not a hard guarantee under thread
interleaving — behaviour stays correct regardless, only start order
could vary); preview coalescing waiter retry counts; carving
continuation exercised only by the prepared scanner unit test until
device runs exist; sliver refactor visual parity (row panel chrome is
per-row now) to eyeball once builds run.

**Phase 10 has not begun.** No Phase 11–12 redesign work was touched.
