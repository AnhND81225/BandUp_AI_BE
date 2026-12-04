# M4 — Practice and lazy route handoff

Owner approved M4 including FE lazy loading04/12/2026. New m4-practice branches from merged M3: BE main878b2aa / FE main d91d772. Stop before M4 merge/deploy or M5. Real corpus review remains a separate M3 gate; no seed is auto-approved or published by Practice.

## Delivered behavior

Practice owns practice_db/practice_app, new FlywayV1, sessions/attempts/responses/idempotency/outbox. Existing Profile and Content migrations and volumes are unchanged. GUIDED/INDEPENDENT writing only: immutable session mode and writing-practice-v1 policy, server start/submission timestamps. Diagnostic/exam are rejected until their owned policies exist; no frontend exam deadline claims or automatic progress/mastery.

Start resolves exact Content ID/version over bounded, authenticated delegated HTTP (no direct Content DB access). Store public-safe prompt snapshot and exact contentVersionId/numeric revision/skill/track/type. Snapshot allowlist removes any fields outside the public Content contract. Submit rechecks eligibility, fails closed for unavailable/retired/rights-ineligible source, preserves draft and never silently substitutes a new exercise. Owned historical work remains readable; new work/submit needs current eligible content. Content timeout504 and unavailable503 are distinct from source/version404.

Draft saves serialize with submit using the attempt row lock and expectedRevision. Reads are one SELECT without row locks. Owner from verified token; LEARNER enforced at Gateway and Practice, wrong audience rejected directly by resource. No ADMIN/reviewer bypass. Submitted text, content snapshot/identity and mode cannot be changed; new attempt may link an owned prior submission. GET/list provide owner-only restore, no fabricated assessment score.

POST commands use owner-scoped UUID Idempotency-Key + request fingerprint + advisory transaction lock. Repeated submit with identical key/payload returns original202/event ID; mismatch409. Empty text422. Max100000 characters is a technical request bound, not a grading threshold or claimed IELTS minimum. Submit commits response state and one minimal attempt.submitted outbox row atomically. The202 means persisted submission, not completed assessment.

## Kafka and delivery

Topic bandup.practice.events.v1, schemaVersion1; machine schema contracts/events/attempt-submitted-v1.json. Envelope includes opaque owner/attempt/content IDs, revisions, skill/track/type/mode/policy and correlation; no essay/audio/email/prompt. Partition by owner for broker-local ordering; consumer still checks aggregate revisions and relationships.

Relay claims at most10 due rows/cycle using FOR UPDATE SKIP LOCKED, lease30s, then sends outside the short claim transaction. Producer acks=all/idempotence, bounded request/delivery blocking and three SDK retries. Mark DELIVERED only after broker ACK. Retry transient outage with persisted exponential delay2–32s; stable event ID, possible duplicate after ACK-before-DB-mark crash. Permanent serialization/oversize rejection is durable FAILED quarantine with error code, never silently dropped. GET attempt exposes publication status; owner can check state, failed delivery needs operator support rather than duplicate submission. M5 owns actual assessment consumer and transactional dedup with business changes; this milestone does not claim exactly-once end-to-end or implement a fake assessor.

Local Compose `--profile messaging` uses pinned apache/kafka:4.1.2 with private ports/network and named kafka-data. Omitting messaging leaves outbox pending until a broker is available; DB HTTP readiness remains useful. Local PLAINTEXT profile is not the production security design. Staging/prod Practice fails startup unless SASL_SSL, runtime JAAS and explicit reviewed ACL gate are configured; TLS hostname verification stays enabled. Operator precreates topic and grants a narrow authenticated producer only the broker/topic permissions needed; no arbitrary producer/consumer based on owner fields. Remote consumer identities/ACLs and relationship checks are required when M5 activates. No real broker credentials were read, generated or configured here.

Primary references checked: [Apache Kafka Docker4.1](https://kafka.apache.org/41/getting-started/docker/), [broker configuration](https://kafka.apache.org/41/configuration/broker-configs/), [Testcontainers Kafka](https://github.com/testcontainers/testcontainers-java/blob/main/docs/modules/kafka.md). No guessed image latest tags or standalone vector service.

## Frontend

All18 route names retained, page modules loaded with React.lazy/dynamic import and Suspense. Route error boundary keeps authentication and provides explicit reload after chunk/network failure. Admin-only entry remains outside LEARNER Profile dependency. Build comparison: entry JS approximately435.90→248.05kB and gzip113.39→78.40kB before/final route split (actual final artifact values in user result). These are bundle metrics, not measured p95/load-time guarantees; total page transfer includes needed shared/page chunks.

Writing Studio restores owned server draft across devices. Autosave debounced2.5s, native typed API, expectedRevision; Saved on server appears only after server receipt. Local backup per verified subject+content version+attempt preserves unsynced text; token storage never added. Concurrent edit conflict loads latest server text, keeps local buffer and requires explicit choice. If another device submitted, show read-only server snapshot and retain accessible unsubmitted device text separately. No blind retry on offline/conflict/unknown outcome.

Submit waits for save receipt, persists stable command intent before network, blocks edits while submitting. Unknown outcome uses Check saved status before retry; backend key/payload guards duplicate outcomes. Submitted response readonly/pending, linked reattempt explicit. Assessment/AI hints remain unavailable until M5.

## Existing-volume and realm rollout (operator gate)

- Preserve PostgreSQL17, prior service DBs and volumes. Inject PRACTICE_DB_PASSWORD through runtime secret store; template adds an empty placeholder only. Existing containers/volumes do not rerun init automatically. With explicit operator authorization: `docker compose --env-file /dev/null -f infra/compose.yaml exec -T -e PRACTICE_DB_PASSWORD postgres psql -U postgres -f - < infra/postgres/practice.sql`. This creates role/DB if absent and applies injected password/connect isolation. Coordinate credentials first; no reset/drop or applied migration edit.
- Apply reviewed BFF access-token practice audience mapper additively to existing Keycloak realm; do not reset/import over users. Delegate the verified learner token to Content only for exact eligible public task lookup. Fresh login/renewal obtains new audience. Practice gets no BFF/provider secret or open internal API.
- Local bootstrap: `python3 scripts/local-check.py --frontend` creates a randomly named disposable full stack with generated fake credentials, no env files and test SMTP. It cleans only its own volumes. Deployment is separate: use authenticated Kafka and reviewed ACLs/runtime configuration; no production/staging was deployed here.
- Backout compatible app/routes/images while retaining practice_db, immutable submissions, outbox and Kafka data. Stop relays if rolling back coordination is needed; replay retains event IDs and future consumer dedup. Never delete volume/realm or downgrade schema destructively.

## Acceptance evidence

Java21 verify with real PostgreSQL/Kafka, broker pause/recovery and duplicate envelope tests; FE lint/build/API/safety/bundle tests; five OpenAPI specs + event shape/privacy check; env-boundary and source scans; real Chrome/Keycloak/Compose acceptance including autosave/conflict/readonly/device-buffer, lazy network requests/chunk-failure recovery, native Kafka outage delivery and role/DB isolation. Actual counts, exact head CI and commands live in verification-m4.json, paired PRs and M4-RESULT. Do not infer remote CI from local success.

Stop for owner review before M4 merge/deployment/M5. No real corpus expertise, score, production load benchmark or delivery exactly-once claim.
