#!/usr/bin/env python3
"""Audit pinned PDFium release archives without loading native code."""
import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import tarfile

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
    parser.add_argument('archive_directory', type=Path)
    args = parser.parse_args()
    manifest=json.loads((Path(__file__).resolve().parents[2]/'engine/pdf/third_party/pdfium-downloads.json').read_text())
    report={'tag':manifest['tag'],'abis':{}}
    abis={'arm':'armeabi-v7a','arm64':'arm64-v8a','x86':'x86','x64':'x86_64'}
    for entry in manifest['assets']:
        path=args.archive_directory/entry['name']
        assert sha256(path.read_bytes()).hexdigest()==entry['sha256'], 'archive checksum mismatch'
        with tarfile.open(path) as archive:
            data=archive.extractfile('lib/libpdfium.so').read()
        name=entry['name'].removeprefix('pdfium-android-').removesuffix('.tgz')
        report['abis'][abis[name]]={'archive_sha256':entry['sha256'],'sha256':sha256(data).hexdigest(),**inspect_elf(data)}
    assert set(report['abis']) == {'arm64-v8a','armeabi-v7a','x86','x86_64'}
    assert all(not item['missing_public_symbols'] for item in report['abis'].values())
    print(json.dumps(report, indent=2))


if __name__ == '__main__':
    main()
