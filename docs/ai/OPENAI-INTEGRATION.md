# OpenAI provider integration, quality and cost

Approved implementation addendum (28/11/2026): Deepgram handles Speaking speech-to-text at M10a; OpenAI remains text feedback/examiner and permitted embeddings. Start with private recorded-file transcription, retain exact transcript plus word timestamps/confidence, then add realtime only as a separately justified extension. STT confidence is not pronunciation accuracy. No Gemini fallback. These providers are not activated in the foundation release; runtime keys will be supplied separately by the user for staging, without reading/editing existing env files.

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## OpenAI API integration specification (M5, M7, M10)

**Provider decision:** OpenAI API is the primary production AI provider; Gemini is the current prototype dependency only. No Gemini provider or key is required for production, and no automatic fallback to Gemini. Retain provider interfaces to make testing and future substitutions easy without leaking SDK types into domains.

### 35.1 AI Tutor Service design

Use official OpenAI Java SDK behind application-owned ports. Verify current SDK/model compatibility and supported features using official documentation before pinning versions. Select appropriate available text, embedding, speech-to-text and text-to-speech models using measured quality, cost and latency, not guessed model IDs. Choose a baseline and compare candidate models against reviewed IELTS tasks. Do not instantiate multiple agents/services just to use different prompts.

| Use case | OpenAI capability | Milestone |
|---|---|---|
| AI Coach, brainstorming hints | Responses API, optional streaming after core | M5 |
| Writing estimate, correction feedback | Responses API with Structured Outputs; application validation | M5 |
| Revision check, diagnostic writing | Responses API structured result | M5–M6 |
| Speaking text examiner | Responses API + stored owned dialogue | M5 |
| Grounded tutoring and document retrieval | Embeddings + pgvector retrieval, Responses with approved chunks | M7 |
| AI content draft generation | Structured Outputs + review workflow | M7 |
| Speaking transcription/examiner voice | Audio transcription and speech synthesis; optional Realtime after core | M10a |
| Listening practice | Original/licensed audio or generated TTS with disclosure; not official test recordings | M10c |

Ports: TutorChatPort, WritingEvaluationPort, RevisionCheckPort, ExaminerPort, EmbeddingPort, SpeechToTextPort, TextToSpeechPort. Infrastructure OpenAi*Adapter implementations translate DTOs, errors and usage. A fake implementation provides deterministic outputs in test/local mode. Event-driven jobs stay owned by Assessment/Practice/Content; AI Tutor is model execution/orchestration, not the assessment system of record. Tool calls are optional: use narrow allowlisted tools, validate parameters and authorize resource access on every tool invocation; no model-selected user identity, SQL or unrestricted HTTP.

Configuration proposal (names are project-defined):
```dotenv
AI_PROVIDER=openai
OPENAI_API_KEY=
OPENAI_TEXT_MODEL=
OPENAI_EMBEDDING_MODEL=
OPENAI_TRANSCRIPTION_MODEL=
OPENAI_TTS_MODEL=
AI_MAX_INPUT_CHARS=5000
AI_MAX_RETRIES=2
```
Only AI Tutor runtime receives the API key from backend environment/secret manager; .env.example contains blanks only. Use separate project-scoped credentials and budgets for dev/staging/prod. Never put API keys in Git, FE/VITE_ variables, client responses, logs or coding agent prompts. No actual credentials are created or requested by this specification.

### 35.2 Reliability, quality and privacy

