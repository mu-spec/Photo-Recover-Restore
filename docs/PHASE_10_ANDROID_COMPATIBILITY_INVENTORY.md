# Phase 10 Android Compatibility Coverage Inventory (prepared; unverified)

This is a verification matrix for Phase 10 planning, not a claim of
manufacturer-specific recovery support. Phase 9 corrections stop at API
and source-level preparation. No emulator/device tests, compilation,
permission-flow runs or OEM verification were executed.

## Platform API bands

| Android release | API | Coverage to prepare | Constraints / evidence required |
|---|---:|---|---|
| Android 7.0 / 7.1 | 24–25 | MediaStore trash support unavailable; authorized legacy public-storage paths only where permission and file access are actually granted; SAF document trees; removable-volume discovery | Verify runtime permission lifecycle; no private app-data access. Legacy publication must use a no-replace primitive supported by the filesystem (`android.system.Os.link`, API 21+) or fail without touching source/output. |
| Android 8–9 | 26–28 | MediaStore active rows, SAF, removable SD, legacy shared-storage access under user-granted permission | `java.nio.file.Files` APIs are not used in recovery publication; recheck path access and storage state. |
| Android 10 | 29 | Scoped-storage transition; MediaStore pending publication; SAF; user-authorized media access | Verify OEM target SDK behavior and MediaStore row visibility. |
| Android 11–12L | 30–32 | MediaStore trash/restore consent where supported; scoped storage; SAF; removable media | Test consent cancellation, expiry, partial row access and provider-specific failures. |
| Android 13 | 33 | Granular image/video/audio permissions; selected-photo access where platform/provider offers it; SAF | Selected-only access must be represented as partial coverage, never whole-library completeness. |
| Android 14–16 | 34–36 | Selected-photo/video access variants, latest scoped-storage and MediaStore behavior, SAF | Verify each platform/API behavior against actual SDK/runtime; maintain honest partial/inaccessible counts. |

## Manufacturer and Android distribution matrix

| Device family / layer | Phase 10 test set | Claim status |
|---|---|---|
| Google Pixel / AOSP Android | Reference API-band devices, stock permission and MediaStore flows | Not verified in this task |
| Samsung One UI | Recent and legacy One UI devices; Samsung Gallery recycle-bin visibility and consent interactions | No Samsung-specific recycle-bin support claim |
| Xiaomi HyperOS | Multiple HyperOS/API combinations; Gallery trash visibility and scoped-storage behavior | No Xiaomi-specific recycle-bin support claim |
| Oppo ColorOS | API and ColorOS variants; provider/SAF behavior and Gallery recycle-bin visibility | No Oppo-specific recycle-bin support claim |
| Vivo Funtouch OS | API and Funtouch variants; permission and Gallery recycle-bin visibility | No Vivo-specific recycle-bin support claim |
| Other OEM ROMs | At least one device per distinct permission/provider behavior discovered | Not verified |

OEM recycle bins may be private to vendor applications and may not be
visible through public MediaStore or SAF. Unless an authorized standard
API exposes a row/tree, the app must report unavailable/inaccessible;
no private API, hidden endpoint or vendor database access is permitted.

## Access and storage scenarios

- Scoped storage: API 29+ MediaStore and user-selected SAF only; verify
  no direct traversal outside authorized roots.
- Granular and selected-photo/video permissions: full vs selected-only
  grant, later revocation, partial libraries, and denied audio/document
  access; incomplete indexing must not imply absence or deletion.
- SAF-only access: tree grant, nested trees, revoked grant, renamed or
  moved documents, provider returning unknown length/mtime, slow and
  failing providers; all operations confined to granted documents.
- Removable SD: inserted/ejected during discovery, read-only media,
  unsupported filesystems, same-name collisions, provider-specific URI
  changes, and per-volume coverage accounting.
- Restricted/private storage: app-private directories of other apps,
  Android/data and Android/obb restrictions, inaccessible OEM stores;
  assert no bypass and no unauthorized recovery claim.
- User-visible recycle bins: separately test standard MediaStore trash
  rows and each OEM's actual visibility; do not generalize one OEM's
  result to another.

## Security invariants to assert in every matrix cell

No root, hidden APIs, shell access, broad storage bypass, private app-data
reads, or undocumented OEM integration. SAF authorization is scoped to
its granted tree. Revocation or inaccessible hosts invalidate unsafe
continuation and active-index completeness. Output publication is
non-overwriting; unsupported filesystems fail honestly. Tests must
verify originals and unrelated same-name files remain byte-identical.
