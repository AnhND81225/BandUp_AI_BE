# Frontend audit reconciliation, legacy API migration and screen contracts

Current M8 implementation and cutover: [18-route matrix](../engineering/M8-ROUTES.md). The original inventory below is historical source evidence, not current runtime behavior.

M0 source verification: [18-route traceability](../engineering/M0-TRACEABILITY.md) and [baseline evidence](../engineering/BASELINE.md) supersede historical audit claims where they differ. Source now includes Writing Task 1 and Admin Console; Reading/Listening answers start empty, and Full Mock is already unavailable. Proposed contracts are draft files under contracts/openapi; no backend runtime is implemented in the M0 branch. User scope stops after M0.

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Frontend audit traceability and migration contracts

Source: supplied FRONTEND-AUDIT.md dated 2026-11-27, sections 1–12. Findings are reported by the audit, not independently reproduced here. This section reconciles its proposed endpoints and conceptual service boundaries into the five Java domain services in SYSTEM-ARCHITECTURE.md; **do not create a second overlapping set of APIs or services**. The source repository and actual requests must still be checked by the implementer in M0.

### 33.1 Route-to-milestone implementation matrix

All paths in the target column are relative to /api/v1. Preserve design tokens, navigation intent and all existing screens; use transparent preview/unavailable status until underlying features are real. AppShell is a shared component, not a seventeenth route.

| Actual hash route | Existing source / issue (audit) | Target owner and canonical APIs | Delivery |
|---|---|---|---|
| #today | TodayDashboard; static SESSION_PRESETS, PRIORITY_SKILLS, MISTAKE_DNA_ITEMS | Profile: GET /profile/dashboard?durationMinutes=15, GET /profile/plans/today?durationMinutes=15; Practice: create linked session | M6, M8 |
| #onboarding | OnboardingView; React + bandup_profile; dateLabel not synced | Profile: GET /profile/me, PATCH /profile/preferences, POST /profile/onboarding/complete | M2 |
| #diagnostic | DiagnosticView; preselected 3 MCQs, prefilled essay, unsaved result | Content: published diagnostic version; Practice: POST /practice/diagnostics, POST /practice/diagnostics/{id}/submit; Assessment: GET /assessments/by-attempt/{id}; Profile: baseline projection | M6 |
| #learning-hub | LearningHubView; six static lessons, fake % | Content: GET /content/items?type=LESSON&q=; Profile: GET /profile/lesson-progress; FE joins or gateway composes read-only | M3, M6 |
| #ai-studio | AIStudioView; mock recent sessions and nonworking roleplay | Practice: GET /practice/sessions; AI: coach threads; roleplay scenario/session at expansion | M5, M10e |
| #writing-studio | WritingStudioView; /api/ai/writing-check, in-memory draft, fake autosave and revision | Content: GET /content/items?type=WRITING_TASK_2; Practice: attempts/draft/revisions/check; Assessment: async result, issues; AI internal evaluate | M3–M5 |
| #speaking-studio | SpeakingStudioView; /api/ai/speaking-reply, typed-only, fake waveform/WPM | Practice: speaking sessions/turns/complete; AI examiner/transcription; Assessment: speaking findings | M5 text bridge, M10a real audio |
| #reading-studio | ReadingStudioView; hardcoded passage, preselected answers, visible keys | Content: GET /content/items/{id}; Practice: answers/submit; Assessment: deterministic grading; Profile: vocabulary save | M10b |
| #listening-studio | ListeningStudioView; browser TTS, fake recording, prefilled answers | Content: GET /content/items/{id} with permitted audio and gated transcript; Practice: attempts/media; Assessment: deterministic grading or supported speech analysis | M10c |
| #mistake-dna | MistakeDNAView; static clusters and trend | Profile: GET /profile/mistakes?category=, GET /profile/mistakes/{id}; evidence derived from evaluation revision | M6 |
| #my-progress | SkillTreeView; hardcoded nodes/estimates, local official score | Profile: GET /profile/skills, PATCH /profile/preferences (officialScore), milestones and diagnostic evidence | M2, M6 |
| #knowledge-hub | KnowledgeHubView; in-memory flashcards/intervals, infinite cycling, mock word webs | Content: GET /content/knowledge, GET /content/vocabulary/webs?topic=; Profile: GET/POST /profile/vocabulary, POST /profile/vocabulary/{id}/review | M7 knowledge; M10e scheduled /profile/vocabulary/due and reviewed /content/grammar, independent TRANSFER checks (basic saves M10b) |
| #exam-center | ExamCenterView; mock history, Full Mock routes to Writing | Assessment: GET /assessments; Practice: POST /practice/exams, GET /practice/exams/{id}, POST /practice/exams/{id}/sections/{section}/submit | M5 real writing history, M10d full simulation |
| #learning-session | LearningSessionView; default step 2 already passed, /api/ai/revision-check | Practice: POST /practice/sessions, GET /practice/sessions/{id}, POST /practice/sessions/{id}/steps/{step}/check; AI internal revision; Profile completion projection | M5, M6 |
| #assessment | AssessmentFeedbackView; context-only snapshot, static highlight substrings | Assessment: GET /assessments/{id}, GET /assessments/by-attempt/{id}; Practice: create linked reattempt and verified correction | M5 |
| #settings | SettingsView; bandup_profile, invalid date feedback missing | Profile: GET/PATCH /profile/preferences; Keycloak account/logout; privacy export/delete at M9 | M2, M9 |

