#!/usr/bin/env python3
"""Deterministic synthetic PDFs; no private notes or network inputs.

Run with the versions in requirements.txt. Expected text/geometry is specified
below independently of backend extraction, not learned from the reader under test.
"""
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path

from PIL import Image, ImageDraw
from pypdf import PdfReader, PdfWriter
from pypdf.annotations import Rectangle
from pypdf.generic import DecodedStreamObject, FloatObject, NameObject, RectangleObject
from reportlab.lib.utils import ImageReader
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

ROOT = Path(__file__).resolve().parent
OUT = ROOT / 'fixtures'
FONT = ROOT / 'fonts' / 'DejaVuSans.ttf'
pdfmetrics.registerFont(TTFont('FixtureSans', str(FONT)))
manifest = {'schema': 1, 'units': 'PDF default user units; physical points = units * UserUnit',
            'font_sha256': sha256(FONT.read_bytes()).hexdigest(), 'files': {}}


def sheet(width, height, title, lines=()):
    stream = BytesIO()
    c = canvas.Canvas(stream, pagesize=(width, height), invariant=1, pageCompression=1)
    c.setFont('FixtureSans', 15)
    c.setFillColorRGB(0.08, 0.20, 0.32)
    c.drawString(36, height - 44, title)
    c.setFont('FixtureSans', 11)
    c.setFillColorRGB(0.1, 0.1, 0.1)
    for index, line in enumerate(lines):
        c.drawString(36, height - 76 - index * 20, line)
    # Fiducials for crop/rotation/alignment checks and a known clear overlay region.
    for x, y in ((30, 30), (width - 30, 30), (30, height - 30), (width - 30, height - 30)):
        c.setStrokeColorRGB(0.15, 0.45, 0.65)
        c.line(x - 5, y, x + 5, y)
        c.line(x, y - 5, x, y + 5)
    c.setStrokeColorRGB(0.2, 0.5, 0.4)
    c.rect(36, 70, min(220, width - 72), 65, fill=0)
    c.save()
    return PdfReader(BytesIO(stream.getvalue())).pages[0]


def geometry(width, height, rotation=0, crop=None, user_unit=1, text=()):
    crop = crop or [0, 0, width, height]
    visible_w, visible_h = (crop[2] - crop[0]) * user_unit, (crop[3] - crop[1]) * user_unit
    if rotation in (90, 270):
        visible_w, visible_h = visible_h, visible_w
    return {'media_box': [0, 0, width, height], 'crop_box': crop, 'rotation': rotation,
            'user_unit': user_unit, 'display_points': [visible_w, visible_h],
            'text_contains': list(text)}


