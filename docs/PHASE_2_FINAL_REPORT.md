# Phase 2 — Genuine Deleted Photo Recovery Engine: Final Report

**Status: IMPLEMENTED IN SOURCE — EXECUTION VERIFICATION NOT EXECUTED —
RESERVED FOR PROJECT OWNER**

No Flutter/Dart analysis, tests, Gradle builds, APK/AAB builds, emulators,
device testing, or CI were run by the agent in this phase (standing
execution restriction). Everything below is source-level implementation,
checked by inspection (imports, API guards, coroutine signatures, bridge
contracts, test references). Physical-device recovery is **not** claimed
or proven by this report; see §12 for the owner's verification protocol.

---

## 1. What Phase 2 delivers

The first genuine deleted-photo recovery engine, built strictly on
legitimate Android access:

- **E1 MediaStore system-trash recovery (API 30+)** — a production
  `RecoverySource` that finds photos the user deleted into the Android
  system trash and can restore them in place through the official
  `MediaStore.createTrashRequest(..., false)` consent flow.
- Genuine content validation (streaming SHA-256, structural header
  parsing, bounded sampled decode) for every published candidate.
- A genuine preview pipeline (bounded, EXIF-oriented JPEGs of the
  candidate's own bytes in app-private cache). No stock or decorative
  placeholder imagery is ever presented as a photo preview.
- System-trash restoration with revalidation before consent and verified
  post-restore state/hash checks per item.
- Results UI rebuilt on the approved charcoal/emerald foundation: real
  previews, verified-deleted classification, selection, expiry and
  identical-copy facts, honest empty/limited/error states.
- Full Phase 2 diagnostics accounting (per-source and aggregated).
- Bridge contract upgraded to **v2** (Pigeon 30.0.4, both generated sides
  regenerated consistently; generated code not hand-edited).

Explicitly **not** in Phase 2 (unchanged locked scope): copied-image
restoration (Phase 8), surviving-copy/thumbnail recovery classes
(Phases 3–7), OEM recycle-bin scraping, root/Shizuku/ADB, All Files
Access, network/ads/accounts/analytics.

## 2. Implemented sources

### 2.1 E1 — `MediaStoreTrashSource` (API 30+)

`engine/sources/MediaStoreTrashSource.kt`, registered in `RecoveryEngine`
(plane `MEDIA_STORE`, `minSdk = 30`, `FULL_PHOTO_ACCESS` requirement —
full or legacy-full access runs AVAILABLE; selected-photos access runs
honestly LIMITED; denied is DENIED by the existing capability evaluator).

Per scan, for each legitimately addressable volume from the capability
snapshot (`MediaStoreTrashLogic.queryableVolumes`: named, indexed,
MOUNTED/MOUNTED_READ_ONLY):

1. Query the Images collection with
   `QUERY_ARG_MATCH_TRASHED = MediaStore.MATCH_ONLY` (both constants
   verified against the official API 30+ reference during this phase).
2. **Independently verify `IS_TRASHED = 1` on every row.** The query
   filter is never trusted alone: any row not explicitly trashed is
   rejected and counted as a rejected ordinary photo. Ordinary active
   photos can therefore never be published as deleted, even if a provider
   ignores the filter.
3. Apply the pure publication gate (`MediaStoreTrashLogic.decidePublication`)
   in fixed order: IS_TRASHED evidence → expiry (`DATE_EXPIRES`, stored
   in **seconds** per official docs, normalised to ms) → genuine content
   validity → within-source exact-duplicate (SHA-256) protection.
4. Bounded identical-active-copy detection: active (default-filter)
   images of the same byte size on the same volume are hash-compared
   (≤5 rows per candidate, ≤100 hashes per scan). A verified twin is
   flagged `IDENTICAL_ACTIVE_COPY_EXISTS` + `ELIGIBLE_REDUNDANT` —
   deletion evidence is preserved, never erased.
5. Emit `VERIFIED_DELETED` / E1 candidates with stable ids
   (`e1:<volumeId>:<mediaId>`), measured format/dimensions/size/SHA-256,
   trash expiry, and presentation-only domain classification from
   `RELATIVE_PATH` (Gallery/Camera; Downloads/Saved; Screenshots;
   Messaging/Shared; Cache/Thumbnails; SD Card/Other; Unknown —
   ambiguous paths stay Unknown).

Failure honesty: per-volume `SecurityException`/provider failures are
isolated; a scan where every volume is permission-denied ends FAILED
(`PERMISSION_DENIED` / `volume_permission_denied`), partial volume
failure is reported in the outcome detail code, cancellation propagates
immediately, and progress is emitted only with real inspected/published
counts.

### 2.2 E2 — OEM trash discovery: investigated, not implemented

No OEM recycle-bin mechanism was implemented. Phase 0 research and this
phase's review found no documented, legitimately accessible,
evidence-grade public interface (Samsung Gallery and comparable OEM
bins expose no stable public content-provider/API contract for
third-party deletion evidence; their stores are app-private). Per the
locked rules — without reliable deletion evidence there is no recovery —
this is recorded as a **limitation**, not speculative code:

- No classification by names containing trash/deleted/recycle/hidden.
- No private app directories, hidden APIs, root, Shizuku, or elevated ADB.
- If a future phase establishes reliable, documented OEM evidence
  (device-validated), an E2 source can plug into the same contracts
  (`EvidenceTier.E2_OEM_BIN` already exists in the model).

### 2.3 Legacy API 24–29 behaviour

- The E1 source's `minSdk = 30` keeps it UNSUPPORTED (`sdk_below_min`)
  below API 30 via the existing evaluator; no trash API is ever invoked
  on those levels (in-scan guard is defence in depth).
- A scan then ends FAILED `no_sources_authorised`, presented honestly:
  *"System trash isn't available here — this Android version has no
  system photo trash to restore from…"* with a diagnostics route. This
  never claims older devices cannot recover photos by any means; it
  states only that this build's system-trash path does not exist there.
- Capabilities still report `mediaStoreTrashSupported = false` on
  API 24–29 in Engineering Diagnostics; volume enumeration and the rest
  of the Phase 1 foundation are unchanged.

## 3. Deletion-evidence validation

Evidence and readability are independent axes, as locked:

- `evidenceTier = E1_MEDIA_STORE_TRASHED` is asserted **only** after the
  row's own `IS_TRASHED` value is read back as `1` from the provider.
- Content validation can only reject a candidate from publication; it
  can never upgrade evidence (a readable active photo stays active) and
  never downgrades an already-verified trashed item's evidence (the
  identical-active-copy flag preserves `VERIFIED_DELETED`).
