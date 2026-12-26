# Compact editor and tool settings

Read [AGENTS.md](../AGENTS.md). Use the local Android CLI, adaptive UI,
edge-to-edge, Compose performance, navigation-event, and testing skills as applicable.
The compact toolbar and full paper-settings dialog are implemented. Library
multi-selection is implemented separately; physical palm calibration remains separate.

## Compact toolbar — 23 October 2026

The title/rename action and save status share a compact header. Below it, Pen,
Eraser, Lasso, Undo, previous/counter/next, and add/settings/delete page controls share
one row when the window is wide enough. Groups wrap on narrow windows; no
horizontal toolbar scrolling is needed. Page navigation reads `x/y` with arrow
icons. The add/delete sheet icons use a green plus and red cross in their centers.
Deletion confirmation for written pages and the at-least-one-page rule remain.

Pen, Eraser, and Lasso use fixed 48 dp icon buttons with accessible names and selected
backgrounds. Their bounds and neighboring controls stay fixed across eraser modes.
A normal tap selects the tool and closes any settings menu. Long-pressing selects
the tool and opens its anchored settings; holding an already open tool keeps it
open. Each tool exposes an accessible “Open settings” long-click action. Sliders
remain hidden until a long press; opening another tool closes the previous menu. The eraser menu contains explicit **Stroke / Regular** text choices and the size
for that mode; stroke and regular erasers retain independent
sizes. Existing nonlinear size mappings are unchanged.

Tool controls and popup positions are inset 24 dp from the safe screen edge.
Icons are visually small but have 48 dp touch targets. Popup content scrolls in
short windows. The popup is nonfocusable, so it does not take canvas focus. An
observer in the Ink adapter dismisses it on pen contact without consuming the event;
the same pen DOWN starts writing. Canvas fingers pass through the shared navigation
contact filter. Only a single short tap dismisses on release; holds, drags, eligible
multi-finger gestures, rejected contacts, and canceled contacts keep menus open.
Blank toolbar space uses the same filter and tap policy, respecting consumed UI
contacts. Header/page actions
close menus; Back closes a tool menu before navigating away. A common tool-menu
container hosts the [pen width and highlighter settings](writing-tools.md).

Pen settings include size, recent colors, pinned favorites, and a custom opaque
color dialog with hue/saturation/brightness controls and hexadecimal entry. The
recent queue starts with black, gray, blue, and cyan. Selecting an unpinned color
moves it to the front of the four-color queue. Up to 12 favorites can be pinned;
at the limit, unpinning is still available and adding a new favorite is disabled.
Pinning appends a favorite without moving other favorites; favorites never get
replaced by recent choices. Unpinning returns that color to the recent queue.
Favorites wrap and the popup scrolls rather than removing pinned colors. Older
eight-recent profiles load the first four entries. Existing pinned colors are
preserved, even if a legacy profile exceeds the new cap; no new pins can be added
until it is below 12.

Selected color, favorites, and recents are app-wide preferences, separate from
documents. Without an active selection, changes affect future strokes and hover previews;
completed strokes keep their saved brush color. Selection recoloring is described below. A write failure leaves the selected color usable
and shows a retry action. Initial loading temporarily disables color changes;
missing preferences seed the common palette. Corrupt records show a failure and
are not overwritten merely by opening a note. Pen/eraser size persistence remains
session-only, as before.

## Full paper settings — 23 October 2026

A fixed 48 dp preview button sits between Add and Delete, with a miniature sheet
and a small gear badge. It shows the paper pattern, physical proportions, and
orientation that Add will use: the note's future preset, otherwise the current
page's settings. Accessible text includes the pattern and exact dimensions in mm.
Preset changes, page navigation, and undo refresh it without changing toolbar
height or neighboring button bounds. Previews are lightweight vector drawings;
the grid uses square cells, and even custom aspect ratios retain their proportions.

Tapping the preview opens the centered paper dialog. Blank/Ruled/Squares each have
a label above a sample sheet; the whole tile selects that style. Page size is an
outlined full-width dropdown with a chevron and expanded/collapsed semantics.
The dialog starts from the current page and supports formats
A3/A4/A5/A6/Letter/Legal, portrait/landscape, and Custom size. Custom width/height
are entered in millimeters and accept 1–2000 mm to bound background-rendering
work. Existing/imported dimensions outside that range are retained unless edited.
Content scrolls in short windows; three target buttons remain at the bottom:

