#!/usr/bin/env python3
"""Optional M1 rendered evidence checks (Pillow and pypdf required)."""
from pathlib import Path
from PIL import Image, ImageChops
from pypdf import PdfReader

root = Path(__file__).resolve().parent/'evidence'
for page in range(1,7):
    original=Image.open(root/f'native-authored-{page}.png').convert('RGB')
    untouched=Image.open(root/f'native-untouched-{page}.png').convert('RGB')
    assert original.size == untouched.size
    assert ImageChops.difference(original,untouched).getbbox() is None
    if page > 1:
        edited=Image.open(root/f'native-after-{page}.png').convert('RGB')
        assert ImageChops.difference(original,edited).getbbox() is None
original=Image.open(root/'formula-authored-1.png').convert('RGB')
untouched=Image.open(root/'formula-untouched-1.png').convert('RGB')
assert ImageChops.difference(original,untouched).getbbox() is None
assert ImageChops.difference(original,Image.open(root/'formula-edited-1.png').convert('RGB')).getbbox() is not None
reader=PdfReader(root/'native-authored.pdf')
text=reader.pages[1].extract_text()
for family in ['DejaVu Sans','DejaVu Serif','DejaVu Sans Mono']:
    for suffix in ['', ' Italic', ' Bold', ' Bold Italic']:
        assert family+suffix in text, family+suffix
for page in reader.pages:
    for ref in page['/Resources'].get('/Font',{}).values():
        font=ref.get_object()
        assert 'DejaVu' in str(font.get('/BaseFont')), font.get('/BaseFont')
        descriptor=font.get('/FontDescriptor')
        if descriptor:
            assert descriptor.get_object().get('/FontFile2'), 'Expected embedded TrueType'
print('PASS: pixel-identical untouched renders, unchanged adjacent pages, changed formula appearance, twelve DejaVu styles and embedded fonts')
