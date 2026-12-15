# Phase 6 Final Report — Advanced Anti-Fake Recovery and Content Integrity Validation

**Status:** implemented at source level. **Execution-based verification DEFERRED** (owner workflow v1.4): no analysis, tests, builds, emulators, device runs or benchmarks were executed by the agent. Every prepared test below is labelled NOT EXECUTED until the owner runs it at the final consolidated verification. Nothing in this report claims deferred verification passed.

## 1. Exact base commit

`6d3ef5b3249d5d27e7757f00178beef66f04b2c6` — "Milestone 1 Kotlin compilation corrections: fix 62 release-compile errors at source level" (local, unpushed; preserved intact per owner brief §1 — no reset, no overwrite).

## 2. Exact Phase 6 commit

Recorded at commit time in the repository log (separate commit on top of `6d3ef5b`; see `git log -1`). Local only — push blocked (see §15).

## 3. Implemented validation architecture

Existing engines from Phases 1–5A are preserved unchanged in behaviour (MediaStore trash E1, conditional Files-trash, walks E3/E4 with provenance rules, embedded carving, messaging/backup/SD/SAF lanes, deferred T-34 hashing, genuine previews, existing restore handlers). Phase 6 adds one authoritative layer on top and strengthens three validators:

- **`PublicationGate`** (new, `engine/coordinator/PublicationGate.kt`): pure field-logic verdict (`Accepted` possibly demoted / `Rejected(reason)`) over already-produced validation evidence. No I/O, no re-hashing, no re-decoding (§4 — trustworthy evidence is never recomputed).
- **Structured gate outcomes** (§16): `PublicationRejection` { STALE_CANDIDATE, INVALID_STRUCTURE, DECODE_FAILED, TRUNCATED, UNSUPPORTED_FORMAT, INACCESSIBLE, EXISTING_MEDIA, INSUFFICIENT_PROVENANCE }, reusing the existing `ValidationStatus`/`FailureReason` vocabulary.
- **Bridge v9 counters** (§17): `publicationGateRejections`, `insufficientProvenanceRejections`, `staleCandidateRejections` on source outcomes, diagnostics and termination events (see §12).

## 4. Publication-gate integration

Single choke point: `RecoveryCoordinator.runSource` emit lambda, after `InvariantCandidateValidator` and `ConservativeCandidateClassifier`, **before** `CandidateStore.add` and before any `CandidateBatchEvent` delivery. Verified by audit: `candidateStore.add` has exactly one production call site. Gate rules, in order:

1. **Freshness anchor (§14):** candidate `sessionId` must equal the active session — foreign-session evidence is `STALE_CANDIDATE`.
2. **Validation outcome (§16):** VALID passes; DECODE_FAILED / TRUNCATED reject with their own outcomes; INVALID_STRUCTURE rejects (STALE_CANDIDATE/HASH_MISMATCH failures bucket as stale); UNSUPPORTED_FORMAT passes **only** when `encrypted=true` (genuine identified-but-unreadable record); PENDING never publishes.
3. **Recovery class (§5/§7):** EXISTING_MEDIA and INVALID_OR_IRRELEVANT are exclusions, not results — rejected before the store (previously labelled-but-stored).
4. **Accessibility:** non-ACCESSIBLE candidates are not customer-facing results.
5. **Evidence coherence (§5/§6):** VERIFIED_DELETED ⇔ E1/E2 tier; POSSIBLE_SURVIVING_COPY ⇔ E3; CACHED_OR_THUMBNAIL ⇔ E4. Incoherent claims are rejected as INSUFFICIENT_PROVENANCE — never repaired upward. (E2 remains reserved: no current source genuinely establishes OEM-bin evidence, and the gate accepts the tier only with that named evidence.)
6. **Hash coherence (§13):** VERIFIED ⇒ complete SHA-256 present; DEFERRED ⇒ no stored fingerprint (a partial masquerade is refused); MISMATCH ⇒ stale. Embedded candidates additionally require exact-range VERIFIED hash (§12).
7. **Format identity (§8–§10):** a stated MIME type must equal the canonical MIME of the *validated* format — never filename/extension/provider invention.
8. **Measured size:** zero/negative sizes reject.

