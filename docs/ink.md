# Ink API and editor input

See [current implementation and review gates](implementation-status.md).
Dated entries below describe their own milestones. Later implementations
supersede their forecasts and stored record versions.

The implemented Ink adapter handles capture and rendering. This project guide
includes the original design requirements. Read [AGENTS.md](../AGENTS.md). Use the local
[Compose performance](../.agents/skills/jetpack-compose/jetpack-compose-performance/SKILL.md),
[Android profiler](../.agents/skills/profilers/android-profiler/SKILL.md),
[adaptive UI](../.agents/skills/jetpack-compose/adaptive/SKILL.md), and
[edge-to-edge](../.agents/skills/system/edge-to-edge/SKILL.md) skills when applicable.
Use the [Android CLI skill](../.agents/skills/devtools/android-cli/SKILL.md) and its
interaction references before device testing.

No dedicated Ink API skill was present in the local catalog at the design baseline.
Consult the official sources below and verify every API against the selected
artifact version. The release page checked during research listed stable 1.0.0
and a 1.1 alpha line; its sample dependencies were not necessarily stable defaults.
Record the actual compatible artifacts during bootstrap rather than copying a
version blindly.

## Responsibilities

The Ink adapter owns stylus event capture, live rendering, completed-stroke
handoff, and mapping between SDK representations and document elements. It does
not own library persistence, course navigation, recognition, or file export.

Understand the SDK's separate authoring, stroke, brush, geometry, rendering, and
storage responsibilities. Depending on the verified version, authoring may use
Compose integration or `InProgressStrokesView` hosted inside Compose. Keep this
choice local to the adapter.

When authoring reports a completed stroke, convert it into an app-owned edit and
transfer it to committed rendering using the SDK's supported handoff mechanism.
Prevent missing frames, duplicate strokes, or a visible jump between the live
and committed representations. A canceled pointer must never become a committed
stroke. Rendering caches and meshes are derived, not the only stored source.

## Input policy

- Classify each pointer by tool type. Stylus/eraser input edits; fingers navigate
  by default. A future finger-drawing toggle must be explicit.
- Handle cancellation, including `ACTION_CANCEL` and canceled pointer-up events
  where supported. Roll back temporary effects; do not commit canceled input.
- Preserve Android historical samples when available. Predicted samples improve
  preview only; replace them with observed samples and never persist predictions
  as actual handwriting.
- Finger gesture arbitration must prevent palm-triggered pan/zoom while allowing
  intentional navigation. Validate the policy with palm-before-pen and
  palm-during-pen scenarios on the real tablet.
- Avoid changing the page transform halfway through a stroke without a defined,
  tested mapping. Prefer deferring navigation that conflicts with an active stroke.
- Support pen buttons/eraser tool types only when reported by the actual device.
  Do not infer support from another pen model or pressure-level advertising.
- Treat rotation, window resizing, focus changes, and device lock as explicit
  input transitions. They must not commit partial canceled strokes or lose already
  completed durable edits.

Android 13 improves multi-pointer cancellation information used for palm rejection.
Final minimum SDK and fallback behavior are a bootstrap gate, not an assumption
that every Android device has identical palm rejection.

## Two-finger double-tap undo

Double-tapping the canvas with exactly two fingers requests the same single undo
operation as the retained Undo button. It applies to all session edits, including
strokes, both erasers, page creation/deletion, and paper changes. When no undo is
available the gesture does nothing.

The initial three-finger implementation failed on the reference tablet in a real
app-window test: after the third contact the window received ACTION_CANCEL,
preventing recognition. This is a system-level cancellation, not evidence of a
two-contact hardware limit (the touch driver advertises ten slots). The supported
gesture is now two-finger double-tap; system cancellation is respected rather
than bypassed. No system settings were changed.

