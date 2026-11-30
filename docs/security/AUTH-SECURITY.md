# Authentication, authorization and privacy

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Authentication and Authorization implementation specification (M1–M2)

Architecture decision: keep **Keycloak as Identity Provider** rather than building a custom password/JWT issuer. Spring Security validates identity and enforces policy at the Gateway and every resource service. This is a mandatory prerequisite for enabling any paid AI API. Keycloak owns users, credential hashes, verification, reset tokens, refresh sessions and roles; Learning Profile owns application data. Do not duplicate password, user credentials or refresh tokens in each domain DB. Five domain services remain unchanged.

### 34.1 Authentication (who is the caller?)

- Keycloak realm bandup; confidential gateway/BFF OIDC client with Authorization Code + PKCE S256 (secret held only server-side), exact redirect URI and origin allowlists; disable implicit/password grants. Separate realm/client secrets and issuer configuration per environment.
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

## M2 implementation under review — 01/12/2026

The activated resource remains Learning Profile only; no future domain service/client is scaffolded. Keycloak owns registration, email verification, password reset/change and logout. Its 26.8 default registration flow verifies email before collecting the password; that security default is retained. The fixed `action=password` login variant adds only `kc_action=UPDATE_PASSWORD`, preserving normal state/nonce/PKCE/callback checks. No arbitrary action or redirect is forwarded from the browser.

For public Profile requests, the BFF refreshes its shared-session authorized client and checks live token activity at Keycloak before routing. Disabled/deleted users or revoked sessions receive 401 and the BFF session is invalidated; renewal/introspection outages fail closed, without forwarding a mutation. Identity calls are bounded. JWT signature/issuer/audience/expiry validation and LEARNER ownership checks remain independently enforced by the resource service; ADMIN/reviewer alone never grants learner access. Internal resource ports stay private. The internal JWT boundary uses short-lived tokens; it does not independently introspect every request, so production network restrictions remain mandatory.

Access tokens routed through this BFF include both `bandup-api` (resource audience) and `bandup-bff` (introspection caller). This follows [Keycloak's audience validation requirement](https://www.keycloak.org/docs/latest/upgrading/index.html); compatibility switches that skip audience validation are not enabled. Old tokens without BFF audience require a fresh login after realm configuration updates. Realm import affects a fresh realm only; existing deployments must add the BFF audience mapper through reviewed Keycloak configuration management before rolling out this gateway. Do not reset or delete a realm/volume.

Browser JavaScript receives subject/session metadata and CSRF only, never access/refresh tokens. Logout/401 abort protected requests and unmount account data; local practice-preview drafts are keyed by verified subject, remain durable on this device and are not silently migrated from old unscoped keys. Production durable practice drafts belong to M4. Admin role preview remains explicitly a demo and cannot change tokens or resource authorization.

Keycloak's existing brute-force protection and session/token lifetimes remain in force; no proposed business quota was activated. All legacy paid AI routes remain disabled (410). Registration/verification/reset/change, refresh, independent device sessions, BFF restart, disabled-account rejection and CSRF are exercised using disposable users and an isolated SMTP sink. The sink has no relay and accepts only `@example.invalid`; it is absent from normal/staging Compose. Real SMTP delivery/TLS, operational rate policies, MFA/step-up where configured and staging review remain release gates, not claims from local tests.
