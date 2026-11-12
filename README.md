# NoteTaking

An Android handwriting notebook for study notes, PDF annotation, and portable
Xournal++ projects.

**Status: basic editing and private library organization implemented.** The app
creates private A4 notes, records pressure-aware stylus strokes, supports whole-
stroke and regular partial erasing, saves durable local revisions, renames notes,
and organizes them in nested folders. It also provides page controls, paper
backgrounds, session undo, offline PDF import, selectable PDF text, and single-note PDF export. Unless
explicitly identified as implemented, the product features below remain
requirements. Design baseline: 20 October 2026; latest eraser verification:
23 October 2026.

See [large-note storage and opening](docs/large-note-storage.md) for the removal of
the whole-note ink limit, migration behavior, page rendering,
and measured device results. See [adaptive page preloading](docs/page-preloading.md)
for the resource-sized window and prepared-navigation measurements.

## Implemented now

- Home-page multi-selection supports dragging notes and folders together, or
  choosing **Move** from the selection toolbar. See [batch moves](docs/library-batch-moves.md).

- **Review candidate:** single-note editable **Export XOPP**, targeting Xournal++
  1.3.8, with a complete directory, PDF dependencies, fingerprint-checked companion
  metadata, and optional standalone output. See [trial steps and compatibility
  limits](docs/xopp-export.md).

- A single-activity Compose app with Navigation 3, screen ViewModels, Hilt, and
  edge-to-edge system-bar handling. “NoteTaking” is a provisional display/project
  name; the application ID is `com.andyvale.notetaking`.
- Real `core:document`, `core:contracts`, `data:library`, `engine:ink`,
  `engine:pdf`, `engine:text`, `data:transfer`, `feature:library`, `feature:settings`, and `feature:editor` modules, added only for responsibilities
  implemented in this milestone.
- A private library that creates and reopens blank portrait A4 notes. Each note
  starts with one blank page and one editable ordered layer.
- An adaptive library icon grid with empty/filled folder icons, note icons, and
  bin controls. Tap item titles or the open folder/note title to rename. Long-press
  icons to drag notes or folder subtrees into folders or onto the `..` parent entry.
  Settings, Import file, New Folder and New Note icons sit together at the upper right;
  creation icons retain green plus badges. A root-only
  information icon beside Notes opens About.
  A long press selects notes/folders immediately, before release; tap toggles and swipe selects
  an inclusive grid range, with edge scrolling. Hold and drag still moves items.
  Select all includes every item in the current folder, including those offscreen.
  Selection is limited to that folder. One confirmation counts nested
  contents, and deletion publishes all removals in one durable library update.
- Durable note-title changes plus nested folder creation, navigation, note moves,
  and recursive folder deletion. Deleting a non-empty folder requires a clear
  confirmation showing how many notes and subfolders will be removed.
