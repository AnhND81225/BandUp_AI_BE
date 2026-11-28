#!/usr/bin/env python3
"""Verify ignore/tracking boundaries without opening secret-bearing files."""
import subprocess
from pathlib import PurePosixPath

tracked = subprocess.check_output(['git', 'ls-files', '-z']).decode().split('\0')
for name in filter(None, tracked):
    basename = PurePosixPath(name).name
    if basename.startswith('.env') and basename != '.env.example':
        raise SystemExit('FAIL: a secret-bearing env filename is tracked')
for name in ('.env', '.env.local', '.env.production', 'services/test/.env.staging', 'local.key'):
    result = subprocess.run(['git','check-ignore','--no-index','-q',name])
    if result.returncode:
        raise SystemExit('FAIL: ignore rule missing for '+name)
if subprocess.run(['git','check-ignore','--no-index','-q','.env.example']).returncode == 0:
    raise SystemExit('FAIL: template unexpectedly ignored')
print('PASS env/secret filenames are ignored and no secret env file is tracked')
