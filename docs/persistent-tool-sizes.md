# Persistent pen and eraser sizes — 6 November 2026

Pen, stroke eraser and regular eraser each start at toolbar value **10** until
changed. Each last chosen value is app-wide: closing a note, opening another or
creating a new one, and restarting the app retain it. The two eraser sizes remain
independent. Existing strokes and imported geometry are unchanged.

The existing editor preference repository owns these values and writes them in
the application IO scope. Colors and sizes share one atomic preference record,
loading state and save/retry status. Both Pen and Eraser menus expose write
failure feedback. Note changes, Undo history and text drafts remain independent.
See [storage compatibility](storage-and-formats.md#persistent-tool-sizes--6-november-2026).

## Review and try

The isolated TCL app **NoteTaking size review** has a fresh private library and
package `com.andyvale.notetaking.sizeproof.review`. It does not update the original
app. Long-press Pen or Eraser to change sizes. Switch between Stroke and Regular,
close/open notes, create another note, then quit/reopen the app. All three values
should retain their individual choices.

For Android Studio, open the repository root, sync and run the `app` configuration
using its supported bundled JDK. Interactive Android Studio sync/launch was not
performed for this change. The original app update is pending the user's fresh
private-file backup/update approval.

## Executed verification

- Ten preference tests passed: defaults, independent sizes, restart persistence,
  existing color/pin upgrade behavior, invalid records, write failure and retry.
- All 67 editor tests, 69 Ink tests and three contract tests passed. The editor
  regression checks reopening with shared sizes without a document revision.
- Debug assembly and app lint passed: zero lint errors, seven existing dependency
  update warnings. `git diff --check` passed.
- TCL Android 16: defaults were 10/10/10. Pen 38, stroke eraser 62 and regular
  eraser 80 survived another note and an actual review-process force-stop/restart,
  verified through tool menus. The original app and its private files were not
  accessed during this check.

See [commands and evidence](../testing/evidence/2026-11-06-tool-size-preferences.json).
There was no emulator run or new instrumented suite; human physical-pen behavior
and the existing phone landscape-canvas limitation were not evaluated here.
Snapshot/page/draft formats remain 9/5/4. Only the separate editor preference
record advances to version 3; older builds cannot read that preference version.

The implementation overlaps existing unstaged editor/text/import changes and
remains unstaged to avoid incorporating those changes. Intended implementation
commit: `feat(editor): persist pen and independent eraser sizes`.
