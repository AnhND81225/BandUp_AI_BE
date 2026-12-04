"""Practice HTTP/outbox acceptance in the caller's disposable Compose project only."""
import json, time, uuid

def run(request,expect,compose,gateway,learner,other,content):
    def command(path,body,key=None,status=200):
        return expect(status,request('POST',gateway+'/api/v1/practice'+path,body,learner,extra_headers={'Idempotency-Key':str(key or uuid.uuid4())}),'Practice '+path.rsplit('/',1)[-1])
    session=command('/sessions',{'mode':'GUIDED','track':'Academic'})
    attempt=command('/attempts',{'sessionId':session['id'],'contentId':content['id'],'contentVersionId':content['versionId']})
    path=gateway+'/api/v1/practice/attempts/'+attempt['id']
    expect(404,request('GET',path,token=other),'Practice other owner denied')
    expect(200,request('PATCH',path+'/draft',{'text':'Private synthetic practice response','expectedRevision':0},learner),'Practice durable draft save')
    expect(409,request('PATCH',path+'/draft',{'text':'Stale response','expectedRevision':0},learner),'Practice stale draft denied')
    compose('stop','kafka',capture=True)
    try:
        key=uuid.uuid4();body={'expectedRevision':1}
        first=command('/attempts/'+attempt['id']+'/submit',body,key,202)
        repeated=command('/attempts/'+attempt['id']+'/submit',body,key,202)
        assert first['eventId']==repeated['eventId']
        command('/attempts/'+attempt['id']+'/submit',{'expectedRevision':2},key,409)
        snapshot=expect(200,request('GET',path,token=learner),'Practice submission persisted during Kafka outage')
        assert snapshot['state']=='SUBMITTED' and snapshot['text']=='Private synthetic practice response' and snapshot['publicationStatus']=='PENDING'
        expect(409,request('PATCH',path+'/draft',{'text':'Cannot rewrite','expectedRevision':2},learner),'Practice submitted text immutable')
    finally:compose('start','kafka',capture=True)
    delivered=False
    for _ in range(90):
        try:
            snapshot=request('GET',path,token=learner)[1]
            if snapshot.get('publicationStatus')=='DELIVERED':delivered=True;break
        except (OSError,AttributeError):pass
        time.sleep(1)
    assert delivered,'Practice outbox did not recover after broker returned'
    result=compose('exec','-T','kafka','/opt/kafka/bin/kafka-console-consumer.sh','--bootstrap-server','kafka:9092','--topic','bandup.practice.events.v1','--from-beginning','--max-messages','20','--timeout-ms','10000',check=False,capture=True)
    events=[json.loads(line) for line in result.stdout.decode().splitlines() if line.startswith('{')]
    matched=[event for event in events if event.get('aggregateId')==attempt['id']]
    assert matched and all(event['eventId']==first['eventId'] for event in matched)
    assert all('Private synthetic practice response' not in json.dumps(event) and 'prompt' not in json.dumps(event) for event in matched)
    for _ in range(2):compose('exec','-T','postgres','psql','-U','postgres','-f','/docker-entrypoint-initdb.d/30-practice.sql',capture=True)
    assert request('GET',path,token=learner)[1]['text']=='Private synthetic practice response'
    denied=compose('exec','-T','postgres','sh','-c','PGPASSWORD="$PRACTICE_DB_PASSWORD" psql -h 127.0.0.1 -U practice_app -d profile_db -c "SELECT 1"',check=False,capture=True)
    assert denied.returncode!=0
    print('PASS Practice immutable idempotent submit, Kafka outage/recovery, minimal event and additive DB provisioning',flush=True)

    return attempt['id']
