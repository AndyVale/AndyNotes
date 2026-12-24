# Testing strategy and acceptance

See [current implementation and review gates](implementation-status.md).
Dated entries below describe their own milestones. Later implementations
supersede their forecasts and stored record versions.

Current checks include document and storage JVM suites, Compose behavior,
synthetic device input, provider failure and cancellation, and XOPP reopen
after process restart. Physical pen and palm acceptance, wider compatibility
and broader crash recovery testing remain open.

Read [AGENTS.md](../AGENTS.md) and use the local
[testing-setup skill](../.agents/skills/testing/testing-setup/SKILL.md), including
the references relevant to the chosen test stack. Use the
[Android CLI skill](../.agents/skills/devtools/android-cli/SKILL.md) for tooling and
device interaction. Apply
[Android profiler](../.agents/skills/profilers/android-profiler/SKILL.md) and
[Compose performance](../.agents/skills/jetpack-compose/jetpack-compose-performance/SKILL.md)
for measured performance investigations, and the
[intent](../.agents/skills/security/android-intent-security/SKILL.md) and
[permissions](../.agents/skills/security/android-permissions-security/SKILL.md)
security skills for external-boundary tests. This documentation does not authorize
installing a test stack before implementation starts.

## Implemented test stack

The project currently has:

- JUnit4 and Kotlin serialization coverage for the saveable Navigation 3 key.
- Pure JVM tests for blank A4/layer invariants, ordered document commands,
  revision changes, duplicate identities, and whole-stroke eraser geometry.
- Coroutine/Robolectric tests for ordered saving, bounded failure behavior,
  retry, revision retention, corrupt-snapshot fallback/replacement, and refusing
  to overwrite an unsupported newer storage schema.
- Robolectric Compose tests for library/editor behavior and tool selection, using
  the stable Compose test-v2 rules.
- Hilt's test application/runner plus instrumented Compose tests for launch and
  Navigation 3 state restoration, note creation, backing out, and reopening.
- Instrumented tests for actual private-file storage and for synthetic Android
  finger, stylus, and eraser MotionEvents through the AndroidX Ink surface.
- JaCoCo 0.8.15 HTML/XML reports. Coverage is diagnostic, not a release target.

The library and editor have 400×500 dp and 900×1000 dp Compose previews. Automated
screenshot baselines are not configured: with stable AGP 9.4.1, the available
standalone screenshot plugin path is experimental and deprecated, while AGP test
suites require the 9.5 alpha line. The project was not moved to an alpha build
tool solely for screenshots. Revisit this when the test-suite path is stable or
when an approved UI milestone justifies the temporary tooling tradeoff.

## Priorities and test placement

The highest risks are lost edits, incompatible exports, wrong coordinates, and
unreliable pen/palm handling. Test those before polishing secondary screens.
Prefer fast deterministic tests for pure rules, integration tests for real
boundaries, and a small set of complete user journeys. Test outcomes rather than
private helper calls, and prefer fakes over extensive mocking.

| Area | Planned location and approach |
| --- | --- |
| Document geometry and commands | `core/document/src/test`: local JVM tests with deterministic fixtures and generated command sequences. |
| Repositories and persistence | `data/library/src/test` for logic/failure fakes; `src/androidTest` for actual Android storage/database behavior. |
| XOPP codec | `format/xopp/src/test` with desktop-generated fixtures and semantic checks; desktop reopen/edit acceptance recorded separately. |
| Import/export orchestration | `data/transfer/src/test` plus `src/androidTest` for document providers, descriptors, and cancellation. |
| Screen state and behavior | Feature `src/test` for ViewModels and supported local UI tests; `src/androidTest` where platform integration is required. |
| Ink/PDF integration | Engine tests for mappings plus device tests for rendering, pointer events, resource cleanup, and lifecycle. |
| Complete user journeys | App instrumented tests, with physical-device checks for stylus and system behavior that cannot be simulated faithfully. |
| Performance | A benchmark module when a runnable editor exists, plus documented physical pen-latency measurements. |

Keep fixtures with the boundary they test. Create a shared testing module only
when there is actual reuse. Do not put private lecture notes, exports, recognized
text, or device diagnostics containing user data in the repository.

## Test stack defaults

At bootstrap, inspect the actual build and use compatible stable dependencies.
The local testing skill provides the starting defaults: JUnit4, Compose testing
for Compose screens, and Robolectric for supported local Android/UI behavior.
Add coroutine test utilities for deterministic asynchronous tests. Use Espresso
only where View interaction needs it. Hilt integration tests follow its test
application/runner and replacement
binding guidance; plain core tests should not require Android DI startup.

Use instrumented tests for the real SQLite implementation if Room is chosen,
file descriptors, system pickers, permissions, and lifecycle behavior. Fakes must
not be the only evidence for a persistence or Android security claim. Add UI
Automator only for journeys that cross system UI. A mocking dependency is optional.

Choose screenshot tooling against the actual AGP version and the skill's matching
instructions. Do not upgrade to an alpha build tool solely to enable a testing
example, or combine incompatible screenshot setups. Device screenshots are useful
for system insets and the Ink/PDF surface when host rendering cannot reproduce it.
Record baseline paths and review/update commands once a framework exists.

Coverage reports can identify missing cases, but coverage percentage is not a
release criterion by itself. A save-failure regression test is more valuable than
tests that merely repeat every getter or verify implementation call order.

## Library UI and navigation acceptance

See [library navigation](library-navigation.md) for icon, rename, drag/drop, and
parent-entry behavior and the manual acceptance checklist. Local tests exercise
folder mutation failure and reopen, cycle rejection, independent title actions,
parent navigation in an empty folder, and drop acceptance. App tests address icons
by semantic name and scope destructive checks to their own newly created notes.

