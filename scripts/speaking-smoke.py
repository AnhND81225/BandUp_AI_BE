"""Publish only synthetic grammar knowledge in the randomly named acceptance stack."""
import time

def prepare(request,expect,gateway,command,author,reviewer,publisher,source,reviewer_id):
    doc=command('/admin/content/knowledge/documents',{'sourceId':source['id'],'skillId':'grammar.agreement','track':'Academic','language':'en','title':'Synthetic speaking agreement','objective':'Match subjects and finite verbs','reviewerId':reviewer_id,'chunks':[{'section':'Agreement','text':'Plural subjects take matching verbs. Many students go to school. Synthetic test-only language guidance.'}]},author)
    path='/admin/content/knowledge/documents/'+doc['id']+'/versions/'+doc['versionId']
    command(path+'/submit',{'expectedVersion':0,'reason':'Synthetic fixture'},author)
    command(path+'/review',{'expectedVersion':1,'approved':True,'evidence':'Synthetic independent test only, no production expert attestation'},reviewer)
    job=command(path+'/index',{'expectedVersion':2,'reason':'Synthetic speaking index'},publisher,202)
    for _ in range(90):
        response=request('GET',gateway+'/api/v1/admin/content/knowledge/ingestion-jobs',token=publisher)
        if response[0]!=200:raise RuntimeError('Cannot read synthetic speaking index')
        current=next(j for j in response[1] if j['id']==job['id'])
        if current['state']=='COMPLETED':break
        if current['state']=='FAILED':raise RuntimeError('Synthetic speaking index failed')
        time.sleep(1)
    else:raise RuntimeError('Synthetic speaking index timed out')
    command(path+'/publish',{'expectedVersion':3,'reason':'Disposable test DB only'},publisher)
    print('PASS synthetic grammar knowledge published for Speaking plumbing tests only',flush=True)
