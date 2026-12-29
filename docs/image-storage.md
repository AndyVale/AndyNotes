# Images in notes

## Insert and move still images · milestone 2

1. Select **Image** beside **Text**. Draw a rectangle on paper with the pen.
2. Tap the picture icon for Gallery or the folder for Files. The cross
   dismisses the chooser. A canceled picker creates no edit.
3. The full picture fits inside the rectangle with transparent padding.
   Tap anywhere in the frame with Image active, including the padding,
   or select it with the lasso. Drag with one finger or the pen, resize
   proportionally from a corner, or duplicate. For one image, drag a side
   dot to adjust just the width or height. The opposite edge stays fixed
   and the whole picture stays centered. Resizing an imported PNG this
   way turns it into a fitted frame with the same export limits as a
   device image. In Scroll pages, drag into another page.
   Select Pen to write over the image.

The frame belongs to its original page and layer. A temporary picker
operation ID prevents a delayed result from filling a different frame.
The app reads only the chosen item, verifies a bounded decode, then submits
one insertion. The normal save worker syncs the private file before
publishing any durable reference. A failed write leaves the edit available
for retry and the previous revision intact.

**Current limits.** The system decoder must support the file. The editor
accepts JPEG, PNG, WebP, HEIC/HEIF, AVIF, BMP and GIF as still images.
Originals are limited to 12 MiB, 64 megapixels and 32,768 pixels per side.
The `engine:image` adapter uses oriented dimensions for placement and
limits a preview's longest side to 2,048 pixels. Matching placements on a
page can reuse decoded pixels. Xournal++ PNGs keep their imported bounds.

**Sharing.** Notes with any device image are blocked before PDF or
Xournal++ publication. This keeps private metadata out of shared files
until milestone 3 can render safe copies. Xournal++ imports without
device images can still use their existing export paths. Camera, SVG
and animated playback remain later milestones.

### Milestone 2 checks

- On the TCL tablet and an Android 13 emulator, `StillImageTest` exercised
  the raster formats above, including a HEVC-encoded HEIF sample. The
  image case in `LassoDeviceTest` checked transparent padding, selection,
  finger movement, corner scaling, duplication and ten shared placements.
- `EditorViewModelTest` covers late, invalid and canceled results and a mixed
  image and handwriting move with undo and redo. `ImageStorageTest` checks
  recovery with a missing source and interrupted image saves.
- The original app's opt-in `ImageInsertionUiTest` uses a synthetic stylus
  and intercepts the Files result with a temporary MediaStore URI. It
  checks cancel, insert, undo, redo, reopening after deleting the temporary
  file and both export guards. It leaves **Image frames** in **Test**.
  Run it with instrumentation argument `imageFrames=create` in a library
  with a top-level Test folder and then `imageFrames=reopen` in a new
  process. Try the system picker screens and physical pen separately.

## Xournal++ storage · milestone 1

New [Xournal++ imports](xopp-import.md) store each distinct PNG once per
note. Ten placements can point at the same original. A second note owns
its own copy, so deleting the first cannot remove the second's image.
The existing archive of the imported Xournal++ file is separate.

## What survives a save

- Each placement retains its identity, layer order, position and dimensions.
  Moving a placement changes the page record without rewriting the PNG.
  The editor, undo history and export snapshots can share immutable compressed
  bytes. Decoded bitmaps remain disposable.
- The private file name is the SHA-256 digest of the bytes. A new source
  is synced and verified before publishing the revision. Reopening checks
  for missing dependencies up front and verifies each image the first time
  a page needs it. Later saves may reuse verification for unchanged private
  files with the same file identity, length and modification time.
- Retained recovery revisions keep their images. If cleanup cannot read
  every retained manifest, it skips reclamation. Undo can restore a pruned
  file from its in-memory original.

During the transition, manifests with device images use schema 17.
Manifests linking only Xournal++ PNGs use schema 16. Linked pages use
NTIP 12. Other records retain schema 15 and NTIP 11. An existing inline
note keeps its layout until the writer explicitly inserts a device image.
That save can link PNGs on rewritten pages. Retained revisions and
unchanged page files keep their original contents. Avoid downgrading
after writing a newer schema. Milestone 7 will verify converted library
copies before any bulk cutover.

## Tablet comparison

The release library test uses a synthetic 320 × 240 PNG, two overlapping
placements per page and five pages. The original implementation measured
3,603,886 bytes, a first save of 67.7 ms and median opening, next-four-page
preparation and move saves of 11.6, 122.7 and 27.8 ms over six runs.

The final TCL comparison ran both encodings in both orders in the same
build. Timings below are medians of 12 samples per encoding except for the
two initial writes. Bytes cover the first image revision, pages and sources.
They exclude the imported archive, caches and prior revisions.

| Measurement | Embedded PNG | Per-note PNG |
| --- | ---: | ---: |
| Stored bytes | 3,603,886 | 273,585 |
| Initial writes (ms) | 93.1, 113.8 | 49.0, 48.7 |
| Open through first page data (ms) | 14.9 | 9.1 |
| Prepare and draw first page (ms) | 16.4 | 24.4 |
| Read and draw next four pages (ms) | 156.6 | 114.6 |
| Save after moving one placement (ms) | 28.5 | 33.4 |

The renderer draws to a 512 × 512 offscreen canvas. This measures page
preparation during sequential reads. Touch scrolling, displayed frame times
and full editor startup remain unmeasured. First-page drawing and move
saves were slower in both paired comparisons. Profile bitmap decoding
and directory sync separately before changing caching or durability.

## Reproduce the checks

1. Run `./gradlew :data:library:testDebugUnitTest --tests '*ImageStorageTest'`
   for note isolation, unchanged files after moves, interruption, fallback,
   damaged revisions, pruning and unsafe references.
2. With a tablet connected, run `./gradlew -PlibraryTestBuildType=release :data:library:installReleaseAndroidTest`
   followed by `adb shell am instrument -w -e class com.andyvale.notetaking.data.library.ImageStorageDeviceTest com.andyvale.notetaking.data.library.test/androidx.test.runner.AndroidJUnitRunner`.
   The test converts disposable inline copies, compares the full model
   and checks rendered pixels before and after reopening.
3. For the opt-in app test, install the debug app and its Android test APK.
   Use a library with a single top-level **Test** folder. The first command
   creates and leaves two editable notes there. Run the second in a fresh
   process before editing the notes or clearing the app cache.

```sh
adb shell am instrument -w -e class com.andyvale.notetaking.ImageStorageWorkflowTest -e imageFixture create com.andyvale.notetaking.test/com.andyvale.notetaking.HiltTestRunner
adb shell am instrument -w -e class com.andyvale.notetaking.ImageStorageWorkflowTest -e imageFixture reopen com.andyvale.notetaking.test/com.andyvale.notetaking.HiltTestRunner
```

The app imports a synthetic note, exports a standalone Xournal++ file,
reimports it and compares PNGs, placement geometry, page dimensions and
layer order. Independent desktop Xournal++ validation remains pending.
