#!/usr/bin/env python3
"""Owner-run existing-realm setup. Never reads env, files containing keys, or runtime config.

The owner enters the existing Keycloak administrator password privately. No credential is saved.
This is not invoked by the launcher or CI; tests call configure() with a synthetic API.
"""
import argparse
import getpass
import json
import sys
import urllib.error
import urllib.parse
import urllib.request

MANAGEMENT_ROLES = ('query-users', 'view-users', 'manage-users', 'view-clients')
MAPPER = {
    'name': 'bandup-delegated-identity-grants', 'protocol': 'openid-connect',
    'protocolMapper': 'oidc-usermodel-client-role-mapper',
    'config': {
        'usermodel.clientRoleMapping.clientId': 'realm-management',
        'claim.name': 'resource_access.realm-management.roles', 'jsonType.label': 'String',
        'multivalued': 'true', 'access.token.claim': 'true', 'id.token.claim': 'false',
        'introspection.token.claim': 'true',
    },
}


def configure(api, email):
    """Additive changes only. Preserve users, credentials, policies and existing role mappings."""
    base = '/admin/realms/bandup'

    def client(name):
        rows = api('GET', base + '/clients?clientId=' + name)
        if len(rows) != 1 or rows[0]['clientId'] != name:
            raise ValueError('Expected an existing BandUp client: ' + name)
        return rows[0]['id']

    users = api('GET', base + '/users?' + urllib.parse.urlencode({'email': email, 'exact': 'true', 'max': 2}))
    if len(users) != 1 or users[0].get('email', '').lower() != email.lower():
        raise ValueError('Register and verify the owner account in BandUp before bootstrap.')
    user = users[0]
    if not user.get('enabled') or not user.get('emailVerified') or user.get('serviceAccountClientId'):
        raise ValueError('The owner must be an enabled, email-verified human account.')
    admin, content, bff, management = (client(n) for n in
                                      ('bandup-admin', 'bandup-content', 'bandup-bff', 'realm-management'))
    security = api('GET', base + '/clients/' + admin + '/roles/SECURITY_ADMIN')
    # A dedicated client role leaves legacy realm ADMIN and existing users unchanged.
    composites = [security]
    composites += [api('GET', base + '/clients/' + admin + '/roles/' + role)
                   for role in ('AI_VIEWER', 'AI_OPERATOR', 'AI_BUDGET_MANAGER')]
    composites += [api('GET', base + '/clients/' + content + '/roles/' + role)
                   for role in ('KNOWLEDGE_AUTHOR', 'KNOWLEDGE_REVIEWER', 'KNOWLEDGE_PUBLISHER')]
    composites += [api('GET', base + '/roles/' + role)
                   for role in ('LEARNER', 'CONTENT_AUTHOR', 'CONTENT_REVIEWER')]
    roles_path = base + '/clients/' + admin + '/roles'
    existing_admin = [r for r in api('GET', roles_path) if r.get('name') == 'ADMIN']
    if not existing_admin:
        api('POST', roles_path, {'name': 'ADMIN', 'description': 'BandUp solo administrator'})
    owner_role = api('GET', roles_path + '/ADMIN')
    api('POST', roles_path + '/ADMIN/composites', composites)
    scopes = [scope for scope in api('GET', base + '/client-scopes') if scope.get('name') == 'kc-admin-api']
    if len(scopes) != 1:
        raise ValueError('Keycloak must provide its built-in kc-admin-api scope before delegation.')
    delegated = [api('GET', base + '/clients/' + management + '/roles/' + role) for role in MANAGEMENT_ROLES]
    api('POST', base + '/clients/' + admin + '/roles/SECURITY_ADMIN/composites', delegated)
    api('PUT', base + '/clients/' + bff + '/optional-client-scopes/' + scopes[0]['id'])
    mappers_path = base + '/clients/' + bff + '/protocol-mappers/models'
    existing = [m for m in api('GET', mappers_path) if m.get('name') == MAPPER['name']]
    if len(existing) > 1:
        raise ValueError('Duplicate identity mapper requires operator review.')
    if existing:
        api('PUT', mappers_path + '/' + existing[0]['id'], dict(MAPPER, id=existing[0]['id']))
    else:
        api('POST', mappers_path, MAPPER)
    api('PUT', base, {'loginTheme': 'bandup', 'displayName': 'BandUp AI',
                      'adminEventsEnabled': True, 'adminEventsDetailsEnabled': True})
    mapping = base + '/users/' + user['id'] + '/role-mappings/clients/'
    api('POST', mapping + admin, [owner_role])
    for client_id, role in ((admin, 'ADMIN'), (admin, 'SECURITY_ADMIN'),
                            (admin, 'AI_BUDGET_MANAGER'), (content, 'KNOWLEDGE_AUTHOR'),
                            (content, 'KNOWLEDGE_REVIEWER'), (content, 'KNOWLEDGE_PUBLISHER')):
        effective = api('GET', mapping + client_id + '/composite')
        if not any(r.get('name') == role for r in effective):
            raise ValueError('Access was not verified. Inspect saved mappings before retrying.')


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--email', required=True, help='Existing verified owner email')
    parser.add_argument('--identity', default='http://localhost:8081')
    args = parser.parse_args()
    uri = urllib.parse.urlsplit(args.identity)
    if (uri.username or uri.password or uri.query or uri.fragment or uri.path not in ('', '/')
            or not uri.hostname or (uri.scheme != 'https' and not
                                    (uri.scheme == 'http' and uri.hostname in ('localhost', '127.0.0.1', '::1')))):
        parser.error('Use an HTTPS identity origin, or loopback HTTP for local development.')
    if not sys.stdin.isatty():
        parser.error('Run interactively. Administrator credentials must be entered privately.')
    print('This grants full BandUp Admin application access to the selected existing owner account.')
    print('It also enables delegated Keycloak user administration for existing SECURITY_ADMIN holders.')
    if input('Type the owner email again to confirm: ').strip() != args.email:
        parser.error('Owner confirmation did not match; nothing changed.')
    username = input('Existing Keycloak administrator username: ').strip()
    password = getpass.getpass('Existing Keycloak administrator password (hidden): ')
    opener = urllib.request.build_opener(NoRedirect())
    origin = args.identity.rstrip('/')
    data = urllib.parse.urlencode({'grant_type': 'password', 'client_id': 'admin-cli',
                                   'username': username, 'password': password}).encode()
    request = urllib.request.Request(origin + '/realms/master/protocol/openid-connect/token', data=data,
                                     headers={'Content-Type': 'application/x-www-form-urlencoded'})
    try:
        with opener.open(request, timeout=10) as response:
            token = json.load(response)['access_token']
        password = data = None

        def api(method, path, body=None):
            payload = None if body is None else json.dumps(body).encode()
            request = urllib.request.Request(origin + path, data=payload, method=method,
                                             headers={'Authorization': 'Bearer ' + token,
                                                      'Content-Type': 'application/json'})
            with opener.open(request, timeout=10) as response:
                raw = response.read(1024 * 1024 + 1)
                if len(raw) > 1024 * 1024:
                    raise ValueError('Identity response exceeded the allowed size.')
                return json.loads(raw) if raw else None
        configure(api, args.email.strip())
    except (urllib.error.URLError, ValueError, KeyError) as error:
        status = error.code if isinstance(error, urllib.error.HTTPError) else type(error).__name__
        print('Bootstrap could not be verified (' + str(status) + '). Check saved state before retrying.', file=sys.stderr)
        return 1
    print('Owner access verified. Sign out/in to BandUp, open #admin, then Permissions & RBAC.')
    print('The theme must be mounted in the Keycloak container; no env or volume was changed by this script.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
