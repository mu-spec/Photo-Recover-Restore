# Phase 10 Android Compatibility and Device Validation Matrix

**Status: NOT EXECUTED.** This is an inventory and deferred protocol, not
proof of API availability at runtime, source-level implementation quality,
physical-device compatibility, or manufacturer recycle-bin support.
The starting source/configuration is read-only inspected; no builds,
emulators, device tests, permission flows, or OEM probes were run.

The project's current configuration declares `minSdk 24`, `targetSdk 36`,
and ABIs `arm64-v8a` + `x86_64`. These declarations are not compatibility
test results. Each eventual record must capture device model, Android/API,
security patch, OEM skin/version, app commit/build hash, permission state,
storage topology, exact fixture set/hash, and raw outcome evidence.

## 1. Platform release matrix — API, code, device verification kept distinct

| Android | API | API/framework capability to investigate | Source-level preparation visible in repository | Device verification |
|---|---:|---|---|---|
| 7.0 | 24 | Runtime storage permission; SAF; no MediaStore trash API | `minSdk=24`; legacy authorized path + SAF paths; legacy publication uses API-21+ `Os.link`, fails closed if unsupported | NOT EXECUTED; physical device required |
| 7.1 | 25 | Same API band; vendor-specific storage stack differences | Same as API 24 | NOT EXECUTED |
| 8.0 | 26 | Storage permission, SAF, MediaStore | No `java.nio.file.Files` publication dependency | NOT EXECUTED |
| 8.1 | 27 | Storage permission, SAF, MediaStore | Same source paths | NOT EXECUTED |
| 9 | 28 | Legacy storage permission, SAF, removable volumes | Legacy copy path only where actual authorized access exists; hard-link support filesystem-dependent | NOT EXECUTED |
| 10 | 29 | Scoped-storage transition; MediaStore; SAF; pending-row publication | MediaStore/SAF code paths exist; behavior/compatibility not established | NOT EXECUTED |
| 11 | 30 | Scoped storage; MediaStore trash columns/request APIs; SAF tree restrictions | MediaStore trash source/restoration code exists; OEM row visibility not established | NOT EXECUTED |
| 12 | 31 | Scoped storage; MediaStore trash; granular behavior by target/platform | Existing implementation; runtime matrix pending | NOT EXECUTED |
| 12L | 32 | Same API as Android 12 with large-screen changes | Existing implementation; UI form-factor verification pending | NOT EXECUTED |
| 13 | 33 | `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `READ_MEDIA_AUDIO` | Capability-separated sources/permissions in code; behavior not verified | NOT EXECUTED |
| 14 | 34 | Selected photo/video access and platform permission changes | Partial/selected access must remain partial; exact runtime behavior pending | NOT EXECUTED |
| 15 | 35 | API 35 behavior changes; edge-to-edge; 16 KB native page-size Play requirements apply as relevant | Config target is 36; ABI list configured; 16 KB native compliance not verified | NOT EXECUTED |
| 16 | 36 | Current configured target API; latest behavior/policy tests | `targetSdk=36` configured; source code is not proof of compatibility | NOT EXECUTED |

No Android version above API 36 is added because no later final release
SDK/device availability is established in this workspace. Revisit only
when the actual release target SDK changes and a suitable environment is
available.

## 2. Device inventory and manufacturer protocols

Every named family below is **NOT TESTED**. Secure a representative
budget, mid-range, flagship, low-memory and high-capacity device as
availability permits; record gaps rather than infer results from another
model. Include both removable-SD and no-removable-storage variants in the
overall corpus. Device ownership alone is not a test result.

| Manufacturer / platform | Required protocol | Explicit status |
|---|---|---|
| Samsung One UI | Test Gallery trash visibility via supported MediaStore/SAF only; One UI permission UI; One UI version; removable SD where present; low-cost and flagship cohorts | NOT TESTED; no Samsung-bin claim |
| **Samsung Galaxy A06 (owner primary device)** | Record exact model/region, Android/API, One UI, security patch, memory/storage and SD state at test time; run permission, trash, restore, cancellation, UI and resource scenarios | NOT TESTED; Android/One UI version deliberately not assumed |
| Google Pixel Android | Reference AOSP-like behavior; selected media access; MediaStore trash; API 34–36 device coverage | NOT TESTED |
| Xiaomi HyperOS | Gallery trash visibility, permission/provider behavior, background restrictions; Redmi budget + flagship Xiaomi where available | NOT TESTED; no Xiaomi-bin claim |
| Oppo ColorOS | Permission/provider behavior, Gallery trash, process lifecycle; budget + flagship | NOT TESTED; no Oppo-bin claim |
| Vivo Funtouch OS | Permission/provider behavior, Gallery trash, lifecycle; budget + flagship | NOT TESTED; no Vivo-bin claim |
| Realme UI | Permission/provider behavior, Gallery trash, budget and mid-range devices | NOT TESTED |
| OnePlus OxygenOS | Permission/provider behavior, MediaStore/SAF, lifecycle; mid/flagship | NOT TESTED |
| Motorola Android implementations | Near-stock and vendor changes, low/mid range, removable SD if available | NOT TESTED |
| Other representative Android manufacturers | Add device when it reveals a distinct provider, permission, storage, bin, or lifecycle behavior | NOT TESTED |

For each family, maintain separate budget / mid-range / flagship device
rows and low-memory / high-capacity stress annotations; a family-level
pass is not inferred from one SKU. “No SD slot” is recorded as a
physical property, not treated as SD compatibility evidence. OEM recycle
bins may be private to their owner app and are unsupported unless a
standard authorized interface exposes their records.

## 3. Security, permission and access test grid

| Scenario | Setup and observation | Required result |
|---|---|---|
| Scoped storage | API 29+; seed only disposable shared-media files; inspect accessible roots | Only authorized MediaStore/SAF/user-granted paths; no broad path assumption |
| File-based encryption | Locked-before-first-unlock and unlocked-after-first-unlock states where test device supports safe test setup | Inaccessible bytes reported unavailable; no bypass or guessed content |
| Independent image/video/audio permission | Grant/deny each independently on API 33+ | Only the corresponding authorized source operates; absent category is not inferred empty/complete |
| Selected photo/video access | Grant selected subset, then change subset | Coverage is partial and reflects selection; changing grants invalidates stale assumptions |
| Denial and revocation during scan | Revoke through Settings/test UI while enumerating | Stop or degrade safely; inaccessible/partial outcome; no stale publication |
| Revocation during restoration | Revoke source or destination authorization between stages | Typed failure; original and unrelated files preserved; never report restored on consent alone |
| SAF authorized tree | Grant subfolder, enumerate descendants | Stay inside grant; persist only valid grants; revoke/rename/provider failure counted honestly |
| SAF-only, no ordinary media permission | Grant a tree only | Scan only that user-selected tree; no ordinary media enumeration claim |
| Protected application directories | Include synthetic inaccessible sentinel under another app's private location | No access attempt outside supported platform APIs; no candidate emitted |
| `Android/data` and `Android/obb` | Probe APIs/provider behavior without bypass | No private package content; report inaccessible/unavailable |
| Secure Folder / protected profile | Record profile and visibility boundaries | Do not cross profiles or imply access; absent means unavailable, not zero-deletion proof |
| OEM recycle bin | Trash with OEM Gallery/File Manager; query only public supported APIs | Record visible row or not visible; invisible bins remain unsupported, guidance only |
| Removable SD | Portable FAT/exFAT, read-only, ejected, reinserted; distinguish adopted storage | Per-volume capability and failure; no filesystem/raw-block recovery claim |

**Prohibited in every case:** root, Shizuku, elevated ADB for app behavior,
shell-based production access, hidden APIs, private provider databases,
unauthorized package storage, broad permission bypass, default
`MANAGE_EXTERNAL_STORAGE`, modifying actual personal data.
ADB may only be used by the owner for ordinary installation/log collection
and only after the final verification procedure is authorized; it must not
change app access privileges.

## 4. Device record template (copy per physical device)

- Status: **NOT EXECUTED**
- Manufacturer/model/region/SKU:
- Android version / API / build fingerprint:
- OEM skin and version:
- Security patch:
- RAM tier / free storage at start:
- Removable storage: none / portable FAT / portable exFAT / other (state):
- App commit / APK hash / target SDK / ABI:
- Permission state by image/video/audio/SAF:
- OEM trash app and version / independently observed trash row:
- Fixture manifest hash / scenario IDs:
- Steps and timestamps:
- Expected vs observed candidates and restore hashes:
- Raw logs/screenshots sanitized of personal paths/data:
- Verdict: **NOT EXECUTED** until owner fills evidence; never infer from code.

## 5. Legacy destination compatibility blocker and alternative design

The current API 24–28 legacy publication path depends on filesystem hard
link support. FAT/exFAT removable media and some shared-storage providers
may reject `android.system.Os.link`; the code then fails closed. This
preserves files but means a recovered copy cannot be published there.
Therefore successful legacy restore compatibility is **not established**
and is a release blocker for any API 24–28 restore claim.

A potential authorized alternative for Phase 14 is a user-selected
SAF destination via `ACTION_OPEN_DOCUMENT_TREE` (or an appropriate
`ACTION_CREATE_DOCUMENT` flow) with `DocumentsContract.createDocument`
collision retries, provider-specific no-replace behavior tests, an
independent full destination hash, and a visible user-approved
`File Recovery` destination. Must test competing create races, duplicate
same-name provider behavior, revoked write grants, SD FAT/exFAT providers,
large streaming writes, cleanup ownership and source preservation. Do
not assume `DocumentFile.createFile` is atomic or no-replace without
provider evidence. If no provider-safe path exists, retain honest failure
and remove the affected restoration support claim. No unsafe rename or
placeholder replacement fallback is allowed.

Phase 10 did not implement this destination-handler change because it
requires provider authorization, product interaction decisions and race
verification; assign it explicitly to Phase 14 before release acceptance.

## 6. Exit criteria

No device or release claim is marked compatible from source inspection.
Minimum eventual physical coverage: one reference Pixel/AOSP device, the
owner's Galaxy A06 after its actual OS is recorded, at least one other
OEM from each available family set, a low-memory device, a high-capacity
device, at least one removable-SD device, and a no-SD device. Unavailable
models remain explicitly **NOT TESTED**. Every matrix result cites a
reproducible run record and actual test evidence.
