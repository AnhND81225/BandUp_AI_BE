#!/usr/bin/env python3
"""Create a missing personal-local env once. Never read/update an existing secret file."""
from pathlib import Path
import os
import secrets
import stat

ROOT = Path(__file__).resolve().parents[1]


def values(template):
    data = {}
    for line in template.splitlines():
        if line.strip() and not line.lstrip().startswith('#'):
            key, value = line.split('=', 1)
            if key in data:
                raise ValueError('Duplicate template variable: ' + key)
            data[key] = value
    for key in data:
        if key.endswith(('_PASSWORD', '_CLIENT_SECRET')) or key in (
            'MEDIA_SIGNING_KEY', 'MEDIA_S3_SECRET_KEY', 'GRAFANA_ADMIN_PASSWORD'
        ):
            data[key] = secrets.token_urlsafe(32)
    data['MEDIA_S3_ACCESS_KEY'] = 'BANDUP' + secrets.token_hex(7).upper()
    data['COMPOSE_PROJECT_NAME'] = 'bandup-local-' + secrets.token_hex(4)
    return data


def create(root):
    target = root / '.env'
    # Filename metadata only; never open a pre-existing file, including a symlink.
    if target.exists() or target.is_symlink():
        return False
    template = (root / '.env.example').read_text()
    data = values(template)
    rendered = []
    for line in template.splitlines():
        if line.strip() and not line.lstrip().startswith('#'):
            key = line.split('=', 1)[0]
            rendered.append(key + '=' + data[key])
        else:
            rendered.append(line)
    try:
        descriptor = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_EXCL, stat.S_IRUSR | stat.S_IWUSR)
    except FileExistsError:
        return False
    with os.fdopen(descriptor, 'w') as output:
        output.write('\n'.join(rendered) + '\n')
    return True


if __name__ == '__main__':
    if create(ROOT):
        print('Created a private local .env with internal secrets generated and provider keys blank. No values printed.')
    else:
        print('Existing .env preserved without opening it. Consult .env.example for supported variable names.')
