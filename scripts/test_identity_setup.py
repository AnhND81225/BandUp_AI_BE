"""Bootstrap safety checks use only synthetic records; never execute credential entry."""
import importlib.util
from pathlib import Path
import unittest

spec = importlib.util.spec_from_file_location('identity_setup', Path(__file__).with_name('bootstrap-bandup-admin.py'))
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)


class IdentitySetupTest(unittest.TestCase):
    def test_bootstrap_preserves_existing_policy_and_assigns_only_explicit_owner(self):
        writes = []

        def api(method, path, body=None):
            if method != 'GET':
                writes.append((method, path, body))
                return None
            if '/users?' in path:
                return [{'id': 'synthetic-owner', 'email': 'owner@example.invalid',
                         'enabled': True, 'emailVerified': True}]
            if '/clients?' in path:
                name = path.split('clientId=')[1]
                return [{'id': name, 'clientId': name}]
            if '/protocol-mappers/models' in path:
                return []
            if path.endswith('/client-scopes'):
                return [{'name': 'kc-admin-api', 'id': 'synthetic-admin-api-scope'}]
            if path == '/admin/realms/bandup/clients/bandup-admin/roles':
                return [{'name': 'ADMIN', 'id': 'synthetic-role'}]
            if path.endswith('/composite'):
                return [{'name': r} for r in ('ADMIN', 'SECURITY_ADMIN', 'AI_BUDGET_MANAGER',
                                              'KNOWLEDGE_AUTHOR', 'KNOWLEDGE_REVIEWER', 'KNOWLEDGE_PUBLISHER')]
            return {'name': path.rsplit('/', 1)[1], 'id': 'synthetic-role'}

        setup.configure(api, 'owner@example.invalid')
        self.assertTrue(all(method != 'DELETE' for method, _, _ in writes))
        realm = [body for method, path, body in writes if path == '/admin/realms/bandup'][0]
        self.assertEqual({'loginTheme', 'displayName', 'adminEventsEnabled', 'adminEventsDetailsEnabled'}, set(realm))
        self.assertFalse(any('credentials' in str(body) or 'secret' in str(body) for _, _, body in writes))
        self.assertEqual(['ADMIN'],
                         [body[0]['name'] for _, path, body in writes if '/users/synthetic-owner/role-mappings/' in path])

    def test_missing_disabled_unverified_and_service_account_are_never_modified(self):
        for users in ([], [{'email': 'other@example.invalid'}],
                      [{'email': 'owner@example.invalid', 'enabled': False}],
                      [{'email': 'owner@example.invalid', 'enabled': True, 'emailVerified': False}],
                      [{'email': 'owner@example.invalid', 'enabled': True, 'emailVerified': True,
                        'serviceAccountClientId': 'synthetic-worker'}]):
            writes = []

            def api(method, path, body=None):
                if method != 'GET':
                    writes.append(path)
                return users

            with self.assertRaises(ValueError):
                setup.configure(api, 'owner@example.invalid')
            self.assertEqual([], writes)


if __name__ == '__main__':
    unittest.main()
