# XOPP export visual evidence

Synthetic content only. These previews were rendered with Xournal++ 1.3.8
(`938bdb8d`) and Poppler on 11 November 2026; the app-generated XOPP corpus
was exported on the TCL tablet. Source test fixtures are under
[export-fixtures](../export-fixtures/README.md) and the existing
[desktop corpus](../fixtures/).

- `desktop-edited.png`: a native desktop edit to the first pressure mark,
  curved dotted arrow, positioned Markdown runs, passive vector math, and
  translucent frame. The file was saved by Xournal++, reopened independently,
  and reimported in the separate fresh import-proof library.
- `native-corpus.png`: first page of the existing desktop-authored corpus after
  app import/export, independently rendered by Xournal++. Includes pressure
  widths, overlapping highlighters, ordered layers, text and a PNG image.
- `formula-corpus.png`: native formula cache and paper after app import/export.

The two app PDF outputs were also rendered and visually inspected, including
wrapped-text baseline/line placement. These images are review evidence, not
automatically accepted screenshot baselines. Physical pen comfort and arbitrary
external providers remain manual acceptance items. See
[export review](../../../docs/xopp-export.md) for commands, mappings and limits.
