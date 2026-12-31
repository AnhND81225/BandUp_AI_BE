#!/usr/bin/env python3
"""Isolated local acceptance stack. No env-file reads/writes, no paid providers."""
import contextlib
from stack_images import configure_images, remove_run_images
import json
import os
import secrets
import subprocess
import time
import uuid
import urllib.error
import urllib.parse
import urllib.request
import http.cookiejar
import socket
import shutil
from concurrent.futures import ThreadPoolExecutor
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PROJECT = 'bandup-check-' + secrets.token_hex(4)
ENV = {k: v for k, v in os.environ.items() if k in ('PATH', 'HOME', 'DOCKER_HOST', 'DOCKER_CONTEXT', 'DOCKER_CONFIG', 'TMPDIR')}
for key in ('POSTGRES_ADMIN_PASSWORD', 'IDENTITY_DB_PASSWORD', 'PROFILE_DB_PASSWORD', 'CONTENT_DB_PASSWORD', 'PRACTICE_DB_PASSWORD', 'ASSESSMENT_DB_PASSWORD', 'AI_DB_PASSWORD', 'ASSESSMENT_SERVICE_CLIENT_SECRET', 'AI_TUTOR_SERVICE_CLIENT_SECRET', 'CONTENT_INDEXER_CLIENT_SECRET', 'PROFILE_SERVICE_CLIENT_SECRET', 'REDIS_PASSWORD', 'KEYCLOAK_ADMIN_PASSWORD', 'BFF_CLIENT_SECRET', 'OPS_MONITOR_CLIENT_SECRET', 'GRAFANA_ADMIN_PASSWORD'):
    ENV[key] = secrets.token_urlsafe(32)
ENV.update(KEYCLOAK_ADMIN_USER='local-check-admin', PUBLIC_ORIGIN='http://localhost:8080',
           IDENTITY_ORIGIN='http://localhost:8081', OIDC_ISSUER='http://localhost:8081/realms/bandup', SESSION_COOKIE_SECURE='false')
COMPOSE = ['docker', 'compose', '--env-file', '/dev/null', '-p', PROJECT, '--profile', 'messaging', '-f', str(ROOT/'infra/compose.yaml'), '-f', str(ROOT/'infra/compose.test.yaml')]
EXAMS = '--exam-e2e' in sys.argv
if EXAMS and sys.argv[1:] != ['--exam-e2e']:
    raise SystemExit('Run --exam-e2e alone')
VOICE_UI = '--speaking-e2e' in sys.argv
if VOICE_UI and sys.argv[1:] != ['--speaking-e2e']:
    raise SystemExit('Run --speaking-e2e alone')
SPEAKING_ONLY = '--speaking-only' in sys.argv or VOICE_UI
WITH_SPEAKING = '--speaking' in sys.argv or SPEAKING_ONLY or EXAMS
if WITH_SPEAKING:
    ENV.update(MEDIA_S3_ACCESS_KEY='TESTONLY'+secrets.token_hex(7).upper(), MEDIA_S3_SECRET_KEY=secrets.token_urlsafe(32), MEDIA_SIGNING_KEY=secrets.token_urlsafe(32))
    COMPOSE += ['-f',str(ROOT/'infra/compose.media.yaml'),'-f',str(ROOT/'infra/compose.speaking-test.yaml')]
configure_images(ENV, PROJECT)
ENV.update(COMPOSE_BAKE='false',COMPOSE_PARALLEL_LIMIT='1')
OPERATIONS_ONLY = '--operations-only' in sys.argv
PERFORMANCE = next((arg.split('=', 1)[1] for arg in sys.argv if arg.startswith('--k6=')), None)
WITH_OPERATIONS = '--operations' in sys.argv or OPERATIONS_ONLY or PERFORMANCE is not None
OPERATIONS_TEMP = None
if WITH_OPERATIONS:
    import tempfile
    OPERATIONS_TEMP = tempfile.TemporaryDirectory(prefix='bandup-ops-check-')
    secret_path = Path(OPERATIONS_TEMP.name)/'webhook-token'
    secret_path.write_text(secrets.token_urlsafe(32)); secret_path.chmod(0o644)
    ENV['OPS_WEBHOOK_SECRET_FILE'] = str(secret_path)
    with socket.socket() as probe:
        probe.bind(('127.0.0.1',0)); ENV['GRAFANA_PORT'] = str(probe.getsockname()[1])
    COMPOSE += ['-f',str(ROOT/'infra/compose.observability.yaml'),'--profile','observability']
