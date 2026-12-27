# Offline PDF notes — 24 October 2026

Status: managed import, immutable PDF backgrounds, Text selection/copy and durable
single-note export are implemented for combined app review. The user requested
this visible integration before further backend feedback. See [XOPP import](xopp-import.md) and
[single-note export](xopp-export.md) for subsequent exchange support.

## Try it

1. Run the app and choose **Import file** in the current library folder. Pick one
   static, unencrypted PDF. Every page becomes part of a new note named after it.
2. Write, erase, select and transform handwriting normally. These tools change
   app annotations; the PDF background stays immutable.
3. Select **Text** (T, after Lasso). Long-press a word and drag a range; adjust its handles
   and press Copy. Text is copied to Android's clipboard. Scanned pages without
   embedded text remain annotatable and show explicit no-text feedback.
4. In the editor's three-dot menu choose **PDF for viewing/printing** for compatible
   page content, or **PDF with annotations** to preserve separate annotation layers,
   then select a destination. Progress, cancellation and completion/failure feedback
   are provided. Annotation export uses an `-annotations.pdf` filename suffix.

Add inserts an ordinary paper page using the future preset, otherwise A4. It
never duplicates the PDF. Paper settings keep PDF dimensions/backgrounds fixed;
mixed notes offer **All paper pages and future pages**. The next-page preview
uses the same rule as Add. Text selection creates no ink or Undo entries and
clears on page/tool changes. The private stroke clipboard is independent.

## On-device responsibilities and storage

All runtime processing is offline in app-owned open-source code. “Isolated
services” mean private Android processes on the device, not hosted services.

- **PDFium chromium/8111** (release 19 October 2026): rendering, Unicode glyph
  text/rectangles and vector overlay generation. The approved upgrade replaces
  the historical 2.0.3/6322 native engine; no Kotlin wrapper/private handles are used.
- **QPDF 12.4.2:** exact boxes/rotation/UserUnit, static-input policy, original page
  copying and structural combination. **libjpeg-turbo 3.2.0** is its pinned native
  dependency. QPDF is not a second renderer/text extractor.

Exact archive/header checksums, matching headers/build flags and complete native
notices are retained and packaged. See [provenance](../engine/pdf/third_party/README.md).

`PdfBackend` passes seekable input/private output descriptors to non-exported,
isolated read/write services. Every Binder call verifies the host UID. Each has
one bounded serialized worker; rendering/text and export use separate processes.
Both ends buffer numeric page metadata and text geometry transfers so each
coordinate does not require a separate file operation.
Editor backgrounds travel as immutable shared ARGB bitmaps. The preview uses
512 pixels on the long edge and the full editor image uses 2048. No intermediate PNG is created for the editor background. File-based
operations, including transparent formula rendering, retain their output descriptors.
Parsing, rendering and vector preparation stay off the UI/input thread.
Original vector content remains intact for export.

The isolated reader keeps one validated document for page rendering and text.
The managed asset store still checks the requested asset before each open. The
worker compares device, inode, length and nanosecond modification and change
timestamps on the open descriptor before reuse. A different file discards the
old session before validation. PDFium borrows the session's immutable bytes.
Page and text handles close after each request. The QPDF tree is discarded
after validation. Other read operations clear the session. The host releases
the idle binding on editor detach, backgrounding or after 30 seconds idle.
The native document belongs to the isolated executor thread and closes on
thread exit. The existing [adaptive cache](page-preloading.md) owns returned
previews. Loading can still appear on a cold open or a cache miss.

### Editor navigation check

`PdfBackendDeviceTest.compareLongDocumentNavigation` generates 200 text
pages and requests pages 1, 170, 171, 172, 121, 122 and 200 at 1448 × 2048.
On the TCL tablet, one debug run measured the following elapsed times in ms,
including transfer to the caller and PNG decoding where applicable.

| Path | First request | Subsequent requests |
| --- | ---: | --- |
| File and PNG | 861 | 724, 707, 733, 675, 716, 697 |
| Shared bitmap and reusable reader | 387 | 77, 57, 51, 52, 53, 58 |

This checks rendering on a synthetic fixture. It excludes editor layout, ink,
managed asset lookup and display latency. The comparison covers both changes
together. Scanned or image-heavy files can behave differently.

PDF and XOPP import share the bounded provider I/O implementation. Metadata
queries and copies each have a 60-second timeout. Cancellation signals the
provider and closes registered resources. Each copy checks the 64 MiB limit
before writing, hashes the bytes and syncs the private staging file. A provider
that ignores cancellation can still occupy a worker until its call returns.

