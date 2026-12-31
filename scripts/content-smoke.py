"""Synthetic Content service acceptance using native Keycloak grants; no real corpus approval."""
import secrets, uuid

def actor_factory(request, expect, identity, admin_token):
    base=identity+'/admin/realms/bandup'
    resources=expect(200,request('GET',base+'/clients?clientId=bandup-content',token=admin_token),'lookup Content resource client')
    resource=resources[0]['id']
    def actor(name,role,grant):
        secret=secrets.token_urlsafe(24)
        body={'clientId':name,'secret':secret,'serviceAccountsEnabled':True,'standardFlowEnabled':False,'directAccessGrantsEnabled':False,
              'defaultClientScopes':['profile','roles','email'],'protocolMappers':[{'name':aud,'protocol':'openid-connect','protocolMapper':'oidc-audience-mapper',
              'config':{'included.custom.audience':aud,'access.token.claim':'true','id.token.claim':'false'}} for aud in ['bandup-api','bandup-content','bandup-bff']]}
        expect(201,request('POST',base+'/clients',body,admin_token),'create isolated Content actor')
        client=expect(200,request('GET',base+'/clients?clientId='+name,token=admin_token),'find isolated Content actor')[0]
        user=expect(200,request('GET',base+'/clients/'+client['id']+'/service-account-user',token=admin_token),'find Content actor subject')
        defaults=expect(200,request('GET',base+'/users/'+user['id']+'/role-mappings/realm',token=admin_token),'read Content actor defaults')
        if defaults:expect(204,request('DELETE',base+'/users/'+user['id']+'/role-mappings/realm',defaults,admin_token),'remove implicit Content actor grants')
        if role:
            role_data=expect(200,request('GET',base+'/roles/'+role,token=admin_token),'find Content actor realm role')
            expect(204,request('POST',base+'/users/'+user['id']+'/role-mappings/realm',[role_data],admin_token),'assign Content realm role')
        grant_data=expect(200,request('GET',base+'/clients/'+resource+'/roles/'+grant,token=admin_token),'find Content client grant')
        expect(204,request('POST',base+'/users/'+user['id']+'/role-mappings/clients/'+resource,[grant_data],admin_token),'assign Content client grant')
        issued=expect(200,request('POST',identity+'/realms/bandup/protocol/openid-connect/token',{'grant_type':'client_credentials','client_id':name,'client_secret':secret},form=True),'issue native scoped Content token')
        return issued['access_token'],user['id']
    return actor


def reviewed_source(request, expect, identity, gateway, admin_token):
    actor=actor_factory(request, expect, identity, admin_token)
    author,author_id=actor('content-test-author','CONTENT_AUTHOR','KNOWLEDGE_AUTHOR')
    reviewer,reviewer_id=actor('content-test-reviewer','CONTENT_REVIEWER','KNOWLEDGE_REVIEWER')
    publisher,_=actor('content-test-publisher',None,'KNOWLEDGE_PUBLISHER')
    def command(path,body,token,status=200,key=None):
        return expect(status,request('POST',gateway+'/api/v1'+path,body,token,extra_headers={'Idempotency-Key':str(key or uuid.uuid4())}),'Content '+path.rsplit('/',1)[-1])
    src=command('/admin/content/knowledge/sources',{'uri':'urn:bandup:test-only:content','title':'Synthetic test-only rights','author':'Synthetic test fixture',
        'allowedUses':['DISPLAY','EMBED','TEACH','GENERATE'],'license':'Synthetic fixture only','terms':'Disposable testing use only, not production corpus authorization','permissionRef':'Disposable test fixture, not real corpus permission','attribution':'Synthetic acceptance content','reviewerId':reviewer_id},author)
    command('/admin/content/knowledge/sources/'+src['id']+'/review',{'expectedVersion':0,'approved':True,'evidence':'Synthetic independent test identity, not an expert attestation'},reviewer)
    return command, author, reviewer, publisher, src, reviewer_id

