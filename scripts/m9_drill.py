"""Small operator-only fixture in the harness's disposable synthetic stack.
Hosted confirmation/approval/RBAC remains covered by native browser m9.mjs, never bypassed in app code.
"""
import json
import uuid


def prepare(compose, env, request, expect):
    identity = 'http://localhost:8081'
    token = expect(200, request('POST', identity+'/realms/master/protocol/openid-connect/token',
        {'grant_type':'password','client_id':'admin-cli','username':env['KEYCLOAK_ADMIN_USER'],
         'password':env['KEYCLOAK_ADMIN_PASSWORD']}, form=True), 'operator-drill fixture control')['access_token']
    base = identity+'/admin/realms/bandup'
    name = 'operator-drill@example.invalid'
    expect(201, request('POST', base+'/users', {'username':name,'email':name,'enabled':False,
        'emailVerified':True,'firstName':'Synthetic','lastName':'Drill'}, token), 'disabled synthetic erasure identity')
    owner = expect(200, request('GET', base+'/users?username='+name, token=token), 'exact synthetic identity lookup')[0]['id']
    owner_sql = "convert_from(decode('"+owner.encode().hex()+"','hex'),'UTF8')"
    receipt, session, attempt, job, call = [str(uuid.uuid4()) for _ in range(5)]

    def sql(database, statement):
        compose('exec','-T','postgres','psql','-v','ON_ERROR_STOP=1','-U','postgres','-d',database,'-Atq','-c',statement,capture=True)

    sql('profile_db', "INSERT INTO learner_preference(owner_id) VALUES("+owner_sql+");"
        "INSERT INTO privacy_request(id,owner_id,owner_hash,kind,state) VALUES('"+receipt+"',"+owner_sql+",encode(sha256(convert_to("+owner_sql+",'UTF8')),'hex'),'DELETE','APPROVED');"
        "INSERT INTO privacy_step(request_id,service) SELECT '"+receipt+"',s FROM unnest(ARRAY['profile','content','practice','assessment','ai','identity','kafka','backups','provider','audit-financial']) s;"
        "INSERT INTO privacy_audit(id,request_id,actor_hash,action,reason) VALUES('"+str(uuid.uuid4())+"','"+receipt+"',repeat('0',64),'SYNTHETIC_FIXTURE','Operator drill only; hosted approval is tested separately in m9.mjs');")
    for subject in (owner_sql, "'other-synthetic-owner'"):
        sid, aid = (session, attempt) if subject == owner_sql else (str(uuid.uuid4()), str(uuid.uuid4()))
        sql('practice_db', "INSERT INTO practice_session(id,owner_id,mode,track) VALUES('"+sid+"',"+subject+",'GUIDED','Academic');"
            "INSERT INTO attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot) VALUES('"+aid+"','"+sid+"',"+subject+",'"+str(uuid.uuid4())+"','"+str(uuid.uuid4())+"',1,'writing.task2','Academic','WRITING_TASK_2','{}');"
            "INSERT INTO response(attempt_id,text) VALUES('"+aid+"','Synthetic owned response');")
    sql('ai_db', "INSERT INTO ai_job(id,owner_id,feature,attempt_id,payload,fingerprint,state,result) VALUES('"+job+"',"+owner_sql+",'COACH','"+attempt+"','{\"syntheticPrivateInput\":true}',repeat('1',64),'CANCELLED','{\"syntheticDerivedResult\":true}');"
        "INSERT INTO ai_quota_reservation(id,logical_job_id,owner_id,plan,feature,model,policy_ids,reserved_tokens,state) VALUES('"+call+"','"+job+"',"+owner_sql+",'UNKNOWN','COACH','simulated-test','{}',0,'UNKNOWN');"
        "INSERT INTO ai_call_usage(call_id,logical_job_id,owner_id,feature,model,provider,prompt_version,status,usage_quality) VALUES('"+call+"','"+job+"',"+owner_sql+",'COACH','simulated-test','fake','grounded-writing-v1','UNKNOWN','UNKNOWN');")
    sql('content_db', "CREATE TABLE ops_restore_probe(id int PRIMARY KEY,embedding vector(3));INSERT INTO ops_restore_probe VALUES(1,'[1,2,3]');")
    print('PASS isolated operator fixture: disabled identity, explicit test-only receipt, two owners, derived job, unknown usage ledger and vector', flush=True)
