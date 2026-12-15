# ANDROID COMPATIBILITY AND POLICY

> **Phase:** 0 — policy/compatibility design. This is engineering guidance, not legal advice;
> final Play declarations are the project owner’s responsibility at release time.
> **Checked:** 2026-12-14 against official Android/Play documentation (sources §10);
> **expansion re-verified the same day** (media training pages, API 13/14 behaviour-change
> pages, manage-all-files training page updated 2026-12-04, MediaStore Video/Audio/Files
> references) — see §4.2/§4.3 and §10 additions.

---

## 1. Version matrix (locked)

| Constant | Value | Notes |
|---|---|---|
| `minSdk` | **24** (Android 7.0) | Flutter ≥3.35 defaults to 24; native multidex built-in ≥API 21 |
| `targetSdk` / `compileSdk` | **36** (Android 16) at launch | Play: new apps & updates must target API 36+ from **31 Aug 2026** (phones/tablets). Existing apps < API 35 lose discoverability on newer devices. Plan the annual +1 (API 37 expected Aug 2027) as scheduled maintenance |
| ABIs | `arm64-v8a`, `x86_64` **only** | Exclude `armeabi-v7a`/`x86`. Flutter release builds include 32-bit by default unless splits/ABI filters are set — Phase 1 must pin this |
| 16 KB pages | **Supported from day one** | See §5 |

## 2. Behaviour by Android version (what the engine must handle)

| API | Version | Storage/permission reality | Engine consequence |
|---|---|---|---|
| 24–28 | Android 7–9 | **Legacy band.** `READ/WRITE_EXTERNAL_STORAGE` (runtime-dangerous) grants broad shared-storage traversal by file path; no system trash; no scoped storage. Other apps' private dirs remain unreachable | T-03 legacy path; evidence capped at E3/E4; legacy write only where unavoidable |
| 29 | Android 10 | **Transitional band.** Scoped storage introduced, target-gated; `requestLegacyExternalStorage` opt-out exists only for targetSdk 29 (one-release transition). `IS_PENDING` insert pattern | Our target-36 build follows scoped behaviour on API 29 — never rely on the legacy opt-out; prefer MediaStore inserts |
| 30–32 | Android 11–12L | **Scoped band (enforced).** Scoped storage for target 30+; **MediaStore trash** (`IS_TRASHED`, `QUERY_ARG_MATCH_TRASHED`, `createTrashRequest`, `DATE_EXPIRES` ≈30 d); `MANAGE_EXTERNAL_STORAGE` exists (Play-gated); SAF picker cannot target volume roots/`Android/data`/`Download` root (§3.1). `READ_EXTERNAL_STORAGE` on this band grants MediaStore media reads **only — not unrestricted filesystem traversal** | T-01 core path; MediaStore/SAF only; All-Files decision per §4 |
| 33 | Android 13 | Granular media permissions **by type**: `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO`; `READ_EXTERNAL_STORAGE` ineffective for media. **Expansion:** we declare Images + Video (Photo & Video policy) and request Audio — a **dangerous runtime permission** (user consent in context), simply outside the Play Photo & Video declaration regime | Request each type in context; Play Photo/Video declaration covers Images+Video (§4.2, approval conditional); Audio needs no Play declaration but full dangerous-permission UX |
| 34 | Android 14 | **Selected Photos/Video Access:** user may grant only chosen images+videos (`READ_MEDIA_VISUAL_USER_SELECTED`); compatibility-mode expiry if undeclared (declare it). **Audio has no selected variant** (all-or-nothing `READ_MEDIA_AUDIO`) | Per-type `SELECTED` capability modes: reduced scope, honest copy naming the affected types, re-select/upgrade affordances; re-check permissions on resume |
| 35 | Android 15 | Edge-to-edge enforced (opt-out exists but deprecated); 16 KB devices appear; large-screen behaviour begins | Insets-correct UI (standards doc); 16 KB compliance (§5) |
| 36 | Android 16 | Edge-to-edge **opt-out removed**; predictive back default (`onBackPressed` not called); ≥600dp screens ignore orientation/resize locks; `createTrashRequest` ≤2,000 URIs | No opt-outs relied upon; chunked trash requests; responsive layouts mandatory, portrait-lock assumptions banned |
| 37+ (expected) | Android 17 (2027) | Annual target bump; unknown behaviour changes | Scheduled upgrade task in roadmap (Phase 16); never discover at submission time |