- **This page** changes only the current page's size and background.
- **Future pages** saves this note's new-page preset without adding a page.
- **All pages** changes all existing pages and the future-page preset atomically.
  It also updates the preset when the existing pages already match the selection;
  undo restores both the pages and their previous preset.

Selections remain drafts until a target is pressed. Cancel or outside dismissal
makes no change. Older notes without a preset inherit the current page's format;
new notes still start A4. The plus button inserts one page after the current one,
using its note's preset when present, with a fresh editable layer.

Resizing never transforms or deletes handwriting, timing, pressure, layers, or
identities. A conservative bounds check warns before shrinking would hide ink.
Cancel makes no change; confirmation preserves the content outside the new page
for later enlargement. A stale confirmation is checked again against the current
revision. Current/all/preset changes are each one command/revision/undo entry and
use the normal background durable writer. See [snapshot compatibility](storage-and-formats.md).

## Canvas viewport boundary

The weighted canvas below the toolbar is explicitly clipped in Compose, and its
native Ink container clips children. Page backgrounds, cached committed strokes,
live ink, eraser previews, and hover previews share this boundary. Zoom and pan
continue to use canvas-local dimensions; enlarged pages extend beyond the visible
canvas without painting over the toolbar. Toolbar bounds and touch targets remain
independent of the page transform. This adds no full-page bitmap or hardware layer.

## Stable note renaming

The open note's title opens a top-aligned dialog with one safe-drawing/keyboard
inset owner. Its position does not depend on the remaining height above the IME.
The single-line field keeps cursor and composition state and survives activity
recreation; names remain limited to 200 characters with a nonblank confirmation.
Cancel, Back, and tapping the backdrop discard the draft. Tapping blank space
inside the dialog does not dismiss it. Short windows can scroll the dialog content.
No title command is issued while typing; only confirmation submits the rename.

## Library selection

Library multi-selection is now implemented as a separate milestone. Long-pressing
selects immediately; continuing the initiating hold into a drag still moves.
Select all selects the current directory beside Cancel. Swiping
selects a contiguous grid range, tapping selected items deselects them, and leaving
the folder clears selection. See [library navigation](library-navigation.md).

## Acceptance

Run color-queue and persistence tests, editor behavior tests, Ink input tests,
lint, and debug assembly. App-window coverage must verify that Back closes the
tool popup and the first stylus stroke through its dismissal becomes durable.
Check tablet portrait/landscape, narrow windows, large text, menu placement,
touch targets, and canvas area visually. Preserve real notes when installing
test builds. See [testing](testing.md) for verification results and limitations.

## Lasso controls — 24 October 2026

Milestone 1 is approved and committed; milestone 2 is implemented for review below. The 48 dp lasso icon sits between Eraser
and Undo, shares tap-to-select/long-press-to-settings behavior, and retains its
settings in the editor ViewModel. Defaults are Rectangle and Inclusive. The two
independent option rows offer Rectangle/Freehand and Inclusive/Exclusive.

Selected strokes receive a centered interaction box at least 240 × 160 dp,
without enlarging the ink. The lower-left action group includes a 48 dp Delete button;
there is at least 48 × 48 dp of central grab space on supported canvas sizes.
Pen and eligible single-finger contacts drag from the box, including its padding.
The Delete target takes precedence over dragging and removes selected strokes
immediately as one Undo entry. Accessibility exposes a named native Delete button.

Near edges the geometric box remains centered. The Delete control docks inside
the canvas; a connected 48 dp grab pad appears if the geometric center moves
outside its reachable dock position. This allows off-page ink to be moved back.
All controls are clipped to the canvas and cannot cover the main toolbar.

An outside finger tap clears selection. An outside Pen tap clears it without
adding ink. A Pen drag writes from the initial contact.
Opening tool settings or paper settings keeps the selection. Page navigation
clears it. Same-page edits and Undo retain surviving selected IDs and update bounds.

Clipboard buttons and contextual selection color are implemented in milestone 2
below. Transform controls are described in milestone 3 below.
Phone and landscape tablet controls were visually checked; physical comfort and
TalkBack exploration remain manual acceptance checks.

## Clipboard and selection color — 24 October 2026

The lower-left selection actions read **Duplicate, Copy, Cut, Delete** from left
to right, each with a vector icon and 48 dp target. Duplicate has a green plus badge to
distinguish it from Copy; Delete is the final action after Cut. Very narrow canvases wrap the action group and enlarge the interaction
box vertically to keep a central grab area. Controls remain inside the canvas.

