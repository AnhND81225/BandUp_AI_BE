"""Synthetic M6 bank fixtures. Called only inside the disposable acceptance harness."""
import base64
import uuid

def prepare(command, author, reviewer, publisher, source, reviewer_id, writing):
    banks=[]
    for kind,minutes,index in [('DIAGNOSTIC',5,0),('DIAGNOSTIC',15,1),('DIAGNOSTIC',30,2),('DIAGNOSTIC',60,3)]+[('TRANSFER',5,i) for i in range(4,7)]:
        words=['Students','Teachers','Researchers','Travellers','Writers','Readers','Neighbours']
        item=command('/admin/content/bank',{'sourceId':source['id'],'reviewerId':reviewer_id,'type':kind,
            'title':f'Synthetic {kind.lower()} {minutes}min {index}','skillId':'grammar.agreement','track':'Academic',
            'objective':'Synthetic subject-verb agreement practice','difficulty':'A2','minutes':minutes,
            'coverageReviewRef':'Synthetic exact-choice fixtures only, not production calibration','reviewAfterDays':30,'prerequisites':[],
            'questions':[{'id':'q1','skillId':'grammar.agreement','patternKey':'agreement','prompt':f'{words[index]} ___ together in this synthetic example.',
                'choices':['work','works'],'answer':0,'explanation':'Synthetic plural subject takes the plural verb form.','critical':False}],
            'writingTask':{'id':writing['id'],'versionId':writing['versionId']} if minutes==60 else None},author)
        path='/admin/content/items/'+item['id']+'/versions/'+item['versionId']
        command(path+'/submit',{'expectedVersion':0,'reason':'Synthetic answer key and coverage review'},author)
        command(path+'/review',{'expectedVersion':1,'approved':True,'evidence':'Independent test identity, no real expert attestation'},reviewer)
        command(path+'/publish',{'expectedVersion':2,'reason':'Publish synthetic bank in disposable database only'},publisher)
        banks.append(dict(item,type=kind,minutes=minutes))
    return banks

