# PDF native dependency provenance

All runtime computation is on the Android device. The native libraries do not
call a hosted PDF service. Build-time source downloads are separate from runtime.

## PDFiumAndroidKt 2.0.3 distribution

Only `libpdfium.so` is extracted from the checksummed
`io.legere:pdfiumandroid-core:2.0.3` AAR. No wrapper class, JNI handle, or
`libpdfiumandroid.so` is used. App-owned JNI calls public PDFium C APIs.
`pdfium-audit.json` records the Maven artifact checksum, all four ABI checksums,
ELF load alignment and required exported symbols. The Gradle task fails on a
changed AAR. The wrapper repository's tag is
`92e6e42e2b886eb238a03b3574507b3d926e5cb5`.

**The 2.0.3 wrapper release does not indicate the native engine's age.** All four
PDFium binaries match bblanchon/pdfium-binaries `chromium/6322` (26 February 2024)
byte for byte. `pdfium-origin.json` records the source archive URLs/checksums and
the binary hashes used to establish that match. The exact build's complete
aggregate license notices, build flags, version and public headers are retained.
`pdfium/header-checksums.json` pins those headers. The pinned binary is retained
for this requested backend proof; this is not a claim that its security fixes are
current. Review the native engine version before enabling untrusted library import.
Isolating a parser reduces privileges; it does not make an old parser current.

The matching build source and configuration are published at
[bblanchon/pdfium-binaries chromium/6322](https://github.com/bblanchon/pdfium-binaries/releases/tag/chromium%2F6322).
The upstream build declares PDFium 123.0.6322.0. `licenses/PDFium-6322-NOTICES.txt`
is the unmodified notice bundle from that exact build, including PDFium and its
statically incorporated third-party components. Use the permissive FreeType
license alternative where applicable. The complete notices, rather than only
the wrapper Apache license, are included as APK assets.

64-bit ARM and x86 PDFium ELF segments have 16 KB alignment. The original 32-bit
ARM/x86 binaries use 4 KB alignment; they are not represented as 16 KB binaries.
The app-owned bridge uses 16 KB ELF alignment. Actual 16 KB kernel execution is a
separate test from ELF/APK layout inspection.

## QPDF 12.4.2 and libjpeg-turbo 3.2.0

QPDF owns exact metadata (including UserUnit), static-input rejection, original
page copying, and combining original pages with vector overlay pages. PDFium owns
page rendering, glyph text/geometry, and generation of the overlay vector paths.
There is no duplicate renderer or text extractor. QPDF is Apache-2.0;
libjpeg-turbo's permissive notices are retained in `licenses/`.

The official QPDF source archive's SHA-256 is checked against the published
release checksum; the pinned JPEG archive is also verified before extraction.
Both versions and NDK/CMake versions are centralized in `gradle/libs.versions.toml`.
Only native libraries are built, not the command-line applications. Android's
platform zlib is used. Host pkg-config paths are excluded from the cross-build.
QPDF's built-in crypto code is compiled to detect/reject encrypted input, including
files with an empty user password; the adapter does not offer decryption.

Downloaded/extracted sources and compiled artifacts remain under ignored build
folders. Building requires network access only to retrieve pinned dependencies
that are not cached. Basic writing gains no PDF dependency in this milestone.