**Cross-cutting:** FUSE/MediaProvider redaction means direct-path reads can be denied or
metadata-redacted (`ACCESS_MEDIA_LOCATION` is *not* requested — photo-recovery of pixels does
not need location, and location is sensitive data we refuse to touch). OEM permission UIs and
battery savers vary — validation plan covers Samsung/Xiaomi behaviour explicitly.

## 3. Permission design (baseline manifest — Phase 0 lock)

| Permission | Declare? | Why / handling |
|---|---|---|
| `READ_MEDIA_IMAGES` | **Yes** (API 33+) | Core broad photo access. Requires Play Photo/Video declaration (§4). Requested in context at first Recover tap |
| `READ_MEDIA_VIDEO` | **Yes** (API 33+) | Core broad video access (expansion). Same Photo & Video declaration as Images (§4.2). Requested & VIDEO/IMAGES dialog behaviour (single combined dialog when both requested) handled in context |
| `READ_MEDIA_AUDIO` | **Yes** (API 33+) | Broad audio access (expansion). **Dangerous runtime permission** (manifest + runtime consent, in-context request) — **not** a normal-protection permission. It is simply outside Play's Photo & Video *declaration* regime, which covers only IMAGES/VIDEO. All-or-nothing; no selected variant |
| `READ_MEDIA_VISUAL_USER_SELECTED` | **Yes** (API 34+) | Correct partial-access handling + re-selection; avoids session-only compatibility-mode expiry traps |
| `READ_EXTERNAL_STORAGE` | Yes, `maxSdkVersion="32"` | Legacy full access ≤API 32; inert on 33+ |
| `WRITE_EXTERNAL_STORAGE` | Only if legacy restore needs it, `maxSdkVersion="28"` (or 29 pending Phase-2 test) | Modern restores use MediaStore pending inserts / SAF — no broad write needed |
| `MANAGE_EXTERNAL_STORAGE` (All Files) | **No — excluded from baseline** | Conditional future variant only (§4.3) |
| `INTERNET` | **No** | Offline guarantee is architectural. Audit merged manifest + SDKs (any SDK adding it fails review) |
| `ACCESS_MEDIA_LOCATION`, location, notifications, etc. | **No** | Not needed; would also trigger restricted-permission declarations |

Flutter plugins must be audited for transitive permissions before any release build (owner-run).

### 3.1 Access planes (capability vs coverage — never conflated)
Capabilities describe **authorised access**, not device coverage. The engine keeps four planes distinct:
| Plane | Mechanism | Grants | Does NOT grant |
|---|---|---|---|
| **MediaStore** | `MediaStore.Images` (+ per-volume URIs), trash queries | Indexed media (full or user-selected subset); trashed rows via `MATCH_TRASHED` | Unindexed files (`.nomedia` remnants, extensionless, cache blobs); other apps’ private dirs |
| **Legacy filesystem** | Direct `File` paths — broad traversal **only on the API 24–28 legacy band** with storage permission; target-gated transitional behaviour on API 29; **not** a traversal plane on API 30+ even with `READ_EXTERNAL_STORAGE` (scoped) | Readable shared-storage files incl. hidden dirs (legacy band only) | Anything scoped storage/FUSE redacts or denies; `Android/data` of other apps |
| **SAF** | `ACTION_OPEN_DOCUMENT_TREE` user-granted **subfolder** trees (persisted URI grants) + `ACTION_OPEN_DOCUMENT(_S)` file picks | Exactly the chosen subtree / picked files. API 30+ bars volume/Download roots as tree targets — see §3.1 fallbacks | Volume roots / `Android/data` / `Download` root as picker targets (API 30+); un-granted areas |
| **All Files Access (future, conditional)** | `MANAGE_EXTERNAL_STORAGE` | Broad shared-storage paths beyond MediaStore indexing | Other apps’ `Android/data` or `/data/data` (**still blocked**); internal block devices |

### 3.1 SAF tree-grant restrictions (API 30+, target 30+) — verified against official docs, 2026-12-14
On Android 11+ the storage picker **cannot** grant, via `ACTION_OPEN_DOCUMENT_TREE`:
the **root of the internal storage volume**; the **root of each reliable SD-card volume**
(emulated or removable); or the **Download directory**. Via either tree or document
intents it also cannot select individual files under **`Android/data/` or `Android/obb/`**.
Any UX/scan design that assumed “pick Downloads / pick the SD card” is therefore wrong on
modern Android. **Legitimate fallbacks (no All-Files Access needed):**
1. **Subfolder tree grants** — any *subdirectory* (e.g. `Documents/`, a chosen SD subfolder,
   a Downloads subfolder) as a persisted tree URI; bounded walks inside it.