- The `ConservativeCandidateClassifier` is unchanged: with E1 evidence
  it keeps `VERIFIED_DELETED`; without deletion evidence an
  identical-to-active candidate becomes `EXISTING_MEDIA`/INELIGIBLE.

## 4. Genuine image validation (`engine/validation/`)

`ImageHeaderParser` (pure, bounded to the first ≤256 KiB): structural
signature + segment walk for JPEG (SOF dimensions), PNG IHDR, WebP
(VP8X/VP8/VP8L), GIF, HEIF/AVIF `ftyp` brands. Truncated walks and
SOS-before-SOF prove nothing and are rejected.

`ResolverCandidateContentValidator`: streaming SHA-256 + size +
bounded header capture (16 KiB chunks; the whole stream is never held),
then `AndroidDecodeProber` — bounds pass, power-of-two sampled decode
(≤512 px edge), `ImageDecoder` fallback for HEIF/AVIF (API 28+). A
decoder-reported format contradicting the structural header is rejected.
Outcomes map to typed `ValidationStatus`/`FailureReason`
(`INVALID_STRUCTURE`, `TRUNCATED`, `DECODE_FAILED`, `IO_ERROR`,
`PERMISSION_DENIED`, `INVALID_IMAGE`). Fails closed: unknown dimensions
never trigger a full-resolution decode.

## 5. Preview pipeline (`engine/preview/`)

`AndroidCandidatePreviewGenerator` runs on Dispatchers.IO: bounds →
EXIF orientation (all 8 orientations) → sampled decode to the requested
width (clamped 96–1024 px) → JPEG (q85) written atomically-ish to
app-private `cacheDir/candidate_previews/`. Per-key mutex serialisation,
cached reuse, and a 150-file pruning cap bound memory/disk. Failures
return `available=false` with a machine-readable `reasonCode`
(`decode_failed`, `io_error`, `unsupported_format`, `insufficient_memory`,
`no_locator`) — never a substitute image. The Dart controller caches
positives and failures, deduplicates in-flight requests, is silent after
dispose, and clears caches on each new scan. UI tiles show a loading
indicator while generating and an honest broken-image tile when
unavailable.

## 6. System-trash restoration (`engine/restore/MediaStoreTrashRestoration.kt`)

`MediaStoreTrashRestorationService` (UI-thread-safe, single-flight via
mutex; a second concurrent request is refused honestly):

