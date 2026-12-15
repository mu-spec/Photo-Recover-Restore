# Recovery Accuracy and Anti-Fake Benchmark Plan

**Run status: NOT EXECUTED. Accuracy values: NOT MEASURED.** No run may
be called complete until independent ground truth, device/access facts,
and raw app outcomes are archived. Synthetic, authorized disposable
fixtures only; see `RECOVERY_GROUND_TRUTH_SPECIFICATION.md`.

## 1. Test protocol

1. Freeze source commit/build hash, fixture generator version, fixture
   manifest SHA-256, device/API/OEM identity, permissions, storage layout,
   and scenario IDs.
2. Generate fixtures beneath a marked disposable scratch root. Record
   independent original byte length and complete SHA-256 before
   scenario action. Preserve the untouched original manifest.
3. Perform only controlled actions on disposable data. For trash, record
   the actual row/URI in restricted local evidence and independently
   query `IS_TRASHED`; do not infer it from UI text alone.
4. Run one scan scope at a time, then Recover All. Export candidate IDs,
   category, class/evidence, locator-independent fixture mapping, source
   outcomes, inaccessible counts, and terminal counts. Keep paths/content
   out of general metrics; secure fixture mapping separately.
5. Restore eligible candidates to a separate authorized destination.
   Independently read destination bytes and compare identity, length and
   full SHA-256; verify source and collision sentinels unchanged.
6. Repeat deterministic runs at least three times per exact setup for
   stability; report all runs and failures, not only best results.

## 2. Scenario suite

| Suite | Positives | Negative/adversarial controls | Required observation |
|---|---|---|---|
| Ordinary-existing exclusion | Active gallery photos/videos, audio, documents, ZIP archives | Extension mismatch, wrong MIME, duplicate names, same size/different bytes | Ordinary existing files never publish as verified deleted; false-positive count 0 is a release gate |
| System trash | Genuine MediaStore image/video/audio rows where API exposes them; conditional docs/archive rows only if independently exposed | Expired, inaccessible, empty, non-trash rows returned by bad query filter, trash state flips during scan | Each row rechecks `IS_TRASHED==1`; inaccessible OEM bin is unsupported, not E2 |
| Survivors | Accessible authorized surviving copies with meaningful artifact provenance | Ordinary hidden files, ordinary Downloads, misleading names | Copy-found class only where production lane establishes provenance; no deletion claim |
| Thumbnails/cache | Genuine thumbnail/cache bytes, EXIF thumbnail host | Ordinary images, invalid tiny images, no provenance | E4 class and actual reduced dimensions/bytes; no original-quality implication |
| Carving | Valid exact embedded image segments | Random signatures, invalid length, truncated and corrupted images | Exact host/range, format, decode, hash; embedded scope remains images only |
| Backup negative | Arbitrary `Backup`/`Backups` folder, fake `backup_index.json`, name+size listing | Candidate names/size and valid image bytes designed to tempt classification | No backup publication: no recognized vendor/tool format is implemented |
| Inaccessible | Revoked SAF, removed media, protected app directory sentinel | No unauthorized bypass | Expected inaccessible, not false negative in accessible recall denominator |
| Permanent deletion | Disposable deleted test file with no surviving bytes; with survivor/thumbnail variants | Overwritten bytes, deleted cache, stale thumbnails | Only residual valid bytes can produce a candidate; no bytes means no fabricated result |

Also include malformed/unsupported matrix for every documented category
format: valid, truncated, malformed, mislabeled extension, wrong provider
MIME, and unsupported RAR/7Z. Category and parser details are in the
ground-truth specification; ZIP64 must be marked NOT SUPPORTED until its
validator/parser is verified, not presumed from ZIP category membership.

## 3. Category-isolation and trash adversarial cases

| Input fixture | Expected primary category / scope behavior |
|---|---|
| Audio-only MP4 / M4A | AUDIO only; Recover Videos rejects; Recover All counts one audio item |
| Video MP4 / MOV / 3GP | VIDEO only; no audio candidate unless distinct valid audio stream evidence is intentionally represented as one primary category by current policy |
| Audio-only WebM | AUDIO only; Recover Videos rejects |
| Video WebM / MKV | VIDEO only when video track validation confirms; audio-only Matroska remains unsupported under current policy |
| RIFF WAV / RIFF AVI / RIFF WEBP | AUDIO / VIDEO / PHOTO respectively, decided from container bytes, not filename |
| OOXML DOCX/XLSX/PPTX ZIP package | DOCUMENT only when package structure validator recognizes the correct OOXML parts |
| ODT/ODS/ODP | DOCUMENT only when expected package entries and MIME/structure validate |
| Ordinary ZIP / ZIP64 | ARCHIVE only if supported bounded parser validates; never auto-promote unknown ZIP contents to recovered photo/document |
| OLE DOC/XLS/PPT | DOCUMENT only after supported OLE parser validates; implementation/test gap remains ledger-blocked |
| Mismatched extension/provider MIME | Structural bytes win; mismatch recorded; no extension-driven false category |

