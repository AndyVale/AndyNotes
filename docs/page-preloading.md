# Adaptive page preparation — 25 October 2026

## Implemented behavior

The requested page gets priority. After it is visible and input has been idle for
300 ms, one editor-owned coordinator progressively prepares nearby pages. The
window is centered on the current page and clipped to document boundaries.
Nearest missing pages come first; navigation direction breaks equal-distance
ties. There is **no page-count or radius cap**: one expensive page or more than
100 lightweight pages can be appropriate. A ready page can be displayed
without rebuilding its Ink geometry. A matching in-flight preparation can
become the foreground request.

Visible pages, the focused page and the editing owner have priority. Of the
remaining byte budget, roughly half can retain already prepared pages by
visit frequency, breaking ties by most recent focus. One visited page can
exceed its share if it fits the remaining budget. Nearby preparation gets
unused space, and spare capacity can keep more visited pages. This policy
never fetches a distant page solely for its visit count. A change of focus
counts once. Rebinding, text extraction and speculative loads do not count.
Every 32 focus changes, counts halve, with a minimum of one for resident
visited pages. The history is local to the editor session.

A tablet regression alternates between pages 1 and 50 three times in each
page mode with a 64 MiB budget and synthetic 1448 × 2048 backgrounds. It
checks that each destination renders once and neighboring pages load too.

### Progressive PDF rendering

When focused on a PDF page, the coordinator reserves up to one eighth of the
existing byte budget for read-only previews. Required visible pages and the
editing owner take priority. Preview entries include the matching ink geometry
and a 512-pixel PDF background, with least-recently-used eviction. They can
survive eviction of their full-size counterparts. Edits invalidate stale
previews. Backgrounding or closing the editor releases this tier.

Both page modes can display the preview while waiting for the 2048-pixel
background. Only the full page counts as editable or displayed for undo.
On a miss, the foreground request tries a preview first if memory permits.
A failed preview falls back to full rendering. After preparing nearby full
pages, the existing idle worker looks beyond that window for previews, using
the same work allowance. A cold reader, insufficient memory and complex
pages can still cause a loading indicator.

The coordinator owns handwriting geometry/outlines, PDF backgrounds and PDF text
under one budget. PDF text is lower priority than visual preparation. The PDF
provider no longer holds competing two-entry bitmap/text caches. Ink retains
visited display lists only inside the coordinator's chosen window, sharing the
prepared geometry. Inactive pages do not retain full compositing textures.
Same-page edits reuse unchanged strokes; source changes invalidate stale inactive
render resources. Cancellation prevents late work from replacing edited pages.

## Resource policy and limits

Initial estimated derived-cache memory is one quarter of Android's app memory
class, clamped to 24–96 MiB; low-RAM devices use one eighth, clamped to 8–24 MiB.
System headroom above the low-memory threshold additionally caps it at one eighth
of that headroom. Admission keeps a reserve of 10%, up to 4 MiB, to reduce churn.
The active page is pinned even if it alone exceeds the budget; speculative work
then stops. Pressure trims inactive resources; backgrounding retains only the
active page, and detachment releases the cache and unregisters listeners.

PDF bitmap allocation counts and active compositing-layer dimensions are known.
Ink's public input and outline-vertex counts estimate native mesh, path, and
object overhead; restricted raw mesh-buffer APIs are deliberately not used.
Observed page weights and preparation cost refine subsequent estimates, including
unvisited pages. These are conservative **cache estimates, not exact heap sizes
or a total-process memory cap**. Source documents, runtime, GPU resources, garbage
awaiting collection and worker temporaries also consume memory. Eviction releases
references rather than recycling bitmaps that may still be drawn by Android.

At most one speculative job uses one of the two shared geometry worker lanes.
Writing and eligible touch activity cancel it at a stroke boundary; the requested
page may use both lanes. A navigation/foreground episode gets at most 4 seconds
of speculative preparation work while charging, 2 seconds on battery, or 0.5
seconds below 20% unplugged. Work accounting uses the greater of elapsed time and
recorded preparation CPU/render time, including canceled work; short writing
pauses do not reset that allowance. One indivisible native stroke/PDF operation
can overrun it. Power saver, moderate-or-higher thermal status, or low-memory
state suppress speculation. Signals are event-driven, using a nonexported system
receiver and paired listeners: no polling, wake locks, added permissions or network.

