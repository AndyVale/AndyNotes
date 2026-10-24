#!/usr/bin/env python3
"""Independently validate generated source PDFs with pypdf (not the app backend)."""
from hashlib import sha256
import json
from pathlib import Path
from pypdf import PdfReader
from pypdf.errors import PdfReadError

ROOT = Path(__file__).resolve().parent


def verify():
    manifest = json.loads((ROOT / 'manifest.json').read_text())
    for name, expected in manifest['files'].items():
        path = ROOT / 'fixtures' / name
        assert sha256(path.read_bytes()).hexdigest() == expected['sha256'], name
        rejection = expected['expected_rejection']
        if rejection == 'invalid':
            try:
                PdfReader(path, strict=True)
            except PdfReadError:
                continue
            raise AssertionError(f'{name}: expected invalid file')
        reader = PdfReader(path, strict=True)
        if rejection == 'encrypted':
            assert reader.is_encrypted, name
            continue
        if rejection == 'forms':
            assert reader.get_fields()['example']['/V'] == 'Do not import'
            continue
        if rejection == 'limits':
            assert reader.pages[0].mediabox.width > 14400
            continue
        assert len(reader.pages) == len(expected['pages']), name
        for index, (page, spec) in enumerate(zip(reader.pages, expected['pages'])):
            for key, box in [('media_box', page.mediabox), ('crop_box', page.cropbox)]:
                assert all(abs(float(a) - b) < 0.0001 for a, b in zip(box, spec[key])), (name, index, key)
            assert page.rotation == spec['rotation'], (name, index, 'rotation')
            assert float(page.user_unit) == spec['user_unit'], (name, index, 'UserUnit')
            text = page.extract_text()
            for substring in spec['text_contains']:
                assert substring in text, (name, index, repr(substring), repr(text))
            if name == 'scan.pdf':
                assert not text and page.images, 'scan must have visible pixels and no PDF text'
        if name == 'static.pdf':
            assert len(reader.pages[0]['/Annots']) == 1
            assert reader.pages[0]['/Annots'][0].get_object()['/Subtype'] == '/Square'
            assert reader.pages[0]['/Resources']['/Font'], 'embedded fixture font missing'
        if name == 'crowded.pdf':
            assert len(reader.pages[0].get_contents().operations) > 15000
    print(f'PASS: {len(manifest["files"])} source fixtures (hashes, text, geometry, rejection structures)')


if __name__ == '__main__':
    verify()
