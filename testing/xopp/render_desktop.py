#!/usr/bin/env python3
"""Fresh-process vendor rendering. Requires explicitly configured controlled environment."""
import argparse
import os
from pathlib import Path
import subprocess

parser = argparse.ArgumentParser()
parser.add_argument('--binary', required=True)
parser.add_argument('--output', required=True, type=Path)
args = parser.parse_args()
assert os.environ.get('PANGOCAIRO_BACKEND') == 'fc'
assert os.environ.get('FONTCONFIG_FILE'), 'Set a fontconfig file restricted to the repository fonts'
args.output.mkdir(parents=True, exist_ok=True)
fixtures = Path(__file__).resolve().parent / 'fixtures'
for name in ('native-authored', 'native-untouched', 'native-after', 'formula-authored',
             'formula-untouched', 'formula-edited', 'projection-candidate', 'attached', 'attachment-candidate'):
    result = subprocess.run([args.binary, '--create-pdf=' + str((args.output / (name+'.pdf')).resolve()),
                             str(fixtures / (name+'.xopp'))], capture_output=True, text=True, timeout=60)
    (args.output / (name+'.log')).write_text(result.stdout + result.stderr)
    if result.returncode:
        raise SystemExit(f'{name}: desktop failed with exit {result.returncode}')
    print(name, 'rendered')
