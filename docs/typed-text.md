# Typed text and shared object editing — milestone 1

The current editor uses a shared Text tool for PDF selection and rectangular
fields, automatic wrapping, apply-on-leave, Markdown and offline LaTeX.
See [current behavior](implementation-status.md). The sections below preserve
the earlier milestone 1 interaction and storage record.
The [security boundary](typed-text-security.md) and
[synthetic fixture workflow](../testing/text/README.md) apply to this milestone.

## Historical editing workflow

The existing Text selection tool continues selecting/copying PDF text. The new
writing icon immediately after it creates typed boxes. Tap selects writing;
long press opens its font, size, bold/italic and color settings. There is no
placeholder Formula option. Existing pen-button Text assignments still select
PDF text, not writing.

Tap paper/PDF to place a box; tap an existing typed box to edit it. Enter inserts
an explicit newline. Lines do not automatically wrap, and boxes fit their content.
Each box has one uniform style: bundled DejaVu Sans, Serif or Sans Mono with real
normal/bold/italic/bold-italic faces, 1–512 pt, and one ARGB color. Default: Sans,
12 pt, black. Writing preferences are independent of the pen and currently last
for the editor session. Unsupported glyphs prevent applying the draft with an
explicit font/code-point error; there is no silent system-font substitution.

Typing does not change the document. Done prepares layout off the input thread
and submits one atomic command/Undo entry. Cancel keeps the original. Leaving
through navigation, tool changes or page controls asks Apply/Discard/Stay.
The keyboard field retains its Editable, cursor and IME composing spans when the
same draft is rebound, and recovery records retain the composing range. Android
may explicitly finish composition when recreating an Activity: the characters
and cursor survive, but the keyboard's private candidate/pre-edit state can reset.
The app cannot promise to restore that private keyboard state. The editor
Scaffold owns keyboard/safe-area insets. While a draft is open, the full
toolbar collapses into one Back/writing-settings/title/status/Done/Cancel bar, preserving canvas
space and reachable actions. Done/Cancel restores the normal toolbar. Opening writing settings hides the keyboard; tap
the field to resume. Numeric size entry uses a focusable dialog, independently
of the non-focusable pen-input menu.
Input is frozen while Done prepares the accepted immutable draft.

Private drafts use a separate bounded, atomic record with a 200 ms conflating
writer. Pending/failed draft writes are visible and retryable; they are not saved
document revisions. Recovery offers Restore/Discard. If the original object has
changed, recovery inserts a new object instead of overwriting it. Recovery is
retained until an accepted edit becomes durable. A process kill within the draft
write window can lose the newest unflushed characters. Text is bounded to
100,000 UTF-16 characters, 10,000 explicit lines and 1,000,000 pt layout extents.
Over-limit text stays in the open field with an error; the last valid recoverable
draft remains intact.

## Selection and rendering

Lasso treats typed boxes as rectangular objects, preserving ordered layers and
ink/text stacking. Mixed selections support movement, positive proportional
corner scaling, duplicate, copy/cut/paste, delete and uniform recoloring. A single
text selection offers Edit. Groups containing text hide side stretch, rotation
and mirrors; crossing a corner anchor cannot flip them. Ink-only transformations
retain their existing behavior. Erasers affect ink only.

The private process clipboard includes immutable text, remaining independent of
Android's selected-PDF-text clipboard. Writing-tool pen hold also offers Paste.
Favorite colors recolor selected text/ink without changing pen preferences.
Font size scales with proportional resizing. No formula assets are introduced by
this milestone; formula-aware asset pinning belongs to milestone 2.

`engine:text` owns platform layout and bundled fonts. Immutable prepared layouts
participate in the editor's page cache/budget and are reused for unchanged text. Immutable body validation is cached so later pen commands do not
rescan all text characters.
Lasso prepares replacements on its ordered worker before UI publication. Ordinary
Canvas/View operations stay on Main. The live Ink child allocates the maximum window bounds once for this View
lifetime, while its clipped viewport changes for the keyboard/toolbar; this avoids repeatedly destroying Ink 1.0 hardware buffers
during consecutive IME/draft-bar resize frames. Page transforms and hit tests
continue using the actual visible canvas size.

## Storage and PDF

New snapshots use schema 6 and immutable page-record version 2, with explicit
text tags/body/style/physical bounds/layout version. Readers retain schemas 1–5
and page-record version 1. In particular schema 5 is already a compact manifest,
not legacy whole-document JSON. Unchanged page reuse and verified previous
revisions remain. Older builds cannot read new schema-6 revisions; reverting code
is not a data downgrade.

The same bundled fonts/layout prepare selectable PDF text. Layout uses 64 units
per physical point to retain fractional placement. Optional Latin ligatures are
disabled; Unicode shaping may canonically normalize combining sequences in PDF
extraction. Viewing/printing output contains ordinary selectable text and vector
ink in object order. Annotation output keeps the complete app-content group as a
printable vector Stamp appearance: display and typed-text selection depend on
the viewer, and the app's PDFium page-text API does not extract that appearance.
Original managed PDFs remain immutable. Fractional page dimensions survive form
placement. The older ink-only export protocol remains supported; the bounded
internal text/vector overlay protocol is PDF4, not a stored document format.

## Delivery sequence

1. This typed-text milestone, reviewed independently.
2. Prove the pinned MathJax 4.1.3 fully offline source → self-contained SVG →
   vector PDF → canvas/export pipeline before formula authoring integration.
3. Streaming XOPP import against Xournal++ 1.3.8, supported text/formula appearance
   preservation and explicit compatibility reports.
4. Editable XOPP ZIP/folder export and desktop round-trip acceptance.

The official 1.3.8 ARM64 desktop image was checksum-verified and its binary run.
The twelve-style fixture opens/exports, but this Mac substitutes Helvetica for
uninstalled DejaVu fonts; that is not font-matched compatibility acceptance.
Neither an application XOPP codec nor formula authoring is present yet.
