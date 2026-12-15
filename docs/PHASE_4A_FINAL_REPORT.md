# Phase 4A Final Report — Genuine Video and Audio Recovery

**Status: source implementation complete. Verification DEFERRED — reserved
for the project owner after Phase 5A (unchanged from Phases 1–4).** Nothing
in this phase has been compiled, analysed, unit-tested, run on an
emulator/device, packaged, or CI-checked — except the successful Pigeon
regeneration for bridge contract v6. Source implementation is not proof of
device recovery.

Phase 4A delivers genuine **E1 (system-trash) recovery for videos and
audio** alongside the existing photo engine: independent per-category
permission planes, per-format structural validators with sampled-decode
proof, T-34 lazy hashing for large media (deferred hashes are never
presented as verified), sampled-frame video previews, genuinely
user-initiated audio playback, and a premium multi-file home UI whose
primary action is **Recover All Files**. Documents/archives remain
Phase 5A and deliberately have no UI entry in this build.

## 1. Summary of what shipped in source

- **Bridge contract v6** (`pigeons/recovery_api.dart`, regenerated Kotlin +
  Dart): `MediaAccessState` (legacy-full / full / selected / denied /
  unsupported); `videoAccess`/`audioAccess` on capability snapshot and
  permission result; `FileFormat.AMR`/`AWB`; `HashVerificationState.deferred`;
  `ExistingMediaRelationship.unknown`; `deferredHashCount` on source
  outcomes, terminal events and diagnostics; `verifiedHashCount` on
  terminal events and diagnostics; `hashVerificationState` on restore
  results; host methods `requestMediaAccess`, `playAudio`,
  `stopAudioPlayback`; event `onAudioPlaybackFinished`.
- **Kotlin model v6**: contract version 6, the new enums above, implemented
  format sets (video: MP4/MOV/MKV/AVI/WebM/3GP; audio:
  MP3/WAV/AAC/M4A/FLAC/Ogg/AMR/AWB) and per-category snapshot access fields.
- **Validators** (`validation/MediaValidation.kt`,
  `validation/AndroidMediaValidation.kt`): bounded BMFF box walking (hdlr
  track types decide vide/soun — an audio-only MP4 is never video, a
  video MP4 is never audio), EBML DocType + track types, RIFF AVI/WAVE,
  and audio head parsers (FLAC STREAMINFO, Ogg Vorbis/Opus, AMR/AWB frame
  tables, ADTS consistency, MP3 ID3 + two-frame consistency). Video
  requires structure **and** a genuinely decoded sampled frame
  (MediaMetadataRetriever); audio requires structure **and** a first-frame
  decode through MediaExtractor/MediaCodec (metadata alone never passes).
- **T-34 lazy hashing**: files ≤ 256 MiB are SHA-256-hashed during scan;
  larger media are head-captured and structure-walked only, published with
  `DEFERRED` hash state, and always fully hash-verified before and after
  restoration. Deferred items are never silently merged with identical
  copies (their grouping identity is absent until restore-time hashing).
- **Capability planes**: `MediaAccessDecider` (video selected-access only
  on API 34+ via the shared visual-user grant; audio has no selected mode
  on any API), rewritten `PermissionManager` (photo-only request code
  2401, combined media code 2403, one in-context dialog, no dialog when
  already satisfied), category-isolated `CategoryAccessEvaluator` and
  `StorageCapabilityResolver` (a video source is gated by the VIDEO grant,
  never by photo access; denials stay independent per category).
- **Trash sources**: the MediaStore trash pipeline is generalised over
  `ContentValidator` and registered for images, video and audio
  collections, each with its own validator and permission plane.
  Independent `IS_TRASHED=1` re-reads, expiry handling, per-volume queries
  and tri-state active-copy checks (budget exhaustion or DB failure →
  relationship stays `UNKNOWN`, never assumed absent) are shared.
- **Restoration**: generalised per category — revalidation always uses the
  candidate's own category validator, consent is chunked per category,
  deferred items are anchored to a full pre-consent hash, and RESTORED is
  reported only after post-restore un-trash + byte-identical verification
  (then always `VERIFIED`). Mixed photo/video/audio batches reconcile
  per item.