2. **Document-picker file grants** — `ACTION_OPEN_DOCUMENT` / `ACTION_OPEN_DOCUMENTS`
   single/multi-pick, including individual files physically in Download.
3. **MediaStore planes** — `MediaStore.Downloads` (API 29+) and `MediaStore.Files`
   queries inside the permission plane (§3/T-28), plus media collections.
4. **Legacy bands** — API 24–28 path walks within the runtime grant; API 29 transitional
   rules only for target-29 builds (ours targets 36).
Copy and onboarding must offer 1–3 plainly (“choose a folder” / “choose files”) and never
promise a root-level grant the picker will refuse.

A source is `AVAILABLE` only for the plane that actually authorised it; `LIMITED` (selected-photos), `DENIED`, `UNSUPPORTED` (API/OEM), `INACCESSIBLE` (granted in principle, unreadable in practice) and `UNMOUNTED` are distinct capability states (see architecture §3–§4). Phase-16 USB Host mass storage is a fifth, removable-media-only plane — not part of the baseline.


## 4. Google Play policy obligations

### 4.1 Target API (release blocker, already in force)
New apps/updates targeting phones/tablets must target **API 36+** (from 31 Aug 2026; extension
to 1 Nov 2026 was for distribution of existing apps, not a licence to upload older targets).
Locked: target/compile 36 at launch; behaviour-change checklist for 35/36 in §2.

### 4.2 Photo & Video Permissions policy (applies to us directly)
Since Oct 2023 (fully enforced 22 Jan / 28 May 2025), carrying `READ_MEDIA_IMAGES` requires a
**Play Console declaration + approval** unless the Photo Picker suffices. Our case:
- Core functionality *is* broad library access: enumerating the full image library **and its
  trash**, excluding active media, and hashing for dedup cannot be done with an
  occasional-use picker (picker grants per-item, session-scoped access; no trash query).
- Gallery/recovery-class apps managing all photos are the policy’s own example of legitimate
  broad access. A custom picker alone does **not** auto-qualify — the declaration must argue
  picker insufficiency with the recovery/trash evidence above, plus a demo video and test
  instructions showing: permission request in context, full vs selected access, scan, labelling, restore.
- The app must still *accommodate* partial access gracefully (policy expectation + Android 14 reality).
- **Owner action before release:** submit declaration; do not ship `READ_MEDIA_IMAGES` undeclared. **Approval is conditional and never assumed** in planning, copy or timelines; if denied or delayed, the §4.2A reduced-access fallbacks are the shipped behaviour (release checklist §9 keeps “approved” as a gate, not a presumption).

### 4.3 All-Files Access (`MANAGE_EXTERNAL_STORAGE`) — conditional only
Play restricts this to core-functionality cases (file managers, **backup/restore**,
antivirus, document management, on-device search, encryption, migration) with a declaration
proving MediaStore/SAF insufficiency; “media files access” alone is listed as **not permitted**.
Photo *restore* could argue backup/restore, but approval is not guaranteed and the permission
still cannot read other apps’ `Android/data`.
**Locked decision:** baseline ships **without** it. It may be reconsidered only if a Phase-2
spike proves a core technique (e.g. T-07 unindexed thumbnail files) is impossible via
MediaStore+SAF *and* the owner accepts declaration risk. If ever added: separate release
variant, removal from all other tracks, prominent in-app justification, prompt only in context.

### 4.2A Expansion delta — re-verified 2026-12-14 (official sources)
- **Images + Video share one declaration regime.** Android's media training page now
  states both `READ_MEDIA_IMAGES` and `READ_MEDIA_VIDEO` are restricted to Play-policy
  use cases requiring a declaration; the picker-insufficiency argument in §4.2 extends
  verbatim (whole-library + trash enumeration for recovery is core functionality the
  Photo/Video picker cannot perform). The submission should present both types, the
  selected-access accommodation, and the trash-recovery demo.
