# M5 — Assessment & AI Tutor: first end-to-end writing slice

Status: IN_REVIEW engineering; actual paid smoke and independent corpus/retrieval/grading review remain gates. See [M5 handoff](../engineering/M5-HANDOFF.md) and [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [OPENAI-INTEGRATION.md](../ai/OPENAI-INTEGRATION.md)
- [KNOWLEDGE-RAG.md](../ai/KNOWLEDGE-RAG.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [EVENT-CONTRACTS.md](../contracts/EVENT-CONTRACTS.md)

- [ADMIN-CONSOLE.md](../product/ADMIN-CONSOLE.md)

- [BUSINESS-RULES.md](../product/BUSINESS-RULES.md)
- [AGENT-WORKFLOW.md](../engineering/AGENT-WORKFLOW.md)

## Scope and implementation checklist

- [ ] Implement BR-ASMT, BR-TCH, BR-AI, applicable BR-ERR; actionable next feedback, validate evidence, admission/metering, admin jobs and state-specific failures.

- [ ] Implement Admin Console usage ledger/reservation/quota restrictions, redacted usage/job APIs, audit, retry/cancel; admission control required before real paid calls.

**Scope:** assessment-service + ai-tutor-service, replace prototype Express Gemini calls with OpenAI API. Follow OPENAI-INTEGRATION.md.

- [ ] Flyway evaluation, assessment_job, finding, rubric_version, processed_events, outbox; AI job, token usage, prompt version in AI DB.
- [ ] Consume attempt.submitted idempotently by eventId and attempt + scorer version. Persist job before acknowledgment. Fetch allowed submission via service-auth API; resolve published task and rubric.
- [ ] Job states QUEUED → RUNNING → COMPLETED or FAILED; lease, bounded retry, timeout and recovery. Provider calls outside DB transactions. Duplicate jobs must not double-complete or double-update profile.
- [ ] OpenAI Java SDK adapter with deterministic fake provider for CI; strict structured output, evidence quotes validated against essay offsets, score validation, rubric dimension findings and uncertainty. Reject malformed outputs and hallucinated evidence; never output hidden reasoning.
- [ ] Writing Task 2 rubric categories: Task Response, Coherence and Cohesion, Lexical Resource, Grammatical Range and Accuracy. Version rubric and scorer; estimate only. Benchmark on owned expert-reviewed examples before enabling real score estimates.
- [ ] GET /assessments/by-attempt/{id}; GET /assessments/{id}; POST /assessments/{id}/retry (authorized, quota-limited). Publish assessment.completed/failed.
- [ ] POST /ai/coach/threads/{threadId}/messages, POST /ai/hints, POST /practice/sessions/{id}/steps/{step}/check; use approved context, enforce guided-practice mode and owner access; cap context/output tokens, concurrency and retries.
- [ ] Migrate Writing, AI Studio and Learning Session revision calls to OpenAI; FE polls with backoff, supports partial/degraded text feedback or retry. Do not silently label provider failures as assessment success.
- [ ] Persist coach threads/messages with bounded history, add owned text-only speaking session/turn bridge; no pretend mic, WPM or pronunciation score. Actual audio assessment follows M10a. See FRONTEND-INTEGRATION.md.
- [ ] Persist revision check step attempts and verify correction against specific finding/revision; expose actual assessment history, not fake mocks.

**Tests:** deterministic fake AI, invalid JSON/evidence, rate limits, timeout, duplicate event, job lease recovery, rubric calibration, prompt injection, ownership. **Exit:** original writing prompt → persisted essay → useful structured feedback → retry-safe assessment, with evidence and measured latency/cost. Human review required for grading changes.

## M5 RAG-first implementation order (blocking paid release)
- [ ] M5-R1: additive pgvector migration/image upgrade, backup/restore rehearsal; index reviewed M3 Markdown chunks. Use exact vector search first, metadata filter and pinned embedding model/dimension.
- [ ] M5-R2: AI Tutor EmbeddingPort, quota and system ingestion budget; no direct OpenAI call in Content. Store embedding job claim/lease and unique fingerprint; idempotent retry and meter every call.
- [ ] M5-R3: internal retrieval contract + citation validation; resolve published rubric/task by exact ID, not similarity; return explicit NO_CONTEXT or timeout. Test fake vectors, revoked content, wrong model, injection and exam access.
- [ ] M5-R4: compose grounded feedback/coach; at least 30 reviewed retrieval cases (target) plus separate human-rated grading benchmark before real score estimates. M5 gates BR-RAG-04–10, BR-RAG-12–14.
- [ ] M5-R5: minimal admin source/index/ingestion job read + safe retry/revoke; record actual retrieval traces and usage. Never silently expose prompt-only coaching as grounded.
**Exit addendum:** published knowledge → retrieval → valid citations → persisted feedback, or explicit reviewed fallback/no context. M6 cannot start until Basic RAG passes.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.

## Implemented evidence04/12/2026
Engineering scope is implemented on m5-assessment: durable jobs/dedup/service snapshots, strict SDK output and evidence, Content exact pgvector index/revocation, metered admission/admin operations, owned FE feedback/history/coach/text-speaking/corrections.66 BE and28 FE tests; full synthetic browser acceptance and PG17.12 Alpine vector upgrade/restore passed. The combined original checkboxes that include expert calibration/real provider quality are intentionally not marked complete. Numeric band release is withheld,30 candidate retrieval cases remain unreviewed, actual OpenAI receipt is pending owner-run local test. No M6 authorization.