1. Store lookup (unknown id → `STALE_CANDIDATE`), eligibility
   revalidation (unchanged `DefaultCandidateRevalidator`).
2. E1/MediaStore-URI/API 30+ gate (anything else →
   `RESTORATION_UNAVAILABLE`).
3. Pre-consent revalidation against live state: `IS_TRASHED` must still
   be `1` (already restored/purged → `STALE_CANDIDATE`) and the content
   SHA-256 must still equal the candidate's (`HASH_MISMATCH` otherwise).
4. `MediaStore.createTrashRequest(resolver, uris, false)` in chunks of
   ≤1000 URIs (provider limit is 2000), launched via
   `startIntentSenderForResult` on the main thread
   (`ActivityTrashConsentLauncher`, request code 2402, results forwarded
   from `MainActivity.onActivityResult`). The coroutine suspends — never
   blocks — awaiting the user. Declined → `SKIPPED`/`PERMISSION_DENIED`
   (counted as neither verified nor failed).
5. Post-consent verification per item: `IS_TRASHED == 0` **and**
   byte-identical SHA-256 required for `RESTORED` (in-place, original
   location; nothing copied/moved/deleted). Dialog acceptance alone is
   never success. Verified/failed outcomes feed `RestoreOutcomeCounters`
   for diagnostics.

## 7. Performance architecture

- All discovery/validation/restore I/O on Dispatchers.IO; sampled
  decoding only; streaming hashes (no whole-file buffers).
- Progressive emission: candidates stream to the store/UI as validated;
  progress events carry real inspected/published counts.
- Source/validator/classifier pipeline and single-scan coordinator from
  Phase 1 are reused unchanged (bounded concurrency, cancellation-safe
  terminal delivery, reconciliation). Engineering targets (first
  validated results ≈2–5 s, typical completion ≈10–15 s where the dataset
  permits) remain targets only — no silent truncation for speed; the
  identical-twin hash budget (≤100/scan) is the one deliberate bound and
  it degrades only the relationship flag, never evidence or results.
- Previews are lazy (on tile display), cached, and off the UI thread.

## 8. Results interface

Preserved: hero, compact photo-access panel, single dominant
**Recover Photos**, centred indeterminate scanning state with real
per-source counts, compact terminal panel (including the Phase 1
under-development wording for `no_sources_registered`), *Found photos*
header and count pill, *Last restore: …* line, charcoal/emerald/gold
identity, 320dp/200% behaviour, ≥48dp targets.

New: genuine preview thumbnails (tappable → details sheet with large
genuine preview, facts, evidence/expiry/twin explanations, honest
unavailable state); per-row selection toggles with semantics; *Select
all* toolbar with live `N selected` count; selection-aware restore
button (*Restore N selected*, falling back to *Restore N photos* which
restores all restorable — the Phase 1 interaction is preserved);
per-row expiry line (*In trash until 12 Mar 2026*) and identical-copy
note; per-row restore outcome line (Restored / failed reason / cancelled)
with icons; completed-with-zero plain statement; legacy
`no_sources_authorised` honest panel. Category badges remain the frozen
set (*Confirmed in Trash* · *Copy found* · *Thumbnail copy* · …) driven
by the real recovery class.

## 9. Diagnostics

`Diagnostics` and per-source outcomes now carry genuinely reported
counters: `recordsInspected`, `verifiedDeletedCandidates`,
`rejectedOrdinaryPhotos`, `duplicateCandidates`,
`invalidOrInaccessibleCount`, `publishedCandidates`,
`restorationVerifiedCount`, `restorationFailedCount` (restoration
counters merge live from the outcome log while a session is active and
at termination). The diagnostics screen renders the aggregated counters
and extends the per-source finished line accordingly. No private image
contents or filesystem paths are exposed; detail codes remain
machine-readable class/code strings only.

## 10. Bridge contract v2

`RECOVERY_CONTRACT_VERSION` 1 → 2 (both sides). Schema additions
(`pigeons/recovery_api.dart`, regenerated with pinned Pigeon 30.0.4 on
both sides, generated files not hand-edited):

- `CandidateDto.trashExpiresAtEpochMs` (nullable `int?`).
- `CandidatePreviewDto{candidateId, available, filePath?, widthPx?, heightPx?, reasonCode?}`.
- `@async RecoveryHostApi.getCandidatePreview(sessionId, candidateId, maxWidthPx)`.
- `DiagnosticsDto` +8 counters; `SourceOutcomeDto` +5 counters;
  `ScanTerminatedDto` +8 counters (all required `int`).

