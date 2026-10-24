# PDF backend proof — 24 October 2026

Status: first PDF review milestone implemented as a standalone Android engine and
disposable test APK. Library import, PDF editor backgrounds, Text selection UI,
and user-facing PDF export are **not implemented**. The production app does not
depend on `engine:pdf` yet. Existing private snapshot schema 3 is unchanged.

## Agreed responsibilities

All processing is offline, on the device, in app-owned open-source code. Android
“isolated services” here mean private local OS processes, not hosted services.

The user approved adding QPDF after the pinned PDFium public headers were found
not to expose UserUnit. The two libraries have separate jobs:

- **QPDF 12.4.2:** document structure, exact boxes/rotation/UserUnit, input policy,
  original-page copying and combining source pages with vector overlay pages.
- **PDFium from PdfiumAndroidKt 2.0.3:** page pixels, Unicode glyphs and bounds,
  and construction of vector overlay pages. The Kotlin wrapper and its private
  native handles are not used. QPDF cannot render pages or extract their text.

Versions are pinned in the catalog, source archives and the AAR are checksummed,
headers are checked before building, and complete native notices are APK assets.
See [dependency provenance](../engine/pdf/third_party/README.md).

**Release concern:** all four 2.0.3 native binaries match PDFium chromium/6322,
released 26 February 2024, byte for byte. A newer wrapper version is not evidence
of a newer native engine. This requested pin is retained for the backend proof;
review/update the native version before enabling untrusted library import. No
claim of current security fixes is made.

## Current boundary and limits

`PdfBackend` passes seekable input, private output and optional vector-request
file descriptors to non-exported read/write services with `isolatedProcess=true`.
Binder replies contain bounded status/timing/process information, not note text.
Both services check the host package UID on every transaction. Each has one
serialized worker; export and read/render have separate processes and executors.
All native handles are scoped inside the sandbox and closed deterministically.
Neither service requests network or broad-storage permissions.

Proof limits are 64 MiB source bytes, 500 pages, 14,400 physical points per visible
page axis, 20,000 extracted characters on one page, 2048 pixels per rendering axis,
8 MiB vector requests and 256 MiB output. Geometry/byte limits precede allocations
where possible; these are not a hard cap on a native decoder's heap. A watchdog
terminates only the isolated process at 30 seconds. Client timeout is 32 seconds;
cancellation requests termination of the matching active sandbox job. Partial
outputs are private and disposable, never published by this engine.

Requests currently reopen the document and bind/unbind a service per operation.
The timings below include that cold-start overhead. A retained editor session and
visible-page render cache belong to background integration; these proof timings
must not be described as pen latency or completed text-selection performance.

Metadata uses doubles and physical points (72/inch). It retains raw MediaBox and
CropBox, rotation, UserUnit and rotated visible dimensions. Glyph boxes convert
from PDF's bottom-left axes into physical, rotated, top-left document axes. Text
returns Unicode scalar values, including supplementary characters; the Text
milestone must map them to UTF-16 selection indices without splitting surrogates.

Export consumes filled even-odd paths from the pinned Ink renderer's public mesh
outline APIs, with source colors/alpha and order. It creates vector overlay pages
with PDFium and copies/combines pages using QPDF. The original source is never
written. Full-page screenshots are not used. Sources retain their content streams,
embedded fonts, text and existing page annotations in this proof.

Encrypted files, including empty-user-password files, forms, invalid/truncated
files, excessive dimensions and unsupported active/document-level structures are
refused. Named destination trees, embedded-file name trees, optional-content
configuration, portfolios and document actions are currently outside this static
subset. Static annotation types are conservatively allowlisted; only the Square
fixture has independent fidelity evidence so far. This is not an unrestricted
PDF compatibility claim.

## Evidence

Ten deterministic source PDFs, an embedded permissively licensed DejaVu Sans
font, source hashes and independent text/geometry expectations live in
[testing/pdf](../testing/pdf/README.md). Two consecutive generator runs produced
identical manifests. `verify_fixtures.py` passed all ten inputs.

Four native instrumented tests passed on each device:

- TCL 9469X, Android 16/API 36: 28.820 seconds for the final suite.
- Dedicated Pixel 6 profile, Android 13/API 33 ARM64 emulator: 9.957 seconds.

They cover exact fractions/crop/rotation/UserUnit, explicit refusals, Unicode and
textless scans, real pressure-aware Ink mesh outlines, repeated exports, unchanged
source hashes, isolated UID/PID assertions and concurrent export/render processes.
Both disposable app windows were visually checked after launch animations settled;
the screenshot test now asserts visible PDF colors to reject a blank launch frame.

