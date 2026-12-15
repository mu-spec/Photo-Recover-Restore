# Universal Restoration Integrity Validation Plan

**Status: NOT EXECUTED. Byte-integrity results: NOT MEASURED.** All
restoration scenarios use only synthetic or expressly authorized
synthetic disposable files. Never move, delete, overwrite or alter real
personal data.

## 1. Method per item

For each eligible independent candidate, capture the authoritative
candidate identity and expected method from the ground-truth manifest.
Before restoration independently record the source availability and full
hash when permitted; for deferred discovery hash, record explicitly that
there was no discovery-time full hash. Restore to a separate authorized
destination. After completion, independently open the destination and
record exact saved filename, full byte length, full SHA-256, format
identity, output URI only in protected local evidence, and customer
outcome. Assert the source sentinel remains byte-identical and any
pre-existing same-name sentinel remains byte-identical. Consent is
necessary where required but never sufficient evidence of success.

For every reported successful item assert: (1) correct independent
candidate identity; (2) correct method; (3) destination exists and can
be read; (4) saved filename recorded; (5) complete length; (6) complete
SHA-256 against applicable anchor; (7) format/category correct; (8)
source preserved; (9) unrelated file not overwritten; (10) UI outcome
matches native per-item result. A failed output is never represented as
RESTORED. For deferred hash, do not claim equality with discovery-time
bytes; the full pre-copy anchor and streaming-copy equality establish
only restoration-time source/copy consistency.

## 2. Required route matrix

| Route / case | Expected method and independent proof |
|---|---|
| Original-location MediaStore trash | System consent followed by row state recheck, authorized current stream hash vs scan anchor, exact row identity; consent approval alone fails the assertion |
| Surviving file copy | `RECOVERED_COPY`; pre-copy source anchor + copy-stream hash/length + destination re-read + final-published locator re-read |
| SAF source copy | Same byte proof, tree grant revalidated, revocation failure honest |
| Thumbnail | `THUMBNAIL_COPY`; true thumbnail dimensions/length and hash, never claim original-resolution recovery |
| Cache copy | `CACHE_COPY`; actual source bytes, destination proof and honest source class |
| Embedded image extraction | Exact host + offset + length; revalidate range, full SHA-256; saved bytes equal exact range; embedded media remains image-only |
| Document/archive copy | Supported validated format only; ZIP/ZIP64 distinction; CRC/package safety; unsupported RAR/7Z never successful |
| Large-file copy | Streaming source/copy/destination hashes; memory stays bounded; cancellation checks each chunk |
| Mixed-category batch | Each item correct category/method/result; cancellation/partial batch accounting; duplicate independent identities retained |

## 3. Source changes and races

Prepare same-size byte mutation before copy; content mutation during
copy; unreliable or unchanged timestamp with changed bytes; source
removed/ejected; SAF authorization revoked; permission revoked during
source opening; destination tampered during publication; destination
hash mismatch; stale trash state; independent identical files; same-name
collision; concurrent same-name publication; MediaStore provider
filter ignored; journal write/capacity/corruption interruption; and
reconciliation after process interruption. Each case must assert no
unrelated deletion or overwrite. Once a final output is published,
cleanup must never guess at a path that could have become unrelated.

## 4. Journal interruption matrix

| Cut point | Required startup/final outcome |
|---|---|
| Before PREPARED durable acknowledgment | Destination creation not called; prior durable journal preserved |
| Capacity full / write rejected | Refuse new destination; no eviction of non-terminal record |
| Corrupt/truncated AtomicFile generations | AtomicFile recovery may select last valid backup; if no valid generation, fail closed and do not treat as empty journal |
| After PREPARED, before allocation | deterministic owner record permits only exact owned staging lookup; no broad sweep |
| During copy | delete only confirmed owned incomplete staging output; failed cleanup remains retryable |
| After verified journal, before publish | verify journal hash/length; publish safely or clean only owned staging |
| During hard-link/MediaStore publication | never overwrite; inspect journal + exact owned locators; preserve any valid published output if state is ambiguous |
| After publish, before PUBLISHED/COMPLETED | independently hash final output; preserve valid output; mark persistence failure/retry; never delete by guessed same-name path |
| During cleanup/reconcile after grant revoke | retain for retry; no unrelated path touched |

Review Android `AtomicFile.finishWrite` semantics on the final compile/API
matrix and test process interruption at each cut point. A normal return
from `finishWrite` plus `fd.sync` is the application-level persistence
signal; the plan requires a readback/corruption exercise before release.
If durable directory metadata or atomic-file backup guarantees remain
ambiguous on a target filesystem, retain a release blocker rather than
claiming power-loss durability. `AtomicFile` compatibility is app-private
journal storage; never move the journal to external/shared storage.

## 5. Report template

- Status: **NOT EXECUTED**
- Restoration results: **NOT MEASURED**
- Device/build/fixture set: NOT RECORDED
- Route/method/candidate truth IDs:
- Source anchor mode: scan-time hash / deferred; NOT RECORDED
- Destination URI/name / length / SHA-256: NOT MEASURED
- Source preservation sentinel: NOT MEASURED
- Collision sentinel: NOT MEASURED
- Journal phase/interruption/recovery: NOT EXECUTED
- Per-item app outcome vs independent outcome:
- Failures/deviations/raw sanitized evidence:
- Release verdict: **NOT DETERMINED**
