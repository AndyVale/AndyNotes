# Single-note XOPP export — milestone 3 review

Target: **Xournal++ 1.3.8**. This is an editable interchange copy of one durable
note revision. Folder/library export and ZIP packaging remain deferred.

## Try it

Open a note, open the toolbar's overflow menu, and select **Export Xournal++ project**.
Preparation saves the accepted revision and validates the complete project before
opening a destination picker. Choose **Choose directory** for a complete project.
The exporter creates a new child directory containing:

- `<title>.xopp`: ordinary gzip/XML Xournal++ content;
- `<title>.xopp.bg.pdf`, when PDF backgrounds are required;
- `<title>.xopp.ntmeta.json`: versioned application source and formatting metadata.

Keep these files together when moving the project. Open the `.xopp` in Xournal++.
To reimport, select the `.xopp`, its PDF dependency, and the optional companion
JSON together using **Import file**. No original Android library assets are needed.

For notes without an external PDF dependency, **Standalone XOPP file** offers a single
file after an explicit warning. Embedded images and formula caches still travel
inside that file. Original pen samples, Magic shape identity/grouping and rich
application formatting require the companion and cannot be recovered from the
standalone projection. Xournal++ itself edits ordinary native strokes and text.

## Compatibility mappings

| Application content | Editable Xournal++ representation |
| --- | --- |
| Ordered pages, dimensions and layers | Native pages and ordered named layers. |
| Blank and imported Xournal++ paper | Native paper color/style. |
| Custom ruled/grid paper | Bottom `Paper` layer of physical vector lines, at the editor's 0.65-point width. Original paper semantics remain in companion metadata. |
| Imported native pen/highlighter | Native positions and fixed/per-segment physical widths; highlighter retains native multiply behavior. |
| Regular continuous captured ink | Native source positions and pressure-derived per-segment widths. AndroidX's spring input model and 20 ms pressure damping are not encoded by Xournal++; desktop smoothing can differ. Original samples and brush remain in the companion. |
| Dashed/dotted physical ink | Native pattern when phase is zero and intervals survive native two-decimal formatting; otherwise individual continuous, editable vector marks with their original widths and positions. |
| Magic geometry | Editable native vector paths, including the curved shaft and symmetric arrow head. Shape/source semantics remain in the companion. |
| Uniform imported text | Native text with the verified bundled DejaVu font/style, position, size and explicit newlines. |
| Wrapped/plain/Markdown fields | Positioned native text runs, underline strokes, passive vector formula caches, and an optional native filled rectangle behind the field. Original text, Markdown, character sizing and frame remain in the companion. |
| PNG images / imported formulas | Embedded native image / exact TeX source plus validated passive PDF cache. |
| One PDF background dependency | Original bytes copied intact. |
| Multiple PDF dependencies | Lossless merged background dependency containing all original pages; note references remapped without dropping unused source pages. |

No raster replacement is used for ink, Magic shapes, text, paper or formulas.
The app importer now additionally admits only closed axis-aligned filled native
rectangles, with 0–255 fill opacity and an optional outline. Arbitrary filled
paths, unsupported patterns, caps, fonts and assets still refuse the whole import.
Import errors use fixed descriptions for known rejection reasons. Unexpected
provider or parser failures receive generic feedback. Exception messages,
private paths and selected content stay out of the UI and logs.

The native writer and style behavior were checked against the pinned upstream
[SaveHandler](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/control/xojfile/SaveHandler.cpp),
[StrokeStyle](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/model/StrokeStyle.cpp)
and [numeric formatting](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/util/include/util/Util.h).
Native ordinary numbers use eight significant digits; custom dash intervals use
two decimal places. Zero-width outlines with translucent rectangle fills were
independently rendered by Xournal++ before selecting that text-frame mapping.

## Companion safety and limits

Companion version 2 stores the durable revision and original page records,
including the open or closed state of Magic arrowheads. The reader also accepts
version 1, including records that omitted the version. An API 33 emulator test
exported a dotted curved arrow with a triangle head, reimported the companion
and native content together and compared the restored pages exactly. A
normalized fingerprint includes the entire projected page: dimensions, paper or
PDF digest/page index, layer names/order, object order, positions, widths, styles,
text/fonts and embedded asset digests. Filesystem names and XML spelling are not
identities. Only unique, exact page matches at the same page position restore
application semantics. Missing, modified, reordered or ambiguous projections keep
the native editable content; they never restore stale Magic or Markdown data.
A mismatch produces a persistent import notice.

