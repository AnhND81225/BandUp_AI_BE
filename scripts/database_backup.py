#!/usr/bin/env python3
"""Operator backup/isolated restore. No env-file access, named plaintext dumps or deployment volume deletion."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import tempfile
import time
from pathlib import Path

DATABASES = {'identity_db': 'identity_app', 'profile_db': 'profile_app',
             'content_db': 'content_app', 'practice_db': 'practice_app',
             'assessment_db': 'assessment_app', 'ai_db': 'ai_app'}
# Six app/identity DBs; the cluster maintenance DB contains no application records.
WRITERS = ['gateway', 'keycloak', 'learning-profile-service', 'content-service',
           'practice-service', 'assessment-service', 'ai-tutor-service']


def digest(path):
    with Path(path).open("rb") as handle:
        return hashlib.file_digest(handle, "sha256").hexdigest()


def checked(command, *, data=None, environment=None):
    result = subprocess.run(command, input=data, env=environment, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if result.returncode:
        raise RuntimeError('Database operation failed; inspect redacted operator diagnostics')
    return result.stdout


def backup(compose, destination, certificate, verify_snapshot=None, environment=None):
    def invoke(command, **kwargs):
        return checked(command, environment=environment, **kwargs)
    destination = Path(destination)
    destination.mkdir(mode=0o700, parents=False, exist_ok=False)
    records = []
    running = invoke(compose + ['ps', '--services', '--status', 'running']).decode().splitlines()
    active = [service for service in WRITERS if service in running]
    started = time.monotonic()
    try:
        if active:
            invoke(compose + ['stop', '-t', '30'] + active)
        if verify_snapshot:
            verify_snapshot()
        for database in DATABASES:
            target = destination / (database + '.dump.cms')
            descriptor = os.open(target, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
            with os.fdopen(descriptor, 'wb') as encrypted, tempfile.TemporaryFile() as diagnostics:
                dump = subprocess.Popen(compose + ['exec', '-T', 'postgres', 'pg_dump', '-U', 'postgres',
                                                  '--no-owner', '--no-acl', '-Fc', database],
                                        stdout=subprocess.PIPE, stderr=diagnostics, env=environment)
                try:
                    cipher = subprocess.run(['openssl', 'cms', '-encrypt', '-aes-256-gcm', '-binary',
                                             '-outform', 'DER', '-recip', str(certificate)],
                                            stdin=dump.stdout, stdout=encrypted, stderr=diagnostics)
                    dump.stdout.close()
                    if cipher.returncode or dump.wait():
                        raise RuntimeError('Encrypted backup incomplete; no restore receipt created')
                finally:
                    if dump.poll() is None:
                        dump.kill()
                        dump.wait()
            records.append({'database': database, 'file': target.name,
                            'sha256': digest(target)})
        manifest = {'format': 'bandup-backup-v1', 'databases': records,
                    'encryption': 'OpenSSL CMS AES-256-GCM', 'quiesced': True,
                    'seconds': round(time.monotonic() - started, 3),
                    'notice': 'No cluster password/role dump. Restore only into quarantine, then reapply current privacy tombstones before activation.'}
        with os.fdopen(os.open(destination/'manifest.json', os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), 'w') as handle:
            json.dump(manifest, handle, indent=2)
        return manifest
    finally:
        if active:
            invoke(compose + ['start'] + active)


def restore_quarantined(directory, container, private_key):
    """Only a labelled, network-less, empty target can receive a restore. Never drops a database."""
    info = json.loads(checked(['docker', 'inspect', container]))[0]
    if (info['HostConfig']['NetworkMode'] != 'none'
            or info['Config'].get('Labels', {}).get('bandup.restore-quarantine') != 'true'):
        raise ValueError('Restore target must be explicitly labelled quarantine with --network none')
    directory = Path(directory).resolve()
    manifest = json.loads((directory/'manifest.json').read_text())
    rows = manifest.get('databases', [])
    if manifest.get('encryption') != 'OpenSSL CMS AES-256-GCM' or manifest.get('format') != 'bandup-backup-v1' or {r.get('database') for r in rows} != set(DATABASES) or len(rows) != len(DATABASES):
        raise ValueError('Unknown or incomplete backup set')

    def sql(database, statement):
        return checked(['docker', 'exec', '-i', container, 'psql', '-v', 'ON_ERROR_STOP=1',
                        '-U', 'postgres', '-d', database, '-At'], data=statement.encode())

    if not sql('postgres', 'SHOW server_version').startswith(b'17.'):
        raise ValueError('Rehearsed restore requires PostgreSQL17')
    existing = sql('postgres', 'SELECT datname FROM pg_database').decode().splitlines()
    if set(existing) & set(DATABASES):
        raise ValueError('Target contains application databases; restore never overwrites them')
    for row in rows:
        database = row['database']
        file = directory / row['file']
        if row['file'] != database+'.dump.cms' or file.is_symlink() or file.parent != directory:
            raise ValueError('Invalid backup filename')
        with file.open('rb') as handle:
            if hashlib.file_digest(handle, 'sha256').hexdigest() != row['sha256']:
                raise ValueError('Backup ciphertext checksum mismatch')
    sql('postgres', 'REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;')
    started = time.monotonic()
    # No named plaintext backups. Use encrypted/volatile scratch storage for real restores;
    # anonymous private descriptors are closed on every failure path.
    for row in rows:
        database, owner = row['database'], DATABASES[row['database']]
        sql('postgres', 'CREATE ROLE '+owner+' NOLOGIN; CREATE DATABASE '+database+' OWNER '+owner+';')
        sql('postgres', 'REVOKE CONNECT ON DATABASE '+database+' FROM PUBLIC; GRANT CONNECT ON DATABASE '+database+' TO '+owner+';')
        with tempfile.TemporaryFile() as plain, tempfile.TemporaryFile() as diagnostics:
            decrypt = subprocess.run(['openssl', 'cms', '-decrypt', '-binary', '-inform', 'DER',
                                      '-in', str(directory/row['file']), '-inkey', str(private_key)],
                                     stdout=plain, stderr=diagnostics)
            if decrypt.returncode:
                raise ValueError('Backup authentication/decryption failed; target remains quarantined')
            plain.seek(0)
            toc_result = subprocess.run(['docker', 'exec', '-i', container, 'pg_restore', '-l'], stdin=plain, stdout=subprocess.PIPE, stderr=diagnostics)
            if toc_result.returncode:
                raise RuntimeError('Backup archive metadata could not be read')
            toc = toc_result.stdout.decode()
            extensions = re.findall(r' EXTENSION - (\w+) ', toc)
            if set(extensions) - {'vector', 'plpgsql'}:
                raise ValueError('Unreviewed extension in backup')
            if 'vector' in extensions:
                sql(database, 'CREATE EXTENSION IF NOT EXISTS vector;')
            # Extensions are installed by the operator; all application objects belong to the service role.
            filtered = '\n'.join(line for line in toc.splitlines()
                                 if ' EXTENSION ' not in line and ' COMMENT - EXTENSION ' not in line)
            toc_path = '/tmp/bandup-restore-list'
            checked(['docker', 'exec', '-i', container, 'sh', '-c', 'umask 077; cat > '+toc_path], data=filtered.encode())
            plain.seek(0)
            result = subprocess.run(['docker', 'exec', '-i', container, 'pg_restore', '--exit-on-error',
                                     '--no-owner', '--no-acl', '--role', owner, '--use-list', toc_path,
                                     '-U', 'postgres', '-d', database], stdin=plain,
                                    stdout=subprocess.DEVNULL, stderr=diagnostics)
            if result.returncode:
                raise RuntimeError('Restore failed; target remains isolated and must not be activated')
    return {'databases': len(rows), 'seconds': round(time.monotonic()-started, 3),
            'quarantined': True, 'applicationRolesCanLogin': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    save = commands.add_parser('backup')
    save.add_argument('--project', required=True)
    save.add_argument('--destination', required=True)
    save.add_argument('--recipient-certificate', required=True)
    load = commands.add_parser('restore-quarantine')
    load.add_argument('--directory', required=True)
    load.add_argument('--container', required=True)
    load.add_argument('--private-key', required=True)
    args = parser.parse_args()
    if args.command == 'backup':
        if not re.fullmatch('[a-z0-9][a-z0-9_-]{1,62}', args.project):
            raise ValueError('Explicit valid Compose project required')
        root = Path(__file__).resolve().parents[1]
        compose = ['docker', 'compose', '--env-file', '/dev/null', '-p', args.project,
                   '--profile', 'messaging', '-f', str(root/'infra/compose.yaml')]
        result = backup(compose, args.destination, args.recipient_certificate)
    else:
        result = restore_quarantined(args.directory, args.container, args.private_key)
    print(json.dumps(result, indent=2))


if __name__ == '__main__':
    main()
