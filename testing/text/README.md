# Typed-text fixtures and checks

`generate_fixtures.py` creates a deterministic gzip-XML Xournal++ file and expected
text/placement manifest. It is a fixture generator, not the production interchange
codec. `uniform-text.xopp` contains twelve pages: DejaVu Sans, Serif and Sans Mono,
with normal/bold/italic/bold-italic, explicit newlines, Unicode and ligatures.

`audit_fonts.py` requires FontTools 4.60.1. It checks SHA-256, DejaVu version 2.37
and the packaged cmap ranges; `--write` regenerates coverage after auditing.
Fonts came from the local bundled LibreOffice font distribution; unmodified font
programs and their license are packaged under `engine/text/src/main/assets/fonts`.
The upstream reference is [DejaVu 2.37](https://github.com/dejavu-fonts/dejavu-fonts/tree/version_2_37).

The isolated `engine:text` instrumented proof produces `cache/text-proof/` in
`com.andyvale.notetaking.engine.text.test`. It exercises the Android layout and
PDF path before authoring integration. Copy those synthetic outputs locally, then:

```sh
python3 testing/text/verify_pdf.py text-layout-proof.pdf expected.txt
pdftoppm -png -scale-to 1000 text-layout-proof.pdf text-proof
```

The verifier uses pypdf, checks ordinary selectable text (NFC/whitespace
normalization) and embedded TrueType fonts. Visually inspect rendered pages.
`--compatibility` additionally permits compatibility-ligature normalization; it
must not mask missing fonts or outline-only output.

Official macOS ARM64 Xournal++ 1.3.8 disk image SHA-256:
`7d992ef097afd6db304cb9df70615e67f1a1de412e06f7dc8f907fcde3b7d6d7`.
Its reported commit is `938bdb8d`. The fixture opens and exports through
`xournalpp --create-pdf=output.pdf uniform-text.xopp`. On this Mac it substitutes
Helvetica because the bundled Android fonts are not installed as desktop fonts;
its platform font backend ignores the supplied temporary Fontconfig file.
Therefore this run proves parsing/line content, not font-matched appearance or
editable round-trip acceptance. It expands the presentation ligature ﬁ to fi and
uses a Type 3 fallback for one glyph. Do not report the strict font verifier as
passing on this output. Install the matching fonts in a controlled desktop test
environment before the XOPP delivery milestones.

Only invented fixture content belongs here. Private notes, backups, PDFs exported
from user notes and device screenshots must stay outside Git.