For **each device**, pypdf independently inspected eight Android-created exports
(18 exported pages), and Poppler compared them with source pages. Checks passed:

- Page count/order, boxes, rotation and UserUnit unchanged.
- Text and original decoded content streams unchanged; no extra page images.
- The static Square annotation's type and rectangle retained.
- Ink stored in vector Form content and visible at the expected physical position.
- No rendered pixel differences outside the intended ink region, including
  cropped/rotated/UserUnit pages. Export 1 and export 2 render identically; the
  translucent stroke does not get applied twice.
- Private fixture-source files retain their source SHA-256 values.

All local tests, repository lint and debug assembly passed. PDF lint has no
warnings; existing Ink lint warnings remain. All four bridge ABIs compile and
have 16 KB ELF load alignment. PDFium's ARM64/x86-64 binaries have 16 KB alignment;
its original 32-bit binaries have 4 KB alignment. The proof APK passed
`zipalign -c -P 16`. Execution under an actual 16 KB kernel and x86/x86-64/32-bit
runtime tests remain unverified. A fresh Android Studio sync was not performed.

### Timing evidence

[Recorded measurements](../testing/pdf/evidence/2026-10-24.json) summarize the final run.
Final fixture runs recorded 86 operations per device, including six expected
refusals. Values below are milliseconds, p95 over successful operations in one
run; the samples are a small functional proof, not a benchmark claim.

| Operation (sample count) | TCL worker / whole request p95 | API 33 worker / whole request p95 |
| --- | --- | --- |
| Inspect (14) | 30 / 283 | 3 / 127 |
| Text (38) | 69 / 313 | 11 / 141 |
| Render (19) | 174 / 473 | 46 / 180 |
| Export (9) | 83 / 378 | 19 / 144 |

On the 5,000-path crowded fixture, TCL rendering took 156–174 ms in the worker,
382–473 ms for the entire request; API 33 took 34–46 / 98–180 ms. Requests include
cold sandbox setup, parsing and PNG encoding. Rendering is not on the input/UI
thread. Sustained editor frame/ink latency under PDF load remains unmeasured.

## Reproduce and review

Open the repository root in Android Studio and run `PdfBackendDeviceTest` in
`engine:pdf` on API 33+; the test APK contains invented data and does not touch
the app library. From a terminal with the documented JDK:

```sh
./gradlew :engine:pdf:assembleDebugAndroidTest :engine:pdf:lintDebug
adb -s DEVICE install -r engine/pdf/build/outputs/apk/androidTest/debug/pdf-debug-androidTest.apk
adb -s DEVICE shell am instrument -w -r com.andyvale.notetaking.engine.pdf.test/androidx.test.runner.AndroidJUnitRunner
adb -s DEVICE exec-out run-as com.andyvale.notetaking.engine.pdf.test tar -cf - -C cache pdf-proof > /tmp/pdf-proof.tar
```

Extract the synthetic cache under `/tmp`, then run
`python3 testing/pdf/verify_backend_outputs.py /tmp/EXTRACTED/pdf-proof` with
Poppler's `pdftoppm` available (or supply `--pdftoppm PATH`). Test-only Python
versions are in `testing/pdf/requirements.txt`. The tested native toolchain is
NDK 29.0.14206865 and CMake 3.31.6; downloaded sources/binaries stay in ignored
build folders. Normal cached builds need no dependency-source network access.

## Remaining milestones and acceptance gates

1. Review this backend proof and the native engine's age before background import.
2. Managed import, schema 4/readers 1–3, immutable assets and PDF backgrounds in
   the existing canvas, with durable publication and annotation-only editing.
3. General Text tool after Lasso/before Undo, filtered pen/finger range selection,
   handles and explicit system-clipboard Copy. No typed text or OCR yet.
4. Durable single-note export through a picker, mixed paper pages, progress,
   cancellation/worker-death/storage failure tests and the actual app
   import → erase/transform/annotate → export → reopen/reimport workflow.

Before shipping export, test every admitted annotation subtype and resolve
handwriting overlap with original annotations: PDF page annotations normally
render after page content, while the app's handwriting must appear above the
entire PDF background. This proof does not establish that stacking case. Also
extend checks for inherited page boxes, clipping, pressure/color/layer combinations,
forms/dynamic variants, larger source limits and crash recovery. Do not infer
these from the simple fixture result or silently flatten unsupported content.

Physical palm/stylus acceptance and crowded editor frame measurements remain
pending. Editable Xournal++ **import and export** remain explicit later requirements;
PDF output does not replace either one.
