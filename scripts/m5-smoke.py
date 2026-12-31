"""M5 acceptance uses exclusively synthetic data and policies in the caller's disposable stack."""
import json, secrets, time, uuid

def budget_actor(request,expect,identity,gateway,admin_token):
    base=identity+'/admin/realms/bandup';name='m5-budget-'+uuid.uuid4().hex[:8];secret=secrets.token_urlsafe(24)
    client={'clientId':name,'secret':secret,'serviceAccountsEnabled':True,'standardFlowEnabled':False,'directAccessGrantsEnabled':False,'defaultClientScopes':['roles'],
        'protocolMappers':[{'name':aud,'protocol':'openid-connect','protocolMapper':'oidc-audience-mapper','config':{'included.custom.audience':aud,'access.token.claim':'true','id.token.claim':'false'}} for aud in ['bandup-api','bandup-bff','bandup-ai-tutor','bandup-assessment']]}
    expect(201,request('POST',base+'/clients',client,admin_token),'create isolated M5 budget actor')
    actor=expect(200,request('GET',base+'/clients?clientId='+name,token=admin_token),'find M5 actor')[0]
    user=expect(200,request('GET',base+'/clients/'+actor['id']+'/service-account-user',token=admin_token),'M5 actor subject')
    defaults=expect(200,request('GET',base+'/users/'+user['id']+'/role-mappings/realm',token=admin_token),'M5 actor implicit grants')
    if defaults:expect(204,request('DELETE',base+'/users/'+user['id']+'/role-mappings/realm',defaults,admin_token),'remove implicit M5 realm roles')
    resource=expect(200,request('GET',base+'/clients?clientId=bandup-admin',token=admin_token),'M5 admin resource')[0]
    role=expect(200,request('GET',base+'/clients/'+resource['id']+'/roles/AI_BUDGET_MANAGER',token=admin_token),'M5 explicit budget role')
    expect(204,request('POST',base+'/users/'+user['id']+'/role-mappings/clients/'+resource['id'],[role],admin_token),'assign isolated budget grant')
    return expect(200,request('POST',identity+'/realms/bandup/protocol/openid-connect/token',{'grant_type':'client_credentials','client_id':name,'client_secret':secret},form=True),'M5 budget token')['access_token']

def prepare(request,expect,identity,gateway,admin,author,reviewer,publisher,source,reviewer_id,quota=None,coach_source=None,index_observer=None):
    token=budget_actor(request,expect,identity,gateway,admin)
    return prepare_with_budget(request,expect,gateway,token,author,reviewer,publisher,source,reviewer_id,quota,coach_source,index_observer)

def prepare_with_budget(request,expect,gateway,token,author,reviewer,publisher,source,reviewer_id,quota=None,coach_source=None,index_observer=None):
    def command(path,body,who=token,method='POST',expected=200):return expect(expected,request(method,gateway+'/api/v1'+path,body,who,extra_headers={'Idempotency-Key':str(uuid.uuid4())}),'M5 '+path.rsplit('/',1)[-1])
    policy={'enabled':True,'maxRequests':1000,'maxTokens':10000000,'maxInputTokens':50000,'maxOutputTokens':2048,'maxConcurrent':10,'spendUsd':None,'reason':'Synthetic fake-provider allowance in disposable test stack only'}
    if quota:policy.update(quota)
    command('/admin/ai/quotas/00000000-0000-0000-0000-000000000001',dict(policy,expectedVersion=0),method='PATCH')
    for plan in ['DEFAULT','SYSTEM_INGEST']:command('/admin/ai/quotas',dict(policy,scope='PLAN',scopeKey=plan))
    return publish_fixture(request,expect,gateway,author,reviewer,publisher,source,reviewer_id,
                           'writing.task2','Agreement','Match subjects and verbs',coach_source or 'Plural subjects take matching verbs. Many students go to university. This is a synthetic plumbing fixture, not human-reviewed production knowledge.',index_observer=index_observer)

