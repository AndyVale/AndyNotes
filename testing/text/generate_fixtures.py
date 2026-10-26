#!/usr/bin/env python3
"""Deterministic authoring fixtures; this is not an application XOPP codec."""
import gzip
import json
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parent
BODY = 'Typed text proof: café, naïve, città.\nGreek: α β γ Δ Ω. Symbols: ∑ ∞ ≠.\nExplicit lines: office fi fl ﬁ; e\u0301.'
root = ET.Element('xournal', creator='NoteTaking synthetic fixture', fileversion='4')
ET.SubElement(root, 'title').text = 'Synthetic uniform text compatibility proof'
expected = []
for family, name in [('SANS', 'DejaVu Sans'), ('SERIF', 'DejaVu Serif'), ('MONO', 'DejaVu Sans Mono')]:
    for bold in [False, True]:
        for italic in [False, True]:
            label = f'{family} bold={str(bold).lower()} italic={str(italic).lower()}'
            font = name + (' Bold' if bold else '') + (' Italic' if italic else '')
            page = ET.SubElement(root, 'page', width='595', height='842')
            ET.SubElement(page, 'background', type='solid', color='#ffffffff', style='plain')
            layer = ET.SubElement(page, 'layer', name='Uniform text')
            ET.SubElement(layer, 'text', font=font, size='14', x='36', y='48', color='#172554ff').text = label + '\n' + BODY
            expected.append({'font': font, 'text': label + '\n' + BODY, 'x': 36, 'y': 48, 'size': 14})
xml = ET.tostring(root, encoding='utf-8', xml_declaration=True)
(ROOT / 'uniform-text.xopp').write_bytes(gzip.compress(xml, mtime=0))
(ROOT / 'uniform-text.json').write_text(json.dumps(expected, ensure_ascii=False, indent=2) + '\n')
print('Wrote 12 synthetic uniform-style pages.')
