#!/usr/bin/env python3
"""Owner-run, opt-in paid assessment or M15 Coach smoke. Never run from CI/agent or accept a key in argv/files."""
import socket,contextlib,getpass,importlib.util,io,json,os,subprocess,sys,time,uuid
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]

def load(name,file):
    spec=importlib.util.spec_from_file_location(name,ROOT/'scripts'/file);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module

CASE = json.loads((ROOT/'scripts/fixtures/coach-writing.json').read_text())

def isolated_stack(*, paid=True):
    local=load('local_check_paid','local-check.py')
    local.PROJECT=local.PROJECT.replace('bandup-check-','bandup-paid-check-' if paid else 'bandup-rag-sim-')
    local.COMPOSE[local.COMPOSE.index('-p')+1]=local.PROJECT
    local.configure_images(local.ENV, local.PROJECT)
    if paid:
        local.COMPOSE+=['-f',str(ROOT/'infra/compose.paid-check.yaml')]
    with socket.socket() as gateway, socket.socket() as auth:
        gateway.bind(('127.0.0.1', 0))
        auth.bind(('127.0.0.1', 0))
        local.ENV.update(CHECK_GATEWAY_PORT=str(gateway.getsockname()[1]),
                         CHECK_IDENTITY_PORT=str(auth.getsockname()[1]))
        if local.ENV['MAIL_SINK_PORT'] in (local.ENV['CHECK_GATEWAY_PORT'], local.ENV['CHECK_IDENTITY_PORT']):
            with socket.socket() as mail:
                mail.bind(('127.0.0.1', 0))
                local.ENV['MAIL_SINK_PORT']=str(mail.getsockname()[1])
    local.GATEWAY_ORIGIN='http://localhost:'+local.ENV['CHECK_GATEWAY_PORT']
    identity='http://localhost:'+local.ENV['CHECK_IDENTITY_PORT']
    local.ENV.update(PUBLIC_ORIGIN=local.GATEWAY_ORIGIN, IDENTITY_ORIGIN=identity,
                     OIDC_ISSUER=identity+'/realms/bandup')
    return local

def check_coach(post, get, attempt, version):
    thread = post('/ai/coach/threads', {'attemptId': attempt, 'kind': 'COACH'})
    path = '/ai/coach/threads/' + thread['id']
    job = post(path + '/messages', {'text': CASE['question']}, 202)
    for _ in range(120):
        result = get('/ai/jobs/' + job['id'])
        if result['state'] == 'COMPLETED':
            break
        if result['state'] not in ('QUEUED', 'RUNNING'):
            raise RuntimeError('Coach stopped before completion. No automatic retry.')
        time.sleep(1)
    else:
        raise RuntimeError('Coach wait expired. No automatic retry.')
    reply = next((m for m in get(path)['messages']
                  if m['role'] == 'ASSISTANT' and m['jobId'] == job['id']), {})
    proof = result.get('result') or {}
    if (reply.get('providerMode') != 'OPENAI' or reply.get('groundingStatus') != 'GROUNDED'
            or proof.get('providerMode') != 'OPENAI' or proof.get('groundingStatus') != 'GROUNDED'
            or proof.get('promptVersion') != 'grounded-coach-v6.0'
            or not reply.get('citations') or reply['citations'] != proof.get('citations')
            or not reply.get('text') or reply['text'] != proof.get('reply')):
        raise RuntimeError('Saved Coach reply or evidence could not be verified.')
    for citation in reply['citations']:
        quote = (citation.get('quote') or '').strip()
        if (not version or citation.get('documentVersionId') != version or not citation.get('chunkId')
                or len(quote.split()) < 3 or quote not in CASE['source']):
            raise RuntimeError('Coach citation did not match the indexed reference. Do not retry.')
    first, period, explanation = reply['text'].partition('.')
    sentence = ' '.join(first.strip(' *_"“').split()) + period
    if sentence.casefold() != CASE['answer'].casefold() or not explanation.strip(' *_"” \n'):
        raise RuntimeError('Coach evidence matched but the first sentence or explanation needs review. Do not retry.')
    print('PASS OpenAI Coach saved reply, reference sentence and indexed evidence')
    print(json.dumps({'case': CASE['id'], 'jobId': job['id'], 'sources': len(reply['citations']), 'model': proof.get('resolvedModel')}))
    return 0

