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
| B5 | Same physical file reachable via two planes was fully re-validated (sniff + decode + hash) before identity suppression | Initial pre-validation identity shortcut was withdrawn in correction addendum E; full current-evidence validation is preserved |
| B6 | Active-media same-size hash comparisons re-hashed the same active rows for every candidate | Initial URI-keyed hash memo was withdrawn in correction addendum E; bounded full hashes are re-read rather than risk stale evidence |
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
Initial Phase 9 change memoized active-row SHA-256 values per scan.
That URI-keyed cache was withdrawn in correction addendum E because
MediaStore identity/size/mtime do not prove unchanged content; each
same-size comparison re-reads full current hashes under the existing
bounded check budget.

## 5. Shared active index (§9)

Unchanged: one `SharedActiveMediaIndex` per engine, built once per
scan per category, invalidated at scan start. The initial per-index
active-hash memo was withdrawn in correction addendum E because URI +
size/mtime cannot prove mutable-content freshness; current hashes are
re-read under the existing bounded comparison budget.

## 6. Unified traversal (§10) and SAF (§11)

One shared `WalkIdentityRegistry` already serves every walk/carving
source from `RecoveryEngine`. The initial Phase 9 pre-validation claim
pre-check was withdrawn in correction addendum E: current locator bytes
must be validated, and validated rediscoveries must reach coordinator
reconciliation so stronger evidence can update the retained row.
SAF enumeration remains grant-scoped, re-probed per scan, with
revocation degrading to counted inaccessible locations.

## 7. Bounded concurrency & backpressure (§12)

Source concurrency stays semaphore-bounded (default 3, clamp 1–8) on
`Dispatchers.IO` — no main-thread work was added anywhere. Preview
generation additionally gains a global semaphore (3 concurrent decodes,
§19). Candidate delivery remains notification-only over the store.

## 8. Validation-evidence reuse (§13)

The initial locator-keyed validation cache was withdrawn in correction
addendum E. Without a conclusive live content token and authorization
version, cache hits could reuse evidence after file mutation or grant
revocation. Every repeated discovery now revalidates current bytes;
`WalkIdentityRegistry` is bookkeeping only and cannot veto a validated
rediscovery. Phase 7's coordinator reconciler remains authoritative for
stable identity, duplicate suppression, and stronger-evidence updates.
Classifier results are not cached.

## 9. Hashing (§14)

Complete SHA-256 semantics unchanged everywhere — no sampled
fingerprints were introduced for identity. Deferred (T-34) large-media
hashing remains deferred to restore time and is never labelled
verified. Active-file hash memoization was withdrawn in correction
addendum E; active-row evidence is re-read under bounded comparison
budgets because mutable URI contents lack a conclusive cache token.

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
concurrency 3, continuation offsets 8,192/container and continuation
hosts 512; a shared four-operation resource budget bounds combined scan,
preview and copy work (correction addendum G). Unsafe freshness caches
are disabled (correction addendum E). Flutter rows are built lazily
(§21), so off-screen candidates cost no widget/memory.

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

The initial generic name-plus-size rule was superseded by correction
addendum F: a generic listing is not an authenticated backup structure.
No backup format is accepted in production; all ambiguous backup-domain
candidates are excluded. The generic validator now fails closed for every
listing and is not a publication authority.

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
scan start), `invariant_validation_ms`, current validation-run and
unsafe-cache-bypass counters, per-source `source:<id>_ms` execution
totals, source and combined-heavy-operation high-water, preview
request/coalesced counts and measured
`preview_ms`, `restore_copy_ms` / `restore_hash_ms` / `restore_items`
(restore keys deliberately accumulate across scans; scan keys reset
per session and are labelled as such). Only genuinely measured values
are recorded — an absent key means "not measured", which the
diagnostics UI renders by omission, never as an estimate. No paths,
locators, or candidate content enter metrics.

