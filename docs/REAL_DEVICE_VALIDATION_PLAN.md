# REAL DEVICE VALIDATION PLAN

> **Phase:** 0 — plan only. **Nothing in this plan is executed in Phase 0**
> (agent does not run builds, tests, emulators or devices — all execution is reserved
> for the project owner). Test *files/fixtures* may be authored in later phases;
> execution remains the owner’s.
> **Golden rule:** every claim in the app must trace to a passed experiment here or be
> labelled conditional/unverified in RECOVERY_TECHNIQUE_MATRIX.md. No fabricated results — ever.

---

## 1. Ground-truth method (how “deleted” is known, not guessed)

Each experiment seeds a device with **synthetic fixtures** (generated photos with unique
visual content + embedded IDs — never real user photos), records a signed manifest
`expected.json` (hash, dimensions, scenario, location), performs the scenario action
(delete-to-trash / delete-permanently / copy / thumbnail-generate…), then runs the app.
Verdicts compare app output to the manifest:

| Truth class | Fixture construction | App must say |
|---|---|---|
| `ACTIVE` | Indexed gallery photo, untouched | Excluded (never shown) |
| `TRASHED` | Deleted via a MediaStore-aware app into system trash; also via each OEM gallery | `VERIFIED_TRASHED` (or OEM-bin verdict per T-02 probe) |
| `TRASHED_WITH_ACTIVE_TWIN` | One copy trashed (E1); byte-identical copy still active in gallery | Class **preserved** as `VERIFIED_TRASHED` + `identicalActiveCopyExists` flag; shown with that fact; **zero** contribution to “newly recovered” counts |
| `SURVIVOR` | Copy in `.nomedia`/messaging/download folder, original deleted permanently | `POSSIBLE_SURVIVING_COPY` |
| `THUMB_ONLY` | Original permanently deleted; only `.thumbnails`/cache/EXIF host remains | `CACHED_OR_THUMBNAIL` with true size |
| `CARVED` | Image embedded/concatenated inside a cache blob/archive member; host original deleted | `RECONSTRUCTED_CARVED` only if fully valid |
| `INVALID` | Truncated/corrupt byte patterns, icons, stickers | Rejected/filtered with reason |

Metrics per run: **false-presentation rate** (ACTIVE shown as candidate — must be 0),
**deletion-mislabel rate** (non-TRASHED labelled Confirmed — must be 0),
**thumbnail-mislabel rate** (must be 0), TRASHED recall, restore SHA-256 equality (must be
100% or reported failed), scan terminal-state correctness, counts reconciliation (UI = engine = diagnostics).

## 2. Device/OS matrix (minimum coverage; owner may extend)

| Tier | Devices (representative) | Why |
|---|---|---|
| A — Reference | Pixel-class AOSP, API 36 + API 34 | MediaStore trash canonical behaviour; selected-photos; 16 KB (API 35/36 device or 16 KB emulator image for alignment checks) |
| B — OEM bins | Samsung Galaxy (One UI 6/7-class), Xiaomi HyperOS/MIUI (Redmi/POCO) | T-02 probes: MATCH_TRASHED visibility across apps, bin readability, un-trash of OEM-trashed items, guidance accuracy |
| C — Legacy floor | Any API 24–29 device/emulator available (small-RAM preferred) | T-03 legacy permissions, E3-cap honesty, perf on 2 GB-class hardware |
| D — Storage variants | Portable FAT32 + exFAT microSD; adopted-storage card (negative test); USB-OTG reader volume (file-level only) | T-04/T-16; adopted card must produce honest Partial, not fake results |
| E — Form factors | Tablet/foldable or ≥600dp emulator at API 36 | Large-screen + edge-to-edge + predictive-back checks |

Emulators are acceptable for API-level behaviour probes; **OEM-bin and SD conclusions require physical devices.**

## 3. Experiment catalogue

**E-01 MediaStore trash lifecycle (API 30/33/34/36):** trash fixture via gallery app → app scan
finds E1 with correct `DATE_EXPIRES` handling (display computed days-left, no hard-coded 30) →
un-trash restores to original album → re-scan shows EXCLUDED_EXISTING. Variants: expiry edge
(near-expired item), >2,000 trashed items (chunked consent, API-36 cap — synthetic bulk fixture),
cancel mid-consent (nothing further requested, report exact).

**E-02 OEM bin cross-visibility:** same photo trashed in Samsung Gallery / Xiaomi Gallery /
Files by Google / Google Photos → for each: does `MATCH_TRASHED` query see it? Is a readable
`.trashed-*` file present? Does `createTrashRequest(false)` succeed? Record per-OEM matrix;
any “no” becomes guidance-only copy (Assistant), never a faked confirmed result.

