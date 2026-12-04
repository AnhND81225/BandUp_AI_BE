# M3 — Content service and reviewed registry

Owner scope: 04/12/2026, merge M2, create a NEW branch before M3, finish M3 and stop for review. Task M3-CONTENT; risk HIGH (new owned DB/migrations and security). Paired m3-content branches start from BE634ff41 / FE9c668f6, both actual merged M2 main heads. M0–M2 reconciliation is PR-HISTORY-CHECK.md. No M3 merge, staging deployment or M4 approval.

## Scope and contract

Content owns source/rights, skills, immutable writing versions, review/publish/audit, knowledge versions/chunks. Activate existing planned Content boundary only. PostgreSQL17 major and all Profile migrations/volumes preserved. Content has separate content_db/content_app and fresh V1/V2 Flyway history. Additive provisioning handles existing volumes; init scripts do not run again automatically. No pgvector, Kafka, provider call or RAG publication.

Content OpenAPI1.0.0, BFF/Profile1.4.0 additive content grants. Routes under /api/v1/content and /api/v1/admin/content. All commands require Idempotency-Key; different payload reuse409, optimistic transition version, server-generated actor/reviewer authority. Sources start UNKNOWN; assigned independent reviewer verifies permission evidence. Drafts may be prepared while rights unknown, submit/review/publish require applicable verified/unexpired rights. Source rows are locked through transition. Author cannot review own revision; unrelated reviewers denied. Publisher requires explicit client grant; realm ADMIN alone insufficient. Knowledge approval remains nonretrievable in M3.

## Business acceptance → runnable evidence

| Rules | Behavior | Evidence |
|---|---|---|
| AUTH01/03/05/07, ERR04 | Gateway live identity + Content JWT audience/role+client grants and method checks; no implicit ADMIN; private ports/DB | ContentIntegrationTest.rolesValidationAndOwnerIsolationRejectForgedAccess, JwtValidationTest, native Keycloak content-smoke.py |
| CNT01/02/05/11, RAG01 | Provenance/permission metadata, UNKNOWN/expired quarantined, published-only catalog | rightsAndIndependentReviewGatePublishedCatalogAndPreventAnswerLeakage; expiredRightsBlockNewDeliveryAndFuturePublish |
| CNT04/08/15, RAG02 | Explicit reviewer evidence/hash, assigned non-author identity, no auto-approval or official scores | lifecycle integration + role negatives; seed review gate |
| CNT09 | New immutable revision, atomic active version, history retained; stale refs404 | publishedPayloadIsImmutableAndNewActivationRetainsOldVersion |
| RAG02/03 | Immutable document/chunk/hash/section/UTF-16 offsets, no answer-key mixing, no indexed/published knowledge | knowledgeChunksPreserveHashAndOffsetsAndNeverBecomeRetrievableInM3; authorized Markdown export |
| ERR01/02/05/15/18 | Problem Details, idempotent commands, stale version409, malformed400/field422 and owner404 | idempotencyAndVersionConflictsDoNotRepeatAuditOrOverwrite; validation tests |
| CNT05/15 | Candidate seed repeatability, no invented human review | candidateCorpusImportsAsDraftsAndDoesNotSelfApprove, import-content-seeds.py + native smoke |
| Data preservation | Additive schema upgrade; existing Profile untouched | additiveTaxonomyUpgradePreservesExistingSourceAndDraft; migration hashes; DB isolation smoke |
| FE contracts | Typed catalog, exact server version, account/version local drafts, denied/unavailable states | FE content.test.ts; full browser Learning Hub→Studio, isolation, mobile Admin author workflow |

## Corpus approval gate

20 candidate fixtures are authored for this project, not scraped material. AI drafting is not legal ownership verification or qualified content review. Source metadata explicitly states pending rights verification. Each fixture includes stable sourceFixtureId, fixtureId, skillId and revision. Import assigns real server source/version IDs to the authenticated author and nominated independent reviewer; exported Markdown includes those exact IDs/hash. Import itself only creates UNKNOWN sources and DRAFT revisions, never verifies/publishes. Owner must appoint reviewer and supply actual evidence before accepting reviewed-corpus exit criteria. Synthetic CI reviewers prove enforcement, not expertise or actual seed approval.

## Verification and release

Java21 Maven verify; all Content/PostgreSQL and prior Gateway/Redis/Profile suites; FE lint/build/tests; OpenAPI lint; env boundary/dependency/secret scans; full isolated browser Compose; correct-head CI. Max two repairs per identified defect; record root cause, no test suppression. Existing accepted limitations (private branch-protection plan, staging SMTP/TLS, image operational gates) retained.

Provisioning/backout instructions in M3-HANDOFF. No destructive rollback, no unknown volume cleanup. Stop with PRs/evidence and corpus review gate for owner approval. M4 remains TODO.
