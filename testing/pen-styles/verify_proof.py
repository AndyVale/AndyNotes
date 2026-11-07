#!/usr/bin/env python3
"""Structural checks of a small trusted synthetic corpus, not an import security boundary."""
import gzip
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent


def read(name):
    return ET.fromstring(gzip.decompress((ROOT / 'fixtures' / name).read_bytes()))


def verify():
    original = read('native-authored.xopp')
    edited = read('native-edited.xopp')
    assert original.attrib['fileversion'] == '4'
    pages = original.findall('page')
    assert len(pages) == 1 and float(pages[0].get('width')) == 400
    strokes = original.findall('.//stroke')
    changed = edited.findall('.//stroke')
    assert len(strokes) == 36 and len(changed) == 37
    assert [s.get('style') for s in strokes[:2]] == ['dash', 'dot']
    for stroke in strokes[:2]:
        assert list(map(float, stroke.get('width').split())) == [1, .5, 1, 2, 1, .5]
        assert stroke.get('capStyle') == 'round'
        assert len(stroke.text.split()) == 12
    expected = [(max(30, start), 130, min(330, start + 6), 130)
                for start in range(28, 329, 9)]
    marks = strokes[2:]
    assert [tuple(map(float, mark.text.split())) for mark in marks] == expected
    assert all(mark.get('style') is None and mark.get('width') == '1'
               and mark.get('capStyle') == 'round' for mark in marks)
    assert changed[0].get('color') == '#228844ff'
    assert strokes[0].text == changed[0].text
    assert {k: v for k, v in strokes[0].attrib.items() if k != 'color'} == {
        k: v for k, v in changed[0].attrib.items() if k != 'color'}
    for before, after in zip(strokes[1:], changed[1:36]):
        assert before.attrib == after.attrib and before.text == after.text
    mark_edit = read('native-mark-edited.xopp').findall('.//stroke')
    assert len(mark_edit) == len(strokes)
    assert mark_edit[2].get('color') == '#228844ff'
    for index, (before, after) in enumerate(zip(strokes, mark_edit)):
        assert before.text == after.text
        assert {k: v for k, v in before.attrib.items() if k != 'color' or index != 2} == {
            k: v for k, v in after.attrib.items() if k != 'color' or index != 2}
    point = list(map(float, changed[-1].text.split()))
    assert point[:2] == point[2:]  # documented synthetic stationary tap
    manifest = json.loads((ROOT / 'evidence' / 'validation.json').read_text())
    for relative, expected_digest in manifest['sha256'].items():
        assert hashlib.sha256((ROOT / relative).read_bytes()).hexdigest() == expected_digest, relative
    print('Verified native patterns, physical pressure widths, phase-2 editable marks, individual-mark edit, adjacent-edit preservation and checksums.')


if __name__ == '__main__':
    verify()
