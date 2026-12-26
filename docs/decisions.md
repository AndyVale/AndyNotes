# Decisions and implementation gates

See [current implementation and review gates](implementation-status.md).
Dated entries below describe their own milestones. Later implementations
supersede their forecasts and stored record versions.

Baseline: 20 October 2026. The foundation decisions below were resolved on
21 October 2026. Other entries remain requirements and implementation gates, not
claims that their capabilities exist.

Before implementation, read [AGENTS.md](../AGENTS.md) and use its mandatory
[Android skill routing](../AGENTS.md#mandatory-skill-routing). For project setup,
use the [Android CLI skill](../.agents/skills/devtools/android-cli/SKILL.md).

## Agreed product decisions

| Decision | Consequence |
| --- | --- |
| Personal tablet/study workflow first | TCL NXTPAPER 11 Plus and its pen are the first hardware acceptance target. |
| Simple functional UI first | Panel/widget placement and visual design are deferred; use basic controls to expose features without elaborate layouts or decorative polish. |
| High-fidelity Xournal++ exchange | Handwriting, PDF backgrounds, and images lead the compatibility work. |
| Preserve layers, defer layer UI | Keep ordered layers in the model; do not flatten imported notes. |
| Offline LaTeX authoring | Markdown math is implemented. Formula recognition remains separate. |
| Private working library | Explicit import/export replaces the earlier proposal to edit public folders directly. |
| Confirm destructive folder deletion | Empty folders may be removed directly. A folder containing notes or subfolders requires a clear recursive-deletion confirmation with counts before anything is removed. |
| Complete editable exports | Selected documents, courses/folders, and the whole library travel with their dependencies. |
| Finite pages, A4 initially | One explicit `+` action adds one page; no automatic infinite-page creation. |
| Uniform layer behavior | First and subsequent pages use the same model; every app-created page starts with one editable layer of its own. |
| Pen-only writing by default | Finger navigation and palm rejection need a separate input policy. |
| Transparent autosave | Normal saving is quiet; pending or failed durability must be visible. |
| Recognition is later and search comes first | Retain source data now; text/math conversion is secondary. |
| Search includes handwriting, PDF text, scans/photos, and later formulas | Separate recognition providers feed one search experience. |
| Selected encrypted folders are later | Device credential/supported strong biometrics unlock device-bound vaults; future destructive deletion must re-authenticate with the configured vault credential, including password/PIN where that reviewed vault type uses one. |
| Lock on device lock or app background | Recognition, previews, repository access, and export obey the lock state. |
| Unlock before protected export | Ordinary exported files are decrypted; no portable encrypted backup is promised. |
| Bulk PDF export is later | Initial complete editable exports do not imply initial combined-course PDF generation. |
| Meaningful conventional commits | Each change is coherent, tested as appropriate, and reviewable/reversible where data compatibility permits. |

## Initial engineering defaults

These choices make the implementation direction concrete. They are defaults, not
claims that the user selected specific libraries or every UI detail.

- Native Kotlin/Compose, Navigation 3, coroutines/Flow, ViewModels, and Hilt.
- Xournal++ **1.3.8** is the initial fixed interoperability test baseline.
- New blank documents start with one portrait A4 page and one editable layer.
  The first page follows the same layer rules as every subsequent page. The page
  model permits mixed sizes. Other creation presets can be added later.
- `+` inserts one page after the current page. For paper pages, inherit paper
  size/background; after a PDF page, add the document's blank-paper preset rather
  than silently duplicating the PDF page. Importing/appending PDF pages is explicit.
- Finger input navigates rather than writes. The exact arbitration while the pen
  is active is validated on the reference device before being frozen.
- Fixed-width pen, pressure-sensitive pen, highlighter, whole/partial stroke
  erasers, rectangle/lasso selection, move/resize/copy/delete are the initial tool
  targets. Compatibility and performance prototypes determine implementation order.
- Project transport uses a directory tree, optionally packaged as ZIP. Native
  private persistence may use a different versioned representation plus recovery
  records. App-specific metadata stays outside standard `.xopp` semantics.
- Use local recognition where practical; no remote processing is authorized as
  an implicit fallback. Recognition and formula matching need their own evaluation.

## Decisions that require evidence before implementation

| Gate | Evidence needed |
| --- | --- |
| Android build baseline | Installed device OS/API, stable compatible Kotlin/AGP/Compose/Ink/Nav3/Hilt versions, actual minimum SDK, and final application ID. Do not infer installed firmware from a product page. |
| Ink integration | Input events and pressure/button behavior on the TCL pen; accurate transforms; completed-stroke handoff; exportable brush representation. |
| PDF backend | Rendering and export fidelity, CropBox/rotation handling, selectable text, supported Android versions, maintenance, license, and isolation strategy. |
| Persistence encoding | Versioned format, ordering/atomicity protocol, bounded save backlog, measured unsaved-input window, and failure-injection results. |
| Compatibility claim | A feature matrix with desktop-generated fixtures and successful reopen/edit in Xournal++ 1.3.8. |
| Recognition | Language priorities, representative handwriting/scans/formulas, accuracy and latency budgets, model footprint, license, and temporary-data handling. |
| Vault implementation | Exact crypto construction/library, key/session lifecycle, backup exclusions, PDF processing without persistent plaintext leakage, and safe interrupted export. |

These are implementation gates, not permission prompts for routine work. Research
and prototypes should resolve discoverable facts. Ask the user only for missing
product preferences or information that cannot be discovered safely.

### Foundation resolution — 21 October 2026

- Application ID: `com.andyvale.notetaking`. The “NoteTaking” display/project
  name is provisional and can change independently of the application ID.
- Minimum SDK: API 33. Compile and target SDK: API 37. The reference TCL tablet
  is reported by the user to run Android 16; its exact firmware build and pen
  behavior still require physical-device recording during the Ink prototype.
- Stable build line: Android Studio 2026.2.1, Gradle 9.6.0, Android Gradle Plugin
  9.4.1, Kotlin 2.4.21, Compose BOM 2026.09.00, Navigation 3 1.2.0, and Hilt
  2.60.1. Java 17 is the compilation target; Android Studio's JBR 25 was the
  verified Gradle runtime.
- AndroidX Ink 1.0.0 was selected as the stable research baseline and was
  deliberately excluded from the foundation milestone. It is now integrated in
  the separate basic-writing prototype described below.
- The Gradle 9.6.0 binary distribution is pinned to its published SHA-256
  checksum. Dependency versions are centralized in `gradle/libs.versions.toml`.

This resolves the Android build-baseline gate. It does not resolve the physical
Ink, persistence, PDF, Xournal++, recognition, or vault gates.

### Basic writing prototype — 21 October 2026

- Stable AndroidX Ink 1.0.0 and Motion Prediction 1.0.0 are now used behind the
  `engine:ink` adapter. Completed strokes are converted to app-owned physical
  document coordinates; AndroidX meshes are not persisted.
- Synthetic finger/stylus/eraser tests passed on the connected TCL 9469X running
  Android 16 and an API 37 emulator. These tests caught and fixed a stroke/world
  transform error, but do not resolve the physical Ink gate: the real TCL pen,
  pressure range, side button, simultaneous palm contact, and latency still need
  manual recording.
- A version-1 private snapshot store, ordered session writer, visible/durable
  revision state, failure stop, retry, and three-revision retention are implemented.
  The persistence gate remains open pending the recovery-log/asset protocol,
  process and storage-failure stages, migration fixtures, and measured backlog and
  unsaved-input windows on the reference tablet.

### Palm-aware gesture arbitration — 23 October 2026

- Undo, pan, and zoom use a single eligible-contact stream. Active pen/eraser input
  takes priority; contacts suppressed during writing remain excluded until lift.
  Fresh fingers may start gestures after the pen lifts. Hover alone does not block
  gestures. Input device identity accompanies pointer identity for pen ownership.
- Per-pointer rejection only invalidates gestures that included that pointer;
  affected viewport changes roll back independently of document undo. Global
  cancellation is always respected, including system interception.
- The user chose calibrated automatic filtering over an explicit gesture mode.
  Device-specific profiles are optional; ambiguous measured contacts are excluded.
  Five contacts per class and a 20% size separation are initial engineering
  safeguards, not established accuracy targets. Debug calibration is on a blank
  surface and creates no document edits or format changes.
- The connected TCL reports its framework palm rejector disabled and no physical
  resolution for contact sizes. No device configuration was changed. Real palm
  calibration/acceptance remains an implementation gate; synthetic event tests
  cannot resolve it. Missing or overlapping measurements must not become a guessed
  profile. See [the test procedure](testing.md#palm-rejection-and-calibration).

### Compact editor and paper settings — 23 October 2026

- The agreed compact toolbar uses fixed Pen/Eraser icons, hides settings in
  anchored menus, moves page actions alongside tools, and wraps on narrow windows.
  Pen contact dismisses a tool menu and writes immediately with that same contact.
  Pinned colors keep insertion order, independently of the four recent colors, with up to 12 pinnable favorites.
  Color preferences are app-wide and persistent; size preferences remain session-only.
- The full centered paper dialog now includes dimensions, orientation, and
  This page/Future pages/All pages targets. The user explicitly requested completing
  these controls before moving on to library multi-selection.
- Implemented paper behavior: new-page presets persist per note; resizing keeps original ink
  size/position and warns before leaving content outside the page. Confirmation
  retains that content. Revised on 24 October 2026 at the user's request: All pages
  changes existing pages and the new-page preset together as one undoable edit. See [editor toolbar](editor-toolbar.md).

### Library organization — 21 October 2026

- Note titles are document revisions and use the same ordered durable-save path as
  handwriting. Folder membership is separate library metadata, so moving a note
  does not rewrite its ink or stable identity.
- Nested folders, moves between any folder and the library root, and recursive
  folder deletion are implemented. Non-empty deletion requires an explicit dialog
  that reports contained notes and subfolders. A durable tombstone is recorded
  before note files are removed so interrupted cleanup cannot resurrect them.
- Encryption remains unimplemented. When vaults are added, deleting a protected
  note or folder must require the configured password/PIN or other approved vault
  authentication before the destructive confirmation can proceed.

### Library UI and navigation — 23 October 2026

The user requested an icon-based homepage, title-click renaming, and drag-and-drop
moves for both notes and folders. This replaces the initial card/action-button
layout. A synthetic `..` entry replaces Up in subfolders and doubles as a parent
move destination; it is absent at root. Folder subtrees move by changing the root
folder's parent in the durable library index, with cycle checks. See
[library navigation](library-navigation.md) for the UI and validation contract.
Other visual design work remains deferred.

## Delivery stages

1. **Foundation:** bootstrap a minimal build and test harness, establish pure
   document models and dependency boundaries, record verified commands.
2. **Risk prototypes:** validate Ink on the tablet, save/recovery behavior, and
   `.xopp`/PDF round trips before building the full library UI.
3. **First usable app:** private library, handwriting/tools, pages/backgrounds,
   image/PDF import, autosave, single-document PDF export, complete-project
   export/restore. Meet the acceptance checks in [testing.md](testing.md).
4. **Search:** implement derived indexing with evaluated text/image providers,
   then formula recognition/matching as validated. Preserve original documents.
5. **Vaults and bulk outputs:** add encrypted folders and bulk PDF operations as
   independently testable features. Search/vault ordering may change, but neither
   may require rewriting the editor or weaken the security contract.

## Change control

Record a material architectural change here with its reason, alternatives,
compatibility impact, and validation. For substantial choices, add a focused
decision record under `docs/` and link it here. Update the owning guide and the
README when user-visible scope changes; do not let contradictory policies persist.

No source code was reused from Xournal++ or a third-party recognition engine as
part of this design. Licensing and project distribution policy remain to be
settled before adopting such code or selecting a licensed backend.

### Library multi-selection — original agreement

The user chose hold-and-release selection, retaining hold-and-drag moves outside
selection mode. Once selecting, a swipe selects a contiguous range in visible
folder order; tapping an already selected item deselects it. Selection is limited
to the current folder and clears on leaving it. This was originally deferred;
implementation is recorded in the 24 October milestone below.

### Indexed erasing — 23 October 2026 review milestone

The agreed responsiveness fix uses a derived 32-segment spatial index, original-
segment cut unions, one ordered background worker, and cached hardware drawing.
Profiling showed synchronous geometry and separate full-page drawing as the
major costs; fragment meshing was not the dominant baseline cost in the measured
fixture. The index is warmed during page publication. The implementation retains
stable Ink 1.0.0, current capsule semantics, one command/undo entry per gesture,
and the current snapshot schema. See [measured evidence](eraser-performance.md).
Paper preview tiles, long-press settings, and stable landscape renaming remain the
next planned milestone, not implemented by this performance change.

### Editor controls revision — 23 October 2026

The user approved the eraser milestone and requested the remaining editor UI
changes. The gear is now a fixed 48 dp next-paper preview between Add and Delete,
with a small gear badge. It uses exactly the existing future-preset/inheritance
rule; the dialog still edits a draft initialized from the current page. Paper
style tiles include clickable sheet samples, and the format control has a label
and dropdown affordance. Taps select tools and close settings; long presses select
and open settings without toggling an already open menu closed.

Note renaming uses top placement and one inset owner to avoid IME-driven
recentering. TextFieldValue preserves cursor/composition and saveable drafts.
Baseline tablet typing moved the old focused field 36 pixels; the new docked-IME
regression held its top at 200 pixels through typing. See [test evidence](testing.md).
This is a UI-only change with no document or preference schema migration. Library
multi-selection was the next separately reviewed milestone; its implementation
is recorded below.

### Canvas containment and menu contacts — 24 October 2026

- The page transform is confined visually to the canvas beneath the toolbar,
  including live ink and previews. Keep both Compose and native child clipping.
- Tool-menu dismissal shares the canvas contact policy: pen DOWN dismisses and
  writes immediately; an eligible single finger dismisses on a short stationary
  release. Blank toolbar space follows the same tap rule. Holds, cancellation,
  and multi-finger gestures do not dismiss menus.
- The user selected pen-or-short-finger-tap dismissal. No guessed universal palm
  threshold or new calibration requirement was approved. Uncalibrated short palm
  taps may remain indistinguishable from fingers; physical acceptance is separate.
- No document schema, Ink dependency, or redo capability changes are included.

### Library multi-selection deletion — 24 October 2026

- User-approved interaction, revised during review: a long press selects before
  release. Continuing the initiating hold into a move retains native dragging. Selection-mode taps toggle, swipes choose inclusive visual ranges,
  and leaving the folder clears selection. Back first exits selection.
- Implemented defaults: ranges union with the pre-swipe selection and shrink when
  reversed; cancellation restores that baseline. Edge scrolling reaches further
  items. Zero selected items keeps selection mode with deletion disabled.
- Bulk deletion always confirms, including all nested note/folder counts. The
  repository validates same-directory identities and the exact affected closure
  at confirmation. Changed contents require a new confirmation. One index commit
  removes the complete set with durable tombstones; cleanup failures are explicit.
- No schema migration, library deletion undo, multi-item moving, or dependency
  upgrades are included. See [library behavior](library-navigation.md).

Selection review revision: the user requested immediate long-press selection and
Select all beside Cancel. Select all covers direct children, including offscreen
items, and preserves directory-only scope. The initiating contact retains its
move gesture; new contacts use selection toggles/ranges. Header reflow must not
cancel or accidentally convert that initiating contact into a move.

### Lasso selection — 24 October 2026

The approved library milestone was committed as `c00c2c4`
(`feat(library): select and delete multiple items`), excluding unrelated staged
AGENTS/security/recognition documents. The user approved three lasso review units:

1. Selection, enlarged box, pen/finger movement, and deletion (implemented for review).
2. Private process-memory clipboard across notes/pages, cut/paste/duplicate,
   and selection recoloring without changing pen preferences (approved, committed).
3. Proportional scale including brush width, continuous rotation, and horizontal/
   vertical mirroring (implemented for review; the fixed-anchor resize revision
   below supersedes the initial center-based resize pivot).

User-selected behavior: Rectangle/Inclusive defaults, Freehand even–odd filling,
rendered-ink overlap versus strict containment, topmost Inclusive tap hits, no
Exclusive tap selection, and a centered minimum 240 × 160 dp interaction box.
Controls/grab targets dock inside the canvas for off-page ink. The implementation
uses a 6 dp tap allowance and existing platform movement slop. Selection is
page-scoped, survives menus and same-page Undo for surviving identities, and
clears on an outside pen contact or a released single-finger tap. With Pen
active, the outside contact writes only if it goes beyond tap limits. This
prevents an unintended Undo entry after releasing a lasso shortcut.

API verification corrected an assumption in the plan: pinned Ink 1.0.0 exposes
public outlines and mesh intersections, while raw mesh triangle access is
library-restricted. Use public outline/segment-mesh geometry with bounds indexes
instead; keep the existing dependency and storage format. Worker generations
prevent stale geometry from overwriting page/Undo changes. Move/delete commands
validate expected sources and publish one revision each.

Milestone 1 requires user review before clipboard work starts. Synthetic tablet
checks and phone/tablet visuals do not establish physical palm rejection or pen
comfort. Measured first-use cache warming and final move publication limits are
recorded in [testing](testing.md#lasso-milestone-1--24-october-2026).

### Lasso clipboard and color — 24 October 2026

The user approved milestone 1 and requested continuation. It was committed as
`95801d9` (`feat(editor): select move and delete ink with lasso`), preserving
unrelated staged files. Milestone 2 implements Copy/Cut/Paste, duplication, and
contextual recoloring; transforms remain the next separate review milestone.

Agreed behavior retained: private clipboard across notes/pages until process
termination; Cut updates it only on accepted deletion; stationary pen-hold Paste
with writing/Lasso tools, without document Undo for provisional ink; fresh copy
identities/capture order; source layers for Duplicate and existing editable layer
for Paste; selection-color changes without pen preference/recent-queue mutation.

Engineering choices: use a private engine-owned process instance, injected into
selection controllers, with immutable app-owned stroke snapshots and rendered
centers. No Android clipboard or persisted clipboard record is involved. Use
platform long-press/slop thresholds, then show an accessible 48 dp Paste action.
The icon docks inside the canvas while preserving the original insertion point.
Color requests carry page/selected IDs and wait for preceding edit publication.
Window/keyboard transitions cancel active contacts, not completed toolbar actions;
page changes, Undo, and detach continue to invalidate stale work.

The second milestone requires review before scaling, rotation, and mirroring.
See [actual validation and remaining limits](testing.md#lasso-milestone-2--24-october-2026).

### Lasso transformations — 24 October 2026

The user approved milestone 2. It was committed as `3be12ee`
(`feat(editor): copy paste duplicate and recolor selected ink`), preserving the
unrelated staged documents. Milestone 3 implements proportional corner scaling,
continuous rotation, and horizontal/vertical mirroring. The user additionally
requested a thinner dotted outline and small corner dots instead of four icons;
the visible dots retain invisible 48 dp targets.

Agreed behavior: actual rendered-ink center as pivot; scale includes thickness;
all source metadata and identities retained; off-page geometry allowed; one
command/revision/Undo per completed transform; cancellation/rejection restores
originals. Previews reuse meshes and ordered background work prepares replacements.

Engineering choices: use one platform-neutral similarity/reflection transform
for preview coefficients and baked coordinates. Radial interaction uses the
reachable dock-box center while transforming about the ink center. Constrain
scale per contact to 0.01–100 to avoid degenerate geometry; repeated operations
remain possible. The padded interaction area grows to 288 × 192 dp to keep corner,
mirror/rotation, clipboard, and central grab targets separate. Accessible actions
offer 10% enlargement and 15-degree rotation in addition to direct manipulation.
There is no document-format or dependency change. Measurements and remaining
physical/device limits are recorded in [testing](testing.md#lasso-milestone-3--24-october-2026).
Milestone 3 is presented for review before any further feature work.

### Fixed-anchor resize review — 24 October 2026

The user revised milestone 3 before approval: drag sides to resize width/height,
make the dotted frame follow the handles, flip naturally when crossing an anchor,
and reorder actions to **Duplicate, Copy, Cut, Delete**. The user explicitly chose
that the opposite side/corner stays fixed, superseding center-based resizing.
Rotation and explicit mirror buttons retain the actual ink center as pivot.

The user chose **unchanged pen thickness for side resizing**; corners still scale
thickness proportionally. Thus side edits stretch sample paths and preserve brush
size/epsilon, all input metadata and the existing format. No elliptical-nib or
per-axis brush representation is introduced. Side previews are worker-generated
with the original brush; applying a non-uniform matrix to cached ink would violate
this choice. Frame feedback is immediate, mesh feedback uses a bounded ordered
worker with one in-flight request and the latest pending request.

Corner resize keeps aspect ratio using signed diagonal projection around its
opposite corner, flipping both axes past that corner. Side resize affects one
signed axis. A 0.001 minimum magnitude avoids invalid zero-size strokes during a
crossing; the maximum remains 100 per contact. The initial padded frame can shrink
live while action/grab controls keep separate reachable space. Controls above/
below the frame leave exposed sides draggable. Resized frame dimensions remain
for that selection after acceptance, and are derived again on Undo/page changes.
See [actual validation](testing.md#fixed-anchor-resize-review--24-october-2026).

## PDF integration — 24 October 2026

The user initially approved four review boundaries, then explicitly requested
implementing import/export together so the result could be reviewed in the app.
This combined review includes managed import, PDF backgrounds, Text selection/copy
and durable single-note export. All runtime computation stays on the device,
using open-source permissively licensed code and private local isolated processes.

The user approved updating the old native engine before import. PDFium is now
pinned to **chromium/8111**, published 19 October 2026, with exact archive/header
checksums and complete notices. Historical 2.0.3/6322 provenance remains under
`engine/pdf/third_party/history`. App-owned JNI calls only public C APIs.
QPDF 12.4.2 owns exact metadata/UserUnit, static-input policy, page copying and
structural combination. PDFium owns rendering, glyph text/geometry and vector
creation. Their responsibilities remain separate; no hosted service is involved.

Schema 4 retains readers for 1–3 and immutable managed original-byte references.
A staged note is verified before library publication. Export captures one durable
revision and pins original assets with open descriptors, then validates private
output before writing the selected destination. PDF backgrounds are fixed;
All paper pages and future pages skips them. Add after PDF defaults to A4.

Handwriting is vector output, not promised editable PDF ink annotations. When a
source has static page annotations, an additional printable vector Stamp appears
last to keep handwriting above those annotations without altering them. Square
overlap is independently tested across rotations; other admitted static subtypes
still need broader fidelity evidence. Encrypted PDFs, forms/dynamic and unsupported
active document structures are refused. See [actual evidence and limits](pdf-backend.md).

General Text selects/copies existing PDF text only. OCR and typed text remain
later, as do bulk PDF export and appending another PDF. Editable Xournal++
**import and export** followed in separate milestones.

### PDF export policies after viewer feedback — 24 October 2026

The user confirmed Files by Google omitted annotation-layer handwriting while
another viewer and reimport showed it. The user explicitly chose two actions in
the editor overflow menu: PDF for viewing/printing and PDF with annotations.
This supersedes the single-policy original-annotation preservation default above.

Viewing/printing bakes visible static annotation appearances into vector page
content, then appends vector handwriting. PDF text stays selectable. With
annotations retains original annotation objects and adds a separate printable
vector handwriting Stamp group on each PDF or paper page. The UI explains that
some viewers may hide annotation layers. This is group editability where supported,
not a promise of individual editable PDF Ink strokes or editable original PDF text.
The private original/note remains unchanged and editable in the app in both cases.

QPDF owns the vector flattening; PDFium can generate missing supported appearance
streams during a discarded 1×1 render. The bitmap never becomes export content.
Unsupported missing appearances cause a clear failure. Original page content,
boxes, rotation and UserUnit stay under QPDF ownership. The existing isolated
export worker and durable snapshot boundary remain; schema 4 is unchanged.

The library Import file control now uses an original vector tray/arrow icon,
followed by New Folder and New Note, with the same compact action geometry. Its
label is generic for future formats, while the current picker accepts PDF only.

## Large-note storage milestone — 25 October 2026

[Schema 5 and measured opening behavior](large-note-storage.md) supersedes the
earlier whole-note JSON limit and failed-save editing policy. Page records preserve
source samples and ordered layers; Xournal++ exchange followed in separate milestones.

### Faster handwriting page display — 25 October 2026

The [page-display follow-up](large-note-storage.md#follow-up-page-display-and-return-visits)
retains bounded recent-page renderer data and prepares opaque pressure-pen outlines
on background workers. It preserves source data, layer order and translucent SDK
rendering. See that report for benchmark methodology, actual timings, cache limits,
appearance checks and remaining first-open costs. No new format/dependency is used.

## Rare missed strokes: bounded evidence-based correction — 25 October 2026

The user requested a focused inspection/test pass, without hours of speculative
palm debugging. A device regression demonstrated same-page append publication
canceling the next active pen stroke. Preserve that capture only when page
identity, dimensions/background, and the previous ordered element prefix are
unchanged. Explicit Undo still invalidates provisional input through a transient
reset token. Delayed completions carry their original page into the editor
operation, refusing missing pages. No canonical document format or palm-size
policy changes. See [input behavior](ink.md)
for implemented boundaries; the rare physical symptom is not universally solved.

## Rendered Ink contours use SDK winding semantics — 25 October 2026

A user reported white intersection gaps after reopening otherwise continuous ink.
The opaque-outline optimization's explicit even-odd override reproduced the
problem independently of storage. Keep the pinned SDK's non-zero winding fill
for completed Ink contours; apply the same rule to vector PDF export. Preserve
input samples and real enclosed counters, and retain the optimized renderer after
strict pixel and durable-round-trip checks. No note migration or repair command
is appropriate. Lasso polygon inclusion remains a separate even-odd operation.
See [Ink rendering](ink.md) and [PDF evidence](pdf-backend.md).

## Adaptive centered page cache — 25 October 2026

The agreed window is selected by resources, not a fixed page count/radius; it can
be one page or more than 100. The active page is pinned. Nearest pages prepare
first; direction breaks distance ties. Ink, PDF visuals and text share one editor
owner and budget, replacing independent two-entry caches.

Implemented defaults: 300 ms input idle; one speculative geometry lane; memory
class quarter clamped 24–96 MiB (low-RAM eighth clamped 8–24 MiB), also capped by
system headroom; admission reserve 10%, up to 4 MiB; per-episode work allowance
4 s charging / 2 s battery / 0.5 s low battery. Saver, thermal and pressure signals
suppress work without polling. These are tunable engineering defaults. Public
geometry complexity provides conservative byte estimates because raw Ink buffers
are library-restricted; estimates are not total-process caps.

Final prepared-navigation p95 met the 100 ms target in isolated TCL debug/release
fixtures (62.4/47.7 ms). See [evidence and remaining limits](page-preloading.md).
No claim of immediate cold opening, battery-life improvement, simultaneous
page display or physical palm acceptance follows from those tests. Visibility-
aware Undo/Redo, rolling taps and toolbar favorites remain subsequent milestones.

## Visible history and rolling Undo — 25 October 2026

Keep chronological, session-only Undo/Redo across pages with 100 entries total,
including Redo. Each entry retains immutable before/after content, action scope,
and a cursor token that changes on edits and history traversal. New edits discard
Redo. Navigation and tool preferences preserve history.

Interactive requests provide the renderer's actually displayed page-ID set;
loading, hidden and detached surfaces report an empty set. Hidden page edits
block without consuming history and offer Go to page. Page structure, title,
future-paper and all-paper changes require an explicit Undo/Redo confirmation in
a non-modal banner. Tokens prevent a stale banner from authorizing another action.
Restored/new pages become current. Save failures retain the existing restriction
to content-reducing recovery edits; history moves only after save-queue acceptance.

Rolling two-finger chords perform one Undo after the second tap, then one per
additional nearby tap. Time rolls from the preceding tap while distance remains
anchored to the first. Blocked/no-op requests break the sequence. Ink cancellation
and tap-sequence reset have separate tokens so accepted gesture Undo can cancel
provisional edits without losing the next tap. Palm classification is unchanged.
Toolbar favorites remain the next review milestone.

## Toolbar pinned colors — 25 October 2026

Implement the agreed strip between Pen/Eraser: three visible targets on compact
windows, four from 600 dp width, with horizontal scrolling to all 12 pins. Reuse
the existing Pen-menu swatch component and color-selection callback so lasso
recoloring retains selection, Undo/Redo and unchanged pen/recent preferences.
Swatches now follow the active drawing tool. Pen is the fallback outside
drawing and text editing. The strip has independent scrolling and
48 dp targets; it adds no tool framework or experimental layout dependency.

Preference record version 2 is the one-time initialization marker. Missing or
legacy-empty pins receive black/blue/red/green; existing nonempty choices retain
order. Version-2 unpin-all remains empty on restart. Recents exclude seeded pins;
selected color is preserved. The normal atomic preference writer handles the
upgrade; corrupt profiles retain existing failure/retry behavior. This completes
the final milestone of the agreed continuity/history/favorite-color plan.

## Configurable pen buttons — 25 October 2026

The user approved Settings before Import file/New Folder/New Note and a centered
blank identification dialog under Settings → Pen buttons. Require real press and
release before explicit confirmation; support single-button pens and discovered
additional channels rather than hardcoding T-Pen button numbers. One profile per
Android device descriptor is intentional, including pens Android cannot distinguish.

Defaults: lower=current eraser with its independent size; upper=Freehand/Inclusive
Lasso; Hold and Pen-only. Every binding can select tool/None, Hold/Toggle, and
Pen-only/All-tools, with independent Lasso parameters. Tools only; Undo/Redo
assignments remain out of scope. Toggle returns to the previously manually selected
tool on its next press. Simultaneous indistinguishable presses use stable channel
order; the latest eligible hold wins otherwise.

Switch Pen/eraser segments immediately during contact, through the ordered capture
publication boundary. Finishing Lasso preserves selection and waits for tip lift.
Normal tool preferences remain unchanged. Firmware-consumed events are a reported
limit; do not silently remap system keys, merge unrelated HID identities, add
privileged services or claim physical pen identity from a tablet digitizer.
See [implementation and evidence](pen-buttons.md).

## Typed text before Xournal++ — 26 October 2026

The approved delivery order is typed text/shared object editing, offline mathematical LaTeX authoring, XOPP import, then editable XOPP ZIP/folder export. This supersedes the earlier authoring deferral for this sequence. Each is a separate review milestone. Xournal++ 1.3.8 remains the baseline. Milestone 1 introduces `engine:text`, uniform text elements, atomic mixed-object commands, separate drafts and selectable PDF composition. See [the implemented boundary and later gates](typed-text.md). No formula renderer or production XOPP codec is implied.
