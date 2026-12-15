# Phase 7 Final Report — Advanced Deduplication, Candidate Identity and Category Isolation

## 1. Exact base commit

`4588bcb98b5d87e2cf68ab15c959d0c32812d5a8` (Phase 6 final targeted
integrity corrections; pushed to remote `main` with owner-provided
authorization after that commit).

## 2. Exact Phase 7 commit hash

Recorded in the completion message for this phase (a commit cannot
contain its own hash). The full chain is preserved:
`9cce639` (remote base) → `6d3ef5b` → `0059cbc` → `4588bcb` → Phase 7.

## 3. Centralized identity architecture

One authoritative pathway now sits between the publication gate and
the candidate store:

  source emission → coordinator validation/classification →
  **PublicationGate v2** (authorization: session/source/scope/evidence)
  → **CandidateReconciler** (identity: physical dedup, evidence merge,
  content grouping, counters) → CandidateStore → batched events.

Permanent semantics (documented in `docs/RECOVERY_ARCHITECTURE.md`
§13.9 and in `CandidateReconciler` KDoc):

- **Candidate identity** — stable per-item id, source-derived from
  reliable material only (E1 collection+volume+row, Files-trash
  volume+row, walk canonical-path digest, carve host+range digest).
  Preserved across evidence updates, paging, filtering, selection and
  continuation.
- **Physical artifact identity** — namespaced locator proof: volume +
  MediaStore/SAF URI, volume + canonical file path, volume + host
  locator + offset + length (embedded), volume + host + size (EXIF
  thumbs). Suppression happens only on proven physical sameness.
- **Content identity** — VERIFIED full SHA-256 + measured length.
  Presentation grouping only; never physical identity, never evidence
  transfer, never suppression.
- **Presentation grouping** — canonical `sha256:<hash>:<size>` group
  ids assigned by the reconciler for VERIFIED hashes only; members
  keep independent ids/locators/evidence/restorability.

The walk-plane `WalkIdentityRegistry` remains as the in-source claim
optimization sharing the same key semantics (including the one
index-backed cross-plane proof: active-index path→URI mapping);
the reconciler is the authority for everything reaching publication.

## 4. Physical deduplication implementation

`CandidateReconciler.reconcile()` (new, `engine/coordinator/`):
computes the physical key (canonicalization before the lock), then
atomically: inserts new artifacts; merges stronger-evidence
rediscoveries of the same artifact into the retained row in place
(same candidate id, same discovery order, via new
`CandidateStore.replace`); suppresses proven repeats without
batching or emitted-count inflation. Cross-plane equivalence
(content URI vs raw path) is never inferred — unproven discoveries
are retained and content-grouped. Provider identities stay
namespaced (photo row 5 ≠ video row 5; SAF authority inside the URI).

## 5. Exact-content grouping implementation

Canonical group id `sha256:<lowercase-hex64>:<sizeBytes>` assigned
only when hash state is VERIFIED, the hash is complete 64-hex, and
measured size > 0. Deterministic and order-independent (pure
function of content identity), stable across paging/continuation.
Deferred (T-34), unverified, missing-hash and size-only evidence
never group and are never discarded as duplicates. Dart
`groupIdenticalContent` now groups by this native verified group id
(previously by raw hash string regardless of verification state).

## 6. Independent deleted-file preservation

Two MediaStore trash rows with identical bytes have distinct
collection+volume+row keys: both candidates, both locators, both
expiries, independent selection/restoration, one shared verified
content group. A genuinely trashed item matching an active gallery
file keeps VERIFIED_DELETED + ELIGIBLE_REDUNDANT (classifier §7 rule
unchanged for E1/E2 tiers; gate handler rule unchanged). No path in
the reconciler merges, replaces or drops a candidate because its
hash matches another artifact.

## 7. Embedded artifact identity

Embedded candidates key on volume + host locator + exact offset +
length: repeat discovery of the same byte range is suppressed;
byte-identical images at different offsets are both preserved
(grouped, not merged); overlapping-but-distinct ranges are never
auto-discarded; the host file is never treated as the artifact.
Same host via a different locator plane is unproven equivalence →
retained + content-grouped (honest limit, documented).

## 8. Category and scope isolation

