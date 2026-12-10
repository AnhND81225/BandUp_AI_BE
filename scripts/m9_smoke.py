"""Synthetic local operations, encrypted restore and controlled erasure rehearsal only."""
import base64
import hashlib
import json
import os
import secrets
import subprocess
import tempfile
import time
import urllib.request
import urllib.parse
import uuid
from pathlib import Path
from database_backup import backup, restore_quarantined, DATABASES, checked
from privacy_process import process


def run(command, env, compose):
    def sql(database, statement):
        return compose('exec','-T','postgres','psql','-v','ON_ERROR_STOP=1','-U','postgres','-d',database,'-Atq','-c',statement,capture=True).stdout.decode().strip()
    for _ in range(30):
        try:
            with urllib.request.urlopen('http://localhost:'+env['GRAFANA_PORT']+'/api/health',timeout=5) as response:
                if json.load(response)['database']=='ok':break
        except (OSError,ValueError):pass
        time.sleep(1)
    else:raise AssertionError('Grafana health did not become ready')
    try:urllib.request.urlopen('http://localhost:'+env['GRAFANA_PORT']+'/api/search',timeout=5)
    except urllib.error.HTTPError as error:assert error.code==401
    else:raise AssertionError('Anonymous Grafana data access must be denied')
    print('PASS Grafana database health and anonymous data-access denial',flush=True)
    for service in ('gateway','learning-profile-service','content-service','practice-service','assessment-service','ai-tutor-service'):
        status=compose('exec','-T',service,'curl','--silent','--max-time','10','--output','/dev/null','--write-out','%{http_code}','http://localhost:9090/actuator/prometheus',capture=True).stdout.decode()
        assert status=='200', 'Private management scrape must be available: '+service
        port={'gateway':8080,'learning-profile-service':8085,'content-service':8082,'practice-service':8083,'assessment-service':8084,'ai-tutor-service':8086}[service]
        denied=compose('exec','-T',service,'curl','--silent','--max-time','10','-H','X-Forwarded-Port: 9090','--output','/dev/null','--write-out','%{http_code}',f'http://localhost:{port}/actuator/prometheus',capture=True).stdout.decode()
        assert denied in ('401','403','404'), 'Metrics leaked on application port'
        if service!='gateway':
            for _ in range(30):
                metrics=compose('exec','-T',service,'curl','--silent','--max-time','10','http://localhost:9090/actuator/prometheus',capture=True).stdout.decode()
                if any(line.startswith('bandup_operational_snapshot_up{') and ('application="'+service+'"') in line and float(line.split()[-1])==1 for line in metrics.splitlines() if line and not line.startswith('#')):break
                time.sleep(1)
            else:raise AssertionError('Queue snapshot must reflect actual database: '+service)
            assert 'owner_id=' not in metrics and 'm9-privacy@' not in metrics
    print('PASS private management metrics on all6 applications, application-port denial and safe aggregate labels',flush=True)
    def internal(url,body=None):
        script="import json,urllib.request,sys; r=urllib.request.Request(sys.argv[1],data=sys.argv[2].encode() if len(sys.argv)>2 else None,headers={'Content-Type':'application/json'}); print(urllib.request.urlopen(r,timeout=10).read().decode())"
        raw=compose('exec','-T','alert-receiver','python','-c',script,url,*([json.dumps(body)] if body is not None else []),capture=True).stdout.strip()
        return json.loads(raw) if raw else None
    for _ in range(30):
        targets=internal('http://prometheus:9090/api/v1/targets')['data']['activeTargets']
        if len(targets)==6 and all(t['health']=='up' for t in targets):break
        time.sleep(1)
    else:raise AssertionError('All6 actual Prometheus scrapes must recover')
    signal={'labels':{'alertname':'SyntheticM9','service':'gateway','severity':'WARNING','version':'local','error_code':'HIGH_ERROR_RATE'},'annotations':{'ignored':'Synthetic private marker must never be stored'},'startsAt':'2026-12-08T00:00:00Z','endsAt':'2099-01-01T00:00:00Z','generatorURL':'http://example.invalid'}
    for _ in range(2):internal('http://alertmanager:9093/api/v2/alerts',[signal])
    for _ in range(60):
        count=sql('ai_db',"SELECT count(*) FROM operational_incident WHERE service='gateway' AND error_code='HIGH_ERROR_RATE' AND service_version='local'")
        if count=='1':break
        time.sleep(1)
    else:raise AssertionError('Alertmanager delivery did not reach incident store')
    assert sql('ai_db',"SELECT occurrences FROM operational_incident WHERE service='gateway' AND error_code='HIGH_ERROR_RATE' AND service_version='local'")=='1'
    print('PASS actual Prometheus targets and Alertmanager → authenticated adapter → scoped incident ingest dedup',flush=True)
    # Fingerprints only in memory; no raw records or keys leave the disposable test scope.
    with tempfile.TemporaryDirectory(prefix='bandup-m9-restore-') as scratch:
        root=Path(scratch); key=root/'synthetic.key'; cert=root/'synthetic.crt'
        subprocess.run(['openssl','req','-x509','-newkey','rsa:3072','-noenc','-keyout',str(key),'-out',str(cert),'-days','1','-subj','/CN=synthetic-local-backup'],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        key.chmod(0o600)
        destination=root/'backup'
        # database_backup subprocesses inherit only this test's generated runtime credentials.
        quarantine='bandup-restore-'+secrets.token_hex(6)
        try:
            fingerprints={}
            def table_fingerprint(database,table,restored=False):
                identifier='"'+table.replace('"','""')+'"'
                query="SELECT count(*)::text||':'||md5(coalesce(string_agg(h,',' ORDER BY h),'')) FROM (SELECT md5(to_jsonb(t)::text) h FROM "+identifier+" t) rows"
                if restored:return checked(['docker','exec',quarantine,'psql','-U','postgres','-d',database,'-Atq','-c',query]).decode().strip()
                return sql(database,query)
            def snapshot():
                for database in DATABASES:
                    for table in sql(database,"SELECT tablename FROM pg_tables WHERE schemaname='public' ORDER BY tablename").splitlines():
                        fingerprints[(database,table)]=table_fingerprint(database,table)
            receipt=backup(command,destination,cert,snapshot,environment=env);assert len(receipt['databases'])==6
            damaged=root/'tampered.cms';cipher=(destination/receipt['databases'][0]['file']).read_bytes();damaged.write_bytes(cipher[:-1]+bytes([cipher[-1]^1]))
            rejected=subprocess.run(['openssl','cms','-decrypt','-binary','-inform','DER','-in',str(damaged),'-inkey',str(key)],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
            assert rejected.returncode!=0,'AEAD must reject tampered ciphertext'
            image=compose('images','-q','postgres',capture=True).stdout.decode().strip()
            checked(['docker','run','-d','--name',quarantine,'--network','none','--label','bandup.restore-quarantine=true','--tmpfs','/var/lib/postgresql/data:rw','--tmpfs','/tmp:rw','-e','POSTGRES_HOST_AUTH_METHOD=trust',image])
            # The entrypoint's temporary init server accepts Unix sockets only.
            # TCP readiness waits for the final server, after that temporary server stops.
            for _ in range(60):
                probe=subprocess.run(['docker','exec',quarantine,'pg_isready','-h','127.0.0.1','-U','postgres'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
                if probe.returncode==0:break
                time.sleep(1)
            else:raise RuntimeError('Quarantined PostgreSQL did not become TCP-ready within 60 probes; restore was not started')
            restore=restore_quarantined(destination,quarantine,key);assert restore['databases']==6
            print('MEASURE synthetic encrypted drill '+json.dumps({'databases':6,'backupSeconds':receipt['seconds'],'restoreSeconds':restore['seconds'],'quarantineOnly':True,'productionRpoRtoClaim':False}),flush=True)
            for database in DATABASES:
                source=sql(database,"SELECT count(*) FROM information_schema.tables WHERE table_schema='public'")
                restored=checked(['docker','exec',quarantine,'psql','-U','postgres','-d',database,'-Atq','-c',"SELECT count(*) FROM information_schema.tables WHERE table_schema='public'"]).decode().strip()
                assert source==restored,'Restored service schema differs'
                owner=DATABASES[database]
                wrong_owner=checked(['docker','exec',quarantine,'psql','-U','postgres','-d',database,'-Atq','-c',"SELECT count(*) FROM pg_tables WHERE schemaname='public' AND tableowner<>'"+owner+"'"]).strip()
                assert wrong_owner==b'0','Restored table ownership differs'
                if database!='identity_db':
                    source=sql(database,'SELECT string_agg(version||\':\'||checksum,\',\' ORDER BY installed_rank) FROM flyway_schema_history')
                    target=checked(['docker','exec',quarantine,'psql','-U','postgres','-d',database,'-Atq','-c',"SELECT string_agg(version||':'||checksum,',' ORDER BY installed_rank) FROM flyway_schema_history"]).decode().strip()
                    assert source==target,'Restored migration history differs'
            for (database,table),fingerprint in fingerprints.items():
                assert table_fingerprint(database,table,True)==fingerprint,'Restored record content differs: '+database+'.'+table
            isolation=checked(['docker','exec',quarantine,'psql','-U','postgres','-d','postgres','-Atq','-c',"SELECT has_database_privilege('profile_app','identity_db','CONNECT') OR has_database_privilege('content_app','profile_db','CONNECT') OR EXISTS(SELECT FROM pg_roles WHERE rolname IN ('profile_app','identity_app','content_app','practice_app','assessment_app','ai_app') AND rolcanlogin)"])
            assert isolation.strip()==b'f','Restored application roles must remain quarantined and isolated'
            vector=checked(['docker','exec',quarantine,'psql','-U','postgres','-d','content_db','-Atq','-c',"SELECT count(*) FROM pg_extension WHERE extname='vector'"])
            assert vector.strip()==b'1'
            try:restore_quarantined(destination,quarantine,key)
            except ValueError:pass
            else:raise AssertionError('Restore must never overwrite application DBs')
            print('PASS encrypted all6 DB backup/restore in networkless quarantine, vector extension, migration checksums, role ownership and overwrite refusal',flush=True)
            approved=sql('profile_db',"SELECT id FROM privacy_request WHERE kind='DELETE' AND state='APPROVED' ORDER BY created_at DESC LIMIT 1")
            assert approved,'Browser must leave an approved synthetic deletion'
            owner=sql('profile_db',"SELECT owner_id FROM privacy_request WHERE id='"+approved+"'")
            owner_sql="convert_from(decode('"+owner.encode().hex()+"','hex'),'UTF8')"
            counts={database:sql(database,'SELECT count(*) FROM '+table+' WHERE owner_id='+owner_sql) for database,table in [('profile_db','learner_preference'),('practice_db','attempt'),('assessment_db','evaluation'),('ai_db','ai_job')]}
            assert int(counts['practice_db'])>0 and int(counts['ai_db'])>0,'Erasure rehearsal must use real synthetic learning/derived records'
            usage_before=sql('ai_db','SELECT count(*) FROM ai_call_usage WHERE owner_id='+owner_sql)
            reserved_before=sql('ai_db','SELECT count(*) FROM ai_quota_reservation WHERE owner_id='+owner_sql)
            other_before=sql('practice_db','SELECT count(*) FROM attempt WHERE owner_id<>'+owner_sql)
            erased=process(command,approved,environment=env);assert erased['retainedScopesComplete'] is False
            assert sql('profile_db',"SELECT state FROM privacy_request WHERE id='"+approved+"'")=='ACTIVE_DATA_ERASED'
            for database in ('profile_db','practice_db','assessment_db','ai_db','content_db'):
                assert sql(database,"SELECT count(*) FROM privacy_tombstone WHERE request_id='"+approved+"'")=='1'
            assert sql('profile_db',"SELECT count(*) FROM privacy_step WHERE request_id='"+approved+"' AND state='REVIEW_REQUIRED'")!='0'
            for database,table in [('profile_db','learner_preference'),('practice_db','attempt'),('assessment_db','evaluation'),('ai_db','ai_job')]:
                assert sql(database,'SELECT count(*) FROM '+table+' WHERE owner_id='+owner_sql)=='0'
            assert sql('practice_db','SELECT count(*) FROM attempt WHERE owner_id<>'+owner_sql)==other_before
            assert sql('ai_db','SELECT count(*) FROM ai_call_usage WHERE owner_id='+owner_sql)=='0'
            pseudonym="'erased:'||encode(sha256(convert_to("+owner_sql+",'UTF8')),'hex')"
            assert sql('ai_db','SELECT count(*) FROM ai_call_usage WHERE owner_id='+pseudonym)==usage_before
            assert sql('ai_db','SELECT count(*) FROM ai_quota_reservation WHERE owner_id='+pseudonym)==reserved_before
            print('PASS controlled approved erasure with disabled identity, all5 service tombstones and explicit retained-scope pending states',flush=True)
        finally:
            subprocess.run(['docker','rm','-fv',quarantine],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
