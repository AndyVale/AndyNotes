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
container accepts tool-specific settings for future selectors/highlighters.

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
documents. Changes affect future strokes and hover previews; completed strokes
keep their saved brush color. A write failure leaves the selected color usable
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

Milestone 1 is implemented for review. The 48 dp lasso icon sits between Eraser
and Undo, shares tap-to-select/long-press-to-settings behavior, and retains its
settings in the editor ViewModel. Defaults are Rectangle and Inclusive. The two
independent option rows offer Rectangle/Freehand and Inclusive/Exclusive.

Selected strokes receive a centered interaction box at least 240 × 160 dp,
without enlarging the ink. A 48 dp Delete button occupies the lower-left corner;
there is at least 48 × 48 dp of central grab space on supported canvas sizes.
Pen and eligible single-finger contacts drag from the box, including its padding.
The Delete target takes precedence over dragging and removes selected strokes
immediately as one Undo entry. Accessibility exposes a named native Delete button.

Near edges the geometric box remains centered. The Delete control docks inside
the canvas; a connected 48 dp grab pad appears if the geometric center moves
outside its reachable dock position. This allows off-page ink to be moved back.
All controls are clipped to the canvas and cannot cover the main toolbar.

Pen contact outside clears selection and starts the current tool on that contact.
Opening tool settings or paper settings keeps the selection. Page navigation
clears it. Same-page edits and Undo retain surviving selected IDs and update bounds.

Clipboard buttons, contextual selection color, and transform handles are pending
milestones 2 and 3; they are not displayed as inactive placeholders. Until the
recolor milestone, Pen color choices continue to affect the pen preference only.
Phone and landscape tablet controls were visually checked; physical comfort and
TalkBack exploration remain manual acceptance checks.