Shared AppShell/useAppStore: coach uses POST /api/ai/coach; migrate at M5 to GET /ai/coach/threads?contextKey= and POST /ai/coach/threads/{threadId}/messages (POST /ai/coach/threads creates owned thread). Return/restore conversation history per authenticated learner and context; streaming optional after functional parity.

### 33.2 Legacy Gemini contracts and canonical replacement

Existing paths have **no authentication or rate limit**, per audit; do not leave accessible during migration. Immediately restrict to protected development or disable public invocation until gateway-authenticated compatibility endpoints and quotas exist. The reported Gemini model is historical only; target OpenAI configuration and approved model access must be verified at M5. See OPENAI-INTEGRATION.md.

| Existing POST path | Current request fields | Current response fields | Canonical Java flow |
|---|---|---|---|
| /api/ai/coach | context, question, learnerProfile(currentLevel,targetBand,estimatedBand,examTrack) | reply | M5 AI-owned thread + messages; trust server-derived profile only; persist turns |
| /api/ai/writing-check | prompt, essay, targetBand | estimatedBand, summary, taskResponse, coherence, lexical, grammar (each score/why/how), issues(criterion,paragraph,excerpt,hint1,hint2,findText?,replaceText?) | Save draft revision → POST /practice/attempts/{id}/submit → GET /assessments/by-attempt/{id}; 202 async, canonical structured result; FE adapter preserves display |
| /api/ai/speaking-reply | part, cueCard, learnerTurn, mode | examinerReply, strengthTag, coachTip | POST /practice/speaking/sessions/{id}/turns with owned content/context; M5 text-only bridge authorized/limited; M10a audio |
| /api/ai/revision-check | original, revision, goal | passed, title, feedback | POST /practice/sessions/{id}/steps/{step}/check; backend resolves original and goal, stores attempt, AI internal verification |

