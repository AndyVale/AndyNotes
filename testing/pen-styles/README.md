# Synthetic patterned-pen compatibility evidence

See [milestone 1 review](../../docs/pen-line-styles.md). These are trusted synthetic
fixtures and verification helpers, not an untrusted-file parser or production
XOPP exporter.

## Native provenance

The official Xournal++ **1.3.8**, commit `938bdb8d`, authored `native-authored.xopp`
through `desktop_plugin/main.lua`, using the controlled profile/font environment
from [the existing XOPP proof](../xopp/README.md). The scaffold contained only an
empty page. Native Lua `addStrokes` produced two pressure strokes (`dash`, `dot`)
and 34 separate ordinary round-cap marks. Their positions model a 6-on/3-off line
trimmed by 2 pt, preserving the original phase. These marks were authored directly;
this is not evidence that the desktop eraser preserves phase.

`native-edited.xopp` is a desktop save after recoloring the first pressure stroke
and adding a synthetic stationary test tap. Its 34 marks remain unchanged. Both
files were reopened in the GUI; fresh official CLI processes produced the matching
PDF evidence, and Poppler rendered the PNGs. `native-mark-edited.xopp` independently
recolors the first projected mark through the native API and saves all other
objects unchanged. Desktop partial-erasure UI verification remains limited: the
coordinate backend reports `noWindowsAvailable`, although menu/API actions work.

The upstream format writes style/widths but no phase offset. In production export,
nonzero-phase fragments must use the approved individual-mark projection plus
separate application metadata. Custom intervals that cannot survive the native
writer's two-decimal formatting also use individual marks, avoiding cumulative
spacing drift after resizing. Exactly representable zero-phase patterns remain native.
This proof does not establish a production export/restore pipeline.

## Android evidence

`VIEWING_PRINTING.pdf` and `WITH_ANNOTATIONS.pdf` were produced by the real durable
repository and PDF exporter in the separate proof application on TCL Android 16.
The three synthetic strokes exercise pressure variation, dotted ink, and a phase-2
dashed fragment. Poppler renders of the two modes are pixel-identical. Structural
inspection finds vector paint and no image XObjects. The normal application and
its private notes were not opened or updated.

The instrumentation test normally removes its generated document-provider files.
The explicit `keepPenStyleProof=true` argument retains only synthetic output in
Downloads/NoteTaking pen style proof so it can be inspected after Gradle uninstalls
the temporary proof app. Copies of those outputs are stored here as test evidence.

## Reproduce

Run the small trusted-corpus check:

```sh
python3 testing/pen-styles/verify_proof.py
```

For PDF structure/pixel checks use Python with `pypdf` and Pillow:

```sh
python3 testing/pen-styles/verify_pdf.py
```

Native authoring uses the same temporary isolated XDG/font profile as the existing
proof. Set `PEN_STYLE_PROOF` to a synthetic output directory, install `desktop_plugin`
only in that profile, and open an empty named fixture. Ctrl+Alt+F8 authors; F9 applies
the documented adjacent edit; F10 independently recolors the first projected mark. The stationary tap in the edited fixture was added
through the GUI. Never run this helper on private notes.

Checksums, executed Gradle tasks and validation limits are in
[evidence/validation.json](evidence/validation.json).
