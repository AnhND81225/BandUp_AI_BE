"""M7 engineering acceptance with disposable identities and declared fake provider only."""
import base64
import time
import uuid


def text_pdf_fixture():
    # Original synthetic text PDF; byte offsets are calculated, no external file or library.
    content=b'BT /F1 12 Tf 50 700 Td (Synthetic plural subjects take plural verbs.) Tj ET'
    objects=[b'<< /Type /Catalog /Pages 2 0 R >>',b'<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        b'<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>',
        b'<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',
        b'<< /Length '+str(len(content)).encode()+b' >>\nstream\n'+content+b'\nendstream']
    output=bytearray(b'%PDF-1.4\n');offsets=[]
    for number,body in enumerate(objects,1):
        offsets.append(len(output));output.extend(str(number).encode()+b' 0 obj\n'+body+b'\nendobj\n')
    xref=len(output);output.extend(b'xref\n0 6\n0000000000 65535 f \n')
    for offset in offsets:output.extend(f'{offset:010d} 00000 n \n'.encode())
    output.extend(b'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n'+str(xref).encode()+b'\n%%EOF\n')
    return bytes(output)


def prepare(request, expect, gateway, author, reviewer, publisher, source, reviewer_id):
    def read(path, who=publisher):
        return expect(200, request('GET', gateway+'/api/v1'+path, token=who), 'M7 '+path.rsplit('/',1)[-1])
    def command(path, body, who=author, status=200, key=None):
        return expect(status, request('POST',gateway+'/api/v1'+path,body,who,extra_headers={'Idempotency-Key':str(key or uuid.uuid4())}), 'M7 '+path.rsplit('/',1)[-1])
    def wait(check, label):
        for _ in range(90):
            value=check()
            if value: return value
            time.sleep(1)
        raise RuntimeError('M7 timed out: '+label)
    metadata={'sourceId':source['id'],'skillId':'writing.task2','track':'Academic','language':'en','title':'Synthetic M7 reviewed concept','objective':'Explain plural subject agreement','reviewerId':reviewer_id}
    pdf=command('/admin/content/knowledge/imports',{'metadata':dict(metadata,title='Synthetic packaged PDF draft'),'format':'pdf','base64':base64.b64encode(text_pdf_fixture()).decode()})
    assert pdf['state']=='DRAFT' and pdf['chunkCount']==1
    print('PASS M7 packaged PDF child VM parsing with bounded original synthetic fixture',flush=True)
    payload={'metadata':metadata,'format':'md','base64':base64.b64encode(b'# Rule\n\nPlural subjects take plural verbs.\n\nExample: many students go to university.').decode()}
    key=uuid.uuid4()
    doc=command('/admin/content/knowledge/imports',payload,key=key)
    assert doc==command('/admin/content/knowledge/imports',payload,key=key) and doc['state']=='DRAFT'
    duplicate=command('/admin/content/knowledge/imports',payload)
    assert duplicate['duplicate'] and duplicate['versionId']==doc['versionId']
    path='/admin/content/knowledge/documents/'+doc['id']+'/versions/'+doc['versionId']
    command(path+'/submit',{'expectedVersion':0,'reason':'Synthetic import review'},author)
    command(path+'/review',{'expectedVersion':1,'approved':True,'evidence':'Independent disposable test identity only; no production review claim'},reviewer)
    job=command(path+'/index',{'expectedVersion':2,'reason':'Index synthetic semantic chunks'},publisher,202)
    def indexed():
        j=next(j for j in read('/admin/content/knowledge/ingestion-jobs') if j['id']==job['id'])
        if j['state']=='FAILED': raise RuntimeError('M7 indexing failed: '+str(j['error_code']))
        return j['state']=='COMPLETED'
    wait(indexed,'index complete')
    command(path+'/publish',{'expectedVersion':3,'reason':'Publish synthetic test concept only'},publisher)
    chunks=read('/admin/content/rag/indexes/'+job['indexRevisionId']+'/chunks')
    assert chunks and chunks[0]['embedded']
    generation=command('/admin/content/knowledge/generations',{'metadata':dict(metadata,title='Synthetic generated M7 draft'),'chunkIds':[chunks[0]['id']]},author,202)
    def generated():
        row=next(j for j in read('/admin/content/knowledge/generations',author) if j['id']==generation['id'])
        if row['state']=='FAILED': raise RuntimeError('M7 generation failed: '+str(row['error_code']))
        return row if row['state']=='COMPLETED' else None
    generated_job=wait(generated,'generated draft')
    assert generated_job['provenance']['providerMode']=='SIMULATED' and generated_job['version_id']
    docs=read('/admin/content/knowledge/documents',author)
    assert next(d for d in docs if d['id']==generated_job['version_id'])['state']=='DRAFT'
    preview=command('/admin/content/rag/preview',{'synthetic':True,'queryText':'plural subjects','track':'Academic','skillId':'writing.task2','language':'en','policy':'hybrid-rrf-v1','targetIndex':None},publisher)
    assert preview['status']=='FOUND' and preview['providerMode']=='SIMULATED' and any(h['chunkId']==chunks[0]['id'] for h in preview['hits'])
    shadow=command(path+'/reindex',{'expectedVersion':4,'reason':'Build shadow without altering current index'},publisher,202)
    wait(lambda:any(j['id']==shadow['jobId'] and j['state']=='COMPLETED' for j in read('/admin/content/knowledge/ingestion-jobs')),'shadow complete')
    case_ids=[]
    for category,skill,gold,text in [('ANSWERABLE','writing.task2',[chunks[0]['id']],'plural subjects'),('UNANSWERABLE','grammar.tense',[],'synthetic absent tense material')]:
        case=command('/admin/content/rag/cases',{'queryText':text,'track':'Academic','skillId':skill,'language':'en','category':category,'goldChunks':gold,'reviewerId':reviewer_id,'targetIndex':shadow['id']},status=201)
        # addCase is a 201 operation, unlike ordinary commands.
        case_ids.append(case['id'])
        command('/admin/content/rag/cases/'+case['id']+'/review',{'expectedVersion':0,'approved':True,'evidence':'Synthetic test label only; not production gold','groundedness':None,'citationValidity':None},reviewer)
    report=command('/admin/content/rag/reports',{'caseIds':case_ids,'reviewerId':reviewer_id,'targetIndex':shadow['id']},publisher,202)
    def evaluated():
        row=next(r for r in read('/admin/content/rag/reports') if r['id']==report['id'])
        if row['state']=='FAILED': raise RuntimeError('M7 evaluation failed: '+str(row['error_code']))
        return row if row['state']=='COMPLETED' else None
    report=wait(evaluated,'measured report')
    assert report['provider_mode']=='SIMULATED' and report['metrics']['sampleSize']==2
    denied=command('/admin/content/rag/policies/hybrid-rrf-v1/activate',{'expectedVersion':0,'reason':'Test release gate','reportId':report['id'],'gateId':None},publisher,409)
    assert denied['code']=='RAG_QUALITY_GATE_BLOCKED'
    current=read('/admin/content/rag')
    assert current['control']['active_policy']=='exact-v1'
    assert next(i for i in current['indexes'] if i['id']==job['indexRevisionId'])['state']=='ACTIVE'
    assert next(i for i in current['indexes'] if i['id']==shadow['id'])['state']=='READY'
    print('PASS M7 real parser/import dedup, native worker grants, metered draft-only generation, hybrid preview, shadow retention and simulated-report release denial',flush=True)
    upload_body={'fileName':'synthetic-admin-upload.md','format':'md','base64':base64.b64encode(b'# Supporting rule\nPlural subjects take plural verbs.').decode()}
    upload=command('/admin/content/knowledge/uploads',upload_body,publisher,202)
    assert upload['state'] in ('PROCESSING','AVAILABLE')
    assert command('/admin/content/knowledge/uploads',upload_body,publisher,202)['id']==upload['id']
    def uploaded():
        row=next(row for row in read('/admin/content/knowledge/uploads') if row['id']==upload['id'])
        if row['state']=='FAILED':raise RuntimeError('Direct upload indexing failed: '+str(row['errorCode']))
        return row if row['state']=='AVAILABLE' else None
    ready=wait(uploaded,'direct upload available without review')
    assert ready['indexedChunks']==ready['chunkCount'] and ready['publicationPolicy']=='ADMIN_UPLOAD'
    lookup={'synthetic':True,'queryText':'plural subjects','track':'General Training','skillId':'grammar.agreement','language':'vi','policy':'hybrid-rrf-v1','targetIndex':None}
    context=command('/admin/content/rag/preview',lookup,publisher)
    assert any(hit['documentVersionId']==ready['versionId'] and hit['sourceStatus']=='ADMIN_UPLOADED' for hit in context['hits'])
    command('/admin/content/knowledge/sources/'+ready['sourceId']+'/revoke',{'expectedVersion':ready['sourceVersion'],'reason':'Remove disposable administrator upload'},publisher)
    removed=command('/admin/content/rag/preview',lookup,publisher)
    assert all(hit['documentVersionId']!=ready['versionId'] for hit in removed['hits'])
    print('PASS direct upload: native publisher authorization, metered automatic indexing/publication, cross-track/language RAG and immediate removal; no manual source/review',flush=True)
    doc['title']=metadata['title']
    return doc