- **Preview/playback**: video previews decode one genuine sampled frame
  (rotation-aware, bounded scale, JPEG cache). Audio has no still preview;
  playback is a native `MediaPlayer` (`CandidateAudioPlayer`) started only
  by an explicit Play action, stopped on sheet close, replacement,
  finish/error, and engine shutdown — never autoplay.
- **Dart app**: domain v6 mirror, service delegation (including the
  audio-finished event sink), controller category filtering
  (presentation-only; counts/selection stay global), playback state, and
  the premium home UI: Recover All Files primary; Photos / Videos / Audio
  entries with honest per-category access subtitles; results with category
  filter chips and counts; details sheet with Play/Stop for audio,
  deferred-hash and unknown-copy explanations, and category-correct
  restore wording. Engineering Diagnostics gained raw video/audio access,
  the media-access request, and deferred/verified hash accounting.

## 2. Evidence and honesty rules (unchanged vocabulary)

E1 "Confirmed in Trash" requires independent `IS_TRASHED=1` evidence for
video/audio exactly as for photos. Deferred-hash items publish only when
structure **and** sampled decode are genuine, and are labelled as
large files whose fingerprint is verified at restore. Unknown active-copy
relationships stay unknown in UI copy ("Copy check unavailable"). No
speculative video/audio carving was added: binary carving remains the
Phase 4 photo-signature engine, gated to photo scope.

## 3. Known limitation — walks remain photo-only

Surviving-copy file walks (E3/E4) and binary carving (Phase 3/4) stay
**photo-only in this build**. Their evidence model is photo-specific by
design (measured-size quality classes, photo active-media index, relevancy
rules), and generalising it category-safely is Phase 5A work. Consequence,
disclosed rather than faked: a VIDEO- or AUDIO-scoped scan searches the
system trash (E1) only; an ALL scan additionally finds photo surviving
copies. Documents/archives likewise report `scan_scope_unsupported`
honestly until Phase 5A, and EBML audio (MKA) is refused as
`UNSUPPORTED_FORMAT` rather than mislabelled.

## 4. Tests (prepared — none executed)

New Kotlin: `MediaAccessDeciderTest` (full API matrix),
`MediaCategoryEvaluationTest` (independent planes, LIMITED degradation,
FULL_MEDIA_ACCESS verdicts), `MediaValidationTest` (hand-built
BMFF/EBML/RIFF/FLAC/MP3/ADTS/AMR/Ogg fixtures, audio-only-MP4 rejection
both ways, deferred-hash publication, probe-failure handling),
`DtoMapperV6Test` (v6 mappings incl. counters and AMR/AWB).
Updated: `MediaStoreTrashConfigTest` (all three engines implemented),
`MediaStoreTrashRestorationTest` (generalised constructor),
`TestFixtures` (video/audio snapshot fields), `DtoMapperTest`
(contract 6), and `RecoveryCoordinatorTest` additions (deferred/verified
hash aggregation into diagnostics + terminal; VIDEO scope runs only video
sources; VIDEO scope without a video source fails
`scan_scope_unsupported`).

New Dart: `media_v6_models_test.dart` (access planes, deferred/AMR/AWB
candidate mapping, hash counters). Updated: controller tests (category
filter + counts, filter-scoped select-all, playback success/failure/stop,
scoped access delegation), service tests (scope mapping, play/stop
delegation, audio-finished dispatch), fixtures (required v6 DTO fields,
implemented video entry), multi-file expectations, and the app-screens
fake host. All Phase 1–4 tests are preserved (only the compile-breaking
surface changes above were made).

## 5. Files changed

50 files (+6,624/−683), including this report:
bridge schema + generated outputs, Kotlin model/validation/capability/
sources/coordinator/restore/preview/playback/bridge, manifest permissions
(`READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`; still no `INTERNET` or
`MANAGE_EXTERNAL_STORAGE`), Dart domain/service/controller/UI, tests, and
this report.

## 6. Outstanding verification (DEFERRED — project owner, after Phase 5A)

Compile and analyse (Kotlin + Flutter), run the full JVM and Dart suites,
then device-verify on an API 30+ device: trash recovery of a video and an
audio file with independent grants denied/granted in combination; selected-
access video (API 34+); a >256 MiB deferred-hash video restored with
pre/post verification; audio-only MP4 rejected as video; sampled-frame
video preview; user-initiated audio playback with stop-on-close; mixed
batch restore reconciliation. Until then, Phase 4A is complete in source
only.

Committed locally; **not pushed**.
