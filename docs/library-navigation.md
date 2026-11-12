# Library icons, renaming, and moves

Implemented UI contract, updated 24 October 2026. Read [AGENTS.md](../AGENTS.md),
[storage ownership](storage-and-formats.md), and [testing](testing.md).
The local [adaptive](../.agents/skills/jetpack-compose/adaptive/SKILL.md),
[navigation](../.agents/skills/navigation/navigation-3/SKILL.md),
[insets](../.agents/skills/system/edge-to-edge/SKILL.md), and
[Android tooling](../.agents/skills/devtools/android-cli/SKILL.md) skills apply.

## Browsing and renaming

A fresh app launch starts at the library root. Opening and returning from a note
keeps the containing folder during that navigation session. System Back goes to
the parent from a subfolder, then follows the normal app back behavior at root.

The library uses an adaptive icon grid. Folders with no direct notes or subfolders
use the empty-folder icon; any direct child gives the folder a filled-folder icon.
Notes use a paper icon. Tap an icon to open the item. The title below each icon
opens a rename dialog. Names use at most two visible lines with ellipsis, within
the tile width; the dialog preserves the full name. Original vector artwork is
owned by this project and adds no icon dependency or remote image requests.

A bin button sits at the lower right of each item icon, within its tile. Note
and non-empty-folder deletion retain their explicit confirmation rules. Empty
folders follow the existing immediate-deletion rule. Parent entries have no bin
or rename operation. Buttons retain accessible names and 48 dp touch targets.

Tapping the top-left folder title renames the open folder. Tapping the note title
in the editor renames that note through the ordered document-command/save path.
The root title is not a folder name and cannot be renamed. Existing name limits
and validation remain in force. Failed saves/mutations remain visible as errors.

### Creation and information controls

The header's upper right contains compact folder and note icons, each with a
small green `+` at its top right and a small **New Folder** or **New Note** label.
They reuse the grid artwork at 36 dp inside an approximately 80 × 64 dp control,
rather than the larger library-item size. Creation remains available in the root
and subfolders and is disabled while an operation is running. The separate
creation-button row is removed. A standard circled `i` beside **Notes** opens
About at root; it is absent in subfolders. The information button retains an
accessible About name and a 48 dp touch target.

The revised header passed library behavior tests, library lint, debug assembly,
and all seven tablet app tests on 23 October 2026. A phone-emulator screenshot
was visually checked for compact creation controls, green plus marks, and the
information icon immediately to the right of Notes.

## Moving

Long-press an item icon and drag it onto a folder icon to move it into that
folder. Notes and folders can both be moved. Subfolders show a synthetic `..`
folder first: tap it to navigate up, or drop an item on it to move that item to
the current directory's parent. Root has no parent entry. The old Up button is
removed. Drop targets highlight while the dragged item is over them.

Dropping commits the move; merely hovering does not navigate or modify storage.
For a more distant destination, navigate and move through the hierarchy in steps,
or use the item's accessible Move action to select any valid folder directly.
The accessible Move action also supports operation without a drag gesture.
A drop elsewhere or canceled gesture leaves the item in place.

One recognizer owns tap, immediate long-press selection, and hold/move dragging.
A recognized long press selects before release. Continuing that initiating contact
beyond touch slop starts an Android drag. In selection mode, quick swipes select
ranges; holding a selected icon before moving starts a group drag. See
[batch moves](library-batch-moves.md) for the current contract. Movement before the timeout
leaves scrolling available. The initiating recognizer survives selection reflow
and uses screen coordinates so header movement cannot start a drag. Compose drop targets receive native drags. The shared
recognizer prevents tap handling from consuming the drag's initial pointer event. The drag carries only an internal typed
identity payload in local state, with a private MIME marker and no global drag
flag. External text, files, and URIs are not treated as library moves. Both UI
policy and the repository validate identities and destinations. Busy-state drops,
missing items/destinations, and folder moves into themselves or their descendants
are refused. Moving a folder carries its entire subtree and leaves document
identities, names, and note contents unchanged. Duplicate display names remain
allowed; moves operate on identities.

Folder renames and moves publish the new hierarchy only after its index revision
is durably written. Failure preserves the prior visible hierarchy. No document
snapshot or storage schema migration is needed for these operations.

## Validation

Local behavior tests cover title rename dialogs, icon opening, parent navigation
in an empty folder, deletion confirmations, accessible destination selection, and
valid/invalid drop policy. Repository tests cover subtree preservation, reopen,
move-to-root, cycle refusal, and failed metadata writes. App device tests cover
opening and returning, folder navigation, note renaming, deletion of a newly
created test note, and native long-press drags moving a note and folder into a
directory and back through `..`. The native drag test is a regression check for
the shared tap/long-press recognizer.

Manual acceptance must include dragging a note and a folder into a directory,
dropping both on `..`, canceled drops, cold relaunch durability, folder icon
changes after the first/last child moves, and renaming from both title locations.
Inspect tablet/phone widths, long names, large text, dark theme, keyboard visibility,
and bin touch targets. Test data must be synthetic; never delete a user's note
merely because it is first in a list.

