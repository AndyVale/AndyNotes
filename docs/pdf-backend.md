# Offline PDF notes — 24 October 2026

Status: managed import, immutable PDF backgrounds, Text selection/copy and durable
single-note export are implemented for combined app review. The user requested
this visible integration before further backend feedback. Editable Xournal++
**import and export** remain explicit later requirements.

## Try it

1. Run the app and choose **Import PDF** in the current library folder. Pick one
   static, unencrypted PDF. Every page becomes part of a new note named after it.
2. Write, erase, select and transform handwriting normally. These tools change
   app annotations; the PDF background stays immutable.
3. Select **Text** (T, after Lasso). Tap a word or drag a range; adjust its handles
   and press Copy. Text is copied to Android's clipboard. Scanned pages without
   embedded text remain annotatable and show explicit no-text feedback.
4. Choose **Export PDF** in the editor's three-dot menu and select a destination.
   Progress, cancellation and completion/failure feedback are provided.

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
Results are bounded files; Binder status contains no note text or private paths.
Parsing, rendering and vector preparation stay off the UI/input thread. Rendering
uses the existing canvas transform/clip and a two-page bitmap/text cache, bounded
to 2048 pixels per axis. Original vector content remains intact for export;
rendered pixels are a derived editor preview, not canonical PDF data.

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
colors, alpha, clipping and order. Where original static annotations exist, a final
printable vector Stamp puts handwriting above them while retaining the originals.
This is viewing/printing output, not promised editable PDF Ink annotations.

Success follows destination write/flush/close. Cancellation/failure attempts to
remove an output whose write started; a provider can refuse cleanup. Preparation
failure may leave an unused empty picker-created document. The managed original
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