Copy captures a private immutable stroke snapshot and shows “Strokes copied.”
Cut deletes in one command and updates that clipboard only after acceptance;
rejection leaves the prior clipboard intact. Duplicate leaves originals in place,
appends copies within their original layers, offsets them 12 screen dp down/right,
and selects only the copies. Paste uses the destination’s existing first editable
layer and selects the new strokes. Every copy receives fresh identity/capture order.

With clipboard content available, hold the pen still with Pen or Lasso selected.
After the platform long-press interval, a Paste icon appears at the held point.
Lift the pen, then activate the icon with the pen, an eligible finger, or its
accessible action. Paste centers the group at the original held point, even when
the control itself docks inward near a canvas edge. This also works on canvas
space outside the paper. Pen’s provisional ink is canceled locally; no stray dot
or compensating document Undo is created. Erasers do not offer Paste. Movement
beyond platform slop, cancellation, and window/page changes cancel a hold.

While strokes are selected, Pen settings show **Selected strokes · Color**, with
a swatch, or **Selected strokes · Mixed colors**. Palette/custom color choices
apply to those strokes as one undoable command. They do not change saved pen
color, favorites, or recents. Pin/unpin controls are hidden in this contextual
mode; the palette remains available. Completed color/clipboard actions survive
keyboard/dialog resizing while unfinished contacts are canceled. Page changes,
Undo, and detachment invalidate stale worker work.

The clipboard is shared between notes/pages in this app process. It is not the
Android system clipboard and does not survive process termination.

## Selection transformations — 24 October 2026

The outline is a thin 1 dp dotted frame with four small blue corner dots and
48 × 48 dp invisible touch targets. Drag a dot to resize proportionally about
its **fixed opposite corner**, including pen thickness. The diagonal projection
keeps the original aspect ratio; crossing the opposite corner reverses both axes.
Drag any exposed part of a side to stretch width or height about the **fixed
opposite side**. Crossing that side mirrors the corresponding axis. Side resizing
preserves pen thickness and all pressure/input metadata, as approved by the user.
Four invisible midpoint targets expose named width/height actions to accessibility.

The dotted frame follows the resize immediately, including reductions below its
initial padded minimum. Its resized dimensions remain for the current selection
after publication; Undo/page changes refresh bounds from surviving ink. The
larger interaction area and separately placed controls remain available for tiny
ink. A reachable grab pad appears when the central area needs to dock. Handles
have priority over the general grab area, and named actions have priority over
side bands. A press offset inside a target does not jump the figure.

Mirror/Rotate controls sit above the frame; **Duplicate → Copy → Cut → Delete**
sit below it, leaving the sides available for dragging. Groups wrap/dock inside
the canvas and cannot cover the main toolbar. Rotation is continuous about the
actual ink center and can pass a full turn. The mirror buttons act about that
center. Accessible activation enlarges a corner/side by 10% about its opposite
anchor, or rotates by 15 degrees. Completed edits each create one Undo entry.

