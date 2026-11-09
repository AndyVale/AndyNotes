#!/usr/bin/env python3
"""Inspect trusted synthetic exports; desktop parsing/rendering is performed independently."""
import gzip
import json
from pathlib import Path
import xml.etree.ElementTree as ET
from PIL import Image, ImageChops, ImageFilter
from pypdf import PdfReader
from pypdf.generic import ContentStream

ROOT = Path(__file__).parent

def vector_paints(name):
    reader = PdfReader(ROOT / name)
    assert len(reader.pages) == 1
    paints = 0
    seen = set()
    def scan(stream, resources):
        nonlocal paints
        if stream is not None:
            paints += sum(op in (b'f', b'f*', b'S', b's') for _, op in ContentStream(stream, reader).operations)
        for ref in resources.get('/XObject', {}).values():
            obj = ref.get_object()
            assert obj.get('/Subtype') != '/Image', name
            if id(obj) in seen:
                continue
            seen.add(id(obj))
            scan(obj, obj.get('/Resources', {}))
    page = reader.pages[0]
    scan(page.get_contents(), page.get('/Resources', {}))
    for ref in page.get('/Annots', []):
        normal = ref.get_object().get('/AP', {}).get('/N')
        if normal:
            obj = normal.get_object()
            scan(obj, obj.get('/Resources', {}))
    assert paints > 0
    return paints

def verify():
    counts = {name: vector_paints(name) for name in ('magic-v2-VIEWING_PRINTING.pdf', 'magic-v2-WITH_ANNOTATIONS.pdf', 'magic-v2-native.pdf')}
    viewing = Image.open(ROOT / 'viewing.png').convert('RGB')
    annotations = Image.open(ROOT / 'annotations.png').convert('RGB')
    native = Image.open(ROOT / 'native.png').convert('RGB')
    assert ImageChops.difference(viewing, annotations).getbbox() is None
    assert viewing.size == native.size
    def mask(image):
        return [min(pixel) < 180 for pixel in image.get_flattened_data()]
    a, b = mask(viewing), mask(native)
    expanded_a, expanded_b = mask(viewing.filter(ImageFilter.MinFilter(3))), mask(native.filter(ImageFilter.MinFilter(3)))
    coverage = [sum(x and y for x, y in zip(a, expanded_b)) / sum(a), sum(x and y for x, y in zip(b, expanded_a)) / sum(b)]
    assert min(coverage) > .99, coverage
    root = ET.fromstring(gzip.decompress((ROOT / 'magic-v2-projections.xopp').read_bytes()))
    strokes = root.findall('.//stroke')
    assert len(strokes) > 8
    assert all(s.get('tool') == 'pen' and len(s.get('width').split()) == 1 for s in strokes)
    assert any(len(s.text.split()) > 30 for s in strokes)  # Curved shaft remains native editable geometry.
    return {'vector_paints': counts, 'android_modes_pixel_identical': True,
            'native_coverage_with_one_pixel_tolerance': coverage, 'editable_native_strokes': len(strokes)}

if __name__ == '__main__':
    print(json.dumps(verify(), indent=2))
