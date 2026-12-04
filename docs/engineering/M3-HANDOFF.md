# M3 implementation handoff

04/12/2026. New m3-content branches on merged M2. Implementation is intended for review, not auto-merge or production. Prior milestones verified in PR-HISTORY-CHECK. See M3-TASK for BR mapping and security/data boundaries.

## Behavior

Content service owns PostgreSQL content_db and FlywayV1/V2. Source registration requires provenance/author/allowed uses/evidence reference/attribution/assigned independent reviewer. Sources start UNKNOWN. Reviewer records verification evidence; unknown, rejected/revoked or expired sources are excluded. URL metadata is never fetched. Rights are checked again when submitting, approving, publishing and reading catalog; no permission-by-URL assumption.

Writing revision payload/hash, reviewer assignment and metadata are immutable; edits create new revisions. Assigned non-author reviewer approves/rejects after submission. Explicit KNOWLEDGE_PUBLISHER activates only approved, rights-eligible revision. Parent row lock serializes publication; previous revisions persist. Retired/stale/unpublished/ineligible item requests404; no answer-key/hint/private reviewer payload in public catalog. Cursor is the last version UUID, stable ascending pages with exact type/skill/track filters.

Knowledge revision/chunks retain concept text, section, content hash, source, skill/track/language/objective and offsets; review states are DRAFT→PENDING_REVIEW→APPROVED/REJECTED. APPROVED is still not retrievable. No embedding/index/publish route in M3. Authorized Markdown export carries actual IDs, state and hash.

Commands have actor-scoped UUID idempotency, DB advisory lock and transactional result/audit. Same key/payload returns same result; mismatch409. Transition version mismatch409. No identity from custom headers/body; reviewer assignment does not grant a role. Resource independently verifies issuer/signature/expiry/audience bandup-content, and enforces realm role plus client author/reviewer permission; publisher explicit client grant. Gateway uses live identity, CSRF and existing technical app caps. Admin permission snapshot adds content grants without granting AI operations.

FE preserves route names and visual conventions. Learning Hub loads published catalog; Writing Studio revalidates exact selected version and displays server prompt. Draft storage is verified-subject+version scoped. Unavailable task references show an actionable unavailable state; no hardcoded/mock fallback. Assessment/submission stay honestly pending M4/M5. Admin Content tab supports provenance registration, source review, assigned revision preview/submit/review/publish/retire and versioned Markdown. Failed requests keep form input; no blind retries. Legacy sample Studio source retained but not mounted.

## Human corpus review is pending

content/seed-v1 contains10 original candidate writing prompts (8 Task2,2 Academic Task1 fictional tables) and10 grammar/writing knowledge units, JSON manifest and versioned Markdown. These are AI-assisted candidates, not human-reviewed/calibrated items or official materials. scripts/import-content-seeds.py takes origin/token/reviewerId via stdin, registers UNKNOWN source and20 DRAFT revisions through actual APIs with stable idempotency keys. No key/env file access, no automatic publication. Operator stores only returned ID mapping; do not save stdin tokens.

Seed sourceFixtureId is a stable fixture identity, not a fabricated DB source ID. Returned source.id is the database identity; authorized Markdown export includes exact DB source/version/skill IDs. Real reviewer must inspect full content, verify permission scopes and enter evidence through controlled identity before publication. Owner acceptance of reviewed seed exit remains pending. Test-only sources/reviewers are explicitly synthetic and never represent real corpus approval.

## Existing-volume rollout (operator only, not run on user data)

1. Keep PostgreSQL major17 and backup existing volumes through established operator procedure. Inject CONTENT_DB_PASSWORD from runtime secret store (example adds only an empty placeholder). No secret env file read/write.
2. Existing postgres volumes do not rerun init mounts. With explicit operator authorization, provision using the additive script: `docker compose --env-file /dev/null -f infra/compose.yaml exec -T -e CONTENT_DB_PASSWORD postgres psql -U postgres -f - < infra/postgres/content.sql`. Compose must already receive new runtime config. Script creates role/database only if absent, updates injected role password, limits CONNECT to content_app. It never drops or resets a DB. Coordinate credential rotation before running; do not run against unknown deployments.
3. Review Keycloak BFF content audience + client-role mapper changes and apply additively to existing realm. Preserve users/roles; import on startup is fresh-realm only. Assign CONTENT_AUTHOR+KNOWLEDGE_AUTHOR and CONTENT_REVIEWER+KNOWLEDGE_REVIEWER explicitly; publisher gets KNOWLEDGE_PUBLISHER. No default registration grants. Renew sessions for new audience/grants.
4. Only after provisioning, deploy new Content image (8082 internal only) and updated Gateway/FE. Staging script requires explicit CONTENT_DB_PROVISIONED confirmation. No staging/production was deployed by this task.
5. Backout routes/application images to compatible prior versions, retain content_db and its append-only history; never down-v/reset realm/edit applied Flyway. V1/V2/V3 Profile migration hashes unchanged. No pgvector image upgrade in M3.

## Evidence

Actual command/test/scan results and correct commit PR links are supplied in verification-m3.json, paired PRs and user-facing M3-RESULT. Run ./mvnw -B verify on Java21; npm run lint/build/test:api/test:admin/test:legacy in FE; npm run contracts in scripts/browser; scripts/check-secret-boundaries.py; python3 scripts/local-check.py --frontend for real browser, plus standard no-FE CI smoke. No paid API or real learner data. Existing nine OpenAPI metadata/redirect warnings and Vite __dirname warning are not suppressed.

Stop for owner review before M3 merge or M4. Implementation, CI, actual corpus approval, merge and deployment are distinct statuses.

Local final results: Java21 clean verify29 tests; FE lint/build21 tests; four OpenAPI specs valid/nine existing warnings; Critical0/secrets0 source scans and npm audit0. Full browser smoke verified native Content grants/rights/review/publish,20 candidate drafts with no automatic publication, catalog→studio exact version, owner isolation, mobile Admin source selection/create/reason-required submission, all existing identity/session/outage checks. The new additive-provisioning rerun assertion is included in CI smoke as well.

Repairs during implementation: typed test authorities needed GrantedAuthority-compatible array; method-denied errors needed the explicit403 handler; invalid UUID parameter needed400 mapping; inactive knowledge publish remains403/default-deny. Import helper variable shadowed Python http module; renamed opener. Admin source dropdown needed explicit label/control association for accessible exact selection. All corresponding checks retained; no disabled tests or bypassed security.

Final review repair: publisher-only accounts must list/inspect APPROVED/PUBLISHED/RETIRED writing revisions to publish or retire from Admin. Added a PostgreSQL regression covering publisher listing/detail, retirement and learner404, plus native Keycloak smoke assertions. Draft privacy and explicit publisher grants remain enforced.
