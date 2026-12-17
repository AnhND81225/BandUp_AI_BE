# BandUp native sign-in and account access — 10/12/2026

Owner chose to retain Keycloak, preserve BandUp presentation and manage application grants
inside Admin. Scoped auth/admin follow-up, not M10b or an identity-service rewrite.
Branches: `codex/bandup-auth-admin` in both repositories. Existing startup and public-entry
changes are merged (BE22/main45e0d6d and FE28/mainb8696a8).

Latest follow-up 11/12/2026: the paired `solo-admin` change supersedes the role-picker
and initial grants described below. The additive bootstrap now provisions composite Admin;
see [SOLO-ADMIN-HANDOFF](SOLO-ADMIN-HANDOFF.md). Historical evidence below remains valid.

## Delivered behavior

- Preserve BandUp's existing public/login screen. A separate Create account action enters
  native registration through BFF/PKCE and preserves the intended route. The `bandup` theme
  extends Keycloak's own templates for login, registration, validation, verification, reset
  and MFA. Login and registration share aligned form edges with a stacked brand panel below 768 px.
  The password toggle remains a native button inside the field. No React password form, password grant or browser token storage.
- Admin → Permissions & RBAC finds one human account by exact email and confirms granting
  or revoking one role: AI_VIEWER, AI_OPERATOR, AI_BUDGET_MANAGER, KNOWLEDGE_AUTHOR,
  KNOWLEDGE_REVIEWER or KNOWLEDGE_PUBLISHER. Author/reviewer grants ensure their required
  realm role; revocation removes the client grant and preserves other realm assignments.
- Require SECURITY_ADMIN in the introspected token and live IdP mapping, a delegated BFF
  session and authentication within five minutes. Verification uses prompt=login, max_age=0
  and PKCE, requesting the optional `kc-admin-api` scope only for this verification. Ordinary sign-in does not request this scope. Exclude self changes, worker targets and SECURITY_ADMIN assignment. Show
  inherited grants separately; they must be changed at their source. Verify effective access
  after each mutation so inherited access cannot produce false successful revocation.
- Gateway owns orchestration; Keycloak owns identities/grants; the existing AI operations
  ledger owns durable receipts. Commit REQUESTED with the observed prior client grant before IdP mutation and VERIFIED with the observed result after
  a fresh read. On partial/unknown results, append CHECK_REQUIRED where available, report
  failure and require state inspection. Audit same-key input conflicts fail; finalized keys are rejected before reapplying a former change. No automatic
  mutation retries or cross-service transaction claim.
- No new domain service, shared DB, migration change, default administrator, hardcoded
  password, provider call or owner-container mutation. Preserve existing migrations/volumes.

## First owner setup (owner-operated, once)

A learner cannot bootstrap their own access. After reviewing/rebuilding the changed services
and mounting the new theme, the owner runs:

```sh
python3 scripts/bootstrap-bandup-admin.py --email ducanh.nguyenkl@gmail.com
```

The account must exist, be enabled and email-verified. Confirm the owner email, then enter
existing Keycloak administrator credentials privately; password entry is hidden. The script
never opens env files, accepts passwords in arguments, saves credentials, replaces the realm,
resets users, changes password policies or deletes volumes. It adds the delegated management
composite/mapper, enables native admin events, selects the theme and grants only the selected
owner SECURITY_ADMIN plus KNOWLEDGE_PUBLISHER. It verifies both assignments. The agent
does not run this against owner data.

Sign out/in to BandUp → `#admin` → Permissions & RBAC → Verify identity. Subsequent
ordinary grant changes use the email search. Native registration/reset/verification use the
branded forms, without opening the Keycloak administration console.

Existing realms require additive setup; import JSON changes alone do not update a running
realm. Container recreation/theme mounting remains owner-operated. Never reimport/reset
existing users. The trusted SECURITY_ADMIN composite delegates Keycloak manage-users,
query-users, view-users and view-clients. The UI allowlist does not constrain an IdP administrator
using the native Admin API directly. No management credential is added to the BFF; it uses
the authenticated operator's server-held token.