if PERFORMANCE is not None:
    from k6 import benchmark
    benchmark.configure(PERFORMANCE, ENV, COMPOSE, PROJECT, ROOT)
GATEWAY_ORIGIN = ENV['PUBLIC_ORIGIN']
HTTP = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
FRONTEND = ROOT.parent/'BandUp_AI_FE'
FRONTEND_PROCESS = None
COACH = '--coach-e2e' in sys.argv
if COACH and sys.argv[1:] != ['--coach-e2e']:
    raise SystemExit('Run --coach-e2e alone')
ADAPTIVE = '--adaptive-e2e' in sys.argv
if ADAPTIVE and sys.argv[1:] != ['--adaptive-e2e']:
    raise SystemExit('Run --adaptive-e2e alone')
ONBOARDING = '--auth-onboarding' in sys.argv
SKILLS = '--skills-e2e' in sys.argv
ISOLATED_UI = COACH or ONBOARDING or SKILLS or VOICE_UI or EXAMS or ADAPTIVE
if SKILLS and sys.argv[1:] != ['--skills-e2e']:
    raise SystemExit('Run --skills-e2e alone')
if (SKILLS or EXAMS) and not shutil.which('say'):
    raise SystemExit('The speech fixture requires macOS say with the Daniel voice')
if ONBOARDING and sys.argv[1:] != ['--auth-onboarding']:
    raise SystemExit('Run --auth-onboarding alone')
WITH_FRONTEND = ISOLATED_UI or '--frontend' in sys.argv
with contextlib.ExitStack() as sockets:
    def loopback_port():
        sock = sockets.enter_context(socket.socket())
        sock.bind(('127.0.0.1', 0))
        return str(sock.getsockname()[1])
    ENV['MAIL_SINK_PORT'] = loopback_port()
    if WITH_FRONTEND:
        frontend_port = loopback_port()
        ENV['PUBLIC_ORIGIN'] = 'http://localhost:'+frontend_port
    if ISOLATED_UI:
        ENV.update(CHECK_GATEWAY_PORT=loopback_port(), CHECK_IDENTITY_PORT=loopback_port())
if ISOLATED_UI:
    GATEWAY_ORIGIN = 'http://localhost:'+ENV['CHECK_GATEWAY_PORT']
    ENV['IDENTITY_ORIGIN'] = 'http://localhost:'+ENV['CHECK_IDENTITY_PORT']
    ENV['OIDC_ISSUER'] = ENV['IDENTITY_ORIGIN']+'/realms/bandup'
    COMPOSE += ['-f', str(ROOT/'infra/compose.onboarding-test.yaml')]

def compose(*args, check=True, capture=False):
    return subprocess.run(COMPOSE + list(args), cwd=ROOT, env=ENV, check=check,
                          stdout=subprocess.PIPE if capture else None, stderr=subprocess.PIPE if capture else None)

def request(method, url, data=None, token=None, form=False, extra_headers=None, timeout=15):
    headers = {'Content-Type': 'application/x-www-form-urlencoded' if form else 'application/json'}
    headers.update(extra_headers or {})
    if token:
        headers['Authorization'] = 'Bearer ' + token
    if url.startswith(GATEWAY_ORIGIN + '/') and method not in ('GET','HEAD','OPTIONS'):
        csrf = request('GET', GATEWAY_ORIGIN + '/api/v1/auth/csrf')[1]
        headers[csrf['headerName']] = csrf['token']
    body = (urllib.parse.urlencode(data).encode() if form else json.dumps(data).encode()) if data is not None else None
    try:
        with HTTP.open(urllib.request.Request(url, data=body, headers=headers, method=method), timeout=timeout) as r:
            raw = r.read()
            return r.status, json.loads(raw) if raw else None
    except urllib.error.HTTPError as e:
        try:
            body = json.loads(e.read())
        except (ValueError, UnicodeError):
            body = None
        return e.code, body

def expect(status, result, label):
    if result[0] != status:
        raise RuntimeError(f'{label}: expected HTTP {status}, got {result[0]}')
    print('PASS ' + label, flush=True)
    return result[1]

