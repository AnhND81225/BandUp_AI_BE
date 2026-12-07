"""M8 captures actual disposable HTTP DTOs; never capture auth tokens or CSRF secrets."""
import json
import subprocess
from pathlib import Path


def run(request, expect, gateway, learner, other, attempt, content, plan):
    fixtures = []

    def capture(spec, schema_path, path=None):
        body = expect(200, request('GET', gateway+'/api/v1'+(path or schema_path), token=learner),
                      'M8 actual DTO '+schema_path)
        fixtures.append(dict(spec=spec+'-v1.json', path=schema_path, body=body))
        return body

    capture('profile', '/profile/me')
    capture('content', '/content/items', '/content/items?type=WRITING_TASK_2&track=Academic')
    capture('content', '/content/items/{id}', '/content/items/'+content['id']+'?versionId='+content['versionId'])
    rows = capture('practice', '/practice/attempts', '/practice/attempts?writingOnly=true&limit=10')
    assert any(row['id'] == attempt for row in rows)
    assert all(row['contentType'] in ('WRITING_TASK_1', 'WRITING_TASK_2') and 'text' not in row and 'ownerId' not in row for row in rows)
    capture('practice', '/practice/attempts/{id}', '/practice/attempts/'+attempt)
    capture('assessment', '/assessments/by-attempt/{id}', '/assessments/by-attempt/'+attempt)
    capture('adaptive', '/profile/dashboard')
    capture('adaptive', '/profile/skills')
    capture('adaptive', '/profile/mistakes')
    capture('adaptive', '/profile/plans/{id}', '/profile/plans/'+plan)
    capture('knowledge', '/content/knowledge')
    capture('ai-tutor', '/ai/coach/threads', '/ai/coach/threads?attemptId='+attempt)
    hidden = expect(404, request('GET', gateway+'/api/v1/practice/attempts?cursor='+attempt, token=other), 'M8 cursor cannot reveal another owner')
    fixtures.append(dict(spec='practice-v1.json', path='/practice/attempts', status=404, contentType='application/problem+json', body=hidden))
    invalid = expect(422, request('GET', gateway+'/api/v1/practice/attempts?limit=51', token=learner), 'M8 recent work query is bounded')
    fixtures.append(dict(spec='practice-v1.json', path='/practice/attempts', status=422, contentType='application/problem+json', body=invalid))
    root = Path(__file__).resolve().parent
    subprocess.run(['node', str(root/'browser/validate-http.mjs'), '--self-test'], check=True)
    subprocess.run(['node', str(root/'browser/validate-http.mjs')], input=json.dumps(fixtures), text=True, check=True)
