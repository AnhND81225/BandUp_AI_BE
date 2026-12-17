import copy
import importlib.util
import os
from pathlib import Path
import unittest
from unittest.mock import patch
from alert_receiver import signals, receiver
import m9_drill

spec=importlib.util.spec_from_file_location('deployment',Path(__file__).with_name('deploy-staging.py'))
deployment=importlib.util.module_from_spec(spec);spec.loader.exec_module(deployment)

class OperationsChecks(unittest.TestCase):
    def test_drill_uses_disposable_identity_origin(self):
        origin = 'http://localhost:49155'
        fixture = dict(IDENTITY_ORIGIN=origin, KEYCLOAK_ADMIN_USER='test', KEYCLOAK_ADMIN_PASSWORD='synthetic')
        with self.assertRaises(StopIteration):
            def request(method, url, *args, **kwargs):
                self.assertEqual(method, 'POST')
                self.assertEqual(url, origin + '/realms/master/protocol/openid-connect/token')
                raise StopIteration
            m9_drill.prepare(None, fixture, request, None)

    def test_alert_metadata_is_allowlisted_redacted_and_retry_stable(self):
        event={'status':'firing','labels':{'service':'gateway','error_code':'HIGH_ERROR_RATE','severity':'WARNING','version':'local'},'startsAt':'2026-12-08T00:00:00Z','annotations':{'raw':'must-never-be-forwarded'}}
        result=signals({'alerts':[event]})
        self.assertEqual(result,signals({'alerts':[copy.deepcopy(event)]}))
        self.assertNotIn('must-never-be-forwarded',str(result))
        self.assertEqual(set(result[0]),{'eventId','service','version','code','severity'})
        event['labels']['severity']='CRITICAL'
        self.assertNotEqual(result[0]['eventId'],signals({'alerts':[event]})[0]['eventId'])
        event['labels']['service']='private-user-supplied-service'
        with self.assertRaises(ValueError):signals({'alerts':[event]})
        with self.assertRaises(ValueError):signals({'alerts':[]})
        for malformed in [[], {'alerts':[None]}, {'alerts':[{'labels':[]}]}]:
            with self.assertRaises(ValueError):signals(malformed)

    def test_receiver_overload_is_retryable_without_losing_authenticated_alerts(self):
        import threading
        import urllib.request
        import urllib.error
        from concurrent.futures import ThreadPoolExecutor
        entered=threading.Barrier(3)
        release=threading.Event()
        class SlowForwarder:
            def send(self,signal):
                entered.wait(timeout=5)
                if not release.wait(5):raise OSError('Synthetic stall')
        token='synthetic-webhook-token-for-test-only'
        server=receiver(SlowForwarder(),token,('127.0.0.1',0))
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        def post(secret=token):
            data=b'{"alerts":[{"labels":{"service":"gateway","error_code":"HIGH_ERROR_RATE","severity":"WARNING","version":"local"},"startsAt":"2026-12-08T00:00:00Z"}]}'
            request=urllib.request.Request('http://127.0.0.1:'+str(server.server_port)+'/alerts',data=data,headers={'Authorization':'Bearer '+secret,'Content-Type':'application/json'})
            try:response=urllib.request.urlopen(request,timeout=5)
            except urllib.error.HTTPError as error:response=error
            with response:return response.status,response.headers.get('Retry-After')
        try:
            with ThreadPoolExecutor(max_workers=2) as workers:
                first=workers.submit(post);second=workers.submit(post)
                try:
                    entered.wait(timeout=5)
                    self.assertEqual((503,'15'),post())
                    self.assertEqual((403,None),post('wrong-test-token'))
                finally:release.set()
                self.assertEqual((200,None),first.result(timeout=5))
                self.assertEqual((200,None),second.result(timeout=5))
        finally:
            release.set();server.shutdown();server.server_close();thread.join(timeout=5)

    @patch.dict(os.environ,{'PUBLIC_ORIGIN':'https://app.example.invalid','IDENTITY_ORIGIN':'https://identity.example.invalid','OIDC_ISSUER':'https://identity.example.invalid/realms/bandup','KAFKA_ACL_REVIEWED':'true','KAFKA_BOOTSTRAP_SERVERS':'private:9093'})
    def test_deployment_requires_all_digest_pins_privacy_compatibility_and_real_receipts(self):
        manifest={'format':'bandup-staging-v1','privacyErasureCompatible':True,'backendCommit':'a'*40,'images':{name:'registry.example.invalid/'+name+'@sha256:'+'a'*64 for name in deployment.IMAGES},'evidence':{name:'owner-reviewed-test-receipt' for name in deployment.GATES}}
        self.assertEqual(set(deployment.validate(manifest)['services']),deployment.IMAGES)
        for change in ({'privacyErasureCompatible':False},{'images':{**manifest['images'],'gateway':'registry/gateway:latest'}},{'evidence':{name:'REPLACE_WITH_RECEIPT' for name in deployment.GATES}}):
            with self.assertRaises(ValueError):deployment.validate({**manifest,**change})

if __name__=='__main__':unittest.main()