**Contract decision:** the audit suggests /learners/me, /writing/drafts/{id}/evaluate and synchronous 200 evaluation; this plan instead retains /profile/* + generic /practice/attempts/* + asynchronous 202 from API-CONTRACTS.md. Map old FE types in the client adapter; no duplicate domain resource or synchronous wait for costly LLM. For guided iterative writing checks, each check creates a new immutable attempt linked to the same practice session and previous attempt/revision; preserve draft history and avoid mutating a submitted essay. Verification of a correction uses a specific finding and proposed revision, not a client-asserted resolved flag. Legacy gateway aliases are temporary, documented and removed after traffic migration.

Proposed extension to canonical assessment response (in addition to API-CONTRACTS.md):
- assessmentId, attemptId, submittedRevision, status, rubricVersion, scorerVersion, scoreEstimate (number or null), isOfficial:false, summary, evaluatedAt.
- criteria array: criterion enum TASK_RESPONSE, COHERENCE_COHESION, LEXICAL_RESOURCE, GRAMMATICAL_RANGE_ACCURACY; score nullable, why, how.
- findings array: id, skillId, criterion, category, paragraph (optional display only), evidence {start,end,quote}, explanation, hint1, hint2, suggestedReplacement nullable, confidence. Offsets are zero-based UTF-16 code units, start inclusive/end exclusive matching Java and JS string slicing; validate exact quote and never splice a stale draft.
- FE adapter maps canonical scores/findings into AssessmentSnapshot and old criterion cards. Dynamic highlighting uses exact submitted revision and escaped text, not hardcoded substrings; ambiguous/unverifiable spans display non-inline feedback. No fake defaults or successful empty JSON. Pending/running/failed states are explicit.

Initial validation defaults (subject to M0): finite bands 0–9 in half-band units; officialScore nullable, not used as AI score; name 1–80 chars; examDate ISO date or null, daysUntilExam derived from timezone; preferred durations 5/15/30/60 minutes; coach question 2–1,000 chars; essay max 5,000 chars and initial evaluation minimum 20 words/100 chars, with valid task version; text speaking turn 2–2,500 chars; media max 15 MB/180s with allowed MIME and verified actual file type (tune to real recordings). Draft saving may accept shorter text; token budget and rate limits enforced before paid call. All validation duplicated server-side even if FE has schema validation.

### 33.3 Cross-repository dependency work, not a UI redesign

| Phase | FE work required in parallel with BE PR |
|---|---|
| M0 | Freeze current commit and screen references. Extract src/services and src/types/bandup.ts API adapters, export AssessmentSnapshot, distinguish canonical numbers/enums vs display strings; introduce TanStack Query for server state; isolate shell/editor state; baseline tests and protected legacy adapter. Preserve 16 views; introduce auth guard and parameterized resource navigation without changing visual design. |
| M2 | OIDC login and protected routes, preserve deep-link, first-time onboarding; one-time consented bandup_profile import with schema validation, not authorization or score source. Reset query state on logout. |
| M3–M4 | Replace catalog imports; actual session/attempt IDs, draft autosave with revision/dirty/error state; restore draft after refresh, no false Auto-saved. |
| M5 | Replace direct fetch calls in useAppStore.tsx, WritingStudioView.tsx, SpeakingStudioView.tsx, LearningSessionView.tsx with typed adapters; poll async assessment, saved coach history, dynamic span highlights, separate retry attempts, persisted revision checks. |
| M6 | Remove prefilled answers/solved steps; diagnostic result updates baseline; duration-specific plans and actual lesson progression; real Mistake DNA trends and skill evidence. |
| M7–M10 | Replace remaining domain fixtures progressively; disable unsupported features with honest preview label; implement media consent/permissions, real media/status, SRS empty/completion, exam history and server deadlines. |
| M8/M9 | Core integration: ErrorBoundary, offline/reconnect, 401 recovery, skeleton/empty/error states, abort/cancel/retry; keyboard card links, radio/tab ARIA, focus trap/Escape, aria-live, mobile split panes, route lazy loading; test 375×812 and 1440×900. |

Never silently send guessed user/account IDs from FE. Use API authorization and service ownership checks independently. OIDC production default: same-origin secure HttpOnly gateway/BFF session, CSRF protection, cookie policy and token relay; development SPA may use short-lived token in memory with PKCE. See AUTH-SECURITY.md. No token stored in localStorage.

### 33.4 FE and cross-service acceptance tests

- Baseline audit reported lint and build passing but no unit/component/E2E suite; verify in actual repository then add Vitest + RTL + MSW + Playwright (version compatibility check when installing).
- M2: sign-in → five-step onboarding → refresh/new device → settings; user A cannot retrieve user B's resources; invalid date and logout/expiry handled.
- M5 (OpenAI): edit writing → autosave → reload → submit once → polling → real persisted criteria and highlights → check correction → new attempt; lost network/provider failure is recoverable; coach thread context retained; text-only speech labeled accurately.
- M6: real diagnostic submission → pending/complete → estimate update → Today duration change yields appropriate plan → step starts unsolved → feedback creates deduped mistake occurrence → skill projection/reassessment.
- M10b/e: reading vocab save twice gives same deck card, no false duplicate status; review due card with persisted scheduling, empty/complete states after reload.
- M10a/c/d: mic permissions/denial/stop tracks; upload retry, actual media validation; reading/listening answer keys withheld before submission; exam timing authoritative across browser reload; no Full Mock routing to just writing.
- API contract fixtures from audit are initial samples, not validation evidence. FE contract tests cover 400, 401, 403/404, 409, 422, 429, 503 and delayed/failed jobs. Test no real provider cost in deterministic CI; separate approved paid-provider smoke and expert calibration.

### 33.5 Issue seeds for immediate execution (M0)

| Issue | Deliverable | Depends |
|---|---|---|
| M0-01 | Read actual FE commit, verify audit claims and npm lint/build; record baseline | FE repo accessible |
| M0-02 | Restrict anonymous Express Gemini calls and quota exposure before public use; redacted configuration review | M0-01 |
| M0-03 | Confirm route matrix and capture redacted real request/response fixtures for four existing endpoints | M0-01 |
| M0-04 | Approve canonical profile/content/practice/assessment contracts and async compatibility strategy; identity ADR | M0-03 |
| M0-05 | FE API/type abstraction and minimal smoke regression tests; retain all screens | M0-03, M0-04 |
| M0-06 | Confirm scope, risk gates, GitHub backlog and paired FE/BE PR sequence; owner approval | M0-02, M0-04, M0-05 |

Audit document received; **M0 is ready to start, not DONE**. No source repo or current runtime verification was supplied with the audit. Do not make claims that endpoints or services have been implemented based solely on this document. Initial release at M9 is a limited writing-centered pilot, not full IELTS production readiness. Full product launch needs M10 coverage plus renewed release gates. Retain audit as evidence (optionally separate source file in repo) but this Master Docs contains the actionable mapping and remains the single canonical implementation plan.