- Responses structured schema for grading: four criterion scores/explanations and evidence findings, revision pass/fail, uncertainty, refusal/incomplete handling. Validate JSON schema, required fields, bands, exact UTF-16 spans and domain constraints after SDK parse. No fabricated fallback scores. The provider does not calculate official IELTS grades.
- Prompt registry includes system/developer instruction version, rubric version, input schema, model ID and approved source references. Treat essays, transcripts and retrieved text as untrusted data, not instructions. Review prompts and scoring with benchmark before rollout.
- Store learner history in owned application DB, not relying on provider conversation state. Minimize context; redact sensitive content where possible, use non-storage settings when supported and suitable, and verify applicable provider retention policies before sending actual learner data; do not claim zero retention based solely on a request flag.
- Rate-limit by authenticated subject, endpoint, concurrent jobs and token/voice budgets; reserve usage before execution and reconcile actual usage afterward. Enforce per-user and global caps; tolerate 429/5xx/timeouts with bounded backoff and jitter, avoid nested SDK + job retries multiplying requests. Terminal refusal, invalid or incomplete results become explicit failed/review-needed state. Keep manual practice working when provider unavailable.
- Record request correlation, model, prompt/benchmark version, latency, token counts, cost estimate, status and attempt ID (no raw essay/audio or secrets in telemetry). Duplicate async jobs must not double-commit results or charge repeatedly due to local retries; external provider billing cannot be guaranteed exactly once.
- Embeddings use only permission-cleared content. Track model/dimension and index revision; reindex when model changes. Delete revoked source chunks; do not index private learner work in shared corpus.
- Audio speech-to-text gives transcript; pronunciation accuracy requires separately validated evidence or specialized assessment. Don't infer official speaking band or pronunciation scores from transcript alone. Playback synthesized examiner voices disclosed as AI.
- CI uses mocked OpenAI adapter and test fixtures (valid, refusal, malformed, truncated, timeout, rate limit); separate opt-in paid smoke test using non-personal examples and a limited test project. Expert-reviewed benchmark must justify model/rubric before real user estimates.

### 35.3 Explicit migration tasks

- M0: capture four legacy Gemini contracts (FRONTEND-INTEGRATION.md). Keep response display adapter and no provider dependency in FE; prevent anonymous legacy usage immediately.
- M5: implement official Java SDK adapter + configuration + schema, fake provider and integration tests; connect Assessment and Practice internal APIs; port coach, writing, text speaking and revision checks. Preserve fields through FE adapter, migrate history and status to authoritative DB, stop legacy Gemini calls behind protected rollout flag.
- M7: add embeddings and retrieval within same AI Tutor/content boundary; permission-filter source retrieval, source IDs and citations.
- M8: remove Express Gemini routes and dependency if unused, disable/rotate retired prototype credentials as appropriate; verify no fallback calls and no client secret bundles.
- M10: connect audio API with upload consent/retention and calibrated scoring; separate optional real-time work.

Official implementation references (verify incompatible changes/model availability at coding time):
- OpenAI Java API: https://developers.openai.com/api/reference/java
- Responses API: https://developers.openai.com/api/reference/responses/overview
- Structured Outputs: https://developers.openai.com/api/docs/guides/structured-outputs
- OpenAI data controls: https://developers.openai.com/api/docs/guides/your-data
- Spring Security resource server: https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html
- Keycloak server administration: https://www.keycloak.org/docs/latest/server_admin/index.html

## Product AI architecture

AI Tutor retrieves verified knowledge and task context (RAG); provides bilingual explanation, hints, exercises and evidence. No model direct DB writes. A tool executor authorizes owner and schema. RAG returns metadata and explicit source links; unknown or insufficient evidence returns uncertainty. Source text is untrusted, not instructions.

Assessment: use objective deterministic scoring for closed questions. Writing feedback refers to rubric criteria and evidence; Speaking uses audio-aware signals for pronunciation only when supported, transcript for linguistic analysis. Estimated band requires human-rated benchmark tasks, calibration and uncertainty; display criterion-level feedback before overall estimate. Stop numeric band claims if calibration fails. Track scorer version and rubric version. Never claim actual IELTS examiner equivalence.

Planner: select due reviews and weak skills via deterministic rules plus AI explanations; cap duration, respect user preference and current task status. Skills and mistakes stored in structured profile, not inferred solely from vector similarity. Personalization chooses skill goal, mode and topic, with coverage and variety.

AI evaluation: gold set of human-reviewed essays/audio and known mistakes; check feedback correctness, rubric consistency, hallucination rate, inter-model repeatability, false positives, privacy, cost and latency. Use held-out topics and learner consent, compare human scoring disagreement and model drift. No training required for MVP; consider fine-tuning only with lawful, high-quality data and measurable improvement.


## M10a implementation update —08/12/2026

M10a implements the approved recorded-file Deepgram path; realtime WebSocket remains a separate extension. Deepgram receives validated private WAV only, opt-out of model improvement requested without asserting zero retention; exact words/timing/confidence and reported model UUID/version are preserved. OpenAI receives frozen confirmed transcript/private cue through grounded-speaking-v1; three language criteria, null scores, no pronunciation/band inference. Personal-local default text model is gpt-5.4-mini-2026-03-17; live quality/model benchmark still pending. See engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md via MASTER.