On 23 October 2026, document/library/editor/repository local tests, all lint checks,
debug assembly, and all seven app tests passed on the TCL 9469X (Android 16),
including native note/folder drags into a folder and back through `..`. Manual
tablet drags and phone-emulator icon/label checks passed; a phone cold relaunch
retained hierarchy and names. Android Studio sync/build passed. CLI previews
remained unavailable because of a generated-resource resolution error; broader
large-text, dark-theme, stylus, and large-library checks remain unverified. See
[the verification record](library-navigation.md#verification-record--23-october-2026).

The compact creation-header revision also passed library tests/lint, debug
assembly, and all seven tablet app tests on 23 October 2026. Existing library
behavior tests verify the root information action and its absence inside folders;
the phone header was visually checked in the emulator.

## Compact editor toolbar and colors — first milestone

See [editor toolbar](editor-toolbar.md) for current implemented behavior. This
section records the first toolbar revision; the paper-settings revision is below.
Color-queue tests cover opaque conversion, bounded
unique recents, stable favorite order, and unpinning. Preference-store tests cover
restart persistence, corrupt-record feedback without automatic overwrite, and
failed-write retry. Editor tests cover hidden sliders, independent eraser modes,
custom color validation, pinning, outside-contact dismissal, repeated menu-button
toggle, and reachable wrapped controls at 360 dp with 1.5× text.

The real app-window test opens the pen popup, uses Back to dismiss it without
leaving the note, reopens it, and injects a stylus stroke. Revision 1 must become
durable from that same first contact, with the menu closed. The Ink device test
also verifies that a captured stroke retains the selected blue brush color.

On 23 October 2026, 59 local tests passed across contracts (2), library storage
(28), editor (9), and Ink (20). All 11 Ink device tests and all nine app tests
passed on the TCL 9469X (Android 16), including the existing library/navigation,
save/reopen, page undo, and app-window two-finger undo checks. Ink/app lint and
debug assembly passed; lint retains existing page-message plural-candidate and
Gradle-update advisory warnings. Tablet portrait/landscape and a phone API 37
emulator layout were checked visually. Original tablet rotation lock was restored.
All installs used `adb install -r` and direct instrumentation, preserving notes.
Large text has local layout coverage; manual physical-pen feel, dark-theme visual
review, and repeated Android Studio sync remain unverified for this milestone.
The color-preference file does not change the note snapshot schema. The later
paper-settings revision below introduces snapshot schema 3.

## Paper settings, tool icons, and palette limits — review revision

On 23 October 2026, 86 local tests passed: document (20), contracts (3), library
storage (30), editor (13), and Ink (20). App/Ink lint, debug assembly, and both
instrumentation APK assemblies passed. All 10 app-window tests and all 11 Ink
device tests passed on the TCL 9469X (Android 16), using in-place installs and
direct instrumentation to preserve existing notes.

Paper tests cover A5 landscape selection, custom millimeter dimensions and
invalid input, each of This page / Future pages / All pages, atomic undo, retained
ink when shrinking, and warning cancellation. The app-window test applies each
target, undoes an all-pages change, reopens the note, and verifies that a newly
added page still uses its saved preset. Storage tests verify schema-3 preset
round trips and schema-2 documents without a preset. Older builds that only
support schema 2 cannot reopen notes saved by this revision; see
[storage compatibility](storage-and-formats.md).

Tool tests verify stable toolbar positions when switching eraser mode and
independent eraser sizes. Palette tests cover four recent colors, twelve pinned
colors, unpinning at capacity, and loading older eight-recent profiles while
preserving existing pins. The complete paper dialog was visually checked on the
landscape tablet and phone API 37 emulator. Physical handwriting feel, dark-theme
visual review, and a fresh Android Studio sync were not repeated. To try it in
Android Studio, open the repository root, run `app`, open a note, and tap the paper preview
beside Add page; choose a format or Custom and one of the three apply buttons.

## Indexed eraser responsiveness — review milestone

The [eraser performance report](eraser-performance.md) records the generated
1,000/5,000-stroke fixture, Perfetto evidence, release-variant fixture command,
measurement semantics, and limits. The local checks now pass 91 tests: document
25, contracts 3, storage 30, editor 13, and Ink 20. App/Ink lint and debug assembly
pass, with the existing Gradle-version advisory. The production app-window suite
passes all 11 cases, including both erasers, atomic undo, and reopening. All 16
Ink device cases and the isolated performance case pass. Ink device coverage adds ordered consecutive gestures, stale/rejected worker results, and
hardware-rendered cut/restore pixels. Physical pen acceptance and fresh IDE sync
are still unverified; synthetic events do not establish them.

## Editor preview, long-press tools, and rename stability — review revision

On 23 October 2026 the relevant local suites passed 96 tests: document 25,
contracts 3, storage 30, editor 18, and Ink 20. App lint and debug/app-test assembly
passed. All 12 app-window tests passed on the landscape TCL 9469X (Android 16).
The test runner and Android CLI inspection service both need Android's exclusive
UI automation connection; stop `com.android.cli.interact.instrumentation` before
running instrumentation, and do not inspect that device concurrently.

New checks cover normal taps selecting without menus, long presses selecting and
opening settings with an accessible long-click action, repeated holds leaving the
menu open, whole-sheet style-tile taps, format expanded/collapsed state, exact
next-page descriptions with preset/inheritance changes, and unchanged button and
toolbar bounds. The existing 360 dp / 1.5× text test still verifies wrapped controls.
Window-level Back dismissal and first-contact stylus writing now use long presses.
The existing future-preset/app-added-page tests retain all three apply targets.

Baseline tablet inspection found the focused rename field shifting from y=240 to
y=276 after typing with the docked keyboard already visible (36 pixels). The new
window-level test keeps that field at y=200 for every typed sample, verifies the
IME is present, and retains the draft through activity recreation. Cursor edits,
nonblank validation, outside cancellation, and blank-space taps inside the dialog
have local tests. Tablet landscape and phone API 37 paper dialogs were visually
reviewed, including the landscape squared future-page preview. Notes were
preserved through in-place installs. Fresh IDE sync, physical pen comfort, and a
broader keyboard/device matrix were not repeated; this is not a claim that every
OEM keyboard has been tested.

## Two-finger undo acceptance

The local `TwoFingerUndoDetectorTest` covers staggered contacts, matching counts,
one undo per pair, movement, excess fingers, cancellation, holds, off-canvas
contacts, stylus contamination, timeouts, distant taps, and reset. Connected Ink
checks verify callback count and unchanged viewport alongside existing pan/zoom
checks. The app-window regression injects actual Android pointer events 120 ms
apart and verifies page undo through the editor callback. Three-finger contacts
on the TCL window are canceled by the system; the test verifies that the resulting
cancellation leaves the page unchanged before verifying two-finger undo.

The initial direct-to-view synthetic three-finger test bypassed the system routing
that caused the physical-device failure. It was insufficient acceptance evidence.
The new window-level test guards that missing integration boundary. Temporary
event-count diagnostics were removed; no note contents or coordinates are logged.
On 23 October 2026, the local Ink/editor suites, lint for both modules, debug
assembly, the connected Ink suite, and the targeted app-window regression passed
on the TCL 9469X running Android 16. The final build was installed in place without
clearing the library. Physical finger/palm comfort remains a manual acceptance check. Existing undo
command/session coverage applies to strokes, both erasers, and page changes.

## Palm rejection and calibration

`FingerContactFilterTest` covers a held excluded palm across repeated chords,
measured versus unknown palms, independent pen/touch devices with reused pointer
IDs, pointer index changes, per-pointer rejection, growing contacts, lifecycle
reset, global cancellation, and preserved MOVE history. Invalid or overlapping
measurements cannot create a size profile. The Ink device suite additionally
checks repeated undo/pinch/pan with a held contact, viewport rollback without
document undo, and eraser completion despite unrelated palm cancellation.

Run local regression checks with `./gradlew :engine:ink:testDebugUnitTest
:feature:editor:testDebugUnitTest`, then Ink/app lint and debug assembly. Device
tests must preserve the existing app installation: install updated APKs with
`adb install -r`, then run the instrumentation runner directly. Do not uninstall
or clear the main app to run tests against a tablet containing real notes.

The debug build includes a blank calibration activity, absent from release:

```sh
adb shell am start -n com.andyvale.notetaking/com.andyvale.notetaking.engine.ink.PalmCalibrationActivity
```

1. Keep the pen away. Choose **Record fingers** and place/lift the fingers normally
   used for gestures in the blank area, at least five contacts. Include light and
   firm contact and both orientations; completed measurements survive rotation.
2. Lift all contacts, choose **Record palms**, then rest/lift the palm naturally
   at least five times. Collect the same range of pressure/orientation. Do not
   label intentional fingers as palms. System-canceled palm contacts may supply
   measurements; palms dropped before delivery cannot.
3. Choose **Use measured profile**. Zero/missing sizes, fewer than five contacts
   of either class, or insufficient separation refuse saving. Calibration retains
   only bounded contact-size peaks and a device descriptor, never positions or
   note content. Profile preferences persist across restarts; reopening the editor
   loads them. **Clear profile** removes profiles without changing notes.
4. Return to a note and test a palm held down before, during, and after writing.
   Lift the pen, then perform repeated two-finger double-taps, pinch, and pan with
   fresh fingers while leaving the palm down. Also test with the pen entirely
   away. Confirm no unintended ink, erasing, undo, or viewport jumps. Compare
   ordinary fingers without the palm, including the largest/firmest finger contact.
5. Reject the profile if normal fingers stop working or palm movement navigates.
   Clear/recalibrate; do not weaken thresholds just to pass. Missing delivery or
   whole-stream system cancellation remains a device limitation to report.

Optional debug metadata logging (off by default) helps distinguish delivery from
recognition problems:

```sh
adb shell setprop log.tag.NoteTouch DEBUG
adb logcat -s NoteTouch:D '*:S'
# After the diagnostic session:
adb shell setprop log.tag.NoteTouch INFO
```

Use it only during blank-surface diagnostics. Logs contain action/index/flags,
elapsed time, pointer IDs/tool types, contact dimensions, and pressure; no
coordinates, document identities, content, or paths. MOVE output is rate limited.
Release builds do not emit this diagnostic metadata. These are diagnostic
measurements, not a latency benchmark or evidence of physical palm acceptance.

On 23 October 2026, 20 Ink and seven editor local tests passed, along with all
11 Ink instrumented tests and the targeted app-window undo regression on the
TCL 9469X (Android 16). Ink/app lint, debug assembly, and Ink release assembly
passed; Ink lint reported no issues. The release manifest has no calibration
activity. The debug calibration screen was checked visually on the tablet and
the app was updated in place. The firmware reported framework palm rejection
disabled and contact-size resolution zero; no input settings were changed.
No physical calibration profile or physical palm acceptance is claimed until
the user completes the procedure above. Android Studio sync was not repeated
for this change; no build dependency or module configuration changed.

## Regular eraser acceptance

Regression coverage includes sparse-stroke clipping, tap and swept erasing, misses,
complete deletion, repeated cuts, interpolated cut boundaries, replacement identity
validation, independent eraser positions, label/slider mode switching, undo, and
snapshot round trips. The Ink device suite includes a regular-eraser tap that splits
a sparse stroke and a canceled gesture that must not commit.

On 23 October 2026 the document, Ink, editor, and library local tests, all Android
lint checks, debug assembly, and the complete Ink connected suite passed on the
TCL 9469X running Android 16. Android Studio reported the root project READY, and its editor preview was rendered
and visually checked for the eraser icon and button layout. No manual physical pen
acceptance or fresh IDE sync was performed for this change.

For manual review, open the root project in Android Studio and run `app`. Write a
long stroke over grid paper, set stroke eraser to 20, switch using the eraser icon,
set regular eraser to 42, and toggle both ways to check independent positions.
Cross the stroke in regular mode, verify only the crossed region disappears, undo,
and reopen after saving to inspect the retained pieces. Test palm contact,
pressure-varying strokes, zoom, hardware eraser, and cancellation on the actual pen.

## Document and geometry invariants

Tool-size regression tests in `engine:ink` cover both endpoints, pen position 40
at 1.45 pt, eraser position 40 at 7.7 pt radius, invalid positions, and strictly
increasing size increments across all 100 steps. Run with
`./gradlew :engine:ink:testDebugUnitTest`. For manual acceptance, compare writing
and whole-stroke erasing at positions 0, 40, and 100 on the reference tablet,
and check fine adjustment below 40. Physical slider comfort remains a manual check.

On 23 October 2026, `:engine:ink:testDebugUnitTest`,
`:feature:editor:testDebugUnitTest`, lint for both modules, and
`:app:assembleDebug` passed for the nonlinear slider change. Relative documentation
file links and `git diff --check` passed. Android Studio sync, device launch, and
physical pen/eraser comfort were not rechecked for this change.

Test mixed page dimensions, page insertion/removal/order, ordered layers, element
identity, and asset references. A single `+` action creates exactly one page with
the defaults in [decisions.md](decisions.md). Imported dimensions remain intact.

Verify viewport/document transform inverses, zoom/pan, density changes, PDF crop
and rotation, selection bounds, and eraser intersections. Include tiny/large valid
coordinates and boundary cases. Reject non-finite or otherwise invalid geometry
at import boundaries before it reaches rendering.

Exercise command sequences: draw, select, move, resize, partially erase, delete,
undo, and redo. Undo must restore the intended content and ordering; copying must
allocate appropriate new identities. Visual stacking order must not be mistaken
for capture order. Generated sequences can test invariants across combinations,
using fixed recorded seeds to reproduce failures.

## Autosave, recovery, and migration

Use fault injection around writes, flush/commit boundaries, asset publication,
snapshot replacement, and acknowledgement. Test truncated recovery tails, corrupt
snapshots, disk-full conditions, canceled operations, slow storage, and exceptions.

Required assertions include:

- A revision shown as saved survives reopen under the documented durability
  contract; a failed or queued write is never shown as saved.
- Recovery returns a valid committed state without duplicated or reordered edits.
  A damaged newest snapshot does not destroy the previous recoverable one.
- No committed document refers to a missing unpublished asset. Orphan cleanup
  respects current documents, retained revisions, and active export snapshots.
- Save backlog remains bounded; failure feedback is actionable, and continued
  writing cannot silently accumulate unlimited unsafe edits.
- Rotation and navigation do not cancel the owner of a required save operation.
- Migration verifies a copy before replacement. Test old-format fixtures,
  interrupted migration, unsupported newer versions, and documented downgrade
  behavior without overwriting unreadable data.

Activity recreation is not process death. Include actual process termination and
restart tests at selected save stages, plus controlled storage-failure tests.
Process-kill tests alone also do not establish sudden-power-loss durability; the
commit protocol must define its storage guarantees. Measure the window of edits
that can still be pending, and never claim that an unfinished stroke was saved.

## Xournal++ and PDF compatibility

Use fixtures created in **Xournal++ 1.3.8**, not only files produced by our own
serializer. Record fixture provenance, version, relevant feature, and expected
behavior. Use synthetic or explicitly redistributable documents.

Include mixed page sizes, each paper background, multiple ordered layers,
fixed/variable-width strokes, pressure variation, highlighter overlap, image
placement/transparency, PDF backgrounds, rotated/cropped pages, and relative
attachments. Add unsupported elements/attributes, missing assets, malformed files,
and encrypted/password-protected inputs to verify honest handling.

For supported content, test both directions:

1. Desktop-authored project -> Android import/edit/export -> desktop reopen/edit.
2. Android-authored project -> desktop open/edit/save -> Android reimport.

Compare semantic structure and visually rendered output. Compressed-byte equality
is not a useful general round-trip requirement. Define geometry tolerances and
visual thresholds before accepting results, and review changes that affect them.
Repeat round trips to detect accumulating coordinate, width, or image degradation.
Untouched imported content deserves a distinct preservation check.

For complete exports, move the folder/ZIP to a new location and remove access to
all original assets. Open the notes in desktop Xournal++ and restore the project
into a fresh app library. Include duplicate names, Unicode names, nested folders,
shared assets, partial provider failures, and canceled exports. Verify accurate
completion/omission reports rather than only file existence.

For PDF output, inspect print-scale appearance, dimensions, page order, clipping,
rotation, transparency, and text/vector retention where promised. Existing links,
annotations, forms, and passwords need explicit support or rejection cases. A PDF
that opens successfully may still have lost searchable text or misaligned ink.

Maintain the feature matrix required by [storage-and-formats.md](storage-and-formats.md).
Passing our own parser is not proof of desktop compatibility. Update the fixed
desktop baseline deliberately and rerun affected fixtures when its version changes.

## Import and access-boundary tests

Test archive traversal, absolute paths, unsafe links, duplicate/ambiguous entries,
XML external entities, excessive compression, huge dimensions, invalid numbers,
truncated streams, missing dependencies, and unsupported schema versions. Verify
size/work limits before large allocation, bounded cleanup, cancellation, and an
unchanged existing library after rejected imports. Add bounded fuzzing of codecs
once their deterministic tests and resource limits exist.

Exercise forged/reused intents, inaccessible/revoked URIs, provider crashes,
non-seekable sources, and denied grants. Verify exported components and narrowly
scoped sharing grants using a separate test caller where needed. Demonstrate that
imports cannot read arbitrary private paths or trigger automatic network fetches.

Check logging, backup rules, temporary files, and PDF worker isolation against
[security.md](security.md). Normal same-UID process separation must not be reported
as a security sandbox. Run resource exhaustion tests in controlled test environments.

## UI, accessibility, and physical input

At this stage, verify that the simple UI makes features usable and exposes their
states clearly. Panel/widget placement is provisional; visual checks protect
readability and interaction without treating the initial layout as a final design.

Behavior tests cover course/folder/document operations, tool selection, undo/redo,
page addition, missing assets, save errors, import/export progress, cancellation,
and restoration. Prefer accessible semantic selectors. Verify Back/navigation and
external entry points using the applicable
[Navigation 3](../.agents/skills/navigation/navigation-3/SKILL.md) and
[navigation-event](../.agents/skills/navigation/navigation-event/SKILL.md) skills.

Use the [adaptive](../.agents/skills/jetpack-compose/adaptive/SKILL.md) and
[edge-to-edge](../.agents/skills/system/edge-to-edge/SKILL.md) skills for layout
checks. Start screenshot coverage with the testing skill's width/height matrix:
400, 610, and 900 dp widths crossed with 400, 500, and 1000 dp heights. Include
supported themes, 1.5 font scale, loading/error states, tool selection, and empty
library states. Verify labels, contrast, touch targets, and keyboard/system-bar
overlap. Dark UI must not change exported paper colors.

Review screenshot differences visually; never regenerate all references simply to
turn a failed test green. Screenshots complement behavior checks rather than
proving interaction or pen responsiveness.

On the **TCL NXTPAPER 11 Plus and its actual pen**, verify:

- Stylus-only default: finger contact does not draw; intentional pan/zoom works.
- Palm-before-pen, palm-during-pen, lift/recontact, multiple fingers, and cancellation
  neither create stray ink nor unexpectedly move the page.
- Pressure, reported buttons/eraser modes, rapid strokes, tiny marks, slow curves,
  and the live-to-committed stroke handoff behave consistently.
- Drawing after zoom/rotation and over cropped PDFs stays aligned, including
  subsequent selection, erasing, export, and reopen.
- Rotation, resize, multi-window, app switching, and device lock handle active
  input and completed edits according to the lifecycle contract.

Record installed OS/firmware, pen, app build, display mode, and results. Emulator
pointer injection is useful for event handling but cannot certify hardware palm
rejection or perceived pen latency.

## Performance verification

Profile release-like builds with representative short and long notes, dense ink,
image-heavy pages, and large PDFs. Record fixture sizes, strokes/pages/assets,
device state, and repeatable workloads. Establish budgets from those measurements
before making responsiveness or document-size promises.

Measure startup/open time, frame timing while writing/panning, memory/cache growth,
save lag, export duration, and behavior under concurrent PDF rendering or indexing.
Use Macrobenchmark/profiling where applicable; measure physical pen-to-visible-ink
latency separately. Display refresh rate and frame duration are not substitutes
for that measurement. A new slowdown should lead to a focused trace and comparison,
not broad speculative optimization.

## Later search and vault acceptance

Recognition tests use representative ground truth and report query-level recall,
irrelevant matches, and correct page/region navigation. Separate native ink,
imported ink, PDF text, scans/photos, and math results. Cover missing models,
cancellation, edited/deleted content, stale completions, and rebuilding an index.
Recognition failure must not affect editing or exported source fidelity.

Vault tests cover credential/biometric availability, wrong/canceled authentication,
key invalidation, ciphertext tampering, lock during queued saves, recognition and
export, and unlock-session changes. Verify that locked content cannot appear in
search, previews, ordinary caches, processing temporary files, logs, or platform
backups. Deliberately prepared decrypted exports follow their separate authorized
handoff and cleanup policy; a source lock cannot recall an already exported copy.
Test destination selection before unlock, interrupted export cleanup, and explicit
omission reporting. Authentication UI tests alone do not verify encryption.

## Execution and completion evidence

Documentation-only changes still require relative-link/anchor checks, agreement
across guides, and whitespace checks. Include newly created files in whitespace
review because `git diff --check` alone does not inspect untracked files.

### Foundation commands and reports

Use a JDK 17 or newer Gradle runtime. The verified machine used Android Studio's
bundled JBR 25 and the Gradle Wrapper from the repository root.

| Purpose | Command | Output/report |
| --- | --- | --- |
| Local JVM/JUnit/Robolectric tests | `./gradlew test testDebugUnitTest` | Per-module `build/reports/tests/` directories |
| Android lint | `./gradlew lintDebug` | `app/build/reports/lint-results-debug.html` |
| Debug APK | `./gradlew assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` |
| JVM test coverage | `./gradlew jacocoDebugTestReport` | `app/build/reports/jacoco/jacocoDebugTestReport/html/index.html` |
| Device/emulator tests | `./gradlew connectedDebugAndroidTest` | `app/build/reports/androidTests/connected/debug/index.html` |

On 21 October 2026 all five tasks passed; the local tests, lint, and assembly were
run together in one Gradle invocation. The complete connected suite passed on the
local API 37 emulator and the TCL 9469X running Android 16. It covers Hilt-backed
launch, nested-folder navigation and system Back, activity recreation, real
private-file and hierarchy-index persistence, and synthetic finger, stylus, and
eraser input. Android Studio 2026.2.1 reported the root Gradle project ready and
rendered the updated library Compose preview. The assembled APK was installed and
launched on the emulator; accessibility-tree and visual inspection covered nested
folder creation, title editing, moving a note, count-based non-empty deletion,
recursive cleanup, and persistence after a cold relaunch.

No screenshot-validation or benchmark task exists yet. Connected automation ran
on the physical TCL NXTPAPER 11 Plus, but no manual physical-device launch or pen
acceptance was performed in this milestone. Stylus pressure, palm rejection,
side-button behavior, latency, and exact firmware details remain unverified. There
is no CI pipeline yet.

Once implemented, the normal change gate is the relevant local tests, lint/build
checks, and affected integration checks. Run physical input acceptance for input
changes and releases; desktop round trips for format changes; recovery/migration
tests for persistence changes. Longer fuzzing, large-library, and device matrices
can run on a scheduled validation path. Broaden testing when failures or changed
boundaries justify it.

The first usable release must demonstrate five complete journeys:

1. Create a course/note, write, add pages, edit/undo, close, and reopen with content
   intact and saved-state feedback matching actual durability.
2. Import a PDF and image, remove original access, and continue annotating reliably.
3. Export an editable course, move it, edit it in baseline Xournal++, and reimport
   without silently losing supported content or dependencies.
4. Export a document PDF and verify appearance and the documented fidelity limits.
5. Recover after an interrupted save and restore a complete export into a fresh
   library; failures must preserve recoverable data and report what happened.

For each change, report exactly which checks ran, their outcomes, and material
gaps. Record desktop/manual acceptance separately from automated test results.
Keep each meaningful commit's relevant tests and documentation together, following
the [commit rules](../AGENTS.md#git-and-reversible-changes).

## References

- [Android testing strategies](https://developer.android.com/training/testing/fundamentals/strategies)
- [Hilt testing](https://developer.android.com/training/dependency-injection/hilt-testing)
- [Compose testing](https://developer.android.com/develop/ui/compose/testing)
- [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview)
- [Xournal++ reference release](https://github.com/xournalpp/xournalpp/releases/tag/v1.3.8)

## Canvas containment and palm-aware menus — 24 October 2026

The relevant local suites pass 103 tests: document 26, contracts 3, storage 31,
editor 19, and Ink 24. App lint, debug assembly, and both instrumentation APK
assemblies pass. All 14 app-window tests and all 16 native Ink device tests pass
on the TCL 9469X (Android 16), using in-place installation without clearing notes.

Coverage verifies All pages updates both existing pages and the future preset,
including already-matching pages with a differing preset. Repository tests verify
one durable undo entry restores both and the edit can be reapplied; app-window
tests verify preview, undo, reopening, and the format of the page actually added.
That earlier revision had no Redo API/control; the 25 October visible-history
milestone below supersedes this limitation.
Schema 3 and the existing snapshot compatibility policy remain unchanged.

The canvas regression injects repeated pinch zoom, confirms visible enlargement,
pans in all four directions, and compares toolbar pixels exactly against the
pre-gesture image. Live stylus input adjacent to the top canvas edge also leaves
those pixels unchanged. Toolbar controls remain clickable afterward. Existing
native tests cover portrait/landscape transform sizes, hover, both erasers,
cancellation, and hardware-rendered previews; existing narrow-window/large-text
local coverage remains passing.

Menu tests verify held and canceled canvas contacts keep the popup open, valid
single-finger taps dismiss only on release, and blank toolbar space follows the
same hold/tap rule. Filter tests cover palms held through pen use, fresh fingers
with an excluded palm still down, measured palms, growing contact sizes, pointer
reordering, multi-finger chords, cancellation, and consumed toolbar contacts.
The existing real-window first-contact pen test still verifies durable writing
through menu dismissal; undo, zoom, and pan retain their existing device coverage.

To try it, run `app` from Android Studio, open a note, and apply a paper selection
to All pages; the next-page preview and newly added pages should match. Long-press
a tool, rest a palm without lifting, and verify the menu remains open. A short
finger tap outside closes it on release; pen contact closes it and writes
immediately. Zoom/pan toward every canvas edge while checking toolbar visibility.

No measured palm profile was installed, and no universal size/pressure threshold
was added. A brief uncalibrated palm tap can still look like a valid finger tap.
Physical palm/pen comfort, fresh Android Studio sync, actual device rotation, and
a fresh phone-emulator visual pass remain unverified for this revision. The final
installed landscape editor was visually checked on a blank test canvas. Preserve
the [physical calibration acceptance gate](#palm-rejection-and-calibration).

## Library selection and deletion — 24 October 2026

The local suite covers long-press selection before release, cancellation before
recognition, movement before
long-press timeout, tap deselection through icons/titles/circles, inclusive ranges
in both directions, preserving earlier selections, canceled-swipe rollback,
edge scrolling in a 400 × 500 dp window, and zero-selection deletion being disabled.
ViewModel tests cover folder-only scope, missing-item pruning, leaving/canceling,
confirmation cancellation, failure retention, and successful selection clearing.

Repository tests cover mixed roots with nested contents, unrelated survivors,
exact confirmation closure, changed-contents reconfirmation, wrong-directory and
missing identities, all-or-nothing index-write failure, cleanup warnings and
retry, reopening, closed sessions, and delayed save-notification races. The
save-notification regression was verified to fail without the placement guard;
with the guard, deleted notes cannot reappear after tombstones are cleaned up.

App-window scenarios use unique synthetic workspace folders. They verify hold
then release, tap toggling, shrinking swipe ranges, Back clearing without leaving,
parent navigation clearing selection, nested deletion counts, cancel/reconfirm,
and durable deletion after activity recreation/reopening. Native drag checks now
move slightly beyond touch slop after the hold before traveling to the destination,
matching the new move-versus-select distinction. Tests scroll to their own items
instead of assuming every item fits in the current viewport. No user's notes are
deleted to make fixtures fit.

To review in Android Studio, run `app`, open a folder containing test notes and
folders, and hold an icon until selection appears before lifting. Tap others, deselect one, sweep forward and
back across rows, then drag a selection swipe near an edge to reach more items.
Cancel or Back should clear selection. Hold-and-drag outside selection still
moves an item into folders or onto `..`. Delete a synthetic selection only after
checking the contents count; cancel first to verify the selection is retained.

Physical finger/pen comfort, TalkBack exploration, an actual device rotation
matrix, dark-theme review, and a fresh Android Studio sync remain manual checks.
Bulk deletion has no Undo; use synthetic data for destructive acceptance checks.

Verification: 127 local tests passed (document 26, contracts 3, storage 35,
library 20, editor 19, Ink 24), along with app lint, debug assembly, and app-test
assembly. All 16 app-window tests passed on the TCL 9469X Android 16 using the
final production build and crowded-library-safe fixtures. Selection controls were
visually reviewed on that landscape tablet and the API 37 phone emulator. The
phone emulator was stopped after review; the updated app remains on the tablet.

### Selection review revision

A recognized long press now selects while the initiating finger is still down;
release does not toggle it again. That recognizer survives the selection-state
change, and screen-space movement prevents header reflow from starting a drag.
Continuing the initiating hold beyond touch slop still starts a single-item move;
new contacts in selection mode toggle or select ranges as before.

Select all appears beside Cancel and selects every direct item in the current
directory, including offscreen notes/folders, excluding `..` and descendants.
Items remain individually deselectable afterward. The toolbar wraps its action
group below the count on narrow screens. Local tests use an actual 400 dp
Robolectric viewport rather than drawing a wider layout outside the default
320 dp test window.

This review revision passed 129 local tests (including 22 library tests), app lint,
debug assembly, and three focused tablet app-window regressions: selection before
finger lift with Select all/deselection, native hold-and-drag moves, and mixed
nested-content deletion. The phone API 37 selection header was visually reviewed
with Select all adjacent to Cancel on the wrapped action row. Physical comfort,
TalkBack, and actual rotation remain manual acceptance checks.

## Lasso milestone 1 — 24 October 2026

Implemented for review: whole-stroke Rectangle/Freehand selection with Inclusive/
Exclusive semantics, topmost Inclusive tap hits, enlarged selection/grab bounds,
pen or eligible-finger movement, and immediate atomic deletion across layers.
Clipboard/recoloring and scale/rotate/mirror remain the next separate milestones.

Verified checks:

- 140 local tests passed: document 33, contracts 3, storage 37, library 22,
  editor 21, Ink 24. New tests cover even–odd/concave/boundary geometry,
  cross-layer atomic edits, stale sources, movement metadata/off-page reopening,
  separate durable Undo entries, selection pruning, lasso settings, fixed toolbar
  placement, and narrow layouts with large text.
- App/Ink/editor lint, debug app assembly, app-test assembly, and native-test
  assembly passed. Existing lint warnings remain; there were no lint errors.
- Eight native lasso tests passed on the TCL 9469X Android 16: topmost overlapping
  strokes, Exclusive tap no-op, multi-layer deletion, minimum box size, pen/finger
  movement, off-page controls, real pressure-ink overlap outside the sample center,
  second-finger viewport handoff, late/whole-stream cancellation, canceled palm
  during a pen lasso, rejected moves, same-contact outside writing, page changes,
  batched freehand loops, frozen per-contact settings, palm-safe menu dismissal,
  and refreshing selection bounds after Undo publication. The 16 existing native
  input/eraser regressions also passed in the combined input run.
- All 17 main-app window tests passed, including the new synthetic-note lasso
  workflow: select without revision changes, preserve through tool/paper menus,
  move, delete via the accessible control, Undo twice, and reopen/reselect saved ink.
  Reopened canvas coordinates are read after window settling rather than reusing
  pre-navigation coordinates.
- The actual landscape tablet selection box and wrapped API 37 phone toolbar/menu
  were visually reviewed. The phone emulator was stopped afterward. In-place
  installation retained existing app data; tests only edited synthetic notes.

### Crowded-page measurements

Measured on the TCL 9469X against the release Ink library using
`-PinkTestBuildType=release :engine:ink:assembleReleaseAndroidTest`, followed by
in-place installation of `ink-release-androidTest.apk` and the
`LassoPerformanceTest` instrumentation class. This is a release-library fixture,
not a benchmark of the full release app or storage I/O. The fixture reuses the
eraser page's 128 samples per stroke and fixed 40-column placement. The query
covers document points (15,15)–(85,45), selecting 25 strokes. A separate case uses
one 16,000-sample stroke extending outside the page. Each fixture records 12
selections and 12 alternating 24 dp moves; warm selection excludes the first run.

| Fixture | First selection | Warm selection p95 | Live move preview p95 | Final move publication p95 | Input dispatch p95 / max |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1,000 strokes, 25 selected | 53.5 ms | 30.8 ms | 32.1 ms | 50.2 ms | 0.82 / 1.23 ms |
| 5,000 strokes, 25 selected | 211.0 ms | 28.7 ms | 32.5 ms | 74.0 ms | 1.76 / 3.67 ms |
| One 16,000-sample stroke | 46.0 ms | 33.1 ms | 17.8 ms | 84.1 ms | 0.36 / 2.22 ms |

Feedback ends at the submitted frame callback, not photon presentation. Final move
publication includes background replacement meshing and native fixture page
publication; it excludes repository persistence. Live previews reuse meshes.
The worker asserts it is off the main looper before geometry work. View/Canvas
operations remain on the UI thread. These small synthetic samples do not prove
an all-page-selection latency bound or physical input latency. Initial SDK stroke
loading/render preparation remains the existing path; cold selection can wait for
page geometry warming (notably the 5,000-stroke first selection above).

To review in Android Studio, run `app`, draw several synthetic strokes, tap Lasso,
then long-press its icon to switch shape and inclusion. Draw a selection, drag
from padded grab space with the pen and one finger, cancel a finger move by
adding a second finger, and check pan/zoom. Delete and Undo. Move a selection off
paper, retrieve it using the docked grab pad, open/close tool and paper settings,
and navigate pages. Inclusive taps should choose the topmost stroke; Exclusive
taps should leave no selection. Test real palm-before-pen, palm-during-pen,
landscape/portrait rotation, pressure strokes, and small selections physically.

No measured palm profile was installed. Physical palm rejection and pen/finger
comfort, TalkBack exploration, actual rotation/dark-theme matrices, and a fresh
Android Studio sync remain manual checks. No clipboard, insertion, recoloring,
scale, rotation, or mirror completion is claimed for milestone 1.

## Lasso milestone 2 — 24 October 2026

Implemented for review: immutable private Copy/Cut/Paste across notes/pages,
Duplicate with fresh identities and retained source layers, and contextual stroke
recoloring without changing pen preferences. Scaling/rotation/mirroring remain the
separate third milestone. Milestone 1 was approved and committed as `95801d9`.

Validation completed:

- 149 local tests passed: document 35, contracts 3, storage 38, library 22,
  editor 23, Ink 28. New cases cover atomic insertion, stale/missing targets,
  unique identities/fresh capture order, immutable snapshot ownership, pen-only
  hold timing/movement/cancellation, mixed-color UI, queued color requests,
  preference/recent-queue preservation, Undo, and reopening ordinary copied/color
  stroke records without a format migration.
- All 30 native input tests passed on the TCL 9469X Android 16: six clipboard
  scenarios, eight lasso scenarios, and 16 existing palm/undo/pan/zoom/eraser cases.
  Clipboard checks cover Copy without edits, duplicate independence/layers/new
  selection, Cut rejection preserving the prior clipboard, Cut/Undo, clipboard
  use across views/notes/pages, rendered-center Paste, no extra layers or stray
  ink, off-page Paste and docked controls, canceled/moving holds, eraser exclusion,
  metadata/order-preserving recolor, window transitions, and successive colors.
- All 18 app-window tests passed. The new test uses the actual selection icons,
  custom-color dialog and keyboard, saved revisions, Cut/Undo, navigation to a
  second note, stationary Pen hold/Paste with no dot, and reopening/reselecting
  mixed original/copied colors. It reads the preferences contract to verify pen
  color/favorites/recents stay exactly unchanged. The same workflow passed on the
  API 37 phone emulator. Tests wait for selected-tool state before injecting pen
  input; injecting before the Compose/native update can exercise the prior tool.
- App/Ink/editor lint, debug app assembly, app-test assembly, native-test assembly,
  and the release-library performance-fixture build passed. There were no lint
  errors. Existing warnings remain. In-place installs retained existing app data.
- Phone and landscape-tablet selection controls and contextual mixed-color menus
  were visually reviewed using synthetic-note images. Duplicate has a green plus
  badge to distinguish it from Copy. The Paste prompt was checked on the phone.

### Clipboard performance fixture

`ClipboardPerformanceTest`, built with
`-PinkTestBuildType=release :engine:ink:assembleReleaseAndroidTest`, measured the
same 128-sample, 40-column crowded-page arrangement used for eraser/lasso checks.
It selects 25 strokes, then repeats Copy, Duplicate, recolor, and Cut ten times.
Originals are reselected each cycle; Cut removes the new copies so page size does
not continually grow. Output contains counts/timings only, never note contents.

| Page | Copy dispatch p95 | Duplicate frame p95 | Recolor frame p95 | Edit dispatch p95 / max |
| --- | ---: | ---: | ---: | ---: |
| 1,000 strokes, 25 selected | 2.7 ms | 45.3 ms | 38.7 ms | 6.6 / 9.4 ms |
| 5,000 strokes, 25 selected | 5.1 ms | 90.8 ms | 73.8 ms | 39.6 / 48.5 ms |

Frame feedback includes worker meshing and native fixture command/page publication,
ending at the frame-submission callback. It excludes durable repository I/O and
actual display presentation. Edit dispatch includes the fixture's synchronous
Cut command/publication; Copy freezes selected sample-list ownership on the UI
thread, while replacement/insertion meshing stays on the ordered worker. These
small synthetic samples do not establish whole-page copying or physical input
latency. The 5,000-stroke results remain a measured limit, not a universal target.

To review in Android Studio, run `app` and draw synthetic strokes in two colors.
Select a group, Copy, Duplicate, and verify only the copies are selected. Open
Pen settings, choose a custom color, and check the originals and saved pen color
stay unchanged. Cut, Undo, and paste into another page/note by holding the pen
still, lifting, then activating Paste. Test outside-paper placement and retrieve
it with docked controls. Delete and Undo, reopen, and check colors/order/metadata.
Copy creates no revision; each accepted edit creates exactly one Undo entry.

Physical palm rejection, pen-hold/drag comfort, TalkBack exploration, real rotation
and dark-theme matrices, and a fresh Android Studio sync remain manual acceptance
checks. No measured palm profile or universal size threshold was introduced.
Clipboard memory is lost when the process terminates; Android's system clipboard
is never accessed. Transform controls are not part of milestone 2.

## Lasso milestone 3 — 24 October 2026

The evidence in this section records the initial center-based version. The fixed-anchor
review revision below supersedes its resize behavior and gives the current results.

Milestone 2 was approved and committed as `3be12ee`. Implemented for review:
proportional corner scaling including thickness, continuous rotation, horizontal/
vertical mirrors, and a thin dotted outline with four small corner dots. Dots
retain 48 dp targets; the enlarged interaction bounds do not change ink pivots.

Validation:

- 155 local tests passed: document 39, contracts 3, storage 39, library 22,
  editor 23, Ink 29. New tests protect centered scaling/rotation, independent
  reversible mirrors, all sample metadata, brush width/epsilon, atomic command
  and stale-source rejection, off-page persistence/reopening, and separated
  control/grab targets in 180, 240, 288, and 600 dp canvas widths. Narrow wrapped
  layouts expand vertically to preserve a completely clear 48 dp central grab.
- Tablet native checks cover actual-center scaling and rotation, repeated edits
  and one-step Undo, 450-degree rotation across angle boundaries, rejected mirror
  rollback, canceled scale, eligible-finger interruption, docked targets, and
  unchanged palm/undo/pan/zoom/eraser behavior. A 2,000-sample pressure-stroke
  check compares transformed cached-mesh outline bounds with worker-prepared
  replacement geometry at 0.25×/3× scale, rotation, and each mirror, allowing
  tessellation differences within three brush epsilons. Source metadata is
  compared independently. All 36 native cases passed on the TCL tablet; all
  20 lasso/clipboard cases also passed on the API 37 phone emulator.
- All 19 app-window tests passed on the TCL 9469X Android 16. The new journey
  enlarges, rotates, mirrors both axes, Undoes, repeats an edit, navigates away,
  reopens the durable note, and reselects its transformed ink. The same journey
  passed on the API 37 phone emulator. Existing toolbar, clipping, rename, paper,
  eraser, library, and clipboard app-window checks also passed on the tablet.
- App/Ink/editor lint and debug app/test assembly passed; no lint errors.
  Release-library performance-fixture assembly passed. Tablet and phone synthetic
  note images were visually reviewed with the final small corner dots and thin
  dotted outline. App installs retained existing note data.

### Transformation performance fixture

`TransformPerformanceTest`, compiled with
`-PinkTestBuildType=release :engine:ink:assembleReleaseAndroidTest`, uses the same
40-column, 128-sample crowded-page layout as earlier fixtures. It selects 25
strokes and repeats corner scale, continuous rotation and mirror ten times each.
Scale alternates enlargement/reduction so the group does not continually grow.
Preview and completed-edit measurements end at a submitted-frame callback.

| Page | Preview frame p95 | Completed edit frame p95 | Input dispatch p95 / max |
| --- | ---: | ---: | ---: |
| 1,000 strokes, 25 selected | 26.3 ms | 44.0 ms | 1.9 / 2.2 ms |
| 5,000 strokes, 25 selected | 34.7 ms | 84.2 ms | 6.1 / 27.4 ms |

Previews reuse cached meshes; replacement meshing runs on the ordered worker,
which asserts it is off the main thread. Completion includes native fixture
command/page publication but excludes durable repository I/O and actual display
presentation. These are synthetic small-group measurements, not a bound for
transforming an entire page or a physical input-to-photon measurement.

To try in Android Studio, run `app`, draw thin and pressure-varying strokes,
select a group with Lasso and drag each corner dot inward/outward. Check thickness
scales with the group, while its actual center stays fixed even for a tiny dot.
Drag the rotation control around the center across several turns, then mirror
each axis. Undo each operation individually. Move the group off-page and retrieve
it using docked controls; open tool/paper settings and confirm selection survives.
Reopen the note and check stroke positions, thickness, colors, layers and order.

Physical pen/finger/palm comfort, TalkBack exploration, actual device rotation/
dark-theme matrices, a fresh Android Studio sync, and whole-page transformation
latency remain manual/unmeasured acceptance checks. No measured palm profile,
universal palm threshold, stored-format migration, or dependency upgrade was added.

## Fixed-anchor resize review — 24 October 2026

The user selected fixed opposite anchors, unchanged pen thickness on side resize,
a live frame that can shrink/grow, natural crossing flips, and bottom actions in
Duplicate → Copy → Cut → Delete order. Corner resizing retains aspect ratio and
scales brush thickness. Side resizing changes one path-coordinate axis and
preserves brush size/epsilon. No saved-format change is needed.

Validation completed:

- 161 local tests passed: document 40, contracts 3, storage 40, library 22,
  editor 23, Ink 33. Added cases protect all four opposite-corner anchors, all
  four side anchors, negative factors after crossing, preserved grab offsets,
  finite geometry at zero crossing, original side thickness/metadata, reopened
  stretched/reflected paths, exposed sides, and Duplicate/Copy/Cut/Delete order.
- All 39 native tests passed on the TCL 9469X Android 16. New cases verify fixed
  anchors, live frame dimensions before and after publication, proportional corner
  crossing, one-axis side crossing, actual SDK preview inputs/unchanged brush,
  one-step Undo, canceled mesh previews, and page-change invalidation. Existing
  clipboard, palm, undo, viewport, eraser, and first-contact writing cases passed.
  The outside-writing test now taps clear of the newly external rotation control.
  All 23 lasso/clipboard native cases also passed on the API 37 phone; crossing
  checks distinguish the complete off-screen outline from docked handle targets.
- App/Ink lint, local tests and debug app/app-test/native-test assembly passed;
  no lint errors. The release-library performance-fixture build also passed.
  All 19 tablet app-window tests passed, including saved anchored corner/side
  edits, Undo, and reopening. The same focused journey passed on the API 37
  phone after a cold restart; its first emulator run ended in an emulator crash,
  not an app assertion. Synthetic-note phone/tablet controls were visually checked.
  An unnecessary central grab marker from sub-pixel rounding was corrected and
  the focused tablet journey was repeated with the final frame rendering.

### Anchored-resize performance

The release-library `TransformPerformanceTest` uses the previous crowded fixture
(40 columns, 128 samples/stroke, 25 selected). It repeats fixed-corner scale,
rotation, mirror, width stretch and height stretch ten times each, alternating
resize ratios. Side feedback is measured from MOVE until an actual worker-built
ink preview is submitted in a frame, rather than merely measuring the faster
box update. Requests have one in-flight worker job and at most one latest pending
position. No mesh generation runs on the input thread.

| Page | Cached preview frame p95 | Side ink preview frame p95 | Completed edit frame p95 | Dispatch p95 / max |
| --- | ---: | ---: | ---: | ---: |
| 1,000 strokes, 25 selected | 37.5 ms | 54.8 ms | 44.7 ms | 2.6 / 3.3 ms |
| 5,000 strokes, 25 selected | 38.0 ms | 67.2 ms | 80.7 ms | 5.1 / 23.0 ms |

These timings include fixture command/page publication, exclude durable I/O and
actual display presentation, and do not bound whole-page transformations. Side
ink feedback can trail the immediate box feedback while replacement geometry is
prepared; the chosen unchanged-thickness policy prevents an inaccurate stretched
nib preview. Physical pen/palm comfort and larger selections remain unverified.

Manual review: drag each corner and each exposed side, beginning slightly away
from a dot center within its target. Verify the opposite anchor stays still,
the frame follows, and passing through the fixed anchor flips the appropriate
axes. Check that side stretching does not thicken ink, while corner scaling does.
Undo each edit, cancel a contact, interrupt with a second finger, move off-page,
then reopen. The action group belongs below the frame and Delete follows Cut.
At extreme reductions, controls retain separate interaction space; a docked grab
pad is available. Test TalkBack and real palm/pen use on the tablet. Fresh Android
Studio sync and actual rotation/dark-theme matrices remain manual checks.

## PDF milestone 1 proof — 24 October 2026

[The detailed PDF review](pdf-backend.md) records exact scope, dependency provenance,
limits, reproduction commands, timings and remaining gates. Ten deterministic
invented PDFs and independent geometry/text/hash expectations are checked in under
[testing/pdf](../testing/pdf/README.md), with a licensed embedded font. Two generator
runs were identical; the independent source-fixture verifier passed all ten inputs.

`PdfBackendDeviceTest` passed four tests on the TCL API 36 tablet and four on a
separate API 33 ARM64 phone emulator. Each device produced eight backend exports
covering 18 pages; independent pypdf and Poppler checks passed text/content-stream,
page/crop/rotation/UserUnit, Square-annotation, vector-ink, unaffected-pixel and
repeated-export checks. Both actual app-window previews were visually reviewed;
the screenshot assertion rejects blank launch frames. Original hashes remained
unchanged. Whole-repository local tests (164), lint and debug assembly passed.

The proof's ARM64/x86-64 PDFium binaries and all four bridge binaries have 16 KB
ELF alignment; the APK passes 16 KB zip alignment. Original 32-bit PDFium binaries
remain 4 KB aligned. API 33/TCL runtime checks cover ARM64 only; real 16 KB kernel,
other runtime ABIs and a fresh Android Studio sync remain unverified.

Measured p95 worker/whole-request milliseconds on TCL: inspect 30/283, text 69/313,
render 174/473, export 83/378. On API 33: 3/127, 11/141, 46/180, 19/144. These are
small cold-request fixture measurements, not sustained frame or pen latency.

The actual app import → annotate/erase/transform → export → reopen/reimport flow,
managed source ownership, mixed paper pages, Copy interaction, durable snapshots,
source-access removal, storage failures, worker crashes and cancellation recovery
remain acceptance work for milestones 2–4. Test original-annotation overlap and
all admitted static annotation types before claiming export fidelity. Physical
palm/stylus acceptance remains separate. Never report a backend fixture export
as the finished user import/export workflow.

## PDF app integration — 24 October 2026

The visible PDF workflow now runs in the main app, using synthetic checked-in
fixtures and private on-device workers. See [feature behavior, evidence and
limits](pdf-backend.md) and [reproducible fixtures/verifiers](../testing/pdf/README.md).

Local regressions cover fixed PDF backgrounds, bulk paper settings/future preset,
exact geometry in schema 4, schema 3 reads alongside existing 1/2 cases, unpublished
staging/recovery, PDF word/range Copy, cancellation restoration, tool changes,
textless feedback and highlight transforms with native graphics. The existing
model/editor/library/Ink suite remains part of the review.

`PdfWorkflowTest` uses real private storage/assets, isolated native workers and
app-owned MediaStore test files. It imports, removes source access, writes/erases/
undoes/transforms ink, adds paper, deletes/undoes a page, exports twice and reimports.
It verifies Unicode/scalar extraction, source hashes, dimensions, visible Text and
Export controls, paper-only output, encrypted refusal, cancellation before
publication and missing-asset failure. Only its own notes/provider files are deleted.
Run it through direct replacement installs and instrumentation as documented in
the PDF guide; do not uninstall the main app or run a destructive main-app harness.

Four native tests passed on TCL/API 36 and ARM64 API 33, including rotated/cropped
annotation overlap. Independent pypdf/Poppler verification passed ten exports/28
pages per device, preserving source text/content, static annotations, geometry,
unaffected pixels and repeated-export identity. The six-page mixed app output
also passed independent text/geometry/vector and pixel checks. The TCL window
was exercised with actual import/destination pickers, a selected word and explicit
Copy; Android's clipboard preview showed “Selectable”. A screenshot exposed a
View.matrix shadowing bug in highlight drawing, now fixed and regression-tested.

Remaining acceptance: broader static annotation subtypes, adversarial worker-death
and mid-write provider failures, actual 16 KB-kernel execution, non-ARM64 runtime,
fresh IDE sync, sustained crowded-editor latency, and physical palm/stylus comfort.
Synthetic events and successful export do not establish those properties.

Final integration verification: **173 local tests passed**, with no failures or
skips; repository `lintDebug`, debug app/test assembly and 16 KB APK zip alignment
passed. Three app workflow tests passed on each of TCL/API 36 and ARM64/API 33;
the four native tests passed on both. Native-graphics tests also protect pen/palm
pointer reordering, canceled palm lifts, two-finger handoff and combining-mark/
supplementary-character clipboard content. Phone and tablet editor screenshots
were visually reviewed, along with a Poppler rendering of the annotated export.
No fresh Android Studio sync or physical pen/palm review was performed.

## PDF export mode regression — 24 October 2026

The Files by Google report exposed a gap: prior comparisons enabled annotation
rendering and thus accepted a page-wide Stamp invisible in annotation-omitting
viewers. The new independent check fails on that previous output. Viewing/printing
now compares identically with annotations enabled/disabled, while the annotation
variant preserves original annotations plus one handwriting group per ink page.
Both variants render identically with annotations enabled on the synthetic suite.

174 local tests passed, including export-menu mode dispatch and the import/create
icon action order. Repository lint, app/test assembly and all four native ABI
builds passed. Four native tests and three app workflow tests passed on both
TCL/API 36 and ARM64/API 33. Independent checks passed 15 native outputs/42 pages
per device, plus mixed app outputs with handwriting on both PDF and paper pages.
The original text, page geometry, vectors and source hashes are preserved;
repeated exports stay identical. The compatible synthetic PDF visibly shows ink
in Files by Google. Phone/tablet header layouts were visually reviewed.

The user's Study folder and its files are protected test data: do not delete,
clear the app, or target that subtree for destructive tests. Acceptance tests
create and clean only their own uniquely identified synthetic notes/files; after
the explicit Study preservation request, no library-changing tablet tests were run.
Future schema/import/export checks must preserve that folder too.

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

## Focused missed-stroke regressions — 25 October 2026

`InkEditorViewDeviceTest.samePagePublication_doesNotCancelTheNextActivePenStroke`
was first run against the previous adapter and failed: a same-page publication
between pen MOVE events swallowed the contact without completion. The correction
is covered alongside delayed completion after page navigation, explicit history
reset cancellation, and rejected palms during pen use on shared/separate input
devices. These tests run in the isolated Ink test package, never the private
library. Editor unit coverage verifies delayed source-page submission, refusal
of a missing page without current-page fallback, and the accepted-Undo reset token.

Use `:feature:editor:testDebugUnitTest :engine:ink:assembleDebugAndroidTest` for
local preparation and run the `InkEditorViewDeviceTest` class through its existing
instrumentation runner. Physical rare misses remain a separate acceptance check;
synthetic regression success is not evidence that every tablet input failure has
been diagnosed. If misses recur, record whether the palm was down, whether a page
or history action just occurred, and whether the mark briefly appeared; use the
existing opt-in metadata diagnostics only if needed.

Verification: the isolated TCL Android 16 input class passed **20 tests** after the
fix; the focused regression failed before it. Full local `test
testDebugUnitTest`, `lintDebug`, and `:app:assembleDebug` passed. This run did not
include a physical extended handwriting session or a new Android Studio sync.

The debug app was installed in place after a private-library backup. The existing
note opened with its Saved status; SHA-256 comparison confirmed every private
library file remained unchanged. No test strokes or page edits were made in Study.

## Reopened ink intersection regression — 25 October 2026

`InkIntersectionDeviceTest` compares prepared opaque outlines with the SDK using
interior pixels (no percentage allowance for missing ink), covering figure-eight
and “e” shapes, retracing, genuine closed-loop counters, separate-stroke order and
translucent fallback. It failed before the fix with 1,303 absent interior pixels.
`PreparedOutlineDrawingDeviceTest` now includes a dense thick self-crossing in the
real-window hardware comparison, avoiding the previous weak four-segment fixture.

`InkIntersectionStorageDeviceTest` is a test-only data-library → Ink integration
in the isolated library test package. It exercises the real schema-5 writer and
fresh reader, asserts full document equality and packed sample loading, and draws
SDK versus reopened prepared geometry. It never opens the production library.
`PdfBackendDeviceTest.exportedInkKeepsSelfIntersectionsFilledInBothModes` compares
both native exports with the SDK-derived reference; its earlier alternate-fill
path lost 1,325 interior pixels. The independent PDF verifier checks both outputs
with pypdf and Poppler, including genuine counters and nested appearance streams.

All local tests, lint and debug assembly passed. The relevant isolated Ink suite
passed 50 tests; the strengthened hardware test passed separately. The durable
storage proof passed one test, and the full PDF backend class passed five tests.
The unchanged 1,500-stroke page fixture measured 687 ms first display and 58/41 ms
on return in this debug run. These are individual observations, not percentiles
or an A/B performance claim. No first-load performance target is inferred from
this correctness fix. Synthetic outputs were visually reviewed.

The updated debug app was installed in place after a private backup. The affected
note reopened with its Saved status. SHA-256 checks confirmed every private
library file, original PDF asset and recovery copy remained byte-for-byte
unchanged. No strokes/pages were edited for the real-note window check. A physical
review of the user's particular letter shapes remains the review acceptance step;
Android Studio sync was not repeated for this source-only correction.

## Adaptive page preloading — 25 October 2026

See [the implementation and measured report](page-preloading.md) and
[synthetic measurements](../testing/evidence/2026-10-25-adaptive-preloading.json).
The `feature:editor` Android test APK has a nonexported fixture Activity and its
own package; it does not use the production repository or assets.

```sh
./gradlew :feature:editor:testDebugUnitTest
./gradlew :feature:editor:assembleDebugAndroidTest
# Build the release fixture separately; the property selects its test variant.
./gradlew -PeditorTestBuildType=release :feature:editor:assembleReleaseAndroidTest
adb install -r feature/editor/build/outputs/apk/androidTest/release/editor-release-androidTest.apk
adb shell am instrument -w -r \
  -e class com.andyvale.notetaking.feature.editor.AdaptivePagePreloadDeviceTest \
  com.andyvale.notetaking.feature.editor.test/androidx.test.runner.AndroidJUnitRunner
```

Ten coordinator and five policy tests pass: centered/direction-aware windows,
125 cheap pages, single oversized active page, admission hysteresis, foreground
adoption, cancellation/stale source rejection, pressure/background/power-saving
policy, work accounting across input pauses, PDF text failures, invalidation and
close. Actual system battery/thermal transitions were not forced on the tablet.

All five initial release device cases passed; the added 300-page crowded case
passed separately. They cover 125 light pages, a ten-page dense memory/frame
fixture, stylus input during speculative native work, mixed PDF/paper reuse, and
surface detach/reattach. The 300-page case jumps 0 → 150 → 299 → 0. To isolate
render-cache cost, it shares immutable synthetic source samples across pages;
derived geometry is still prepared per page. It is not evidence for loading a
300-page real document from storage. No fixed-count ceiling is asserted.

Forty dense prepared-page switches measured 62.4 ms p95 debug and 47.7 ms release;
automatic memory policy retained four pages under its 64 MiB estimated budget.
Release Perfetto confirmed no speculative preparation slices on Main. Full local
tests, lint and debug assembly passed, as did 49 focused isolated Ink device
regressions (input/erasers, lasso/clipboard, cache and hardware outline appearance,
including filled intersections). Source models and process/GPU memory are outside
the derived-cache estimate; report process PSS separately. No battery-lifetime,
Android Studio sync or physical stylus/palm acceptance is implied.

For read-only review on a real library, get permission for a temporary local
backup, validate it, install in place without clearing data, and compare all
private library/asset/recovery file hashes after reopening. Do not draw, erase,
transform or delete originals merely to validate caching.

## Visible Undo/Redo and rolling taps — 25 October 2026

Local document/repository/editor/input suites, `lintDebug` and `:app:assembleDebug`
passed. New coverage includes the combined 100-entry bound, cursor tokens across
Undo/Redo, hidden-page blocking without revision/history consumption, stale broad
confirmations, page restoration focus, Redo durability/failure recovery, new-edit
Redo invalidation, and displayed-page versus loading-target policy. Toolbar UI
checks cover adjacent Undo/Redo controls, compact wrapping and distinct Go to
page versus confirmation actions. Earlier page-action tests now explicitly review
broad history before restoring it.

The isolated TCL Android 16/API 36 run passed 37 Ink tests (input/erasers, cache,
selection/clipboard), including four rapid two-finger chords producing three
Undos with an excluded palm held down. Accepted callbacks increment the real
input-reset token; the sequence survives that reset. A rejected callback breaks
it. Timing/movement/cancellation/extra-finger rejection and fixed-start proximity
remain covered locally; a drift test places consecutive taps near each other but
outside the original anchor. Synthetic contact coverage is not physical palm or
stylus acceptance.

Seven isolated editor device tests passed, including a new dense-page test that
reports no visible page while loading, reports the page only after publication,
and clears visibility on detachment. Existing adaptive-cache cases were repeated.
An initial rerun caught a new window-visibility callback unnecessarily reentering
page publication; it was corrected before installation and the complete suite was
rerun successfully. UI or cache verification must not skip those lifecycle cases.

Existing runners are unchanged:

```sh
./gradlew test testDebugUnitTest lintDebug :app:assembleDebug
./gradlew :engine:ink:assembleDebugAndroidTest :feature:editor:assembleDebugAndroidTest
adb shell am instrument -w -r \
  -e class com.andyvale.notetaking.engine.ink.InkEditorViewDeviceTest,com.andyvale.notetaking.engine.ink.PageRenderCacheDeviceTest,com.andyvale.notetaking.engine.ink.LassoClipboardDeviceTest \
  com.andyvale.notetaking.engine.ink.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -r \
  -e class com.andyvale.notetaking.feature.editor.AdaptivePagePreloadDeviceTest \
  com.andyvale.notetaking.feature.editor.test/androidx.test.runner.AndroidJUnitRunner
```

Install each newly built isolated test APK before its runner. In Android Studio,
open the project root and run `app`, then use a disposable note to try local Undo,
Redo, switching pages before Undo, Go to page, page-add confirmation and rapid
two-finger taps. Do not edit the original Study notes for this check. IDE sync
and physical rapid-tap comfort were not reverified in this milestone.

The updated debug app was installed in place after a user-approved local backup.
The real app window showed adjacent Undo/Redo controls and Tokenizer at Saved
revision 1936. All 18 private library, PDF-asset and recovery files had identical
SHA-256 maps before installation and after read-only reopening. No original pages
or strokes changed. Actual editing/history journeys above used automated fakes
and isolated synthetic fixtures, not the original Study notes.

## Toolbar pinned colors — 25 October 2026

`test testDebugUnitTest`, `lintDebug` and `:app:assembleDebug` passed. Preference
regressions cover fresh/legacy initialization, preserving selected color and
existing pins/order, immediate version-2 persistence, unpin-all/reopen, legacy
recent trimming, corrupt files and failed-write retry. The upgrade uses existing
JUnit/Robolectric/coroutine infrastructure; no new dependencies were added.

Compose behavior checks cover the strip between Pen/Eraser, three- and four-slot
widths, scrolling to the twelfth pin, swipe without accidental selection, disabled
loading state, contextual accessible names, selected rings and removal of an
empty strip. The toolbar and Pen menu share a swatch component and selection
callback. A ViewModel regression uses an actual pinned choice with lasso selection,
verifies one recolor revision, retained selection/tool, Undo/Redo, unchanged saved
pen/favorite/recent preferences, and normal Pen selection after clearing lasso.
Existing menu/color/document tests also pass.

This milestone does not change Ink hit testing, palm classification or geometry.
Physical pen/finger comfort and new-tool color semantics remain future acceptance;
no device instrumentation or new performance measurements are claimed for this
small toolbar/preference change. The real tablet window is checked after an
in-place update with the approved local backup, without recoloring original Study
handwriting. The document snapshot schema remains 5; the color preference record
upgrades to 2 independently.

The installed tablet app displayed its three existing pins between Pen and Eraser
and Tokenizer at Saved revision 2041. Before/after local archive comparison found
all 18 note/asset/recovery files byte-identical. The separate palette record
upgraded from version 1 to 2 with selected color, all three pins/order and recents
unchanged. No original handwriting was recolored or otherwise edited for review.

## Configurable pen buttons — 25 October 2026

The feature is described in [pen-button settings](pen-buttons.md). Full local
`test testDebugUnitTest`, `lintDebug`, debug assembly and app instrumentation
compilation passed. New suites cover per-device preference reopening/corruption/
retry, identification press/release/cancellation, one-button devices, dialog
isolation/cancel, configurable scope/mode, normalized key/motion aliases, unknown
pens, hold priority, toggle restore/disconnect, no-op buttons and contact splitting.
Library action order checks now allow compact wrapping with Settings first.

On the TCL Android 16/API 36, the isolated Ink APK passed four new synthetic cases:
continuous Pen → stroke eraser → Pen with asynchronous page publication; pressing
upper while already writing; upper held before contact with release-before-lift;
and hover exit after a completed queued eraser. The 49 existing input, palm,
eraser, selection/clipboard, cache and hardware-outline/intersection regressions
also passed. These fixtures never open the production repository or assets.

```sh
./gradlew test testDebugUnitTest lintDebug :app:assembleDebug
./gradlew :engine:ink:assembleDebugAndroidTest :app:assembleDebugAndroidTest
adb install -r engine/ink/build/outputs/apk/androidTest/debug/ink-debug-androidTest.apk
adb shell am instrument -w -r \
  -e class com.andyvale.notetaking.engine.ink.PenShortcutsDeviceTest \
  com.andyvale.notetaking.engine.ink.test/androidx.test.runner.AndroidJUnitRunner
```

The user paused tablet use before device tests. An approved temporary local backup
was validated before the in-place app update. Physical button delivery must be
verified separately in Settings → Pen buttons → Identify buttons; advertised
BTN_STYLUS/BTN_STYLUS2 and injected events do not establish firmware delivery.
No physical palm comfort, Bluetooth-wide compatibility, Android Studio sync or
new latency/battery measurements are implied. Do not test erasing on original
Study notes; use the isolated fixtures or a disposable note after identification.

The in-place update preserved all 19 pre-update note, PDF-asset, recovery and color
preference files byte-for-byte against the validated local backup. The real app
window showed Settings first and the centered blank identification dialog; its
160 dp pad and disabled confirmation were visually reviewed. The final local
checks also cover quarantining buttons across cancellation/manual selection and
compile a standalone generic-motion button-dispatch regression. The user subsequently confirmed both physical buttons were identified and saved.
The private settings record verified lower `button:32` → current eraser and upper
`button:64` → Freehand Inclusive lasso, each Hold/Pen only, for the Android `tswt`
descriptor. The four final isolated input tests passed again (6.529 seconds),
including standalone generic-motion dispatch. The final APK was installed in place
and launched successfully; all 20 backed-up files, including the confirmed button
record, remained byte-identical. Identification confirms real button delivery,
not physical acceptance of every drawing/selection/rotation interaction.

## Typed text milestone 1 — 26 October 2026

See [behavior/limits](typed-text.md), [security](typed-text-security.md) and
[reproducible font/XOPP/PDF fixtures](../testing/text/README.md).

Executed with the existing pinned toolchain:

```sh
./gradlew test testDebugUnitTest lintDebug :app:assembleDebug \
  :app:assembleDebugAndroidTest :engine:ink:assembleDebugAndroidTest \
  :engine:text:assembleDebugAndroidTest
```

- Local JUnit results: 243 tests, no failures/errors; lint and debug builds pass.
  New coverage includes atomic mixed edits, incompatible transforms, stroke-only
  erasing, Unicode beyond the old UTF limit, explicit schema-5 compact manifests,
  draft conflation/retry/corruption/deletion, recovery conflicts and one Undo per Done.
- TCL API 36: the complete isolated Ink suite passes 64 tests. Five focused typed
  checks were rerun after composing-range support: layout-only tap, native IME
  Editable/composition preservation and recovery, refreshed text lasso bounds,
  stable live-surface sizing, and mixed duplicate/recolor/delete all pass.
- Those five focused input checks also pass on the Android 13 phone emulator.
  The broader 62-test phone run had five viewport/hardware-pixel assertion failures.
  All five reproduce against unchanged commit `a05704e` built in an isolated `/tmp`
  tree; this milestone does not resolve them. Full phone input acceptance remains open.
- Hilt `PdfWorkflowTest`: four tests pass on both devices, including real managed
  import → mixed ink/text → both export modes → reimport, unchanged source bytes,
  original PDF text, fractional page sizes and repeated exports.
- `TypedTextWorkflowTest` passes on both devices with real app windows and docked
  keyboards: font/bold/numeric size, explicit multiline Unicode, no revision while
  typing, portrait/landscape text/cursor retention, visible canvas, reachable Done,
  Undo/Redo and Cancel. Android 16 large screens ignore Activity orientation
  requests; the tablet test temporarily rotates the display through `wm`, then
  restores its original setting. The IME may finish composition during recreation;
  pre-edit characters survive but its private candidate state is not guaranteed.
- The isolated twelve-style Android layout → PDF proof passes on the TCL and
  Android 13 emulator.
  Independent pypdf extraction and embedded-TrueType checks pass for all twelve
  pages, with NFC/whitespace normalization. Poppler renders and the full font
  contact sheet were visually reviewed. `verify_workflow.py` verifies typed text
  exactly once on each of six mixed export pages, including annotation appearances.
  Poppler renders of both export modes and repeated viewing exports are pixel-identical
  across all six pages. Source PDFs stay unchanged.
- Official Xournal++ 1.3.8 ARM64 binary/version/checksum was verified. The synthetic
  fixture opens/exports, but this Mac substitutes Helvetica for unavailable DejaVu
  fonts and uses a Type 3 fallback glyph. This is not font-matched interchange
  acceptance. Production XOPP import/export and formula authoring remain pending.

Visual phone/tablet keyboard screenshots and synthetic PDFs stay in `/tmp` or
app cache, not Git. A complete private-file backup preceded the in-place tablet
update. The 25 original note/asset/settings files remain byte-identical; all
original folders and placements remain present. Study/Tokenizer are preserved; tests create/remove their
own synthetic notes only. Android Studio sync was not separately exercised in
this milestone. Floating keyboards, physical pen/palm comfort and broader IME
candidate behavior still need user/device acceptance.

## XOPP export milestone 3 review

Use `-PxoppExportProof=true` for the separate `com.andyvale.notetaking.xoppexportproof`
application. `XoppExportWorkflowTest` exercises real durable storage, staged export,
a disposable DocumentsProvider, cancellation/failure cleanup, immutable revision
capture, companion matching and native-corpus round trips. `XoppExportUiTest` checks
the standalone warning and cancellation of the real system directory picker.

`XoppExportWorkflowTest#desktopEditedProjectReimportsInFreshLibrary` runs separately
with `-PxoppImportProof=true` and asserts an initially empty library. Its synthetic
[desktop fixtures](../testing/xopp/export-fixtures/README.md) cover a native desktop
edit invalidating metadata and a relocated project with merged PDF dependencies.
Do not clear an existing library to rerun the fresh-library assertion.

Focused JVM tests cover writer/reader semantics, filled-rectangle persistence,
version-12/version-8 migration with recovery retention and normalized projection
fingerprints. Independent native rendering/edit/save/reopen and both app PDFs
complement self-import; see [evidence and limits](xopp-export.md#validation-and-remaining-limits).