The drop-target integration follows the official
[Compose drag-and-drop guide](https://developer.android.com/develop/ui/compose/touch-input/user-interactions/drag-and-drop).

### Verification record — 23 October 2026

Document, library, editor, and repository local tests, all Android lint checks,
debug assembly, and all seven app instrumented tests passed on the TCL 9469X
running Android 16. The native drag test injects real Android pointer events and
advances the Compose test clock during its long press. Close the Android CLI
inspection helper before using UiAutomation from instrumentation; simultaneous
sessions conflict on this tablet.

Manual tablet checks confirmed note and folder drags into a directory and upward
through `..`, plus empty/filled folder transitions and note-header renaming.
The phone emulator was also visually inspected with empty/filled folders and a
note in the two-column grid. After a cold relaunch it retained the folder hierarchy,
icon states, and renamed note; root had no parent entry. Android Studio sync and
assembly completed and the project reported READY. The
CLI preview renderer still reported an unresolved generated string resource, so
its preview result is unverified; Gradle compilation and running-device checks
passed independently. Physical pen drag comfort, large-library edge scrolling,
and the broader accessibility/device matrix remain unverified. Drag targets must
currently be visible; the accessible Move action can reach other destinations.

## Selection and bulk deletion — 24 October 2026

Hold a stationary icon until the platform long-press timeout to select it immediately,
without lifting. Releasing that contact keeps it selected. After selection starts, every
note/folder shows a circle at its upper left; selected items have a check mark and
highlight. Tapping an icon, title, or circle toggles that item instead of opening,
renaming, or deleting it. Individual bins and creation controls give way to a
selected count, Select all beside Cancel, and a single bin action. Select all
includes every direct note/folder in this directory, even offscreen items, excluding
`..` and descendants. Individual items can still be deselected afterward. The
actions wrap below the count when space is narrow. Zero selected items keeps this
mode open with deletion disabled. Accessible Select and long-click actions can
enter selection without holding; keyboard Enter/Space activates item actions.

A swipe starting on a selectable tile selects the inclusive visual range from
its start tile to its current end tile (folders first, then notes). The range is
added to the selection present at the start of that swipe. Reversing shrinks the
range and restores earlier selections outside it; a canceled or multi-contact
swipe restores its starting selection. Gutters do not break the range. Holding a
selection swipe near the top/bottom edge scrolls the grid and extends the range.
A swipe starting in blank grid space can still scroll normally.

Selection stays within the current directory. The `..` entry cannot be selected
and still navigates up, clearing selection. Back first clears selection without
leaving the directory; a subsequent Back follows ordinary parent navigation.
Cancel clears selection. Items removed or moved out by a library update are
pruned. Mode and selection survive ordinary activity recreation through the
ViewModel but are not persisted across process death. Moving via hold-and-drag
remains available when selection is inactive. Selected groups can now be moved
with a held drag or the selection toolbar's Move action; see [batch moves](library-batch-moves.md).

Bulk deletion always asks for confirmation, including empty folders or a single
selected item. The message counts all notes and folders that will be deleted,
including nested contents, without double counting. Cancel preserves selection.
The repository validates direct-child membership and expands all selected folder
subtrees under its lock. Confirmation identifies the exact affected identities;
if contents change, it requests fresh confirmation rather than deleting newly
added contents under the old approval.

A single durable library-index update removes every selected subtree/note and
records all document tombstones. If that write fails, nothing is removed and the
selection remains available for retry. Accepted removals close document sessions;
physical cleanup failures return an explicit warning and keep tombstones for a
later refresh. A successful deletion clears selection. There is no bulk-delete
Undo or document/storage schema change. See [storage](storage-and-formats.md).

### Selection verification

On 24 October 2026, all 20 library local tests, all 35 storage tests, the other
relevant local suites (127 tests total), app lint, debug assembly, and all 16
app-window tests passed. Phone API 37 and landscape TCL selection layouts were
visually checked. Physical touch comfort, TalkBack, dark theme, and actual device
rotation remain acceptance checks; synthetic input does not establish them.

## Import action placement — 24 October 2026

The header actions are Import file, New Folder, New Note, in that order. Import
uses an original blue tray/green inward-arrow vector, the same compact action
bounds and a small label; it has no creation plus badge. Creation actions retain
their green badges. The title/About group stays at the start of the header and
the actions at its end, wrapping at narrow widths. Import file is intentionally
a generic label for future formats; the current picker still filters to PDFs.

## Settings entry — 25 October 2026

Normal library actions are Settings, Import file, New Folder, New Note, in that
order. Settings uses an unbadged gear action and the group wraps on compact
windows. It is available at root and inside folders; returning from the separate
Settings destination preserves the current folder. Existing selection-mode controls
remain distinct. The first settings section is [pen buttons](pen-buttons.md),
including the centered blank identification dialog.
