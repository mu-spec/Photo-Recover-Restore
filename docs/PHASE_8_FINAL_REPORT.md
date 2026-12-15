# Phase 8 Final Report — Production-Grade Universal File Restoration Engine

**Status:** Implemented at source level from Phase 7 commit
`9a42ad061236dff2f2f6200c261d218fed130c52`. Local Phase 8 commit created
separately; not pushed. **No execution verification performed** (workflow
v1.4: compile, tests, builds, emulator/device runs all deferred to the
final consolidated verification pass). Nothing below claims a build or
test succeeded.

## 1. One authoritative restoration coordinator

`UniversalRestorationCoordinator` (`engine/restore/UniversalRestorationCoordinator.kt`)
now backs `RecoveryEngine.restorationService` and the bridge
`restoreCandidates` entry. Every restoration flows through it: immutable
selected-id snapshot (deduped, order preserved), per-candidate
session/store lookup, eligibility revalidation, handler routing,
serialized consent (inside the delegated trash pipeline), bounded copy
concurrency (semaphore, default 2), duplicate protection, cancellation,
and single-owner outcome accounting. The proven Phase 2/3A/4A
`MediaStoreTrashRestorationService` is retained unchanged as the
delegated MEDIASTORE_TRASH handler — no parallel trash implementation
was created.

## 2. Handler registry

`RestorationHandlerRegistry` (`engine/restore/RestorationHandlers.kt`)
routes by exact evidence tier, locator shape, validated format,
authorization state and platform level — never category alone:

| Kind | Meaning | Method label on success |
|---|---|---|
| `MEDIASTORE_TRASH` | Verified E1 MediaStore trash (API 30+) | `ORIGINAL_LOCATION` |
| `SURVIVING_COPY` | Readable surviving file (E3/E2, file/MediaStore) | `RECOVERED_COPY` |
| `SAF_COPY` | Authorized SAF document copy | `RECOVERED_COPY` |
| `THUMBNAIL_COPY` | E4 thumbnail-size artifact | `THUMBNAIL_COPY` |
| `CACHE_COPY` | E4 cache-class artifact | `CACHE_COPY` |
| `EMBEDDED_EXTRACTION` | Exact validated byte-range from host | `EMBEDDED_EXTRACTION` |
| `DOCUMENT_TRASH_COPY` | Files-trash document/archive, copy only | `RECOVERED_COPY` |

No genuine handler ⇒ `RESTORATION_UNAVAILABLE`, honestly ineligible.

## 3. MediaStore trash (handler A)

Unchanged pipeline, now reached only through the coordinator: fresh
`IS_TRASHED = 1` + category revalidation, T-34 hash anchor (scan hash or
full pre-consent restore-time hash), chunked serialized system consent
(`createTrashRequest(..., false)`, ≤1000 URIs/category), post-consent
state + hash verification. Consent approval alone is never success;
each selected candidate restores its exact row only — never a
byte-identical substitute, never a content group.

## 4. Document/archive Files trash (handler E)

Discovery never implies un-trash: `mediastore_trash_documents`
candidates route exclusively to `DOCUMENT_TRASH_COPY` — a separately
labelled recovered copy, only when the bytes are legitimately readable
through the resolver (proven again at restore time). Original-location
restoration is never claimed for these. No private APIs or permission
bypasses.

## 5. Surviving-file and SAF copies (handlers B/C)

`VerifiedCopyRestorer` streams exact source bytes to a safe destination
without modifying/deleting the source; no recompression/conversion;
output verified against the exact source stream (see §7).

## 6. Cache/thumbnail copies

E4 artifacts copy at their true measured size/format with
`THUMBNAIL_COPY`/`CACHE_COPY` labels derived from measured quality —
never upscaled, never presented as full-quality originals.

## 7. Embedded artifacts (handler D)

Exact host locator + offset + length + validated format + verified
range SHA-256. Before any output exists, the range is re-hashed from
the live host and must match the validated hash (host/range drift ⇒
`SOURCE_CHANGED`, nothing created). Extraction streams only the
validated range (never the whole host, never neighbour bytes), then
length + SHA-256 + structure are verified on the independently re-read
destination. Independent artifacts at different offsets stay
independent (distinct candidate ids, Phase 7 identity rules intact).

## 8. Category/format coverage matrix

"Implemented" = genuine handler + validator exists (Phases 3A–6 supply
validators; Phase 8 supplies restoration). Formats without a genuine
validator/handler stay honestly unsupported.

