#!/usr/bin/env python3
"""Create two tiny synthetic security probes from the native fixture; never a production codec."""
import base64
import gzip
import io
from pathlib import Path
import xml.etree.ElementTree as ET

from pypdf import PdfReader, PdfWriter

fixtures = Path(__file__).resolve().parent / 'fixtures'
xml = gzip.decompress((fixtures / 'formula-authored.xopp').read_bytes())
root = ET.fromstring(xml)
formula = root.find('page/layer/teximage')
writer = PdfWriter()
writer.clone_document_from_reader(PdfReader(io.BytesIO(base64.b64decode(formula.text))))
writer.add_js('throw new Error("Synthetic cache must remain inert")')
output = io.BytesIO()
writer.write(output)
formula.text = base64.b64encode(output.getvalue()).decode()
(fixtures / 'hostile-formula-action.xopp').write_bytes(gzip.compress(ET.tostring(root), mtime=0))

root = ET.fromstring(xml)
root.find('page/layer/teximage').set('text', r'\input{file:///synthetic-private-sentinel}')
(fixtures / 'untrusted-formula-source.xopp').write_bytes(gzip.compress(ET.tostring(root), mtime=0))
# Regeneration may differ between pypdf versions. Review and update checksums explicitly.
