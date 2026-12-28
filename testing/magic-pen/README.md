# Synthetic Magic pen evidence

See [milestone 2](../../docs/magic-pen.md). These are synthetic, app-owned fixtures;
no production tablet notes were opened or modified.

`MagicPenUiTest` opens a synthetic note through the actual library action, selects
Magic and line styles in the menu, delivers stylus MotionEvents to the real editor,
and verifies recognized continuous/dotted geometry and a durable revision.
`evidence/magic-menu.png` is its visually reviewed TCL screenshot.

`MagicPenWorkflowTest` uses the actual ViewModel, geometric recognizer, document
session, private storage and PDF exporter in `com.andyvale.notetaking.xoppproof`.
It verifies all six shapes, retained sources, Undo/Redo without recognition replay,
late-result invalidation, and both vector PDF outputs. Its test-only XML fixture
uses the durable physical geometry; it does not implement production XOPP export.
The corrected arrow has two paths, with no duplicated edge. Its nonzero-phase
second path is projected to individual editable marks.

The installed official Xournal++ 1.3.8 (`938bdb8d`) independently parsed and rendered
`magic-projections.xopp` in a fresh CLI process, using the repository's controlled
font/XDG profile. `magic-native.pdf` is that native output. All six shapes and the
corrected patterns were visually reviewed. A desktop GUI edit attempt timed out;
no desktop GUI edit/save claim is made. Milestone 3 still requires its complete
export/desktop-edit/reimport acceptance.

Poppler renders are included for both Android PDF modes and the native PDF. The
Android outputs are pixel-identical and contain vector paint with no image
XObjects. Native/Android edge antialiasing differs: raw dark-pixel intersection
is about 0.837, while every painted pixel has a counterpart within one pixel in
both directions at the recorded 1200-pixel A4 render. This is not a claim of exact
native pixel equality. The corrected arrow was inspected separately after the
first comparison exposed a duplicated patterned edge.

Read-only checks, using the existing Python runtime with pypdf/Pillow:

```sh
python3 testing/magic-pen/verify_evidence.py
```

Additional focused tests cover source/geometry consistency, transforms, copying,
page transfer, styled fragments, original pressure/history, record validation,
recovery, preference independence, bounded worker queues, busy-input publication,
source edits/deletion, Undo/Redo races and session closure. Device checks use the
TCL tablet; no emulator acceptance is substituted. Results and review limitations
are recorded in [validation.json](evidence/validation.json).


The physical-pen review exposed a signed-angle crash missed by the original zero-angle
fixtures. The [correction report](evidence/orientation-crash-fix.json) records its
pre-fix reproduction, negative-angle input/reopen regressions, and verified restoration
of the proof application's existing notes/settings. Use that report for crash acceptance.