Schema **4** adds immutable asset identity/hash and original page index, exact
boxes, rotation, UserUnit, physical dimensions and PDF-to-document transform.
Readers for schemas 1–3 remain; older builds cannot read schema 4. Import copies,
hashes, syncs and verifies original bytes and a staged note before publication.
Source access can then disappear. Missing assets produce an error rather than a
blank page. Page deletion/Undo retains assets. Note deletion removes owned assets;
open export descriptors keep a captured revision readable through deletion.
Startup recovery discards unpublished staging/orphan assets conservatively and
cleans interrupted private PDF temporary files. See [storage](storage-and-formats.md).

Export waits for one durable revision, pins original assets under the repository
lock and builds/validates a private result before opening the destination. Later
edits do not alter it. Original content, text, embedded fonts and vectors are
copied; pressure-aware Ink outlines and paper lines become vector paths, preserving
colors, alpha, clipping and order. Export now offers two explicit policies:

- **Viewing/printing:** QPDF bakes visible static annotation appearances into page
  content first, then adds handwriting as ordinary vector page content. Missing
  supported appearances are generated by PDFium during a discarded 1×1 render;
  only vector appearance streams are copied, not bitmap pixels. Original page
  content/boxes/text stay intact. Non-appearance annotations such as links may
  remain interactive. Unsupported missing appearances fail rather than disappear.
- **With annotations:** original annotation objects remain, and one printable vector
  Stamp groups the app handwriting on each annotated PDF or paper page. This keeps
  the group separate for compatible PDF editors. Individual editable PDF Ink strokes
  and editable source text/content are not promised; some viewers omit annotations.

Both choices operate on export copies and preserve the private original and app
handwriting. The note remains editable in this app regardless of export choice.

Success follows destination write, flush and close. A picker URI grants write
access without proving ownership. Failure or cancellation cleans up private
staging files only. A failed open leaves the selected document in place. After
opening, a failed write may leave a partial file and the app warns the user.
Preparation failure may leave an empty picker-created document. The managed original
is never overwritten. Export always starts from it, preventing doubled ink.

## Supported subset and limits

Encrypted PDFs (including empty user passwords), AcroForms/widgets, malformed or
truncated input, excessive dimensions and unsupported active/document structures
are refused. Named destination/embedded-file trees, optional-content configuration,
portfolios and document actions are outside the current subset. Static annotation
subtypes are conservatively allowlisted; Square overlap has independent fidelity
evidence. Other admitted subtypes need broader fixtures; this is not an unrestricted
PDF compatibility promise.

Limits: 64 MiB source PDF, 500 pages, 14,400 physical points per visible page axis,
20,000 glyphs per extracted page, 2048 pixels per render axis, 8 MiB vector request.
The native writer caps output at 256 MiB, but the integration's validation/reimport
limit currently makes **64 MiB the effective export limit**. A watchdog terminates
a native job at 30 seconds; the client times out at 32 seconds. These bounds are
not a hard native heap quota. One original PDF source plus paper pages is supported
per note. Appending PDFs, OCR, typed text, form filling, PDF-content editing and
bulk export are deferred.

## Actual evidence

Eleven reproducible invented PDFs, a licensed embedded font, expected text/geometry
and source hashes live in [testing/pdf](../testing/pdf/README.md). Fixtures include
Unicode/ligatures/supplementary characters, scans, columns, fractional dimensions,
asymmetric crop, all rotations, UserUnit, transparency, crowded vectors, static
annotations beneath handwriting, encryption, forms and malformed/oversized input.

The upgraded backend's four instrumented tests passed on TCL 9469X/API 36 and the
ARM64 Pixel 6-profile API 33 emulator. On **each**, independent pypdf/Poppler checks
passed ten native exports (28 pages): original content/text/boxes/rotation/UserUnit,
vector overlays, unchanged source hashes and pixels outside intended ink, annotation
stacking and identical repeated exports. Three synthetic app workflow tests passed on each device and additionally
cover source-access removal, annotation/erase/Undo/transform, mixed paper/PDF pages,
page deletion/Undo, export/reimport, Unicode text and paper-only export. Independent
checks of the app-created mixed six-page outputs passed text/geometry/vector and
unaffected-region comparisons, with pixel-identical repeated exports.

The TCL app window was used for the real document-picker import, word selection,
Copy (system clipboard preview read “Selectable”), destination-picker export and
visual checks. A visual check found and fixed a highlight-transform shadowing bug;
a native-graphics regression now protects alignment. Physical pen/palm comfort
still needs user feedback. The app is not claimed physically palm-validated.

[Integration measurements](../testing/pdf/evidence/2026-10-24-integration.json)
record the native operation timing sample and functional evidence; the earlier
[backend-only run](../testing/pdf/evidence/2026-10-24.json) remains historical.
The fresh run recorded 121 operations per device, including six expected refusals.
These p95 timings (milliseconds) are a small functional sample, not a benchmark:

| Operation (successful samples) | TCL worker / whole request | API 33 worker / whole request |
| --- | --- | --- |
| Inspect (17) | 30 / 320 | 31 / 159 |
| Text (58) | 54 / 343 | 13 / 138 |
| Render (29) | 160 / 433 | 31 / 128 |
| Export (11) | 60 / 372 | 25 / 134 |

Request times include cold sandbox setup and PNG encoding, not input-to-ink latency.
Sustained crowded-editor frame/ink latency under PDF load remains unmeasured.

173 local tests, debug assembly and lint passed for the combined review; exact final
counts and device results are in [testing](testing.md#pdf-app-integration--24-october-2026).
All four native bridge ABIs build. ARM64/x86-64 PDFium ELF and bridge segments have
16 KB alignment; original 32-bit PDFium segments have 4 KB alignment. Actual 16 KB
kernel execution, non-ARM64 runtime checks, fresh Android Studio sync, adversarial
mid-write provider failures and active-worker crash recovery remain unverified.

## Reproduce

```sh
./gradlew test testDebugUnitTest lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :engine:pdf:assembleDebugAndroidTest
adb -s DEVICE install -r app/build/outputs/apk/debug/app-debug.apk
adb -s DEVICE install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s DEVICE shell am instrument -w -r -e class com.andyvale.notetaking.PdfWorkflowTest com.andyvale.notetaking.test/com.andyvale.notetaking.HiltTestRunner
adb -s DEVICE install -r engine/pdf/build/outputs/apk/androidTest/debug/pdf-debug-androidTest.apk
adb -s DEVICE shell am instrument -w -r com.andyvale.notetaking.engine.pdf.test/androidx.test.runner.AndroidJUnitRunner
```

Use install replacement to preserve the existing library. Test-created notes/files
are cleaned individually; do not uninstall the main app. Pull only synthetic
`cache/pdf-workflow` / `cache/pdf-proof` outputs and run the independent verifiers
in [the fixture guide](../testing/pdf/README.md). Normal cached builds require no
dependency downloads. The tested native tools remain NDK 29.0.14206865/CMake 3.31.6.

## Viewer compatibility review — 24 October 2026

The user confirmed exported handwriting was visible after reimport and in another
PDF viewer, but absent in Files by Google. Earlier tests rendered annotations and
therefore missed this compatibility case. The old first-page export rendered
identically to its source when annotations were disabled. A new independent
regression reproduced that failure before the fix.

The user chose two explicit exports rather than one universal annotation policy.
The printing path now works with annotation rendering disabled; annotation output
retains the separate groups. Fifteen native outputs per device (42 pages) passed
independent structure/text/geometry, source-hash, unchanged-region and repeated-
export checks on TCL/API 36 and ARM64/API 33. Both modes render pixel-identically
with annotations enabled on these fixtures. Mixed six-page app outputs additionally
verify handwriting on added paper pages and annotation-disabled rendering of every
printing page. All four native tests and three app workflow tests passed on each
Android version. The compatible synthetic export was visually checked in the
installed Files by Google viewer and showed the handwriting. This is concrete
viewer evidence, not a claim about every PDF editor or annotation subtype.

174 local tests, lint and assembly passed. Phone/tablet import action layouts were
visually reviewed; UI tests verify mode dispatch and Import file / New Folder /
New Note action order. No saved-format or native dependency change is required.
See [mode evidence](../testing/pdf/evidence/2026-10-24-export-modes.json).

## Ink intersection fill correction — 25 October 2026

Vector Ink contours now use `FPDF_FILLMODE_WINDING`, matching the pinned Ink SDK's
non-zero rule. The previous alternate/even-odd rule also reproduced intersection
gaps in export: the synthetic figure-eight lost 1,325 SDK-interior pixels in the
viewing/printing export. The regression checks both export modes against the
same rendered reference and verifies source PDF hashes remain unchanged.

The independent pypdf/Poppler verifier also checks the new synthetic exports:
non-zero fill operators in page or annotation appearance streams, exact SDK
interiors, and empty genuine counters. This changes future export appearance;
PDFs already exported with gaps must be re-exported from their editable notes.
Imported PDF backgrounds remain immutable. No PDF dependency or private document
format changes, and no original PDF is rewritten.

## Typed-text composition — 26 October 2026

When a note contains typed text, Android prepares one ordered vector/text overlay using the same bundled fonts/layout as the canvas; isolated QPDF copies the original pages and places that overlay. Viewing/printing exposes ordinary selectable PDF text. With annotations retains the app-content group in a printable Stamp appearance; its text selection depends on the viewer and is not returned by PDFium page-text extraction. Source PDFs stay immutable and fractional page dimensions remain. The ink-only path remains supported. See [synthetic text checks](../testing/text/README.md).
