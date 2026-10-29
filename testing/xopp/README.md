# Milestone 1 desktop compatibility proof

See the [review and compatibility matrix](../../docs/xopp-compatibility.md).
This directory contains synthetic evidence and test-only authoring/check tools.
It does **not** implement a production importer/exporter or security boundary.
`verify_proof.py` intentionally reads only this small trusted corpus.

The production Kotlin importer added in Milestone 2 lives in `format/xopp` and
`data/transfer`; see [its review and limits](../../docs/xopp-import.md).
`verify_import_evidence.py` checks the recorded synthetic Android export artifacts
with Pillow/pypdf, including nested vector forms, desktop formula pixels and the
explicitly retained phone continuous-page verification gap. It does not turn a
recorded result into a newly executed device test.
`hostile-formula-action.xopp` is a synthetic mutation of the native formula cache
adding a PDF JavaScript action; it must be refused. `untrusted-formula-source.xopp`
replaces only its source with an inert `\\input{file:///synthetic-private-sentinel}`
probe, retaining the valid cache. Import must preserve the string without running
it. Neither probe is claimed to be desktop-authored content.

## Provenance

* `native-authored.xopp`: actual Xournal++ 1.3.8 Lua API authored six pages,
  layers, strokes, twelve text styles and alpha PNG. The initial scaffold was an
  empty page; no tested objects were supplied by the scaffold generator.
* `native-untouched.xopp`: reopened in the actual desktop application, dirtied by
  a temporary layer-name change then restored and saved. Page structures match.
* `native-after.xopp`: actual desktop API changed pen/text colors and inserted
  a text marker. Unrelated pages and image bytes remain unchanged.
* `formula-authored.xopp`: native Tools → Add/Edit TeX dialog, trusted synthetic
  source `\frac{1}{2}+x^2`; native pdflatex produced its embedded PDF.
  `formula-untouched.xopp` is a native reopen/save; `formula-edited.xopp` used
  that dialog to change the denominator to 3, then native Save.
* `attached.xopp`: actual native CLI `--attach-mode --save=… background-source.pdf`.
  Despite the option name, this build wrote a **relative PDF reference**. The
  dependency is a copy of the existing synthetic `testing/pdf/fixtures/static.pdf`.
* `attachment-candidate.xopp` and `.xopp.bg.pdf`: hand-constructed attachment
  convention probe based on the native relative-PDF output and pinned source.
  Fresh desktop reopening rendered successfully; not desktop-authored provenance.
* `projection-candidate.xopp` and companion JSON: hand-constructed mapping demo,
  with native text fragments and a filled native background shape. Opened and
  saved in the actual desktop application as `projection-desktop-saved.xopp`.
  The save helper changed the layer name to `Layer 1`; the conservative demo
  fingerprint correctly refuses automatic semantic restoration after that change.
  There is no claim that a production exporter produced this candidate.
* `unsupported-probe.xopp`: synthetic mutation of native output adds unknown
  fields and nonstandard alpha. `unsupported-desktop-saved.xopp` is its actual
  native save: unknown fields disappear; pen/highlighter alpha becomes ff/7f.
  The helper also renames the first layer to `Layer 1` in this probe.

`evidence/*.pdf` were produced by **fresh vendor CLI processes**, independently of
fixture authoring. PNGs were rendered with Poppler `pdftoppm -scale-to 1000 -png`.
The native contact sheet, projection and formula images were visually inspected.
Comparisons are structural except where a visual review is explicitly stated.
No Android XOPP rendering or editable round-trip acceptance is claimed.

## Reproduce structural checks

```sh
python3 testing/xopp/verify_proof.py
# Optional rendered checks, with Pillow and pypdf installed:
python3 testing/xopp/verify_rendered.py
```

Checks exact page structure before/after untouched save; unrelated page/image
preservation; segment widths; exact TeX source/cache and changed cache after edit;
unknown-field loss and alpha normalization; PDF references; conservative metadata
fingerprint invalidation; SHA-256 corpus/evidence integrity.

