# Xournal++ exchange: Milestone 1 review

This page preserves the Milestone 1 research record. The subsequently approved
import implementation and its narrower Android limits are documented in
[Milestone 2 import](xopp-import.md).

Status: compatibility research and synthetic desktop proof only, 2026-10-29.
No production codec, import UI, export UI, or storage migration is implemented by
this milestone. See [import](xopp-import.md) and [export](xopp-export.md) for the later implementation. Existing app text, Markdown,
offline math, gestures and drafts retain their current implementation.

## Baseline and evidence

The baseline is [Xournal++ 1.3.8](https://github.com/xournalpp/xournalpp/releases/tag/v1.3.8),
commit `938bdb8d`. The official macOS ARM64 DMG SHA-256 is
`7d992ef097afd6db304cb9df70615e67f1a1de412e06f7dc8f907fcde3b7d6d7`.
The executed binary reported GTK 3.24.52, GLib 2.88.0 and Cairo 1.18.4.
It ran from a read-only temporary mount, with separate synthetic configuration,
cache and data directories. No fonts were installed globally and no production
Android package was updated.

Default macOS font selection is insufficient: previous checks substituted fonts.
This proof explicitly used `PANGOCAIRO_BACKEND=fc` and a `FONTCONFIG_FILE` containing
only the application's twelve DejaVu 2.37 font files. The Pango backend selector is
[documented upstream](https://docs.gtk.org/PangoCairo/type_func.FontMap.new.html).
Fresh-process PDF output embeds DejaVu fonts; it has all twelve family/style rows.
Native XOPP preserves literal text, fractional sizes and explicit newlines.
PDF text extraction substitutes presentation ligatures in some words: strict NFC
comparison fails on the old uniform-text control, while its NFKC compatibility
check passes. That is not evidence of changed XOPP source or Android layout parity.

See the [fixture instructions and provenance](../testing/xopp/README.md),
[contact sheet](../testing/xopp/evidence/native-contact.png),
[projection preview](../testing/xopp/evidence/projection-candidate-1.png),
[checksums](../testing/xopp/evidence/checksums.json) and executable structural checks.
All content is synthetic. Native fixtures were authored through the actual app's
Lua API; the formula was inserted and edited through its native TeX dialog.
Handwritten mapping/negative probes are identified separately from desktop-authored
files. The existing `testing/text` generator is only a font control here.

## Compatibility matrix

These columns describe **Xournal++ 1.3.8 proof**, not an implemented Android
importer. Android readability, rendering and editing remain Milestone 2 acceptance
work. `Yes` is limited to the listed fixtures, not every possible object/property.
Visual review means independent fresh-process vendor rendering inspected at the
recorded scale. Untouched preservation compares page structure/source/payload,
not gzip bytes or volatile preview/header data. After-edit preservation checks
specified edited properties and unrelated objects; it is not universal fidelity.

| Feature | Readable | Visually accurate | Editable | Preserved untouched | Preserved after editing | Independently desktop tested |
| --- | --- | --- | --- | --- | --- | --- |
| Round pen, fixed and segment widths, RGB | Yes | Reviewed | Native stroke | Exact structure | Color edit; other geometry retained | Native author/save/reopen/render |
| Highlighter overlap, multiply, standard opacity | Yes | Reviewed self/cross overlap | Native stroke | Exact structure | Retained through adjacent edits; direct width edit untested | Native author/save/reopen/render |
| Arbitrary pen/highlighter alpha | Opens but normalizes | No faithful alpha | Native normalization | No | No | Mutated probe: ff/7f on save |
| Page/layer order, layer names, mixed physical sizes | Yes | Reviewed | Native | Exact structure | Unrelated pages exact | Six native pages/two layers |
| Plain, lined, ruled, graph, dotted paper | Yes | Reviewed | Native setting | Exact structure | Retained | Five styles; custom paper untested |
| PDF backgrounds, ordered page references | Yes | Vendor render succeeds | Background reference | Native writer checked | Desktop background replacement untested | Five-page native CLI save/reopen |
| Portable attached PDF (`domain=attach`) | Yes | Vendor render succeeds | Reference | Source contract; full GUI round trip pending | Untested | Synthetic attachment candidate reopened |
| Embedded PNG, alpha, bounding geometry | Yes | Reviewed | Native image | Payload/bounds exact | Exact after adjacent edits; resize untested | Native image insertion/reopen |
| Uniform DejaVu text, fractional size/placement/newlines | Yes | Reviewed | Native text | Exact source/style/geometry | Color edit; unrelated text retained | All twelve bundled styles |
| Wrapped frame / selected-character sizing | Projected fragments | Demonstration reviewed; app parity unproven | Fragments only | Source in companion metadata | Metadata invalidated on mismatch | Candidate opened/saved/rendered |
| Frame background | Native filled shape | Demonstration reviewed | Independent shape | Separate projection | Group semantics absent | Candidate opened/saved/rendered |
| Markdown | Formatted fragments | Simple heading/emphasis demo only | Fragments, no Markdown semantics | Companion source only | Restore only on matching projection | Candidate opened/saved/rendered |
| Formula exact TeX + PDF cache/bounds | Yes | Reviewed cache | Native desktop TeX | Exact source/cache/bounds | Native source edit changes cache | GUI insert/edit/save + fresh reopen |
| Formula PNG cache | Parser supports it | Not fixture-proven | Cache geometry; source separate | Untested | Untested | Source inspection only |
| Unknown objects/attributes | May open and drop | No guarantee | Unsafe | No | No | Synthetic probe lost fields |
| Audio, unusual references, other paper/stroke styles | Outside subset | Unproven | Outside subset | Unproven | Unproven | Source inspection only |

Two negative desktop results are retained as limitations: same-session plugin PDF
export omitted two Mono rows despite correct saved XOPP; fresh-process reopen
rendered all twelve. Same-session export after native formula insertion crashed in
Poppler's Cairo path. Fresh-process formula export succeeded before and after a
native source edit. These results do not establish editable Android round trips,
all desktop UI export paths, or production export acceptance for Milestone 3.

## Verified format facts

The authoritative implementation is the pinned
[SaveHandler](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/control/xojfile/SaveHandler.cpp),
[LoadHandler](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/control/xojfile/LoadHandler.cpp),
[LoadHandlerHelper](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/control/xojfile/LoadHandlerHelper.cpp),
[StrokeView](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/view/StrokeView.cpp),
[Text](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/model/Text.cpp), and
[TexImage](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/model/TexImage.cpp).

* Ordinary projects are gzip XML, fileversion 4. The desktop also has a distinct
  ZIP multimedia package reader; that does not authorize accepting ZIP in the
  initial Android `.xopp` pipeline.
* Coordinates and font sizes use physical points. A variable-width stroke stores
  base width then one physical width per segment (`n-1`), not sensor pressure.
  The fixture stores `2.75 1.25 3.5 7.75` for four points. There is no timing history.
* Pen alpha is written ff, highlighter alpha 7f; highlighter rendering uses multiply
  with the native overlap behavior. The loader discards the supplied alpha byte.
* Layer order and optional names are serialized. Native uniform text has font,
  size, position, color and literal body; no paragraph frame, Markdown, or run sizes.
* Images are base64 PNG with left/top/right/bottom bounds. Formula `teximage`
  carries exact TeX source and a base64 PDF or PNG cache, not the app's SVG model.
* First PDF background declares filename/domain; subsequent backgrounds may only
  carry one-based `pageno` and inherit the document PDF. `domain=absolute` may
  actually contain a relative filename, as the native CLI fixture demonstrates.
  `domain=attach filename=bg.pdf` resolves to `<note>.xopp.bg.pdf`; its source
  contract and a hand-constructed bundle were independently rendered. The native
  CLI `--attach-mode --save` produced a relative reference rather than an attached
  copy on this build; no native attachment-authoring claim is made.
* Unknown attributes and layer objects are dropped by a native save. Other tool,
  cap, fill, dash, paper and reference variants need explicit capability decisions.

## Agreed application mappings

The user selected these policies during this review:

1. Wrapped text, selected-character sizes and Markdown use **explicit conversion
   to editable native text fragments**, plus companion application source metadata.
   Each line/style run gets a native object at measured physical coordinates.
   Frame paint becomes a separate native filled shape. Desktop fragments remain
   individually editable; paragraph reflow, character-range editing and Markdown
   source editing are not native desktop semantics. A cached image is not a
   substitute for this editable mapping. General Markdown layout, inline math,
   links and complex blocks still require full Milestone 3 fixture acceptance.
2. Import native formula exact source and safely validated PDF/PNG appearance;
   support move/scale/delete. Editing its source in the app requires explicit
   conversion to app math. Conversion may change appearance and must retain the
   imported source/cache for recovery. Never execute imported LaTeX. Native PDF
   vector bounds remain vector geometry; a raster preview is derived only.
3. Initially accept only matching bundled DejaVu 2.37 families/styles. No silent
   fallback or automatic font conversion. Broader font support is deferred.

Companion metadata is optional and separate from desktop-editable objects. Bind
it to a versioned projection fingerprint covering exact text/source properties,
font identity, geometry, paint, ordering and referenced asset digests. XOPP has no
stable object IDs: restore only when the complete group can be matched uniquely.
A missing, changed, reordered, ambiguous or partially deleted projection invalidates
automatic semantic restoration. Prefer a false rejection to resurrecting stale
source. Preserve the original companion in recovery, report why it was not applied,
and import the current native desktop content. Changed Markdown/formula/recognition
metadata must never overwrite desktop content. Geometry edits also invalidate the
initial policy; safe transform-aware rebasing is deferred. Fingerprints detect
agreement, not authenticity: validate all companion data and limits independently.
The M1 demonstration uses a deliberately conservative exact page fingerprint;
production grouping/canonicalization is Milestone 3 work, not a frozen wire schema.

## Necessary model, rendering and storage extensions

Code inspection confirms snapshot schema **8**, page record **4**, draft record
**3**. The current model has only pressure-pen ink and application text. No format
number changes occur in this milestone.

| Boundary | Required extension before supporting import |
| --- | --- |
| Core stroke model | A separate imported polyline with fixed/segment physical widths, tool, RGB, cap/blend and source provenance. Never invent pressure, timing, tilt, or captured input order. Retain supported original lexical/source properties for untouched export. |
| Highlighter engine | Native multiply/overlap semantics, selection geometry, transforms and erasure rules. Do not disguise it as the existing pressure brush. |
| Layer/paper model | Optional layer names; paper fill, native spacing/color/margin/dot parameters needed by the approved standard styles. Do not approximate unsupported custom paper silently. |
| Images | Owned immutable image asset, decoded dimensions, alpha, physical bounds; bounded preparation, hit testing, lasso, history and export. |
| Native uniform text | Distinguish unwrapped native text layout from existing wrapped application fields. Preserve fractional size, explicit newlines and matching font identity. Shared text gestures and apply-before-leaving stay intact. |
| Native formulas | Exact untrusted source, cache kind/owned asset digest, physical bounds and provenance. Use isolated PDF validation/rendering for PDF caches and bounded PNG decoding; existing SVG validation remains mandatory for app math conversion but cannot validate arbitrary PDF bytes. |
| Commands/history | Atomic insertion/deletion/transforms, cross-page group movement and Undo/Redo for every new element, with stable app IDs and original visual order. |
| Assets/import | Keep original import and companion; own every resolved dependency before publishing. Resolve only granted inputs, never arbitrary filesystem/network paths. |
| Rendering/PDF | Shared preload budget and on-demand visible preparation for each type; extend both existing PDF viewing and editable-stamp outputs, including their versioned overlay representation. No full-document bitmap cache. |

Proposed migration allocation for Milestone 2: snapshot **9**, page record **5**,
with readers for 1–8 and 1–4 respectively. Add draft **4** only if native-text
layout/provenance is added to recoverable drafts; preserve readers 1–3 and cursor,
selection and composition state. Final allocation follows implementation review,
not automatic acceptance of this document. Preserve unchanged-record reuse, test
migration on copies, retain the last verified revision and reject unsupported
versions on downgrade. A Git revert does not downgrade stored notes. App-created
text fields and Markdown keep their current semantic representation.

## Proposed Milestone 2 scope and rejection policy

Implement `format:xopp` only when real code is added: a platform-neutral streaming,
bounded codec, explicit asset-resolution contracts and `data:transfer` staging.
No UI parsing or I/O on the input thread. Internal records remain canonical.

The first subset is ordinary gzip/XML fileversion 4; finite positive page/bounds;
ordered named layers; fixed/segment-width round-cap pens; standard native multiply
highlighters; the five demonstrated paper styles with exact parameters; one PDF
background asset with validated page references; bounded embedded PNG images;
unwrapped uniform text in the matching bundled fonts; and exact-source native
formulas with validated PDF/PNG caches. PNG formula support is conditional on a
real desktop-generated fixture before merging its implementation. Unsupported
fill/cap/dash/audio/custom-paper variants remain outside the initial native import
subset. The filled projection-background candidate belongs to explicit later
application export conversion; its demonstration is not approval to accept every
filled imported stroke.

Reject the whole import, with a specific limitation report, for unsupported or
unsafe objects, properties, fonts and unresolved references. Preserve the original
selected input for recovery only after private staging succeeds. Do not silently
flatten or drop data. The initial implementation offers no opaque editable XML
preservation: there is no proof that arbitrary references and edits remain safe.
A future conversion must be an explicit new copy and list losses before publishing.

Milestone 2 acceptance must include:

* Disabled DTDs/entities/external resolution; gzip signature enforcement, ZIP
  refusal, finite geometry; bounded compressed/decompressed bytes, depth,
  attributes, objects, samples, pixels, decoded memory and time; cancellation.
  Choose documented budgets against existing large-note fixtures and measured
  device memory, with boundary/over-limit tests. No security claim exists yet.
* User-granted dependency resolution, private copies, safe names/paths, immutable
  originals, staged validation and atomic publication. Failure/cancellation cleans
  staging without changing any existing note or recoverable draft.
* Complete rendering, text ownership, selection/lasso, history, save/reopen/recovery,
  continuous-page and both PDF export integrations for every admitted element.
* Hostile XML, decompression/image bombs, non-finite values, malformed widths,
  unsupported attributes, ambiguous companion groups, unsafe/missing references,
  cancellation, failed writes and interrupted migration on copies.
* Independent Android-vs-desktop appearance review and structural comparisons;
  synthetic TCL/emulator checks; physical-pen limits reported. No production
  tablet update without an approved fresh verified private backup.

Single-note XOPP export remains Milestone 3. Folder/library transport and restore
remain Milestone 4. OCR, accounts, encryption and editor redesign stay excluded.

## Review and validation

The trusted-corpus verifier passed: native untouched structures, adjacent-page
preservation after edits, width arrays, image bytes, exact formula source/cache,
changed formula cache, alpha normalization, dropped unknown fields, PDF page
references, metadata invalidation and checksums. Fresh-process desktop rendering
passed for nine corpus documents. Rendered untouched native pages and formula pages were pixel-identical; unrelated
pages after editing were pixel-identical too. The native contact sheet, projection
and formula outputs were independently inspected. Font matching does not prove
Android layout equivalence; that comparison awaits a real importer.

Executed with Android Studio's bundled JDK: `:core:document:test`,
`:data:library:testDebugUnitTest`, `:engine:text:testDebugUnitTest`,
`:app:assembleDebug`, `:app:lintDebug` — passed. These protect the existing baseline;
there are no production codec tests yet. Documentation links and diff checks are
recorded in the fixture guide. The isolated engine-text package passed six Markdown layout tests and three
offline-math/security tests on each of TCL Android 16 and the API 33 emulator.
Android Studio sync/launch, human physical-pen behavior and XOPP interaction on
TCL/emulator remain unverified by this research-only milestone. The existing phone landscape-canvas limitation is separate and unchanged.

Approval requested for the mappings, proposed subset, rejection policy and model
extensions before Milestone 2 begins. The remaining attachment authoring, PNG
formula and application-vs-desktop layout checks are explicit acceptance gates,
not completed compatibility claims.