- A pressure-aware pen backed by stable AndroidX Ink 1.0.0. Finger contact
  does not create ink. Same-page publication of an earlier stroke preserves the
  next active pen contact; delayed completions retain their original page.
  Completed ink outlines and PDF exports preserve filled self-intersections using
  the SDK’s non-zero winding rule, including after saving and reopening.
  Stroke eraser removes complete strokes; regular eraser
  cuts only the intersected portions. The eraser menu selects Stroke or Regular,
  with an independent size remembered for each mode in the editor session.
  Both use indexed background geometry and cached drawing for crowded pages;
  see [eraser performance evidence](docs/eraser-performance.md).
  Completed eraser gestures can be undone/redone. Undo and Redo sit together in
  the toolbar. Hidden-page edits require navigating to their page first; page
  structure/document-wide changes require explicit confirmation. A two-finger
  double-tap performs one Undo, with each further quick nearby tap performing
  another until the sequence breaks. See [history controls](docs/editor-toolbar.md#safer-undo-and-redo--25-october-2026).
- Lasso selection, movement, deletion, and clipboard editing. A fixed lasso
  icon between Eraser and Undo offers Rectangle/Freehand and Inclusive/Exclusive
  settings by long press. It selects whole rendered strokes across ordered layers;
  Inclusive taps pick the topmost hit. An enlarged selection box supports pen or
  filtered-finger dragging and immediate undoable deletion, including off-page moves.
  Tool menus and paper settings preserve selection. Duplicate, Copy, Cut, and
  Delete share the box’s lower-left action group. A stationary pen hold with Pen or
  Lasso offers Paste, with a private clipboard shared across notes/pages until
  process termination. Pen color choices recolor selected strokes without changing
  pen preferences. Thin dotted selection frames have four small corner dots for
  proportional scaling (including pen width) about the fixed opposite corner.
  Dragging sides stretches width/height with unchanged pen thickness; crossing
  the fixed anchor flips the figure naturally. The dotted frame follows resizing.
  Continuous rotation and separate horizontal/vertical mirrors remain available. Visible dots keep 48 dp touch targets; every
  completed transform is one Undo step. Transform controls are implemented for
  milestone 3 review; physical comfort remains unverified.
  See [lasso input and limits](docs/ink.md#lasso-selection--24-october-2026).
- A compact wrapping editor toolbar with sheet add/delete icons, arrow page
  navigation, and tool settings opened by long press; normal taps select tools.
  A fixed-size next-page preview with a gear badge shows the paper Add will use.
  Pen colors include
  custom colors, up to 12 stable pinned favorites, and four recent choices remembered
  across notes/restarts. A scrollable strip between Pen and Eraser shows three
  favorites on compact windows or four on tablets. Pins recolor a lasso selection
  without changing pen preferences. Black/blue/red/green initialize once; removing
  all pins stays respected after reopening. Pen/eraser icon buttons retain fixed positions across modes.
  The centered paper dialog provides standard/custom dimensions, orientation, and
  This page/Future pages/All pages targets. All pages also sets the persistent
  future-page preset in the same undoable edit. The dialog gives
  a warning before shrinking would hide handwriting. Clickable paper tiles and a
  labeled size dropdown clarify the choices. Open-note renaming stays top-aligned
  with the keyboard visible and preserves the draft/cursor while editing.
  See [editor toolbar](docs/editor-toolbar.md).
  Zoomed/panned paper and ink stay inside the canvas below the toolbar. Tool menus
  close on pen contact or a filtered short finger tap on release; held and canceled
  contacts keep them open.
- Configurable pen buttons through Settings → Pen buttons. A centered blank test
  area identifies the actual lower/upper signals before enabling app shortcuts.
  Defaults are current eraser and freehand-inclusive lasso, while held from Pen.
  Each button can choose a tool, Hold/Toggle, and Pen-only/All-tools scope; one
  profile is remembered per Android device. Normal tool settings remain separate.
  Mid-contact transitions preserve edit order and lasso release waits for tip lift.
  Hardware acceptance depends on Android delivering the buttons; see
  [pen-button settings and limits](docs/pen-buttons.md).
- A shared contact filter for undo, pinch zoom, pan, selection dragging, and tool-menu dismissal. Contacts suppressed during
  pen use remain excluded until they lift, allowing fresh gesture fingers after
  the pen lifts. Per-pointer cancellation preserves unrelated pen input and rolls
  back affected viewport gestures. Optional debug calibration supplies a measured
  device-specific size filter; real palm acceptance remains pending. See
  [palm calibration](docs/testing.md#palm-rejection-and-calibration).
- Pen and eraser size sliders favor small sizes with progressively increasing
  increments. Position 40 matches the former pen position 10 and eraser position
  15; endpoints remain 0.5–10 pt pen width and 2–40 pt eraser radius.
- Ordered background saving of compact revision manifests and immutable page records. A saved label
  appears only after the revision is written, synced, published, and read back.
  The newest three revisions are retained for basic recovery.
- Pure model/geometry tests, repository failure/recovery tests, Robolectric Compose
  behavior tests, Hilt instrumented app tests, real private-file tests, synthetic
  stylus/finger tests, and JaCoCo reporting.
- Offline PDF import through **Import file** in the current library folder. The app
  owns the original bytes; pages keep their original size, crop, rotation and scale.
  Pen, erasers and lasso edit handwriting above the immutable PDF background.
  Add creates a paper page using the future preset, otherwise A4. Paper settings
  leave PDF pages fixed and bulk changes apply to paper pages and future pages.
- A **Text** tool after Lasso selects existing PDF words/ranges with pen or eligible
  finger, shows selection handles, and copies via an explicit Copy button. Textless
  scans remain viewable/annotatable; OCR is deferred.
- A separate Text writing tool creates editable multiline boxes with bundled
  DejaVu fonts, uniform formatting, Done/Cancel and recoverable private drafts.
  Lasso supports mixed ink/text editing and compatible transforms. Viewing PDFs
  retain selectable typed text; annotation-mode selection depends on the viewer.
  See [typed text, evidence and delivery sequence](docs/typed-text.md). Offline
  formulas and Xournal++ exchange remain subsequent review milestones.
- The editor overflow menu offers **PDF for viewing/printing** and **PDF with
  annotations**, exporting every page from one durable revision. Viewing/printing
  bakes visible static annotation appearances and handwriting into ordinary vector
  page content for compatible display. Annotation export preserves original
  annotation objects and keeps handwriting as one separate vector group per page;
  some viewers may hide that layer. Original PDF text stays selectable in both.
  Handwriting and paper patterns export as vectors. Progress and cancellation are available. Encrypted PDFs,
  forms and unsupported active structures are refused clearly. Runtime processing
  stays on-device in private isolated workers with bounded results; there is no
  network service. PDFium chromium/8111, QPDF 12.4.2 and their notices are pinned.
  See [PDF implementation, evidence and limits](docs/pdf-backend.md).
- Adaptive page preloading prepares a centered window after the requested page,
  without a fixed page-count cap. One editor budget covers Ink geometry, PDF
  backgrounds and text; memory, measured preparation cost, battery and thermal
  signals determine how many fit. Writing pauses speculative work. Final TCL
  fixtures retained 125 lightweight pages or four dense pages; prepared navigation
  measured 62 ms p95 in debug and 48 ms in release. First-time preparation is still
  visible. See [behavior, evidence and limits](docs/page-preloading.md).
- A pinned, checksummed Gradle Wrapper and centralized dependency versions.

The current save format is private, not an export format. Completed edits publish
small revision manifests that reuse unchanged immutable page records. Source ink
samples remain editable; vendor rendering meshes are derived data. Append logs
and broader process-kill/failure-injection coverage remain later reliability work.
New writes use schema 6 with compact page records and typed-text elements, retaining
readers for schemas 1–5; older builds cannot read schema 6. PDF assets are private immutable dependencies of the note.

## What the app is for

The primary workflow is taking handwritten course notes on a tablet, annotating
lecture PDFs, adding images, and exporting editable documents that can be opened
in Xournal++. Notes should remain usable without an account or a network
connection. Writing responsiveness, reliable saving, and document portability
take priority over the number of tools.

The first reference device is the **TCL NXTPAPER 11 Plus with its pen**. Other
Android devices are a future expansion of the test matrix. Published device
specifications are not a substitute for testing the installed firmware and pen.

## First usable version

The initial UI will be simple and functional, with the controls needed to use the
features. Panel and widget placement, visual polish, and more elaborate layouts
will be designed later. Fancy styling, decorative animations, and complex UI are
not required at this stage.

| Area | Intended behavior |
| --- | --- |
| Library | Create, rename, move, and organize courses, nested folders, and documents. |
| Handwriting | Stylus-only writing by default, intentional finger navigation, palm rejection, and undo/redo. |
| Tools | Fixed-width and pressure-sensitive pen presets, highlighter, whole-stroke and partial-stroke erasers, rectangular and lasso selection. |
| Selection | Move, resize, copy, and delete selected supported objects. |
| Pages | A4 for new notes; multiple finite pages; each press of `+` adds one page. Preserve imported page sizes. |
| Paper | Blank, ruled, square-grid, and dotted backgrounds. |
| PDFs | Import a managed copy, annotate above it, and export a document to PDF. |
| Images | Import and place images within notes. |
| Xournal++ | Import and export editable `.xopp` projects, with tested support and explicit compatibility limits. |
| Saving | Automatic local saving, recoverable revisions, and clear feedback if saving fails. |
| Portability | Export selected documents, a course/folder, or the whole library as complete editable projects; import them again. |

Every page created in the app starts with one editable layer of its own. The first
page and pages added with `+` follow the same layer rules; the first page has no
special treatment.

The initial compatibility reference is **Xournal++ 1.3.8**. This is a fixed test
baseline, not a promise to support every feature or every future release.
Handwriting, PDF backgrounds, and images are the priority. Imported layer
structure must be preserved, but layer-management controls are deferred. Typed
text precedes offline mathematical LaTeX authoring, then Xournal++ import
and export, with one review boundary per milestone. Mixed formatting within a
text box and a general rich-text editor remain outside this work.
Unsupported imported content must never be silently discarded.

## How files will work

Working documents live in Android's private app storage. Import copies selected
files into that library; it does not keep editing an arbitrary external file.
The app does not request unrestricted access to device storage.

Each document owns references to managed background PDFs and other assets. Moving
or deleting the original downloaded PDF must not break the imported note. Replacing
a background is an explicit operation because page changes can misalign existing
annotations.

An editable course export contains the notes and all dependencies needed to open
them. For example, the following is a conceptual export layout, not a finalized
file-format schema:

```text
Mathematics/
  Lecture 01/
    Lecture 01.xopp
    background.pdf
  Lecture 02/
    Lecture 02.xopp
```

The exporter must produce attachment names and relative references that the target
Xournal++ version understands. A ZIP may carry this hierarchy, but it is not an
`.xopp` file. Extra app metadata can accompany a complete project without being
required for Xournal++ to open supported notes.

An editable project export and a PDF export serve different purposes. The former
preserves supported editing information; the latter is for viewing, printing, and
sharing. PDF export must not replace the source PDF background. Automatically
synchronizing desktop and tablet edits is outside the initial scope.

**Autosave is not a backup.** Uninstalling the app or clearing its data removes
the private working library. A complete export and a tested restore path are
therefore part of the initial reliability requirements.

## Later features

- **Handwriting search is the main recognition goal.** Search should eventually
  cover handwritten notes, existing PDF text, scanned pages, and photographs.
- Mathematical formula recognition and formula search are planned. Searching for
  algebraically equivalent expressions is a separate, uncommitted capability.
- Recognition results belong in a separate, rebuildable index. They do not replace
  handwriting or require proprietary changes to `.xopp`. Xournal++ does not
  automatically gain the app's search functionality.
- Selected folders can become encrypted vaults unlocked with the device credential
  or supported strong biometrics. They lock when the device locks or the app goes
  into the background. Protected content must be unlocked before export; ordinary
  `.xopp` and PDF exports are decrypted copies.
- Export a course/folder as one combined PDF or as separate PDFs in one operation.
- Audio attachments may be added later. The asset architecture must accommodate
  them, but recording and playback are not first-version commitments.

The first version must retain useful source data for later recognition, but does
not need a recognition engine, mathematical conversion UI, or encryption feature.

## Design and contribution guide

| Document | Purpose |
| --- | --- |
| [AGENTS.md](AGENTS.md) | Architecture, planned Android module structure, coding standards, skill requirements, and commit rules. |
| [Typed text](docs/typed-text.md) | Authoring, mixed selections, drafts, selectable PDF output and the formula/XOPP delivery sequence. |
| [Typed-text security](docs/typed-text-security.md) | Font, draft, storage and export boundaries; future formula gates. |
| [PDF integration](docs/pdf-backend.md) | Offline native adapter, synthetic fixtures, actual fidelity evidence and remaining PDF milestones. |
| [Storage and formats](docs/storage-and-formats.md) | Ownership, autosave, recovery, `.xopp`, complete-project import/export, and PDF fidelity. |
| [Library navigation](docs/library-navigation.md) | Icon layout, title renaming, parent entries, and drag-and-drop moves. |
| [Ink integration](docs/ink.md) | Input handling, Ink API boundaries, coordinate systems, tool semantics, and device validation. |
| [Adaptive page preloading](docs/page-preloading.md) | Resource-selected cache window, memory/work policy, measurements and limits. |
| [Pen buttons](docs/pen-buttons.md) | Device discovery, identification dialog, configurable shortcuts and firmware limits. |
| [Editor toolbar](docs/editor-toolbar.md) | Compact controls, tool menus, color favorites/history, and paper formats with page-specific apply targets. |
| [Security and encrypted folders](docs/security.md) | Import boundaries, permissions, future vaults, locking, and decrypted export. |
| [Recognition and search](docs/recognition-and-search.md) | Future text/formula recognition, indexing, source preservation, and privacy. |
| [Testing](docs/testing.md) | Automated checks, compatibility fixtures, failure tests, and physical-device acceptance. |
| [Decisions and implementation gates](docs/decisions.md) | Agreed decisions, engineering defaults, unresolved validation, and delivery stages. |

**Human contributors and coding agents must consult the applicable Android skills
in [.agents/skills](.agents/skills), including their referenced guidance.**
[AGENTS.md](AGENTS.md) maps tasks to skills. Use the skills relevant to the change;
do not apply unrelated migrations or upgrade dependencies merely because a skill
mentions a newer API.

## Build and run

Open the repository root in Android Studio, use a JDK 17 or newer Gradle runtime,
let Gradle sync, select the `app` configuration, and run on Android 13 (API 33) or
newer. Android Studio's bundled JBR 25 was used for the verified setup. From a
terminal with `JAVA_HOME` pointing to a compatible JDK:

```sh
./gradlew test testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
./gradlew jacocoDebugTestReport
./gradlew connectedDebugAndroidTest  # requires a connected device or emulator
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Local
test, lint, and coverage reports are under `app/build/reports/`.

### Verified bootstrap toolchain

| Component | Pinned/verified value |
| --- | --- |
| Android Studio | 2026.2.1 (Rabbit 1) |
| Gradle / Android Gradle Plugin | 9.6.0 / 9.4.1 |
| Build JDK / bytecode target | Android Studio JBR 25 / Java 17 |
| Kotlin / Compose BOM | 2.4.21 / 2026.09.00 |
| Navigation 3 / Navigation Event / Hilt | 1.2.0 / 1.2.0 / 2.60.1 |
| Android SDK | compile/target 37, minimum 33, Build Tools 36.0.0 |
| AndroidX Ink / motion prediction | 1.0.0 stable / 1.0.0 stable |
| PDF proof native tools | NDK 29.0.14206865 / CMake 3.31.6 |
| PDF proof libraries | PDFium chromium/8111 / QPDF 12.4.2 / libjpeg-turbo 3.2.0 |

On 21 October 2026, Gradle configuration, all local tests, lint, debug assembly,
Android Studio Gradle sync, and the library/editor Compose previews passed. The
complete instrumented suite passed on both the API 37 emulator and the connected
TCL 9469X running Android 16, including app create/back/reopen, real private-file
persistence, and synthetic finger/stylus/eraser input. The debug app was also
launched and visually inspected on the emulator. Manual acceptance covered nested
folder creation and navigation, title editing, moving a note between folders,
system Back, the count-based non-empty deletion warning, recursive deletion, and
durability after a cold relaunch. A real finger swipe left the editor page blank.
Manual writing, pressure, side-button behavior, palm rejection, and latency with
the physical TCL pen remain unverified and are not implied by the synthetic
device tests.

## Research references

- [Xournal++ project and file format](https://github.com/xournalpp/xournalpp)
- [Xournal++ 1.3.8 reference release](https://github.com/xournalpp/xournalpp/releases/tag/v1.3.8)
- [Xournal++ PDF attachment behavior](https://xournalpp.github.io/guide/pdfs/)
- [Android architecture recommendations](https://developer.android.com/topic/architecture/recommendations)
- [Android private app storage](https://developer.android.com/training/data-storage/app-specific)
- [TCL NXTPAPER 11 Plus](https://www.tcl.com/global/en/tablets/tcl-nxtpaper-11-plus)