Each tap assembles its contacts within the platform long-press timeout, stays
within touch slop, and finishes within the long-press timeout. The original 100 ms
contact-assembly limit and 300 ms total-tap limit were also too restrictive for
staggered contacts. The second tap starts within the double-tap interval near the
first tap. Starting with the second valid tap, each additional nearby tap requests
another Undo; timing rolls from the preceding tap and proximity stays anchored to
the sequence's first tap. Extra eligible fingers, movement, holds,
stylus input, off-canvas contact, and cancellation reject the candidate. Finger
streams stay with the canvas instead of being intercepted by ancestor views.
Two-finger pan/zoom remains available; moving gestures invalidate tap recognition.
Changing pages and detaching reset recognition. No finger samples are persisted.

Synthetic app-window input verified two-finger undo with contacts landing 120 ms
apart, and confirmed three-finger cancellation. Physical finger comfort and palm
behavior still need the user's acceptance on the actual tablet.

## Shared palm and gesture arbitration — 23 October 2026

The View-based adapter projects raw input onto one finger stream shared by undo,
ScaleGestureDetector, two-finger pan, and single-finger tool-menu dismissal.
Stable pointer IDs are retained while
indexes, action indexes, down times, and first/last eligible-contact boundaries
are rebuilt. MOVE history is preserved; projected events are recycled. Contacts
excluded from this stream cannot contribute to gesture centroids or tap counts.

Pen/eraser contact takes priority. Touches present during writing are excluded
until their physical lift; fresh fingers can navigate after the pen lifts while
those touches remain down. Hover alone does not disable navigation. Pen-only
events from a separate input device do not release excluded touch contacts. Pen
operations are matched by input device and pointer identity, so a touch-device
cancellation cannot abort a valid pen-device operation with the same pointer ID.

A canceled excluded pointer does not reset unrelated gesture recognition. If a
previously eligible pointer is canceled or becomes too large, its gesture is
canceled and its viewport checkpoint is restored. Surviving fingers may resume
navigation from a new baseline, but the interrupted chord cannot count toward
undo. Whole-stream cancellation aborts recognition and restores an in-progress
viewport gesture. Window focus/size changes also cancel provisional input; page
changes and detachment reset gesture state. Viewport rollback never calls document
Undo. Extra eligible contacts are not arbitrarily reduced to a chosen pair.

The optional size profile uses actual MotionEvent touch-major measurements for
one input-device descriptor. There is no built-in universal palm size or pressure
threshold. The debug-only blank calibration screen needs at least five completed
finger contacts and five palm contacts with a separation exceeding 20% of the
largest finger measurement. This relative margin is an engineering safeguard,
not proof of classification accuracy. Larger-than-measured fingers, the gap
between finger/palm measurements, missing sizes, and nonfinite sizes are excluded
as uncertain input. Recalibrate if intentional fingers are rejected. A growing
contact is rejected as soon as its current or historical size leaves the measured
finger range and stays excluded until lift.

