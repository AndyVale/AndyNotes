# Implementation status and review gates

This is the current implementation summary. Dated design and test records describe
the build they evaluated. A passing test does not grant product approval.

| Area | Available now | Evidence and remaining checks |
| --- | --- | --- |
| Library | Nested folders, selection, batch moves and deletion | [Batch moves](library-batch-moves.md) cover stale selections and failed writes. TalkBack and larger font sizes still need review. |
| Pages | Single page by default or Scroll pages in Settings, two-finger pan and zoom, cross-page lasso moves and page-local text drafts | The continuous-page device suite checks page identity, cancellation, draft safety, mixed PDF pages and bounded preparation. Physical Scroll pages and palm checks passed in the proof app. The user confirmed the [cross-page flicker fix](imported-lasso-loading.md#cross-page-moves-in-scroll-pages). |
| Ink | [Fixed width, pressure and highlighting](writing-tools.md), [patterns](pen-line-styles.md) and [Magic pen](magic-pen.md) with retained source samples | Device tests cover pending geometry, stale recognition results and freehand fallback. Magic pen recognizes shapes. Handwriting search is a separate future feature. |
| Text | The Text tool selects PDF text and creates rectangular Plain or Markdown fields. Markdown includes offline LaTeX. | [Text fixtures](../testing/text/README.md) and [math checks](../testing/math/README.md) document rendering limits. General rich-text editing remains deferred. |
| Images | Draw a frame with Image, choose Gallery or Files and use the same selection controls for device images and Xournal++ PNGs. | [Image storage and insertion](image-storage.md) covers formats, recovery and tests. Notes containing device images cannot be exported until privacy-safe sharing is available. |
| PDF | Managed import and [single-note export](pdf-backend.md) in two modes | Provider reads are cancellable. A failed export may leave a partial destination under user control. Bulk PDF export remains planned. |
| Xournal++ 1.3.8 | [Subset import](xopp-import.md) and [single-note editable export](xopp-export.md) with dependencies and optional companion restoration | The user successfully exported and reimported their example. The [desktop evidence](../testing/xopp/export-evidence/README.md) covers a defined subset. ZIP import, multi-note and whole-library project transfer remain open. |

## Storage and rendering performance roadmap

Milestones 1–10 are approved and milestone 11 is in review. Review each against the same tablet
fixtures before moving to the next.

1. **Binary stroke storage.** Replace embedded stroke and recognition JSON,
   share identical captures and omit exactly reconstructible geometry. Keep
   observed input for [handwriting search](recognition-and-search.md).
   Compare bytes, read time, write time and visual fidelity across tools.
2. **Lazy loading.** Verify visible pages first, then check remaining pages
   in the background. Test late corruption without losing new edits or
   retiring the last verified recovery revision.
3. **Stroke rendering.** Reduce geometric unions while preserving joins,
   patterned strokes and highlighter coverage at self-intersections.
4. **Progressive rendering.** Show accurate page previews during preparation.
   Prevent edits against stale or incomplete geometry.
5. **Editing complexity.** Maintain capture order and identity indexes across
   edits, page transfers and undo without eagerly loading every page.
6. **Persistent previews.** Retain revision-matched page images in private
   storage. Measure library tap to visible content against the 300 ms target.
7. **Immediate writing.** Accept new strokes on verified pages before all
   prior geometry is ready. Test handoff without duplicates or lost ink.
8. **Regional rendering.** Use spatial indexes to prioritize visible and
   edited regions for preparation, erasing and selection.
9. **Adaptive scheduling.** Prioritize visible content during fast navigation
   and restore full detail when motion slows.
10. **Persistence.** Measure incremental saves and inactive session memory.
   Preserve undo across note switches while the process lives. Keep undo
   in memory and make each durable save independent of shutdown callbacks.
11. **Release storage verification.** This review covered the storage format
   before image references. Check every retained revision, editable content,
   page geometry, library placements and managed assets before publication.

### Incremental saves and inactive sessions

The store now budgets weak page-record references by page count (10,000
across documents) instead of evicting an entire note after eight others.
An unchanged layer list can reuse its existing blob. A changed page still
writes a complete binary record. The manifest, verification, sync and
recovery rules are unchanged.

A verified, unedited session can be collected once readers let go.
Verification runs in application scope. A first edit starts the long-lived
save worker once verification permits writing. This keeps edits and undo
available across note switches while the process lives. Reopening a
reclaimed note reads it from disk. Memory can still grow with the number
of edited documents. Durability requires a successful save, independent
of closing the editor.

`SessionPersistenceDeviceTest` uses ten synthetic notes with eight pages
each, 500 strokes per page and 67 samples per stroke. On the TCL release
test, a single stroke on returning to the first note took 168 ms from
submission to durability before the changes and 50 and 28 ms in two final
runs. After requesting garbage collection, process PSS fell from 107 MiB
to about 33 MiB. Eight of nine read-only sessions were reclaimed in both
runs. Collection timing and memory readings vary. These are storage tests,
excluding editor and rendering caches.

For review, edit a dense note, visit other notes, return and undo. After
the saved indicator appears, restart the app and check the last saved
content. Undo history is process-local.

### Adaptive scheduling

Scroll pages measures vertical travel in viewport heights per second.
At two heights per second or faster, the editor pauses speculative work
and prioritizes visible previews. Cached full pages stay available. After
120 ms without another fast frame, full detail resumes even with the
scrollbar held. These thresholds are tuning defaults.

The passive loader cancels an unfinished page that has left the viewport.
Active editing, undo handoffs and atomic cross-page publication keep their
own priority. Pages without a safe independent preview, including annotated
PDFs, still need full preparation. A failed preview falls back to full
rendering. Unverified content stays blocked.

The release test `fastScrollDefersDetailAndCancelsObsoleteVisibleWork`
uses a synthetic 100-page PDF provider on the TCL tablet. It blocks a
middle render, jumps to the last page and checks cancellation, preview
publication and full rendering without a second gesture. It tests scheduling
independently of PDF decoding speed.

For physical review, scroll rapidly through the Field notes stack and a
large PDF, reverse direction, then slow down or hold the scrollbar still.
Check that detail returns without lifting, cached pages remain visible,
and writing and undo still work on the destination.

### Large lasso groups

The original crowded-page benchmark selected only 25 strokes.
`LassoPerformanceTest.thousandStrokeGroup` selects all 1,000 pressure
strokes (128 samples each), then alternates five horizontal moves. On the
TCL tablet the first selection took 214 ms before and 63 ms after the
change. The benchmark's upper sample (fourth of five) for the first drag
frame fell from 80 to 20 ms, and release to the committed frame from
680 to 449 ms. These are short release test runs, excluding storage.

A pressure mesh entirely inside the lasso with no possible edge contact
can skip outline extraction. A whole display group can translate in place.
On release, a same-page translation reuses the SDK meshes and complete
display lists of uniformly moved groups. Mixed groups redraw. Hit testing
accounts for each mesh offset. Rotation and resizing still rebuild meshes.

Each moved ink stroke exposes its final sample coordinates through an
immutable list with one accumulated translation. The normal background
save writes those coordinates into the existing binary record. The shortcut
is session-local. Reopening requires no extra operation or format migration.
The save indicator still tracks durability independently of frame timing.

In two later TCL release runs the fourth of five release-to-frame
measurements was 37 ms and 46 ms respectively with deferred translation and display list reuse.
This benchmark excludes disk writes and cross-page transfers.

Undo and redo can reuse displayed meshes when the two revisions share
the same input list and brush and differ only by a translation. The tablet
tests check immediate publication for 1,000 strokes in both page modes and
check pixels after restoring a smaller whole group. Unrelated replacements
still use the previous-frame handoff.

Freehand loops with more than 16 edges use the page bounds index on the
loop segments as well as on the strokes. The original points remain intact.
On a 320-segment oval crossing dense handwriting, the TCL release test
selected 694 of 1,000 strokes before and after the change. First selection
went from 213 to 167 ms and the third of four subsequent
measurements went from 56 to 27 ms.

A stylus down in the canvas margin or a page gap dismisses a lasso
selection or finishes a text draft through the normal editor callback.
Selection handles and text controls retain priority. Toolbar events stay
outside canvas handling.

For physical review, select several lines on Field notes - dense page,
drag back and forth, release and immediately start another move. Repeat
with a partial line and a freehand lasso. Check the boundary, cancel a
move and verify undo and redo.

### Regional drawing

At constant zoom the renderer translates unchanged complete display
lists as the page pans. Recording is restricted to intersecting groups.
A small group crossing the viewport edge keeps its whole recording, so
the next frame can reveal more of it. Oversized groups stay clipped and
are recorded again when the viewport moves. Changes to scale, selected
geometry or eraser previews invalidate affected recordings. Individual
mesh and native path bounds also reject drawing outside the canvas clip.

`RegionalDrawingDeviceTest` counts hardware recordings on a tall synthetic
page and checks actual window pixels after scrolling. A small pan reused
the existing group. Scrolling to the bottom recorded the second group.
The first 1,000-stroke lasso selection took 58 ms in the combined run.
These changes do not defer building offscreen editable meshes. Opening
still prepares the full page before all tools become available.

For physical review, open both Field notes fixtures in Test. Zoom in,
pan slowly across handwriting, reverse direction, move a selection over
a viewport edge, erase and undo. Check for seams, stale ink and jumps.

### Regional editing

Selection and native-vector erasing use a worker-owned bounds tree per
page snapshot. Queries include touching edges and restore stacking order.
The lasso delays copying outline vertices and initializing per-stroke mesh
indexes until the selection bounds reach them. The eraser expands native
bounds for the widest segment before testing exact cuts, including pattern
gaps. Pressure ink retains its existing 32-segment eraser index.

In one TCL release test on 1,000 pressure strokes, selecting 25 strokes
first took 160 ms before and 85 ms after the index change. Warm selection
p95 was about 31 ms in both runs. These are individual observations.
The pressure eraser benchmark does not measure native-vector filtering.

### Immediate writing

In Single page and Scroll pages, a verified handwriting raster or plain
PDF preview accepts new stylus ink, including on a neighboring visible
page. Pages awaiting verification, loading placeholders and annotated
PDF previews without a complete raster still wait. Lasso, erasers, text
and paste require the full editing surface. No new document format is
involved. The normal session owns each completed stroke and durability
still depends on the save indicator.

The rendered preview stays separate from the page model. The editor
retains pending ink over the preview and reuses the prepared geometry to
catch up with accepted appends before swapping frames. Only pages with
newly displayed ink join history scope early. Withdrawing an early stroke
removes its temporary display and pending publication. A destructive
change invalidates incompatible work.

The release editor test
`writeOnVerifiedPreviewBeforeGeometryAndThroughPublication` blocks mesh
preparation for a synthetic 500-stroke page. It sends stylus events,
simulates undo by restoring the prior revision, writes again and keeps
a stroke down across publication. It checks both modes and a neighboring
scroll page. This fixture uses an in-memory callback.

For physical review, open Field notes - dense page and Field notes -
scrolling in Test. Write as soon as the preview appears, continue into
the full frame, undo and redo, then wait for Saved and reopen. Check
for duplicated, missing or displaced strokes and try the eraser after
the handoff. This milestone does not reduce time to the first preview.

### Persistent previews

The editor keeps disposable PNGs in private cache storage for eligible
handwriting previews and unannotated PDF pages. It limits the directory to
128 images and 64 MiB after successful writes. A copied page loses its
record identity until persistence confirms its contents. Lookup uses the
verified record digest, dimensions and PDF background where applicable.
An empty PDF page needs only the PDF reference, geometry and dimensions.
Missing or unreadable images fall back to regular preparation. No note
format changes are required. The OS may evict these files at any time.

The first tablet trial used the original debug app, a fresh process for
each opening and the library icon click action. Times in milliseconds end
at the first pre-draw reporting the corresponding state. They exclude
display scanout. The trial preceded a final scheduling change that checks
disk before waiting for in-flight geometry.

| Test note | Opening | Editor surface | Preview | Editable page |
| --- | --- | ---: | ---: | ---: |
| Field notes - dense page | First | 602 | 1465 | 2385 |
| Field notes - dense page | Repeat | 945 | 972 | 2629 |
| Field notes - scrolling | First | 618 | 1315 | 2097 |
| Field notes - scrolling | Repeat | 630 | 663 | 2020 |

One pair per note is diagnostic only. Both repeat openings missed the
300 ms target before the first editor frame. Profile navigation, verified
first-page reads and editor initialization separately in a release-like
app before deciding where to spend the next performance effort.

For physical review, open both notes in Test, leave each open until ready,
then reopen after a process restart. Move a large lasso group on one page
and across pages, undo, save and reopen. Check for blank frames and stale
positions. The user confirmed the move fix on the tablet. Undo and redo restore
strokes without the meshes staged by a drag. During a same-page rebuild
with unchanged paper and dimensions, the last frame stays visible under
the transfer input guard. A failed rebuild releases the guard and hides
the stale content. Normal pen appends keep their separate live path.

The release editor regression
`undoAndRedoKeepThePreviousFrameUntilLargeReplacementIsReady` alternates
two 64-stroke revisions, blocks preparation, repeats the UI binding and
checks the old ink pixels, history visibility and input gate in both modes.
Physical undo and redo with the full Field notes selections remain to check.

### Scroll pages while geometry is busy

A separate preview worker handles up to three visible requests, starting
with the viewport focus. This lets eligible dense handwriting and plain
PDF pages display while another page is building editable geometry.
The worker uses verified cached images or creates temporary previews.
Changing demand cancels obsolete requests. Multiple dense pages can use
up to two 1,024-pixel square images plus bookkeeping within the existing
one-eighth budget and available headroom. Annotated PDFs still need a
complete composite. Verification, memory pressure and fast scrolling
can still leave gaps.

The release test `queuedVisiblePagesPreviewWhileAnotherPageIsBlocked`
holds full preparation and checks that two visible previews appear before
editing is enabled. To review physically, scroll through Field notes -
scrolling at a steady pace, reverse direction and compare a second pass.

### Opening measurements before immediate writing

Six alternating library taps on the TCL tablet used the original app ID
and a temporary locally signed, non-debuggable release build with the
project's existing minification setting (off). Each trial started a new
process and opened Test before tapping the note icon. All six hit private
preview storage. No OS cache flush was attempted. Temporary monotonic time
markers tracked the library click callback, editor route, first-page read,
session setup, surface creation and entry into drawing. The measurements
exclude app launch, touch dispatch before the callback and display scanout.
They measure frame state, not the latency of a physical pen contact.

| Median milliseconds over three runs each | Dense page | Scrolling |
| --- | ---: | ---: |
| Click to editor route | 24 | 17 |
| Store read including first-page verification | 57 | 41 |
| Return from storage to start of session setup | 42 | 58 |
| Edit index and session construction | 17 | 18 |
| Session ready to surface factory | 26 | 29 |
| Surface construction | 37 | 34 |
| Disk preview request to result | 34 | 36 |
| Click to first editor draw | 242 | 241 |
| Click to preview draw | 273 | 298 |
| Click to first draw reporting editable content | 1097 | 914 |

The rows describe overlapping intervals. Preview draws took 284, 265 and
273 ms for dense page and 287, 316 and 298 ms for scrolling. Five of six
fell below 300 ms. These values cannot guarantee that target on a cache
miss, a different device or the development build. The earlier debug
timings used a different harness and cannot establish a speedup.

The wait after the preview was 597–903 ms. Prioritize accepting new ink
during geometry preparation. For further opening work, measure the delay
resuming the caller after storage and try overlapping preview decoding with
editor initialization once the first page is verified. The timing gap alone
does not identify the main-thread work responsible for it.

### Editing indexes

The session indexes element identities and maximum capture orders for
materialized pages. Ordinary pen and insertion-only vector commands update
the index after acceptance. History, transfers, verification and destructive
changes reconcile changed pages. Orders follow the highest remaining capture
on each page, including after undo. Final document verification still checks
identities against pages unavailable at the time of an edit.

On the TCL tablet, a debug instrumentation comparison used in-memory copies
of two synthetic notes. Each pass appended 60 strokes on the last page,
excluding the first ten from the median. Reversing the run order gave
1,132–1,157 µs for scan-based order lookup and append versus 56–57 µs
indexed on one dense page, and 1,794–1,799 µs versus 52–53 µs over six
pages. This measures command application including index updates, excluding
index initialization, UI, history, rendering and saves. Immutable list
copies still scale with layer size.

### Progressive handwriting display

On a foreground miss, eligible pages with at least 500 opaque pressure
strokes can show a read-only bitmap while editable geometry loads. The
bitmap uses a 1,024 pixel long edge and mean pressure width per stroke.
It stays outside the note and is never used for selection. The full renderer restores exact
pressure variation. Paper previews release their memory reservation after
the visible pages are ready.

The preview needs enough cache space and a verified page. It skips pages
with text, graphics, patterned vectors, XOPP paper, over 500,000 pen samples
or over 10,000 native vector points. PDF pages need a background preview.
These cases retain the normal rendering path.

On the TCL tablet the release editor test
`denseInkAppearsBeforeEditableMeshesInBothModes` checked visible ink and
excluded previews from editable history scope. With 1,800 synthetic strokes,
preview and editable times were 264 and 590 ms in single-page mode and
287 and 542 ms in scroll mode in the final run. Timings start at page
binding and exclude storage. Four full pages fit again in the separate
64 MiB cache test after the preview handoff.

### Stroke geometry preparation

Continuous variable-width strokes and patterns narrower than their gaps
use clockwise round-capped segments in one winding fill. This avoids
pairwise boolean operations and paints a highlighter's intersections once.
Patterns with widths reaching the gap retain resolved unions for coverage
at overlapping caps. Continuous fixed-width strokes retain the platform
stroker. Storage and recognition are unchanged.

On the TCL tablet, the release Ink test `PatternOverlapDeviceTest` measured
median preparation of 250 strokes with 64 samples each at 19 ms for pressure
highlighters, 23 ms dashed and 25 ms dotted. These are three warm trials per
tool, excluding drawing, input and document loading. The earlier pressure
highlighter and dashed fixtures took 1,079 ms and 852 ms respectively.
Interior pixel checks allow for antialiasing at edges. They do not establish
identical pixels between renderer versions.

### Opening and verification

Opening a page-backed note checks the manifest, file sizes and first page.
Other populated pages start as metadata only. The session verifies their
checksums, records and element identities in the background. Selecting a
pending page moves it ahead of the remaining queue after the current read.
Blank pages have no records to verify.

Verified pages accept edits while verification runs. Changes stay **unsaved**
in memory until the whole document passes and the writer commits the latest
revision. Killing the process before then loses pending changes. Structural
edits wait for verification, and exports wait for a complete durable snapshot.
Undo and redo acquire newly verified page contents without adding history.
Without new edits the reader can fall back to a retained revision. With
pending edits a late failure blocks saving and further edits. Keep the process
alive and retry. There is no automatic merge across revisions.

The release-library test `StrokeRecordDeviceTest#firstPageBeforeRemainingRecords`
uses 100 pages of 500 strokes with 64 samples per stroke. It requests page
100 immediately after page one. On the TCL tablet the first page became
available to the session in 21–43 ms over three runs. All records completed
in 706–1,006 ms including test assertions. These are storage timings, excluding
screen rendering. The complete model is still retained after verification.

### Binary storage checks

Page 11 uses packed 32-byte samples for both regular and vector pen input.
An identical recognition original refers to the same capture. A transformed
source can differ and then both records are retained. The writer omits
vector positions only for exact capture or shape projections. Keep the
page 11 projection algorithm stable when introducing new shape versions.
Every stored page must match the supported binary header.

Build the isolated test package with
`./gradlew -PlibraryTestBuildType=release :data:library:installReleaseAndroidTest`.
Run `StrokeRecordDeviceTest#projections` with instrumentation argument
`-e phase save` followed by a separate invocation with `-e phase open`.
The second process compares the document and exact bitmap pixels at two
sizes. Run `StrokeRecordDeviceTest#measureRecords` for three timed store
loads and page writes per tool (250 strokes, 64 samples each). Times are
microseconds and exclude page rendering.

### Visual fidelity across sessions

The committed result shown during editing must match the reopened note for
every element. Use the same geometry and rendering rules on both paths.
Never rerun recognition on open. Preserve curved arrows' ordered cubic
segments, endpoints, both control points per segment, head anchors and
open or closed head. Preserve cut fragments explicitly when needed.

Compare committed geometry and rendered pixels at matching viewports before
save and after a fresh process opens the durable revision. Include multiple
zoom levels, transformed and partially erased elements, mixed layers and
overlaps. Reopening a cached session alone cannot prove storage fidelity.

## First-stroke viewport regression

In Scroll pages the editor can receive the initial page request before the
canvas has a size. It now applies the latest request at the first usable layout.
A document update with the same navigation token preserves pan and zoom.
Previous and Next still align the requested page at the current zoom.

On the TCL tablet, `ViewportUiTest` in the separate `-PxoppProof=true` app
reproduced the jump after the first save and passed after the fix.
`ContinuousPagesDeviceTest` also binds before measurement, checks that repeated
strokes map to the same document location in both modes and verifies navigation
before and after layout. If the first PDF render fails, the measured page
remains eligible for a pen retry. The retry contact cannot write on an
unprepared page. Both suites use synthetic input.

In Scroll pages, movement binds already prepared pages before the next draw.
The frame callback still coordinates focus, cache eviction and new loads.
A neighboring render already in progress is retained when the page becomes
visible, even if a different page takes focus. The editor displays a [read-only preview](page-preloading.md#progressive-pdf-rendering)
when available. Missing pages can still show a preparation message. Editing
waits for the full page.
`AdaptivePagePreloadDeviceTest` checks the first displayed set after a thumb
jump and reuse of full-size synthetic PDF backgrounds. It also checks that
binding a PDF before view attachment still allows the first preview in both
page modes. The first request waits for the resource monitor's cache budget.

## Physical review

The user’s physical check in **NoteTaking XOPP proof** found stable first
strokes, zoom and page transitions in Scroll pages. Resting a palm before
and during writing, erasing rapid dashed and dotted strokes, and keyboard
positioning also worked in that check. The user also confirmed the Xournal++
export and reimport workflow on their example. Coverage remains limited to the
[tested subset](xopp-export.md). A separate Single page check, TalkBack and
larger system fonts remain open.

On a large PDF, the user found annotation responsive once the page loaded.
Page loading can still be slow. In both page modes, tap the page count to
enter a page number from 1 through the document length, then press Go.
In Scroll pages, a right-side thumb appears for multi-page documents when
the current page fits horizontally and the document can scroll vertically.
Drag slowly with a finger or stylus to scroll continuously, including within
a page. A rapid sweep over multiple pages previews the destination. Slowing
down or pausing for about 100 ms resumes live navigation without lifting.
Releasing immediately also lands at the final position. The rest of the edge
stays available for writing. The initial speed threshold is 40% of the track per second with at
least two average page lengths of movement in a sample window.

The tablet test uses 200 blank pages and checks slow movement, pauses,
cancellation, zoom visibility and page 170 in both modes. Build it with
`-PisolatedUiTest=true` and run `ViewportUiTest#longPageNavigation` against
the temporary `.uitest` package. Use the original app for physical review.
Large PDF loading and physical stylus handling still need separate review.

To repeat the viewport check in either page mode, zoom and pan down before the
first stroke. Pause for the first save, write again and check that the paper
stays under the tip. Use Previous and Next to confirm intentional navigation.

The user confirmed [button shortcuts](pen-buttons.md) after identification,
Plain and Markdown resize handles, cross-page lasso rendering and the balance
between straight and curved [Magic arrows](magic-pen.md). The user found the
updated recognition sufficient and confirmed that the extra Undo after a
[cross-page move](imported-lasso-loading.md) was resolved. Two-finger
double-tap Undo works on paper, in page gaps and in margins. The toolbar
is excluded.

## Eraser page visibility

On the TCL tablet the regular eraser removed the editing page from the
displayed set during publication, even in a fixture with no saving. Both
Single page and Scroll pages reproduced it. The stroke eraser kept the
page visible in the same checks.

The renderer reuses the eraser worker’s outlines when fragments receive
new element IDs. It matches the immutable point and width lists and checks
the remaining drawing properties. Prepared pressure-ink fragments also
stay out of the threshold for rebuilding a page. The editor device suite
covers both erasers and a mixed cut with 36 pressure-ink fragments.

## Text and selection controls

Duplicate selects the new copies so the next drag leaves the originals in place.
The editor surface regression covers mixed groups in both page modes.

With Text selected, drag a field with one finger to move it, including while
the keyboard is open. A tap opens a saved field or positions the caret in an
active field. Hold first to select words and adjust the text selection. The
blue border also moves the frame and the dots resize it.

Lasso and active text fields check the same Android movement threshold,
including batched samples and the lift position. In the editable body the
first movement beyond that threshold must precede the long-press timeout.
A second finger cancels the tentative move for pan or zoom. On the TCL
tablet, a full-window test moved a field over its letters, tapped between
letters and inserted text without losing keyboard focus.

In Plain and Markdown editing, the visible resize dot takes priority where it
touches the toolbar. Overlapping targets use the nearest dot. The rest of the
toolbar and the editable body retain their existing behavior. On the TCL tablet,
the top-dot regressions in `RectangularTextDeviceTest` failed before this change
and passed afterward. A short field also keeps its top edge fixed during a
width-only resize. `SelectionOverlayTest` checks the four visible lasso corner
dots on a small selection. Lasso already picked the nearest corner.

## Release storage

This audit of the [storage contract](storage-and-formats.md) predates
[per-note PNG storage](image-storage.md). Repeat the audit on converted
copies before replacing any existing library.
The TCL audit verified 27 notes, 81 revisions, 705 page instances and
three referenced assets. Two independent recovery snapshots passed the
same checks. The 31 available handwriting previews matched pixel for pixel.
Other pages were checked by model equality and asset integrity. The
release reader reopened every revision. No private fixtures ship with the app.

## Verification and next review

The stability review started from `37775aa`. A clean export built and passed
the local test suites. Synthetic tests on the TCL tablet covered continuous
pages, patterned strokes, Magic recognition, batch moves, XOPP import and
process restart, and single-note export. The transfer regressions in `XoppExportWorkflowTest` use a
disposable provider to check a refused PDF open and cancellation while opening
a PDF. They do not establish behavior for every third-party provider.

Run the local checks with Android Studio’s bundled JDK from the repository root.

```sh
./gradlew --offline test testDebugUnitTest lintDebug assembleDebug
```

Offline mode assumes the dependencies are already cached. For tablet checks
use the separate proof packages described in [import](xopp-import.md) and
[export](xopp-export.md). Keep production data out of instrumentation.

Review the remaining device and interoperability limits before expanding
project transfer. Complete export and restore of selections, folders and the
library are requirements. The next implementation milestone needs explicit
approval. Recognition search and encrypted folders remain later work.
