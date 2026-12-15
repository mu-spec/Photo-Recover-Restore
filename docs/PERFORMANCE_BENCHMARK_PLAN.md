# Performance and Resource Benchmark Plan

**Status: NOT EXECUTED. All performance values: NOT MEASURED.** Phase 9
timing metrics are available only as source instrumentation; this plan
adds no fabricated results. Targets below are engineering objectives,
not guarantees and never grounds for truncating legitimate work.

## 1. Controlled workload tiers

Use deterministic generated fixture sets with declared exact file count,
category mix, total bytes, file-size distribution, malformed ratio,
source visibility, and hashes. These tiers are protocol definitions;
actual bytes and elapsed times are recorded by each run.

| Tier | Fixture envelope | Purpose |
|---|---|---|
| Small | 250 files; 250 MiB total; 70% photo, 10% video, 5% audio, 10% documents, 5% archives | Startup and basic correctness overhead |
| Typical | 2,000 files; 4 GiB total; balanced common phone mix, 1% malformed | Representative phone workload and first-result latency |
| Large | 10,000 files; 32 GiB total; media-heavy, 3% malformed | Store/list scalability and long traversal |
| Very large | 30,000 files; 128 GiB total, volume permitting; 5% malformed | Stress throughput, memory bounds and cancellation |
| Low-memory | 2,000 files; 4 GiB; run on device with recorded available RAM under controlled state | OOM/stability, decoder pressure, scrolling |
| Large-file | 3 disposable files at 512 MiB, 2 GiB, and device-supported larger size; hash-deferred paths where applicable | Streaming, anchor hashing, restore integrity and cancellation |
| Slow removable storage | 2,000 files / 8 GiB on measured portable SD; record filesystem/read-only/ejection state | Slow I/O, volume loss, no hard-link support |
| Slow SAF provider | 1,000 files / 2 GiB under an authorized provider/tree; record per-operation delays and metadata availability | Backpressure, provider cancellation and metadata uncertainty |
| Mixed-category | 5,000 files / 16 GiB, category-balanced including ambiguous shared containers | Scope isolation and one-category-one-class behavior |
| Malformed stress | 10,000 files / 8 GiB with 20% malformed/truncated/unsupported, deterministic hostile headers | Parser bounds, exceptions, no fake results, cancellation responsiveness |

Tier envelope values are fixed test design inputs, not claims that all
devices have storage capacity. If unavailable, record the exact reduced
workload and label it a different run; do not silently substitute.

## 2. Measurement table

| Measurement | Method / source | Status / cautions |
|---|---|---|
| Scan initialization | Add monotonic duration from accepted start to source scheduling (source metric key) | Instrumentation prepared in Phase 10; NOT MEASURED |
| Time to first genuine candidate | Existing `first_candidate_ms`, measured from monotonic session start after PublicationGate/reconciliation | Code present; NOT MEASURED on device |
| Time to first visible result | Device/UI frame timestamp tied to fixture candidate ID; compare event time vs rendered frame | Requires owner device harness; NOT measured by native metric alone |
| Total scan duration | Existing terminal elapsed time and `scan_total_ms`; compare monotonic elapsed | NOT MEASURED |
| Per-source duration | Existing `source:<id>_ms` | Code present; NOT MEASURED |
| Candidate validation | Existing `invariant_validation_ms`; source-level parser/hash timings reported separately where instrumented | NOT MEASURED; beware aggregated total |
| Hashing | Record total full-hash duration and byte count per source/continuation/restore; no URI/path | Add keys only if source can distinguish measured work; NOT MEASURED |
| Carving | `carving_ms`, inspected bytes, attempts, budget/incomplete counts; continuation full-container fingerprint bytes included | Requires added/source instrumentation; NOT MEASURED |
| Preview | Existing `preview_ms`, requests/coalesced count; include decode workload and visible row | Code present; NOT MEASURED |
| Candidate store | Instrument operation counts and measured add/update/page elapsed with bounded aggregates; no candidate IDs | Phase 10 test harness planned; NOT MEASURED |
| Restoration | Existing `restore_copy_ms`, `restore_hash_ms`, restore item count; record actual bytes copied and bytes read across complete destination verification-hash passes | Verification bytes may count the same output more than once when both temporary and published destinations are independently hashed; no paths; NOT MEASURED |
| Cancellation latency | Request timestamp to native terminal and final UI state; monotonic clock; operation stage | Add source-level instrumentation/test seam; NOT MEASURED |
| Peak combined heavy operations | Existing shared-budget high-water metric, max 4 | Code-level bound; runtime result NOT MEASURED |
| Peak memory | Android process PSS/RSS sampled at a fixed interval with API/tool/version recorded | Platform measurement; not inferred from heap limit; NOT MEASURED |
| UI responsiveness | Frame-time/jank trace during repeated fling/filter/select/preview | Physical device/profile run required; NOT MEASURED |
| Battery / thermal | Start/end battery temperature, state-of-charge, ambient/charging state; same setup and cooldown | Confounded metric; report raw readings; NOT MEASURED |

Performance export must contain only aggregate keys, workload IDs,
category counts, durations, byte totals, concurrency and device/build
metadata. Never export filenames, paths, URIs, content hashes or personal
content. The ground-truth mapping stays local and separately protected.

## 3. Protocol and conditions

- Use the exact same device, OS/OEM build, permission mode, fixture
  manifest, storage state and scan scope for compared runs. Record free
  storage, battery, thermal state, charging, background apps and whether
  indexes/caches are warm or cold.
- Run warm/cold conditions separately; perform at least three runs per
  cell after cooldown, keep all runs including failures, report median,
  range and each raw run. Do not claim statistical significance from a
  tiny sample.
- Record missed target values exactly. First genuine results ~2–5 s and
  typical complete scans ~10–15 s remain targets only. No artificial
  result caps, premature end, weakened validation, sampled hashes or
  omitted inaccessible work are allowed to make targets look better.
- Cancellation scenarios include each pipeline stage and report request
  → native terminal latency, Flutter finalization latency, work still
  completing, and irreversible system operations.
- Validate UI memory/scroll for 10,000 visible-store entries with lazy
  list; counts/page reconciliation must still match the native store.

## 4. Benchmark report template

- Status: **NOT EXECUTED**
- All timing/memory/battery values: **NOT MEASURED**
- Device/API/OEM/build/fixture hash: **NOT RECORDED**
- Workload tier and exact actual file/byte/category counts:
- Permission/access state and storage conditions:
- Run number / warm-cold / start-end thermal and battery:
- Initialization / first candidate / first visible / total scan:
- Per-source timings / validation / hash / carving / preview / store:
- Restoration bytes and durations:
- Cancel request/terminal/UI latencies:
- Peak concurrency / memory method and samples / UI frame results:
- Targets passed/missed (report both, no premature termination):
- Failures and deviations verbatim:
- Outcome: **NOT DETERMINED**
