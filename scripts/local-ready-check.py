#!/usr/bin/env python3
"""Verify the personal-local compose overlays with generated in-memory fixtures and BLANK keys.
Never loads owner .env. Removes only this randomly named disposable project's volumes.
"""
import importlib.util
from stack_images import configure_images, remove_run_images
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import socket
import tempfile
import urllib.parse
import urllib.request

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('local_init',ROOT/'scripts/init-local.py')
setup=importlib.util.module_from_spec(spec);spec.loader.exec_module(setup)
ENV={k:v for k,v in os.environ.items() if k in ('PATH','HOME','DOCKER_HOST','DOCKER_CONTEXT','DOCKER_CONFIG','TMPDIR')}
ENV.update(setup.values((ROOT/'.env.example').read_text()))
assert ENV['OPENAI_API_KEY']==ENV['DEEPGRAM_API_KEY']==''
project='bandup-ready-check-'+secrets.token_hex(4)
BACKEND_ONLY='--backend-only' in sys.argv
TARGETS=['gateway','learning-profile-service','content-service','practice-service','assessment-service','ai-tutor-service','postgres','redis','keycloak','kafka','objectstore','mailpit'] if BACKEND_ONLY else []
configure_images(ENV, project)
ENV.update(COMPOSE_BAKE='false',COMPOSE_PARALLEL_LIMIT='1')
def port():
    with socket.socket() as probe:
        probe.bind(('127.0.0.1',0));return probe.getsockname()[1]
front,identity,gateway,mail=port(),port(),port(),port()
origin='http://localhost:'+str(front)
identity_origin='http://localhost:'+str(identity)
ENV.update(PUBLIC_ORIGIN=origin,IDENTITY_ORIGIN=identity_origin,OIDC_ISSUER=identity_origin+'/realms/bandup')
work=tempfile.TemporaryDirectory(prefix='bandup-ready-ports-')
override=Path(work.name)/'ports.yaml'
ports = [('frontend',front,8080),('keycloak',identity,8080),('gateway',gateway,8080),('mailpit',mail,8025)]
lines = ['services:', '  postgres:', f'    image: bandup-check/postgres-vector:{project}']
for name, host, container in ports:
    lines.append(f'  {name}:')
    if name == 'frontend':
        lines.append(f'    image: bandup-check/frontend:{project}')
    lines.append(f'    ports: !override ["127.0.0.1:{host}:{container}"]')
override.write_text('\n'.join(lines) + '\n')
COMPOSE=['docker' ,'compose','--env-file','/dev/null','-p',project,'--profile','messaging','-f',str(ROOT/'infra/compose.yaml'),'-f',str(ROOT/'infra/compose.media.yaml'),'-f',str(ROOT/'infra/compose.local.yaml'),'-f',str(override)]
def compose(*args):
    result=subprocess.run(COMPOSE+list(args),env=ENV,cwd=ROOT,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    if result.returncode:
        import re
        raw=result.stdout.decode(errors='replace')+result.stderr.decode(errors='replace')
        print('FAIL personal-local '+args[0]+'; error classes: '+','.join(sorted(set(re.findall(r'[\w.]+(?:Exception|Error)',raw)))),flush=True)
        raise RuntimeError('Personal-local compose operation failed; raw output withheld')
    return result.stdout

def request(url,data=None,token=None,form=False):
    headers={'Content-Type':'application/x-www-form-urlencoded' if form else 'application/json'}
    if token:headers['Authorization']='Bearer '+token
    body=(urllib.parse.urlencode(data).encode() if form else json.dumps(data).encode()) if data is not None else None
    with urllib.request.urlopen(urllib.request.Request(url,data=body,headers=headers),timeout=15) as response:
        return json.load(response)

try:
    config=json.loads(compose('config','--format','json'));services=config['services']
    for name in ('frontend','gateway','practice-service','objectstore','ai-tutor-service','keycloak','mailpit'):assert name in services
    assert not services['objectstore'].get('ports')
    for name in services:
        if name not in ('ai-tutor-service',):assert not services[name].get('environment',{}).get('DEEPGRAM_API_KEY')
    compose('up','-d','--build','--wait','--wait-timeout','300',*TARGETS)
    if BACKEND_ONLY:
        running=set(compose('ps','--services','--status','running').decode().split())
        assert running==set(TARGETS) and 'frontend' not in running
        assert request('http://localhost:'+str(gateway)+'/api/v1/auth/session')['authenticated'] is False
    else:
        with urllib.request.urlopen(origin+'/',timeout=10) as response:
            assert response.status==200 and 'microphone=(self)' in response.headers['Permissions-Policy']
    request('http://localhost:'+str(mail)+'/api/v1/messages')
    token=request(identity_origin+'/realms/master/protocol/openid-connect/token',{'grant_type':'password','client_id':'admin-cli','username':ENV['KEYCLOAK_ADMIN_USER'],'password':ENV['KEYCLOAK_ADMIN_PASSWORD']},form=True)['access_token']
    realm=request(identity_origin+'/admin/realms/bandup',token=token)
    assert realm['smtpServer']['host']=='mailpit' and realm['smtpServer']['port']=='1025'
    policies=compose('exec','-T','postgres','psql','-U','postgres','-d','ai_db','-Atc',"SELECT scope||':'||enabled||':'||max_requests||':'||version FROM ai_quota_policy ORDER BY scope")
    assert b'GLOBAL:true:100:1' in policies and b'PLAN:true:30:1' in policies
    # Personal-local blank keys honestly select disabled STT/text instead of fake success.
    count=compose('exec','-T','postgres','psql','-U','postgres','-d','ai_db','-Atc','SELECT count(*) FROM ai_call_usage')
    assert count.strip()==b'0'
    if BACKEND_ONLY:
        compose('stop',*TARGETS)
        assert not compose('ps','--services','--status','running').strip()
        compose('up','-d','--wait','--wait-timeout','300',*TARGETS)
        assert request('http://localhost:'+str(gateway)+'/api/v1/auth/session')['authenticated'] is False
        print('PASS backend-only: twelve healthy containers, no frontend, anonymous BFF, private S3, SMTP, blank keys/zero provider usage and stop/start with existing volumes',flush=True)
    else:
        print('PASS personal-local Docker app, same-origin microphone/CSP, private S3 network, imported Mailpit SMTP, bounded fresh policies and blank provider keys; no paid calls')
finally:
    down = subprocess.run(COMPOSE+['down','--volumes','--remove-orphans'],env=ENV,cwd=ROOT,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)

    work.cleanup()
    if down.returncode or not remove_run_images(ENV, project):
        print("Check disposable project cleanup: " + project, file=sys.stderr)
        if sys.exc_info()[0] is None:
            raise SystemExit(1)
