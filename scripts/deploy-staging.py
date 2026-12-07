#!/usr/bin/env python3
"""Validate or apply a reviewed immutable staging manifest. Never sources an env file."""
import argparse
import json
import os
import re
import subprocess
import tempfile
from pathlib import Path
from urllib.parse import urlsplit

APPLICATIONS={'gateway','learning-profile-service','content-service','practice-service','assessment-service','ai-tutor-service','frontend'}
IMAGES=APPLICATIONS|{'postgres','redis','keycloak','prometheus','alertmanager','grafana','alert-receiver'}
GATES={'tls','identity-role-upgrade','database-provisioning','kafka-acl','backup-restore','rollback-compatibility','owner-release-review'}


def validate(manifest):
    if not re.fullmatch('[a-f0-9]{40}',manifest.get('backendCommit','')):
        raise ValueError('Exact backend source commit required for service/incident correlation')
    if manifest.get('format')!='bandup-staging-v1' or manifest.get('privacyErasureCompatible') is not True:
        raise ValueError('Reviewed M9 privacy-compatible release required; old images may resurrect erased data')
    if set(manifest.get('images',{}))!=IMAGES:
        raise ValueError('Pin all7 application and7 infrastructure images')
    for image in manifest['images'].values():
        if not isinstance(image,str) or not re.fullmatch(r'[a-z0-9][a-z0-9./:_-]+@sha256:[a-f0-9]{64}',image):
            raise ValueError('Every image must use a reviewed immutable registry digest')
    if set(manifest.get('evidence',{}))!=GATES or any(not isinstance(v,str) or len(v.strip())<8 or 'REPLACE' in v for v in manifest['evidence'].values()):
        raise ValueError('Concrete owner-reviewed release evidence references required')
    for key in ('PUBLIC_ORIGIN','IDENTITY_ORIGIN','OIDC_ISSUER'):
        url=urlsplit(os.environ.get(key,''))
        if url.scheme!='https' or not url.hostname or url.username or url.password or url.query or url.fragment:
            raise ValueError('Runtime HTTPS origins/issuer required')
    if urlsplit(os.environ['OIDC_ISSUER']).path!='/realms/bandup':
        raise ValueError('Exact reviewed realm issuer required')
    if os.environ.get('KAFKA_ACL_REVIEWED')!='true' or not os.environ.get('KAFKA_BOOTSTRAP_SERVERS'):
        raise ValueError('Authenticated broker configuration and ACL review required')
    services={service:{'image':image} for service,image in manifest['images'].items()}
    for service in (APPLICATIONS-{'frontend'})|{'alert-receiver'}:
        services[service]['environment']={'BANDUP_RELEASE_VERSION':manifest['backendCommit']}
    return {'services':services}


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('manifest',type=Path)
    parser.add_argument('--apply',action='store_true',help='Operator only, after review of this exact manifest')
    parser.add_argument('--project',required=True)
    args=parser.parse_args()
    if not re.fullmatch('[a-z0-9][a-z0-9_-]{1,62}',args.project):raise ValueError('Explicit deployment project required')
    override=validate(json.loads(args.manifest.read_text()))
    root=Path(__file__).resolve().parents[1]
    # Compose JSON is valid YAML. Only image references enter this private temporary override.
    with tempfile.NamedTemporaryFile(mode='w',suffix='.json') as file:
        json.dump(override,file);file.flush()
        env=dict(os.environ,FRONTEND_IMAGE=override['services']['frontend']['image'])
        command=['docker','compose','--env-file','/dev/null','-p',args.project,'-f',str(root/'infra/compose.yaml'),'-f',str(root/'infra/compose.staging.yaml'),'-f',str(root/'infra/compose.frontend.yaml'),'-f',str(root/'infra/compose.observability.yaml'),'--profile','observability','-f',file.name]
        subprocess.run(command+['config','--quiet'],env=env,check=True)
        print('PASS immutable staging manifest and runtime Compose validation; no secrets printed')
        if args.apply:
            subprocess.run(command+['pull'],env=env,check=True)
            subprocess.run(command+['up','-d','--no-build','--wait','--wait-timeout','300'],env=env,check=True)
            print('Deployment readiness passed; authenticated smoke, human quality and production approval remain separate gates')

if __name__=='__main__':main()