| Category | Formats | Trash un-trash (A) | Copy handler (B/C/E) | Embedded (D) | Status |
|---|---|---|---|---|---|
| Photos | JPEG, PNG, WebP, GIF, HEIF/HEIC, AVIF | ✅ API 30+ | ✅ | ✅ (carved incl. EXIF thumbs) | Implemented |
| Videos | MP4, MOV, MKV, AVI, WebM, 3GP | ✅ API 30+ | ✅ | ❌ no video carving source exists | Implemented (trash/copy); embedded **unsupported** |
| Audio | MP3, WAV, AAC, M4A, FLAC, Ogg, AMR, AWB | ✅ API 30+ | ✅ | ❌ no audio carving source exists | Implemented (trash/copy); embedded **unsupported** |
| Documents | PDF, DOC, DOCX, XLS, XLSX, PPT, PPTX, TXT, CSV, RTF, ODT, ODS, ODP | ❌ (never claimed) | ✅ incl. Files-trash copy-recovery | n/a (no document carving) | Implemented (copy) |
| Archives | ZIP / ZIP64 | ❌ (never claimed) | ✅ incl. Files-trash copy-recovery | n/a | Implemented (copy) |
| Archives | RAR, 7Z | ❌ | ❌ handler refuses (`hasValidatedFormat` excludes RAR/SEVEN_ZIP) | ❌ | **Unsupported — honest** |
| Other/generic | UNKNOWN/OTHER | ❌ | ❌ | ❌ | **Unsupported — honest** |
| Encrypted (any) | PDF `/Encrypt`, encrypted ZIP, … | ❌ gate rejects VALID+encrypted; coordinator refuses | ❌ | ❌ | **Ineligible — honest** |

MediaStore trash below API 30 has no genuine handler ⇒ ineligible
(registry returns null; coordinator reports `RESTORATION_UNAVAILABLE`).
Embedded carving is genuine **image** carving only
(`binary_artifact_carving_images`: JPEG/PNG/WebP/GIF/HEIF/AVIF segments
and EXIF thumbnails); earlier wording implying carved video/audio
segments was incorrect and is superseded by the corrections addendum
below. The walk-plane BMFF/EBML lane fallback validates *surviving*
video/audio files — it is not carving. `E2_OEM_BIN` evidence has no
implemented establishing source and remains unavailable (the gate
rejects E2 claims); the handler registry's E2 shape is inert until a
genuine authorized source exists.

## 9. Destinations

`MediaStoreRestoreDestinationWriter` (`engine/restore/RestoreDestinations.kt`):
API 29+ inserts pending (`IS_PENDING=1`) into the owning collection at
category paths — `Pictures/File Recovery/`, `Movies/File Recovery/`,
`Music/File Recovery/`, `Documents/File Recovery/`,
`Documents/File Recovery/Archives/` — publishes only after independent
re-read verification. API 24–28 uses `createNewFile()` (atomic claim)
in public category dirs + media scan on publish (legacy write
permission is `maxSdkVersion=28` only, pre-existing). No
`MANAGE_EXTERNAL_STORAGE`, no all-files access. The ACTUAL destination
locator is reported per item (`destinationUri`, shown in UI as the
saved file name). Original-location un-trash is reported separately
(`ORIGINAL_LOCATION`) and never conflated with copies.

## 10. Safe deterministic naming

`RestoreFileNaming`: preserves a trustworthy original base name
(last path segment, extension stripped), sanitizes separators/control
characters/illegal chars, strips trailing dots/spaces, rejects Windows
reserved names, caps length at 100 chars, and always forces the
extension from the VALIDATED format. Fallback names are
`recovered_<category>_<format>_<stable-id>`. Collision safety comes
from the creation claim itself (provider insert with ` (n)` retry /
`createNewFile` loop) — never existence-check-then-write. User files
are never overwritten.

## 11. Exact byte integrity

Every copy: bounded streaming (128 KiB buffer, never whole-file in
memory) with simultaneous source SHA-256 + length; expected-length and
scan-hash equality checked; destination independently re-opened and
re-hashed (length + SHA-256 must match the source stream); category
validator re-check on the destination when one exists. A pre-write
buffer hash is never reported as destination verification. Failure ⇒
not restored, owned output deleted, `INTEGRITY_VERIFICATION_FAILED` /
`SOURCE_CHANGED` reported truthfully.

## 12. Deferred hashing (T-34)

