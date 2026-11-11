# Xournal++ import — Milestone 2

Implementation review, 29 October 2026. The compatibility baseline remains
Xournal++ 1.3.8; see the [desktop matrix and evidence](xopp-compatibility.md).
This document records the import baseline. [Single-note XOPP export](xopp-export.md)
now adds companion restoration and the narrowly tested native filled-rectangle
subset as a separate milestone 3 review candidate.

## Try it

Use the library's existing **Import file** button. Select one ordinary gzip/XML
`.xopp`. If it references a PDF, select both files in the same picker operation.
An optional `.xopp.ntmeta.json` companion can be selected in the same operation.
A relative PDF reference must match the selected PDF's display name. An attached
`bg.pdf` reference requires a selected `<document>.xopp.bg.pdf`. References grant
no filesystem or network access. Missing dependencies leave the library unchanged.
Existing single-PDF import still uses the same entry point.

The separate review build is `./gradlew :app:assembleDebug -PxoppProof=true`, using
Android Studio's bundled JDK. It installs as **NoteTaking XOPP proof**
(`com.andyvale.notetaking.xoppproof`), with separate private storage. A normal build
retains the production ID. Do not install a normal build over a tablet's private
library before the approved fresh-backup and verification procedure.

## Supported subset

* Ordered pages and named layers; physical page sizes from 1 to 14,400 points on
  each axis; plain, lined, ruled, graph and dotted paper.
* Round pen and highlighter strokes, fixed or per-segment physical widths.
  One-point strokes are refused, matching the desktop parser. RGB and native ff/7f opacity are
  preserved; highlighters use multiply and paint self-overlap once. Imported
  strokes have no invented pressure, timing or capture history.
* Uniform native text using the twelve exact bundled DejaVu family/style names
  exercised by the desktop corpus. Fractional sizes, explicit newlines, position
  and unwrapped native shaping remain intact. Other fonts are refused; there is
  no silent font substitution. Rich application editing is an explicit change
  from native uniform text to the application's normal text layout.
* Embedded RGB/RGBA 8-bit PNG images, with their physical bounding rectangle.
* Exact formula source plus an independently validated, passive one-page PDF
  cache. The cache remains vector geometry in both PDF export modes. Viewing it
  does not execute TeX or make its source semantically editable in the app.
* One explicitly selected PDF dependency, inherited page references and matching
  page dimensions. Resized PDF backgrounds are refused.

Imported strokes, images and formulas participate in ordered rendering, lasso,
copy/paste, deletion, uniform scaling, translation, cross-page movement, Undo/Redo,
save/recovery and both PDF export modes. Native strokes support whole and partial
erasing with physical segment widths retained. Graphics are not recolored;
native elements do not expose unsupported rotation, mirror or stretch controls.
New handwriting and text enter the topmost editable layer; cross-page transfers
retain the existing first-editable-layer insertion rule.

Select a native formula and choose **Convert formula** to confirm conversion to
application Markdown/math. The original stays canonical until the draft applies.
Cancel leaves it intact; failed or stale application retains the draft and blocks
replacement. Applying replaces exactly that element in its original visual slot
as one undoable command. Drafts carry a source fingerprint rather than a copied
PDF cache, preserving selection and composition fields through recovery.

## Refusal and metadata policy

The initial importer refuses the entire note for unknown objects/attributes,
unsupported stroke caps/fills/dashes/audio, nonstandard alpha, unsupported fonts,
unsafe dependencies, invalid assets or exceeded limits. It never silently drops
or flattens them. The original selected input is unchanged. PNG formula caches
remain refused until a real desktop-generated fixture establishes that mapping.
PNG profiles, compressed textual chunks and unrecognized chunks are also refused
rather than normalized; this is a deliberately narrow image subset.

