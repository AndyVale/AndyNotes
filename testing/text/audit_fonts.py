#!/usr/bin/env python3
"""Verify packaged DejaVu hashes and regenerate deterministic cmap coverage."""
import hashlib
import json
import sys
from pathlib import Path
from fontTools.ttLib import TTFont
root = Path(__file__).resolve().parents[2] / 'engine/text/src/main/assets/fonts'
checksums = json.loads((root / 'checksums.json').read_text())
coverage = {}
for name, expected in checksums.items():
    assert hashlib.sha256((root / name).read_bytes()).hexdigest() == expected, name
    with TTFont(root / name) as font:
        assert '2.37' in font['name'].getDebugName(5), name
        points = sorted(font.getBestCmap())
    ranges = []
    for point in points:
        if ranges and point == ranges[-1] + 1:
            ranges[-1] = point
        else:
            ranges += [point, point]
    coverage[name] = ranges
if '--write' in sys.argv:
    (root / 'coverage.json').write_text(json.dumps(coverage, separators=(',', ':')) + '\n')
actual = json.loads((root / 'coverage.json').read_text())
assert actual == coverage, 'Regenerate coverage from audited fonts before committing.'
print('Verified 12 DejaVu 2.37 fonts and their Unicode coverage.')