def write(name, writer, pages, rejection=None):
    writer.add_metadata({'/Producer': 'NoteTaking synthetic PDF fixtures',
                         '/CreationDate': 'D:20261024000000Z', '/ModDate': 'D:20261024000000Z'})
    buffer = BytesIO()
    writer.write(buffer)
    data = buffer.getvalue()
    (OUT / name).write_bytes(data)
    manifest['files'][name] = {'sha256': sha256(data).hexdigest(), 'bytes': len(data),
                               'pages': pages, 'expected_rejection': rejection}


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    w = PdfWriter()
    expected = []
    title = '1 - Text, vectors, and transparency'
    lines = ['Selectable PDF text remains text.', 'Café Ελληνικά Кириллица ﬁ ﬂ 😀',
             'Two columns follow below; no OCR is required.']
    page = sheet(595.2756, 841.8898, title, lines)
    # Add a second content stream with columns, graphics and transparent fills.
    b = BytesIO()
    c = canvas.Canvas(b, pagesize=(595.2756, 841.8898), invariant=1, pageCompression=1)
    c.setFillColorRGB(0.85, 0.9, 0.98)
    c.rect(32, 490, 530, 145, fill=1, stroke=0)
    c.setFillColorRGB(0.05, 0.15, 0.3)
    c.setFont('FixtureSans', 11)
    for x, heading in ((42, 'Left column'), (310, 'Right column')):
        c.drawString(x, 610, heading)
        c.drawString(x, 585, 'Text over vector graphics')
    c.setFillAlpha(0.35)
    c.setFillColorRGB(0.2, 0.65, 0.3)
    c.circle(180, 365, 55, fill=1, stroke=0)
    c.setFillColorRGB(0.25, 0.3, 0.85)
    c.circle(230, 365, 55, fill=1, stroke=0)
    c.save()
    page.merge_page(PdfReader(BytesIO(b.getvalue())).pages[0])
    # ReportLab 4.4.9 emits the scalar <1F600> instead of UTF-16BE for this
    # supplementary glyph. Repair this known generated font map so the fixture
    # itself tests valid surrogate handling, rather than a malformed CMap.
    for font_ref in page['/Resources']['/Font'].values():
        font = font_ref.get_object()
        cmap = font.get('/ToUnicode')
        if cmap is not None:
            data = cmap.get_object().get_data()
            if b'<1F600>' in data:
                fixed = DecodedStreamObject()
                fixed.set_data(data.replace(b'<1F600>', b'<D83DDE00>'))
                font[NameObject('/ToUnicode')] = fixed
    w.add_page(page)
    expected.append(geometry(595.2756, 841.8898, text=[title, *lines[:2], 'Left column', 'Right column']))
    # Asymmetric crops and all rotations expose incorrect swap/origin assumptions.
    for rotation in (0, 90, 180, 270):
        width, height = 420.25, 595.75
        label = f'Rotation {rotation} - fractional crop'
        p = sheet(width, height, label, ['Crop origin is (12.5, 22.25).'])
        p.cropbox = RectangleObject([12.5, 22.25, 401.125, 570.5])
        if rotation:
            p.rotate(rotation)
        w.add_page(p)
        expected.append(geometry(width, height, rotation, [12.5, 22.25, 401.125, 570.5], text=[label]))
    w.add_annotation(0, Rectangle(rect=(36, 210, 270, 250), interior_color='FFF2CC'))
    write('static.pdf', w, expected)

    # Original static annotations intentionally overlap the new Ink path on all
    # rotations. The app export must keep them underneath its vector handwriting.
    overlap=PdfWriter()
    for page in PdfReader(OUT / 'static.pdf').pages:
        overlap.add_page(page)
    for i,spec in enumerate(expected):
        l,b,r,t=spec['crop_box'];u=spec['user_unit'];rotation=spec['rotation']
        def raw(x,y):
            if rotation==90:return (l+y/u,b+x/u)
            if rotation==180:return (r-x/u,b+y/u)
            if rotation==270:return (r-y/u,t-x/u)
            return (l+x/u,t-y/u)
        corners=[raw(x,y) for x in (60,185) for y in (170,220)]
        xs,ys=zip(*corners)
        overlap.add_annotation(i,Rectangle(rect=(min(xs),min(ys),max(xs),max(ys)),interior_color='FFF2CC'))
    write('annotation-overlap.pdf',overlap,expected)

    w = PdfWriter()
    for rotation in (0, 90):
        p = sheet(300.5, 400.25, 'UserUnit 2.5', ['Physical size must include UserUnit.'])
        p[NameObject('/UserUnit')] = FloatObject(2.5)
        p.cropbox = RectangleObject([10.25, 15.5, 280.75, 380.125])
        if rotation:
            p.rotate(rotation)
        w.add_page(p)
    write('user-unit.pdf', w, [geometry(300.5, 400.25, r, [10.25, 15.5, 280.75, 380.125], 2.5,
                                          ['UserUnit 2.5']) for r in (0, 90)])

    # A scan has visible lettering but deliberately no PDF text operators.
    image = Image.new('RGB', (600, 800), 'white')
    draw = ImageDraw.Draw(image)
    draw.rectangle((40, 40, 560, 760), outline='#476887', width=3)
    draw.text((65, 90), 'IMAGE ONLY - NO EXTRACTABLE TEXT', fill='black')
    b = BytesIO()
    c = canvas.Canvas(b, pagesize=(300, 400), invariant=1, pageCompression=1)
    c.drawImage(ImageReader(image), 0, 0, width=300, height=400)
    c.save()
    w = PdfWriter()
    w.add_page(PdfReader(BytesIO(b.getvalue())).pages[0])
    write('scan.pdf', w, [geometry(300, 400)])

    b = BytesIO()
    c = canvas.Canvas(b, pagesize=(595, 842), invariant=1, pageCompression=1)
    c.setFont('FixtureSans', 13)
    c.drawString(30, 810, 'Crowded vector page: 5000 paths')
    for i in range(5000):
        x, y = 30 + (i % 100) * 5.3, 30 + (i // 100) * 15
        c.setStrokeColorRGB((i % 5) / 6, 0.3, 0.6)
        c.line(x, y, x + 3, y + 6)
    c.save()
    w = PdfWriter()
    w.add_page(PdfReader(BytesIO(b.getvalue())).pages[0])
    write('crowded.pdf', w, [geometry(595, 842, text=['Crowded vector page: 5000 paths'])])

    for name, password in (('encrypted.pdf', 'fixture-password'), ('encrypted-empty-password.pdf', '')):
        w = PdfWriter()
        w.add_page(sheet(300, 400, 'Encrypted fixture'))
        # Fixed RC4 test encryption avoids random salts; never used to protect real data.
        w.encrypt(password, owner_password='fixture-owner', algorithm='RC4-128')
        write(name, w, [], 'encrypted')

    b = BytesIO()
    c = canvas.Canvas(b, pagesize=(300, 400), invariant=1)
    c.setFont('Helvetica', 13)
    c.drawString(25, 360, 'Form rejection fixture')
    c.acroForm.textfield(name='example', x=25, y=300, width=200, height=30, value='Do not import')
    c.save()
    w = PdfWriter()
    w.clone_document_from_reader(PdfReader(BytesIO(b.getvalue())))
    write('form.pdf', w, [], 'forms')

    w = PdfWriter()
    w.add_blank_page(width=100000, height=100000)
    write('oversized.pdf', w, [], 'limits')

    for name, data in [('malformed.pdf', b'%PDF-1.7\nnot a document\n%%EOF\n'),
                       ('truncated.pdf', (OUT / 'static.pdf').read_bytes()[:128])]:
        (OUT / name).write_bytes(data)
        manifest['files'][name] = {'sha256': sha256(data).hexdigest(), 'bytes': len(data),
                                   'pages': [], 'expected_rejection': 'invalid'}
    (ROOT / 'manifest.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + '\n')
    print(f'Generated {len(manifest["files"])} synthetic PDFs')


if __name__ == '__main__':
    main()
