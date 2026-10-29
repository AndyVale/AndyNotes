#!/usr/bin/env python3
"""Checks only the small trusted M1 corpus. NOT a bounded/untrusted XOPP codec."""
import base64
import gzip
import hashlib
import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent

def read(name):
    return ET.fromstring(gzip.decompress((ROOT / 'fixtures' / name).read_bytes()))

def structure(element):
    return (element.tag, sorted(element.attrib.items()), (element.text or '').strip(),
            [structure(child) for child in element])

def pages(name):
    return [structure(page) for page in read(name).findall('page')]

def cache(name):
    image = read(name).find('page/layer/teximage')
    return image, base64.b64decode(image.text)

def main():
    original = read('native-authored.xopp')
    assert pages('native-authored.xopp') == pages('native-untouched.xopp')
    assert pages('native-authored.xopp')[1:] == pages('native-after.xopp')[1:]
    assert original.find('page/layer/stroke').get('width') == '2.75'
    assert original.findall('page/layer/stroke')[1].get('width').split() == ['2.75','1.25','3.5','7.75']
    assert read('native-after.xopp').find('page/layer/stroke').get('color') == '#00aa44ff'
    assert original.find('page/layer/image').text == read('native-after.xopp').find('page/layer/image').text
    assert len(original.findall('page')) == 6
    assert len(original.findall('page')[1].findall('layer/text')) == 12
    a, ab = cache('formula-authored.xopp'); u, ub = cache('formula-untouched.xopp'); e, eb = cache('formula-edited.xopp')
    assert structure(a) == structure(u) and ab == ub
    assert a.get('text') == r'\frac{1}{2}+x^2' and e.get('text') == r'\frac{1}{3}+x^2'
    assert ab.startswith(b'%PDF-') and eb.startswith(b'%PDF-') and ab != eb
    probe = read('unsupported-desktop-saved.xopp')
    assert probe.get('app-source') is None and probe.find('page/layer/unknown-object') is None
    assert probe.find('page/layer/stroke').get('color') == '#193c90ff'
    assert probe.findall('page/layer/stroke')[2].get('color') == '#ffff007f'
    pdf = read('attached.xopp').findall('page/background')
    assert len(pdf) == 5 and pdf[0].get('filename') == 'background-source.pdf'
    assert [int(b.get('pageno')) for b in pdf] == list(range(1,6))
    assert all(b.get('filename') is None for b in pdf[1:])
    metadata = json.loads((ROOT/'fixtures/projection-candidate.metadata.json').read_text())
    projected = read('projection-candidate.xopp')
    fingerprint = lambda p: hashlib.sha256(ET.tostring(p.find('page'), encoding='utf-8')).hexdigest()
    assert fingerprint(projected) == metadata['fingerprint']
    # Any desktop source/style/geometry/order edit invalidates automatic restoration.
    projected.find('page/layer/text').text = 'Desktop changed content'
    assert fingerprint(projected) != metadata['fingerprint']
    assert fingerprint(read('projection-desktop-saved.xopp')) != metadata['fingerprint']
    manifest = json.loads((ROOT/'evidence/checksums.json').read_text())
    for relative, digest in manifest.items():
        assert hashlib.sha256((ROOT/relative).read_bytes()).hexdigest() == digest, relative
    print('PASS: desktop structures, widths, caches, edits, alpha normalization, PDF references, metadata invalidation, checksums')

if __name__ == '__main__':
    main()