**Demotions on accept (never upgrades):** restoration eligibility is stripped unless E1/E2 + VERIFIED_DELETED (surviving copies, thumbnails, embedded carvings and conditional Files-trash items carry no established restore handler until one genuinely exists — §18 honesty); `exactDuplicateGroupId` is stripped unless the hash state is VERIFIED (§13 grouping rule).

Gate refusals are counted per emitting source on its `SourceOutcome` and aggregated into session diagnostics; sources keep counting their own pre-emission lane rejections, so no event is double-counted (§17).

## 5. Evidence-classification improvements

- Classifier semantics preserved (identical active copy never erases E1/E2 evidence; relationship UNKNOWN stays UNKNOWN). The gate now enforces the same coherence at publication: a source asserting VERIFIED_DELETED on E3 word alone can no longer publish.
- E1 stays strict: `MediaStoreTrashLogic.decidePublication` validates the *actual* IS_TRASHED row value (==1), expiry ordering and content validity, and the T-34 deferred-hash rule (Phase 6 Kotlin-correction commit) — audited, unchanged.
- Conditional Files-trash (`MediaStoreFilesTrashSource`): probe-gated, API 30+, real `IS_TRASHED = 1` selection, candidates E1/VERIFIED_DELETED with eligibility INELIGIBLE — audited, unchanged; still never presented as restorable without a genuine handler.
- E3 provenance (walks): STANDARD ordinary locations reject except the deliberate BACKUP_SHARED provenance exception; messaging-shared ordinary files stay rejected; cache/thumbnail provenance publishes E4 at measured size; thumbnails tied to a still-active original exclude. Audited in `WalkLogic` — already conforms; no change needed.
- Filename/extension/directory-name evidence: no source upgrades evidence from names; embedded items remain labelled embedded artefacts (see §9).

## 6. Category-specific validation improvements