- **`READ_MEDIA_AUDIO` needs no Play declaration** — but it remains a **dangerous
  runtime permission** (manifest declaration + runtime consent with in-context
  justification UX), not a normal-protection permission. “No declaration regime” must
  never be misread as “no consent needed”. No selected-audio exists: request it all-or-nothing and
  keep a working audio-less path on denial. Audio justification copy must still be honest.
- **Documents/archives:** baseline = SAF user-granted trees + MediaStore.Files where
  visible. No new restricted permission is needed for the baseline. `MANAGE_EXTERNAL_STORAGE`
  remains **off** (§4.3) — expansion does not change the necessity analysis:
  E1 media trash needs no AFA; document discovery is SAF-centric by design; the only
  candidates AFA would unlock (unchosen-tree breadth) are not core-critical.
- **Fallback architecture if any declaration/approval fails:** (1) Images/Video without
  broad access → the picker is *not* recovery-equivalent (no trash query), so the honest
  fallback is selected-access mode only, with copy that says trash recovery needs full
  access, scanning only what permission state legitimately exposes; (2) Documents ->
  SAF-guided scanning (user grants a *subfolder* tree or picks files — API 30+ picker bars Download/internal/SD roots, §3.1) — fully functional,
  marginally more taps; (3) Audio → degrade to SAF-granted trees only. No category blocks
  another: each has an independent honest reduced path (never a fake "full recovery" claim).

### 4.3A Fallback & AFA reconsideration gate (expansion)
Reconsider AFA **only if** a device experiment proves the SAF/MediaStore baseline cannot
reach a *core* technique's targets (e.g. Documents E3 survivor recall collapses on real
devices), AND the owner accepts Play declaration risk (All Files Access declaration form,
narrow permitted-use argument citing Google's own examples — file managers, backup/restore,
document management, on-device search — plus demo video). Until then the fallback above is
the shipped architecture. AFA, if ever approved, is a *separate opt-in release behaviour*
(settings-level, purpose-explained, revocable), never a silent baseline flip — and it still
never opens other apps' `Android/data`.

### 4.4 Deceptive Behaviour / misrepresentation
Play prohibits functionally-impossible claims and inaccurate metadata (title, description,
screenshots, **and in-app behaviour**). Consequences map exactly onto our anti-fake rules:
no “recover all deleted photos”, no inflated counts, no thumbnail-as-original, screenshots must
show real screens (Phase 12/13), no simulated system warnings, no fake scan progress.
Our labelling system (T-21/T-22) is the compliance mechanism — treat any copy change touching
recovery claims as a policy change requiring re-review against this section.

### 4.5 User Data, Data Safety & privacy policy
`READ_MEDIA_IMAGES` + photos = personal/sensitive data under the User Data policy.
With **no network permission, no ads/analytics SDKs and no account system**, the Data Safety
form declares: no data collected, no data shared (on-device processing only) — mirroring the
strongest rival declarations and beating GoPix-class sharing. A hosted privacy policy URL is
still required in Play Console for photo-access apps; it must state: on-device-only processing,
no uploads, no tracking, EXIF handled locally, restore history stored on-device, deletion/uninstall
removes app data. (“Encrypted in transit” is moot with no transit — declare accurately, not aspirationally.)

### 4.6 Spam / Minimum Functionality & ads (initial release)
No ads at launch removes the dominant rejection vector in this category. The app must still
stand as a complete utility on its own (it does: trash + survivors + restore, offline).
If monetisation is ever added, it is a new PRD decision — never mid-flow pressure during recovery.

## 5. 16 KB memory-page compliance
- Requirement: apps targeting API 35+ with native code must support 16 KB pages on 64-bit
  devices; Play blocks non-compliant updates from **1 Feb 2027** (announced Nov 2025 enforcement
  for submissions; current developer guide states the Feb 2027 release block — plan to the stricter reading: compliant at first submission).
- Pure Kotlin/Dart with **no `.so` files** is compliant by construction. Flutter ships native
  engine libraries (`arm64-v8a`, `x86_64`) → must verify alignment of *all* bundled `.so`s:
  AGP ≥8.5.1, NDK r28+ (16 KB-aligned by default) or explicit linker flags
  (`-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`) for older NDK; uncompressed
  `.so` zip-alignment `PAGE_ALIGNMENT_16K` (bundletool check) or compressed packaging fallback.
- Any future C/C++ (architecture §2 gate) inherits the same checks + `getpagesize()` discipline
  (no hard-coded 4096 page assumptions, careful `mmap`).