def prepare(request, expect, identity, gateway, admin_token, m5_quota=None, with_speaking=False, performance_bank=None, coach_source=None, skills=False, exams=False, index_observer=None, topic_run=None):
    command, author, reviewer, publisher, src, reviewer_id = reviewed_source(request, expect, identity, gateway, admin_token)
    if exams:
        import skills_fixture
        return skills_fixture.publish_exams(command, author, reviewer, publisher, src, reviewer_id)
    if skills:
        import skills_fixture
        return skills_fixture.publish(command, author, reviewer, publisher, src, reviewer_id)
    item=command('/admin/content/items',{'sourceId':src['id'],'skillId':'writing.task2','track':'Academic','type':'WRITING_TASK_2','language':'en',
        'title':'Synthetic published transport practice','objective':'Support a position with reasons','difficulty':'test-only','prompt':'A fictional town can improve buses or widen roads. Discuss the options and give reasons for your position.',
        'minutes':40,'minWords':250,'reviewerId':reviewer_id},author)
    path='/admin/content/items/'+item['id']+'/versions/'+item['versionId']
    command(path+'/publish',{'expectedVersion':0,'reason':'Try bypassing review'},publisher,409)
    command(path+'/submit',{'expectedVersion':0,'reason':'Synthetic submit'},author)
    command(path+'/review',{'expectedVersion':1,'approved':True,'evidence':'Synthetic independent review only'},reviewer)
    command(path+'/publish',{'expectedVersion':2,'reason':'Publish in disposable acceptance database only'},publisher)
    listed=expect(200,request('GET',gateway+'/api/v1/admin/content/items',token=publisher),'publisher can list published revisions for retirement')
    assert any(row['id']==item['versionId'] and row['state']=='PUBLISHED' for row in listed)
    expect(200,request('GET',gateway+'/api/v1'+path,token=publisher),'publisher can inspect published revision')
    permissions=expect(200,request('GET',gateway+'/api/v1/admin/me/permissions',token=author),'Content author effective permissions')
    assert 'content:author' in permissions['permissions']
    # Native service token is accepted internally by Content but cannot bypass its method checks.
    command(path+'/retire',{'expectedVersion':3,'reason':'Author cannot retire'},author,403)
    print('PASS native Content roles, independent review, rights, publish and denied author retirement',flush=True)
    # The reviewed sample above is synthetic only; real candidate seeds stay UNKNOWN/DRAFT.
    actor=actor_factory(request, expect, identity, admin_token)
    seeder,_=actor('content-test-seeder','CONTENT_AUTHOR','KNOWLEDGE_AUTHOR')
    import importlib.util
    spec=importlib.util.spec_from_file_location('seed_import',__file__.replace('content-smoke.py','import-content-seeds.py'))
    module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
    seeds=module.run({'origin':gateway,'token':seeder,'reviewerId':reviewer_id})
    assert len(seeds['drafts'])==20 and seeds['reviewRequired']
    assert all(draft['state']=='DRAFT' for draft in seeds['drafts'])
    print('PASS candidate corpus imports 20 unreviewed drafts without publication',flush=True)
    spec=importlib.util.spec_from_file_location('m5_prepare',__file__.replace('content-smoke.py','m5-smoke.py'))
    m5=importlib.util.module_from_spec(spec);spec.loader.exec_module(m5)
    version=m5.prepare(request,expect,identity,gateway,admin_token,author,reviewer,publisher,src,reviewer_id,quota=m5_quota,coach_source=coach_source,index_observer=index_observer)
    if topic_run:
        from coach_topics import topic_publisher
        topic_run.publish_topic = topic_publisher(command, author, reviewer, publisher, reviewer_id,
            lambda *args: m5.publish_fixture(request,expect,gateway,author,reviewer,publisher,*args,index_observer=index_observer))
    if coach_source: item["coachVersionId"]=version
    if m5_quota is None:
        spec=importlib.util.spec_from_file_location('m6_prepare',__file__.replace('content-smoke.py','m6-smoke.py'))
        m6=importlib.util.module_from_spec(spec);spec.loader.exec_module(m6)
        item['m6Banks']=m6.prepare(command,author,reviewer,publisher,src,reviewer_id,item)
    if performance_bank:
        return performance_bank(command, author, reviewer, publisher, src, reviewer_id, item)
    if m5_quota is None:
        spec=importlib.util.spec_from_file_location('m7_prepare',__file__.replace('content-smoke.py','m7-smoke.py'))
        m7=importlib.util.module_from_spec(spec);spec.loader.exec_module(m7)
        item['m7Knowledge']=m7.prepare(request,expect,gateway,author,reviewer,publisher,src,reviewer_id)
    if with_speaking:
        spec=importlib.util.spec_from_file_location('speaking_prepare',__file__.replace('content-smoke.py','speaking-smoke.py'))
        speaking=importlib.util.module_from_spec(spec);spec.loader.exec_module(speaking)
        speaking.prepare(request,expect,gateway,command,author,reviewer,publisher,src,reviewer_id)
    item.update(sourceId=src['id'],reviewerId=reviewer_id)
    return item
