# Synthetic PDF fixtures

These files contain invented test content, never private notes. They exercise both the native backend and the real application
import → edit → export → reimport workflow.

Install `requirements.txt` in a test-only Python environment, then run from the
repository root:

```sh
python3 testing/pdf/generate_fixtures.py
python3 testing/pdf/verify_fixtures.py
python3 testing/pdf/audit_pdfium.py /path/to/downloaded-release-archives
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
| `annotation-overlap.pdf` | Opaque static annotations under handwriting on cropped/rotated pages; checks annotation/ink stacking. |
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

`PdfWorkflowTest` imports these bytes via app-owned document-provider URIs, removes
source access, adds/erases/undoes/transforms handwriting, adds a paper page,
deletes/undoes a page, exports twice and reimports the result. It also exercises
paper-only export and encrypted-input refusal. It deletes only its own synthetic
notes and provider documents; existing user notes are preserved.

Pull `cache/pdf-workflow` from the application test run, then verify independently:

```sh
python3 testing/pdf/verify_app_outputs.py /tmp/pdf-workflow --pdftoppm /path/to/pdftoppm
python3 testing/pdf/verify_backend_outputs.py /tmp/pdf-proof --pdftoppm /path/to/pdftoppm
```

The app verifier compares original content/text/geometry, vector paper patterns,
unchanged rendered regions and repeated-export pixel identity. The backend
verifier adds all rotations, UserUnit, scans, crowded paths and static annotation
overlap. Neither substitutes a Python rewrite for an Android-created output.
See [actual evidence and remaining limits](../../docs/pdf-backend.md).

### Viewing/printing versus annotation output

The native suite now writes the versioned PDF3 request with an explicit export
mode. It produces two viewing/printing exports and one annotation-layer export
per supported fixture. Independent checks require ordinary-content handwriting
with annotation rendering disabled, preserve original annotation objects in the
annotation variant, and compare both modes' pixels. This regression failed on the
previous Stamp-only output. App tests add ink to a paper page as well, verify both
menu actions, and export both modes from the same durable revision.

The full backend proof now also emits `intersection-0.pdf`, `intersection-1.pdf`
and `intersection-reference.png`. Run the current full `PdfBackendDeviceTest`
class before pulling `cache/pdf-proof`: the independent verifier requires these
outputs to check non-zero winding, filled self-intersections and genuine counters
in both export modes. They are generated only from synthetic strokes.