- Owner-run verification (Phase 16): APK Analyzer alignment column, `bundletool dump config`,
  install/run on a 16 KB emulator/device image.

## 6. Flutter-specific compatibility notes
- Pin Flutter’s `flutter.minSdkVersion/targetSdkVersion` to explicit 24/36 (don’t inherit silently);
  `compileSdk ≥ targetSdk`. Flutter 3.35+ defaults (min 24 / target 36) align — verify, don’t assume.
- Android 16 edge-to-edge: use `SafeArea`/insets everywhere; the deprecated opt-out attribute
  must not be relied on (and can crash on API 36+ paths — version-specific resources if ever needed on 35).
- Predictive back: migrate navigation to supported back APIs from the start.
- Large screens (≥600dp): layouts must work landscape/tablet/foldable; no orientation-lock UX assumptions.

## 7. OEM variance register (probe in validation; never hard-code promises)
Samsung One UI (Gallery + My Files bins, 30 d; OneDrive-synced Gallery), Xiaomi HyperOS/MIUI
(Gallery recently-deleted ≈30 d unbacked, File Manager bin), Pixel/AOSP (MediaStore trash +
Google Photos 30/60 d — *separate systems*), Files by Google (own trash, deletion-path-specific),
Huawei/OPPO/vivo (bins vary; may be MediaStore-backed or private). For each: does query with
`MATCH_TRASHED` see other apps’ trashed items? Are bin files readable? Does restore via
`createTrashRequest(false)` succeed on items trashed by the OEM gallery? — validation plan E-series answers.

## 8. Accessibility & device-form compatibility
TalkBack labels for every recovery verdict (badge text must be *spoken truth*, not icons alone);
≥48dp targets; contrast per standards doc; font-scaling to 1.3× without clipping critical labels;
no colour-only signalling (badge = icon + text + measured size).

## 9. Release-blocking checklist (owner-run, Phase 16)
- [ ] Merged manifest audit (permissions match §3 exactly; no stray INTERNET/ads/location from SDKs)
- [ ] target/compile 36; ABIs exactly `arm64-v8a`+`x86_64`; 16 KB alignment verified
- [ ] Photo/Video declaration approved; privacy-policy URL live; Data Safety = none collected/shared
- [ ] Listing copy/screenshots reviewed against §4.4 (no impossible claims)
- [ ] Physical-device validation pass signed off (validation plan exit criteria)

## 10. Official sources (accessed 2026-12-14)
- Android Developers — Access media files / trash (`createTrashRequest`, `MATCH_TRASHED`); MediaStore reference (`IS_TRASHED`, `DATE_EXPIRES`); Partial photo/video access (API 34, `READ_MEDIA_VISUAL_USER_SELECTED`); Manage all files (`MANAGE_EXTERNAL_STORAGE` still cannot access other apps’ `Android/data`); Supported media formats (HEIF device-optional); StorageVolume reference; Behaviour changes targeting Android 15 & 16 (edge-to-edge, predictive back, large screens); Support 16 KB page sizes.
- Play Console Help — Target API level requirements (API 36 from 31 Aug 2026); Photo & Video Permissions policy & declaration; All-Files Access policy; Deceptive Behaviour policy; Developer Program Policy.
- AOSP — Scoped storage; 16 KB page size.
- Flutter Docs — Build/release for Android (min/target defaults, ABI packaging).
- Expansion re-verification (2026-12-14): `training/data-storage/shared/media` (IMAGES+VIDEO restricted/declaration; AUDIO a dangerous runtime permission outside that declaration regime; trash overview); `about/versions/13/behavior-changes-13` (granular table); `about/versions/14/behavior-changes-14` (selected access); `training/data-storage/manage-all-files` (AFA permitted-use examples incl. backup/restore, last updated 2026-12-04); `MediaStore.Video.Media` / `MediaStore.Audio.Media` references (trash columns inherited); `MediaStore.Files.FileColumns` reference — **FileColumns implements MediaColumns, so `IS_TRASHED`/`DATE_EXPIRES` are inherited on the Files API surface** (verified 2026-12-14, superseding an earlier inconclusive extraction); T-28 stays CONDITIONAL because *visibility/restoration* of other apps' document rows is probe-gated (E-15), not because the columns are absent. `about/versions/11/privacy/storage` — SAF picker bars internal/SD/Download roots as tree targets and `Android/data`|`obb` file picks on API 30+ (§3.1).
