"""Build the ready-to-run source bundle and small source-only ZIP."""
import os
from pathlib import Path
import sys
from zipfile import ZipFile, ZIP_DEFLATED

root = Path(__file__).resolve().parent.parent
jar = root / 'backend' / 'target' / 'gymdesk.jar'
web = root / 'frontend' / 'dist' / 'gymdesk' / 'browser'
if not (web / 'index.html').exists():
    files = list((root / 'frontend' / 'dist').glob('*/browser/index.html'))
    if len(files) == 1:
        web = files[0].parent
for p in (jar, web / 'index.html'):
    if not p.is_file():
        sys.exit(f'Build required: {p.relative_to(root)}')

release = root / 'release'
release.mkdir(exist_ok=True)
skip_dirs = {'.git', '.angular', 'node_modules', 'dist', 'target', 'data', 'release', 'test-results', '__pycache__', 'run'}
skip_files = {'.env', '.DS_Store'}

def source_files():
    for parent, dirs, files in os.walk(root):
        dirs[:] = sorted(d for d in dirs if d not in skip_dirs)
        for n in sorted(files):
            p = Path(parent) / n
            if p.is_file() and not p.is_symlink() and n not in skip_files and (not n.startswith('.env.') or n == '.env.example') and not n.endswith(('.mv.db','.trace.db')):
                yield p

for zip_name, runnable in [('NadiOrbit-Windows.zip', True), ('NadiOrbit-Source.zip', False)]:
    target = release / zip_name
    with ZipFile(target, 'w', compression=ZIP_DEFLATED, compresslevel=6) as z:
        for p in source_files():
            z.write(p,p.relative_to(root))
        if runnable:
            z.write(jar,'run/gymdesk.jar')
            z.writestr('run/web/release.json', '{"version":"1.2.0"}\n')
            for p in sorted(web.rglob('*')):
                if p.is_file():
                    z.write(p,Path('run/web')/p.relative_to(web))
            for n in ('3rdpartylicenses.txt', 'prerendered-routes.json'):
                if (web.parent/n).is_file():
                    z.write(web.parent/n,'run/'+n)
            z.writestr('Start-NadiOrbit.cmd','@echo off\r\ncall "%~dp0scripts\\Start-GymDesk.cmd" %*\r\n')
            z.writestr('start-nadiorbit.sh','#!/usr/bin/env sh\nexec sh "$(dirname "$0")/scripts/start-gymdesk.sh" "$@"\n')
    with ZipFile(target) as z:
        assert not z.testzip()
    print(f'{zip_name}: {target.stat().st_size:,} bytes')
