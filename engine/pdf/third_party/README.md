# PDF native dependency provenance

All runtime processing stays on the Android device in private isolated processes.
Build-time downloads retrieve pinned open-source dependencies; no hosted PDF
service is involved.

## PDFium chromium/8111

The user approved updating the original PdfiumAndroidKt 2.0.3/6322 proof pin before
library import. The current engine is the **chromium/8111** release published
19 October 2026 by [bblanchon/pdfium-binaries](https://github.com/bblanchon/pdfium-binaries/releases/tag/chromium%2F8111).
`pdfium-downloads.json` pins all four Android archive URLs and published SHA-256
digests. Gradle verifies every archive before extracting only `lib/libpdfium.so`.
No wrapper classes, private handles or wrapper JNI are used. App-owned JNI calls
public PDFium C APIs.

Exact headers, their checksum manifest, VERSION, build flags and the complete
aggregate upstream notices are retained in this directory. Native notices are
packaged as APK assets. `pdfium-audit.json` records ELF alignment, binary/archive
hashes and required symbols. Reproduce it with:

```sh
python3 testing/pdf/audit_pdfium.py /path/to/downloaded-release-archives
```

ARM64 and x86-64 PDFium segments have 16 KB ELF alignment; original ARM32/x86
binaries have 4 KB alignment. The app bridge uses 16 KB ELF alignment. Actual
16 KB-kernel execution remains a separate acceptance check. Historical 2.0.3/6322
provenance is retained under `history/`; its notices remain for that audit trail.
It is not the runtime dependency.

## QPDF 12.4.2 and libjpeg-turbo 3.2.0

QPDF owns exact metadata including UserUnit, static-input policy, original page
copying and structural combination. PDFium owns rendering, text extraction and
vector overlay creation. QPDF cannot replace the renderer/text extractor.
QPDF is Apache-2.0; complete PDFium and JPEG permissive notices are retained in
`licenses/`, including the updated PDFium aggregate under `current-pdfium/`.

Official source archives are checksum-verified before extraction. Versions and
NDK/CMake versions are centralized in the version catalog. Only native libraries
are built; Android's platform zlib is used. Host pkg-config paths are excluded.
QPDF's built-in crypto detects/rejects encryption, including empty user passwords;
no decryption feature is exposed. Downloads and compiled artifacts stay under
ignored build folders. Cached builds do not require dependency-source downloads.
