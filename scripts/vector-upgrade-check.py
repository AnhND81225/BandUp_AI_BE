#!/usr/bin/env python3
"""Rehearse M4 -> M5 PostgreSQL image upgrade/restore on exclusively disposable synthetic volumes."""
import os,secrets,subprocess,time,uuid
from pathlib import Path
root=Path(__file__).resolve().parents[1]
name='bandup-vector-check-'+secrets.token_hex(4);password=secrets.token_urlsafe(32)
env={k:v for k,v in os.environ.items() if k in ('PATH','HOME','DOCKER_HOST','DOCKER_CONTEXT','DOCKER_CONFIG','TMPDIR')};env['POSTGRES_PASSWORD']=password
containers=[];volumes=[]
def run(*args,input=None,check=True):return subprocess.run(args,input=input,env=env,check=check,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
def start(label,image,volume):
    run('docker','volume','create',volume);volumes.append(volume)
    run('docker','run','-d','--name',label,'--env','POSTGRES_PASSWORD','--network','none','-v',volume+':/var/lib/postgresql/data',image);containers.append(label)
    for _ in range(60):
        if run('docker','exec',label,'pg_isready','-U','postgres',check=False).returncode==0:return
        time.sleep(1)
    raise RuntimeError('Disposable database did not become ready')
def sql(label,database,text):return run('docker','exec','-i',label,'psql','-v','ON_ERROR_STOP=1','-U','postgres','-d',database,'-At',input=text.encode()).stdout
try:
    old=name+'-old';volume=name+'-existing';start(old,'postgres:17.12-alpine',volume)
    for db in ('content_db','practice_db'):sql(old,'postgres','CREATE DATABASE '+db)
    for migration in sorted((root/'services/content-service/src/main/resources/db/migration').glob('V[12]__*.sql')):sql(old,'content_db',migration.read_text())
    sql(old,'content_db',"INSERT INTO source(id,uri,title,author,rights_status,license,terms,allowed_uses,permission_ref,attribution,created_by) VALUES('00000000-0000-0000-0000-000000000005','urn:synthetic:upgrade','Retained original','Synthetic','UNKNOWN','Test only','No real rights','[]','Synthetic only','Synthetic','fixture')")
    sql(old,'practice_db',(root/'services/practice-service/src/main/resources/db/migration/V1__practice_and_outbox.sql').read_text())
    session,attempt=uuid.uuid4(),uuid.uuid4()
    sql(old,'practice_db',f"INSERT INTO practice_session(id,owner_id,mode,track) VALUES('{session}','fixture','GUIDED','Academic'); INSERT INTO attempt(id,session_id,owner_id,content_id,content_version_id,content_version,skill_id,track,content_type,content_snapshot) VALUES('{attempt}','{session}','fixture','{uuid.uuid4()}','{uuid.uuid4()}',1,'writing.task2','Academic','WRITING_TASK_2','{{}}'); INSERT INTO response(attempt_id,text) VALUES('{attempt}','Synthetic immutable retained response'); UPDATE attempt SET state='SUBMITTED',submitted_at=now(),revision=1 WHERE id='{attempt}';")
    backups={db:run('docker','exec',old,'pg_dump','-U','postgres','--no-owner','--no-acl','-Fc',db).stdout for db in ('content_db','practice_db')}
    run('docker','rm','-f',old);containers.remove(old)
    upgraded=name+'-upgraded';start(upgraded,'bandup/postgres-vector:17.12-vector0.8.7-ops1',volume)
    assert sql(upgraded,'content_db','SELECT title FROM source').strip()==b'Retained original'
    assert sql(upgraded,'practice_db','SELECT text FROM response').strip()==b'Synthetic immutable retained response'
    sql(upgraded,'content_db','CREATE EXTENSION vector;');sql(upgraded,'content_db',(root/'services/content-service/src/main/resources/db/migration/V3__knowledge_vector_index.sql').read_text())
    assert b'17.12' in sql(upgraded,'postgres','SHOW server_version;')
    restored=name+'-restored';start(restored,'bandup/postgres-vector:17.12-vector0.8.7-ops1',name+'-restore')
    for db,dump in backups.items():
        sql(restored,'postgres','CREATE DATABASE '+db);run('docker','exec','-i',restored,'pg_restore','-U','postgres','--no-owner','--no-acl','--exit-on-error','-d',db,input=dump)
    assert sql(restored,'content_db','SELECT title FROM source').strip()==b'Retained original'
    assert sql(restored,'practice_db','SELECT text FROM response').strip()==b'Synthetic immutable retained response'
    sql(restored,'content_db','CREATE EXTENSION vector;');sql(restored,'content_db',(root/'services/content-service/src/main/resources/db/migration/V3__knowledge_vector_index.sql').read_text())
    print('PASS PostgreSQL17.12 Alpine existing-volume pgvector upgrade and pre-upgrade backup/restore; synthetic M3/M4 records preserved')
finally:
    for container in containers:run('docker','rm','-f',container,check=False)
    for volume in set(volumes):run('docker','volume','rm',volume,check=False)