## Controlled desktop environment

Use the official 1.3.8 binary. Verified on macOS ARM64, commit `938bdb8d`, GTK
3.24.52, GLib 2.88.0, Cairo 1.18.4; official DMG SHA-256:
`7d992ef097afd6db304cb9df70615e67f1a1de412e06f7dc8f907fcde3b7d6d7`.
Native formula authoring used pdfTeX 1.40.29 (TeX Live 2026), kpathsea 6.4.2,
with the vendor default template. This is trusted test authoring only; imports
must never run TeX commands.

Create a temporary fontconfig file with this structure, substituting absolute
paths, and with no system font include:

```xml
<?xml version="1.0"?>
<!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">
<fontconfig>
  <dir>/absolute/repository/engine/text/src/main/assets/fonts</dir>
  <cachedir>/temporary/proof/cache/fontconfig</cachedir>
  <alias><family>sans-serif</family><prefer><family>DejaVu Sans</family></prefer></alias>
  <alias><family>serif</family><prefer><family>DejaVu Serif</family></prefer></alias>
  <alias><family>monospace</family><prefer><family>DejaVu Sans Mono</family></prefer></alias>
</fontconfig>
```

This configuration file is trusted local tool configuration, **not imported XML**.
Set `PANGOCAIRO_BACKEND=fc`, `FONTCONFIG_FILE` and separate `XDG_CONFIG_HOME`,
`XDG_CACHE_HOME`, `XDG_DATA_HOME`, `XDG_STATE_HOME`. Use the unchanged twelve
bundled DejaVu 2.37 font files and their existing font-directory checksums.
Then independently render:

```sh
python3 testing/xopp/render_desktop.py --binary /absolute/path/to/xournalpp --output /temporary/render-output
```

For native authoring, copy `desktop_plugin` into the isolated profile's
`xournalpp/plugins/NoteTakingProof`, set `XOPP_PROOF_DIR` to a synthetic directory,
provide `alpha-image.png` there, and open a new named synthetic note.
Ctrl+Alt+F8 authors the native corpus; F9 edits; F10 resaves native corpus;
F11 saves a current probe without PDF export. Set `XOPP_PROOF_LAYER_NAME` to its
original layer name for a semantically untouched save. Never run the authoring
helper on an existing private note. Inspect files after completion: a marker is
not proof that a write/export succeeded.

## Negative results and limits

Initial same-session plugin PDF export omitted two Mono rows; the saved XOPP
contained all twelve and fresh-process rendering restored them. Same-session
plugin export after inserting a native formula crashed in vendor Poppler/Cairo.
The durable saved original remained available and fresh-process exports passed.
Do not use those initial exports as appearance acceptance evidence. They are not
included as accepted rendered outputs. Exact XOPP strings survive; the old uniform
PDF control's strict NFC text extraction fails on fi/fl ligatures, while its
`--compatibility` NFKC check passes with matching embedded DejaVu fonts.

Source inspection supports PNG formula caches, but no native-generated PNG
formula fixture exists yet. Full native GUI attachment authoring/save/edit is
also pending. Android visual equality, general Markdown layout projection and
application source round trips remain later milestone gates.

## Executed baseline checks

Using Android Studio's bundled JDK:

```sh
./gradlew :core:document:test :data:library:testDebugUnitTest :engine:text:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Passed on 2026-10-29. These are existing baseline checks, not codec tests.
The trusted proof verifier, local Markdown link resolution and `git diff --check`
passed. The separate engine-text test package passed six `MarkdownLayoutProofTest` tests
and three `OfflineMathProofTest` tests on each of TCL Android 16 and API 33 emulator,
using `:engine:text:connectedDebugAndroidTest` with each class supplied separately
through `-Pandroid.testInstrumentationRunnerArguments.class=…`. See
[evidence/validation.json](evidence/validation.json).
No production app installation or private-file migration was performed.