def publish_fixture(request,expect,gateway,author,reviewer,publisher,source,reviewer_id,skill,section,objective,text,index_observer=None):
    def command(path,body,who,expected=200):
        return expect(expected,request('POST',gateway+'/api/v1'+path,body,who,
                      extra_headers={'Idempotency-Key':str(uuid.uuid4())}),'M5 '+path.rsplit('/',1)[-1])
    title='Synthetic reviewed agreement explanation' if section=='Agreement' else 'Synthetic '+section
    doc=command('/admin/content/knowledge/documents',{'sourceId':source['id'],'skillId':skill,'track':'Academic','language':'en','title':title,'objective':objective,'reviewerId':reviewer_id,'chunks':[{'section':section,'text':text}]},author)
    path='/admin/content/knowledge/documents/'+doc['id']+'/versions/'+doc['versionId']
    command(path+'/submit',{'expectedVersion':0,'reason':'Synthetic fixture only'},author)
    command(path+'/review',{'expectedVersion':1,'approved':True,'evidence':'Synthetic independent identity for deterministic tests only'},reviewer)
    if index_observer: index_observer('index-submit')
    job=command(path+'/index',{'expectedVersion':2,'reason':'Index synthetic reviewed fixture'},publisher,expected=202)
    complete=False
    for _ in range(90):
        if index_observer: index_observer("index-status")
        jobs=expect(200,request('GET',gateway+'/api/v1/admin/content/knowledge/ingestion-jobs',token=publisher),'read synthetic ingestion status')
        state=next(j for j in jobs if j['id']==job['id'])
        if state['state']=='COMPLETED':complete=True;break
        if index_observer: index_observer("index-embedding")
        if state['state'] in ('FAILED','CANCELLED'):
            if index_observer: index_observer("index-embedding",state.get("error_code") or "OTHER")
            raise RuntimeError("Synthetic ingestion stopped")
        time.sleep(1)
    if not complete:
        if index_observer: index_observer('index-embedding','INDEX_WAIT_EXPIRED')
        raise RuntimeError('Synthetic ingestion timed out')
    if index_observer: index_observer('index-publish')
    command(path+'/publish',{'expectedVersion':3,'reason':'Publish complete index in disposable DB only'},publisher)
    print('PASS M5 native budget grants and synthetic-fixture embedding/index publication; provider mode is declared by the caller',flush=True)
    return doc['versionId']

def run(request,expect,compose,identity,gateway,admin,learner,other,attempt):
    assessment=None
    for _ in range(90):
        status,value=request('GET',gateway+'/api/v1/assessments/by-attempt/'+attempt,token=learner)
        if status==200 and value['status']=='COMPLETED':assessment=value;break
        if status==200 and value['status'] in ['FAILED','REVIEW_NEEDED']:raise RuntimeError('Synthetic assessment failed: '+str(value['errorCode']))
        time.sleep(1)
    assert assessment and assessment['feedback']['providerMode']=='SIMULATED'
    assert assessment['feedback']['scoreEstimate'] is None and assessment['feedback']['citations']
    expect(404,request('GET',gateway+'/api/v1/assessments/'+assessment['id'],token=other),'M5 other learner cannot read assessment')
    expect(403,request('GET',gateway+'/api/v1/admin/ai/usage/summary',token=learner),'M5 learner cannot read usage')
    # Replay the same event through the real broker; only the disposable Practice DB is touched.
    compose('exec','-T','postgres','psql','-U','postgres','-d','practice_db','-c',"UPDATE outbox_event SET state='PENDING',next_attempt_at=now() WHERE aggregate_id='"+str(uuid.UUID(attempt))+"'",capture=True)
    time.sleep(3)
    result=compose('exec','-T','postgres','psql','-U','postgres','-d','assessment_db','-Atc',"SELECT count(*) FROM evaluation WHERE attempt_id='"+str(uuid.UUID(attempt))+"'",capture=True)
    assert result.stdout.strip()==b'1','Duplicate Kafka event created another evaluation'
    budget=budget_actor(request,expect,identity,gateway,admin)
    usage=expect(200,request('GET',gateway+'/api/v1/admin/ai/usage/summary',token=budget),'M5 native redacted usage')
    assert usage['simulatedRequests']>=3 and usage['estimatedCostUsd'] is None and usage['unknownCostRequests']>=3
    metadata=expect(200,request('GET',gateway+'/api/v1/admin/ai/jobs',token=budget),'M5 redacted jobs')
    assert all('payload' not in job and 'result' not in job and 'owner_id' not in job for job in metadata)
    print('PASS M5 persisted grounded feedback, real Kafka dedup, owner isolation and metered redacted operations (simulated provider only)',flush=True)
