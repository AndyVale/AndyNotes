# Magic pen

Milestone 1, including its pen-lift publication fix, was approved on 7 November
2026. This milestone adds Regular / Magic to the existing Pen long-press menu.
The three line-style icons, color and size controls remain independent. Mode is
remembered app-wide. [Single-note XOPP export](xopp-export.md) followed in milestone 3.

## Behavior and fitting

Regular keeps the selected [width behavior](writing-tools.md). Magic commits that same source
immediately and recognizes after lift, one completed contact per candidate.
Supported fits are lines, circles, ellipses, rectangles, triangles and arrows
with open or closed heads. Fits retain orientation and remain unfilled. Uncertain input, exceptions,
queue overflow and expired history candidates remain freehand.

Draw the shaft and head in one contact. A clear backward flick or two open
wings produce a symmetric 60° V. Drawing the base between the wings makes a
closed, unfilled triangle. The shaft ends at the middle of its base, leaving
the interior clear. The head follows the shaft direction. The 6% tolerance
for straightening slight bows is unchanged. Earlier saved fits retain their
original geometry. Separate contacts are never joined.

Version **6** replaces the separate rules for overshoots, deep bends and
repeated wings with one two-wing fit. It searches both directions for possible
junctions. At each junction it measures the head along and across the shaft,
then compares the observed path to the proposed sides and the sides to the
observed path. The root mean square distance, normalized by mean wing length,
ranks candidates. Coverage of the base distinguishes a triangle from an open V.
A single flick still requires a smooth incoming shaft because there is less
head evidence. Ambiguous shapes may stay freehand. Double-headed and filled
arrows are outside this model.

Synthetic checks vary scale, sampling density, rotation, drawing direction,
wing order and closure. They also cover winding and angular shafts, hooks,
forward forks and scribbles. The full-app test on the TCL tablet checks that
a triangular arrow saves without a line through the head. Recognition counts
are not a substitute for checking the intended head style on paper.

## Earlier recognition versions

Version **5** adds a fallback for curved shafts with two distinct backward
wings. A deep bend can bring the tip close to the tail, so this pass measures
the distance travelled and checks the head against the local direction of the
shaft. It allows a rounded return, a sideways entry or a short retrace on lift.
Winding shafts require stronger evidence of a retraced wing and a compact head.
The fit uses the sampled curve and allows uneven subdivision within the existing
32-piece limit. Earlier fits still run first. Saved notes are unchanged.

Version **4** adds a fallback for fast open heads. The return from the first
wing can overshoot the original shaft endpoint and start the other wing slightly
off axis. For a nearly straight shaft with three well-defined head segments
and backward wings on opposite sides, the recognizer projects the return onto
the shaft axis. Both wings and the shaft share this one tip. Existing fits run
first. The fallback rejects same-side wings, forward forks and large lateral
offsets. Its tests use synthetic examples in both drawing directions.

Version **3** straightens a shaft if its maximum departure from the line
between tail and tip is at most 6% of their separation (minimum tolerance
0.5 document points). The head then follows that line. Larger bows keep their
fitted shaft and terminal direction. Quick rounded turns get a second fitting
pass only with two distinct wings. Extra retracing can follow either wing,
provided the pen returns toward the tip. Crosswise scribbles and nearly
collinear retracing are covered by negative tests. Physical review found the
straightening and curve preservation satisfactory. Saved geometry and earlier
recognition versions remain unchanged when a note is reopened.

Four arrow cases in `MagicPenUiTest` passed in the separate proof app on the
TCL tablet. A slight bow with a repeated wing and a return past the shaft
endpoint both save as centered straight arrows. A deep bend saves as a curve.
All three check that both wings share the shaft tip. A closed triangle saves
with the shaft ending at its base. Each uses a single
synthetic pen contact, removes its temporary note and leaves the saved pen
mode unchanged.

The replaceable `ShapeRecognizer` receives completed immutable observed samples.
Version **2** introduced circular straw corner proposals and whole-contour fitting,
rather than requiring RDP to produce exactly three/four corners. Rectangle fits
constrain orthogonal sides and search orientation using all contour samples;
triangle proposals are refitted against three supported sides. Closure, edge
coverage, traversal length, residual error and competing candidates control
fallback. Rounded corners, small gaps/overshoots and narrow shapes have explicit
regressions. Ellipses use bounded geometric refinement from an oriented initial
fit, checked for winding, coverage and residual error. This is not a direct port
of IStraw or the Fitzgibbon algebraic ellipse fitter.

