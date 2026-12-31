# BandUp AI Backend

[Frontend](https://github.com/AnhND81225/BandUp_AI_FE) · [Local setup](docs/engineering/LOCAL-SETUP.md) · [OpenAPI](contracts/openapi/) · [Documentation audit](docs/engineering/README-AUDIT.md) · [AI evaluation](docs/AI-EVALUATION.md)

## 1. Project overview

BandUp AI turns IELTS practice into a daily plan. Five services connect submitted work, cited feedback and independent follow-up tasks.

**Java 21 · Spring Boot 4.1.3 · Spring Cloud Gateway · PostgreSQL · Kafka · Keycloak**

**AI Coach** · [Full evaluation](docs/AI-EVALUATION.md)

| Test | Result | Status |
| --- | ---: | --- |
| v6.0 · Offline checks | **200/200** | Passed |
| v5.4 · Latest OpenAI run | **19/80** turns | Stopped at turn 20 |
| v5.3 · Longest OpenAI run | **80/80** turns | 8 review flags |

Across 18 live runs, **818/822 API requests succeeded**. Answer quality still needs independent review.

<details>
<summary>Explore learning features and engineering guides</summary>

- **Planning** · [M12 connected learning](docs/engineering/M12-LEARNING.md) · [M13 Adaptive Journey](docs/engineering/M13-JOURNEY.md) · [M18 Personalized Learning Intelligence](docs/engineering/M18-PERSONALIZED-LEARNING.md) · [M20 guided learning](docs/engineering/M20-GUIDED-LEARNING.md)
- **Practice** · [M16 practice templates](docs/engineering/M16-SKILL-BANK.md) · [M17 Vocabulary and Grammar](docs/engineering/M17-LANGUAGE-STUDIO.md) · [M19 Diagnostic Studio](docs/engineering/M19-CONTENT-DIAGNOSTIC.md)
- **Operations** · [Admin workspace](docs/engineering/M20-GUIDED-LEARNING.md) · [M14 performance testing](docs/engineering/M14-PERFORMANCE.md) · [M15 Coach evidence](docs/engineering/M15-COACH.md) · [Release status](docs/engineering/STATUS.md)

</details>

| Delivery | Scope |
| --- | --- |
| Implemented | Identity, content review, saved attempts, assessment jobs, daily plans and Admin APIs |
| Partial | Four-skill practice, guided Coach, hybrid retrieval and staging. Timed exams score Reading and Listening only. |
| Planned | Full-length exams, validated grading and a monitored learner pilot |
| Simulated | AI and speech providers in isolated checks, test accounts and synthetic banks |

## 2. Business logic

| Decision | Server rule |
| --- | --- |
| Submission | Check owner and revision. Freeze work and save the event atomically. Retries reuse the command key. |
| Assessment | Use reviewed keys or validated AI evidence. Uncalibrated bands remain unavailable. |
| Recurrence | Count two independent attempts with comparable errors. Multiple findings in one essay count once. |
| Repair | Require two fresh independent successes on separate study dates, at least 24 hours apart. |
| Mastery | Require three fresh successes with the same spacing, ≥80% accuracy, a correct latest result, current evidence and no unresolved critical pattern. |
| Daily plan | Fit tasks into 5, 15, 30 or 60 minutes. Preserve active and completed work when replanning. |
| Streak | Count assessed days in local time. Assisted work earns no independent mastery credit. |
| Vocabulary | [Hard](docs/engineering/M17-LANGUAGE-STUDIO.md) preserves the streak and reduces ease by 0.14. Intervals start at 1 and 3 days, then grow by 20%, rounded up. |
| Study time | [Learning Profile](services/learning-profile-service/src/main/java/com/bandup/profile/learning/StudyTime.java) counts matching signals up to 20 seconds apart. A new tab starts a new chain. |
| Governance | Check rights, independent review and spending limits separately. |

The experimental [adaptive-v1 rules](services/learning-profile-service/src/main/java/com/bandup/profile/learning/AdaptiveRules.java) track skill evidence separately from IELTS bands. [Journey scheduling](docs/engineering/M11-JOURNEY.md) uses the goal, exam date and daily time budget.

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

The [Gateway](gateway/) manages sessions and relays tokens. Each of the five [domain services](services/) owns its transactions. Internal REST calls use service credentials.

## 4. Architecture decisions and trade-offs

| Choice | Benefit and cost |
| --- | --- |
| Five services with separate databases | Independent migrations and a clear owner for each write. Compared with a modular monolith, local startup and cross-service diagnosis are more involved |
| REST for reads and commands, Kafka for downstream work | Submission can survive a grading outage. Clients must tolerate pending results and delayed projections |
| Transactional outbox and idempotent consumers | Avoid the database and broker dual-write gap. Relays can deliver twice, requiring deduplication and replay tests |
| Gateway and service checks | Centralize session handling while enforcing resource ownership at the data boundary. Role mappings must stay aligned |
| PostgreSQL with pgvector | Keep source eligibility, text search and vectors in the same query. Exact scans and hybrid ranking need measurement as the corpus grows |

## 5. AI engineering and RAG

| Stage | What happens |
| --- | --- |
| [Index](docs/engineering/RAG-DIRECT-UPLOAD-HANDOFF.md) | Split uploads into passages. Activate each version only after indexing finishes. |
| [Retrieve](services/content-service/src/main/java/com/bandup/content/rag/RagSearch.java) | Filter eligible sources, then rank by vector similarity or hybrid search. |
| [Verify](services/ai-tutor-service/src/main/java/com/bandup/aitutor/job/AiEngine.java) | Check quotes and document versions. Withhold replies when evidence is invalid. |

[Coach results](docs/AI-EVALUATION.md) · [RAG benchmark](docs/engineering/RAG-BENCHMARK.md) · [Regression plan](docs/engineering/COACH-REGRESSION-PLAN.md)

<details>
<summary>View the retrieval and validation flow</summary>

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

</details>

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

- **Submission** — HTTP 202 confirms a saved attempt. Assessment and profile updates can arrive later.
- **Delivery** — The [Practice relay](services/practice-service/src/main/java/com/bandup/practice/messaging/OutboxRelay.java) retains pending [events](contracts/events/) during broker outages.
- **Recovery** — [AttemptConsumer](services/assessment-service/src/main/java/com/bandup/assessment/messaging/AttemptConsumer.java) commits offsets after processing, retries failed reads and ignores duplicates. Invalid envelopes go to `rejected_events` by fingerprint and code.

## 7. Security architecture

| Boundary | Controls |
| --- | --- |
| Sign-in | [Gateway security](gateway/src/main/java/com/bandup/gateway/security/) uses Keycloak with PKCE, Redis sessions and server-side token refresh. The [BandUp theme](infra/keycloak/themes/bandup/login/resources/css/bandup.css) covers sign-in, registration and recovery. |
| Browser | Session cookie and a fresh CSRF token per write. Each tab serializes token requests. Writes never replay automatically. |
| Services | Validate JWT signature, issuer, audience and expiry. Check scopes, grants and ownership separately. |
| Admin | A legacy realm role alone cannot grant [application administrator](docs/engineering/SOLO-ADMIN-HANDOFF.md) permissions. |
| Secrets | Keep credentials, storage and internal ports private. Use HTTPS and secure cookies outside local development. |

## 8. Reliability and observability

| Area | Behavior |
| --- | --- |
| [Assessment workers](services/assessment-service/src/main/java/com/bandup/assessment/evaluation/AssessmentWorker.java) | Bound retries. AI jobs use leases. Uncertain calls can enter `REVIEW_NEEDED` to avoid duplicate charges. |
| Cancellation | Queued jobs can stop immediately. Running calls may still incur charges. |
| [Learning Profile](services/learning-profile-service/src/main/java/com/bandup/profile/learning/AdaptivePlanner.java) | Refresh up to 12 due plans oldest first. Stop taking work after 500 ms. Retry failures after 30 seconds unless newer evidence arrives. |
| Dashboard | Read plans and progress in repeatable-read transactions during refreshes. |
| [Usage ledgers](services/ai-tutor-service/src/main/java/com/bandup/aitutor/usage/) | Reserve quota and track tokens, audio seconds and cost estimates. Missing prices remain unknown. |
| Diagnostics | Correlate structured logs by request and trace ID. RFC 9457 errors include recovery guidance. |

The optional [operations stack](infra/compose.observability.yaml) provides private health checks, Prometheus, Grafana and Alertmanager. Production SLOs remain unverified.

## 9. API documentation

Gateway prefix · `/api/v1` · Open the [OpenAPI JSON files](contracts/openapi/) in Swagger Editor. Files marked `.draft` are historical.

<details>
<summary>Browse learner and Admin endpoints</summary>

| Method and path | Access | Purpose |
| --- | --- | --- |
| `GET /content/items` | Learner | Filter published tasks by track, type, `q` or `difficulty`. Use `includeLevels=true` for levels. |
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

</details>

## 10. Database architecture

Local Compose runs one PostgreSQL instance with separate logical databases and credentials. Cross-service references use identifiers, REST and events. Foreign keys and uniqueness constraints apply within each database.

| Owner and schema history | Relationships |
| --- | --- |
| Keycloak · `identity_db` | Identities and clients managed by Keycloak |
| [Content](services/content-service/src/main/resources/db/migration/) · `content_db` | Sources, versioned documents, chunks and index revisions. The vector extension stores embeddings |
| [Practice](services/practice-service/src/main/resources/db/migration/) · `practice_db` | Sessions, attempts, responses, media references, exams and outbox |
| [Assessment](services/assessment-service/src/main/resources/db/migration/) · `assessment_db` | Evaluations, findings, jobs, processed events and outbox |
| [AI Tutor](services/ai-tutor-service/src/main/resources/db/migration/) · `ai_db` | Jobs, coach threads, reservations, usage and incidents |
| [Learning Profile](services/learning-profile-service/src/main/resources/db/migration/) · `profile_db` | Preferences, skills, plans and reviews. [V11](services/learning-profile-service/src/main/resources/db/migration/V11__language_cards.sql) adds personal notes. [V13](services/learning-profile-service/src/main/resources/db/migration/V13__hard_and_study_time.sql) adds Hard and active time. |

**Preserve existing volumes and applied migrations.** [Bootstrap SQL](infra/postgres/) initializes empty volumes. Each service runs Flyway independently. Older installations may need additive provisioning, including pgvector for Content.

[Content provisioning](docs/engineering/M3-HANDOFF.md) · [Practice and Kafka](docs/engineering/M4-HANDOFF.md) · The [seed importer](scripts/import-content-seeds.py) creates drafts for review.

## 11. Local development

Install Docker with Compose and Python 3. Place both checkouts side by side as `BandUp_AI_BE` and `BandUp_AI_FE`. Run from the backend root on a private development machine.

```sh
./scripts/run-local.sh
```

The [launcher](scripts/run-local.sh) creates a missing private `.env` with blank provider keys and preserves existing files. Keep keys out of command arguments, browser code and Git. Agents and CI use simulated providers.

[the app](http://localhost:3000) · [Keycloak](http://localhost:8081) · [Mailpit](http://localhost:8025) · Gateway on port 8080 · [IntelliJ configurations](.run/)

| Task | Command |
| --- | --- |
| Start backend only | `./scripts/run-local.sh --backend-only` |
| Stop backend and preserve volumes | `./scripts/run-local.sh --stop-backend` |

<details>
<summary>Troubleshooting local setup</summary>

- **Startup** — Free conflicting ports. See [local setup](docs/engineering/LOCAL-SETUP.md) and [existing-volume guidance](docs/engineering/M5-HANDOFF.md).
- **Login loop** — Check origins, issuer, redirects and cookies. Use `SESSION_COOKIE_SECURE=false` only for local HTTP.
- **Missing email** — Check Keycloak SMTP.
- **Empty catalog** — Check publication and eligibility.
- **Pending assessment** — Inspect Kafka, the outbox and job status before retrying.

</details>

## 12. Testing and engineering quality

Run [guided learning](docs/engineering/M20-GUIDED-LEARNING.md) tests with `./mvnw -B -pl services/learning-profile-service -am test`. Validate the [Profile](contracts/openapi/profile-v1.json) and [Adaptive](contracts/openapi/adaptive-v1.json) contracts separately.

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

[CI](.github/workflows/ci.yml) runs Maven, Python, OpenAPI and isolated acceptance checks. The [cleanup helper](scripts/stack_images.py) removes only unused test tags for the current run after teardown. Persistent volumes and BuildKit cache remain separate.

**Paired browser checks** · Install dependencies in `../BandUp_AI_FE` and `scripts/browser`. Run one check at a time from the backend root.

| Workflow | Command |
| --- | --- |
| [Registration and recovery](docs/engineering/M20-GUIDED-LEARNING.md) | `python3 scripts/local-check.py --auth-onboarding` |
| [Reading and Listening](docs/engineering/M16-SKILL-BANK.md) | `python3 scripts/local-check.py --skills-e2e` |
| [Mock Tests](docs/engineering/M10D-HANDOFF.md) | `python3 scripts/local-check.py --exam-e2e` |
| [Adaptive Learning and Progress](docs/engineering/M18-PERSONALIZED-LEARNING.md) | `python3 scripts/local-check.py --adaptive-e2e` |
| [Speaking and recording](docs/engineering/M10A-HANDOFF.md) | `python3 scripts/local-check.py --speaking-e2e` |
| Native Keycloak screens | `python3 scripts/check-identity-native.py` |
| Paired operations | `python3 scripts/local-check.py --frontend --operations --speaking` |

Skills and exam checks require macOS with the Daniel voice. Screenshots go under `artifacts/`.

**AI Coach** · [Test guide](docs/engineering/M15-COACH.md) · [Results](docs/AI-EVALUATION.md)

| Offline test | Command |
| --- | --- |
| Source upload, reply and withdrawal | `python3 scripts/local-check.py --coach-e2e` |
| 80 simulated browser turns | `python3 scripts/coach-browser.py --quality-80` |
| 200 regression checks | `python3 scripts/coach-v6.py` |

**Paid tests require explicit authorization.** The [paid smoke tool](scripts/local-paid-check.py) uses a [synthetic Writing Task 2 exercise](scripts/fixtures/coach-writing.json). Follow the [operator instructions](docs/engineering/M15-COACH.md) for the three-call limit in Coach mode. Never rerun a paid test for cleanup.

<details>
<summary>Performance checks and reports</summary>

Run `python3 scripts/local-check.py` with one profile at a time. Reports go to `artifacts/k6/`.

| Profile | Coverage |
| --- | --- |
| `--k6=smoke` | [M14 performance check](docs/engineering/M14-PERFORMANCE.md) with five learners, token expiry and event delivery |
| `--k6=diagnostic100` | 100 synthetic learners from diagnostic to next assignment |
| `--k6=spike50`, `--k6=spike100`, `--k6=spike200`, `--k6=spike` | Opt-in bursts up to 300 learners. See the [100-learner comparison](docs/engineering/M14-PERFORMANCE.md#practice-connection-usage). |

</details>

## 13. Deployment

1. Upgrade Learning Profile for language ([V12](services/learning-profile-service/src/main/resources/db/migration/V12__preferred_language.sql)) and active time ([V13](services/learning-profile-service/src/main/resources/db/migration/V13__hard_and_study_time.sql)). Preserve volumes and review history.
2. Update AI Tutor before publishing the frontend. Verify language, due reviews and both progress ranges.
3. Use the [manual release workflow](.github/workflows/release-staging.yml) to scan and publish GHCR images. [Staging tooling](scripts/deploy-staging.sh) uses prebuilt images and [Compose overlays](infra/compose.staging.yaml).
4. Check [Nginx](infra/nginx.conf.example), DNS, TLS, SMTP, registry access, monitoring and backup restoration against the [operations runbook](docs/engineering/M9-OPERATIONS.md).

Production deployment remains unverified.

## 14. Engineering limitations and roadmap

- Diagnostic coverage depends on reviewed content. Adaptive scheduling is heuristic.
- Band calibration, provider quality and recovery under load need independent verification.
- Some HTTP handlers still contain SQL. Historical contracts can lag current behavior.

## 15. Documentation index

- **Start here** · [Master navigation](docs/MASTER.md) · [Status](docs/engineering/STATUS.md) · [Business rules](docs/product/BUSINESS-RULES.md) · [M11 Journey](docs/engineering/M11-JOURNEY.md)
- **Architecture** · [System design](docs/architecture/SYSTEM-ARCHITECTURE.md) · [Java packages](ARCHITECTURE.md) · [RAG design](docs/ai/KNOWLEDGE-RAG.md) · [Security](docs/security/AUTH-SECURITY.md)
- **Contracts** · [API conventions](docs/contracts/API-CONTRACTS.md) · [Event contracts](docs/contracts/EVENT-CONTRACTS.md) · [Original route matrix](docs/engineering/M8-ROUTES.md)
- **Contributing** · [Agent instructions](AGENTS.md) · [Workflow](docs/engineering/AGENT-WORKFLOW.md) · [Foundation](docs/engineering/M1-HANDOFF.md)