No image bytes or complete collections cross the bridge; previews return
app-private file paths only.

## 11. Files

Created:

- `engine/sources/MediaStoreTrashSource.kt` (E1 source + pure logic)
- `engine/validation/ImageHeaderParser.kt`
- `engine/validation/ContentValidation.kt`
- `engine/preview/CandidatePreviewGenerator.kt`
- `engine/restore/MediaStoreTrashRestoration.kt`
- Tests: `engine/sources/MediaStoreTrashLogicTest.kt`,
  `engine/validation/ImageHeaderParserTest.kt`,
  `engine/validation/ContentValidationTest.kt`,
  `engine/restore/MediaStoreTrashRestorationTest.kt`,
  `engine/preview/CandidatePreviewGeneratorTest.kt`
- `docs/PHASE_2_FINAL_REPORT.md` (this file)

Modified: `RecoveryEngine.kt` (source/content-validator/restoration/
preview wiring, consent-result forwarding), `RecoveryCoordinator.kt`
(restore counters + diagnostics aggregation), `DtoMapper.kt` (v2
fields), `RecoveryBridge.kt` (`getCandidatePreview` host override),
`MainActivity.kt` (consent result forwarding), model files
(`RecoveryCandidate` expiry, `RecoveryEvent` counters,
`CapabilitySnapshot` version note, restoration contracts counters),
`pigeons/recovery_api.dart` + both generated files,
`lib/domain/recovery_models.dart`, `lib/bridge/recovery_service.dart`,
`lib/state/scan_controller.dart` (previews/selection/restore outcomes),
`lib/features/recovery/recovery_screen.dart`,
`lib/features/diagnostics/diagnostics_screen.dart`, and the Dart/Kotlin
test files/fixtures (v2 constructions, fake preview methods, new tests,
contract-version updates).

Deleted: none.

## 12. Tests prepared (NOT EXECUTED) and owner verification

New/updated tests prepared for the owner to run: MediaStore trash logic
(publication gate incl. active-photo rejection, expiry seconds→ms,
domain matrix, quality, queryable volumes), header parser (JPEG/PNG/
WebP/GIF/HEIF, truncation), content validation (valid/missing/denied/
bad signature/decode failure/format contradiction, hashing vector,
header bound, sampling, stream closure), restoration (granted+verified,
denied, stale pre-check, post-consent hash mismatch, consent failure,
non-E1, pre-30 guard, ineligible skip, duplicate ids, >1000 chunking),
preview file naming, plus Dart domain/service/controller/UI coverage
for counters, expiry, previews (cache/dedupe/failure), selection,
restore-outcome recording/no-re-request, reconciliation counters, and
results rows/details sheet/zero-results wording. All previously valid
tests were preserved and updated only where the v2 contract required it.

**Owner execution checklist** (reserved — not performed by the agent):

1. `flutter analyze`, `flutter test`, `flutter build apk --debug`
   (and release), `./gradlew :app:testDebugUnitTest`.
2. Physical-device protocol per `docs/REAL_DEVICE_VALIDATION_PLAN.md`
   (focus E-01 trash lifecycle incl. >2000-item chunking and consent
   cancellation, E-03 anti-fake gauntlet, E-04 permission modes, E-08
   restore integrity with SHA-256 ground truth; ground-truth classes
   ACTIVE/TRASHED/TRASHED_WITH_ACTIVE_TWIN must be labelled exactly,
   zero false presentations tolerated).
3. Confirm on API 30+ hardware: trashed-item open/query visibility for
   the owning app (source query, single-item revalidation, preview open,
   post-restore verify), HEIC/AVIF decode behaviour, selected-photos
   LIMITED behaviour, and multi-volume (SD) enumeration.

## 13. Known limitations and unverified mechanisms

- **E2/OEM bins: unsupported** (§2.2). No evidence-grade public mechanism
  was found; nothing speculative was shipped.
- **API 24–29 system trash: unavailable by platform design** (§2.3).
  Later phases may add other legitimate means; Phase 2 makes no claim.
- Identical-active-copy detection is bounded (same-size candidates,
  capped hashes); exhausting the budget leaves the relationship unknown
  (evidence unaffected).
- Preview generation for exotic HEIF/AVIF content depends on platform
  decoders; failures surface honestly as unavailable previews.
- Restoration outcome for items whose provider state changes between
  consent and verification is reported FAILED with the precise reason —
  never inferred success.
- Proven physical-device recovery remains **unverified** until the
  owner's §12 protocol is executed.

---

*Phase 2 stops here. Phase 3+ techniques were not started.*