Arrow head evidence is extracted separately with a physically capped simplification
tolerance, before whole-stroke uniform resampling can erase a short head. Three
observed samples suffice for a sparse shaft/tip/flick candidate. Large captures
retain a bounded combination of uniform observations and local turn observations.
There is no model, network service or external recognition dependency. The existing
12-document-point/four-pen-width minimum span and 100,000-sample maximum remain.
The published papers motivate the approach; synthetic fixtures do not establish
real-user recognition accuracy or guarantee every handwriting style will match.

One worker lane handles at most eight waiting candidates. Geometry preparation
also runs on that lane. Publication waits for live editor interaction to finish;
writing does not wait for recognition. Prepared outlines accompany accepted
replacement commands, preserving the existing canvas and wet-to-dry handoff.

## Representation, editing and history

`ShapeGeometry` stores explicit document-space anchors and the fitted family.
Ellipses use a center and two axis endpoints. Arrows retain tail, tip and two
explicit wings, with an optional shaft of at most 32 cubic Bézier pieces.
Rendering and interchange use a checked vector projection. Elliptic projections
use 64–4096 segments. Cubic shafts use adaptive subdivision with a 0.1-point
flatness target and a bounded subdivision depth. The head break is derived from
the current shaft projection, including after scaling/stretching. A fork has explicit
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
and advanced physical pattern phase. Magic shapes use one uniform width. Pressure mode uses average recorded pressure.
Fixed width uses the nominal pen diameter, regardless of observed pressure.

## Persistence and exchange

New writes use snapshot **15**, page **11** and text draft **8**. An absent
head flag means open, preserving the previous projection and path breaks.
Earlier records remain readable. An older app cannot read new saves. Reverting
code alone does not downgrade data. [XOPP companion version 2](xopp-export.md)
retains the head style along with source samples.

The original recognition milestone used document schema **12**, page record **8**, draft record **6** and
editor preferences **4**. Existing document schemas 1–11, page records 1–7,
drafts 1–5 and preference records 1–3 remain readable. Old elements have no
recognition metadata and mode defaults to Regular. Migration/recovery keeps the
previous verified revision. Previous builds cannot read these new document or
draft records; reverting code does not downgrade saved data.

Both PDF modes use the same prepared vector geometry, with no raster replacement.
The XOPP exporter projects shapes to editable Xournal++ 1.3.8 strokes.
Path breaks become separate paths. Nonzero-phase paths use the approved
individual editable marks. Application semantics and original samples require
the matching companion to restore them after export.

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
by synthetic tests. See the [current review gates](implementation-status.md).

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

## Natural-shape review correction — 9 November 2026

The previous hard vertex-count/angle/edge-length checks and four-node straight-arrow
graph rejected natural articulations. Version 2 separates fitting from acceptance
and head detection from shaft smoothing. Recognition version is independent from
storage version. Existing saved fits are never re-recognized on open or Redo.

Research sources: [IStraw, Xiong and LaViola](https://www.cs.ucf.edu/~jjl/pubs/final_paper.pdf),
[Schneider's cubic curve fitting](https://lhf.impa.br/cursos/tmg/Schneider-1990.pdf),
and [Fitzgibbon–Pilu–Fisher ellipse fitting](https://homepages.inf.ed.ac.uk/rbf/CVonline/LOCAL_COPIES/FITZGIBBON/ELLIPSE/).
Our corner and cubic routines are fresh bounded implementations inspired by these
approaches; ellipse refinement minimizes radial geometric residuals numerically.
See [correction evidence](../testing/magic-pen/recognition-v2/README.md).

## Thick patterned overlap — review correction, 9 November 2026

Completed pressure-sensitive dash/dot contours could cancel at thick overlaps
when appended into one filled path. Worker preparation now unions the painted
regions, preserving highlighter opacity, vector PDF output and stored samples.
Native spacing/phase is unchanged: large round caps may merge naturally without
cutting holes. See [reproduction, checks and tablet trial](../testing/pen-styles/overlap-fix.md).
