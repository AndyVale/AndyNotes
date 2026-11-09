#!/usr/bin/env python3
"""Independent checks of PdfWorkflowTest's invented mixed-page exports."""
import json
import sys
import re
import unicodedata
from pathlib import Path
from pypdf import PdfReader, PageObject
from pypdf.generic import NameObject
root = Path(sys.argv[1])
# Wrapped lines may be extracted without their visual inter-word/newline spacing.
# Verify every non-whitespace code point and exactly one copy in each appearance.
def normalized(value):
    return re.sub(r'\s+', '', unicodedata.normalize('NFC', value))
reports = {}
for name in ['VIEWING_PRINTING', 'WITH_ANNOTATIONS', 'repeat']:
    reader = PdfReader(root / f'{name}.pdf')
    assert len(reader.pages) == 6
    assert abs(float(reader.pages[-1].mediabox.width) - 420.5) < .001
    assert abs(float(reader.pages[-1].mediabox.height) - 595.25) < .001
    report = []
    for index, page in enumerate(reader.pages):
        plain = page.extract_text()
        appearance = ''
        stamps = 0
        for annotation in page.get('/Annots', []):
            value = annotation.get_object()
            if value.get('/Subtype') != '/Stamp' or '/AP' not in value:
                continue
            stream = value['/AP']['/N'].get_object()
            probe = PageObject.create_blank_page(width=page.mediabox.width, height=page.mediabox.height)
            probe[NameObject('/Contents')] = stream
            probe[NameObject('/Resources')] = stream['/Resources']
            appearance += probe.extract_text()
            stamps += 1
        expected = f'Typed page {index+1}: café αβ'
        combined = normalized(plain + appearance)
        plain = normalized(plain)
        appearance = normalized(appearance)
        expected = normalized(expected)
        assert combined.count(expected) == 1, (name, index, combined)
        assert combined.count(normalized('Explicit line two: office fi fl')) == 1
        if name != 'WITH_ANNOTATIONS':
            assert expected in plain and stamps == 0
        else:
            assert stamps >= 1 and expected in appearance
        report.append({'page': index+1, 'ordinary_text': expected in plain, 'app_stamp': expected in appearance})
    reports[name] = report
print(json.dumps(reports, indent=2))
