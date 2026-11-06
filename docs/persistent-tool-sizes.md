# Persistent pen and eraser sizes — 6 November 2026

Pen, stroke eraser and regular eraser each start at toolbar value **10** until
changed in that note. Each note remembers its own three sizes across closing,
reopening and restarting the app. Every new note starts at **10/10/10**, regardless
of sizes chosen elsewhere. The two eraser sizes remain independent. Existing
strokes and imported geometry are unchanged. This corrects the initial app-wide
interpretation, which the user rejected.

The editor preference repository owns these values and writes one small atomic
record per stable note identity in the application IO scope. Each note has its
own loading and save/retry status. Global color preferences remain separate.
Both Pen and Eraser menus expose write failure feedback. Note changes, Undo
history and text drafts remain independent.
See [storage compatibility](storage-and-formats.md#persistent-tool-sizes--6-november-2026).

## Review and try

Use the corrected isolated TCL app **NoteTaking per-note sizes**, package
`com.andyvale.notetaking.sizeproof.notes`, with a fresh private library. The older
**NoteTaking size review** demonstrates the rejected global behavior and is not
the corrected build. Neither updates the original app.

Long-press Pen or Eraser to change sizes in note A. Open/create note B: its three
sizes must start at 10. Give B different sizes, then return to A: A must retain
its own values. Quit/reopen the app and repeat. A third new note must still start
at 10/10/10.

For Android Studio, open the repository root, sync and run the `app` configuration
using its supported bundled JDK. Interactive Android Studio sync/launch was not
performed for this change. The original app update is pending the user's fresh
private-file backup/update approval.

## Executed verification

- Twelve preference tests passed: separate-note defaults and persistence,
  existing color/pin behavior, corrupt/oversized/unsupported records, safe ID
  paths, loading guards, write failure and retry.
- All 67 editor tests, 69 Ink tests and three contract tests passed. The editor
  regression checks differently configured notes and reopening without a document
  revision or cross-note size changes.
- Debug assembly and app lint passed: zero lint errors, seven existing dependency
  update warnings. `git diff --check` passed.
- TCL Android 16: note A retained 38/62/80, note B started at 10/10/10 then retained
  its own 21/35/56, and a third new note still started at 10/10/10. After force-stop
  and relaunch of the isolated review app, all three notes reopened with their
  separate values, checked through the tool menus. The original app and its
  private files were not accessed.

See [corrected commands and evidence](../testing/evidence/2026-11-06-per-note-tool-sizes.json).
There was no emulator run or new instrumented suite; human physical-pen behavior
and the existing phone landscape-canvas limitation were not evaluated here.
Snapshot/page/draft formats remain 9/5/4, and the global color record stays at
version 2. A new `editor-tool-sizes-v1/` directory contains version-1 per-note
records. Older builds ignore these preferences; documents and colors remain
compatible. Tool sizes are local editor preferences, outside note import/export.

The implementation overlaps existing unstaged editor/text/import changes and
remains unstaged to avoid incorporating those changes. Intended implementation
commit: `feat(editor): persist pen and independent eraser sizes per note`.
