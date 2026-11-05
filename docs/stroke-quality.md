# Stroke resolution and smoothing

Review date: 5 November 2026. Scope approved by the user: improve newly captured
application handwriting, retain existing files' stroke settings, and make no
changes to imported notes or their geometry. No import, native XOPP renderer,
storage schema or neural runtime changes are part of this fix.

## Implemented change

New pen strokes use an AndroidX Ink geometry tolerance (`epsilon`) of **0.01 pt**,
previously **0.1 pt**. This is a tenfold finer distance tolerance, not ten times
the hardware sampling rate. The device still determines which observed positions,
times and pressures are available. MotionEvent history continues to reach Ink;
predicted input remains preview-only.

The pinned Ink 1.0.0 sources describe epsilon as the smallest visually distinct
distance for stroke geometry. Smaller values improve fidelity at a memory cost,
especially under zoom. See the [official Brush contract](https://developer.android.com/reference/kotlin/androidx/ink/brush/Brush).
The value is in document points, not screen pixels; treating 0.1 pt as 0.1 pixel
understates the visible error after scaling and zooming.

Only the new-brush default changes. Captured strokes already store their own
epsilon. Live capture, saved reconstruction, selection geometry and vector PDF
export use that brush value. Old strokes keep 0.1 pt or whatever value they saved.
No existing note is rewritten or upgraded. Imported strokes keep their native
physical widths and original piecewise geometry; resampling a straight segment
would not recover an absent curve. There is no inferred pressure/timing history.

This improves geometric faceting. It does not remove every hand tremor or promise
to recover shapes missing from sparse hardware samples. Stronger smoothing would
be a separate behavior decision because it can move corners and change letters.

## Evidence

The synthetic 161-sample loop uses identical observed input, pressure, brush size
and stock input modeling. Only epsilon differs. At 0.1 / 0.01 pt the outline has
**31 / 94 vertices**. RMS distance from a 0.001 pt reference outline falls from
**0.0646139 to 0.0067428 pt**, about a 90% reduction for this fixture. This measures
tessellation against the same SDK model, not accuracy against a human's intended
path. The reference tolerance is a test control, not the production default.

![Identical input at three geometry tolerances](../testing/evidence/2026-11-05-stroke-resolution.png)

The image deliberately uses 60 pixels per physical point to expose contours
clearly; it is an inspection scale rather than the editor's normal fitted zoom.
More vertices have a resource cost. Prepared-page accounting already includes
actual outline vertex counts in the shared cache budget. This check is not a
device heap, frame-rate or latency benchmark.

`StrokeResolutionDeviceTest` verifies new capture tolerance, batched pressure
samples, chronological timestamps, retained legacy tolerance, unchanged source
samples, export outlines and reduced geometric error. The separate engine test
package never opens the private library or imported notes.

* TCL 9469X / Android 16: all **23** selected instrumented tests passed, including
  `InkEditorViewDeviceTest` and `PreparedOutlineDrawingDeviceTest`.
* API 33 phone emulator: both new resolution tests and the prepared renderer test
  passed. Five of the 20 broader input tests failed. A build substituting the
  exact pre-change adapter through a temporary Gradle source list reproduced the
  same five failing methods with the old 0.1 pt default. These are recorded
  baseline failures, not accepted phone input coverage. No gesture fixes are
  bundled with this change.
* Local Ink unit tests, isolated proof debug assembly and app lint passed. Lint
  reports zero errors and eight warnings (dependency-update notices and the proof
  build's unused normal app label). Android Studio interactive sync, physical pen
  comfort and production-tablet installation were not checked.

Commands and hashes are in the
[execution record](../testing/evidence/2026-11-05-stroke-resolution.json).
The production tablet application and its files were not updated. A production
update still requires the previously agreed fresh private-file backup approval.

For manual review, a fresh **NoteTaking stroke quality proof** application was
installed on TCL as `com.andyvale.notetaking.strokeproof`, after verifying that
package was absent. Its empty library and New Note action were checked through
the Android layout tool. Neither the main application nor the earlier XOPP proof
application was updated. Create a new note in this fresh application to try the
pen. Its temporary Gradle configuration overrides only the application ID and
label; no extra product build configuration or storage migration was added.

## Open-source options researched

These are upstream descriptions and engineering assessments, not measured
integrations. Research did not download weights, upload notes or add a dependency.

| Project | Approach and license | Fit for this application |
| --- | --- | --- |
| [Google Ink / AndroidX Ink](https://github.com/google/ink) | Smoothed modeled strokes and vector meshes; Apache-2.0 | Already used through pinned AndroidX Ink 1.0.0. Tune fidelity first; this fix retains its input model and pressure behavior. |
| [Ink Stroke Modeler](https://github.com/google/ink-stroke-modeler) | C++ smoothing and prediction; Apache-2.0 | A possible algorithm reference, not a neural model. Its README says Google Ink has moved to newer smoothing; adding a second modeler needs careful comparison of lag and geometry changes. |
| [Perfect Freehand](https://github.com/steveruizok/perfect-freehand) | TypeScript pressure-sensitive outline generation, smoothing and streamline controls; MIT | A useful alternative/reference, but a Kotlin/native port or bridge and render/export compatibility work would be required. Real stylus pressure requires `simulatePressure: false`; its default simulated pressure is inappropriate for preserving observed input. |
| [DeepWriting](https://github.com/emreaksan/deepwriting) | Conditional variational recurrent neural networks for generation, editing and beautification; MIT code | A relevant neural research prototype. Its published environment uses TensorFlow 1.2+ and Python; pretrained weights are linked separately. Android conversion, runtime/memory/latency, model/data terms and content/style preservation need evaluation. It should not automatically replace source ink. |
| [InkSight](https://github.com/google-research/inksight) | Vision Transformer plus mT5 converts handwriting photos to digital ink; Apache-2.0 repository | Relevant to future raster digitization. It is not a drop-in smoother for already captured stylus samples. Its inference code and model weights do not establish suitability for the editor's input path. |

Recommendation: retain the native Ink pipeline for this resolution fix. If the
user later wants handwriting beautification, prototype it as an explicit,
undoable operation on a copy, retaining original samples and requiring visual
acceptance for mathematical symbols, sharp corners and personal writing style.
The existence of a neural model is not evidence of faithful smoothing on this
application's notes.