Exactly one validated primary category per candidate (single model
field, structure-decided). Shared containers (§13): BMFF/EBML
walk files whose sniffed lane rejects now fall back once to the
sibling media lane — category follows the validating lane's parsed
tracks (audio-only MP4 → AUDIO), failing closed if neither
validates (`WalkMediaSniffer.isSharedMediaContainer`,
`WalkFileProcessor` fallback, counted in `categoryLaneFallbacks`).
OOXML/ODF packages remain rejected by the archive lane and broken
document packages never fall back to plain-ZIP validity (Phase 5A
isolation retained); OLE DOC/XLS/PPT distinguished by stream names.
Candidate-level scope enforcement remains the PublicationGate v2
check, now additionally accounted as `categoryConflictsRejected`.
`OTHER` publishes nothing (no validator produces it).

## 9. Source-domain classification

Single deterministic precedence in `WalkDomainClassifier`
(documented §13.9): Cache/Thumbnails > Backup > Screenshots >
Downloads/Saved > Messaging/Shared > Gallery/Camera > SD/other
(removable residue only) > Unknown. Exactly one primary domain per
candidate; category and domain are independent axes; ambiguous
provenance stays `UNKNOWN_SOURCE`. Same-artifact domain conflicts
encountered during reconciliation are counted
(`sourceDomainConflicts`) without inventing a confident domain.

## 10. Backup-provenance corrections (§17)

The Phase 6 token/index safeguards are strengthened: (a) the backup
token must be a **complete path segment** (`backup`, `backups`,
`migration`, `backup<digits>`) — `my-backup-photos`, `notbackup`,
`backup-old`, `deleted`, `trash` establish nothing; (b) proven-
complete active-index volume coverage (Phase 6); (c) **new:** a
VERIFIED hash proving the bytes are not an active copy
(`hashVerifiedNotActive` in `WalkPublicationLogic.decide`) —
deferred/absent hashes fail closed. Ordinary files in misleading
folder names are excluded; genuine dedicated-backup-tree artifacts
with byte-proven non-activity still publish as E3 possible copies.

## 11. Concurrent publication safety

Sources emit concurrently into the coordinator. The reconciler
performs check-merge-insert under one short lock; canonicalization
(the only FS touch) happens before the lock; no decoding/hashing/
provider I/O inside; lock-free counters elsewhere. Outcomes are
exactly-once per presentation: one Inserted/Updated delivery or a
counted suppression — no double rows, no lost candidates, no
post-terminal mutation (session-scoped state reset at scan start;
stale-session presentations suppressed). A 40-thread race test is
prepared (exactly one row, 39 counted suppressions).

## 12. Native and Flutter state consistency

Native: evidence upgrades replace the retained row (`Updated`
outcome delivered through the existing batch channel with the same
candidate id). Dart: `ScanController.onCandidateBatch` is now an
upsert keyed by candidate id (position map) — updates replace in
place, selection (id-keyed) and order preserved, redeliveries never
duplicate. Category/overall counts derive from the unique retained
list. Grouping display remains presentation-only. No redesign
(Phase 11–12 untouched); only correctness adjustments.

## 13. Diagnostic counter semantics (contract v10)

Session-level (Diagnostics + ScanTerminated events; Engineering
Diagnostics screen): `rawDiscoveries` (pre-gate emissions),
`validatedDiscoveries` (gate-accepted), `uniquePublishedCandidates`
(authoritative store size; `publishedCandidates`/`totalCandidates`
aligned to the same truth at finish and in live diagnostics),
`repeatedPhysicalDiscoveriesSuppressed` (reconciler-level;
walk-plane registry suppressions remain in per-source
`identityDuplicatesSuppressed`), `exactContentGroupCount`
(verified groups with 2+ retained), `identicalContentRetainedCopies`
(store-derived; per-source `identicalContentExtraCopies` remains
source-reported), `categoryConflictsRejected`,
`sourceDomainConflicts`, `unresolvedIdentityRelationships`
(retained rows without provable physical identity),
`candidateUpdates`. Deferred-hash retained candidates are the
existing store-derived `deferredHashCount`. Per-source
`candidatesEmitted` now counts inserted+updated deliveries from
that source (suppressed repeats excluded).

## 14. Prepared regression tests (NOT EXECUTED)

