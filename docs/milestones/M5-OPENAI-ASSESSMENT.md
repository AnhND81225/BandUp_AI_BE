# M5 — Assessment & AI Tutor: first end-to-end writing slice

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [OPENAI-INTEGRATION.md](../ai/OPENAI-INTEGRATION.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [EVENT-CONTRACTS.md](../contracts/EVENT-CONTRACTS.md)

## Scope and implementation checklist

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

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
