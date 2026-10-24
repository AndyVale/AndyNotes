#!/usr/bin/env python3
"""Audit the exact upstream AAR without loading it. Output is reviewable JSON."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
from zipfile import ZipFile

EXPECTED_AAR = 'f80b8d2166f226e0ed0a50b7014cea91e297952c5e0ac158f10ff62c74d7e318'
REQUIRED = ['FPDF_LoadMemDocument64', 'FPDF_RenderPageBitmap', 'FPDFText_GetUnicode',
            'FPDFText_GetCharBox', 'FPDF_CreateNewDocument', 'FPDFPage_New',
            'FPDFPageObj_CreateNewPath', 'FPDFPath_MoveTo', 'FPDFPath_LineTo',
            'FPDFPath_Close', 'FPDFPath_SetDrawMode', 'FPDFPageObj_SetFillColor',
            'FPDFPage_InsertObject', 'FPDFPage_GenerateContent', 'FPDF_SaveAsCopy',
            'FPDF_ImportPages']


def inspect_elf(data):
    assert data[:4] == b'\x7fELF' and data[5] == 1, 'expected little-endian ELF'
    is64 = data[4] == 2
    phoff = struct.unpack_from('<Q' if is64 else '<I', data, 32 if is64 else 28)[0]
    phsize, phcount = struct.unpack_from('<HH', data, 54 if is64 else 42)
    alignment = []
    for index in range(phcount):
        at = phoff + phsize * index
        kind = struct.unpack_from('<I', data, at)[0]
        if kind == 1:
            alignment.append(struct.unpack_from('<Q' if is64 else '<I', data, at + (48 if is64 else 28))[0])
    shoff = struct.unpack_from('<Q' if is64 else '<I', data, 40 if is64 else 32)[0]
    shsize, shcount = struct.unpack_from('<HH', data, 58 if is64 else 46)
    sections = []
    for index in range(shcount):
        at = shoff + shsize * index
        kind = struct.unpack_from('<I', data, at + 4)[0]
        offset, size = struct.unpack_from('<QQ' if is64 else '<II', data, at + (24 if is64 else 16))
        link = struct.unpack_from('<I', data, at + (40 if is64 else 24))[0]
        entry_size = struct.unpack_from('<Q' if is64 else '<I', data, at + (56 if is64 else 36))[0]
        sections.append((kind, offset, size, link, entry_size))
    symbols = set()
    for kind, offset, size, link, entry_size in sections:
        if kind != 11:
            continue
        _, text_offset, text_size, _, _ = sections[link]
        table = data[text_offset:text_offset+text_size]
        for at in range(offset, offset+size, entry_size):
            name = struct.unpack_from('<I', data, at)[0]
            symbols.add(table[name:table.find(b'\0', name)].decode('ascii', errors='replace'))
    return {'bits': 64 if is64 else 32, 'load_alignment': alignment,
            'supports_16kb_elf': all(a >= 16384 for a in alignment),
            'missing_public_symbols': sorted(set(REQUIRED) - symbols)}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('aar', type=Path)
    args = parser.parse_args()
    assert sha256(args.aar.read_bytes()).hexdigest() == EXPECTED_AAR, 'wrong AAR'
    report = {'artifact': 'io.legere:pdfiumandroid-core:2.0.3', 'sha256': EXPECTED_AAR,
              'upstream_tag_commit': '92e6e42e2b886eb238a03b3574507b3d926e5cb5', 'abis': {}}
    with ZipFile(args.aar) as archive:
        for name in archive.namelist():
            if name.endswith('/libpdfium.so'):
                data = archive.read(name)
                report['abis'][name.split('/')[1]] = {'sha256': sha256(data).hexdigest(), **inspect_elf(data)}
    assert set(report['abis']) == {'arm64-v8a','armeabi-v7a','x86','x86_64'}
    assert all(not item['missing_public_symbols'] for item in report['abis'].values())
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
