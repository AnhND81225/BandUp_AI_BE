# M5 — grounded writing assessment and AI Tutor

Owner authorized M5 implementation 04/12/2026; notify owner when a key is needed. M4 paired PR7 is already merged (BE f083a64 / FE 9854675). New m5-assessment branches from these mains. Stop before M5 merge/deploy/M6. Ponytail full; no secret-env reads/edits, paid CI or migration/volume resets.

Deliver the full first writing slice: native Kafka consumer and transactional event dedup, durable leased Assessment jobs, exact owned immutable Practice service snapshot, task-specific versioned rubric, AI Tutor-only official SDK/provider execution, structured evidence validation, basic exact pgvector RAG and current rights verification, durable usage/reservations/admin controls, real FE feedback/history/coach/text-speaking/revision adapters. No sixth domain service or M6 mastery projection.

BR scope: AUTH01–09; ASMT01–10/12–15 (no objective/audio/overall IELTS claim), TCH02–06/08–11, AI01–13/15, EVT01–06, RAG04–10/12–14 and applicable ERR01–13/15–19. Numeric band release requires independent human grading benchmark. Reviewed M3 corpus and independently labeled retrieval cases remain human gates; synthetic CI fixtures never imply review.

Paid execution defaults disabled. Runtime key is only required for opt-in OpenAI smoke after deterministic acceptance; notify owner and request secure runtime injection then. Unknown/free/pro entitlements are not invented: explicit versioned quota policies default deny; deterministic local test policy is clearly test-only. Costs remain null without an approved versioned rate card. No arbitrary UI model/prompt changes.

Migrations: new Assessment/AI DBs and additive Practice/Content versions; preserve prior checksums. Keep PostgreSQL17.12 Alpine/volume layout while building pinned pgvector extension, admin installs extension in content_db only. Rehearse backup/restore with disposable prior-version data. Existing deployments use explicit additive DB/client/grant provisioning and reviewed backout; no live changes here.

Acceptance: Java21 clean verify with real PG/pgvector/Kafka; event duplicate/crash recovery, ownership/service identities, rubric/evidence/schema negatives, RAG revoked/no-context/wrong-model/injection, atomic concurrent quota and unknown usage, retry/cancel/lease; typed FE tests and actual browser end-to-end fake-provider flow. Contract lint/security scans, exact-head CI and paired PR handoff. Report actual latency/usage for test environment separately from paid/provider quality. No invented human gold or calibration.

## Correction result binding · 14 December 2026

An owned GET /api/v1/practice/step-checks/{id} returns revision as the exact text submitted for that check. Practice verifies the returned AI job ID, attempt ID and REVISION feature before returning a result or recording completion. A mismatched job returns HTTP 502 without changing the step or publishing an event.

Display the check only while the editor matches its submitted text exactly. A different local draft survives reload and is marked unchecked. Restoring the checked text can show its result again without another submission. The check remains assisted practice.