## Verification and limits

Tests use HTTP stubs, generated disposable
identities, Testcontainers and built-FE fixtures. No paid calls, real-user quality claims or
owner credential contents were opened/printed. One initial FE build used Vite defaults and
may have implicitly loaded env; subsequent builds explicitly disable env loading. This is
disclosed, not represented as proof of zero implicit reads during that initial build.

Safe FE build (from FE repo):

```sh
node --input-type=module -e 'import { build } from "vite"; await build({envDir:false});'
```

Checks cover role removal, stale/missing authority, CSRF/unknown routes, grant/revoke,
unavailable audit, self/worker/allowlist rejection and inherited-role recovery. The DB audit
check verifies persistence, duplicate receipt idempotency, input conflict and fresh operator
enforcement. UI fixtures cover responsive layout, confirmation/cancel, no blind retry,
inheritance/self protection and native registration routing.

## Backout

Revert scoped application/theme code and remove explicit owner grants/delegated composite/
mapper through controlled IdP workflow as appropriate. Retain users, DBs, volumes and audit.
No merge/deployment or live owner bootstrap is self-approved.

Keycloak 26.8.2 requires its built-in `kc-admin-api` scope and realm Admin API audience.
Bootstrap attaches that existing scope as optional; it does not disable audience enforcement
or add it to ordinary sign-in. See the [upgrading guide](https://www.keycloak.org/docs/latest/upgrading/index.html#admin-rest-api-now-enforces-an-audience-check).

References: [Keycloak themes](https://www.keycloak.org/ui-customization/themes),
[Keycloak Admin REST API](https://www.keycloak.org/docs-api/latest/rest-api/).

## Local evidence

- Java 21 full reactor `./mvnw -B spotless:apply verify` passed. Modified Gateway/AI modules
  are rerun with `./mvnw -B -pl gateway,services/ai-tutor-service -am spotless:apply verify`
  after final auth/audit changes. Current Surefire reports total160 tests,0 failures/errors/skips (full reactor plus final changed-module rerun).
- `python3 -m unittest discover -s scripts -p 'test_*.py'`: 20 passed.
- `python3 scripts/check-secret-boundaries.py`: passed; filename/ignore checks only.
- `python3 scripts/check-identity-native.py`: passed on Keycloak26.8.2; additive existing-realm
  bootstrap twice, native branded login/registration entry, PKCE code exchange and real
  delegated RAG grant/revoke. Synthetic credentials stay in memory/temporary fixture files.
  Only that randomly named H2 container and random loopback callback server are removed.
- FE `npm run lint`, `npm run format:check`, safe build with `envDir:false`: passed.
  `test:api`43, `test:admin`7 and `test:legacy`4 passed (54 total).
- Built-FE `tests/identity-ui.mjs`: passed at390/768/1440; confirmation/cancel, CSRF,
  verified DTO updates, unknown-outcome inspection, inherited/self restrictions, viewer
  denial, registration return hash. Existing `test:public-ui` passed at390/768/1024/1440.
  Browser harness uses BE scripts/browser's pinned Playwright and installed Chrome;
  `BANDUP_PLAYWRIGHT_MODULE` and `BANDUP_TEST_CHROME` are explicit test-only command options.
- `npm run contracts` in BE scripts/browser validates all14 OpenAPI descriptions; existing
  style warnings are reported by the CLI. `git diff --check` passes in both repositories.
- Native/FE screenshots were inspected locally. Generated PNGs remain under ignored
  `artifacts/identity`; CI uploads only those synthetic screenshots.

No real owner bootstrap, owner-stack rebuild/start, merge, deployment or provider call was
executed. Live activation remains pending owner review and bootstrap. CI status belongs to
its exact PR head and must not be inferred from these local receipts.
