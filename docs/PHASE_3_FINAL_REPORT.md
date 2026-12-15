# Phase 3 Final Report — Hidden Files, Caches, Thumbnails and Surviving Images

**Status:** Implemented at source level. **Execution verification DEFERRED —
RESERVED FOR PROJECT OWNER.** No build, test run, analysis, emulator run or
device run was performed in this phase (owner milestone rule: consolidated
execution verification after 3A → 3 → 4 → 4A → 5 → 5A). Nothing in this report
claims a test passed, a device recovered anything, or a production build
exists. Every behaviour below is source-level and awaits the owner's
verification milestone.

**Base:** continues directly from the Phase 3A local commit
`a27a2ef0d76f7fcfeeef5bdc2c149183969b1e59` (preserved separately; parent
`532931923c298baa47c47b92fffd9df28aee1825`). This phase is a separate local
commit on top of it. Not pushed.

---

## 1. What Phase 3 set out to do

Genuine recovery of accessible *surviving* image data — hidden image files,
gallery thumbnail files, accessible shared-storage caches, surviving copies,
temp files, extensionless artifacts and files in user-authorised folders —
without ever presenting an ordinary existing photo as deleted. Scope is
photos only (the existing photo engine); embedded EXIF thumbnail extraction
is Phase 4 and was **not** implemented here; no BMP/RAW, carving, video,
audio, document or archive recovery is claimed.

## 2. Sources implemented

All three run on the Phase 3A substrate (registry, capability evaluation,
coordinator lifecycle, candidate store, validator registry, bridge). All
publish **E3/E4 only** — by construction they can never assert E1/E2.

| Source id | Plane / capability window | Discovers | Publishes |
|---|---|---|---|
| `hidden_survivor_walk_images` | Legacy FS (grant + probe-readable) | Hidden/temp files under curated roots `DCIM`, `Pictures`, `Download`, `Documents`, `Android/media` on every mounted volume (primary + removable) | E3 `POSSIBLE_SURVIVING_COPY` (cache-dir provenance E4) |
| `thumbnail_store_walk_images` | Legacy FS | Genuine `.thumbnails` stores discovered (never assumed) under `DCIM`, `Pictures`, `Android/media` | E4 `CACHED_OR_THUMBNAIL` at true measured size |
| `cache_survivor_walk_images` | SAF (any persisted user grant) | User-granted folder trees, re-listed and re-probed at scan start | Cache/thumbnail provenance → E4; otherwise E3 |

Capability honesty is inherited from Phase 2/3A: the legacy plane only
evaluates AVAILABLE with a legacy grant on API ≤ 32, the SAF plane only with
a persisted grant, and every seed is additionally **probe-read** at scan
time. There is no `MANAGE_EXTERNAL_STORAGE`, root, Shizuku, elevated ADB or
hidden-API use anywhere in this phase.

## 3. Discovery method

- **Seeds are leads, not evidence.** No candidate's tier is influenced by
  its path beyond the E3-vs-E4 provenance split below. Hidden names,
  `.nomedia` markers, temp segments and MediaStore absence can never
  produce more than E3.
- **Legacy walker** (`LegacyTreeWalker`): bounded DFS with canonical-path
  visited sets (symlink cycles cannot loop), per-directory entry caps,
  depth caps (hidden 4, thumbnails 2, SAF 6), a per-source inspected-file
  budget, `Android/data`/`Android/obb` pruning, and deny-prefixes for our
  own restored-output trees (`Pictures/File Recovery/` etc.) so restored
  photos are never rediscovered as "survivors".
- **Thumbnail discovery** descends at most 2 levels from the seed parents
  collecting directories named `.thumbnails`/`thumbnail*`; stores are then
  walked flat/bounded. Absent parents are silent; present-but-unreadable
  seed directories increment `locations_inaccessible`.
- **SAF walker** (`SafTreeWalker`): same budgets over `DocumentFile` trees;
  grants revoked between snapshot and scan degrade to counted inaccessible
  locations, never a crash.