- **Photo (§8):** audited `ImageHeaderParser` + sampled decode (bounds-first, sampled `BitmapFactory`, HEIF/AVIF via `ImageDecoder` listener sampling). No structural weakening; dimensions published only from measured decode/header evidence; thumbnails never presented as full-size (quality class from measured dimensions). No code change required beyond §9 memory work.
- **Video/audio (§9):** audited Phase 4A validators — container/track structure is authoritative (audio-only MP4 rejected by the video lane's track gate and vice versa), sampled frame/audio decode evidence, WAV 16-bit format-tag/channel/block-align widths (corrected in `6d3ef5b`, verified present), deferred hashing preserved. No additional code change required.
- **Document (§10):** PDF page count is now measured by a **complete bounded streaming scan** (`pageCountFromStream`, ≤256 MiB read cap, chunk-overlap safe) returning the maximum written `/Count` beside `/Type/Pages` nodes — replacing head/tail-window inference that could miss the root Pages node or mistake a subtree count for the total. Incomplete/oversized scans honestly report `null`. Whitespace-tolerant token matching (`/Type /Pages` legal form supported). Encryption identification, OOXML/ODF package-part verification, OLE directory reading, text/CSV/RTF honesty unchanged. No macros/scripts are ever executed (validators only read bytes).
- **Archive (§11):** `ZipPackageInfo.entryNamed` now resolves **unique matches only** — duplicated declared parts resolve to nothing and verification fails closed instead of picking a winner among conflicting entries. Central-directory-first strict parsing, CRC/size verification, ZIP64 overflow guards, entry/decompression limits, encryption honesty and no-extraction discovery audited and unchanged. RAR/7Z remain unsupported (honest counters, never presented as recovered).

## 7. Ordinary-file exclusion safeguards

- Walk publication already excludes active-path/active-hash matches absolutely, rejects STANDARD ordinary files without provenance (messaging-shared included), and excludes thumbnails tied to active originals — audited, conforming.
- Classifier backstop retained; the gate now *enforces* it: EXISTING_MEDIA-labelled candidates are refused before the store, so an ordinary gallery file seen through any path cannot reach results even if a source missed it.
- Genuine trashed items are never discarded for identical active content: E1/E2 keep VERIFIED_DELETED with IDENTICAL_ACTIVE_COPY_EXISTS (classifier) and pass the gate; only counting/restoration warnings change. Independent identity (distinct candidateIds) vs identical content (grouping) preserved (FR-21).
- Incomplete/unavailable active index yields relationship UNKNOWN — never proof of deletion (§7); deferred-hash candidates keep UNKNOWN relationship (§13).

## 8. Hash and freshness protections

- Hash states remain strictly distinguished (VERIFIED / DEFERRED / UNVERIFIED / NOT_AVAILABLE / MISMATCH); the gate refuses VERIFIED-without-hash and DEFERRED-with-fingerprint incoherence, and strips exact-content grouping unless VERIFIED (§13). Partial fingerprints are unrepresentable (model requires 64-hex) and now also gate-refused.
- Freshness (§14): session anchor at the gate; restore already revalidates fresh `IS_TRASHED` + category content + hash before consent (audited in `MediaStoreTrashRestoration`); preview already verifies the exact byte range SHA-256/length (audited in `CandidatePreviewGenerator`). Changed/inaccessible candidates fail safely in all three layers. Unavailable timestamps are never treated as proof (`capturedAtEpochMs` is informational only).
- Cross-source deduplication remains Phase 7 (unchanged).

## 9. Memory and security safeguards

- **HEIF/AVIF (§15):** the reviewed 256 MiB ByteBuffer fallback is replaced by preference order: (1) streaming `ImageDecoder.createSource(contentUri, resolver)` for authorized content URIs, (2) streaming `createSource(file)` for file paths, (3) last-resort bounded `ByteBuffer` with the cap cut to **32 MiB**, failing closed beyond it. Arbitrarily large media are never wholly loaded for the streaming paths; the carving lane keeps the bounded route for exact-range embedded bytes.
- PDF page scan streams in 64 KiB chunks with a 256 MiB hard read cap (§6).
- All other validators keep their bounded/head-capture designs; cancellation checks and deterministic cleanup (bitmap recycle, stream close) preserved. No whole-file loading introduced anywhere. Broader performance work recorded for Phase 9.
- Embedded carving (§12) audited: valid host identity, parser-bounded candidate lengths, exact-range validation + hash, sampled decode of the range, preview from the exact range; host bytes never substituted. Unresolved intra-container continuation limits remain recorded for Phase 9 (no behaviour fabricated).

## 10. Prepared regression tests (NOT EXECUTED)

New/extended, all prepared-not-executed per workflow:

- `PublicationGateTest` (new, Kotlin): genuine E3/E1/E4/encrypted/embedded acceptance; eligibility and grouping demotions; stale session, hash-mismatch and MISMATCH states; PENDING/decode/truncated/unsupported/zero-size rejections; EXISTING_MEDIA/INVALID class and inaccessible rejections; evidence-tier incoherence matrix; VERIFIED-without-hash and DEFERRED-with-fingerprint refusals; embedded-without-verified-hash refusal; MIME/format mismatch refusal.
- `RecoveryCoordinatorTest` (updated): VERIFIED_DELETED fixtures now carry genuine E1 tier; the classifier-backstop test now asserts Phase 6 gate semantics (nothing reaches the store; refusal counted on the source outcome) — a stronger assertion, not a weakened one. No tests deleted or skipped.
- `DtoMapperTest` (extended): gate counters map to outcome and diagnostics DTOs (contract v9).
- `DocumentValidationTest` (extended): page count measured over a complete scan (Pages dictionary beyond head/tail windows, exact xref offsets) and honest null when no `/Count` is written.
- `phase6_v9_models_test.dart` (new, Dart): contract version 9, diagnostics and source-outcome gate-counter mapping, zero defaults.
- Existing Dart DTO construction sites updated for the three new required fields (fixtures helper + 5 direct constructions); the media-v6 outcome test now also asserts the mapped gate values. Version assertions in v7/v8 suites updated 8 → 9 (they assert the *current* contract). One latent stale assertion fixed: `DtoMapperTest` asserted contract version 6 against a const already at 8 — now asserts 9.

## 11. Modified production and test files

Production: `PublicationGate.kt` (new), `RecoveryCoordinator.kt`, `RecoveryEvent.kt`, `CapabilitySnapshot.kt` (contract 8→9), `DtoMapper.kt`, `ContentValidation.kt`, `DocumentValidation.kt`, `ArchiveValidation.kt`, `FileWalkEngine.kt`, `pigeons/recovery_api.dart`, generated `RecoveryApi.g.kt` + `recovery_api.g.dart` (regenerated by Pigeon, never hand-edited), `lib/domain/recovery_models.dart`, `lib/features/diagnostics/diagnostics_screen.dart` (gate counters in Engineering Diagnostics only).

Tests: `PublicationGateTest.kt` (new), `RecoveryCoordinatorTest.kt`, `DtoMapperTest.kt`, `DocumentValidationTest.kt`, `test/support/fixtures.dart`, `test/domain/phase6_v9_models_test.dart` (new), `test/domain/media_v6_models_test.dart`, `multi_file_models_test.dart`, `phase5_v7_models_test.dart`, `phase5a_v8_models_test.dart`, `recovery_models_test.dart`, `test/bridge/recovery_service_test.dart`.

Docs: this report, `GLOBAL_DEVELOPMENT_RULES.md` (v1.4), `DEVELOPMENT_ROADMAP.md`, `MILESTONE_1_VERIFICATION_PLAN.md` (checkpoint + ledger L-03/L-04).

## 12. Bridge changes

Contract **v8 → v9**: three `int` counters (`publicationGateRejections`, `insufficientProvenanceRejections`, `staleCandidateRejections`) added to `SourceOutcomeDto`, `ScanTerminatedDto` and `DiagnosticsDto` in the Pigeon schema; both bindings regenerated with `dart run pigeon` (tool-generated diffs only). No other contract surface changed; no existing field semantics altered. Native `RECOVERY_CONTRACT_VERSION` and `recoveryContractVersion` bumped to 9. Dart domain models gain the fields with `0` defaults; diagnostics UI shows them under Engineering Diagnostics (aggregate rows + per-source technical line).

## 13. Known limitations

- **Nothing has been compiled or executed.** Source-level audit only (§20): delimiter-balance comparison vs base (clean), DTO-construction completeness scan (clean), enum-exhaustiveness review, single-publication-path verification, previous-commit marker checks (`documentfile` dependency, `le16`, `[Content_Types].xml`, `seek()` — all present). Residual compile risks are recorded honestly: the `ImageDecoder.createSource(Uri, ContentResolver)` call follows the same API-guard pattern as the pre-existing ByteBuffer call; `validatePdf`'s `head` parameter is now unused inside that function (warning only — no `allWarningsAsErrors` in the build).
- PDF page count requires an uncompressed `/Type/Pages` dictionary with a written `/Count`; compressed-object-stream PDFs and >256 MiB files honestly report null; the maximum-Count rule assumes a well-formed single page tree (root total = maximum), consistent with PDF semantics.
- The gate evaluates candidate fields, not bytes: a source that fabricates *coherent* fields would still need its validators to be wrong — defence rests on the existing genuine validators plus restore/preview revalidation.
- E2 OEM-bin remains reserved vocabulary; no source emits it until genuine authorized evidence exists.
- Diagnostics counters for decode failures/false signatures remain source-lane counters (existing fields); gate outcomes are the three precise v9 counters — invalid-structure refusals at the gate are included in the total without a separate per-reason split (recorded for a possible future contract revision, not invented now).
- Intra-container carving continuation limits and broader performance optimisation remain Phase 9 records.

## 14. Outstanding verification ledger

Unchanged in meaning: L-01 (analyze), L-02 (Flutter suite), L-03 (Kotlin suites incl. new Phase 6 suites), L-04 (APK compile — owner-deferred), L-05 (release/AAB config), L-06 (bridge v9 runtime integration), L-07 (device matrix), L-08 (per-phase device acceptance), L-09 (emulator), L-10 (CI) — all **NOT EXECUTED**, deferred to the final consolidated verification (Phase 15; Phase 10 prepares infrastructure only). No entry moved; deferred is never passed.

## 15. Local and remote synchronization status

Base `6d3ef5b` and this Phase 6 commit are **local only**. Push was not possible: the sandbox holds no GitHub authorization (previous push attempt failed with "could not read Username"; per brief §23 implementation was not interrupted to request credentials). No existing secure authorization is available in this environment, so the accumulated commits are retained locally and the blocker is reported here. Nothing was reset, rebased or overwritten; remote `main` remains at `9cce639` until the owner authorizes/pushes.

## 16. Execution verification deferred — explicit confirmation

Confirmed: **no** Flutter/Dart analysis, Flutter tests, Kotlin tests, Gradle compilation, APK/AAB builds, emulator runs, physical-device testing, CI or benchmarks were executed during Phase 6. The only tool execution was Pigeon code generation from the updated schema (explicitly permitted) and read-only source inspection. All Phase 6 functionality is source-implemented and test-prepared only; compilation success is **not** claimed. Phase 7 has not begun.

---

# Addendum — Phase 6 Final Targeted Integrity Corrections (owner-directed)

The owner conditionally accepted Phase 6 and required the following
targeted integrity corrections before Phase 7. They are implemented
in a separate commit on top of `0059cbc72930f37153dc58360fdc00dc627fef7b`
(see §15 for the correction commit hash, recorded after commit).
Bridge contract remains **v9**; no bridge, dependency, architecture,
or configuration changes were made. Phase 1–5A engines are preserved.

## C1. Source-bound publication authority (gate v2)

`PublicationGate.evaluate` now takes a `PublicationContext`
(session, emitting source, registered source IDs, permitted scan
categories, restoration-handler registry). A candidate publishes only
when: session matches; candidate source == registered emitting
source; category ∈ scan scope (`ScanScope.includes`); E1 only from
`{mediastore_trash, mediastore_trash_documents}`; E2 from nobody;
tier/class coherence; locator-kind coherence (content:// vs `/` vs
host locator); hash coherence (VERIFIED⇒SHA-256, DEFERRED⇒no stored
hash, MISMATCH⇒stale); stated MIME == canonical MIME of validated
format; positive size; VALID⇒(photos: measured dimensions;
UNKNOWN-format: hash or computed evidence). §7 tightening:
VALID+encrypted is rejected outright. Eligibility is handler-bound:
only non-encrypted VERIFIED_DELETED + E1 from a registered handler
source (`{mediastore_trash}`) may stay ELIGIBLE — everything else is
demoted to INELIGIBLE (never upgraded). Coordinator builds the
context from the actual emitting descriptor + request scope.

## C2. Files-trash independent evidence (MediaStoreFilesTrashSource)

`IS_TRASHED` is now projected and each row's own value must be
exactly 1 (`isGenuinelyTrashedValue`) before any content I/O, and
rows expired per DATE_EXPIRES are rejected pre-publication — the
same discipline as `MediaStoreTrashSource`. A provider that cannot
expose the column fails the probe honestly (CONDITIONAL), never
publishes on selection alone. Discovery-only status unchanged
(INELIGIBLE, no restore handler).

## C3. Backup provenance compounding (WalkLogic/FileWalkEngine)

Folder-name evidence alone no longer publishes: the BACKUP_SHARED
publication exception now requires (a) whole-token backup/migration
segment match (`backup`, `backups`, `migration`, `backup<digits>` —
substring-only names like `notbackup` match nothing) AND (b) a
proven-complete active index covering the file's volume
(`index.complete && volumeId ∈ coveredVolumeIds`). Otherwise the
file is an ordinary file and stays rejected. Legitimate backup
recovery is preserved where active-library coverage is proven.

## C4. Honest PDF page counts (DocumentValidation)

The full-scan maximum-`/Count` heuristic is deleted. Page counts are
established only through the file's own cross-reference chain:
last trailer `/Root` → catalog `/Pages` ref → that object's written
`/Count` (latest-revision `/Prev` sections win; object offsets must
land on the object's own `N G obj` header). Xref-stream PDFs, absent
trailers, broken links, or implausible counts report `null`.
Reads are a few bounded ranges — no full-document scan.

## C5. ImageDecoder exact-range isolation

Fixed argument order: `ImageDecoder.createSource(contentResolver,
uri)` (was reversed). API-28 guard and 32 MiB bounded fallback
unchanged; file-path overloads audited correct. Embedded carving
passes `streamingSource = null` explicitly: the segment prober only
ever sees the bounded segment opener, never a whole-host source.

## C6. Mandatory ZIP package parts (DocumentValidation/ArchiveValidation audit)

Every `entryNamed()` consumer audited. Document package validation
now resolves each mandatory part individually (OOXML:
`[Content_Types].xml` + main part; ODF: `mimetype` +
`META-INF/manifest.xml`): missing or duplicated (ambiguous) ⇒
rejected — the `listOfNotNull` silent-omission path is gone.
Optional-manifest CRC verification remains best-effort. Preview
generator already fails closed (metadata-only). `entryNamed` itself
is `singleOrNull` fail-closed; `duplicateNameCount` exposed.

## C7. Encrypted records truthfulness

Encrypted structures are never presented as validated/decoded/
restorable: `DocumentContentValidator.valid()` now emits
UNSUPPORTED_FORMAT (with genuine format identity) whenever
encrypted; Files-trash and walk document lanes publish identified
encrypted records honestly (UNSUPPORTED_FORMAT + encrypted,
restore-ineligible, no content preview); the media-trash source
excludes unreadable encrypted content at its own gate
(REJECT_INVALID_CONTENT); the publication gate additionally rejects
any VALID+encrypted claim from any source.

## C8. Prepared regression tests (NOT EXECUTED)

New/updated: PublicationGateTest (coherent E1 from a walk source,
E2 from every source, source-identity mismatch, unregistered
emitter, scope violation, locator-kind mismatch, dimension-less
VALID photo, hash/format-less VALID, Files-trash handler-less
ineligibility, VALID+encrypted rejection + honest encrypted form);
WalkPhase5Test (token tightening, incomplete-index backup
rejection, complete-index harness default, decision-level §3);
DocumentValidationTest (root-vs-subtree /Count, missing /Root ⇒
null, xref-stream ⇒ null, encrypted⇒UNSUPPORTED, duplicate main
part rejected via hand-built raw ZIP, missing mandatory parts,
ambiguous-name resolution); MediaStoreFilesTrashLogicTest (only
IS_TRASHED==1 is evidence). All prior tests preserved (one PDF
test renamed/re-commented for the xref-chain mechanism; encrypted
PDF assertion strengthened to require UNSUPPORTED_FORMAT).
No tests were executed, per workflow v1.4.

## C9. Synchronization status

Phase 6 base `6d3ef5b3249d5d27e7757f00178beef66f04b2c6`; Phase 6
commit `0059cbc72930f37153dc58360fdc00dc627fef7b`; accumulated
commits remain local (remote `main` still `9cce639`) because secure
GitHub push authorization is unavailable in this environment
(`fatal: could not read Username for 'https://github.com'`).
Credentials were not requested. This correction commit is separate
and local; its hash is reported to the owner in the completion
message. Phase 7 (and Phase 8 restoration) not started.