def smoke(coach_run=None):
    gateway = GATEWAY_ORIGIN
    identity = ENV['IDENTITY_ORIGIN']
    admin = expect(200, request('POST', identity+'/realms/master/protocol/openid-connect/token',
        {'grant_type':'password','client_id':'admin-cli','username':ENV['KEYCLOAK_ADMIN_USER'], 'password':ENV['KEYCLOAK_ADMIN_PASSWORD']}, form=True), 'local identity admin')
    admin_expires_at = (time.time() + admin['expires_in']) * 1000
    token = admin['access_token']
    base = identity+'/admin/realms/bandup'
    # SMTP/action links are generated and consumed solely inside this disposable stack.
    expect(204, request('PUT', base, {'smtpServer':{'host':'mail-sink','port':'1025','from':'noreply@example.invalid','auth':'false','ssl':'false','starttls':'false'},
        'accessTokenLifespan':1800 if coach_run and coach_run.extended else 900 if coach_run and coach_run.quality else 300}, token), 'configure test-only email sink and short token TTL')
    import importlib.util
    spec = importlib.util.spec_from_file_location('content_smoke', ROOT/'scripts/content-smoke.py')
    content_smoke = importlib.util.module_from_spec(spec); spec.loader.exec_module(content_smoke)
    # Long M7 fixture preparation must not reuse the master's short access token.
    # Renew before the operation; never replay an Admin mutation after a 401.
    control_handle=token
    def control_request(method,url,data=None,token=None,form=False,extra_headers=None):
        if token==control_handle:
            refreshed=expect(200,request('POST',identity+'/realms/master/protocol/openid-connect/token',
                {'grant_type':'refresh_token','client_id':'admin-cli','refresh_token':admin['refresh_token']},form=True),'renew fixture control session')
            admin.update(refreshed)
            token=admin['access_token']
        if COACH and method == 'PATCH' and '/admin/ai/quotas/' in url:
            # Ensure the cold AI service accepts this actor before the first write.
            from rag_pilot_http import PilotHttp
            readiness = PilotHttp(request, gateway, {}).read(gateway+'/api/v1/admin/ai/usage/summary',token)
            expect(200, readiness, 'Coach budget readiness')
            if coach_run:
                coach_run.configure(request, expect, gateway, token)
        return request(method,url,data,token,form,extra_headers)
    coach_source = json.loads((ROOT/"scripts/fixtures/coach-writing.json").read_text())["source"] if COACH else None
    published_content = content_smoke.prepare(control_request, expect, identity, gateway, token, coach_source=coach_source, m5_quota=coach_run.quota if coach_run else ({} if SPEAKING_ONLY or COACH else None), with_speaking=WITH_SPEAKING, skills=SKILLS, exams=EXAMS, index_observer=coach_run.indexing if coach_run else None, topic_run=coach_run if coach_run and coach_run.extended else None)
    if coach_run:
        coach_run.stage = "browser-setup"
    if COACH:
        publisher, _ = content_smoke.actor_factory(control_request, expect, identity, token)(
            'coach-check-publisher', None, 'KNOWLEDGE_PUBLISHER')
    token=admin['access_token']
    admin_expires_at=(time.time()+admin['expires_in'])*1000
    if not coach_run:
        expect(204, request('PUT', base, {'accessTokenLifespan':15}, token), 'short learner TTL for actual renewal tests')
    password = secrets.token_urlsafe(24)
    expect(201,request('POST',base+'/users',{'username':'browser-check@example.invalid','email':'browser-check@example.invalid',
        'enabled':True,'emailVerified':True,'firstName':'Local','lastName':'Check',
        'credentials':[{'type':'password','temporary':False,'value':password}]},token),'create disposable browser account')
    browser_env = dict(ENV)
    chrome = Path('/Applications/Google Chrome.app/Contents/MacOS/Google Chrome')
    if chrome.is_file(): browser_env['BANDUP_TEST_CHROME'] = str(chrome)
    elif installed_chrome := shutil.which('google-chrome'):
        browser_env['BANDUP_TEST_CHROME'] = installed_chrome
    if WITH_FRONTEND and WITH_SPEAKING and not (VOICE_UI or EXAMS):
        screenshot=ROOT.parent.parent/'work/m10a-speaking-mobile.png'
        screenshot.parent.mkdir(parents=True,exist_ok=True)
        browser_env['BANDUP_M10A_SCREENSHOT']=str(screenshot)
    launch = coach_run.start_browser if coach_run else subprocess.Popen
    browser = launch(['node',str(ROOT/'scripts/browser/login.mjs')], env=browser_env,cwd=ROOT,
        stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True)
    browser.stdin.write(json.dumps({'extendedCoach':bool(coach_run and coach_run.extended),'qualityCoach':bool(coach_run and coach_run.quality),'liveCoach':bool(coach_run and coach_run.live),'coach':COACH,'adaptive':ADAPTIVE,'origin':ENV['PUBLIC_ORIGIN'],'username':'browser-check@example.invalid','password':password,
        'content':published_content,'ui':WITH_FRONTEND,'onboarding':ONBOARDING,'skills':SKILLS,'speaking':WITH_SPEAKING,'speakingOnly':SPEAKING_ONLY,'voiceUI':VOICE_UI,'exams':EXAMS,'identity':identity,'adminToken':token,'adminRefreshToken':admin['refresh_token'],'adminExpiresAt':admin_expires_at,'mailSink':'http://localhost:'+ENV['MAIL_SINK_PORT']})+'\n')
    browser.stdin.flush()
    try:
        for line in browser.stdout:
            if coach_run:
                coach_run.observe(line)
            if COACH and line.strip() == 'READY revoke coach source':
                path = '/api/v1/admin/content/knowledge/sources/'+published_content['sourceId']+'/revoke'
                revoked = expect(200, request('POST', gateway+path, {
                    'expectedVersion':1, 'reason':'End the disposable Coach evidence check'
                }, publisher, extra_headers={'Idempotency-Key':str(uuid.uuid4())}), 'withdraw synthetic evidence')
                assert revoked['state'] == 'REVOKED'
                browser.stdin.write('revoked\n'); browser.stdin.flush()
            elif coach_run and line.startswith('READY topic '):
                browser.stdin.write(json.dumps(coach_run.next_topic(line))+'\n')
                browser.stdin.flush()
            elif EXAMS and line.startswith('READY exam deadline '):
                # Limit the wait to a few seconds only in this run's disposable database.
                exam_id = uuid.UUID(line.split()[-1])
                sql = ("UPDATE exam_simulation SET expires_at=clock_timestamp()+interval '8 seconds' "
                       f"WHERE id='{exam_id}' AND state='ACTIVE' AND expires_at>clock_timestamp()+interval '8 seconds' RETURNING id")
                row = compose('exec', '-T', 'postgres', 'psql', '-U', 'postgres', '-d', 'practice_db',
                              '-Atq', '-c', sql, capture=True)
                assert row.stdout.decode().strip() == str(exam_id)
                browser.stdin.write('continue\n')
                browser.stdin.flush()
            elif line.strip() == 'READY gateway restart':
                compose('restart','gateway',capture=True)
                for _ in range(60):
                    try:
                        if request('GET',gateway+('/readyz' if WITH_OPERATIONS else '/actuator/health/readiness'))[0] == 200: break
                    except OSError: pass
                    time.sleep(1)
                browser.stdin.write('continue\n'); browser.stdin.flush()
            elif line.strip() == 'READY M9 incident':
                issued=expect(200,request('POST',identity+'/realms/bandup/protocol/openid-connect/token',{'grant_type':'client_credentials','client_id':'ops-monitor','client_secret':ENV['OPS_MONITOR_CLIENT_SECRET']},form=True),'issue scoped operational signal identity')
                import base64
                claims=json.loads(base64.urlsafe_b64decode(issued['access_token'].split('.')[1]+'=='))
                assert claims.get('azp')=='ops-monitor' and 'LEARNER' not in claims.get('realm_access',{}).get('roles',[])
                signal={'eventId':str(uuid.uuid4()),'service':'gateway','version':'local','code':'BACKUP_FAILED','severity':'WARNING'}
                for _ in range(2):
                    result=compose('exec','-T','ai-tutor-service','curl','--fail','--silent','--max-time','10','-H','Authorization: Bearer '+issued['access_token'],'-H','Content-Type: application/json','--data',json.dumps(signal),'http://localhost:8086/internal/ai/incidents',capture=True)
                    assert json.loads(result.stdout)['occurrences']==1
                browser.stdin.write('continue\n'); browser.stdin.flush()
            elif line.startswith(('PASS ', 'FAIL ')): print(line,end='',flush=True)
        browser.wait(timeout=30)
        if browser.returncode:
            # Never print browser call logs, action links, authorization codes or form values.
            raise RuntimeError('Real browser auth/profile acceptance failed; inspect using disposable accounts')
    finally:
        if browser.poll() is None:
            browser.stdin.close()
            try:
                browser.wait(timeout=10)
            except subprocess.TimeoutExpired:
                browser.kill()
                browser.wait()
    if SPEAKING_ONLY or ISOLATED_UI: return
    # The browser lifecycle can exceed the master's short access-token TTL.
    # Acquire a fresh fixture-control token; do not lengthen identity security settings.
    admin = expect(200, request('POST', identity+'/realms/master/protocol/openid-connect/token',
        {'grant_type':'password','client_id':'admin-cli','username':ENV['KEYCLOAK_ADMIN_USER'],
         'password':ENV['KEYCLOAK_ADMIN_PASSWORD']}, form=True), 'renew test fixture control identity')
    token = admin['access_token']
    expect(204, request('PUT', base, {'accessTokenLifespan':300}, token), 'restore normal test token TTL')
    # Renew disposable fixture credentials before dispatch, never replay a rejected mutation.
    # Aliases let long-running smoke modules retain their original subject handle.
    fixture_tokens = {}

    def issue_fixture(credentials, label):
        issued = expect(200, request(
            'POST', identity+'/realms/bandup/protocol/openid-connect/token',
            credentials, form=True), label)
        state = {'credentials': credentials, 'token': issued['access_token'],
                 'expires': time.time()+issued['expires_in']}
        fixture_tokens[state['token']] = state
        return state['token']

    fixture_tokens[token] = {
        'credentials': {'grant_type':'password', 'client_id':'admin-cli',
                        'username':ENV['KEYCLOAK_ADMIN_USER'],
                        'password':ENV['KEYCLOAK_ADMIN_PASSWORD']},
        'token':token, 'expires':time.time()+admin['expires_in'], 'master':True,
    }

    def fixture_request(method, url, data=None, token=None, form=False, extra_headers=None):
        state = fixture_tokens.get(token)
        if state:
            if time.time()+30 >= state['expires']:
                realm = 'master' if state.get('master') else 'bandup'
                issued = expect(200, request(
                    'POST', identity+'/realms/'+realm+'/protocol/openid-connect/token',
                    state['credentials'], form=True),
                    'renew disposable fixture token before dispatch')
                state.update(token=issued['access_token'], expires=time.time()+issued['expires_in'])
                fixture_tokens[state['token']] = state
            token = state['token']
        return request(method, url, data, token, form, extra_headers)

    def client(name, role=None):
        secret = secrets.token_urlsafe(24)
        body = {'clientId':name, 'secret':secret, 'serviceAccountsEnabled':True, 'standardFlowEnabled':False,
                'defaultClientScopes':['profile','roles','email'] if role else [],
                'directAccessGrantsEnabled':False, 'protocolMappers':[{'name':aud,'protocol':'openid-connect','protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':aud,'access.token.claim':'true','id.token.claim':'false'}} for aud in ['bandup-assessment','bandup-ai-tutor']]+[{'name':'practice-audience','protocol':'openid-connect','protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':'bandup-practice','access.token.claim':'true','id.token.claim':'false'}},{'name':'content-audience','protocol':'openid-connect','protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':'bandup-content','access.token.claim':'true','id.token.claim':'false'}},{'name':'api-audience','protocol':'openid-connect',
                'protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':'bandup-api','access.token.claim':'true','id.token.claim':'false'}}, {'name':'bff-audience','protocol':'openid-connect',
                'protocolMapper':'oidc-audience-mapper','config':{'included.client.audience':'bandup-bff','access.token.claim':'true','id.token.claim':'false'}}]}
        expect(201, request('POST',base+'/clients',body,token), 'create isolated smoke client')
        clients = expect(200,request('GET',base+'/clients?clientId='+name,token=token),'lookup smoke client')
        if role:
            account = expect(200,request('GET',base+'/clients/'+clients[0]['id']+'/service-account-user',token=token),'service account')
            defaults = expect(200,request('GET',base+'/users/'+account['id']+'/role-mappings/realm',token=token),'lookup default service account roles')
            if defaults:
                expect(204,request('DELETE',base+'/users/'+account['id']+'/role-mappings/realm',defaults,token),'remove implicit roles from test identity')
            assigned = expect(200,request('GET',base+'/roles/'+role,token=token),'lookup explicit test role')
            expect(204,request('POST',base+'/users/'+account['id']+'/role-mappings/realm',[assigned],token),'assign scoped test role')
        return issue_fixture({'grant_type':'client_credentials','client_id':name,'client_secret':secret}, 'issue real signed access token')
    learner = client('local-smoke-learner','LEARNER')
    other = client('local-smoke-other','LEARNER')
    denied = client('local-smoke-denied')
    for role in ('ADMIN','CONTENT_REVIEWER','CONTENT_AUTHOR'):
        scoped = client('local-smoke-'+role.lower(),role)
        expect(403,fixture_request('GET',gateway+'/api/v1/profile/me',token=scoped),role+' alone cannot read private learner profile')
        expect(403,fixture_request('GET',gateway+'/api/v1/practice/attempts?contentVersionId='+published_content['versionId'],token=scoped),role+' alone cannot read learner practice')
    expect(401, fixture_request('GET',gateway+'/api/v1/profile/me'),'anonymous denied')
    expect(401, fixture_request('GET',gateway+'/api/v1/profile/me',token='invalid'),'invalid token denied')
    expect(403, fixture_request('GET',gateway+'/api/v1/profile/me',token=denied),'wrong role denied by service')
    rate_token = client('local-smoke-rate','LEARNER')
    def capped_read(_):
        started=time.monotonic()
        req = urllib.request.Request(gateway+'/api/v1/profile/me', headers={'Authorization':'Bearer '+rate_token})
        try:
            with urllib.request.urlopen(req,timeout=15) as response: return response.status, None, time.monotonic()-started
        except urllib.error.HTTPError as error: return error.code, error.headers.get('Retry-After'), time.monotonic()-started
    load_started=time.monotonic()
    with ThreadPoolExecutor(max_workers=12) as executor:
        caps = list(executor.map(capped_read, range(125)))
    from collections import Counter
    status_counts=dict(Counter(status for status,_,latency in caps))
    assert sum(status==200 for status,_,latency in caps)==120, 'Gateway rate/load outcome mismatch: '+json.dumps(status_counts)
    assert all(status==200 or (status==429 and wait and int(wait)>0) for status,wait,latency in caps)
    elapsed=time.monotonic()-load_started
    admitted=sorted(latency*1000 for status,wait,latency in caps if status==200)
    print('MEASURE local authenticated HTTP '+json.dumps({'requests':len(caps),'admitted':len(admitted),'rejected429':len(caps)-len(admitted),'p50Ms':round(admitted[len(admitted)//2],2),'p95Ms':round(admitted[int(len(admitted)*.95)-1],2),'workers':12,'elapsedSeconds':round(elapsed,3),'admittedRps':round(len(admitted)/elapsed,2),'providerCalls':0,'productionSloClaim':False}),flush=True)
    print('PASS real Gateway shared abuse cap returns 429 and Retry-After',flush=True)
    original_owner = expect(200, fixture_request('GET', gateway+'/api/v1/profile/me', token=learner), 'fixture owner before renewal')['ownerId']
    # Exercise proactive renewal without weakening TTL or waiting for a rejected mutation.
    fixture_tokens[learner]['expires'] = 0
    renewed_owner = expect(200, fixture_request('GET', gateway+'/api/v1/profile/me', token=learner), 'fixture owner after renewal')['ownerId']
    assert original_owner == renewed_owner, 'Fixture renewal changed the authenticated subject'
    print('PASS proactively renewed signed fixture identity retains the same owner', flush=True)
    spec=importlib.util.spec_from_file_location('practice_smoke',ROOT/'scripts/practice-smoke.py')
    practice_smoke=importlib.util.module_from_spec(spec);spec.loader.exec_module(practice_smoke)
    practice_attempt=practice_smoke.run(fixture_request,expect,compose,gateway,learner,other,published_content)
    spec=importlib.util.spec_from_file_location('m5_smoke',ROOT/'scripts/m5-smoke.py')
    m5_smoke=importlib.util.module_from_spec(spec);spec.loader.exec_module(m5_smoke)
    m5_smoke.run(fixture_request,expect,compose,identity,gateway,token,learner,other,practice_attempt)
    spec=importlib.util.spec_from_file_location('m6_smoke',ROOT/'scripts/m6-smoke.py')
    m6_smoke=importlib.util.module_from_spec(spec);spec.loader.exec_module(m6_smoke)
    # Issue a fresh disposable publisher after the browser checks and token-lifetime drill.
    publisher, _ = content_smoke.actor_factory(fixture_request, expect, identity, token)(
        'coach-source-publisher', None, 'KNOWLEDGE_PUBLISHER')
    m6_plan=m6_smoke.run(fixture_request,expect,compose,gateway,learner,other,practice_attempt,publisher)
    spec=importlib.util.spec_from_file_location('m8_smoke',ROOT/'scripts/m8-smoke.py')
    m8_smoke=importlib.util.module_from_spec(spec);spec.loader.exec_module(m8_smoke)
    m8_smoke.run(fixture_request,expect,gateway,learner,other,practice_attempt,published_content,m6_plan)
    profile = expect(200,fixture_request('GET',gateway+'/api/v1/profile/me',token=learner),'JWT route through gateway')
    trace = '0af7651916cd43dd8448eb211c80319c'
    traced = expect(200,fixture_request('GET',gateway+'/api/v1/profile/me',token=learner,
        extra_headers={'traceparent':f'00-{trace}-b7ad6b7169203331-01','X-User-Id':'forged-owner'}),'traced gateway/profile request')
    assert traced['ownerId'] == profile['ownerId'], 'Client-controlled identity affected ownership'
    logs = compose('logs','--no-color','learning-profile-service',capture=True).stdout.decode()
    records = [json.loads(line[line.index('{'):]) for line in logs.splitlines() if '{' in line and 'Profile preferences read' in line]
    assert any(row.get('traceId') == trace for row in records), 'W3C trace did not reach the service log'
    print('PASS W3C trace propagation and structured redacted service logging',flush=True)
    expect(200,fixture_request('GET',gateway+'/api/v1/profile/me',token=other),'second learner isolation')
    assert profile['ownerId'] != fixture_request('GET',gateway+'/api/v1/profile/me',token=other)[1]['ownerId']
    preferences = {'name':'Local check learner','examTrack':'Academic','targetBand':7.5,'officialScore':None,
        'examDate':None,'timezone':'Asia/Ho_Chi_Minh','dailyMinutes':15,'interests':[], 'expectedRevision':profile['revision']}
    expect(200,fixture_request('PATCH',gateway+'/api/v1/profile/preferences',preferences,learner),'persist preferences with CSRF')
    expect(409,fixture_request('PATCH',gateway+'/api/v1/profile/preferences',preferences,learner),'stale revision rejected')
    assert fixture_request('GET',gateway+'/api/v1/profile/me',token=other)[1]['name'] == ''
    for _ in range(2):
        compose('exec','-T','postgres','psql','-U','postgres','-f','/docker-entrypoint-initdb.d/20-content.sql',capture=True)
    assert fixture_request('GET',gateway+'/api/v1/profile/me',token=learner)[1]['name']==preferences['name']
    print('PASS additive Content provisioning reruns preserve existing Profile data',flush=True)
    expect(403,fixture_request('GET',gateway+'/internal/private',token=learner),'internal route blocked')
    # Services have no published host ports.
    result = compose('ps','--format','json',capture=True)
    rows = [json.loads(line) for line in result.stdout.decode().splitlines() if line.strip()]
    for row in rows:
        if row.get('Service') in ('postgres','redis','learning-profile-service','content-service','practice-service','assessment-service','ai-tutor-service','kafka','objectstore'):
            assert not any(port.get('PublishedPort',0) for port in row.get('Publishers') or []), 'Internal container published a host port'
    print('PASS internal containers have no public ports',flush=True)
    isolated = compose('exec','-T','postgres','sh','-c',
        'PGPASSWORD="$PROFILE_DB_PASSWORD" psql -h 127.0.0.1 -U profile_app -d identity_db -c "SELECT 1"',check=False,capture=True)
    assert isolated.returncode != 0 and b'permission denied' in isolated.stderr, 'Cross-database connection was not denied'
    isolated_content = compose('exec','-T','postgres','sh','-c',
        'PGPASSWORD="$CONTENT_DB_PASSWORD" psql -h 127.0.0.1 -U content_app -d profile_db -c "SELECT 1"',check=False,capture=True)
    assert isolated_content.returncode != 0, 'Content role accessed Profile database'
    print('PASS database role isolation',flush=True)
    compose('stop','postgres',capture=True)
    started = time.monotonic()
    failure = expect(503,fixture_request('GET',gateway+'/api/v1/profile/me',token=learner),'database outage returns explicit 503')
    assert failure['code']=='SERVICE_TEMPORARILY_UNAVAILABLE' and failure['action']=='RETRY_REQUEST'
    assert failure['traceId'] and failure['retryable'] is True, 'Outage recovery metadata is missing'
    assert time.monotonic()-started < 8, 'Dependency failure was not bounded'
    for probe, expected in [('readiness','503'),('liveness','200')]:
        result = compose('exec','-T','learning-profile-service','curl','--silent','--max-time','8',
            '--output','/dev/null','--write-out','%{http_code}',f'http://localhost:{9090 if WITH_OPERATIONS else 8085}/actuator/health/{probe}',capture=True)
        assert result.stdout.decode() == expected, f'Unexpected {probe} status during database outage'
    print('PASS readiness reflects DB outage while process liveness stays healthy',flush=True)
    compose('restart','learning-profile-service','postgres',capture=True)
    for _ in range(60):
        try:
            result = fixture_request('GET',gateway+'/api/v1/profile/me',token=learner)
            if result[0] == 200:
                assert result[1]['ownerId'] == profile['ownerId']
                assert result[1]['name'] == preferences['name']
                recovered=expect(200,fixture_request('GET',gateway+'/api/v1/profile/plans/'+m6_plan,token=learner),'M6 plan survives DB/service restart')
                assert any(task['state']=='COMPLETED' for task in recovered['tasks'])
                print('PASS database/service restart recovery',flush=True)
                return
        except (OSError, RuntimeError):
            pass
        time.sleep(2)
    raise RuntimeError('Restart recovery failed')

if __name__ == '__main__':
    try:
        if WITH_FRONTEND:
            frontend_env = dict(ENV, NODE_ENV='production', PORT=str(frontend_port), BANDUP_GATEWAY_URL=GATEWAY_ORIGIN.replace('localhost','127.0.0.1'))
            subprocess.run(['npm','run','build'],cwd=FRONTEND,env=frontend_env,check=True)
            FRONTEND_PROCESS = subprocess.Popen(['node','--import','tsx','server.ts'],cwd=FRONTEND,env=frontend_env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        config=json.loads(compose('config','--format','json',capture=True).stdout)
        profile_environment=config['services']['learning-profile-service']['environment']
        assert profile_environment['KAFKA_BOOTSTRAP_SERVERS']=='kafka:9092' and profile_environment['SERVICE_CLIENT_ID']=='profile-worker'
        assert 'SERVICE_CLIENT_SECRET' not in config['services']['postgres']['environment'], 'Service credentials must remain scoped to their service'
        print('PASS M6 Profile broker/client configuration and service credential boundaries',flush=True)
        compose('up','-d','--build','--wait','--wait-timeout','300')
        if PERFORMANCE is not None:
            benchmark.run(PERFORMANCE, ENV, COMPOSE, request, expect, compose)
        elif not OPERATIONS_ONLY:
            smoke()
        if WITH_OPERATIONS and PERFORMANCE is None:
            import m9_drill
            m9_drill.prepare(compose,ENV,request,expect)
            import m9_smoke
            m9_smoke.run(COMPOSE, ENV, compose)
        print('PASS isolated foundation acceptance; no env files or paid providers used',flush=True)
    except Exception:
        diagnostic = compose('logs','--tail','80',check=False,capture=True)
        safe = diagnostic.stdout.decode(errors='replace') + diagnostic.stderr.decode(errors='replace')
        for key, value in ENV.items():
            if key.endswith('PASSWORD') or key.endswith('SECRET'): safe = safe.replace(value, '[redacted]')
        print('Acceptance failed; raw service logs withheld to protect signed links, transcripts and credentials.',flush=True)
        raise
    finally:
        try:
            if FRONTEND_PROCESS:
                FRONTEND_PROCESS.terminate()
                try:
                    FRONTEND_PROCESS.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    FRONTEND_PROCESS.kill()
                    FRONTEND_PROCESS.wait()
        finally:
            try:
                down = compose('down','--volumes','--remove-orphans',check=False,capture=True)
                if down.returncode or not remove_run_images(ENV, PROJECT):
                    print("Check disposable project cleanup: " + PROJECT, file=sys.stderr)
                    if sys.exc_info()[0] is None:
                        raise SystemExit(1)
            finally:
                if OPERATIONS_TEMP: OPERATIONS_TEMP.cleanup()
