#!/usr/bin/env python3
"""Read-only structural and independently rendered appearance checks; needs pypdf/Pillow."""
from pathlib import Path
from PIL import Image, ImageChops
from pypdf import PdfReader
from pypdf.generic import ContentStream

ROOT = Path(__file__).resolve().parent / 'evidence'


def verify(mode):
    reader = PdfReader(ROOT / (mode + '.pdf'))
    images = []
    paints = []
    seen = set()

    def scan(stream, resources):
        if stream is not None:
            paints.extend(op for _, op in ContentStream(stream, reader).operations
                          if op in (b'f', b'f*', b'S', b's'))
        for key, ref in resources.get('/XObject', {}).items():
            obj = ref.get_object()
            if obj.get('/Subtype') == '/Image':
                images.append(str(key))
            elif obj.get('/Subtype') == '/Form' and id(obj) not in seen:
                seen.add(id(obj))
                scan(obj, obj.get('/Resources', {}))

    assert len(reader.pages) == 1
    for page in reader.pages:
        scan(page.get_contents(), page.get('/Resources', {}))
        for ref in page.get('/Annots', []):
            appearance = ref.get_object().get('/AP', {}).get('/N')
            if appearance:
                obj = appearance.get_object()
                scan(obj, obj.get('/Resources', {}))
    assert paints and not images, (mode, len(paints), images)
    return len(paints)


if __name__ == '__main__':
    for mode in ('VIEWING_PRINTING', 'WITH_ANNOTATIONS'):
        print(mode, 'vector paint operations:', verify(mode))
    first = Image.open(ROOT / 'VIEWING_PRINTING.png').convert('RGB')
    second = Image.open(ROOT / 'WITH_ANNOTATIONS.png').convert('RGB')
    assert ImageChops.difference(first, second).getbbox() is None
    print('Poppler renders of both PDF modes are pixel-identical; neither contains image XObjects.')