This is volatile derived data. There is no new storage schema, persistent render
cache or dependency upgrade. First-time geometry, repository opening and PDF
worker startup can still take noticeable time. Multiple simultaneous visible
pages remain future work; the page-local ownership avoids a fixed three-page
assumption.

## Actual verification

The TCL 9469X (Android 16/API 36) isolated fixtures used synthetic content only.
125 lightweight pages fit a 16 MiB test budget; pressure reduced this to the
active page. The ten-page dense fixture has 1,500 strokes and 100,500 samples per
page. The automatic device policy retained **four pages**, approximately 48.3 MiB
of estimated resources within a 64 MiB budget. Forty prepared-page switches,
measured through Android's committed-frame callback, yielded **62.4 ms p95 in
debug and 47.7 ms p95 in release**, below the 100 ms target in both final runs.
This is prepared navigation, excluding Activity startup, not cold-open latency.

Release process PSS was 127.0 MiB before surface creation, 198.9 MiB after the
first page and 236.6 MiB after caching/navigation; native allocated heap at the
last sample was 56.6 MiB. PSS includes shared/runtime/test/graphics effects and
must not be interpreted as exact per-page allocation. The estimated cache weight
is not subtracted from process PSS as though they measured identical things.

The five-test release run covered lightweight/dense documents, mixed PDF/paper
visual and text reuse, real synthetic stylus input interrupting prefetch, and
surface detach/reattach. A separate 300-page crowded fixture checks distant jumps
and bounded retention. Its pages share immutable synthetic source samples to
avoid allocating 30 million JVM samples; each page still prepares its own derived
geometry. This is a cache/navigation test, not a 300-page storage-load benchmark.
Ten coordinator tests and five pure policy tests cover scheduling, centering,
pressure, power-saving policy, cancellation, foreground adoption, stale sources,
text failure and shutdown. All local suites, lint and assembly passed; 49 focused
Ink device regressions passed. See [testing](testing.md#adaptive-page-preloading--25-october-2026).

A release Perfetto recording of the five-test run found 147 speculative slices,
all on workers (2,079 ms summed elapsed duration), and two foreground worker
partitions (815 ms summed duration). Across 49 publications, the longest UI
publication was 18.9 ms; 54 committed draws peaked at 23.2 ms. The trace ends only
0.97 seconds after the last prefetch, so it does not prove long-term idle battery
behavior. Deterministic scheduler tests separately verify no repeated work during
10 seconds of idle/suspended time. Battery lifetime, real thermal transitions,
physical stylus/palm comfort and Android Studio sync were not revalidated.

[Machine-readable synthetic measurements](../testing/evidence/2026-10-25-adaptive-preloading.json)
contain the final debug/release samples. Private note contents and traces are not
committed.

## Reproducing the trace analysis

Use the Android profiler skill's pinned `trace_processor` wrapper and official
recording helper. Record the separate `com.andyvale.notetaking.feature.editor.test`
package with `sched gfx view` categories. The local recording was
`/tmp/adaptive-preload-final.pftrace`; it contains synthetic fixtures only.
Load it once into a named session, include `slices.with_context`, and inspect
`SELECT * FROM thread_slice LIMIT 0` before querying. The validated summary was:

```sql
SELECT s.name, s.is_main_thread, COUNT(*) AS calls,
       ROUND(SUM(s.dur)/1e6, 3) AS total_ms,
       ROUND(MAX(s.dur)/1e6, 3) AS max_ms
FROM thread_slice s
WHERE s.process_name = 'com.andyvale.notetaking.feature.editor.test'
  AND s.name IN ('Ink.prefetchPage', 'Ink.preparePage',
                 'Editor.publishPrepared', 'Ink.committedDraw')
  AND s.dur > 0
GROUP BY s.name, s.is_main_thread;
```

The query separates worker preparation from synchronous UI publication. It is
not a frame-jank or battery-lifetime measurement. Stop the trace session afterward.

## In-place app review

The debug app was installed in place after the user-approved local backup. The
existing Tokenizer note opened at Saved revision 1936 and navigated to page 2 of
2 with the toolbar available. SHA-256 maps of all 18 private library, PDF-asset
and recovery files matched before installation and after this read-only check.
No original strokes or pages were added, removed, transformed or recolored.

## Typed layouts — 26 October 2026

Prepared typed-text layouts share the existing page cache and byte budget. Their
measured preparation CPU time participates in the same speculative-work policy;
text-heavy pages are not treated as free to prepare. Font programs are bundled
app resources, not duplicated managed note assets. See [typed text](typed-text.md).