def main():
    if sys.argv[1:]==['--check']:
        text=(ROOT/'infra/compose.paid-check.yaml').read_text()
        assert 'OPENAI_API_KEY: ${OPENAI_API_KEY:?' in text and 'SPRING_PROFILES_ACTIVE: local-paid-check' in text
        print('PASS owner-run paid smoke entry point; no key/file access, provider call or container action performed')
        return 0
    coach = sys.argv[1:] == ['--coach']
    if sys.argv[1:] and not coach:raise RuntimeError('Use --coach or no arguments. Enter keys only at the hidden terminal prompt.')
    print('Selected test', 'M15 guided Writing Coach' if coach else 'Writing assessment')
    if not sys.stdin.isatty() or not sys.stderr.isatty():raise RuntimeError('Run directly in your own Terminal; hidden key entry requires a TTY')
    print('This creates an isolated local stack and uses synthetic fixtures only.')
    print('Maximum: 3 provider calls (2 embeddings + 1 structured response, max2048 output tokens).')
    print('No automatic paid retry; tokens can be billed even if the response fails. Numeric bands stay disabled.')
    print('Set an appropriate OpenAI project budget first. The test removes only its own containers/volumes afterward.')
    local=isolated_stack()
    model=input('Supported Responses/Structured Outputs model ID [gpt-6.2-sol]: ').strip() or 'gpt-6.2-sol'
    if len(model)>120 or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._' for c in model):raise RuntimeError('Use a model ID, not a URL or credential')
    if input('Type RUN 3 PAID CALLS to approve this one test: ').strip()!='RUN 3 PAID CALLS':
        print('Cancelled before key entry or provider access');return 0
    key=getpass.getpass('OpenAI API key (hidden; never written to a file): ').strip()
    if not key or any(c.isspace() for c in key):raise RuntimeError('A non-empty API key without whitespace is required')
    local.ENV.update(OPENAI_API_KEY=key,OPENAI_TEXT_MODEL=model)
    original=local.compose
    # Do not print child output or environment-expanded Compose config. Exceptions never include raw values.
    def compose(*args,check=True,capture=False):
        result=original(*args,check=False,capture=True)
        if check and result.returncode:raise RuntimeError('Disposable stack operation failed. No secret diagnostics were printed; preserve this terminal summary for review.')
        return result
    local.compose=compose
    def expect(status,result,label):
        if result[0]!=status:raise RuntimeError(f'{label}: expected HTTP{status}, received HTTP{result[0]}; no response payload was printed')
        return result[1]
    gateway=local.GATEWAY_ORIGIN;identity=local.ENV['IDENTITY_ORIGIN'];started=False
    try:
        compose('config','--quiet');print('Building and starting the isolated stack…');started=True
        compose('up','-d','--build','--wait','--wait-timeout','300')
        admin=expect(200,local.request('POST',identity+'/realms/master/protocol/openid-connect/token',{'grant_type':'password','client_id':'admin-cli','username':local.ENV['KEYCLOAK_ADMIN_USER'],'password':local.ENV['KEYCLOAK_ADMIN_PASSWORD']},form=True),'test identity admin')['access_token']
        content=load('paid_content_smoke','content-smoke.py')
        # The prepare helper has no learner AI jobs; only one chunk embedding can be invoked here.
        with contextlib.redirect_stdout(io.StringIO()):
            task=content.prepare(local.request,expect,identity,gateway,admin,coach_source=CASE['source'] if coach else None,m5_quota={'maxRequests':3,'maxTokens':60000,'maxConcurrent':1,'reason':'Owner-run maximum three paid calls on synthetic fixtures only'})
        print('Synthetic knowledge embedded and indexed.')
        # Synthetic learner client never receives any service, admin or provider credential.
        name='paid-smoke-learner';secret=uuid.uuid4().hex;base=identity+'/admin/realms/bandup'
        client={'clientId':name,'secret':secret,'serviceAccountsEnabled':True,'standardFlowEnabled':False,'directAccessGrantsEnabled':False,'defaultClientScopes':['roles'],'protocolMappers':[{'name':aud,'protocol':'openid-connect','protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':aud,'access.token.claim':'true','id.token.claim':'false'}} for aud in ['bandup-api','bandup-bff','bandup-content','bandup-practice',('bandup-ai-tutor' if coach else 'bandup-assessment')]]}
        expect(201,local.request('POST',base+'/clients',client,admin),'synthetic learner client')
        actor=expect(200,local.request('GET',base+'/clients?clientId='+name,token=admin),'synthetic client lookup')[0]
        user=expect(200,local.request('GET',base+'/clients/'+actor['id']+'/service-account-user',token=admin),'synthetic learner subject')
        defaults=expect(200,local.request('GET',base+'/users/'+user['id']+'/role-mappings/realm',token=admin),'synthetic grants')
        if defaults:expect(204,local.request('DELETE',base+'/users/'+user['id']+'/role-mappings/realm',defaults,admin),'remove implicit grants')
        role=expect(200,local.request('GET',base+'/roles/LEARNER',token=admin),'learner role')
        expect(204,local.request('POST',base+'/users/'+user['id']+'/role-mappings/realm',[role],admin),'assign synthetic learner role')
        token=expect(200,local.request('POST',identity+'/realms/bandup/protocol/openid-connect/token',{'grant_type':'client_credentials','client_id':name,'client_secret':secret},form=True),'synthetic learner token')['access_token']
        def post(path,body,status=200):return expect(status,local.request('POST',gateway+'/api/v1'+path,body,token,extra_headers={'Idempotency-Key':str(uuid.uuid4())}),path)
        session=post('/practice/sessions',{'mode':'GUIDED','track':'Academic'})
        attempt=post('/practice/attempts',{'sessionId':session['id'],'contentId':task['id'],'contentVersionId':task['versionId']})
        essay=CASE['draft'] if coach else 'A fictional town should improve its buses. Many student goes to university by bus, and reliable public transport can reduce delays. Better routes may help residents reach jobs. Widening roads could help some journeys, but it may require space that the town needs for other purposes. I would compare costs and improve the busiest bus routes first.'
        saved=expect(200,local.request('PATCH',gateway+'/api/v1/practice/attempts/'+attempt['id']+'/draft',{'text':essay,'expectedRevision':0},token),'save synthetic essay')
        if coach:
            def get(path):
                return expect(200, local.request('GET', gateway+'/api/v1'+path, token=token), 'Coach read')
            return check_coach(post, get, attempt['id'], task['coachVersionId'])
        post('/practice/attempts/'+attempt['id']+'/submit',{'expectedRevision':saved['revision']},202)
        result=None
        for _ in range(120):
            status,value=local.request('GET',gateway+'/api/v1/assessments/by-attempt/'+attempt['id'],token=token)
            if status==200 and value['status'] in ('COMPLETED','FAILED','REVIEW_NEEDED','CANCELLED'):result=value;break
            time.sleep(1)
        if not result:raise RuntimeError('Assessment still pending after the bounded wait. Do not rerun automatically; check the attempt reference: '+attempt['id'])
        if result['status']!='COMPLETED':raise RuntimeError('Paid smoke stopped without retry: '+str(result.get('errorCode') or result['status'])+'; attempt '+attempt['id'])
        assert result['feedback']['providerMode']=='OPENAI' and result['feedback']['scoreEstimate'] is None
        print('PASS real OpenAI → reviewed synthetic retrieval → persisted structured feedback; numeric grading remains disabled')
        # Return only non-secret receipt metadata, never keys, prompts or raw provider output.
        print(json.dumps({'attemptId':attempt['id'],'assessmentId':result['id'],'status':result['status'],'model':result['feedback']['model'],'resolvedModel':result['feedback'].get('resolvedModel'),'scoreStatus':result['feedback']['scoreStatus']}))
        return 0
    finally:
        cleanup=compose('down','--volumes','--remove-orphans',check=False) if started else None
        local.ENV.pop('OPENAI_API_KEY',None);key=None
        if cleanup and (cleanup.returncode or not local.remove_run_images(local.ENV, local.PROJECT)):raise RuntimeError('Check cleanup of '+local.PROJECT+'. Do not retry the paid check.')
        if started:print('Disposed the dedicated test stack.')

if __name__=='__main__':
    try:raise SystemExit(main())
    except KeyboardInterrupt:print('\nStopped; no automatic paid retry');raise SystemExit(130)
    except Exception as error:
        # Only the program's fixed safe diagnostics are printed; never a traceback/provider response.
        print(str(error) if type(error) is RuntimeError else 'Paid smoke could not complete. Review the safe status and do not automatically retry.',file=sys.stderr)
        raise SystemExit(1)