Matching is deliberately conservative. Editing one native mark invalidates the
application metadata for that whole page. Native numeric rounding can also cause
a false rejection; the importer prefers that over restoring stale source data.
Fingerprints establish consistency, not authorship or authenticity. Companion
models, sources, assets and preparation costs are independently bounded and
validated. Unsupported future companion versions fall back with a notice.

Export uses the existing consistent repository snapshot and PDF leases. Staging,
projection, PDF composition and validation run off the input thread with bounded
concurrency and cancellation. The 120-second preparation limit, 500-page limit,
importer's memory-scaled sample/asset budgets, 64 MiB PDF limit and bounded
companion size apply before publishing. Resource-heavy content fails explicitly.

Publication uses only the selected provider grant, creates a new project directory
and never overwrites an existing directory. Dependencies and metadata are written
before the main XOPP file. Completion follows every write and close. Failure or
cancellation attempts to remove only newly created outputs; incomplete cleanup
is reported. Late provider creation results are still owned and reclaimed; an
in-flight creation is reported as potentially incomplete until settled. A provider
returning the selected parent as its supposedly new directory is refused without
registering or deleting that parent. Document providers cannot promise filesystem-level atomicity or
remote-server durability. Interrupted private staging is reclaimed on the next
export; live prepared exports remain pinned until closed.

## Storage and downgrade behavior

The export milestone introduced snapshot schema **13**, page record **9**, and
text-draft record **7**. [Arrowhead support](magic-pen.md#persistence-and-exchange)
introduced versions 14, 10 and 8. Binary captures use 15, 11 and 8. Rectangle records
carry physical bounds, opaque outline color, fill opacity and outline width;
companion references and import notices belong to the document manifest.
Migration preserves previous valid revisions and `.legacy.json` records. Version
12 manifests with version 8 pages are covered by a focused migration test.
An older application cannot safely read the new records. Reverting Git is not a
storage downgrade; use a verified backup or explicit XOPP interchange copy.

## Validation and remaining limits

The review uses separate debug application IDs, preserving the existing private
library and earlier proof app:

```sh
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' \
  ./gradlew -PxoppExportProof=true :app:assembleDebug :app:assembleDebugAndroidTest
```

This installs **NoteTaking XOPP export proof**. The separate
`-PxoppImportProof=true` identity is reserved for importing desktop results into a
fresh library. Both use the supported toolchain without dependency upgrades.

Executed checks include repository JVM tests, debug assembly and lint, Android
Studio Gradle sync, TCL workflow tests for complete/standalone export, immutable
revision capture, cancellation, provider failure cleanup, changed metadata,
multiple PDF dependencies, and the existing desktop-authored native corpus.
The desktop-edited project and relocated multi-PDF project were successfully
imported into the empty import-proof library. The committed synthetic fixtures in
[export-fixtures](../testing/xopp/export-fixtures/README.md) contain no personal notes.

Xournal++ 1.3.8 independently opened, edited a projected mark, saved and reopened
the project. Its rendered PDF was visually compared with both app PDF outputs,
including patterned pressure ink, a curved dotted arrow, styled/wrapped text,
vector math and a translucent frame. This caught and fixed a soft-wrap run
placement bug. A two-page relocated PDF project was rendered independently too.
Self-import is supplementary evidence, not the desktop compatibility proof.
[Rendered review images](../testing/xopp/export-evidence/README.md) are retained.

Final local check: 399 JVM tests passed; debug assembly and lint passed, with zero
lint errors and seven dependency/tooling update warnings. On TCL, the combined
workflow/UI run passed 12 tests, with the fresh-library method intentionally
skipped in the export identity; that method passed separately in the initially
empty import identity. The additional custom-paper/continuous-pressure projection
test also passed independently. The selected-parent reuse guard and late-provider
creation cleanup passed a separate two-test TCL run.

The proof application was launched on the tablet through instrumentation/ADB;
Android Studio sync was checked independently. The IDE Run button was not used
to replace the production application.

Physical stylus comfort and arbitrary third-party document-provider behavior
remain manual checks. Continuous AndroidX smoothing differences and conservative
page-level metadata restoration are explicit interoperability limits. This review
does not claim universal XOPP support or bulk export.
