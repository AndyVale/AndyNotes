# Magic pen — milestone 2 review candidate

Milestone 1, including its pen-lift publication fix, was approved on 7 November
2026. This milestone adds Regular / Magic to the existing Pen long-press menu.
The three line-style icons, color and size controls remain independent. Mode is
remembered app-wide. Production XOPP export remains milestone 3 and requires
separate approval.

## Behavior and fitting

Regular preserves pressure-sensitive freehand. Magic commits that same source
immediately and recognizes after lift, one completed contact per candidate.
Supported fits are lines, circles, ellipses, rectangles, triangles and open-head
arrows. Fits retain orientation and remain unfilled. Uncertain input, exceptions,
queue overflow and expired history candidates remain freehand.

For an arrow, keep the pen down: tail → tip → first wing → tip → second wing.
Reverse and other equivalent traversals of the same open-head graph are accepted.
Separate contacts are independent candidates; they are never merged into an arrow.
Closed triangle heads and unsupported doodles stay freehand.

The replaceable `ShapeRecognizer` contract receives completed immutable observed
samples. Its implemented provider, in `engine:recognition`, uses bounded geometric
resampling, contour simplification, radial/turn checks and an arrow junction graph.
There is no model, network service or external recognition dependency. The current
conservative gates require 5–100,000 samples and a span of at least 12 document
points and four nominal pen widths. Tests cover rotations, reverse capture order,
open contours, self crossings, scribbles and a Y that must not become an arrow.
These synthetic fixtures do not establish real handwriting accuracy.

One worker lane handles at most eight waiting candidates. Geometry preparation
also runs on that lane. Publication waits for live editor interaction to finish;
writing does not wait for recognition. Prepared outlines accompany accepted
replacement commands, preserving the existing canvas and wet-to-dry handoff.

## Representation, editing and history

`ShapeGeometry` stores explicit document-space anchors and the fitted family.
Ellipses use a center and two axis endpoints; arrows use a tail, tip and two wings.
Rendering and interchange use a checked vector projection. Elliptic projections
use 64–4096 segments with a sub-point approximation target. A fork has explicit
path breaks so a retraced source edge is painted only once. Pattern phase advances
by path length and skips breaks. Current canonical shape anchors are transformed
with the existing selection operations; an ellipse may result from stretching a
circle. There are no dedicated shape handles in this milestone.

The common physical-vector adapter remains `NativeStroke`. App-captured objects
have `sourceInk`; imported physical geometry has no invented capture history.
Recognized objects additionally have `RecognizedInk`: current explicit geometry,
immutable original observed samples/brush/capture order, original line pattern and
algorithm version. The source and imported-vector paths remain distinguishable.
Current transformed source coordinates support existing editing; the original
capture provenance never changes. Preserved erased input is provenance, not
visible/searchable content.

A stale-source-checked `RecognizeStroke` command preserves element identity,
layer and stacking position. Source edits/deletion, history navigation or session
closure invalidate pending results. Recognition is its own Undo step. Late fits
are inserted after their source's creation in logical history; later snapshots
are rebased so rapid captures retain each stroke's two Undo steps together:
restore its source, then remove it. Redo uses the stored fit without rerunning the
recognizer. If the bounded Undo history can no longer retain that pair, the source
stays freehand. Failed saving also retains the freehand source and its recovery
revision rather than treating a geometry reduction as reduced stored content.

Selection, clipboard, movement between pages, recoloring, supported transforms and
whole/partial erasing use the existing physical-vector command paths. Partial
erasure creates explicit editable vector fragments with retained capture provenance
and advanced physical pattern phase. Magic widths are uniform, computed from the
average recorded pressure; Regular pressure variation is unchanged.

## Persistence and exchange

New writes use document schema **11**, page record **7**, draft record **5** and
editor preferences **4**. Existing document schemas 1–10, page records 1–6,
drafts 1–4 and preference records 1–3 remain readable. Old elements have no
recognition metadata and mode defaults to Regular. Migration/recovery keeps the
previous verified revision. Previous builds cannot read these new document or
draft records; reverting code does not downgrade saved data.

Both PDF modes use the same prepared vector geometry, with no raster replacement.
The test-only XOPP fixture projects shapes to editable Xournal++ 1.3.8 strokes.
Path breaks become separate paths; nonzero-phase paths use the approved individual
editable mark workaround. Application semantics and original samples remain in
private records. Their companion export/restoration belongs to milestone 3; this
fixture is not a production export feature.

## Review and validation

Use the separate proof application on the TCL tablet. To rebuild it, open the
repository root in Android Studio, sync with the pinned toolchain, then run
`./gradlew -PxoppProof=true :app:assembleDebug`. Its application identity is
`com.andyvale.notetaking.xoppproof`; the ordinary IDE app configuration retains
the normal identity. Long-press Pen, choose
Magic and any style, then draw each shape. Try a scribble, the single-contact arrow,
rapid successive strokes, Undo twice and Redo twice, recoloring, copying, stretching,
erasing a section and reopening. Export both PDF choices and compare their visible
marks. Use Regular for unrestricted pressure ink.

The [synthetic evidence](../testing/magic-pen/README.md) records executed checks,
the tablet menu capture, PDF/native renders and limitations. Physical pen feel,
real-user recognition quality and native desktop GUI editing are not established
by synthetic tests. Stop for milestone approval before adding production XOPP export.

## Git isolation

The implementation overlaps the existing uncommitted native-import/text work and
accepted milestone 1 source changes. Those files and the existing staged index are
preserved. Independent synthetic fixtures and this review guide form a separate
Conventional Commit. Runtime integration is prepared as a review patch against
the captured pre-Magic working tree with that evidence commit applied, titled
`feat(ink): recognize completed Magic pen strokes as editable geometry`. It is
not a patch against clean HEAD, and existing user changes are not staged to create
an artificial standalone source commit.

## Signed stylus-angle crash — review correction

The first physical-pen trial exposed a missed input case: TCL MotionEvents can
report negative stylus orientation. The custom capture path passed that value to
Ink unchanged, but Ink requires orientation in its nonnegative full-turn range.
Rendering the completed source or reopening the saved source could therefore
throw a native validation exception. Earlier synthetic events used zero orientation
and did not exercise this failure.

New custom captures now use the same Android-to-Ink direction conversion as the
pinned Ink 1.0 input adapter. Rebuilding saved strokes wraps legacy signed angles
at the renderer boundary and bounds rendering pressure/tilt to the SDK ranges.
Recorded samples remain unchanged; no note rewrite or storage migration is needed.
The existing round pressure tip does not depend on orientation. Missing sensor
fields retain the SDK's absent-value representation.

Regressions deliver a negative angle through the real Pen UI, open/reopen a saved
signed-angle source, and invoke the native renderer with signed/boundary angles and
raw sensor limits. The legacy reopen regression reproduces the original exception
against the pre-fix adapter. The proof application's existing private data is backed
up outside Git before device test runs and restored for the corrected-build trial.