Cancellation, a second eligible finger, rejected edits, and stale page work
restore originals. Tool/paper settings preserve selection. Physical comfort and
TalkBack exploration remain manual checks. See
[verification](testing.md#fixed-anchor-resize-review--24-october-2026).

## PDF controls — planned after backend review

The first PDF milestone adds a standalone backend proof only; the editor toolbar
is unchanged. The approved subsequent controls are Import file in the library,
a general Text icon after Lasso and before Undo, explicit Copy for selected PDF
text, and the two PDF export choices in editor overflow. Text creates no ink or document revisions;
entering it clears stroke selection, and leaving it clears PDF text selection.
Image-only pages need clear no-text feedback without OCR or an editable text box.

Imported backgrounds/dimensions stay fixed. Paper settings will offer This page
only for paper pages and label the mixed-document bulk target “All paper pages
and future pages”. New pages after PDFs use the future paper preset, otherwise A4.
These controls and behaviors are pending milestones 2–4, not implemented claims.
See [PDF proof and delivery boundaries](pdf-backend.md).

## PDF controls — 24 October 2026

Import file in the library uses Android's document picker and opens the new note.
The fixed Text icon follows Lasso and precedes Undo. Entering Text clears stroke
selection; leaving it clears the page-local PDF text range. Tap a word or drag a
range, adjust the reachable handles, then press Copy. Scans give explicit no-text
feedback. Text creates no ink, document revisions or Undo entries.

The editor overflow menu offers PDF for viewing/printing and PDF with annotations.
Both open a destination picker and show progress/cancellation. The first bakes
static appearances and ink into vector page content for viewer compatibility;
the second retains original annotation objects plus a separate handwriting group
per page. Its subtitle warns that some viewers may hide annotations. Handwriting
is grouped, rather than individually editable PDF Ink strokes. The chosen mode
survives picker/activity recreation, and annotation filenames add `-annotations`.
PDF backgrounds retain fixed size/pattern.
Current-page paper changes are disabled there; mixed notes label the bulk target
All paper pages and future pages. Add inserts the future preset, otherwise A4,
without duplicating the PDF. The preview uses that same rule. Paper, PDF pixels,
ink, text highlights and controls share the existing canvas viewport and clipping.

## Page preparation — 25 October 2026

Navigation displays a prepared page immediately when available. Otherwise the
existing loading/error surface belongs only to the requested page. Background
preparation neither changes the current page nor shows a foreground loader. The
adaptive centered window may hold one or many pages; it has no fixed page-count
cap. Writing and touch gestures pause speculative work. Tool controls and canvas
clipping remain unchanged. See [page preloading](page-preloading.md).

## Safer Undo and Redo — 25 October 2026

Redo sits immediately beside Undo in one wrapping toolbar group, with fixed 48 dp
touch targets and availability states. History is chronological across the note.
For page-local history on a hidden page, a non-modal banner offers Go to page;
this navigates only. Press Undo/Redo again once the page is displayed. Loading a
page does not make it visible for this policy.

Page addition/deletion and document-wide settings show an explicit Undo/Redo
action plus Cancel in the banner. The action confirms that exact history cursor;
a later edit invalidates it. Restored or newly created pages are shown afterward.
The banner wraps on narrow layouts and leaves the canvas clipped below controls.
Toolbar history actions break a rapid-tap sequence. Tool/color choices and ordinary
navigation do not discard Undo/Redo history.

## Pinned colors in the toolbar — 25 October 2026

A horizontal pinned-color strip sits between Pen and Eraser. Compact windows
(below 600 dp) show up to three 48 dp targets; tablet-width windows show up to
four. Swipe the strip to reach the remaining pins, up to the existing total of
12. Only the color strip scrolls; other toolbar groups continue to wrap. The Pen
menu still pins/unpins colors and updates the strip immediately. An empty pinned
list removes the strip.

While drawing, tapping a pin changes the active tool's color and keeps its
opacity. With no drawing tool or text active, the fallback is Pen. With a lasso
selection, it uses the same contextual recoloring path as the Pen menu: selected
strokes keep their identities/selection, and one completed recolor is one Undo
entry, with Redo support. Saved pen color, recent queue and favorites remain
unchanged. The swatch ring follows the selection's single color; mixed selection
has no selected swatch. Accessible names distinguish pin selection from recoloring.
A swipe does not select a color; initial preference loading disables the swatches.

A one-time color-preference version 2 upgrade seeds black (#000000), blue
(#1565C0), red (#C62828) and green (#2E7D32) only for missing preferences or a
legacy empty favorite list. Existing nonempty favorites and their order stay
unchanged. Seeding removes pinned duplicates from recents, preserving the other
recent choices and selected color. The upgrade is persisted even without a click,
so deliberately unpinning every color remains empty after reopening. Corrupt
records still report failure and are not automatically overwritten.

## Pen-button overrides — 25 October 2026

[Pen settings](pen-buttons.md) provide per-device, per-button tool assignments.
The editor highlights the effective tool while a shortcut is active, including
the correct temporary eraser label. Manual tool/color selection clears shortcut
context; selection recoloring still leaves pen preferences unchanged. Temporary
Lasso uses its binding's shape/inclusion without replacing the normal Lasso menu
settings. Toggle is session-only and survives page/view recreation; holds do not
restore as pressed after interruption.

## Text writing — 26 October 2026

A fixed writing icon follows the unchanged PDF Text selection icon and precedes Undo. Tap selects writing; long press opens uniform font/size/bold/italic/color controls. Tap the page or an existing text box to edit; Done/Cancel stays reachable above the keyboard. Leaving asks Apply/Discard/Stay. Writing preferences remain independent of pen colors. Mixed lasso selections hide incompatible transforms and offer Edit for a single text box. See [typed-text behavior](typed-text.md).
