#!/usr/bin/env python3
"""Verify recorded synthetic M2 evidence, not arbitrary input or production security."""
import hashlib
import json
from pathlib import Path

from PIL import Image, ImageChops
from pypdf import PdfReader

evidence = Path(__file__).resolve().parent / 'evidence'
record = json.loads((evidence / 'milestone-2-validation.json').read_text())
for relative, expected in record['artifacts_sha256'].items():
    assert hashlib.sha256((evidence / relative).read_bytes()).hexdigest() == expected, relative

native = PdfReader(evidence / 'milestone-2/native-viewing.pdf')
formula = PdfReader(evidence / 'milestone-2/formula-viewing.pdf')
assert len(native.pages) == 6 and len(formula.pages) == 1
forms = formula.pages[0]['/Resources']['/XObject']
assert forms and all(obj.get_object()['/Subtype'] == '/Form' for obj in forms.values())

def assert_no_raster(obj, visited):
    if hasattr(obj, 'idnum'):
        key = (obj.idnum, obj.generation)
        if key in visited:
            return
        visited.add(key)
    value = obj.get_object()
    assert value.get('/Subtype') != '/Image', 'Formula was rasterized'
    for nested in value.get('/Resources', {}).get('/XObject', {}).values():
        assert_no_raster(nested, visited)

for obj in forms.values():
    assert_no_raster(obj, set())
desktop = Image.open(evidence / 'formula-authored-1.png').convert('RGB')
android = Image.open(evidence / 'milestone-2/formula-1.png').convert('RGB')
assert desktop.size == android.size == (708, 1000)
assert ImageChops.difference(desktop, android).getbbox() == (707, 95, 708, 922)
assert all(item['failures'] == item['errors'] == 0 for item in record['local_checks']['unit_reports'].values())
assert record['devices']['API 33 PDF_Proof_API_33 phone emulator']['ContinuousPagesDeviceTest']['failures'] == 4
print('PASS: synthetic evidence hashes, PDF page structure, vector formula, desktop formula pixels; phone verification gap retained')
