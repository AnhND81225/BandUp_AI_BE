# Authentication, authorization and privacy

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## Solo account policy — 11/12/2026

The product now presents Admin/Learner. `bandup-admin.ADMIN` is an explicit composite of
SECURITY_ADMIN, AI_VIEWER, AI_OPERATOR, AI_BUDGET_MANAGER; bandup-content KNOWLEDGE_AUTHOR,
KNOWLEDGE_REVIEWER, KNOWLEDGE_PUBLISHER; and realm LEARNER, CONTENT_AUTHOR, CONTENT_REVIEWER.
It grants no worker/service permissions or implicit access to another learner's private data.
Legacy realm ADMIN is distinct and stays inert for privileged mutations. Existing granular
assignments remain valid internally; the account UI advertises only the Admin toggle.
Removing Admin preserves independently assigned grants, shown in advanced account details.
Self changes, inherited-role protection, fresh identity verification, CSRF and durable audit
remain required. Existing accounts are never automatically elevated.

Only the new owner-practice path permits author=reviewer, with explicit content/display
confirmation and OWNER_APPROVAL evidence. It cannot supply independent review, diagnostic/
transfer bank eligibility or grading/calibration approval. See ../engineering/SOLO-ADMIN-HANDOFF.md.


## Authentication and Authorization implementation specification (M1–M2)

Architecture decision: keep **Keycloak as Identity Provider** rather than building a custom password/JWT issuer. Spring Security validates identity and enforces policy at the Gateway and every resource service. This is a mandatory prerequisite for enabling any paid AI API. Keycloak owns users, credential hashes, verification, reset tokens, refresh sessions and roles; Learning Profile owns application data. Do not duplicate password, user credentials or refresh tokens in each domain DB. Five domain services remain unchanged.

### 34.1 Authentication (who is the caller?)

- Keycloak realm bandup; frontend public OIDC client with Authorization Code + PKCE S256, exact redirect URI and origin allowlists; disable implicit/password grants. Separate realm/client secrets and issuer configuration per environment.
- Register, verify email, sign in, sign out, reset forgotten password and change password using Keycloak-hosted flows. Google login is optional later. New accounts receive LEARNER only. Never accept role from registration payload.
- Choose same-origin gateway/BFF with server-side session as production default (HttpOnly, Secure, SameSite=Lax cookie; CSRF token for unsafe requests, validate Origin, session rotation, token relay). Configure frontend proxy to preserve same origin. For multiple gateway replicas use a protected shared session store (e.g. Redis); never depend on per-replica login state in production. If using SPA bearer directly during development, keep short-lived access tokens in memory, use PKCE, handle session renewal and never persist tokens in localStorage.
- JWT access token signature, issuer, audience, exp/nbf and allowed algorithm validated by each resource server; separate ID token from access token. Keycloak signing keys/JWKS rotation supported; reject forged, expired or wrong-audience access tokens. Resolve principal from immutable OIDC issuer + subject; with one trusted realm, subject is the canonical learner ID. Do not use email as identity key.
- Configure session idle/max duration, short access-token TTL (initial proposal 5–10 min), rotate/invalidate refresh according to IdP configuration; logout clears local session and invokes IdP logout. Token revocation is not instantaneous for self-contained JWT: use short TTL, and require reauthentication or live policy for sensitive operations. Protect account updates and admin actions with step-up/MFA where configured.
- Provision learner preference idempotently on first authenticated use; onboarding completion is persisted, not inferred from localStorage; support multi-device profile. Auth guard sends anonymous learners to login and returns to authorized intended route; onboarding guard sends new learners to onboarding, then diagnostic. Add auth entry/redirect route without removing the 16 product screens.

### 34.2 Authorization (what is the caller allowed to do?)

Use realm/client role mapping to Spring authorities with explicit allowlist. Default-deny unknown routes. Roles and scopes are enforced server-side; UI visibility is not security. A role does not bypass ownership.

| Permission/resource | LEARNER | CONTENT_AUTHOR | CONTENT_REVIEWER | ADMIN |
|---|---|---|---|---|
| Own profile, plan, drafts, attempts, assessment, flashcards, coach | Own | Only if also LEARNER; own | Only if also LEARNER; own | No implicit learner data access |
| Published catalog, permitted sources | Read | Read | Read | Read |
| Create/edit content drafts, AI draft generation | No | Yes, assigned drafts | Read for review | Operational management |
| Review/approve/reject content | No | No | Assigned content; not own authored revision | Explicit reviewer role required |
| Publish/retire approved content | No | No | No by default | Explicit permission, rights/review gate |
| Account role assignments, disable account, audit | No | No | No | Explicit admin permission, audited |

