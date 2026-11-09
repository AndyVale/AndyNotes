# Natural Magic shapes — correction review

This corrects milestone 2. Production XOPP export remains milestone 3 and has not
started. See [behavior and storage contract](../../../docs/magic-pen.md).

## What changed

The exact RDP corner-count gate is replaced by circular straw corner proposals,
whole-contour support/error checks and constrained fitting. Rectangles are fitted
using all sides and orientation search; triangles refit three support lines.
Small finishing gaps, rounded corners, overshoots and narrow shapes have explicit
regressions. Ellipses use bounded geometric refinement with coverage checks.

Arrows recognize a straight/curved shaft plus a clear backward flick or open head.
Local head detail is considered before uniform whole-stroke resampling. New heads
have a fixed 60° opening and symmetric wings; size follows the observed head and
direction follows the shaft's terminal tangent. Curves are fitted with bounded
piecewise cubic Béziers. A smooth hook, almost-collinear retrace or curve without
head evidence stays freehand. Separate contacts are never joined.

Explicit cubic shafts share the existing vector projection for rendering, styles,
selection, erasing, PDF and editable native XOPP marks. Old arrows retain their
exact geometry. Original samples, source identity, history and stale-source checks
remain separate from the fit. New records are document 12/page 8/draft 6; old
readers remain, with verified migration/recovery copies. Older builds cannot read
new records, and reverting code does not downgrade notes.

## Executed checks — 9 November 2026

- Full `test testDebugUnitTest lintDebug assembleDebug` with `-PxoppProof=true`:
  **390 local tests**, zero failures/errors/skips; debug lint and assembly passed.
  Gradle reused unchanged successful tasks where applicable.
- **30 TCL 9469X tests**: five app UI/workflow, thirteen editor worker/publication,
  eleven patterned/native editing, one curved-arrow lasso/transform/eraser test.
  No emulator substituted. The app tests include three-sample backward-flick
  capture, curved-arrow reopen, both PDFs, paired Undo/Redo without recognition
  replay, stale result invalidation and the signed-orientation regression.
- Android Studio 2026.2.1 Gradle sync passed in the actual IDE. The corrected proof
  app cold-launched on the TCL tablet. No toolchain/dependency upgrade was made.
- Synthetic schema-11/page-7 arrows migrate without regenerating heads or losing
  phase/source history. Curved shapes, transformed geometry and fragments survive
  save/reopen; corrupt-current-revision recovery retains the previous valid note.
- The official Xournal++ **1.3.8 / 938bdb8d** independently parsed and rendered
  `magic-v2-projections.xopp`. Its **28 native editable strokes** include the
  curved shaft and phase-preserving individual marks. This is a test-only fixture.
- Both Android PDF outputs contain eight vector shape paints and no image XObjects.
  Their rendered pixels are identical. Native/Android dark footprints have 100%
  coverage within one pixel at the recorded 1200-pixel A4 render; this is a
  tolerance comparison, not a claim of exact cross-renderer pixels. All three
  rendered outputs were visually reviewed.
- The proof app's original eleven private files were backed up outside Git, then
  restored and compared byte-for-byte. After cold launch, all ten note/settings
  files still match; only the derived AndroidX profile-install flag changed.
  Production app data was not accessed.

`validation.json` records counts, commands, artifact hashes and limitations.
Run the trusted-artifact inspection with a Python environment containing pypdf
and Pillow:

```sh
python3 testing/magic-pen/recognition-v2/verify_evidence.py
```

The existing JUnit4/Hilt/Robolectric/coroutine/native harnesses were reused. No
new test framework, recognition model or service was added. Synthetic inputs are
app-owned; personal notes and private backups are not fixtures or Git content.

## Tablet trial

Use **NoteTaking XOPP proof**, which retains your original proof notes/settings.
Long-press Pen, choose Magic and any line style. Try rectangles/triangles starting
mid-edge, both directions, rounded corners and small gaps; try a curved shaft
ending in one sharp backward flick. Head size should follow your flick while its
opening remains fixed. Try Undo twice, Redo twice, selection transforms, copying,
partial erasing, reopening and both PDF modes. Switch to Regular for unrestricted
freehand.

To rebuild, open the repository root in Android Studio, sync, and run:

```sh
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' \
  ./gradlew -PxoppProof=true :app:assembleDebug
```

## Limits and review boundary

Synthetic articulation fixtures do not establish recognition accuracy for all
users. Real physical-pen feel, palm behavior and sustained-load latency remain
manual acceptance; no new latency benchmark is claimed. The current recognizer
still rejects highly ambiguous, tiny, heavily overtraced or unsupported gestures.
This remains one contact per candidate and supports open-V heads only. Dedicated
shape handles are deferred.

Native GUI editing/save/reimport is not newly verified here and remains part of
milestone 3's export acceptance. This correction adds no production export UI.
Stop for user approval before proceeding to that milestone.

## Git isolation

The implementation overlaps existing uncommitted milestone-2/native-import/text
files. They remain unstaged, and the original staged index is preserved. The
correction source/tests are packaged separately as a review patch against the
captured pre-correction working tree, titled
`feat(ink): improve natural shape fitting and curved arrows`. It is not a patch
against clean HEAD. This independent evidence/guide commit does not include
pre-existing source changes.