New: `CandidateReconcilerTest` (15 tests: physical suppression,
collection namespacing, identical trash rows preserved+grouped,
cross-plane retention, stronger/weaker merge, domain conflict,
deferred/unverified/no-size non-grouping, canonical group id,
embedded range rules, unresolved counting, stale session, session
reset, 40-thread race, counters); classifier §16 test (asserted
class alone → EXISTING_MEDIA); WalkPhase5 §17 tests (complete-
segment tokens, misleading folders rejected, hash-proof-required
decision) and §13 lane-fallback tests (audio-only MP4 → AUDIO;
both-lanes-reject fails closed); DtoMapper v10 counters test;
Dart: phase7_v10 mapping tests, grouping verified-only tests,
controller upsert/selection test. Fixture corrections (documented,
assertion-preserving): coordinator `templates()` now uses distinct
row URIs per item; grouping test uses canonical group ids; v9
contract test updated 9→10 for the bridge revision. All earlier
tests otherwise preserved.

## 15. Modified files

Production: `CandidateReconciler.kt` (new), `CandidateStore.kt`,
`RecoveryCoordinator.kt`, `RecoveryEvent.kt`,
`CapabilitySnapshot.kt`, `WalkLogic.kt`, `FileWalkEngine.kt`,
`CandidateContracts.kt`, `DtoMapper.kt`, `pigeons/recovery_api.dart`,
generated `RecoveryApi.g.kt` + `recovery_api.g.dart` (Pigeon
regenerated, never hand-patched), `recovery_models.dart`,
`scan_controller.dart`, `diagnostics_screen.dart`.
Tests: `CandidateReconcilerTest.kt` (new), `CandidateContractsTest.kt`,
`WalkPhase5Test.kt`, `RecoveryCoordinatorTest.kt`, `DtoMapperTest.kt`,
`test/support/fixtures.dart`, `multi_file_models_test.dart`,
`phase6_v9_models_test.dart`, `recovery_models_test.dart`,
`recovery_service_test.dart`, `scan_controller_test.dart`,
`phase7_v10_models_test.dart` (new). Docs: `RECOVERY_ARCHITECTURE.md`
(§13.9), this report.

## 16. Bridge revision

Yes — **contract v9 → v10**: ten additive required Int fields on
`DiagnosticsDto` and `ScanTerminatedDto` (session reconciliation
counters), Pigeon schema updated and both bindings regenerated with
the established toolchain; Kotlin/Dart domain models and mappers
wired; `RECOVERY_CONTRACT_VERSION`/`recoveryContractVersion` = 10.
Candidate events unchanged (updates ride the existing batch channel
with stable ids; Dart upserts).

## 17. Remaining limitations (honest)

- Cross-plane physical equivalence (content URI vs raw path, SAF vs
  legacy) is provable only via the walk active-index mapping;
  otherwise duplicates are retained and content-grouped rather than
  suppressed — deliberate accuracy-over-counts tradeoff (§6).
- MediaStore trash plane keeps per-collection category validators;
  a provider-misfiled audio-only MP4 inside the video collection is
  rejected fail-closed there (walk plane resolves correctly).
- Backup exception now requires a verified hash: large deferred-hash
  backup artifacts fail closed until Phase 9 hashing policy revisits.
- Session counters for identical-content extras exist at both
  per-source (source-reported) and session (store-derived) levels
  with distinct field names — documented, not conflated.
- `WalkIdentityRegistry` claims precede gate evaluation inside walk
  sources: a claimed-then-gate-rejected walk candidate can suppress
  a later weaker rediscovery (conservative, never a false publish).

## 18. Outstanding verification ledger

All entries remain **outstanding** (workflow v1.4): Kotlin compile,
Kotlin unit tests (incl. all Phase 7 tests above), Flutter analyze,
Flutter tests (incl. Dart Phase 7 tests), Pigeon binding compile
consistency beyond regeneration, APK/AAB release builds,
emulator/device runs, Migration/backup-folder device scenarios,
concurrent-scan stress, performance measurement. Nothing in this
phase was executed.

## 19. Local and remote synchronization status

Base `4588bcb98b5d87e2cf68ab15c959d0c32812d5a8` is on remote `main`
(owner-pushed). The Phase 7 commit is local-only; no push attempted
and no credentials requested. Untracked sandbox artifacts
(`.dart-tool/`, `.local/`, `pubspec.lock`, `uploads/`) are excluded
from the commit.

## 20. Execution verification deferred — explicit confirmation

No Flutter analyze/test, Kotlin tests, Gradle compilation, builds,
emulators, devices, CI or benchmarks were executed. All Phase 7
functionality is source-level implemented with prepared regression
tests awaiting the final consolidated verification stage. Phase 8
was not started.