Engineering Diagnostics gains a "Measured performance" block inside
the last-diagnostics-snapshot panel: known keys get human labels
(first candidate/batch latency, source/combined concurrency peaks,
preview coalescing, current validation runs/cache bypasses, restoration totals), `*_ms` values show their unit,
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
  under reverse registration; same-locator repeat emissions each revalidate
  current evidence while Phase 7 reconciliation retains one identity.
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

# Correction Addendum — Final Performance and Recovery Safety Corrections

**Correction state:** targeted source-level corrections completed on top
of Phase 9 implementation commit `a59378d0db44ab6ebd38aa58db20040b676c486d`.
A separate local correction commit is created after this addendum.
No execution verification was performed; the explicit restrictions
remain in force.

## A. Legacy destination publication and API 24–25

Removed `java.nio.file.Files.createLink`, `Files.move`,
`StandardCopyOption.ATOMIC_MOVE`, and the unsafe placeholder/rename
fallback from production recovery code. These NIO file APIs are not
available on Android API 24–25. Legacy publication now uses
`android.system.Os.link` (public since API 21, therefore available at
this project's API 24 minimum): the kernel link creation is the atomic
no-replace claim. `EEXIST` advances to a numeric suffix; every other
failure (including EXDEV/EPERM/unsupported hard links) fails honestly.
There is no check-then-replace fallback. The source staging file is
retained on all failed claims; a pre-existing same-name file is never
modified. A successful hard link is already the completed output; a
staging unlink failure leaves both copies intact. The published locator
is independently re-hashed against the verified copy before RESTORED is
returned. After publication, cleanup ownership is relinquished: a
mismatch fails honestly and preserves the output path rather than risking
deleting an unrelated file that raced into that name. Filesystems such as
FAT/exFAT that do not support hard links therefore report an honest
publication failure on API 24–28 rather than risking overwrite. API 29+
continues to use authorized MediaStore pending-row publication. A
compatible SAF/document-provider destination alternative was not added in
this correction: provider collision guarantees and bulk user interaction
have not been established. **Legacy restoration on unsupported
filesystems is a release blocker.** Phase 14 must either implement and
verify a genuinely authorized no-replace destination (preferably a
user-selected SAF destination) or explicitly remove that legacy
restoration claim before final verification.

Prepared regressions in `LegacyStagingPublishTest` and
`VerifiedCopyRestorationTest`: simulated API 24/25 unsupported-filesystem
failure, collision/no-replace suffixing, exhausted collision safety, and
post-publication byte tampering; assertions retain source bytes and
preserve unrelated destination bytes and published paths. Tests inject a link result so Android's
hard-link syscall is not executed in a JVM unit test.

## B. Durable journal atomicity and ownership

Replaced the direct-write fallback with Android `AtomicFile` backup /
rollback persistence (available since API 17). Writes use
`startWrite` → write + `FileDescriptor.sync()` → `finishWrite`; every
failure calls `failWrite`, restoring the previous durable generation.
No journal-file truncation fallback remains. Reads use `AtomicFile`
recovery semantics and reject empty, malformed, incomplete, duplicate,
or structurally invalid transaction records; they do not reinterpret
corruption as an empty journal. A corrupt journal fails engine setup
closed rather than creating an unjournaled destination.

Journal mutations now use a process-wide lock across journal instances,
refresh from the latest durable snapshot under that lock before every
mutation, write a candidate map, and publish the new in-memory map only
after durable write success. Thus concurrent same-process writers do
not lose each other's transactions; a failed write preserves both the
previous durable records and the previous in-memory state. Non-terminal
records remain non-evictable; terminal retention remains bounded. New
destination allocation still requires `prepared() == true`; all later
transitions return their durability outcome. Reconciler persistence
failure is now exposed (`journalPersistenceFailed` / retained-for-retry)
and does not delete a verified/published output.

Interruption audit: (1) before PREPARED: no destination exists; (2)
after PREPARED/before allocation: deterministic owned staging locator
allows cleanup/abandonment; (3) after allocation/during copy: only the
journal-owned staging item is eligible for cleanup; (4) after full copy
verification/before publication: the verified staging item is
hash-checked before publish or cleanup; (5) after atomic hard-link /
MediaStore publication but before the PUBLISHED journal transition: the
verified final output is never deleted or overwritten (the older
VERIFIED record may not identify the chosen final suffix, so it is
preserved rather than guessed at); (6) after durable PUBLISHED/before
COMPLETED: reconciliation checks the recorded output hash/length and
completes the transaction. Unrelated files and original source bytes
are never journal cleanup targets.

Prepared journal tests cover write refusal, failed-transition rollback,
non-terminal capacity refusal, strict corrupt/incomplete startup,
separately constructed and concurrent writers, and published-output
preservation when reconciler-state persistence fails. No tests were
executed.

## C. Carving continuation correctness

`SignatureScanner` and `CarvingContinuationStore` were corrected as a
single unit:

- On match-retention overflow, `ScanResult.endOffset` is now the first
  signature not returned to the processor (not the read-ahead chunk
  end). The next run starts at that pending position minus overlap, so
  the pending match is not skipped. A zero configured match cap is
  conservatively treated as one match per pass.
- Signature-attempt exhaustion stores the first unprocessed match
  offset; the attempt budget has a minimum of one so each run can make
  progress. Processed offsets are added only after the segment is
  completely handled. Cancellation mid-segment retries that signature.
- If processed-offset retention would exceed 8,192 entries, or the
  bounded 512-host checkpoint store is full, the checkpoint is refused
  and incomplete-coverage accounting increments; the next scan safely
  restarts that container from byte zero. No required evidence is
  silently truncated.
- The largest supported signature is 12 bytes (RIFF/WEBP and BMFF
  `ftyp` header); the 16-byte overlap covers every supported image
  signature. For a byte budget too small to make forward progress while
  retaining overlap, the checkpoint is cleared and incomplete coverage
  is reported rather than persisting a looping cursor.
- Scope is part of the host checkpoint key. Reuse requires a complete
  live SHA-256 of the entire container matching the pre-scan stored
  fingerprint; length, URI, inode-like identity, and unchanged mtime are
  not accepted as content freshness. A complete pre-scan fingerprint is
  also required before any partial/cancelled checkpoint is saved. If the
  source becomes inaccessible, the hash cannot complete, or content
  differs, the checkpoint is invalidated and scanning restarts at byte
  zero. Continuation therefore adds a full host read on each explicitly
  continued scan; those bytes are included in carving `bytesScanned`.
  This deliberately favors accuracy over an unproven speed shortcut.

Prepared tests cover pending signature at the retention limit, absolute
resume offsets/prior match exclusion, exact content-fingerprint mismatch
invalidation despite unchanged metadata, scope-key separation, and
bounded checkpoint count. No tests were executed.

## D. Progressive delivery and authoritative reconciliation

Source batches now flush on both configured candidate count and a
bounded **100 ms** timer. Timer flushes are serialized with size-triggered
flushes; source completion performs a final flush, and cancellation/error
paths retain their bounded final-flush behavior. PublicationGate,
validation, identity reconciliation, and store insertion remain ahead of
every candidate event.

The Flutter controller now polls authoritative CandidateStore pages
while scans run (bounded four-page work per diagnostics tick), merges
updates by stable candidate ID in place, and performs a complete paged
sweep before finalizing from terminal diagnostics. A direct terminal
event also schedules the full page sweep; a new scan is held while that
terminal sweep is in flight. Existing candidate selection IDs remain
untouched. This makes dropped notifications recoverable from the native
store instead of assuming loss is harmless. Prepared tests cover a
low-volume candidate arriving before source completion and store-based
reconciliation after dropped batch notifications, both terminal paths.

## E. Freshness and identity-evidence reuse

The Phase 9 early physical-identity pre-validation suppression was
removed: the same path/SAF/MediaStore locator is re-read and validated
on each discovery. `WalkIdentityRegistry` remains as bookkeeping, but
no longer vetoes publication; every fully validated rediscovery reaches
the coordinator, whose deterministic Phase 7 reconciler suppresses
same-strength duplicates or updates the retained row for stronger
legitimate evidence. Unique candidate counts remain store/reconciler
based, and identical bytes at distinct locations remain distinct items.

The coordinator's validation-outcome cache and per-scan active-file hash
caches were disabled because no reliable cheap content-freshness token
exists for mutable files or revocable authorization. Every invariant
validation and active-row comparison now reads current evidence; the
active index is still built once per scan, and expensive same-size
comparisons remain bounded by the existing hash budget. Metrics use
`invariant_validation_runs` and `validation_cache_bypasses` rather than
claiming unsafe reuse. Tests now assert revalidation after changed
content at the same identity and a second active-row hash read instead
of a stale URI-keyed cache hit. The optimization is intentionally
withdrawn until an authoritative freshness version/token is available.

## F. Backup provenance: no supported production structure

A generic manifest filename plus an entry line containing candidate name
and size is **not** proof of a genuine backup artifact. Removed sibling
manifest discovery and all production use of the generic name/size
parser. Backup-domain candidates in ordinary locations are excluded
regardless of folder name, index-like sibling, size match, active-index
coverage, or matching hashes. No supported vendor/tool-specific backup
structure is currently implemented. Thus the exact list of accepted
backup mechanisms is **none**; the syntactic helper remains only as a
non-authorizing unit-test/diagnostic parser. No backup candidate counts
are inflated. Independently proven thumbnail/cache artifact lanes remain
separate from backup provenance.

Prepared walk-policy regressions reject both generic name/size manifest
listings and all backup-folder claims. The report does not claim backup
recovery coverage.

## G. Combined resource budget and metrics

Added a process-wide semaphore budget of four concurrent heavy
operations, shared by source traversals, preview generation, and
verified-copy restoration. Existing per-lane bounds (scan sources 1–8,
default 3; preview 3; copy 2) remain as narrower limits; they no longer
add up independently beyond the shared cap. Hash/scan cancellation
checks and bounded streaming remain unchanged. A genuine combined
high-water mark is included in measured diagnostics. Instrumentation
uses monotonic `System.nanoTime`, Java concurrency primitives available
at API 24, stable metric keys/counters only, and never stores paths,
URIs, candidate names or file content. Prepared `RecoveryResourceBudgetTest`
asserts combined concurrency never exceeds four; existing metrics tests
cover timing/cancellation instrumentation. No run or measurement was
performed.

## H. Android compatibility inventory

Added `docs/PHASE_10_ANDROID_COMPATIBILITY_INVENTORY.md`: API 24–36
(Android 7–16) verification bands; Samsung One UI, Google Pixel,
Xiaomi HyperOS, Oppo ColorOS and Vivo Funtouch OS; scoped storage,
granular and selected-photo/video grants, MediaStore trash visibility,
SAF-only access, removable SD, and restricted/inaccessible private
storage. It is explicitly a test inventory, not a compatibility or
manufacturer-specific recovery claim. Root, hidden APIs, private app
data, and unauthorized storage access remain prohibited.

## I. Correction regression inventory and verification status

Prepared correction tests cover: API 24–25 publication failure and
collision races; durable journal rollback/corruption/concurrency/capacity
and interruption preservation; carving pending work, fingerprint
freshness, bounds and scope; time-based batch flush; authoritative Flutter
store-page recovery; current active-row hashes and same-identity changed
content; generic backup rejection; combined resource concurrency; and
existing v12 diagnostics/bridge behavior. All remain **unexecuted**.

Full verification remains deferred under workflow v1.4. No Flutter
analysis/tests, Kotlin tests, Gradle compilation, APK/AAB builds,
emulators, physical-device tests, CI or benchmarks were run. No
performance measurements or compilation claims are made. Phase 10 has
not begun.

Commit chain before correction:
- Phase 8 implementation: `668be7bc73c0c88a621622a00f84598b814bed74`
- Phase 8 correction: `1c1f9ab301f6304fee55ee2ad236ced0a6e44a96`
- Phase 9 implementation: `a59378d0db44ab6ebd38aa58db20040b676c486d`

The separate Phase 9 correction commit hash is provided in the completion
response. All commits are local; nothing was pushed.
