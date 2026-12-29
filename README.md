# NoteTaking

Write by hand, annotate PDFs and keep your study notes together on Android.
Your notebooks stay on your device and work offline, without an account.

[![Field notes in the Android editor, alternating between handwriting and the pen settings with a blue stroke preview](docs/images/pen-menu.gif)](docs/images/field-notes.png)

*Long-press the pen to preview your stroke and choose a favorite color.*
[View the still screenshot](docs/images/field-notes.png)

## Try it

1. **Start a notebook.** Tap **New Note** for a blank A4 page or **Import file**
   to write directly on a PDF.
2. **Write with a stylus.** Use two fingers to pan and zoom. Switch to **Magic**
   to turn hand-drawn lines, shapes and arrows into clean diagrams.
3. **Rearrange a page.** Lasso handwriting to move or duplicate it. Add a text
   box for Markdown notes or LaTeX equations. With [Image](docs/image-storage.md),
   draw a frame and pick a picture from Gallery or Files.
4. **Share your work.** Export a PDF for reading or an editable Xournal++ file.
   Notes with device images cannot be exported yet.
   Check the [supported Xournal++ features](docs/xopp-compatibility.md) before exchanging notes.

## Run locally

Open the repository root in Android Studio, sync Gradle and run **app** on
Android 13 or newer. A stylus is recommended for handwriting.

With JDK 17+ and the [Android build tools](docs/project-guide.md#verified-bootstrap-toolchain) installed, run the following from the repository root.

```sh
./gradlew assembleDebug
./gradlew test testDebugUnitTest lintDebug
```

[Project guide](docs/project-guide.md) · [Implementation status](docs/implementation-status.md) · [Testing](docs/testing.md)