Candidates without a scan-time hash are anchored by the restoration-time
source stream hash; destination re-read must match it. Trash items keep
the full pre-consent anchor + post-consent re-verify (unchanged). No
scan-time fingerprint is invented; restoration-time identity is
distinguishable from verified discovery hashes via candidate state.

## 13. Stale-candidate protection

Coordinator revalidates session-scoped store presence, VALID status,
eligibility, encryption, and handler shape per item; the copy engine
re-proves bytes (scan hash/size equality, embedded range hash) against
live sources. Same-name/different-bytes fails as `SOURCE_CHANGED`.
Timestamps are never used as identity proof.

## 14. Transaction states & cleanup

`RestorationStage` (Preparing → Awaiting authorization → Verifying
source → Copying → Verifying destination → Publishing → Completed /
Failed / Cancelled) tracked live per candidate and terminally reported
per item. Partial outputs are deleted (owned outputs only; cleanup
failures counted), never presented as success. If un-trash succeeds but
post-verification fails, the trash state and verification failure are
reported separately by the existing pipeline without claiming rollback.

## 15. Storage failures per item

Free-space pre-check (`INSUFFICIENT_SPACE`), destination creation
failure (`DESTINATION_UNAVAILABLE`), permission
(`PERMISSION_DENIED`), unmount/provider errors mapped per item —
unrelated items in the same batch continue.

## 16. Batch restoration

Immutable id snapshot; handler partitioning; serialized consent for
trash (existing mutex/chunking); bounded copy concurrency (2);
duplicate-concurrent protection via the restored-outcome ledger;
partial success preserved; restored/failed/skipped/cancelled reported
accurately (skipped/cancelled never counted restored).

## 17. Duplicate protection & CandidateReconciler

Only exact independent candidate ids are targets; content groups are
never targets; identical deleted files restore independently. Repeat
requests return the established ledger outcome (same destination) and
create no duplicate copy; deliberate copy-again remains an explicit
future action, not a silent retry.

## 18. Cancellation & lifecycle

Cancellation is honored before writing, between stream chunks
(`ensureActive`), during verification and while awaiting consent
(existing cancellable continuation). Owned partial outputs are deleted
on cancel; committed system un-trash operations are distinguished from
cancellable copy work; outcomes already finalized are preserved. No
activity reference is retained by the coordinator (consent launcher
keeps its existing weak provider pattern).

## 19. Backup provenance correction (§23)

`WalkPublicationLogic.decide` now additionally requires
`backupStructureProven`: a recognized backup index/manifest sibling
(`WalkDomainClassifier.isRecognizedBackupManifest` — narrow name set)
in the same legitimately readable directory, computed boundly by
`FileWalkEngine.hasBackupManifestSibling` (per-directory cached,
fail-closed). Folder naming + complete index coverage + verified
non-active hash alone no longer publish a backup artifact. Residual
risk is documented: a hostile user folder could plant a manifest-named
sibling — the compound rule still caps such files at E3 possible
surviving copy, never VERIFIED_DELETED.

## 20. Eligibility integration (§24)

`PublicationGate` v2 now computes handler-bound eligibility on both
paths: un-trash eligibility unchanged (VERIFIED_DELETED + E1 +
registered handler source); copy/embedded eligibility opens when
`PublicationContext.copyRestorationAvailable` is true (production
engine passes true; legacy harnesses default false, preserving Phase
6/7 test behaviour) and the registry has a genuine copy handler.
Recovery class and evidence tier are never altered by copy
eligibility — surviving/cache/thumbnail/embedded artifacts never
become VERIFIED_DELETED. Preview availability plays no role either way.

## 21. UI (§25)

Existing premium design preserved; functional restoration only.
Restore selected / restore listed eligible / per-candidate restore
already existed and now cover copy-eligible candidates. Added:
indeterminate restore progress, batch summary line
(restored/failed/skipped/cancelled), method-honest outcome wording
(original location vs recovered copy vs thumbnail vs cache vs
embedded), actual saved-file name, Open action (§22), and Phase 8
failure wording. Technical counters live in Engineering Diagnostics.

## 22. Recovered-file access (§26)