- **Cross-plane identity:** legacy canonical paths, SAF document ids
  (normalised to absolute paths when the volume root is known), and
  MediaStore URIs (via the active index's path→URI map) are claimed in one
  per-scan [`WalkIdentityRegistry`] — the same underlying item found
  through two planes is published once; later finds count as
  `identityDuplicatesSuppressed`.

## 4. Validation pipeline (per file)

1. Size prefilter (32 B – 256 MiB; outside counts `invalidOrInaccessible`).
2. **Magic sniff** of the first ≤64 KiB through `ImageHeaderParser` —
   extensionless/renamed files are judged purely on bytes; no header, no
   further work.
3. Full Phase 2 content validation (streaming SHA-256 + structural parse +
   sampled decode probe) over the real bytes via the file/SAF opener.
   Formats are exactly JPEG/PNG/WebP/GIF/HEIF/AVIF. Nothing is upscaled,
   regenerated or substituted.
4. Relevance filter (FR-11): ≥480 px never filtered; ≤256 px with an
   asset signal (icon/sticker/emoji/avatar/logo/sprite/drawable in name
   or path) filtered; strong signals also filter below 480 px. The
   thumbnail-store source uses the signal-only variant (its artifacts are
   small by definition).
5. Active-media exclusion and the publication gate (below).
6. Identity claim, then emit with measured width/height/size/SHA-256,
   `previewAvailable = true` (real bytes are previewable), and
   `restorationEligibility = INELIGIBLE` — no restore action is offered
   for walk-surfaced copies until the Phase 8 general copy handler exists.

## 5. Evidence and publication rules

Pure gate: `WalkPublicationLogic.decide` (JVM-tested).

- File **is** active gallery media (canonical path in the active index) or
  **byte-matches** an active photo (bounded same-size SHA-256, ≤3 rows per
  candidate, ≤100 checks per source): **excluded**, counted
  `activeMediaExcluded`. Absolute for all walk sources.
- Asset-like tiny images: **filtered** (`filteredIrrelevantCount`).
- Thumbnail store: publishes E4 unless tied to a still-active original
  (same display name + active dimensions dominating a ≤512 px thumbnail),
  which is excluded as active media.
- Hidden/cache sources: cache/thumbnail provenance → E4; hidden/temp/
  `.nomedia`/extensionless provenance → E3. **Ordinary visible files in
  ordinary locations publish only when the active index demonstrably
  covers their volume** (its `_DATA` paths were indexed); without proven
  coverage they are rejected as ordinary (`rejectedOrdinaryPhotos`)
  rather than risk mislabelling an existing gallery photo. This is the
  zero-misleading guarantee under scoped storage, where `_DATA` may be
  unavailable and the index cannot prove non-membership.
- E1 trash evidence is never touched by this gate: the coordinator's
  classifier keeps `VERIFIED_DELETED` with
  `IDENTICAL_ACTIVE_COPY_EXISTS` semantics exactly as locked, and now
  receives the shared active index (paths + URIs) instead of empty sets,
  so its backstop can also demote E3 walk candidates whose locator is
  active media.

Domain assignment (architecture §5) is now a single authority,
`WalkDomainClassifier`, shared by the trash source and all walk sources:
cache/thumbnail signals win over screenshots; screenshots win over
generic gallery; downloads/documents and messaging roots precede the
generic gallery rule; removable-volume residue → SD Card/Other;
everything else → Unknown. Domain, evidence tier, category and discovery
source remain independent fields.

## 6. Active-media index and identity (FR-21 preserved)

`SharedActiveMediaIndex` builds once per scan (invalidated by the
coordinator at scan start, lazily built under lock by the first consumer):
active content URIs, canonical `_DATA` paths where the platform exposes
them, path→URI map, size buckets and name/dimension facts, row-capped at
100 000. Per-volume indexing failures leave that volume *uncovered*
(degrading publication per §5) instead of failing the scan.

Identity is item-based, never hash-based: distinct files with identical
bytes keep separate candidate ids (`e3h:`/`e4t:`/`e3c:` + SHA-256 of the
identity material), both publish, and share the presentation group key
`sha256:<hash>` with `identicalContentExtraCopies` accounting — FR-21
unchanged. Only rediscovery of the *same item* is suppressed, counted as
`identityDuplicatesSuppressed`.

## 7. Android compatibility (honest expectations)

- **API 24–28:** legacy grant gives raw traversal; hidden/thumbnail walks
  are the real Phase 3 coverage (this is also where T-03 survivor recovery
  lives, since MediaStore trash does not exist there). `_DATA` indexing is
  expected to work.
- **API 29–32:** capability plane may evaluate AVAILABLE, but scoped
  storage (target SDK 36) restricts raw paths; every seed is probe-read,
  so unreadable locations surface as `locations_inaccessible`/`partial`
  rather than fake coverage. SAF walks work wherever the user grants.
- **API 33+:** legacy plane evaluates INACCESSIBLE (no raw traversal with
  media permissions); file-walk coverage is SAF-granted trees only, and
  E1 trash remains the primary engine. Selected-photos access limits the
  active index (and E1) accordingly — reported, not hidden.
- All size/depth/entry budgets are explicit; hitting one stops the walk
  with `walk_budget_reached` on the source outcome and keeps everything
  already published. Nothing is silently truncated.

## 8. Presentation

Unchanged charcoal/emerald/champagne-gold UI; genuine bounded previews now
also open `FILE_PATH` locators (preview generator gained a filesystem
opener for that locator kind; media/SAF locators unchanged).

- Badges: `Confirmed in Trash` (E1), `Copy found` (E3),
  `Thumbnail copy` (E4 at thumbnail size) vs `Cache copy` (E4 at full
  measured size) — a thumbnail is never presented at original quality.
- Details sheet is evidence-tier aware: E3 states the copy "was not
  confirmed as deleted"; E4 states it is a reduced-size copy when it is
  one. The exact E1 wording is preserved.
- No selection/restore affordance for walk candidates (ineligible).
- Empty-result wording distinguishes trash-only scans from scans where
  walks ran ("…and no surviving or thumbnail copies were found in
  accessible storage").
- Diagnostics: per-source walk counters appended to outcome lines; eight
  aggregate rows (surviving validated, thumbnail artifacts, hidden/temp
  artifacts, identity duplicates suppressed, active media excluded,
  irrelevant filtered, locations inaccessible, directories inspected)
  appear whenever a walk ran. The stale "until Phase 2+ adds engines"
  text is corrected.

## 9. Bridge contract v4 and two inherited defects fixed

Additive Pigeon bump 3 → 4 (both sides regenerated together):
`SourceOutcomeDto`, `DiagnosticsDto`, `ScanTerminatedDto` gain the eight
walk counters; Dart domain models mirror and map them exhaustively.

Two pre-existing defects found by source inspection during Phase 3 and
fixed minimally:

1. Kotlin `ScanTerminatedEvent` had lost its eight Phase 2 counter fields
   in the Phase 3A rename while the coordinator and DTO mapper still
   referenced them — the Phase 3A source as committed would not compile.
   Fields restored (with Phase 3 walk counters added).
2. `RecoveryBridge.RECOVERY_CONTRACT_VERSION_DTO` was a stale constant
   `1L` that would have rejected every modern `startScan`. It now binds
   to the generated schema constant (`recoveryContractVersion`), with a
   unit test pinning the equality so it cannot drift again.

## 10. Modified and new files

New Kotlin (engine `sources/`): `WalkLogic.kt` (pure gates/classifiers),
`ActiveMediaIndex.kt`, `WalkIdentityRegistry.kt`, `FileWalkEngine.kt`
(traversal, pipeline, volume roots), `WalkSources.kt` (3 sources).
New Kotlin tests: `WalkLogicTest.kt`, `WalkSubstrateTest.kt`,
`LegacyTreeWalkerTest.kt`, `WalkFileProcessorTest.kt`; additions to
`RecoveryCoordinatorTest.kt` (counter aggregation, classifier backstop,
scan-start hook, consecutive-scan isolation).

Modified Kotlin: `RecoveryEngine.kt` (wiring), `RecoveryCoordinator.kt`
(context provider + scan-start hook + counter aggregation),
`MediaStoreTrashSource.kt` (domain delegation to the single authority),
`model/RecoveryEvent.kt`, `model/CapabilitySnapshot.kt` (contract v4),
`bridge/DtoMapper.kt`, `bridge/RecoveryBridge.kt`,
`bridge/RecoveryApi.g.kt` (regenerated), `preview/CandidatePreviewGenerator.kt`
(FILE_PATH opener). Schema regenerated:
`pigeons/recovery_api.dart`, `lib/bridge/recovery_api.g.dart`.

Modified Dart: `lib/domain/recovery_models.dart` (v4 counters),
`lib/features/recovery/recovery_screen.dart`, `lib/features/diagnostics/diagnostics_screen.dart`.
Tests updated for v4 fixtures/DTOs; new UI tests in
`test/ui/app_screens_test.dart` (E3 honesty, E4 badges, empty-result
wording, diagnostics walk rows) and mapping assertions in
`test/domain/recovery_models_test.dart`.

Docs: `docs/DEVELOPMENT_ROADMAP.md` Phase 3 annotation; this report.

## 11. Tests prepared (none executed)

Kotlin: domain precedence matrix incl. cache-over-screenshot; location
kinds; relevance matrix; publication-gate matrix (active exclusion,
coverage-gated ordinary files, E4 provenance, thumbnail ties); identity
registry (atomic multi-key claims, FR-21 distinct-identity, session
reset); temp-tree walks (hidden/extensionless/`.nomedia` discovery,
symlink-cycle termination, depth/entry budgets, restored-output denial,
`Android/data` pruning, cancellation, shared-state re-walk); processor
pipeline over real bytes (sniff-before-validate, coverage gate, active
path/hash exclusion, icon filtering, corruption, oversize, identity
suppression vs identical-content retention, E4 measured-size honesty);
coordinator aggregation/backstop/consecutive scans; bridge version pin.
Dart: v4 DTO→domain counter mapping (outcome, terminated, diagnostics),
E3/E4 presentation honesty, diagnostics walk rows, empty-result wording.

All Phase 1/2/3A tests are preserved (only version pins and DTO fixture
fields moved to v4). **None have been executed.** Representative pending
owner checks: E-03 synthetic gauntlet (active ×50, survivor, thumbnail-only,
icons/stickers, extensionless, `.nomedia` holds), E-04 revocation mid-scan
→ Partial, E-07 volume ejection, E-09 large-corpus budgets.

## 12. Known limitations

- Raw-path walking is probe-gated: on API 29+ with target SDK 36 most
  legacy seeds will honestly report inaccessible; genuine modern coverage
  is SAF-granted trees plus whatever an OEM still exposes readably.
- The active index depends on `_DATA` availability; where absent,
  ordinary-location publication is deliberately suppressed (only
  non-ordinary provenance publishes) — coverage is narrower, never wrong.
- Thumbnail-to-active ties use name + dimension evidence only; a renamed
  thumbnail of an active photo may still publish as E4 (its label is
  truthful: a thumbnail copy — deletion is never claimed).
- Hash-vs-active comparison is budget-bounded (100/source); exhausting it
  leaves relationships unknown rather than guessed.
- Live (mid-scan) diagnostics walk totals land at termination, like the
  Phase 2 counters before them.
- No restore action for E3/E4 candidates (Phase 8 handler); previews are
  genuine decodes of candidate bytes only.

## 13. Verification state

**DEFERRED — RESERVED FOR PROJECT OWNER.** Consolidated execution
verification follows Phases 3A → 3 → 4 → 4A → 5 → 5A. Until then: no
builds, no test executions, no emulator or device claims. Phase 3 stops
here; Phase 4 (carving, incl. EXIF embedded-thumbnail extraction) does not
begin without owner authorisation. This phase is committed locally as a
separate commit on top of `a27a2ef`; the exact hash is reported in the
handover message, and nothing was pushed.
