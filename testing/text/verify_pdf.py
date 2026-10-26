#!/usr/bin/env python3
"""Independent selectable text/font proof. Usage: verify_pdf.py PDF expected.txt|JSON"""
import json
import re
import sys
import unicodedata
from pathlib import Path
from pypdf import PdfReader

def normalized(value):
    form = 'NFKC' if '--compatibility' in sys.argv[3:] else 'NFC'
    return re.sub(r'\s+', '', unicodedata.normalize(form, value))

pdf = PdfReader(sys.argv[1])
source = Path(sys.argv[2])
expected = [p['text'] for p in json.loads(source.read_text())] if source.suffix == '.json' else source.read_text().split('\n---PAGE---\n')
assert len(pdf.pages) == len(expected), 'Page count'
for index, (page, body) in enumerate(zip(pdf.pages, expected)):
    actual = page.extract_text()
    assert normalized(body) in normalized(actual), (index, actual)
    fonts = page['/Resources'].get_object().get('/Font', {}).get_object()
    assert fonts, f'No PDF fonts on page {index}'
    for font in fonts.values():
        value = font.get_object()
        if '/DescendantFonts' in value:
            value = value['/DescendantFonts'][0].get_object()
        descriptor = value.get('/FontDescriptor')
        assert descriptor and '/FontFile2' in descriptor.get_object(), f'Unembedded font on page {index}'
print(f'Verified selectable Unicode and embedded TrueType fonts on {len(pdf.pages)} pages.')
