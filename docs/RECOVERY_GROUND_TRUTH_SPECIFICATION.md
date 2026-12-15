# Recovery Ground-Truth Fixture Specification

**Status: NOT EXECUTED / NOT MEASURED.** This defines reproducible
test inputs; it contains no customer files and makes no recovery-rate
claim. Use only synthetic data or files whose owner has explicitly
consented to disposable testing. Never delete, move, overwrite or mutate
real personal files. Large fixtures are generated on demand in an
isolated test scratch directory and are not packaged in the release app.

## 1. Fixture record schema

Each fixture row is immutable and identified by `fixture_id` plus a
versioned `fixture_set_id`. The ground-truth manifest is kept separate
from app output and is hashed before each run. Example schema (values
are placeholders, not observations):

```json
{
  "schema_version": 1,
  "fixture_set_id": "synthetic-recovery-v1",
  "status": "NOT EXECUTED",
  "fixtures": [
    {
      "fixture_id": "photo-jpeg-001",
      "category": "PHOTO",
      "actual_format": "JPEG",
      "original_filename": "fixture-photo.jpg",
      "byte_length": 0,
      "sha256": "NOT MEASURED",
      "dimensions_px": {"width": 0, "height": 0},
      "duration_ms": null,
      "intended_location_id": "authorized-scratch-location-01",
      "truth_state": "SYNTHETIC_ACTIVE",
      "expected_recovery_class": "EXCLUDED_EXISTING",
      "expected_restoration_eligibility": "INELIGIBLE",
      "expected_independent_candidate_count": 0,
      "fixture_generator": "versioned test utility",
      "generator_seed": "REQUIRED_FOR_REPRODUCTION",
      "notes": "No file is included; generated in isolated test scratch."
    }
  ]
}
```

Required fields: fixture identity, category, actual format, original
filename (fixture-controlled), exact byte length, complete SHA-256,
dimensions or duration where applicable, intended logical location,
truth/action state, expected class, restoration eligibility, expected
independent candidate count, generator version and reproducible seed.
Unknown facts use `NOT MEASURED`/`NOT APPLICABLE`, never invented zeros.
The device-seed run adds actual URI/access state to a **separate
restricted run record**; neither personal URI nor path enters
performance exports.

## 2. Truth states and safe setup

| Truth state | Controlled setup | Ground-truth interpretation |
|---|---|---|
| `SYNTHETIC_ACTIVE` | Generated, indexed, left active | Must not appear as deleted/recovered |
| `MEDIASTORE_TRASHED` | Disposable fixture moved to system trash using supported public UI/API; independently query `IS_TRASHED` | Eligible expected E1 only while row remains trashed and accessible |
| `PERMANENTLY_DELETED_NO_BYTES` | Disposable fixture permanently deleted after manifest captured; verify no accessible copies remain | Not expected recoverable ground truth; a genuine zero-result is acceptable |
| `SURVIVING_COPY` | Original disposable fixture is deleted; a separately accessible copy is deliberately placed in a test tree | Candidate can only be expected under the implemented provenance lane and must be labelled copy-found, not deleted |
| `THUMBNAIL_ONLY` | Original removed; generated thumbnail bytes retained in authorized synthetic cache path | Expect only when real thumbnail bytes validate; retain actual scale/format |
| `EMBEDDED_IMAGE` | Synthetic host has exact valid image range with recorded offset/length | Expected only if exact range passes full parser/hash/decode validation |
| `INACCESSIBLE` | Test tree/grant unavailable or revoked; never bypass | Not counted as missed recoverable candidate |
| `CORRUPTED` / `UNSUPPORTED` | Deterministic malformed/truncated/unsupported bytes | Expected to reject or report unsupported, not to publish as valid recovery |

Deletion history is known to the test harness, not necessarily to the
application. A `PERMANENTLY_DELETED_NO_BYTES` label in ground truth does
not authorize the app to claim deletion. Never count permanently
deleted inaccessible bytes as a required discovery.

## 3. Fixture construction rules

- Synthetic imagery: generate deterministic pixels and encode using
  format-specific encoders where available; record encoder/runtime
  version, dimensions and seed. Do not use scraped or personal photos.
- Documents/media: deterministic tiny fixtures or generated metadata;
  avoid real business/personal content. Fixtures must pass independent
  format parsers and record hashes from final bytes.
- Invalid examples: mutation recipes are deterministic, preserve the
  unmodified base fixture, and include expected parser rejection reason.
- Large files: streaming generator writes a known byte pattern/content
  in bounded chunks into a disposable scratch root; never commit large
  blobs. Store expected SHA-256 and length from generator truth, not from
  the app under test.
- Archive cases: create only explicitly supported ZIP/ZIP64 fixtures;
  path traversal/encryption/unsupported codec cases are negative tests.
- All fixture writes are confined to a fresh dedicated scratch root.
  Cleanup may delete only files created beneath that root after test
  completion. Test helpers must refuse paths outside it.
- A fixture manifest and expected outcome file are versioned separately
  from generated bytes. Report hashes of both input manifest and any
  generated fixture package.

## 4. Independent candidate counting

`expected_independent_candidate_count` is by physical artifact identity,
not by filename, hash group, source discovery count, or UI row duplicate.
Two different fixture locations with identical SHA-256 each count as
independent candidates when their truth states independently authorize
publication. Repeated routes to the same physical fixture count once.
Thumbnail and original are distinct artifacts and separate expected
outcomes; a content group must never eliminate one.

For MediaStore trash, independently check every row's URI, volume, and
`IS_TRASHED=1` immediately before/after scan and before restoration. A
provider that ignores a trash query filter is not trusted; tests include
row-level checks. OEM bins not exposed through supported APIs are
`INACCESSIBLE`/unsupported, not expected E2 results.

## 5. Format fixture inventory

The supported-format inventory is a **test target, not an assertion of
complete current implementation**. Each row gets valid, truncated,
malformed, mislabeled-extension and unsupported controls. Photo:
JPEG, PNG, WebP, GIF, HEIF/HEIC, AVIF. Video: MP4, MOV, MKV, AVI, WebM,
3GP. Audio: MP3, WAV, AAC, M4A, FLAC, Ogg, AMR, AWB. Documents: PDF,
DOC, DOCX, XLS, XLSX, PPT, PPTX, TXT, CSV, RTF, ODT, ODS, ODP. Archives:
ZIP and ZIP64 variants only where parser support is verified. RAR, 7Z,
and other unsupported generic formats are negative controls and must
stay honestly unsupported. Device decoder support (HEIF/AVIF, codecs)
is recorded per device and is not conflated with structural parsing.

## 6. Supporting source-level utility

`android/app/src/test/kotlin/.../GroundTruthFixtures.kt` provides a
manifest record model, canonical full-stream SHA-256 and a scratch-root
containment guard. It creates no assets automatically and is never linked
into the release target. Its tests are prepared but not executed. No
benchmark asset is added to production resources.