def run(request,expect,compose,gateway,learner,other,writing_attempt,publisher):
    import time
    def get(path,token=learner):return expect(200,request('GET',gateway+'/api/v1'+path,token=token),'M6 owned '+path.split('?')[0])
    def command(path,body,key=None,method='POST',status=200):return expect(status,request(method,gateway+'/api/v1'+path,body,learner,extra_headers={'Idempotency-Key':str(key or uuid.uuid4())}),'M6 '+path.rsplit('/',1)[-1])
    def wait(check,label):
        for _ in range(60):
            value=check()
            if value:return value
            time.sleep(1)
        raise RuntimeError('M6 timed out: '+label)
    wait(lambda:request('GET',gateway+'/api/v1/profile/dashboard',token=learner)[1].get('projection',{}).get('asOf'),'writing projection')
    # This uses a real scoped AI→Profile→AI job-binding/Practice relationship round trip, with fake provider only.
    thread=command('/ai/coach/threads',{'attemptId':writing_attempt,'kind':'COACH'})
    job=command('/ai/coach/threads/'+thread['id']+'/messages',{'text':'Explain the reviewed subject verb agreement rule.'},status=202)
    def coached():
        value=get('/ai/jobs/'+job['id'])
        if value['state'] in ['FAILED','REVIEW_NEEDED']:raise RuntimeError('M6 context coach failed: '+str(value.get('errorCode')))
        return value if value['state']=='COMPLETED' else None
    reply=wait(coached,'job-bound learner context')
    assert reply['result']['learnerContextNotice']=='CURRENT_AS_OF' and reply['result']['providerMode']=='SIMULATED'
    saved=get('/ai/coach/threads/'+thread['id'])['messages'][-1]
    assert saved['jobId']==job['id'] and saved['groundingStatus']=='GROUNDED'
    assert saved['citations']==reply['result']['citations'] and saved['citations']
    assert saved['providerMode']=='SIMULATED' and reply['result']['promptVersion']=='grounded-coach-v6.0'
    print('PASS M15 saved Coach citations and provider provenance',flush=True)
    # Match the synthetic writing objective so the deterministic provider cites this version.
    def publish(path, body, status=200):
        return expect(status, request('POST', gateway+'/api/v1/admin/content/knowledge/'+path,
            body, publisher, extra_headers={'Idempotency-Key': str(uuid.uuid4())}), 'Coach source '+path.split('/')[-1])

    rule = 'Support a position with reasons. Give a specific example for each reason.'
    upload = publish('uploads', {'fileName':'coach-position.txt', 'format':'txt',
        'base64':base64.b64encode(rule.encode()).decode()}, 202)

    def indexed():
        rows = get('/admin/content/knowledge/uploads', publisher)
        row = next(r for r in rows if r['id'] == upload['id'])
        assert row['state'] in ('PROCESSING', 'AVAILABLE'), 'Coach upload could not be indexed'
        return row if row['state'] == 'AVAILABLE' else None

    ready = wait(indexed, 'automatic Coach document indexing')
    assert ready['versionId'] == upload['versionId'] and ready['indexedChunks'] == ready['chunkCount'] == 1
    question = 'How can I support a position with reasons?'
    path = '/ai/coach/threads/'+thread['id']
    job = command(path+'/messages', {'text':question}, status=202)
    answer = wait(coached, 'Coach citation for the direct upload')['result']
    assert answer['providerMode'] == 'SIMULATED'
    citation = next(c for c in answer['citations'] if c['documentVersionId'] == ready['versionId'])
    assert citation['chunkId'] and citation['quote'] == 'Support a position with reasons.'
    before = get(path)['messages']
    assert before[-1]['jobId'] == job['id'] and before[-1]['citations'] == answer['citations']
    assert before[-1]['groundingStatus'] == 'GROUNDED' and before[-2]['text'] == question
    publish('sources/'+ready['sourceId']+'/revoke', {'expectedVersion':ready['sourceVersion'],
        'reason':'Revoke disposable Coach fixture after saving its citation'})
    after = get(path)['messages']
    assert after[-1]['jobId'] == job['id'] and after[-1]['groundingStatus'] == 'UNAVAILABLE'
    assert 'citations' not in after[-1] and after[-1]['text'] != before[-1]['text']
    assert after[-2]['text'] == question and after[-3]['citations'] == saved['citations']
    print('PASS same upload version and quote in Coach job and saved thread, revoked reply hidden, earlier source retained', flush=True)
    plans={}
    for minutes in [5,15,30,60]:
        p=command('/profile/plans',{'minutes':minutes});plans[minutes]=p
        assert sum(t['minutes'] for t in p['tasks'])<=minutes and p['tasks']
        assert p['tasks'][0]['minutes']==minutes
        expect(404,request('GET',gateway+'/api/v1/profile/plans/'+p['id'],token=other),'M6 plan ownership')
    plan=plans[5];task=plan['tasks'][0]
    session=command('/practice/sessions',{'mode':'INDEPENDENT','track':'Academic'})
    attempt=command('/practice/attempts',{'sessionId':session['id'],'contentId':task['content']['id'],'contentVersionId':task['content']['versionId']})
    assert attempt['text']=='' and all('answer' not in q and 'explanation' not in q for q in attempt['content']['questions'])
    plan=command('/profile/plans/'+plan['id']+'/tasks/'+task['id']+'/start',{'expectedVersion':plan['version'],'attemptId':attempt['id']})
    saved=command('/practice/attempts/'+attempt['id']+'/answers',{'answers':{'q1':1},'assisted':False,'writing':'','expectedRevision':0},method='PATCH')
    key=uuid.uuid4();first=command('/practice/attempts/'+attempt['id']+'/submit',{'expectedRevision':saved['revision']},key,status=202);again=command('/practice/attempts/'+attempt['id']+'/submit',{'expectedRevision':saved['revision']},key,status=202);assert first['eventId']==again['eventId']
    def assessed():
        status,value=request('GET',gateway+'/api/v1/assessments/by-attempt/'+attempt['id'],token=learner)
        if status==200 and value['status'] in ['FAILED','REVIEW_NEEDED']:raise RuntimeError('M6 objective assessment failed: '+str(value.get('errorCode')))
        return value if status==200 and value['status']=='COMPLETED' and value['projectionStatus']=='APPLIED' else None
    evaluation=wait(assessed,'objective assessment/projector')
    assert evaluation['feedback']['providerMode']=='DETERMINISTIC' and evaluation['feedback']['scoreEstimate'] is None
    expect(404,request('GET',gateway+'/api/v1/assessments/'+evaluation['id'],token=other),'M6 diagnostic assessment ownership')
    plan=get('/profile/plans/'+plan['id'])
    command('/profile/plans/'+plan['id']+'/tasks/'+task['id']+'/complete',{'expectedVersion':plan['version']})
    next_plan=command('/profile/plans',{'minutes':15});assert next_plan['id']==plans[15]['id'] and next_plan['version']>plans[15]['version'];assert any(t['content']['type']=='TRANSFER' for t in next_plan['tasks'])
    # Re-deliver the already-committed result through its owning outbox in this disposable project only.
    compose('exec','-T','postgres','psql','-U','postgres','-d','assessment_db','-c',"UPDATE outbox_event SET state='PENDING',next_attempt_at=now() WHERE aggregate_id='"+str(uuid.UUID(evaluation['id']))+"'",capture=True)
    time.sleep(3)
    count=compose('exec','-T','postgres','psql','-U','postgres','-d','profile_db','-Atc',"SELECT count(*) FROM assessment_evidence WHERE attempt_id='"+str(uuid.UUID(attempt['id']))+"'",capture=True)
    assert count.stdout.strip()==b'1'
    skills=get('/profile/skills')['items'];assert all(m['state']!='MASTERED' for skill in skills for m in skill['measurements'])
    print('PASS M6 signed job-bound owner context, 5/15/30/60 real plans, blank reviewed bank/immutable idempotent answers, deterministic grade→Kafka→Profile, ownership, replay and no premature mastery',flush=True)
    return plan['id']
