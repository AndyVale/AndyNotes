# Synthetic PDF fixtures

These files contain invented test content, never private notes. They are backend
proof inputs, not evidence that the application already imports or exports PDFs.
The app workflow and user-interface integration follow their own review milestones.

Install `requirements.txt` in a test-only Python environment, then run from the
repository root:

```sh
python3 testing/pdf/generate_fixtures.py
python3 testing/pdf/verify_fixtures.py
python3 testing/pdf/audit_pdfium.py /path/to/pdfiumandroid-core-2.0.3.aar
pdftoppm -scale-to 1000 -png testing/pdf/fixtures/static.pdf /tmp/static
```

Generation is deterministic with the pinned versions. `manifest.json` specifies
independent expected text and page geometry, hashes and rejection categories.
It does not derive expected results by querying the Android backend being tested.
The generator repairs ReportLab 4.4.9's known supplementary-character CMap entry
for U+1F600 to valid UTF-16BE before writing the fixture.

| Fixture | Purpose |
| --- | --- |
| `static.pdf` | Five pages; A4 and fractional A5-like sizes, asymmetric crop, all four rotations, embedded Unicode/ligature/supplementary text, columns, vectors, transparency, static Square annotation. |
| `user-unit.pdf` | Two pages with UserUnit 2.5, fractional crop and rotations 0/90. Detects silently treating PDF units as physical points. |
| `scan.pdf` | A raster page with visible writing but no extractable PDF text. |
| `crowded.pdf` | 5,000 short vector paths and a text title. |
| `encrypted.pdf` | Password-protected input, expected refusal. Test password only: fixture-password. |
| `encrypted-empty-password.pdf` | Encryption with an empty user password; still expected refusal. |
| `form.pdf` | AcroForm and widget with a value, expected refusal. |
| `malformed.pdf`, `truncated.pdf` | Invalid syntax and incomplete original bytes, expected refusal. |
| `oversized.pdf` | 100,000-unit dimensions, expected limits refusal before rendering allocation. |

The checked-in DejaVu Sans font came from the bundled local Poppler test runtime;
its SHA-256 is recorded in the manifest and its upstream permissive license is
included in `fonts/LICENSE-DejaVu.txt` ([DejaVu 2.37 license](https://github.com/dejavu-fonts/dejavu-fonts/blob/version_2_37/LICENSE)).
The synthetic content and generator are repository test material. The font retains
its original license. The Python and Poppler tools are verification dependencies,
not Android application dependencies.

Future consistency tests must compare actual app import/edits/export with these
expectations and independent Poppler rendering. A Python-only rewrite is not an
app round trip. Include erase/transform, mixed paper/PDF pages, failure/recovery,
source-access removal and clipboard interaction at the later milestones.