New bridge method `openExternalFile(locator)`: user-initiated
`ACTION_VIEW` with a single-intent read grant for content-URI
destinations (API 29+ copies and original-location items); returns
false honestly when no activity/viewer exists (UI shows "No app
available to open this file"). Legacy plain-path destinations open via
the Files app from their reported public folder (documented, honest).
Nothing auto-executes; no persistent grants; no unrestricted exposure.

## 23. Diagnostics (§27)

`RestoreOutcomeCounters` extended (single-owner recording; trash items
counted by the trash pipeline, coordinator-finalized items counted
once here): verified, failed, copies_verified, integrity_failures,
stale_candidates, permission_denials, storage_failures, cancelled,
skipped, bytes_copied, bytes_verified, cleanup_failures — exposed as
`DiagnosticsDto.restoreOutcomeCounts` / `ScanTerminatedDto` equivalent
(contract v11) and rendered in Engineering Diagnostics. Bridge changed
only where essential (item method/stage/bytes + outcomes map + one
method); both Pigeon bindings regenerated, never hand-edited.

## 24. Performance & security (§28–§29)

Bounded streaming everywhere; no whole-file loads; bounded copy
concurrency; no repeated full hashing beyond the required embedded
pre-verify + destination re-read; no global locks during I/O (trash
mutex retained only around consent/verify as before); fully offline;
recovered names treated as untrusted (sanitized); archives never
auto-extracted; scripts/macros never executed.

## 25. Regression tests (§30) — prepared, NOT executed

New: `VerifiedCopyRestorationTest` (byte-identity, source-changed,
length mismatch, destination corruption, insufficient space, deferred
hash, embedded exact-range + host-changed, cancellation cleanup,
naming, paths), `UniversalRestorationCoordinatorTest` (routing,
original vs copy labelling, Files-trash copy-only, mixed-batch partial
success/order, ledger duplicate protection, RAR honesty, API<30 trash,
embedded via coordinator), `RestorationHandlerRegistryTest` (handler
matrix, unsupported shapes, gate copy eligibility on/off, encrypted
rejection, embedded class preservation), `phase8_v11_models_test.dart`
(method/stage/bytes mapping, cancelled counting, failure mapping,
outcomes map). Pre-existing suites updated where Phase 8 semantics
changed (contract v11 literals, DTO constructions, §23 backup tests,
fake RecoveryHosts). All earlier tests preserved.

## 26. Source-level integration audit (§31)

Performed by inspection (execution deferred): enum/mapper exhaustiveness
(Kotlin domain ↔ bridge ↔ Dart domain for RestorationStatus incl.
CANCELLED and the four new FailureReasons), generated-name verification
in regenerated bindings, brace/paren balance on all new files, import
sanity (removed a bad `java.security.SecurityException` import —
`SecurityException` is `java.lang`), handler-matrix vs gate wiring,
counter single-ownership review, DTO construction sweep in tests
(Dart + Kotlin), no `MANAGE_EXTERNAL_STORAGE` or permission changes
(manifest untouched), no new dependencies.

## 27. Known limitations & deferred verification

- Compile/test/build/device verification outstanding (workflow v1.4).
- Legacy (API 24–28) destinations are plain paths: in-app Open returns
  false honestly; Files-app access is the documented path.
- Free-space pre-check uses the primary volume (best effort; write
  failures remain authoritative per item).
- Embedded extraction reads the range twice (pre-verify + extract) by
  spec design.
- Process-death mid-copy leaves a pending MediaStore item or orphan
  legacy file owned by the app; reconciliation sweep on next launch is
  future hardening (noted, not claimed).
- §26 share/location actions beyond Open remain future work.

## Files changed (Phase 8)

New: `engine/restore/RestorationHandlers.kt`,
`engine/restore/VerifiedCopyRestoration.kt`,
`engine/restore/RestoreDestinations.kt`,
`engine/restore/UniversalRestorationCoordinator.kt`, tests
(`VerifiedCopyRestorationTest`, `UniversalRestorationCoordinatorTest`,
`RestorationHandlerRegistryTest`, `phase8_v11_models_test.dart`), this
report.
Modified: `Enums.kt`, `RestorationContracts.kt`, `PublicationGate.kt`,
`RecoveryCoordinator.kt`, `RecoveryEvent.kt`, `RecoveryEngine.kt`,
`DtoMapper.kt`, `RecoveryBridge.kt`, `WalkLogic.kt`, `FileWalkEngine.kt`,
`CapabilitySnapshot.kt` (contract 10→11), `pigeons/recovery_api.dart` +
regenerated bindings, Dart models/controller/screen/diagnostics/tests.


---

# Addendum — Phase 8 Final Restoration Integrity and Safety Corrections

Supersedes the §8 embedded video/audio claims above and closes the
permanent-limitation items 1–10 of the conditional acceptance. Bridge
remains contract v11 (additive host methods only; DTO shapes unchanged).

## C1. Durable transaction journal + startup reconciliation (§1)

`RestoreTransactionJournal` (app-private JSON-lines, atomic rewrite,
bounded 1000 records / 200 terminal retained, non-terminal always kept)
records txn/candidate/method/destination/staging/state/lengths/hash
BEFORE destination creation. Destinations are created under a
deterministic per-transaction staging name journaled in advance, so the
allocation-crash window is covered. Legacy writes stage in
`<File Recovery>/.staging/` and publish by `createNewFile` claim +
atomic move — partials never appear under final names. `TransactionReconciler`
runs at engine startup: PREPARED/WRITING owned outputs are deleted,
VERIFIED outputs are re-hashed and published (never deleted when valid),
PUBLISHED outputs are preserved/completed, failures retain records for
later retry. Only journal-owned locators are ever acted on.

## C2. Atomic in-flight reservation (§2)

Coordinator claims each candidate id (`putIfAbsent`) BEFORE any work;
simultaneous duplicates await the existing reservation outcome outside
any lock and never create a second output. Different ids and identical
hashes remain independent. Reservations always complete/release
(success, failure, cancellation); the ledger governs later repeats.

## C3. Deferred-hash freshness (§3)

Scan-hash equality remains mandatory when a discovery hash exists.
Deferred candidates now require an independent anchor: pre-copy content
validation (when a validator exists), stat-only freshness probe
snapshots before/after streaming (drift ⇒ SOURCE_CHANGED), expected
length, and the complete streamed SHA-256 matched against the re-read
destination. No scan-time equality is claimed without a discovery hash;
anchor-less deferred candidates fail safely. No extra full reads added
(probe is stat/query-only).

## C4. Destination compatibility + confirmed publication (§4)

Collections/paths corrected per category (Photos→Pictures, Videos→
Movies, Audio→Music in-region buckets; Documents/Archives→Downloads
`Download/File Recovery[/Archives]` on API 29+ because the Downloads
collection accepts only Download/… paths; legacy uses public Documents).
Pending staging, independent verification, collision-safe claims and
actual final locator are preserved; `publish()` must return a confirmed
final locator or the item fails DESTINATION_UNAVAILABLE with owned
cleanup. Publication success is journaled before COMPLETED is reported.

## C5. Backup provenance (§5)

Filename-only manifest checks replaced by bounded inspection
(`BackupManifestValidator`, ≤1 MiB/≤5000 lines): the manifest must
record the candidate by exact delimited name, size-consistent where
sizes are recorded, proven by exact name+size entry or an index-like
manifest (≥3 file entries). Empty/arbitrary/binary/unrelated/prose
manifests fail closed; ordinary-file exclusion unchanged.

## C6. Secure open/share (§6)

`openExternalFile` now rejects anything that does not exactly match a
successful restoration (ledger) or COMPLETED journal record — the
bridge is not an open proxy. Validated MIME, single-intent temporary
read grants, user-initiated only. Added `shareRestoredFile` (same
authorization, ACTION_SEND chooser). Legacy plain paths keep the honest
Files-app fallback (no broad FileProvider exposure).

## C7. Reachable cancellation (§7)

Engine-hosted restore job + bridge `cancelRestoration()` + in-app
Cancel action. Cancellation cleans owned in-flight outputs, preserves
finalized successes, and — for un-trash — re-reads IS_TRASHED to report
the ACTUAL final state (restored-in-place vs still-trashed) without
claiming rollback of irreversible system operations.

## C8. Coverage corrections (§8)

Embedded support is images only (see corrected §8). E2_OEM_BIN remains
unavailable — no implemented source establishes it.

## C9. Regression coverage (§9)

Added: `RestoreTransactionJournalTest` (codec, interrupted-state matrix,
cleanup/preserve/retain, access resolution), `BackupManifestValidatorTest`,
coordinator simultaneous-duplicate + cancellation-preservation tests,
engine deferred-drift / no-anchor / publish-failure / journal-ordering
tests. All prepared under workflow v1.4 — none executed.

## C10. Residual limitations (honest)

Legacy in-app Open/Share unavailable by design (Files-app fallback);
pending MediaStore staging items from a killed process are reconciled
at next engine startup (bounded window); journal file-write failures
degrade to in-memory authority for that process; backup manifests in
formats outside the bounded line/JSON-entry shapes fail closed
(excluded, never inflated).