Application-only wrapped frames, backgrounds, character sizing and Markdown have
the approved future mapping to editable native fragments plus companion metadata.
The milestone 3 importer restores matching page metadata conservatively; see
[matching rules and notices](xopp-export.md#companion-safety-and-limits). Imported fragments
remain native text. No stale Markdown, formula or recognition metadata can
overwrite changed desktop content. Formula conversion additionally checks the
current native element fingerprint before applying a recovered draft.

## Security, resource bounds and ownership

`format:xopp` is a Kotlin/JVM SAX boundary receiving streams, not URIs or paths.
It accepts gzip, refuses renamed ZIP, DTDs, external entities, namespaces,
processing instructions and unknown fields, and checks cancellation while reading
and tokenizing. Parsing, validation, text layout and asset work run away from the
input thread. A single provider lane closes tracked descriptors on cancellation;
provider operations have a 60-second timeout. Parsing has a 30-second budget;
validation checks a 120-second whole-import deadline between operations. An
in-flight isolated PDF operation retains its existing approximately 30-second
watchdog, so the deadline is cooperative, not a hard wall-clock guarantee.

Production limits include 64 MiB per selected input, 500 pages, 10,000 layers,
100,000 objects, XML depth 4, 12 attributes per node, bounded numeric tokens,
65,536 text/source characters, and 200,000 paper dots per page. Decompressed XML
is capped at the smaller of 128 MiB and one eighth of the process heap. Aggregate
embedded bytes use one sixteenth of the heap, clamped to 4–16 MiB; each embedded
asset uses at most half that budget, capped at 8 MiB. Sample counts are at most
one million and further limited by that heap budget. A page's estimated prepared
resources are capped at 64 MiB; visible preparation uses the shared page budget.

PNG dimensions are checked before decoding: at most 8,192 per axis, four million
pixels per image and sixteen million aggregate image/cache pixels. CRCs, chunk
ordering and trailing bytes are checked. Formula PDFs run in the isolated PDF
worker, with object/depth/filter limits, passive-content and embedded-font checks,
bounded decompression, 64 MiB aggregate decoded streams and at most 500 distinct
caches. Ordered vector composition is bounded to 10,000 parts/segment pages.
Cached PDF source never becomes trusted SVG; explicit conversion uses the existing
offline math/SVG security boundary instead.

Inputs are staged privately and fully validated before publication. A durable
owned original XOPP and required PDF copy are written before the imported note
is published. Embedded immutable source assets belong to private page records.
Failures/cancellation remove staging and unpublished assets; existing notes and
drafts are unaffected. No external private paths or network resources are opened.
Provider close/write failures cannot produce a successful import result.

## Storage and migration

Verified pre-change versions were snapshot **8**, page record **4**, draft **3**.
New writes use **9 / 5 / 4**. Readers retain the older supported versions and
reuse unchanged page records. New data includes native strokes, graphics,
layer names, native text-layout flags, original-import identity/checksum and
formula-conversion draft references. Application storage remains canonical;
editing never rewrites XOPP. Previous verified revisions remain retained.

Migration tests use synthetic copies, including an actual schema-8/page-4 record,
unchanged-record reuse, legacy recovery copy, original assets and failed sync.
Older application builds cannot read newly written versions. Reverting code is
not a data downgrade: restore a verified pre-update private backup instead.

## Verification and review limits

See [the execution record](../testing/xopp/evidence/milestone-2-validation.json)
for completed commands and device results. The proof app uses synthetic notes
only. Independent Poppler rendering of tablet PDF exports verifies appearance;
PDF structure inspection verifies formulas remain Form XObjects rather than
raster images. The controlled desktop fixture formula region matched that output
exactly at the recorded scale; paper-edge rasterization differs.

Native desktop attachment authoring and native PNG-formula fixtures remain
unverified. The attachment convention has source inspection, a desktop-reopened
synthetic bundle and Android explicit-input tests. Android Studio interactive
sync/launch, human physical-pen/palm comfort and exhaustive provider failure
behavior are not established by automated tests. The existing phone landscape
canvas limitation remains. Milestone 3 must independently open, edit, save and
reopen exported XOPP on desktop before claiming editable round-trip acceptance.

All seven XOPP workflow/recovery/UI cases passed on TCL and API 33, alongside
321 local unit tests. The broader existing continuous-page suite passed all nine
cases on TCL but failed four on the phone emulator (navigation/clamping, lasso,
edge holding and draft target identity). A rotation diagnostic also timed out in
the bounded-window case. The cause has not been independently established against
the pre-Milestone-2 baseline. Those failures remain a verification gap, not an
accepted phone regression result. The original emulator rotation was restored.

## Git review boundaries

The independent codec is committed as `31ed029` and its namespace hardening as
`1a88b17`. The integration overlaps previously approved text/continuous-page work
that was already unstaged; it remains in the working tree to preserve that work
and the three existing staged files. A source-only Milestone 2 patch against the
captured pre-implementation working tree is prepared outside Git for review.
It depends on that baseline, not just HEAD. Intended subsequent units are
`feat(import)!: integrate native XOPP documents and owned assets` and
`test(xopp): record safe import and independent rendering evidence`, with the
storage compatibility change documented above. Do not stage the whole repository.
