# Move selected library items together

Implemented review candidate, 12 November 2026. This extends the existing
[home-page selection](library-navigation.md#selection-and-bulk-deletion--24-october-2026).

## Try it

1. Hold an icon and release to select it, then tap other notes/folders or use
   **Select all**, just as for deletion.
2. Hold any selected icon, then drag it onto a destination folder. In a subfolder,
   drop onto `..` to move the group to the parent. The drag shadow shows a count.
3. Alternatively, choose **Move** in the selection toolbar and pick a destination.
   This also provides keyboard and accessibility access without dragging.

A quick swipe still selects a range; a stationary hold on an already selected
item arms a move. A held icon dragged directly from browsing still moves only
that item. Taps retain the existing toggle behavior. Unselected items are not
silently added to an existing move group. Selection is confined to one directory,
including offscreen items selected with Select all. Folder contents travel with
their selected folder and are not counted as additional selected roots.

A successful move clears selection. Canceling a drag/dialog, dropping elsewhere,
or dropping onto an invalid destination retains the selection. Moving into any
selected folder or its descendants is refused. Hovering does not navigate or
modify the library. Drag targets must be visible; **Move** can reach other valid
folders without a chain of drags. Native drag edge scrolling is not added.

## Data and input behavior

The native drag carries a frozen `LibrarySelection` in same-process local state,
with the existing private MIME marker, empty clip text and no global drag flag.
External files, text and URIs do not become internal move commands. At gesture
start, callbacks read current directory/selection state explicitly; retained local
function references must not reuse state from an earlier directory.

Both the UI and repository validate every captured identity and destination.
The repository checks direct-child membership under its lock, rejects the entire
operation if any member is stale or invalid, and writes one durable library-index
revision. A failed write changes no placements and leaves selection available for
retry. Valid same-source requests are no-ops. Folder descendants, note contents,
assets, IDs and open document sessions are preserved. No note format, preferences
schema, dependencies or build-tool versions change.

Hierarchy validation checks unique identities and parent existence, then walks
the children of every root iteratively. Unreachable folders indicate a cycle.
Move and deletion checks share this traversal for the union of selected subtrees.
The Move dialog computes allowed destinations once per selection and state.
The repository validates again under its lock. Publishing library state indexes
placements once per update. Sorting and full path label construction remain
separate costs.

## Executed checks

- 28 library UI/ViewModel/policy JVM tests, 97 library/storage tests, three core
  contract tests and three app JVM tests passed. Debug assembly and app lint passed.
- Three TCL native-input tests passed: mixed folder/two-note moves into a folder
  and back through `..`, Select all, subtree/content preservation and activity
  recreation; canceled/invalid group drags; and the original browsing hold-drag.
  Tests use only owned synthetic fixtures in the separate export-proof app.
- UI tests retain swipe/reverse/cancel/edge-range coverage and exercise the new
  Move picker after growing a one-item selection. Repository tests cover one
  index revision/write, reopen, stale membership, cycles, no-op and write failure.

The original app received XOPP export before this work resumed, as requested.
Private backup/update checks are separate from synthetic regression fixtures;
private archives and note content are never committed. Physical stylus comfort,
TalkBack traversal and the broader device/font-size matrix remain manual review
items. Existing snapshot tests are not automatically rebaselined.

Use the supported bundled JDK and wrapper, for example:

```sh
./gradlew :feature:library:testDebugUnitTest :data:library:testDebugUnitTest \
  :core:contracts:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```
