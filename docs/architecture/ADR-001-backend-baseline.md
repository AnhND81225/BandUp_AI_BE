# ADR-001 — Backend boundaries and first contracts

Status: proposed for M0 review, 28/11/2026. Source baseline: frontend commit 494f16c3376daa949ee7f148e36067460782295a. User-approved architecture is recorded here; implementation is explicitly paused after M0.

- Separate FE and private BE repositories; Java 21, Spring Boot/Cloud compatible BOM, Maven. Select patched compatible versions during M1, backed by verification rather than arbitrary latest versions.
- Five domain services: Content, Practice, Assessment, Learning Profile, AI Tutor; Keycloak identity and Gateway/BFF. No new domain boundaries, shared JPA entities or cross-database joins.
- Same-origin BFF sessions, secure HttpOnly cookies, CSRF and server-side tokens; gateway and services independently validate JWT/policy. Owner comes from verified identity. LocalStorage is never an authorization or score source.
- REST /api/v1 with OpenAPI, revision checks, idempotent immutable submission and asynchronous assessment. Errors use RFC 9457. Java/JS text evidence uses zero-based UTF-16 [start,end) on exact submitted revision.
- OpenAI text feedback/conversation; Deepgram recorded-file STT at M10a. STT confidence does not become a pronunciation score. No automatic Gemini fallback, no paid-provider call in deterministic CI, no secret-bearing env-file inspection or edits.
- Source has 18 routes, including Academic Writing Task 1 and Admin Console. Preserve the UI; Admin permissions/jobs/usage must later come from the server. Its local demo role selection is not trusted policy.
- Durable later: account preferences, owned drafts/submissions, feedback, coach turns, vocabulary and progress. Ephemeral: drawer/tab/sidebar state. Optional legacy import must be validated, consented and idempotent; no silent dual writes/import/deletion. Import estimated scores and permissions is prohibited.

First slice is Writing Task 1/2: published task/version → owned session → draft with revision → immutable submit + idempotency → pending assessment → evidence-backed feedback. Planned fields come from actual legacy calls and the canonical specs, not from assumed synchronous provider success.

M0 does not run backend infrastructure or enable learner/AI features. Expert grading calibration, licensed sources/audio, model availability, provider retention and staging infrastructure remain later verification gates.