Profiles are private app preferences, loaded when the surface is created; no
preferences are read or written per motion sample. No profile is installed by
default. Without one, only pen context and system cancellation identify excluded
contacts; an unrecognized resting palm can still block a gesture. The debug
calibrator is absent from release builds. See the
[calibration procedure and physical acceptance gate](testing.md#palm-rejection-and-calibration).

Read-only inspection of the connected TCL 9469X on 23 October 2026 reported
`mEnablePalmRejection: 0`, `isPalmRejectionEnabled: 0`, and no framework palm
rejectors. Touch-major is available but reports no physical-unit resolution.
This does not establish whether vendor firmware performs other rejection. No
system setting was changed. The app respects ACTION_CANCEL and cannot recover
contacts that firmware or the system does not deliver. The
[Android palm cookbook](https://developer.android.com/develop/adaptive-apps/cookbook/stylus-palm-rejection)
and [AOSP input guidance](https://source.android.com/docs/core/interaction/input/touch-devices#palm-rejection)
describe these cancellation signals and the device-level detector configuration.

## Filtered tool-menu dismissal — 24 October 2026

The adapter exposes a non-consuming menu-dismiss callback: pen/eraser DOWN calls
it before starting the same input operation. Fingers use the existing projected
stream and dismiss only on a single short, stationary tap's uncanceled UP.
Recognition uses platform touch slop and long-press timeout, checks historical
movement, and resets on lifecycle transitions and rejected/rebased gestures.
A resting palm excluded during pen use stays excluded until lift; fresh fingers
can tap while that palm remains down. Blank toolbar space reuses the same filter
and tap detector, excluding consumed or out-of-bounds UI contacts. UI controls
retain normal tap/long-press behavior.

This is not an uncalibrated palm classifier. A short palm contact delivered as a
valid finger tap can still dismiss a menu without a measured profile or Android
rejection signal. Holding the palm down never dismisses on contact or on a late
release. Calibration is still optional and was not performed in this revision.

The editor clips both its Compose canvas and native child rendering to the canvas
viewport. Zoomed paper, live/committed ink, eraser previews, and hover cannot paint
over controls. Input transforms and cache bounds remain canvas-local.

## Coordinates and stored input

Pen color is an opaque ARGB tool setting. Changing it rebuilds the brush for
subsequent strokes and updates the hover preview; already captured SDK strokes
retain their original brush. Palette/favorites/history storage is independent
of document revisions. Tool popups do not take canvas focus, and their dismissal
observer never consumes or synthesizes pen samples. See
[the editor toolbar contract](editor-toolbar.md).

Use physical document coordinates independent of viewport pixels, UI density, and
zoom. The initial unit convention is points (1/72 inch); name conversion functions
and test them against PDF/Xournal++ units. Page dimensions are per-page values.

Maintain one explicit viewport transform and its inverse. Input mapping, rendering,
hit testing, erasers, selection, and export must agree. Keep image/PDF rotations
and crop offsets explicit; do not scatter compensating offsets through UI code.

Retain the observed vector samples and available pressure/timing/orientation/tilt
attributes needed by current rendering and later recognition. Store stroke capture
order separately from stacking order. Moving a stroke must not pretend it was
newly written. Imported documents may have missing capture metadata; mark it as
unknown instead of manufacturing a history.

Retaining original samples does not prohibit geometry simplification or caching.
Any lossy simplification needs a documented tolerance and tests showing acceptable
visual, editing, export, and future-recognition effects. Do not repeatedly resample
all strokes on every save.

## Crowded-page erasing — 23 October 2026

Both erasers use a prepared spatial index with 32-segment blocks and exact
candidate tests. One ordered worker handles geometry and replacement meshing;
regular cuts accumulate against original source segments. Cached hardware drawing
re-records only affected stroke groups. A completed gesture keeps its preview
until the command owner publishes its accepted page; subsequent input waits and
is replayed in order. Cancellation, rejection, and stale-page work cannot commit
later. See [implementation and measured limits](eraser-performance.md), including
the retained nominal-width clipping semantics and unchanged document format.

## Tools and XOPP mapping

### Pen and eraser sizes

The sliders use integer positions 0–100. The pen follows a smooth curve through
these nominal diameters, with progressively larger steps toward 100.

| Position | Diameter | Reference |
| --- | --- | --- |
| 0 | 0.1 pt | Hairline |
| 10 | ≈0.265 pt | New-note default, half the previous default width |
| 20 | ≈0.529 pt | Previous default width |
| 40 | 1.45 pt | Unchanged writing width |
| 100 | 24 pt | One cell on the standard **Squares** page |

Hover shows the nominal diameter. In Pressure mode, at medium pressure a tap at 100 fills about
one grid cell across. Lighter or heavier pressure produces a narrower or wider
mark. The scale stays the same in document points on all backgrounds and at
every zoom level.

Both eraser diameters match nominal pen width through position 20. Beyond
20 a quadratic term widens them to 80 pt at 100. At 40 the diameter is
4.95 pt. The sliders remain independent. All three tools start
at 10 on new notes. Each note retains its [saved positions](persistent-tool-sizes.md).
The new pen curve only applies to subsequent input. Existing strokes retain
their stored physical widths without a migration.

### Regular eraser — 23 October 2026

The eraser menu's **Stroke / Regular** choices activate that mode and restore
its slider position; the toolbar icon stays fixed. Both modes use the same nonlinear radius mapping above.
Their positions are independent (for example, stroke 20 and regular 42). Tool
choices currently live in the editor ViewModel, surviving configuration changes
but not leaving/reopening the editor or process death; durable tool preferences
are not implemented. Selecting the pen retains the last eraser mode. A hardware
eraser uses that mode and its size.

Regular erasing clips stroke polylines against the swept circular eraser, including
historical pointer positions. It includes half the nominal pen width in the cut
radius so retained round caps stay outside the erased region. This is conservative
for low-pressure thin ink; it is not exact subtraction of the variable-width Ink
mesh. Sparse segments are clipped at geometric intersections, rather than deleting
only sampled points. A gesture previews its retained fragments locally and submits
one completed document command; cancellation or rejection restores the original.
Size and mode are fixed at gesture start. No eraser sample is sent through screen
state or persisted individually.

Pieces receive new identities, retain their source brush/capture order, and replace
the original at its layer/stacking position. Observed retained samples remain
unchanged; generated cut boundaries interpolate geometry/time/available attributes
and set `isInterpolated`, distinguishing them from observed input for later
recognition. Undo restores the original strokes and source samples. Nothing is
painted over paper, so blank, ruled, and grid backgrounds remain visible.
Dense-note performance now has [indexed-erasing measurements](eraser-performance.md).
Physical pen comfort and visual fidelity of regenerated
pressure-brush tips remain device acceptance checks, not measured claims.

### Planned tools and exchange

See [writing tools](writing-tools.md) for the implemented pens and highlighter. Brush
appearance must be evaluated on both the Android renderer and Xournal++ before
being included in the compatible tool set. A decorative brush with no faithful
`.xopp` representation is not automatically a compatible pen.

Provide whole-stroke deletion and partial-stroke erasing as distinct commands.
Partial erasing changes stroke geometry; it must not paint white over content,
which fails on PDF and colored backgrounds. Preserve/invalidate capture metadata
appropriately when strokes split. Undo must restore the original geometry.

Rectangular and lasso selectors operate on supported editable objects. Initially
use whole-object selection with a documented intersection rule; do not accidentally
crop strokes during selection. Support move, resize, copy, and delete. Resizing
must specify whether widths scale and use the same convention in export. Choose
these geometry details in the compatibility prototype and add regression fixtures.

Highlighters need tests for transparency, overlap, and appearance over PDF text.
Do not persist only the SDK's brush name if exported documents need explicit
style/width data. Keep import styles separate when mapping them through a stock
brush would alter their appearance.

## Performance and lifecycle

Use dedicated mutable buffers for in-progress samples with clear ownership. Keep
per-event allocations and full-document traversals out of the input path. Bound
render caches and spatial queries; cache finished geometry separately from live
ink. Do not emit a copied document tree for every sample.

Keep save, PDF rendering, thumbnail, and recognition work off the input thread.
Measure writing during these tasks, not only on an empty page. Use release-like
builds for profiling. A 120 Hz display is not a guarantee of 8.3 ms end-to-end pen
latency; frame timings and pen-to-visible-ink latency are separate measurements.

No hardware performance promise is fixed until a reproducible baseline exists.
Record device/firmware, pen, refresh/display mode, build, document size, and workload.
Test writing comfort, pressure curves, gesture stability, and contrast in the
NXTPAPER modes the user actually uses.

## Sources and acceptance

Use the input/device checks in [testing.md](testing.md). The prototype must prove
stable input classification, accurate pan/zoom transforms, reliable completion and
cancellation, and a compatible stroke round trip before the editor is considered
ready for normal note-taking.

- [Ink API overview](https://developer.android.com/develop/ui/compose/touch-input/stylus-input/about-ink-api)
- [Ink API modules](https://developer.android.com/develop/ui/compose/touch-input/stylus-input/ink-api-modules)
- [Ink releases](https://developer.android.com/jetpack/androidx/releases/ink)
- [Palm rejection](https://developer.android.com/develop/adaptive-apps/cookbook/stylus-palm-rejection)
- [TCL NXTPAPER 11 Plus](https://www.tcl.com/global/en/tablets/tcl-nxtpaper-11-plus)

## Lasso selection — 24 October 2026

Implemented milestone 1 selects whole supported ink strokes across all ordered
layers, then moves or deletes them. Rectangle uses opposite corners. Freehand
keeps observed/historical positions, closes on release, and uses even–odd filling
for self intersections. New lasso gestures replace selection. Inclusive includes
rendered ink touching or overlapping the region; Exclusive requires strictly
interior ink, excluding boundary contact. An Inclusive stationary tap chooses the
topmost hit with a 6 dp screen-space allowance; Exclusive taps select nothing.

The adapter shares immutable rendered Stroke handles with one ordered background
selection worker. A page-local balanced bounds hierarchy filters candidates using
actual rendered bounds. Public Ink 1.0.0 outline positions determine containment;
public segment/mesh intersections test the lasso boundary, including sparse
crossings and regions entirely enclosed by thick ink. Native mesh spatial indexes
are initialized off the input thread. Raw mesh triangles/renderGroupMeshes are
library-restricted in the pinned version and are deliberately not used. No
coverage-percentage approximation, dependency upgrade, or experimental API is used.

During movement, cached rendered strokes receive only a preview translation,
preserving layer/element draw order. Replacement sample lists and meshes are
prepared on the worker at release, then handed to committed rendering without
meshing the replacements on the UI thread. View/Canvas calls stay on the UI thread.
Page publication, Undo, canceled gestures, and detachment invalidate stale worker
generations. Focus/size changes cancel active contacts while completed actions
awaiting publication survive those window transitions. Canceled or rejected moves restore originals;
accepted moves retain the preview until page publication. Later input waits while
a completed selection edit is awaiting publication, preserving edit order.

A single eligible finger can drag selected objects. A second eligible finger
cancels that provisional drag before viewport navigation; the viewport checkpoint
exists before this handoff, so a later cancellation restores the viewport without
document Undo. Stylus contact quarantines existing touches via the shared contact
filter; cancellation of an excluded palm does not cancel the active pen lasso.
No new palm classifier or size threshold was introduced. Uncalibrated palm/finger
ambiguity and contacts withheld by Android remain device limits.

Selection stays local to the current page; it creates no revision. Same-page
updates prune missing IDs and keep surviving ones, refreshing rendered bounds.
Tool/menu changes preserve selection. A released outside finger tap deselects.
With Pen active, an outside tap clears selection without writing a dot. An
outside drag writes from initial contact, even after a [shortcut](pen-buttons.md)
or a change of editing page. Geometry may move outside the physical
page without clipping stored samples; page/canvas rendering clips remain in force.
See [toolbar controls](editor-toolbar.md#lasso-controls--24-october-2026) and
[verification evidence](testing.md#lasso-milestone-1--24-october-2026).

Milestone 2 implements the private clipboard and contextual recoloring below.
Proportional scale, continuous rotation, and mirrors are implemented in milestone 3 below.

### Clipboard and recoloring adapter — milestone 2

A private process-scoped clipboard instance is injected into each selection
controller. Snapshots own unmodifiable stroke/sample lists and a rendered-geometry
center in document points. They hold no View, renderer, document session, or
system-clipboard handle. Copy is not a document edit; Cut publishes its snapshot
only after the deletion command is accepted. Undo changes documents, not clipboard
memory. Duplicate does not change the clipboard.

Insertion and recoloring reuse the selection worker. New identities/capture order
are allocated before meshing; completed immutable meshes transfer through the
same sample-list cache used for movement, avoiding replacement meshing on the UI
thread. Duplicate preserves source layer order; Paste appends the copied visual
sequence to the destination’s existing editable layer. Accepted insertion
publication selects fresh IDs before notifying the ViewModel; the adapter avoids
overwriting them with pre-publication Compose selection state.

Pen-hold Paste uses a separate pointer-ID/device-aware detector. Pen contacts
continue through ordinary wet ink/lasso capture until stationary hold recognition.
Recognition cancels only that provisional contact, then shows Paste. Remaining
contact events are consumed until lift; cancellation dismisses Paste. Fingers
cannot start a Paste hold, and palm contacts remain governed by the shared filter.
A release from an unrelated or canceled palm does not finish the held pen action.

Contextual color choices enter the ViewModel as a page/selected-ID request and
are acknowledged when the adapter accepts them. An earlier edit backpressures a
later request until publication; Undo/page/selection changes discard stale
requests. Geometry preparation stays on the worker. Ordinary window changes
cancel active gestures/holds while allowing completed button/color edits to
publish; page changes, Undo, and detach still invalidate stale work.

See [milestone 2 evidence](testing.md#lasso-milestone-2--24-october-2026). Physical
palm comfort, pen-hold discoverability, and long-press comfort remain device checks.

### Transform adapter — milestone 3

`StrokeTransform` defines document-point rotation, reflection, translation,
uniform brush scaling, and independent signed path-axis stretch about an explicit
anchor. Rotation and mirror buttons use the actual ink center. Corner resizing
captures the opposite frame corner; side resizing captures the opposite frame
side. The anchor and original frame remain immutable for a contact, including
when an axis crosses zero. A press within a 48 dp target keeps its original grab
offset instead of jumping to the dot center.

`AnchoredResize` projects corner movement onto the original diagonal to preserve
aspect ratio; a negative factor flips both axes. Side gestures use the signed
ratio on their single axis, preserving the other dimension and the brush width.
Magnitude is constrained to 0.001–100 per contact, allowing a crossing without
creating zero-width/invalid brush data. The live frame is the transformed starting
frame; it is not re-expanded to the minimum after each sample. Accepted resize
publication retains those frame dimensions in session state. Undo/page changes
recompute from ink; frame data is never stored in documents.

Uniform scale/rotation/mirror previews reuse cached SDK meshes, dirtying only
affected chunks. Side previews cannot use an anisotropic mesh matrix: that would
also distort nib thickness. Instead, one ordered worker bakes path coordinates
and builds immutable preview meshes with the original brush. Requests coalesce
to the latest pending position, with at most one in flight and one pending;
completed previews publish at display-frame cadence. The box moves immediately,
while ink shows the newest completed same-gesture mesh. Stale generations never
publish. Historical geometry and sample metadata remain unchanged except position.

Completed transforms prepare immutable replacement meshes on that same worker.
Uniform corner scale multiplies brush size/epsilon; sides keep both unchanged.
Timing, pressure, tilt, orientation, interpolation flags, identity, capture order
and layers survive. `EditStrokes` validates sources and publishes one atomic
command. Preview remains until accepted publication; rejection/cancellation or
page/Undo/detachment discards provisional work and restores originals. A second
eligible finger cancels resizing before viewport navigation. Shared palm filtering
and pen priority apply to all handles and side bands. Off-page data stays intact;
page rendering clips ink while controls dock inside the canvas.

See [resize verification](testing.md#fixed-anchor-resize-review--24-october-2026).

## PDF vector boundary — 24 October 2026

`prepareInkVectorOutlines` is a narrow background-only export boundary over the
same pressure brush and public cached-mesh outline APIs used by the renderer.
It returns ordered physical-point contours plus original color/alpha; contours
in one render group must be filled together using even–odd filling. The PDF proof
creates vector paths from those contours, rather than screenshotting a page or
inventing a second pressure curve. Source samples and canonical strokes are not
modified. Real native outlines, including translucent pressure ink, were exported
and independently rendered on API 33 and TCL; [evidence and limits](pdf-backend.md).

No PDF background or Text recognizer is connected to `InkEditorView` yet. Later
integration must use its existing viewport/clipping and shared contact filter,
keep original PDFs immutable, suppress ink in Text mode, and cancel provisional
text selection before navigation when a second eligible finger arrives. Physical
palm/stylus behavior over PDF backgrounds remains unverified.

## PDF text input — 24 October 2026

TEXT is a derived selection mode with no ink capture or document commands. It
receives stylus input or the same eligible-finger stream as lasso/navigation;
there is no separate palm classifier. A second eligible finger cancels provisional
text selection before viewport navigation. Per-contact cancellation restores the
previous range. PDF glyph rectangles use physical rotated top-left page coordinates
and the existing canvas transform. Highlights clip to the page; handles and Copy
stay reachable within the canvas. Explicit Copy writes Unicode scalars to the
system clipboard, separate from the private stroke clipboard. Textless scans do
not invoke OCR. Physical palm/handle comfort still needs user validation.

## Large-note storage milestone — 25 October 2026

[Schema 5 and measured opening behavior](large-note-storage.md) supersedes the
earlier whole-note JSON limit and failed-save editing policy. Page records preserve
source samples and ordered layers; Xournal++ exchange followed in separate milestones.

### Faster handwriting page display — 25 October 2026

The [page-display follow-up](large-note-storage.md#follow-up-page-display-and-return-visits)
retains bounded recent-page renderer data and prepares opaque pressure-pen outlines
on background workers. It preserves source data, layer order and translucent SDK
rendering. See that report for benchmark methodology, actual timings, cache limits,
appearance checks and remaining first-open costs. No new format/dependency is used.

## Focused rare-stroke reliability fix — 25 October 2026

A deterministic device regression reproduced a lost-stroke race: an earlier edit
published while the next pen contact was down caused `setPage` to cancel that
contact, even though it still belonged to the same page and coordinate space.
The adapter now preserves active pen capture for append-only same-page updates
with identical dimensions/background. This is a shallow identity/prefix check;
it does not rescan source samples. Page changes, destructive/replacement updates,
window transitions, and system cancellation retain their cancellation behavior.

Each started SDK stroke records its source page until its completion callback.
`CapturedStroke.pageId` carries this transient identity to the editor operation;
completed live input never depends on the page displayed at callback time. A
missing source page produces a rejection, not fallback to the current page. The
wet-to-dry pending preview is drawn only on the stroke's source page. Canceled
contacts cannot later submit an orphan SDK completion. Synthetic adapter callers
may omit the page identity, retaining their previous current-page behavior.

An accepted document Undo advances an editor-only input reset token. The Android
adapter receives that token before page publication and invalidates provisional
and queued captures, including an Undo that restores content as an append. The
token is not persisted. Redo and visibility-aware history are still pending in
the next agreed history milestone.

This was a bounded code review and targeted regression investigation, not palm
threshold tuning. Existing opt-in contact diagnostics were sufficient; no new
logging subsystem or dependency was introduced. The demonstrated race is fixed,
but the cause of every rare physical missed stroke is not established. Further
physical evidence from the user may identify another cause; this does not hold
up the remaining agreed features.

## Reopened stroke intersections — 25 October 2026

The outline fast path originally overrode SDK paths with even-odd filling. This
introduced white gaps where rendered contours overlapped, visible on reopening
when committed geometry was rebuilt instead of showing wet ink. A synthetic
figure-eight reproduced 1,303 missing interior pixels compared with the SDK at
440 × 440, without any storage operation. Restoring the SDK's default non-zero
winding rule removes those gaps while retaining genuine enclosed letter counters.

This is a derived rendering correction, not a source-data repair. The actual
schema-5 save/reopen integration test preserves every brush/sample field and
renders its mapped samples without gaps. No document revision, migration, stored
geometry rewrite, or dependency change is required. Process-local paths/display
lists are rebuilt normally after app update; no persistent render cache exists.
The rule applies to Ink outline contours, not the intentionally separate even-odd
freehand-lasso inclusion policy. Translucent screen ink retains its SDK fallback.

Coverage includes a single-stroke “e”, dense self-crossings, retraced segments,
closed loops with real counters, separate ordered strokes and translucent
crossings. The real-window hardware comparison now uses a dense figure-eight;
the earlier silhouette-only fixture was insufficient to catch small internal
gaps. Exact SDK interior-pixel checks supplement that hardware/antialias check.
PDF vector contour output uses the same corrected non-zero winding contract.

## Adaptive page preparation — 25 October 2026

The editor owns the resource-selected page window; Ink receives allowed page IDs
and invalidations for stale inactive sources. Retained display lists share
prepared geometry and release compositing textures while inactive. Preparation
uses two bounded worker lanes for the requested page and one for speculative
work, with cancellation between strokes. Public sample/outline counts estimate
resource weight; no restricted raw-buffer API is used.

A narrow input-activity callback reports transitions, not sample coordinates or
whole-screen state. Active pen, filtered fingers and provisional/committing edits
pause speculation; an excluded palm alone does not keep it busy. The separate
render-memory callback reports active compositing layers after drawing. Existing
pen capture, palm classification and nonzero Ink contour filling remain intact.
See [adaptive preloading](page-preloading.md) for evidence and limits.

## Rolling Undo acceptance — 25 October 2026

The adapter's Undo callback returns true only if history actually applied. A false
result ends the sequence, preventing hidden-page/broad-action warnings from being
stepped through by rapid taps. Two/three/four valid nearby chords produce one/two/
three Undos. Existing movement, timeout, pen, pointer cancellation, extra-contact,
page-change and lifecycle resets still apply.

Accepted history increments the provisional-input reset token but preserves the
rolling detector. A separate sequence token handles toolbar Undo/Redo, blocking
and navigation. Contact reset retains excluded resting palms until their physical
UP. Neither gesture recognition nor a blocked history request changes the viewport
through document Undo. Physical palm acceptance still requires real use.

## Toolbar color selection — 25 October 2026

Pinned toolbar colors use the existing contextual selection-color request and
ordered recoloring worker. They do not introduce a second recoloring algorithm
or push pointer samples through Compose. With an active selection, the adapter
prepares ordinary replacement strokes, retaining source identities/metadata and
selection; accepted edits enter normal document Undo/Redo and persistence. Pen
color/recent preferences remain untouched. Outside selection, pins set the next
pen color through the app-wide preferences contract. Toolbar swatch dragging is
ordinary Compose scrolling and does not reach the canvas gesture recognizers.

## Configurable barrel buttons — 25 October 2026

See [button routing and hardware limits](pen-buttons.md). Touch, hover, generic
motion and supported key aliases normalize before tool routing. Only button edges
and device metadata cross to observable screen state. Base tool preferences,
effective overrides and editor-session toggle latches have distinct owners.

`PenContactRouter` finishes/starts logical segments without moving their physical
coordinates. The deferred queue stores resolved configuration with each event.
Cross-tool input waits for asynchronous finished-pen acceptance/publication before
using that page's geometry; consecutive Pen writing keeps its existing fast path.
A completed queued gesture survives later hover exit. Source-page navigation,
explicit history reset, device loss and cancellation still invalidate provisional
input. Lasso completion consumes remaining contact until physical UP. Synthetic
transitions bypass selection icons and preserve samples, pressure and page origin.

## Typed boxes and mixed selection — 26 October 2026

The shared contact filter handles writing-tool placement and the native on-page text field; a writing tap requests a box without creating ink. Second-finger navigation retains its existing priority. IME composition is not replaced during draft rebinding. Lasso treats typed boxes as rectangular objects and prepares new layouts on its ordered worker. Erasers affect ink only. Text-containing groups permit translation and positive proportional scaling; side stretch, mirrors and rotation are hidden. The private clipboard can carry immutable text across notes. See [typed-text details and limits](typed-text.md).
