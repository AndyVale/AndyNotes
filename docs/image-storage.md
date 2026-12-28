# Image storage · milestone 1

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

During the transition, manifests with linked images use schema 16 and
pages with linked PNGs use NTIP 12. Other records retain schema 15 and
NTIP 11. Existing inline notes stay inline when edited. Older builds cannot
read linked revisions. Avoid downgrading. Image milestone 7 will verify
converted library copies before any cutover.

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
