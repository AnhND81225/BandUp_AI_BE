# M2-V4 — finish authentication/authorization compatibility

Owner approval: 02/12/2026, “hoàn tất m2”, following the v4 gap report. Risk HIGH (auth/grants); work only on existing m2-auth-profile BE/FE branches. No merge, deploy or M3 authorization. Dependencies: M1 merged at e7ab6a9 / 26c0b5f; reuse existing M2 heads. No new DB migration; retain V1/V2/V3 hashes. Bound repairs: identify cause, repair twice per defect, stop on unresolved external blocker; never suppress tests.

## Contract and authorization plan

Gateway/BFF owns `GET /api/v1/admin/me/permissions`. No generic Admin service and no future operation endpoints. Native Keycloak client roles, server allowlist, live identity and private resource boundaries. FE reads effective grants, hides denied navigation and rechecks direct entry; sample production operations remain unavailable. Tests map to BR-AUTH-01/03/05/06/07/08/09 and BR-ERR-04/08/15/17/18.

RAG authorization preparation (BR-AUTH-07, BR-RAG-04/05/06/17):

| Future caller | Resource audience | Required client role | Purpose / activation |
|---|---|---|---|
| Content ingestion worker | bandup-ai-tutor | EMBED_INGEST | Approved chunk embedding, system budget, M5 |
| AI Tutor worker | bandup-content | RETRIEVE | Approved job/purpose and server filters, M5 |
| AI Tutor worker | bandup-content | RETRIEVAL_VERIFY | Recheck evidence rights/version before release, M5 |
| Content author | bandup-content | KNOWLEDGE_AUTHOR | Assigned draft, M3 |
| Independent reviewer | bandup-content | KNOWLEDGE_REVIEWER | Assigned non-own revision, M3 |
| Explicit publisher | bandup-content | KNOWLEDGE_PUBLISHER | Approved rights/review + publish, M3/M5 |

M2 declares bearer-only resource clients and roles only: no service-account credentials, no default role grants, no browser RAG audience mapper. Worker confidential caller clients, exact authorized party/purpose and service-local enforcement ship only with owning M3/M5 endpoints; cannot call RAG now. RealmPolicyTest verifies minting remains disabled and no implicit browser grants; signed JWT tests reject RAG-only audiences at Profile; Gateway tests reject public internal paths even for Admin. No claim that future endpoint authorization already exists.

## Acceptance mapping

| Criterion | Test / evidence |
|---|---|
| Admin 401/403/explicit grants; realm/UI role not trusted | GatewaySecurityTest.adminRequiresExplicitClientGrantsAndUnknownAdminRoutesRemainDenied; browser operator lifecycle |
| No implicit learner access | ProfileIntegrationTest; real operator browser profile403 |
| Live identity, revoked grant after renewal, denied navigation, no production simulator | scripts/browser/login.mjs |
| Default-deny RAG scopes/service audiences | RealmPolicyTest, JwtValidationTest, GatewaySecurityTest |
| Shared atomic abuse limit, independent accounts/buckets, TTL recovery, fail-closed | AbuseGuardTest (real Redis); browser/smoke gateway wiring |
| Existing profile, identity, migration preservation | Existing PostgreSQL integration + full auth browser suite |
| Typed FE grant response, malformed/denied fail closed | src/services/admin.test.ts (FE) |
| Docs reconciled; exact contracts/checks | OpenAPI 1.3.0 lint, STATUS and handoff |

Run JDK21 ./mvnw -B verify; FE lint/build/test:api/test:admin/test:legacy; npm run contracts; env boundaries; full python3 scripts/local-check.py --frontend; source security scans; correct-head CI. Local Docker started without touching existing volumes. Only randomly named test stacks are cleaned.

## Release and backout

Existing applied migrations untouched. Do not roll back by deleting database or identity realm. Realm config needs additive reviewed rollout, not import reset. Revert application delta and remove newly assigned grants if needed, keep data and session policies. Source/permission checks do not certify staging SMTP/TLS or real production infrastructure. Manual owner review/merge still required; private branch protection limitations remain recorded. No future model/rights/learning quota policy approved here.
