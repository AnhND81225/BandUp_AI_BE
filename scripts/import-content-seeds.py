#!/usr/bin/env python3
"""Import unreviewed content via the authenticated API. Read token/config only from stdin."""
import json, sys, uuid, urllib.request, urllib.parse, http.cookiejar
from pathlib import Path

def run(config):
    origin=config['origin'].rstrip('/')
    parsed=urllib.parse.urlparse(origin)
    if parsed.scheme!='https' and not (parsed.scheme=='http' and parsed.hostname in ('localhost','127.0.0.1')):
        raise ValueError('Use HTTPS or a loopback test origin')
    token=config['token']; reviewer=config['reviewerId']
    opener=urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    request=urllib.request.Request(origin+'/api/v1/auth/csrf',headers={'Authorization':'Bearer '+token})
    csrf=json.load(opener.open(request,timeout=15))
    def post(path, body, label):
        key=str(uuid.uuid5(uuid.NAMESPACE_URL,'bandup-seed-v1:'+label))
        req=urllib.request.Request(origin+'/api/v1'+path,data=json.dumps(body).encode(),method='POST',headers={
            'Authorization':'Bearer '+token,'Content-Type':'application/json','Idempotency-Key':key,csrf['headerName']:csrf['token']})
        with opener.open(req,timeout=15) as response: return json.load(response)
    root=Path(__file__).resolve().parents[1]
    manifest=json.loads((root/'content/seed-v1/manifest.json').read_text())
    source=post('/admin/content/knowledge/sources',dict(manifest['source'],reviewerId=reviewer),'source')
    results=[]
    for item in manifest['prompts']:
        result=post('/admin/content/items',dict(item['draft'],sourceId=source['id'],reviewerId=reviewer),item['fixtureId'])
        results.append(dict(fixtureId=item['fixtureId'],**result))
    for item in manifest['knowledge']:
        result=post('/admin/content/knowledge/documents',dict(item['draft'],sourceId=source['id'],reviewerId=reviewer),item['fixtureId'])
        results.append(dict(fixtureId=item['fixtureId'],**result))
    return {'source':source,'drafts':results,'reviewRequired':True}

if __name__=='__main__':
    try: print(json.dumps(run(json.load(sys.stdin)),indent=2))
    except Exception as error:
        # Do not echo config, request bodies, token or server response.
        print('Seed import failed: '+type(error).__name__+'. Check source rights, reviewer identity and API access.',file=sys.stderr)
        raise SystemExit(1)