Service identities use separate confidential clients, client-credentials and scoped audiences. Example: assessment worker can fetch only submitted snapshots for its jobs; profile consumer can read authorized finding projections; only AI Tutor may invoke OpenAI. Internal paths unavailable on public Gateway; validate caller service identity and resource purpose, never trust X-User-Id from incoming clients. Strip reserved headers. For synchronous delegated calls propagate verified learner context under explicit token exchange/relay policy; for asynchronous jobs verify trusted event and job/attempt ownership before accessing data. Kafka ACLs and producer identities restrict topics; event fields alone are not proof of authorization.

| Route pattern | Policy |
|---|---|
| Keycloak hosted sign-in/register/reset | Public browser flow, anti-abuse and verification |
| GET /api/v1/profile/me | Authenticated LEARNER; own subject |
| /api/v1/profile/** | LEARNER; own profile, no client-editable roles/estimated scores |
| GET /api/v1/content/** | Authenticated permitted reader; published-only, answer keys gated |
| /api/v1/practice/** | LEARNER; own sessions/attempts/media; enforce state and version |
| /api/v1/assessments/** | LEARNER; owned attempt/evaluation; no provider logs |
| /api/v1/ai/** | LEARNER; owned thread/attempt, guided mode, quotas |
| /api/v1/admin/content/** | Explicit author/reviewer/admin permission depending on operation |
| /internal/** | Service identity plus narrow scope/audience; no public passthrough |
| /actuator/** | Network restricted; only minimal liveness/readiness allowed to probes |

Implement row-level scope in repository queries, e.g. findByIdAndOwnerId, plus application checks for relationships (attempt must belong to session, evaluation to attempt, media to owned upload). Use Spring Security method-level authorization for sensitive business actions (e.g. @EnableMethodSecurity, @PreAuthorize with mapped roles). Authn failure → 401, insufficient action role → 403, absent or unowned private resource → 404 (consistent non-disclosure). Validate DTO allowlists; reject or ignore documented unknown sensitive fields, never bind DTO directly to entity.

### 34.3 M2 engineering issues (blocking dependency for M3–M5)

| ID | Code/infra deliverable | Acceptance |
|---|---|---|
| M2-01 | Keycloak realm config, clients, role mapping, test accounts, secret-free template | Register/verify/login/reset/logout tested locally; default role LEARNER |
| M2-02 | Gateway security, BFF session or documented dev bearer flow, CORS/CSRF, key validation | Invalid/expired/wrong issuer/audience rejected; protected routes 401 |
| M2-03 | Spring Security config + method security in resource services; scoped service clients | Direct call cannot bypass gateway; denied role 403; cross-service audience and internal route rejection |
| M2-04 | Profile Flyway + subject mapping + onboarding/preferences APIs | Idempotent provision; multi-device and ownership tests |
| M2-05 | FE auth session adapter/guards/login link/logout/onboarding route, reset cache | Preserve 16 screens; restore allowed deep link; no tokens in localStorage |
| M2-06 | RBAC/ownership test matrix, security audit, abuse caps, migration protection | Two learners, reviewer, admin and service-client tests; no anonymous paid endpoint |

M1 prepares identity infra and a minimal authenticated smoke route; M2 completes auth and authorization before feature services. Each future service must implement its policy and tests as part of its own milestone, not defer authorization to M9. M9 is audit/hardening, not first security implementation. Existing Express Gemini endpoints must remain private or disabled until protected; remove after OpenAI cutover.

## Security, privacy and reliability

Keycloak Authorization Code + PKCE; gateway and resources validate token issuer, audience, signature, expiration. User ownership on all service queries and AI tools; admin/content reviewer role separate. No production credentials in AI development or learner runtime agents. Use TLS, isolated DB permissions, environment secrets and scoped tokens.

Audio, transcripts and essays are personal data. Explicit consent, retention and deletion, export, private object storage and short-lived signed URLs. Delete embeddings and derived records for user data. Provider settings and transfer/retention rules reviewed before real users. No private data in shared RAG or training by default. Redact logs and traces. Prompt injection defenses, allowlisted tool parameters, output validation and no unrestricted SQL or HTTP tools. Rate limits and token budget per learner; fallback useful feedback, retry safely; no unbounded agent loops.

## Admin Console extension (v3.1)
Admin Console fine-grained AI_VIEWER, AI_OPERATOR, AI_BUDGET_MANAGER and SECURITY_ADMIN grants extend the role policy in [ADMIN-CONSOLE](../product/ADMIN-CONSOLE.md).

## RAG authorization
M2 define narrow retrieval, embedding, knowledge author/reviewer/publisher and operator grants; implement endpoint checks as each milestone activates. Internal retrieval accepts verified service identity/purpose, not browser bearer alone; filters publication and rights at SQL boundary. Profile API returns only owner-authorized bounded fields. No private learner content in shared index or shared cache. Authorized ingestion validates file size/type and rejects unsafe active content, SSRF/link fetching and archive bombs; treat retrieved text as untrusted. Revocation must invalidate active retrieval and citations before response release.


## M2 implementation under review — 01/12/2026

The activated resource remains Learning Profile only; no future domain service/client is scaffolded. Keycloak owns registration, email verification, password reset/change and logout. Its 26.8 default registration flow verifies email before collecting the password; that security default is retained. The fixed `action=password` login variant adds only `kc_action=UPDATE_PASSWORD`, preserving normal state/nonce/PKCE/callback checks. No arbitrary action or redirect is forwarded from the browser.

For public Profile requests, the BFF refreshes its shared-session authorized client and checks live token activity at Keycloak before routing. Disabled/deleted users or revoked sessions receive 401 and the BFF session is invalidated; renewal/introspection outages fail closed, without forwarding a mutation. Identity calls are bounded. JWT signature/issuer/audience/expiry validation and LEARNER ownership checks remain independently enforced by the resource service; ADMIN/reviewer alone never grants learner access. Internal resource ports stay private. The internal JWT boundary uses short-lived tokens; it does not independently introspect every request, so production network restrictions remain mandatory.

Access tokens routed through this BFF include both `bandup-api` (resource audience) and `bandup-bff` (introspection caller). This follows [Keycloak's audience validation requirement](https://www.keycloak.org/docs/latest/upgrading/index.html); compatibility switches that skip audience validation are not enabled. Old tokens without BFF audience require a fresh login after realm configuration updates. Realm import affects a fresh realm only; existing deployments must add the BFF audience mapper through reviewed Keycloak configuration management before rolling out this gateway. Do not reset or delete a realm/volume.

Browser JavaScript receives subject/session metadata and CSRF only, never access/refresh tokens. Logout/401 abort protected requests and unmount account data; local practice-preview drafts are keyed by verified subject, remain durable on this device and are not silently migrated from old unscoped keys. Production durable practice drafts belong to M4. Admin role preview remains explicitly a demo and cannot change tokens or resource authorization.

Keycloak's existing brute-force protection and session/token lifetimes remain in force; no proposed business quota was activated. All legacy paid AI routes remain disabled (410). Registration/verification/reset/change, refresh, independent device sessions, BFF restart, disabled-account rejection and CSRF are exercised using disposable users and an isolated SMTP sink. The sink has no relay and accepts only `@example.invalid`; it is absent from normal/staging Compose. Real SMTP delivery/TLS, operational rate policies, MFA/step-up where configured and staging review remain release gates, not claims from local tests.

## M2 v4 implementation contract — 02/12/2026
Gateway owns GET /api/v1/admin/me/permissions (OpenAPI 1.3.0), no new domain service. Every call refreshes the BFF access token if needed and introspects at Keycloak. Only resource_access.bandup-admin.roles grants are accepted: AI_VIEWER, AI_OPERATOR, AI_BUDGET_MANAGER, SECURITY_ADMIN. Realm ADMIN alone does not grant operations. Response has sorted roles/permissions, Cache-Control no-store, no learner payload. Unknown/absent grants produce 403, inactive identity 401 with session invalidation, IdP failure 503. The access token's grant snapshot lasts at most the configured 300-second TTL; grant removal is effective on renewal (tested with 15-second disposable TTL). Account disable/revoke is checked live. High-risk mutation APIs and step-up remain inactive until their milestones.

FE denies direct admin navigation without a fresh server snapshot; admin-only accounts do not call the Profile API to open Admin. Production displays verified access and unavailable operation states, not sample usage or role simulator. Original sample console source and fixture tests are retained as design references, but the simulator is not mounted in the application.

App abuse protection: per authenticated subject, atomic Redis counter with 60-second TTL from first request; shared 120 reads/minute and 30 mutations/minute across Profile and the Admin permission endpoint. Separate buckets, SHA-256 subject keys, no raw subject in Redis rate keys. Configurable positive JVM properties bandup.abuse.reads-per-minute / writes-per-minute; no env-file changes. This fixed window can permit adjacent-window bursts, not a sliding-window or paid AI quota. Redis failure/timeout fails closed503; cap rejection429/Retry-After before IdP/domain dispatch. Login remains covered by Keycloak brute-force policy; ingress anonymous flood protection belongs to deployment hardening.

Existing realm rollout: add the three bearer-only resource client definitions and their client roles; add the bandup-admin client-role mapper on bandup-bff with access-token and introspection claims. Assign Admin roles explicitly through controlled Keycloak workflow; never default grants. Do not replace the realm, reset users or rerun fresh-volume init. Renew existing sessions/tokens to adopt mapper changes. Remove grants/revert application delta for backout, preserve users and volumes.

M3 activation: BFF access tokens additionally carry bandup-content audience and its client roles. Content validates its own audience and requires realm CONTENT_AUTHOR plus KNOWLEDGE_AUTHOR for draft/submit; CONTENT_REVIEWER plus KNOWLEDGE_REVIEWER for assigned independent review; KNOWLEDGE_PUBLISHER for publish/retire. Realm ADMIN alone does not grant any write. Service tokens granted reviewer roles are used only as clearly synthetic CI actors; production reviewer grants must be assigned to the qualified independent reviewer via controlled owner workflow. No automated reviewer is authorized by successful tests. Live BFF identity/caps/CSRF cover Content routes; unimplemented internal retrieval/embedding remain blocked.

M4: Practice resource validates its own bandup-practice audience + LEARNER, derives ownership from subject and rejects private unowned IDs404. BFF token gets additive Practice audience; live identity/CSRF/app caps extend to Practice. Exact Content lookup delegates verified learner JWT via bounded no-redirect HTTP, not headers/anonymous service identity. No internal attempt route is exposed before M5 purpose-scoped worker authorization. Kafka staging/prod requires authenticated TLS + reviewed narrow producer/topic ACLs; dev messaging profile is private PLAINTEXT only.

## M5 activation
M5 activates three private confidential worker identities and narrow resource scopes; browser gets Assessment/AI audiences but no internal worker grant. BFF live identity/CSRF/caps cover new routes; resource services enforce owner/admin roles. Only AI Tutor receives OpenAI key; default disabled, test fake rejected in production. Admin policies default deny, paid calls reserved atomically, raw inputs absent from operational read APIs. Current rights reverified for generated and historical source-backed responses. No real secret env file was accessed or changed.


## M10a implementation update —08/12/2026

M10a uses owner JWT plus purpose-bound HMAC300s app media links; no anonymous bucket/browser provider keys. Only ai-tutor-worker with correct Practice audience and MEDIA_READ may fetch internal voice/media. Owner permits creating a missing ignored local env once0600 with blank API keys; existing secret files remain unopened/unmodified. Personal-local auto provider selection needs explicit flag, local profile and loopback origin; paid opt-in/production release review gates remain. See engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md via MASTER.

## BandUp account-access follow-up — 10/12/2026

Owner retained Keycloak and approved native branded login/registration plus controlled role management in Admin. Gateway handles exact-email lookup and one allowlisted grant change; SECURITY_ADMIN must be live and recently authenticated (300s), browser-session delegated, CSRF protected and abuse capped. No self, service-account or root-admin changes. Existing AI operations persists audit intent before the IdP call and verifies outcome afterward; partial/unknown changes require state inspection. No distributed transaction or immediate revocation of all existing JWTs is claimed. Existing token TTL/renewal rules remain. Native admin events remain enabled, and trusted SECURITY_ADMIN delegates Keycloak manage-users/view-users/query-users/view-clients; no new service credential. See [handoff](../engineering/AUTH-ADMIN-HANDOFF.md) and contracts/openapi/identity-v1.json. Earlier read-only Admin notes describe the prior baseline. First owner bootstrap remains explicit and owner-operated; no automatic elevated registration.