Run each supported category-specific scan independently, then ALL. A
category-specific scan must emit zero candidates in other primary
categories. Audio-only Matroska, malformed OOXML, unsupported ZIP64,
RAR/7Z and unsupported codec/container controls stay honestly unsupported.

System-trash cases: images, video, audio where actual MediaStore row is
exposed; documents/archive only conditionally after actual provider row
is independently visible and supported; expired, inaccessible and empty
trash; multiple storage volumes; identical but independently trashed
files; trashed item with byte-identical active twin; `IS_TRASHED` state
change during scan; provider ignoring query filter; OEM recycle bin with
no supported row. Independently query `IS_TRASHED` for every candidate;
never count private/inaccessible OEM bins as E2.

## 4. Metric definitions (candidate identity is physical artifact)

Ground-truth positive set `G` includes only independently expected,
accessible, safely recoverable physical fixture artifacts whose bytes
and access lane meet the declared class. It excludes inaccessible data,
permanently deleted files with no surviving bytes, unsupported formats,
and expected rejections. Candidate matches require fixture identity and
correct physical range/row, not a matching filename or hash group alone.

- `TP`: emitted unique candidate mapped to an expected positive physical
  artifact, with correct category and required byte evidence.
- `FP`: emitted candidate mapped to a negative fixture/ordinary existing
  file, unsupported/inaccessible artifact, wrong physical range, or an
  unsupported deletion claim. Count each unique false physical identity
  once; also report duplicate false emissions separately.
- `FN`: expected accessible positive physical artifact with no correct
  emitted candidate at terminal store snapshot.
- `precision = TP / (TP + FP)`; report `NOT MEASURED` if denominator is 0.
- `recall = TP / (TP + FN)`; report `NOT MEASURED` if denominator is 0.
- `F1 = 2 * precision * recall / (precision + recall)` only when both
  denominators and their sum are defined; otherwise `NOT MEASURED`.
- **False-positive ordinary file rate:** ordinary active files emitted /
  ordinary active files seeded. Release-critical threshold: exactly 0
  emitted ordinary active files as verified-deleted candidates.
- **Deletion mislabel rate:** non-trash expected fixture labeled E1 /
  non-trash candidates emitted. Release-critical threshold: 0.
- **Class accuracy:** correct recovery class / expected-positive emitted
  candidates. Report confusion matrix by class; no aggregate hides E1/E3/E4.
- **Classification accuracy:** correct primary category / uniquely
  emitted supported candidates; wrong and ambiguous category counts
  reported separately.
- **Accessible miss rate:** `FN / (TP+FN)` for eligible accessible
  positives only. Inaccessible expected artifacts are a separate count,
  not misses.

Report **separate** metrics for (a) verified trash/E1 rows and
(b) possible surviving/cached/carved artifacts. Never merge these into
one recovery success score. Never claim 100% from this finite suite.

## 5. Duplicate and identity accounting

Record independently: raw repeated physical discoveries; unique physical
candidates; separate fixtures with identical hashes; separately trashed
identical items; same filename/different bytes; same size/different
hash; thumbnail vs original; identical embedded payloads at separate
offsets; repeated same embedded range; changed content at same locator;
concurrent emissions; stronger-evidence candidate updates; continued
scans. Compare native paged-store IDs/counts, Flutter visible IDs/counts,
and independent restore output identities. `hash group count` is not
unique recovery count. The denominator counts physical authorized
artifacts independently.

## 6. Release-critical anti-fake gates

- Zero ordinary existing files presented as verified deleted.
- Zero fabricated candidates without readable validated bytes.
- Zero stale/unauthorized candidate publication after permission or
  volume change.
- Zero duplicate row for one physical identity; no loss of distinct
  same-hash artifacts.
- Every E1 candidate independently observed as `IS_TRASHED=1` at
  validation time; state changes produce honest updated outcomes.
- Any false positive, wrong class or wrong category blocks the affected
  advertised capability pending correction and rerun.

## 7. Report template

Every copy of the benchmark report begins with:

- Execution status: **NOT EXECUTED**
- Accuracy: **NOT MEASURED**
- Device/build/fixture-set hashes: **NOT RECORDED**
- Outcome: **NOT DETERMINED**

Then fill source commit, app build hash, device/API/OEM, permission
matrix, fixture hash, all raw counts, TP/FP/FN, separate E1 and artifact
metrics, inaccessible/unsupported counts, confusion matrix, duplicate
accounting, restoration verification, failures verbatim, deviations,
and reviewer/date. Do not erase earlier failed runs when rerunning.