**E-03 Anti-fake gauntlet:** mixed library (ACTIVE ×50 incl. bursts, SURVIVOR, THUMB_ONLY,
icons/stickers/ads seeds, extensionless, `.nomedia` holds) → assert zero false presentations,
zero mislabels, exact-dup grouping counts, similar-cluster preservation (no distinct photo lost).

**E-04 Permission modes:** (a) FULL, (b) SELECTED (subset seeded; assert scope copy + partial
exclusion honesty + re-select flow), (c) DENIED (assert graceful reduced paths run: SAF folder scan),
(d) legacy API ≤32, (e) permission revoked mid-scan (→ Partial with reason).

**E-05 Carving fixtures (device-free where possible):** artificial streams — valid JPEG/PNG/WebP/HEIF,
concatenated images in blob, header+fragment cross-buffer cases, truncated/corrupt negatives,
fake-signature negatives (0xFFD8 in random data). Assert: valid recovered byte-identical,
invalid rejected, no partial shown. HEIF on decode-capable vs incapable device (T-12 honesty).

**E-06 Shared-media survival:** WhatsApp/Telegram received+sent fixtures (shared folders),
gallery original permanently deleted → survivor found, labelled E3, correct domain (Messaging),
restore byte-identical. Negative: private `Android/data` fixture must yield *nothing* (T-17 proof).

**E-07 SD-card scenarios:** portable FAT32/exFAT with survivors + deleted-from-card files
(file-level), card ejected mid-scan (→ Partial), read-only mount, adopted card (→ honest limitation state).

**E-08 Restore integrity:** every class restored; SHA-256(source)==SHA-256(restored) or typed
failure; collision naming (existing `IMG_0001.jpg` → `IMG_0001 (1).jpg`, original untouched);
restore-after-external-change (source mutated since scan → abort with reason); restore into full storage (→ clean failure, no partial file published — pending-insert discipline).

**E-09 Performance & termination:** reference corpus (1k / 10k / 30k-image libraries — synthetic
seeds) on Tier-A + low-end Tier-C: time-to-first-validated-result, total scan time, peak RSS,
battery delta (Battery Historian/`dumpsys`), termination state accuracy under cancel-at-20%,
kill-app-mid-scan, storage-nearly-full. Targets from architecture §11; misses are findings, not hidden failures.

**E-10 History & persistence:** restarts/kv-store wipes (hash cache invalidation), history accuracy,
no photo bytes retained outside user restores (storage audit).

**E-11 Competitor benchmarking (owner-run, scientific):** same seeded device, rival apps vs ours
on identical fixtures: genuinely-deleted recall, false-presentation rate, thumbnail honesty,
restore integrity, time. Publish internally with fixture manifests; **never** quote rivals’ store
ratings as quality evidence.

**E-12 UI/accessibility pass:** TalkBack walkthrough of badges/states, 1.3× font scale, landscape/
tablet, reduced motion, insets on API 35/36 devices, screenshot-vs-real-screen audit for the listing.

## 4. Fixtures & test-data governance
- All seed photos synthetic (generated gradients/patterns/photosynth scenes with embedded
  machine-readable IDs + EXIF written for the test). No personal photos, no scraped images with unclear licences.
- Parser fixtures (E-05) are small binary files + `expected.json` in `validation/fixtures/`, committed with the repo.
- Device-seed scripts are **owner-run**; the agent may author the scripts/manifests in later phases but must mark every run *NOT EXECUTED — RESERVED FOR PROJECT OWNER* until the owner returns results.
- Every validation report records: device, build (API/OEM version), app build hash, fixture-set hash, permission mode, raw counts, failures verbatim. Metric definitions in §1 — no post-hoc redefinition to pass.

## 5. Exit criteria (Phase 11 gate)
- E1–E10 executed on Tier-A + at least one Tier-B OEM; full matrix or explicitly waived items with reasons.
- Zero tolerance metrics all zero (false-presentation, mislabels); restore integrity 100%-or-reported.
- OEM probe matrix (E-02) filled with evidence; assistant copy corrected to match reality.
- Any technique that fails its experiment is downgraded in TECHNIQUE_MATRIX (CONFIRMED→CONDITIONAL/REJECTED) before release claims are written.

## 6. Explicitly NOT validated by this plan
Real-user photo recovery rates (unknowable without ground truth), removable-card raw-cluster recovery via USB Host mass storage (T-25/Phase-16 spike — and, separately, internal block-device access, which remains impossible for a normal app),
cloud-bin APIs (don’t exist publicly), and any claim about permanently-deleted internal files —
the plan exists precisely to prove those boundaries.
