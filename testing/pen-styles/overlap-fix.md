# Thick patterned ink overlap — review correction

The TCL regression reproduced missing pixels in completed pressure-sensitive
patterned ink and vector PDF output. Marks were prepared correctly separately,
but concatenating their filled contours let opposite winding directions cancel
where caps, crossings or retraced sections overlapped. Separate crossing strokes
could expose the same holes within each stroke; no samples had been erased.

`NativeStrokeGeometry` now combines painted mark regions using balanced geometric
unions on its existing background preparation path. The same helper is reused for
pressure segments and broken arrow paths. Live capture, source samples, pressure,
physical pattern spacing/phase, selection/eraser models and storage are unchanged.
Reopening existing notes rebuilds the corrected derived geometry. Both PDF modes
use this adapter. Each highlighter still paints once per element, while separate
highlighters retain their normal multiply behavior.

Native pattern intervals remain independent of width. At large widths neighboring
round caps can naturally merge; they must not cut holes out of each other. This
fix preserves the Xournal++ pattern mapping and adds no production export feature.

Executed on 9 November 2026:

- Before the fix: three of four TCL overlap regressions failed. Pressure-sensitive
  dashed self-crossings lost 54,084 interior pixels; the PDF lost 54,117; separate
  crossing patterned strokes lost 30,090, at the synthetic fixture's 10× scale.
- After the fix: **17 Ink tablet tests** passed, including five overlap/opacity/PDF
  regressions and existing patterned, curved-arrow, selection and eraser checks.
  Both dashed and dotted pressure patterns pass the repaired pixel checks.
- **13 editor tablet tests** passed, including input during page preparation,
  worker publication and stale-result checks. No emulator substituted.
- All **390 local tests**, debug lint and proof debug assembly passed. Unchanged
  successful Gradle tasks were reused where applicable. No dependencies, stored
  format or toolchain changed; IDE sync was not repeated for this renderer-only fix.
- The updated **NoteTaking XOPP proof** app cold-launched on the TCL tablet. Current
  private proof data was backed up outside Git. Hashes of notes/settings match
  after installation/launch; only the derived AndroidX profile flag refreshed.
  Production app data was not accessed.

The synthetic Android `PdfDocument` output is rasterized through `PdfRenderer`
and compared with independently painted opaque marks. This verifies the shared
vector adapter; both full production export workflows were not rerun for this fix.
Physical-pen comfort and sustained-load latency are not established by these tests.

See [machine-readable evidence](evidence/pattern-overlap-fix.json) and
[Magic milestone review](../../docs/magic-pen.md). The existing JUnit4/native
instrumentation harness is reused, with no new testing dependency. Source and test
changes remain unstaged because the renderer belongs to the pre-existing dirty
native-import/Magic integration. A separate review patch is prepared against the
captured pre-fix renderer, titled `fix(ink): union overlapping patterned ink outlines`.
The independent guide/evidence commit does not stage that earlier work.

To try it, open **NoteTaking XOPP proof**, choose Dashed or Dotted in Pen settings,
set a large pen size, then cross and retrace strokes in Regular and Magic modes.
Try reopening and either PDF export. Thick marks may merge, but crossings should
stay painted. This remains a milestone-2 review correction; milestone 3 stays on hold.
