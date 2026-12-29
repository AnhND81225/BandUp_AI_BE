# BandUp AI Backend

[Frontend](https://github.com/AnhND81225/BandUp_AI_FE) · [Local setup](docs/engineering/LOCAL-SETUP.md) · [OpenAPI](contracts/openapi/) · [Documentation audit](docs/engineering/README-AUDIT.md)

## 1. Project overview

An IELTS learner can copy a suggested correction without knowing how to solve the same problem tomorrow. BandUp AI connects submitted work, feedback and later independent checks. The backend records which evidence supports a recommendation and when a skill needs another review.

**Java 21 · Spring Boot 4.1.3 · Spring Cloud Gateway · PostgreSQL · Kafka · Keycloak**

This checkout includes [M12 connected learning](docs/engineering/M12-LEARNING.md), [M13 Adaptive Journey](docs/engineering/M13-JOURNEY.md), [M14 performance testing](docs/engineering/M14-PERFORMANCE.md) and [M15 Coach evidence](docs/engineering/M15-COACH.md). [M16 practice templates](docs/engineering/M16-SKILL-BANK.md) offer 20 starting points across four topics. Saving a template creates a draft. Authors supply rights evidence, independent reviewers and matching Listening audio. [M17 Vocabulary and Grammar](docs/engineering/M17-LANGUAGE-STUDIO.md) adds personal cards from all four skills, recall statistics and level-based grammar practice.

[M18 Personalized Learning Intelligence](docs/engineering/M18-PERSONALIZED-LEARNING.md) shows one next step for the selected session length. Active lessons come first, followed by assigned work. Without an assignment, the learner can start a diagnostic, review due words or practise a repeated grammar pattern. [M19 Diagnostic Studio](docs/engineering/M19-CONTENT-DIAGNOSTIC.md) lets authors check coverage and prepare diagnostic drafts for independent review. Learners can filter published checks and see correct, incorrect and skipped answers by skill.

[M20 guided learning](docs/engineering/M20-GUIDED-LEARNING.md) prepares a daily plan from saved preferences and lets learners choose English or Vietnamese at first use, in navigation or in Settings. The account preference applies on the next load on other devices. AI Coach and revision prompts request explanations in that language. IELTS tasks, examples and source quotations stay in English. The paired [Admin workspace](docs/engineering/M20-GUIDED-LEARNING.md) shares the frontend navigation style while resolving operator access independently of learner onboarding. The Admin layout uses existing permissions. Learning Profile adds the Hard rating and up to 60 local days of recorded active study time. Status describes code in this revision. Release evidence is tracked [separately](docs/engineering/STATUS.md).

| Status | Meaning | Scope |
| --- | --- | --- |
| IMPLEMENTED | Executable application path | Identity, access checks, content governance, saved attempts, assessment jobs, evidence projections, daily plans, streaks and administrative APIs |
| PARTIALLY IMPLEMENTED | Working subset with explicit limits | Four-skill practice, guided AI Coach, hybrid retrieval rollout and staging operations. Timed exams can include unscored Writing and recorded Speaking |
| PLANNED | Target without a verified delivery here | Full-length IELTS simulation, externally validated grading and a monitored learner pilot |
| MOCKED | Fixtures or simulation only | Deterministic AI and speech providers in isolated checks, synthetic learner accounts and test banks |

## 2. Business logic

| Decision | What the server enforces | Why it matters |
| --- | --- | --- |
| Submit once | Validate ownership and expected revision, freeze the submission and save its event atomically. Retries reuse a command key | A delayed response must not create another submission |
| Assess the saved work | Use the submitted revision. Objective tasks use reviewed keys. AI findings require valid evidence. Uncalibrated bands stay unavailable | Pending feedback and missing scores must not become zero marks |
| Detect a pattern | Group comparable findings and count distinct independent attempts. Two qualifying attempts establish recurrence | Several errors in one essay are one observation of recurrence |
| Verify repair | A guided rewrite can start repair. Resolution requires two fresh independent successes across at least two study dates and 24 elapsed hours | Repeating a shown answer or crossing midnight cannot establish repair |
| Award mastery | Require three fresh successful tasks, the same spacing, at least 80% accuracy, a correct latest result, current evidence and no unresolved critical pattern | A skill can return to review as evidence ages |
| Plan today | Fit eligible lessons into 5, 15, 30 or 60 minutes. Prefer baseline checks and due transfers. Prioritize repeated errors on the current track and break ties with eligible lessons left unstarted yesterday. Replan after new evidence, preferences or skips while preserving active and completed work | Learners can resume without losing work. An empty bank remains empty |
| Separate activity from ability | Count assessed days once in the learner calendar. The streak can end yesterday. Assisted activity earns no independent mastery credit | A habit is distinct from a skill result |
| Review vocabulary | [Hard](docs/engineering/M17-LANGUAGE-STUDIO.md) keeps the recall streak and reduces ease by 0.14. The first two Hard intervals are 1 and 3 days. Later intervals grow by 20% rounded up | Good and Easy still determine the recall percentage. Saved reviews retain their original schedule |
| Measure active study | [Learning Profile](services/learning-profile-service/src/main/java/com/bandup/profile/learning/StudyTime.java) counts server time between matching signals up to 20 seconds apart. A new tab starts a new chain for the owner | Daily totals follow the learner’s timezone. Study time cannot earn mastery, extend an exam or change the streak |
| Govern knowledge and spend | Separate direct uploads, owner-approved Writing practice and independently reviewed banks. Check usage policy before paid work | Upload access cannot grant grading authority or bypass a budget |

These are experimental [adaptive-v1 rules](services/learning-profile-service/src/main/java/com/bandup/profile/learning/AdaptiveRules.java). They do not convert accuracy to an IELTS band. [Journey scheduling](docs/engineering/M11-JOURNEY.md) uses the profile goal, local exam date and daily time budget. The calendar is advisory. Learners initiate each new day’s plan.

## 3. System architecture

```mermaid
flowchart LR
  UI["React via Express or Nginx"] -->|Same origin| G["Gateway and BFF"]
  G <-->|OIDC| K[Keycloak]
  G --> R[(Redis sessions)]
  K --> ID[(identity_db)]
  G --> C[Content]
  G --> P[Practice]
  G --> A[Assessment]
  G --> L[Learning Profile]
  G --> T[AI Tutor]
  C --> CD[(content_db + pgvector)]
  P --> PD[(practice_db)]
  A --> AD[(assessment_db)]
  L --> LD[(profile_db)]
  T --> TD[(ai_db)]
  P --> M[(Private audio storage)]
  P -->|Submissions and corrections| Q[Kafka]
  Q -->|Submissions| A
  A -->|Results| Q
  Q -->|Results and corrections| L
  A -->|AI jobs| T
  T <-->|Retrieval and indexing| C
  T --> O[OpenAI]
  T --> D[Deepgram]
```

The [Gateway](gateway/) owns browser sessions and token relay. Five [domain services](services/) own their own transactions. Content decides what can be served, Practice records what the learner did, Assessment decides what result to accept, AI Tutor manages model calls and Learning Profile computes what should happen next. The diagram shows principal paths. Internal REST calls use service credentials.

## 4. Architecture decisions and trade-offs

| Choice | Benefit and cost |
| --- | --- |
| Five services with separate databases | Independent migrations and a clear owner for each write. Compared with a modular monolith, local startup and cross-service diagnosis are more involved |
| REST for reads and commands, Kafka for downstream work | Submission can survive a grading outage. Clients must tolerate pending results and delayed projections |
| Transactional outbox and idempotent consumers | Avoid the database and broker dual-write gap. Relays can deliver twice, requiring deduplication and replay tests |
| Gateway and service checks | Centralize session handling while enforcing resource ownership at the data boundary. Role mappings must stay aligned |
| PostgreSQL with pgvector | Keep source eligibility, text search and vectors in the same query. Exact scans and hybrid ranking need measurement as the corpus grows |

## 5. AI engineering and RAG

```mermaid
flowchart TD
  U["TXT, Markdown or text PDF"] --> P["Parse, validate and split into versioned chunks"]
  P --> E["OpenAI embeddings"]
  E --> I["Store vectors and activate complete index"]
  I --> F["Filter eligible chunks"]
  Q["Question and allowed learner context"] --> F
  F --> V["Cosine distance"]
  F --> W["PostgreSQL full-text ranking"]
  V -->|Exact policy| H["Top passages"]
  V -->|Hybrid policy| R["Reciprocal rank fusion"]
  W --> R
  R --> H
  H --> C["Build prompt and generate structured feedback"]
  C --> X{"Valid evidence and citations?"}
  X -->|Yes| S["Save eligible result"]
  X -->|No| B["Withhold result and record error"]
```

- **Indexing.** [Direct uploads](docs/engineering/RAG-DIRECT-UPLOAD-HANDOFF.md) record administrator provenance. The index worker requests embeddings through AI Tutor. The default model is `text-embedding-3-small` with 1,536 dimensions. Incomplete indexes stay unavailable. Removing a source revokes retrieval and citation release.
- **Ranking.** [RagSearch](services/content-service/src/main/java/com/bandup/content/rag/RagSearch.java) filters by publication, permitted uses, current index, model, language and track/skill or general context. `exact-v1` ranks by cosine distance. `hybrid-rrf-v1` adds keyword matches for precise terms, taking up to 20 per branch and summing `1 / (60 + rank)`. Hybrid ranking requires evaluated promotion and adds query cost. A request without query text falls back to exact search.
- **Generation.** [AiEngine](services/ai-tutor-service/src/main/java/com/bandup/aitutor/job/AiEngine.java) sends selected passages and scoped context to the provider. It checks structured fields, essay spans, chunk and document version IDs, quoted text and continued citation eligibility. Missing context or ambiguous evidence can block feedback. Writing findings may include a validated replacement in `suggestion`. Previewing a replacement leaves the submission, correction history and mastery unchanged. Saved Coach replies expose source excerpts after revalidation. The same source checks exclude unavailable replies from subsequent provider history.
- **Evaluation.** The isolated [Coach check](docs/engineering/M15-COACH.md) follows one uploaded version through automatic indexing, its quoted reply and revocation. It uses simulated providers. [RAG evaluation](docs/engineering/RAG-BENCHMARK.md) compares Exact and Hybrid on up to 200 independently reviewed cases. Admin reports include Recall@5, Precision@5, MRR, nDCG@10, abstention, optional Faithfulness and Citation Accuracy, timing and estimated costs. Run `python3 scripts/rag-pilot.py --simulate` for one isolated case or `python3 scripts/rag-pilot.py --simulate-20` for 16 evidence questions and four abstention checks. Run `python3 scripts/rag-stability.py` for three fresh simulations and `python3 scripts/rag-recovery-check.py` to inject two publication failures. Both commands reject arguments and use only simulated providers. The owner-only 20-case live mode requires a private terminal and enforces a 57-call, USD 0.10 rate-card budget. The rag-v2 benchmark checks verbatim quotes against explicitly numbered sources and reports a reason per claim. A completed run with incomplete citations prints `REVIEW`. On failure, keep the redacted `INCOMPLETE` receipt and reconcile usage before considering another run. Live judging is disabled by default. The owner-reported rag-v2 OpenAI pilot verified one supported citation on a synthetic case. The full baseline and new thresholds remain pending. Output tests check malformed answers and fabricated evidence. A matching quote alone cannot prove the explanation is correct. Human evaluation and grading calibration remain open.

## 6. Event-driven workflows

A Writing submission takes the following path. Each database transaction is local to one service.

```mermaid
sequenceDiagram
  participant U as Browser via Gateway
  participant P as Practice
  participant K as Kafka
  participant A as Assessment
  participant T as AI Tutor
  participant L as Learning Profile
  U->>P: Submit expected revision and command key
  P->>P: Commit frozen attempt and outbox row together
  P-->>U: Accepted for processing
  P->>K: Relay attempt.submitted
  K->>A: Deliver attempt event
  A->>A: Commit deduplication record, evaluation and job
  A->>P: Read submitted snapshot
  A->>T: Request grounded assessment
  T-->>A: Job status and validated output when ready
  A->>A: Commit accepted result and outbox row
  A->>K: Relay assessment result
  K->>L: Deliver result identifier
  L->>A: Fetch authorized projection
  L->>L: Update evidence and flag future lessons for refresh
  U->>A: Read saved evaluation
```

[Practice relay](services/practice-service/src/main/java/com/bandup/practice/messaging/OutboxRelay.java) publishes versioned [events](contracts/events/). A broker outage leaves pending rows. [AttemptConsumer](services/assessment-service/src/main/java/com/bandup/assessment/messaging/AttemptConsumer.java) commits offsets after processing and seeks back on failure. Duplicate event inserts are ignored. Invalid envelopes are quarantined in `rejected_events` by fingerprint and code. The quarantine is a database table. This consumer has no separate Kafka dead-letter topic. HTTP 202 confirms a saved submission pending assessment. A saved assessment can precede the profile update.

## 7. Security architecture

- [Gateway security](gateway/src/main/java/com/bandup/gateway/security/) uses Keycloak authorization code with PKCE, a Redis-backed session, server-side token refresh and token relay. The [BandUp theme](infra/keycloak/themes/bandup/login/resources/css/bandup.css) styles native Keycloak sign-in, registration and password recovery. It serves the study wordmark icon, reading illustration and Plus Jakarta Sans locally. Narrow screens omit the illustration. Run `python3 scripts/check-identity-native.py` with Docker and the browser fixture installed for isolated screenshots in `artifacts/identity/`. The browser uses a session cookie and CSRF header. Within one tab, the frontend waits for each CSRF response header before requesting the next token so a study pulse and a submission cannot initialize competing cookies. Each write still obtains its own token response and is never replayed automatically. Logout and invalidation end local session access.
- Services validate JWT signature, issuer, audience and expiry, then apply scopes, application grants and owner checks. Internal service access and learner access are separate. A legacy realm admin role alone does not grant the composite [application administrator](docs/engineering/SOLO-ADMIN-HANDOFF.md) permissions.
- Keep provider and database credentials in private runtime configuration. Use secure cookies and HTTPS outside local HTTP. Keep service ports, storage and management endpoints private.

## 8. Reliability and observability

[Assessment workers](services/assessment-service/src/main/java/com/bandup/assessment/evaluation/AssessmentWorker.java) bound dependency retries. AI jobs use leases. A queued job can be cancelled, while running work receives a cancellation request and may already incur cost. Uncertain provider outcomes can enter `REVIEW_NEEDED` to avoid duplicate charges.

[Learning Profile](services/learning-profile-service/src/main/java/com/bandup/profile/learning/AdaptivePlanner.java) refreshes up to 12 due plans sequentially, oldest request first. The worker stops taking new work after 500 ms and waits 500 ms between runs by default. A failed request waits 30 seconds unless newer evidence supersedes it.

Learning Profile initializes its MVC servlet on startup. Existing preferences take one read. Today's plan and the dashboard each use a read-only, repeatable-read transaction so readers can see a consistent snapshot during a refresh. Plan creation synchronizes skill definitions in one statement and skips unchanged rows before taking update locks.

[Usage ledgers](services/ai-tutor-service/src/main/java/com/bandup/aitutor/usage/) reserve quota and record token counts, audio seconds, simulated or unknown usage and rate-card estimates. Missing prices remain unknown. Operator actions have audit records. RFC 9457 problem handlers classify validation, conflict and dependency errors with recovery guidance.

Structured logs and request/trace IDs support correlation. The optional [operations stack](infra/compose.observability.yaml) exposes private health and Prometheus endpoints, Grafana and Alertmanager. Trace propagation and sampling alone do not establish a deployed tracing backend or production SLO.

## 9. API documentation

All examples use the Gateway prefix `/api/v1`. Use the [OpenAPI JSON files](contracts/openapi/) in a local Swagger Editor. Files marked `.draft` are historical. There is no bundled Swagger UI. Check newer handlers against the versioned contracts.

| Method and path | Access | Purpose |
| --- | --- | --- |
| `GET /content/items` | Learner | Page through eligible published tasks by track and type. Optional `q` matches title or objective, `difficulty` matches exactly and `includeLevels=true` returns available levels. Progress comes from the learner’s own Practice history. |
| `GET /admin/content/bank/templates` | `content:author` | Load editable practice templates with answer keys and suggested timings |
| GET `/auth/csrf` | Browser session | Obtain the header name and token for a write |
| POST `/profile/vocabulary/notes` | Learner | Save a personal card independently of reviewed Reading evidence |
| GET `/profile/vocabulary` and `/profile/vocabulary/due` | Learner | List owned cards with optional `lastRating` from the current revision. The due list applies the existing schedule filter. |
| POST `/profile/vocabulary/{id}/review` | Learner | Rate a due revision Again, Hard, Good or Easy with an idempotency key. The server chooses the next date |
| POST `/profile/study-time` | Learner | Start or continue an active interval using a single-use cursor and server time |
| GET `/profile/vocabulary/stats` | Learner | Read personal review and recall totals |
| GET `/profile/dashboard` | Learner | Read evidence, roadmap, assessed attempts and recorded study seconds where available. Optional `studyDays` accepts 7 (default), 30 or 60 local days through today |
| PATCH `/profile/language` | Learner | Save `preferredLanguage` as `en` or `vi` without changing the study plan revision |
| POST `/profile/plans` | Learner with command key | Generate or refresh a daily session. Optional `setupRevision` checks saved preferences and reuses an existing plan for that duration today |
| PATCH `/practice/attempts/{id}/draft` | Owner | Save against the expected revision |
| POST `/practice/attempts/{id}/submit` | Owner with command key | Freeze the attempt |
| GET `/assessments/by-attempt/{id}` | Owner | Recover grading status |
| POST `/admin/content/knowledge/uploads` | Knowledge publisher | Queue a document for indexing |
| GET `/admin/ai/usage/summary` | AI viewer, operator or budget manager | Inspect usage and estimated cost |

## 10. Database architecture

Local Compose runs one PostgreSQL instance with separate logical databases and credentials. Cross-service references use identifiers, REST and events. Foreign keys and uniqueness constraints apply within each database.

| Owner and schema history | Relationships |
| --- | --- |
| Keycloak · `identity_db` | Identities and clients managed by Keycloak |
| [Content](services/content-service/src/main/resources/db/migration/) · `content_db` | Sources, versioned documents, chunks and index revisions. The vector extension stores embeddings |
| [Practice](services/practice-service/src/main/resources/db/migration/) · `practice_db` | Sessions, attempts, responses, media references, exams and outbox |
| [Assessment](services/assessment-service/src/main/resources/db/migration/) · `assessment_db` | Evaluations, findings, jobs, processed events and outbox |
| [AI Tutor](services/ai-tutor-service/src/main/resources/db/migration/) · `ai_db` | Jobs, coach threads, reservations, usage and incidents |
| [Learning Profile](services/learning-profile-service/src/main/resources/db/migration/) · `profile_db` | Preferences, accepted evidence, skills, mistakes, plans and vocabulary reviews. Apply [V11](services/learning-profile-service/src/main/resources/db/migration/V11__language_cards.sql) before enabling personal notes. Apply [V13](services/learning-profile-service/src/main/resources/db/migration/V13__hard_and_study_time.sql) for Hard, the study clock and daily totals before updating the frontend |

[Bootstrap SQL](infra/postgres/) provisions empty volumes. Each domain service runs its own Flyway migrations. Existing volumes need additive provisioning, including the vector extension in Content. Preserve applied migrations and data. Never remove persistent volumes to fix an upgrade. See the [Content provisioning](docs/engineering/M3-HANDOFF.md) and [Practice and Kafka](docs/engineering/M4-HANDOFF.md) handoffs before upgrading older installations. The [seed importer](scripts/import-content-seeds.py) creates drafts pending review.

## 11. Local development

Install Docker with Compose and Python 3. Place both checkouts side by side as `BandUp_AI_BE` and `BandUp_AI_FE`. Run from the backend root on a private development machine.

```sh
./scripts/run-local.sh
```

The [launcher](scripts/run-local.sh) combines core, media and local Compose files with the messaging profile. It initializes a missing private `.env` with generated internal credentials and blank provider keys. Existing files are preserved. For separately authorized live use, the operator supplies `OPENAI_API_KEY` and `DEEPGRAM_API_KEY` privately and recreates services. Never send keys to the browser, pass them as command arguments or commit them. Agents and CI must use the isolated harness and simulated providers.

Open [the app](http://localhost:3000), [Keycloak](http://localhost:8081) or [Mailpit](http://localhost:8025). Gateway listens on loopback port 8080. For a separate frontend dev server use `./scripts/run-local.sh --backend-only`. The `--stop-backend` option stops backend containers and preserves volumes and the frontend. [IntelliJ configurations](.run/) expose the same modes.

**Troubleshooting.** Free conflicting ports before starting. For login loops check `PUBLIC_ORIGIN`, `IDENTITY_ORIGIN`, `OIDC_ISSUER`, registered redirects and `SESSION_COOKIE_SECURE=false` for local HTTP only. Email verification and password reset require working Keycloak SMTP settings. An empty catalog requires eligible published material. For pending assessments check Kafka, the outbox and job status before retrying. See [local setup](docs/engineering/LOCAL-SETUP.md) and [existing-volume guidance](docs/engineering/M5-HANDOFF.md).

## 12. Testing and engineering quality

For focused [guided learning](docs/engineering/M20-GUIDED-LEARNING.md) checks, run `./mvnw -B -pl services/learning-profile-service -am test` with JDK 21 and Docker. The suite checks review replay, account isolation, duplicate signals, local midnight and controlled erasure. Validate both [Profile](contracts/openapi/profile-v1.json) and [Adaptive](contracts/openapi/adaptive-v1.json) contracts with the browser tooling below.

For host verification use JDK 21, Python 3, Node.js 24 with npm, Docker and a free local test stack on ports 8080 and 8081.

```sh
./mvnw -B verify
python3 scripts/check-secret-boundaries.py
python3 -m unittest discover -s scripts -p 'test_*.py'
npm ci --ignore-scripts --prefix scripts/browser
npm run contracts --prefix scripts/browser
npx --prefix scripts/browser playwright install chromium
python3 scripts/local-check.py --operations --speaking
```

[CI](.github/workflows/ci.yml) runs Maven verification, Python checks, OpenAPI linting and isolated acceptance jobs. JUnit and Testcontainers exercise real stores, replay, ownership, spacing rules and AI output rejection. Redocly linting checks descriptions and structure. Runtime contract parity requires separate checks.

Run `python3 scripts/local-check.py --auth-onboarding` alone with the paired frontend in `../BandUp_AI_FE` and dependencies installed in both the frontend and `scripts/browser`. The [first-session Playwright check](docs/engineering/M20-GUIDED-LEARNING.md) uses separate loopback ports, generated identities, a mail sink and simulated AI. It follows the learner from the assigned diagnostic to a Task 2 draft, resumes it after password reset and verifies a single submission and saved guided correction. Screenshots are written to `artifacts/auth-onboarding/`.

Run `python3 scripts/local-check.py --skills-e2e` alone on macOS with the same paired setup and the local Daniel voice. The [Reading and Listening browser check](docs/engineering/M16-SKILL-BANK.md) publishes two original exercises only in the disposable stack. Two learner accounts check ownership, scoring, assistance and recorded study time. Playwright saves English and Vietnamese views under `artifacts/skills/`. No live AI or email provider is needed.

Run `python3 scripts/local-check.py --exam-e2e` alone on macOS with the same paired setup and the local Daniel voice. The [timed exam check](docs/engineering/M10D-HANDOFF.md) publishes two synthetic formats, runs a four-section exam with browser audio and a virtual microphone, and shortens one disposable two-section deadline to exercise server expiry. Playwright saves desktop and mobile views under `artifacts/exams/`. Only Listening and Reading enter automatic assessment.

Run `python3 scripts/local-check.py --coach-e2e` alone with the paired frontend for [AI Coach](docs/engineering/M15-COACH.md). It checks a guided Writing draft, saved evidence, another learner’s access denial and source withdrawal. This isolated run uses simulated providers and writes desktop and mobile screenshots to `artifacts/coach/`. For 30 English and Vietnamese turns in one thread, run `python3 scripts/coach-browser.py --quality`. This simulation checks saved history, evidence and 61 simulated calls. See `artifacts/coach-quality/` for per-turn timings and screenshots. The fixed reply cannot measure semantic quality. For the three-call budget rehearsal use `python3 scripts/coach-browser.py --simulate`. The [owner-only browser check](docs/engineering/M15-COACH.md) requires separate confirmation for a live run. The first two live attempts stopped on invalid essay evidence. Coach now uses the same bounded UTF-16 correction as Assessment for a unique verbatim quote. The next live run completed all browser steps with verified evidence. It returned REVIEW because the model prefixed the correct sentence with a label.

Run `python3 scripts/local-check.py --adaptive-e2e` alone with the same paired setup for [Adaptive Learning and Progress](docs/engineering/M18-PERSONALIZED-LEARNING.md). Disposable learners exercise the real gateway, planning, assessment and progress projections with synthetic content. Playwright saves desktop and mobile screenshots under `artifacts/adaptive/`. Allow several minutes for service startup, study pulses and request limits. No paid provider is required.

Run `python3 scripts/local-check.py --speaking-e2e` alone with the same paired setup for the [Speaking and recording check](docs/engineering/M10A-HANDOFF.md). Playwright uses a virtual microphone, real browser recording, Keycloak and disposable private S3 storage. It checks consent, access restrictions, transcript edits, saved feedback and deletion. Speech recognition and AI use simulated providers. The 13 desktop and 13 mobile screenshots go to `artifacts/speaking/`.

The operator drill uses the disposable identity origin from the test harness. For paired acceptance install frontend dependencies first and run `python3 scripts/local-check.py --frontend --operations --speaking` instead of the last command. The harness uses temporary credentials, a separate Compose project and simulated providers. On macOS it can use installed Chrome. The separate [paid smoke tool](scripts/local-paid-check.py) requires explicit operator authorization. Its optional `--coach` mode uses disposable loopback ports and a [synthetic Writing Task 2 exercise](scripts/fixtures/coach-writing.json). It compares the saved correction with a fixed answer and the citations with the indexed document version. The [operator instructions](docs/engineering/M15-COACH.md) limit this check to two embeddings and one structured response. A match does not validate an IELTS band.

Run `python3 scripts/local-check.py --k6=diagnostic100` to test 100 synthetic learners from a published diagnostic through assessment and the next Journey assignment. The disposable stack uses simulated providers. The report is written to `artifacts/k6/diagnostic100.json`.

Run `python3 scripts/local-check.py --k6=smoke` for the [M14 performance check](docs/engineering/M14-PERFORMANCE.md). Five synthetic learners sign in through Keycloak, practise through the Gateway and revisit their progress after token expiry. CI checks latency, unexpected errors, Prometheus remote write, Grafana provisioning and delivery from submitted attempts to profile evidence. Find the local summary in `artifacts/k6/smoke.json`. Load, stress, spike and soak runs are opt-in. To compare short bursts, run the same command with `--k6=spike50`, `--k6=spike100`, `--k6=spike200` and `--k6=spike` in order. The last profile peaks at 300 learners. Each report includes Keycloak restarts and delivery counts even when a latency threshold fails. Practice checks Content availability before opening write transactions. The [100-learner comparison](docs/engineering/M14-PERFORMANCE.md#practice-connection-usage) tracks connection wait and hold times with the same five-connection pool.

## 13. Deployment

Upgrade Learning Profile first. Flyway applies [V12](services/learning-profile-service/src/main/resources/db/migration/V12__preferred_language.sql) for the account language and [V13](services/learning-profile-service/src/main/resources/db/migration/V13__hard_and_study_time.sql) for Hard and active time. Update AI Tutor for localized explanations, then publish the paired frontend. Verify a language change, a due review and the default dashboard and both Progress ranges with a test account. Preserve existing volumes and review history.

The [manual release workflow](.github/workflows/release-staging.yml) builds, scans and publishes images to GHCR. [Staging tooling](scripts/deploy-staging.sh) uses prebuilt images, injected configuration and [Compose overlays](infra/compose.staging.yaml). [Nginx](infra/nginx.conf.example) is an edge template. DNS, TLS, SMTP, registry access, backups, restore rehearsal and monitoring require operator verification. Follow the [operations runbook](docs/engineering/M9-OPERATIONS.md) before a pilot. No live deployment is asserted.

## 14. Engineering limitations and roadmap

M10 includes the skill studios, vocabulary review, grammar and two-section timed practice. M11 adds starting evidence, scheduling, daily lessons, replanning and activity history. Diagnostic coverage depends on the reviewed bank. The roadmap is heuristic. Calibrated bands, licensed content breadth, live provider behavior and end-to-end recovery under real load need independent verification. Remaining code debt includes HTTP handlers with embedded SQL and historical contracts that lag newer features.

## 15. Documentation index

[Master navigation](docs/MASTER.md) · [Status](docs/engineering/STATUS.md) · [System design](docs/architecture/SYSTEM-ARCHITECTURE.md) · [Java packages](ARCHITECTURE.md) · [Business rules](docs/product/BUSINESS-RULES.md) · [RAG design](docs/ai/KNOWLEDGE-RAG.md) · [API conventions](docs/contracts/API-CONTRACTS.md) · [Event contracts](docs/contracts/EVENT-CONTRACTS.md) · [Security](docs/security/AUTH-SECURITY.md) · [M11 Journey](docs/engineering/M11-JOURNEY.md) · [Agent instructions](AGENTS.md) · [Workflow](docs/engineering/AGENT-WORKFLOW.md) · [Foundation](docs/engineering/M1-HANDOFF.md) · [Original route matrix](docs/engineering/M8-ROUTES.md)
