#!/usr/bin/env python3
"""Controlled offline active-data erasure. Requires approved receipt and disabled/absent identity.
No environment-file access; never deletes deployment volumes or claims retained-copy erasure.
"""
import argparse
import hashlib
import json
import subprocess
import uuid
from pathlib import Path
from database_backup import WRITERS, checked

DATABASES = {'practice': 'practice_db', 'assessment': 'assessment_db',
             'ai': 'ai_db', 'content': 'content_db', 'profile': 'profile_db'}


def process(compose, request_id, environment=None):
    def invoke(command, **kwargs):
        return checked(command, environment=environment, **kwargs)
    request_id = str(uuid.UUID(str(request_id)))

    def sql(database, statement):
        return invoke(compose + ['exec', '-T', 'postgres', 'psql', '-v', 'ON_ERROR_STOP=1',
                                  '-U', 'postgres', '-d', database, '-Atq'], data=statement.encode()).decode().strip()

    running = invoke(compose + ['ps', '--services', '--status', 'running']).decode().splitlines()
    active = [service for service in WRITERS if service in running]
    # ponytail: offline maintenance; a per-subject online saga needs a separately reviewed scale requirement.
    freeze_started=False
    guards_ready=False
    try:
        if active:
            invoke(compose + ['stop', '-t', '30'] + active)
        row = sql('profile_db', "SELECT jsonb_build_object('owner',owner_id,'state',state,'kind',kind)::text FROM privacy_request WHERE id='" + request_id + "';")
        if not row:
            raise ValueError('Saved privacy receipt not found')
        receipt = json.loads(row)
        if receipt['kind'] != 'DELETE' or receipt['state'] not in ('APPROVED', 'PROCESSING', 'ACTIVE_DATA_ERASED', 'FAILED'):
            raise ValueError('Deletion must be explicitly approved before controlled processing')
        owner = receipt['owner']
        owner_sql = "convert_from(decode('" + owner.encode().hex() + "','hex'),'UTF8')"
        identity = sql('identity_db', "SELECT jsonb_build_object('enabled',u.enabled,'realm',r.name)::text FROM user_entity u JOIN realm r ON r.id=u.realm_id WHERE u.id=" + owner_sql + ";")
        if identity:
            identity = json.loads(identity)
            if identity['realm'] != 'bandup' or identity['enabled'] is not False:
                raise ValueError('Disable the exact identity and revoke sessions before processing')
        actor_hash = hashlib.sha256(b'controlled-cluster-operator').hexdigest()
        def audit(action, reason):
            # Constants and UUID only; no user-supplied SQL or raw learner content.
            sql('profile_db', "INSERT INTO privacy_audit(id,request_id,actor_hash,action,reason) VALUES('" + str(uuid.uuid4()) + "','" + request_id + "','" + actor_hash + "','" + action + "','" + reason + "');")
        sql('profile_db', "UPDATE privacy_request SET state='PROCESSING',version=version+1,updated_at=now(),error_code=NULL,export_until=NULL,export_lease_id=NULL WHERE id='" + request_id + "';")
        audit('PROCESSING', 'Approved receipt verified; identity disabled or absent; all writers quiesced')
        failed_service=None
        try:
            freeze_started=True
            for service,database in DATABASES.items():
                failed_service=service
                sql(database, "INSERT INTO privacy_tombstone(owner_hash,request_id) VALUES(encode(sha256(convert_to(" + owner_sql + ",'UTF8')),'hex'),'" + request_id + "') ON CONFLICT DO NOTHING;")
            guards_ready=True
            for service, database in DATABASES.items():
                failed_service=service
                result = json.loads(sql(database, "SELECT erase_privacy_subject('" + request_id + "'," + owner_sql + ")::text;"))
                if result['state'] not in ('ERASED', 'REVIEW_REQUIRED'):
                    raise ValueError('Unexpected service erasure state')
                sql('profile_db', "UPDATE privacy_step SET state='" + result['state'] + "',evidence_ref='controlled-db-transaction:" + request_id + "',updated_at=now() WHERE request_id='" + request_id + "' AND service='" + service + "';")
                audit('STEP_' + service.upper(), 'Service-owned transaction committed; retained scope requires independent review')
            failed_service=None
            sql('profile_db', "UPDATE privacy_step SET state='REVIEW_REQUIRED',evidence_ref='retained-scope-review-required',updated_at=now() WHERE request_id='" + request_id + "' AND service IN ('identity','kafka','backups','provider','audit-financial');")
            if not identity:
                sql('profile_db', "UPDATE privacy_step SET state='ERASED',evidence_ref='exact-identity-absence-verified',updated_at=now() WHERE request_id='" + request_id + "' AND service='identity';")
            # Never report full completion while shared provenance/retained copies remain unreviewed.
            sql('profile_db', "UPDATE privacy_request SET state='ACTIVE_DATA_ERASED',version=version+1,updated_at=now() WHERE id='" + request_id + "';")
            audit('ACTIVE_DATA_ERASED', 'Domain transactions completed; retained scopes remain explicitly pending independent review')
            return {'requestId': request_id, 'state': 'ACTIVE_DATA_ERASED', 'retainedScopesComplete': False}
        except Exception:
            if failed_service is not None:
                sql('profile_db', "UPDATE privacy_step SET state='FAILED',evidence_ref='controlled-step-incomplete',updated_at=now() WHERE request_id='"+request_id+"' AND service='"+failed_service+"';")
            sql('profile_db', "UPDATE privacy_request SET state='FAILED',version=version+1,error_code='PRIVACY_STEP_FAILED',updated_at=now() WHERE id='" + request_id + "';")
            audit('FAILED', 'Controlled processing incomplete; inspect saved service receipts before same-request resume')
            raise
    finally:
        if active and (not freeze_started or guards_ready):
            invoke(compose + ['start'] + active)
        elif active:
            raise RuntimeError('Erasure freeze preparation incomplete: writers intentionally remain stopped; operator must repair guards before resuming')


def main():
    import re
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project', required=True)
    parser.add_argument('--request', required=True, type=uuid.UUID)
    args = parser.parse_args()
    if not re.fullmatch('[a-z0-9][a-z0-9_-]{1,62}', args.project):
        raise ValueError('Explicit valid Compose project required')
    root = Path(__file__).resolve().parents[1]
    compose = ['docker', 'compose', '--env-file', '/dev/null', '-p', args.project,
               '--profile', 'messaging', '-f', str(root/'infra/compose.yaml')]
    print(json.dumps(process(compose, args.request)))


if __name__ == '__main__':
    main()
