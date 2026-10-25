# Large-note storage and opening — 25 October 2026

## Implemented behavior

Schema 5 replaces whole-note ink JSON with a small revision manifest and immutable,
content-addressed page records. Existing schemas 1–4 remain readable. A write or
explicit checkpoint upgrades an old note; the original snapshot is copied and
verified as a `.legacy.json` recovery revision before replacing its manifest.
Older builds refuse schema 5. Reverting application code does not downgrade data.

The manifest retains page dimensions, backgrounds, ordered layers, and PDF asset
references. Each populated page points to a SHA-256-verified `.page` file. Editing
one page reuses unchanged page records. No note-wide 16 MiB ink limit remains:
limits are 16 MiB for metadata, 256 MiB for one page record, and 10,000 pages.
Legacy JSON reads allow 128 MiB. These are defensive bounds, not a claim that every
maximum-sized document fits every device.

Page record version 1 uses magic `NTIP`, ordered layer/stroke headers, stable IDs,
brush/color/size/epsilon/capture order, and fixed 32-byte samples. Samples retain
Float coordinates, Long elapsed time, pressure, tilt, orientation and presence/
interpolation flags. Null and zero remain distinct. Unknown record versions or
brush tags are refused. No vendor meshes become document truth.

Records are streamed, synced and verified before publishing the manifest. The
newest three revision files are retained; unreferenced blobs are reclaimed only
after successful publication, conservatively retaining files when reference
verification fails. Read-only mapped samples remain valid while an older open
revision references their mapping. Page headers and checksums are still read on
open; this is not fully lazy repository loading. Metadata memory scales with
stroke count, while sample objects are created on access.

Library listings read summaries without materializing strokes. Bulk page meshes
are prepared on a shared bounded background dispatcher, with cancellation and
stale-page checks before UI publication. Small incremental changes reuse existing
geometry. The storage references and prepared data are per-page so later multi-page
viewports need not change the persisted representation. Multi-page display itself
is not implemented by this change.

After a failed save or saturated save queue, additional content remains blocked,
but strictly content-reducing edits and Undo can proceed and retry persistence.
Retry also permits a same-revision format checkpoint. Saved still means verified
durable publication; a failed write does not advance that indicator.

## Verification on TCL, Android 16

All timings below are individual measurements, not percentile guarantees.

- A synthetic 300-page note contained **500 strokes × 67 samples per page**:
  150,000 strokes and 10,050,000 samples. The 328,719,990-byte payload saved in
  18.12 s, reopened in 8.57 s, and listed in 100 ms. All pages were populated.
- A synthetic 1,500-stroke fixture used 3,282,413 bytes of page records versus
  13,856,578 bytes of legacy JSON. Compact save/load took 235/89 ms; legacy
  encoding/double decoding took 1,442/4,281 ms in the same run.
- An explicitly supplied private recovery copy passed full semantic equality
  before/after migration. Legacy loading took 2,674 ms, migration 435 ms, compact
  loading 85 ms, summary listing 3 ms. Private contents and fixtures are not committed.
- Two 1,500-stroke renderer comparisons reduced main-thread page publication
  from 1,648/810 ms to 25/29 ms. Perfetto confirmed 3,000 new-path mesh builds on
  background threads, instead of the baseline's main thread. First-frame wall
  time, including Activity startup and geometry/render work, remained about
  1.5–2.8 seconds across runs; GPU/display-list work is not eliminated.

Local regression coverage includes packed-field preservation, notes above the
old limit, 300 populated pages, unchanged-page reuse, summary listing, same-revision
migration, corruption fallback, future-schema refusal, and reducing edits after
failed saves. Isolated device storage tests passed three cases; renderer tracing
passed its comparison case. Full local tests, lint and debug assembly passed.
An explicit private-note checkpoint and a separate fresh reopen also passed full
decoded document equality at the same revision on the installed updated app. A
newer source revision found during verification was preserved rather than replaced
with the earlier recovery copy; both recovery copies were retained privately.

Physical long-session writing and future multi-page memory behavior require
continued device review. This is not a claim of unlimited note size or instant
opening of hundreds of densely written pages.

