# Pen line styles — implemented

See [current implementation and review gates](implementation-status.md).
Dated entries below describe their own milestones. Later implementations
supersede their forecasts and stored record versions.

The approved sequence is line styles, Regular/Magic pen, then single-note XOPP
export, with review approval between milestones. This change implements line
styles and their compatibility foundation. [Magic recognition](magic-pen.md) and
[single-note export](xopp-export.md) followed in separate milestones.

## Controls and captured content

Long-press the existing Pen button. Three selectable icons preview Continuous,
Dashed and Dotted, with accessible names and 48 dp minimum targets. Color and
size controls remain. Style is app-wide and defaults to Continuous; sizes retain
the existing per-note behavior. [Writing tools](writing-tools.md) use global
preference version 5, read versions 1–5 and default to Continuous, Regular
and Pressure when older records lack those settings. Existing
loading, failure and retry feedback applies to style writes as well as colors.
Changing style affects future strokes, including when objects are selected.

The input configuration freezes style, brush and source page when a stroke
starts. Continuous writing retains its existing AndroidX Ink capture/rendering.
Patterned writing processes only new real/historical samples into incremental
round-cap vector segments. It retains observed positions, elapsed time, pressure,
tilt and orientation. Predicted points are not persisted; the patterned preview
does not currently use motion prediction. No per-sample Compose state or storage
operation is introduced.

Patterned strokes use the existing physical-vector adapter with a separate
`sourceInk` record for observed samples and capture order. Imported vectors keep
that field absent. Each segment uses the selected width multiplied by the
pressure-pen range, 0.45–1.6 over pressure 0.05–1, or nominal width for absent
pressure. Unlike continuous Ink, this vector path does not apply the SDK's 20 ms
pressure damping or spring input model. Source data remains available for a later
adapter; no pressure samples are invented for imports. Physical-pen appearance
and comfort are still manual acceptance items.

## Physical geometry and editing

Xournal++ 1.3.8 defines dashed intervals as **6 pt on / 3 pt off** and dotted
intervals as **0.5 pt on / 3 pt off**, independent of brush width. Native round caps
extend the visible mark ends; thick marks may visually close a small gap.
`StrokePattern` stores style, physical intervals and phase with the element.
Its mark decomposition is shared by committed rendering, eraser hit testing,
selection geometry, phase-preserving export projection and both PDF modes.

Lasso uses painted geometry, so a region wholly inside a gap does not select the
stroke. Whole-stroke erasing ignores gaps and removes a touched element. Partial
erasing preserves remaining phase and widths; a fragment command cannot discard
the style or observed source. Move, copy, recolor, delete, existing ink transforms,
cross-page transfer and session Undo/Redo retain the settings. Uniform scaling
scales intervals and phase with the ink. Side stretching retains physical spacing.
Imported vectors retain their existing narrower transform controls.

Durable writes use **snapshot schema 10 / page record 6 / draft record 4**. Readers
retain snapshot 1–9 and page-record 1–5 support. Older vectors default to Continuous
without invented source samples. Unchanged page records remain reusable. Existing
staged/verified writes and prior-revision retention remain in force. Older builds
cannot read new snapshots; reverting Git does not downgrade stored notes.

## Xournal++ compatibility and approved phase workaround

The pinned upstream [style definitions](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/model/StrokeStyle.cpp)
and [writer](https://github.com/xournalpp/xournalpp/blob/v1.3.8/src/core/control/xojfile/SaveHandler.cpp)
support named patterns and physical per-segment widths, but no persisted phase
field. The user approved exporting a fragment with nonzero phase as **individual
editable vector marks**. The same projection is required when scaled custom
intervals would change under the desktop writer's two-decimal formatting.
Zero-phase strokes with exactly representable intervals can retain a native pattern.
The future exporter must retain grouping, source samples and application semantics
in companion metadata, using the already agreed projection fingerprint policy.
This milestone supplies and tests the geometry projection, not a production writer
or metadata round trip. Desktop marks are separate objects without application
grouping semantics when companion metadata is unavailable.

The importer now admits round-cap pen `dash`, `dot`, and two-value custom patterns
with those same proportions, allowing the native writer's documented rounding (for uniformly scaled strokes). It preserves their
physical lengths and per-segment widths. Dash-dot, other custom proportions,
patterned highlighters and unsupported caps/fills remain explicit refusals.

The [synthetic fixtures](../testing/pen-styles/README.md) were authored through the
actual desktop Lua API, saved, reopened and independently rendered by fresh
Xournal++ 1.3.8 processes. They establish native named styles, pressure widths and
ordinary editable mark objects. The mark row models a line trimmed by 2 pt; it is
not a recording of the desktop eraser. An adjacent desktop recolor/tap edit retains
all marks. The first projected mark was also recolored independently through the
native API and saved without changing other objects. Native desktop partial-erasure
UI verification remains limited because the coordinate automation backend reports
`noWindowsAvailable`; this does not affect the source-verified missing phase field.
Do not infer complete production XOPP round-trip acceptance.

## Checks and trying the candidate

Open the repository root in Android Studio with the pinned toolchain. Long-press
Pen, choose an icon, then write. Change width/pressure and zoom, erase a section,
move/copy/resize the result, Undo/Redo, and reopen the note. Existing strokes should
retain their patterns when changing the preference. Both PDF choices should retain
visible patterns and pressure variation as vector content.

For automated device checks, use the isolated `engine:ink` test package or the
existing `-PxoppProof=true` app identity. Do not update the production tablet app
without the documented verified-backup procedure. The production app and its
private notes were not updated by this milestone.

Android Studio sync completed successfully, its selector analysis has no diagnostics,
and the separate proof app was launched and visually reviewed on API 33. The IDE
Run action was not used. Executed results and remaining physical-pen/desktop-erasure
limits are recorded in
[the evidence manifest](../testing/pen-styles/evidence/validation.json).
The user approved line styles after the pen-lift fix. Magic recognition
and single-note XOPP export followed.

## Git isolation

The source integration overlaps existing uncommitted native-import, text, toolbar,
and storage work. Preserve that baseline and the existing staged files. A patch
against the captured pre-line-style working tree is prepared outside Git for review;
it is not a patch against clean HEAD. Independent synthetic fixtures and their
verification script form a separate Conventional Commit unit. Do not stage the
whole working tree to manufacture a feature commit containing unrelated work.
