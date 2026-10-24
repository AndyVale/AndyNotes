# Indexed erasing — 23 October 2026 review milestone

## Implemented behavior

Both erasers query a derived page-local bounding-volume tree. Leaves cover at
most 32 source segments (or a single dot); nominal brush radius expands their
bounds. A swept eraser bounds query selects candidates before exact geometric
intersection/clipping. Median partitioning avoids repeatedly sorting boxed
coordinates. The index is prepared on a background worker during page publication,
not synchronously on first contact. It is cached by immutable page identity and
replaced after edits; it is never serialized.

Regular erasing unions removed intervals in each original segment's parameter
space. Repeated passes do not repeatedly split and interpolate fragments. Retained
observed samples and source brush/capture order are preserved; new cut boundaries
remain interpolated samples. This retains the existing nominal-width capsule
semantics, rather than introducing experimental mesh subtraction.

One adapter-owned worker processes ordered batches, including historical sweeps.
Frame requests coalesce preview work; only changed fragments receive new SDK
geometry, on the worker. Immutable results reach the UI, where previews are
published at frame boundaries. Rendering caches contiguous groups of up to 32
original strokes in hardware display lists. Only affected groups are recorded
again; order is retained and the software-canvas path remains available. Tight
on-screen bounds allow small groups to use compositing caches, capped at one
eighth of a viewport per group and two viewports of requested pixel area in total
(excluding driver allocation overhead). Larger groups retain display lists only.
Offscreen compositing caches are released when zooming or panning moves them out
of view. There is no additional full-page hardware layer. Incremental writing packs new
strokes into existing groups instead of allocating a group per stroke.
Replacements inherit their source group. Existing geometry is reused after the
command owner assigns new fragment identities by matching retained sample-list
identity. The cache is derived and can be discarded safely.

A gesture submits one command on completion. Its preview remains until the owner
publishes the accepted page with `setPage`; subsequent input is retained and
replayed in order after that publication. Rejection restores original ink. Pointer
cancellation, page replacement/undo, window transitions, and detachment invalidate
uncommitted work; canceled/stale callbacks cannot apply it later. The worker is
closed on detachment and recreated if the view is reattached. An accepting eraser
callback must publish the resulting page; returning true without publication
would leave later input waiting.

Partial-erase commands validate new pieces and their global identities without
revalidating all unchanged input samples. Ordered document revision, undo, and
background durable saving retain their existing owners. No stored-format change
or dependency upgrade is introduced.

## Measured evidence

The TCL 9469X (Android 16) ran disposable synthetic pages of 1,000 and 5,000
strokes, each with 128 samples. Each scripted gesture crosses 21 adjacent strokes
with the minimum eraser radius, preserving identical paths between versions.
Measurements are diagnostic observations, not portable wall-clock test assertions.

| Fixture | Before: input handling p95 / maximum | After: input handling p95 / maximum | After: updated-preview draw p95 |
| --- | --- | --- | --- |
| 1,000, stroke eraser | 54.91 / 350.49 ms | 1.08 / 1.21 ms | 31.31 ms |
| 1,000, regular eraser | 63.59 / 66.62 ms | 1.02 / 1.07 ms | 29.55 ms |
| 5,000, stroke eraser | 272.24 / 973.57 ms | 0.64 / 0.80 ms | 30.50 ms |
| 5,000, regular eraser | 280.54 / 285.57 ms | 0.68 / 0.75 ms | 30.14 ms |

The final fixture waits for the initial frame-commit callback before erasing;
UI idle alone does not wait for native rendering/cache preparation. This measures
loaded-page interaction separately from opening the page. First feedback in the
four cases was 31.27 / 34.26 / 37.62 / 23.66 ms; maximum feedback was
32.36 / 60.45 / 37.62 / 64.18 ms. Both the 1,000-stroke p95 target and the no-100-ms
UI-stall criterion passed in these loaded-page synthetic runs. Maximum outermost
main-thread spans during gestures were 5.41 / 5.25 / 16.69 / 10.49 ms.

The baseline used the debug fixture. The final column uses the same scripted path
compiled against release-variant Ink code; the Android instrumentation harness
still adds measurement overhead. An intermediate debug run also met the 1,000
stroke target (46.13 / 45.89 ms preview p95). Baseline first-draw p95 was
135.28 / 93.45 / 610.10 / 430.88 ms, respectively; its draw listener observed the
first frame after dispatch. The asynchronous fixture instead waits for the actual
changed-ink draw callback. Those draw measurements have different semantics;
input-handler duration is the directly comparable baseline metric.

Perfetto confirmed baseline `Eraser.geometry` ran on main: 15,348.21 ms total,
972.63 ms maximum, with 99.76% of that time Running rather than waiting. Nested
preview generation accounted for only 34.53 ms in this workload. A separate
committed-drawing bottleneck reached 502.64 ms. The final trace places geometry,
indexing, and preview meshing exclusively on `ink-eraser`: geometry totals
132.35 ms (7.54 ms maximum), indexing 190.81 ms across 12 preparations (38.69 ms
maximum), and preview work 116.31 ms (4.78 ms maximum). Four main-thread commits
total 35.50 ms, maximum 16.61 ms. Call counts differ because batching/coalescing
changed; aggregate timings describe the workload, not identical micro-operations.

The p95 statistic uses 21 samples and excludes the single largest observation.
Index preparation and first-contact behavior must therefore be assessed separately.
Full initial page meshing/drawing remains outside this eraser optimization and can
still be slow on very crowded pages: initial committed recording reached 153 ms.
An earlier run that allowed erasing before the first frame was submitted observed
a 152 ms main rendering wait while initial 5,000-stroke cache filling completed.
Waiting in the benchmark distinguishes that cold-load limitation; it does not fix
it in the app. No physical pen-to-photon latency or thermal
robustness guarantee follows from synthetic draw callbacks.

## Reproduce and review

Build the default debug fixture with `./gradlew :engine:ink:assembleDebugAndroidTest`.
For release-variant library code use
`./gradlew -PinkTestBuildType=release :engine:ink:assembleReleaseAndroidTest`.
Install the generated isolated test APK with `adb install -r`, then run its
`EraserPerformanceTest` through direct instrumentation. Do not uninstall the main
app or use a connected task that removes its private notes. The benchmark uses
only generated strokes in its separate test activity.

Capture before/after Perfetto traces with the official `record_android_trace`
helper and scheduling, frequency, graphics, view, and input categories, enabling
app traces for `com.andyvale.notetaking.engine.ink.test`. Content-free trace markers
separate `Eraser.index`, `Eraser.geometry`, `Eraser.preview`, `Eraser.commit`,
`Ink.mesh`, and `Ink.committedDraw`. Never log actual note samples or titles.

Regression coverage compares indexed results to exhaustive hit tests/clipping,
checks repeated cuts, sparse crossings, dots, block boundaries, and malformed
replacement validation. Device tests cover rejection, canceled/stale work,
consecutive gestures awaiting page publication, and hardware-rendered pixels for
partial cuts, whole erasing, and restored ink, compact incremental cache grouping,
and historical sweeps in both modes. The app-window test verifies both
erasers, undo, durable revisions, and reopening through the production owner.
Physical crowded-note acceptance and fresh Android Studio sync remain manual
review items. Open the root project, run `app`, and try both erasers on a crowded
note before approving this milestone. At this review, paper/tool-menu/rename UI
revisions were the next milestone, followed by library multi-selection. Later
implementation status is recorded in [decisions](decisions.md).