## Follow-up: page display and return visits

The first storage milestone still rebuilt geometry when returning to a page and
created Android mesh-rendering resources during the first draw. A synthetic
1,500-stroke page (67 samples/stroke) took 2,230 ms to display initially and
1,089/1,072 ms on return in a same-window debug fixture. These measurements
include preparation through the first committed frame, excluding Activity startup.

The original follow-up retained prepared strokes and display-list chunks for at most two
inactive pages, additionally capped at 120,000 source samples and 4,000 strokes
in total. An individual page exceeding either cap is not retained. The active
page remains independent of those inactive-page limits. This is a workload bound,
not a precise native/GPU byte cap. Leaving the surface releases inactive entries.
Cache reuse requires the same immutable source stroke object; edits and Undo
refresh changed geometry. Temporary selection and eraser effects dirty affected
chunks before retention. Dimensions, viewport transforms, clipping and layer
order still come from the current page. Neither storage nor the note is changed.

For the app's opaque pressure pen, background preparation also derives filled
paths from the completed Ink mesh outlines using the pinned public geometry API.
Drawing those paths avoids creating thousands of Android mesh resources on the
UI thread. Translucent ink, wet ink and geometry-changing previews retain the SDK
renderer. Pressure geometry remains generated by the same Ink brush, not by
joining raw input points with a constant-width line. Meshes remain available for
exact eraser/lasso geometry. Preparation uses at most two shared CPU lanes and
reuses identical brush objects within each batch. Publication uses prepared
mesh bounds rather than scanning every sample.

The debug comparison with outlines displayed the initial dense page in 1,313 ms
and return visits in 60/45 ms; the cache alone had measured 2,065 ms initially
and 233/196 ms on return. These are individual observations, not p95 targets.
First-time preparation remains visible on uncached dense pages. The cache does
not survive process termination, prefetch all pages, or promise instantaneous
opening. PDF background rendering and whole-note repository opening are separate
costs; this follow-up specifically improves the handwriting display path.

Tests exercise recent-page reuse, eviction, same-identity replacement and Undo,
ordered preparation, translucent fallback, and hardware screenshot comparison
against the SDK renderer for pressure changes, dots and crossings. The appearance
comparison isolates colored synthetic ink from changing system chrome, waits for
settled frames, and allows only a small antialias edge tolerance. Synthetic images
were visually reviewed. The benchmark uses a separate test package and never
opens the user's library.

Final validation for the page-display follow-up: all local tests, `lintDebug`, and
`:app:assembleDebug` passed; the relevant isolated device run passed **43 tests**
(cache, hardware appearance, input/erasing, lasso and clipboard). The release
library fixture built with `-PinkTestBuildType=release
:engine:ink:assembleReleaseAndroidTest` passed its benchmark: first display 531 ms,
dense-page returns 27/24 ms, and small-page return 19 ms in that run. These release
fixture figures are additional observations, not an A/B comparison against the
older debug build or a guarantee for the full app. The installed review app is the
debug build. Android Studio sync and physical long-session stylus comfort were not
repeated as part of these automated checks.

The final release-fixture Perfetto trace recorded 1,550 mesh builds, all on workers
(the 1,500- and 50-stroke pages once each, with none rebuilt on return). Six
committed draw calls totalled 10.77 ms; the longest was 3.91 ms on the UI thread.
Keep the release/debug distinction when interpreting these figures. The earlier
cache-only debug trace had a first committed draw of 890 ms; it identified the
mesh-resource creation path that motivated preparing outlines.

The updated debug app was installed in place on the TCL tablet after a private
library backup. Its existing note reached the Saved state, and SHA-256 comparison
of every library file before installation versus after reopening confirmed no
content changes. No pages/strokes were removed or added for this window check.

## Adaptive window supersedes the original fixed cache

The fixed two-inactive-page/sample-count limits above describe the earlier
measurement baseline. The current implementation replaces them with a shared,
resource-sized centered window and prepares nearby pages before navigation.
See [adaptive page preparation](page-preloading.md) for the implemented policy,
final measurements, tests and limits. The storage schema and canonical ink are
unchanged.
