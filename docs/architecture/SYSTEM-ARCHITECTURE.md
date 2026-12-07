# System architecture, service ownership and repository conventions

Version 4.0 | 02/12/2026 | Proposed design; evidence status in MASTER.md.

## Architecture decisions for implementation

| Decision | Implementation |
|---|---|
| Repositories | bandup-ai-frontend + bandup-ai-backend; backend monorepo, separately deployable services |
| Language | Java 21, Maven wrapper, Spring Boot and Spring Cloud compatible release train, pinned BOM |
| Identity | Keycloak OIDC + PKCE, Spring Security, JWT validation at Gateway and services, RBAC and ownership; see AUTH-SECURITY.md |
| HTTP | REST JSON, OpenAPI, bounded timeouts, correlation ID, RFC 9457-style problem responses |
| Data | PostgreSQL logical DB + credentials per service, Flyway; no shared schemas or cross-service joins |
| Messaging | Kafka when async assessment is introduced; outbox and consumer deduplication |
| AI | OpenAI API primary; official Java SDK behind provider ports; versioned prompts, structured outputs, quota; no key in FE (OPENAI-INTEGRATION.md) |
| Retrieval | Postgres + pgvector only for approved content; no learner private work in shared retrieval |
| Audio | Private S3-compatible object storage, scoped signed URLs, retention policy; add after core writing flow |
| Local | Docker Compose, profiles for optional infrastructure; one-command dev bootstrap |
| Production | Independent containers, managed stateful dependencies where feasible, TLS, secrets, telemetry, staging |
| Redis | Optional for quota/cache when justified; never source of truth |
| CI | GitHub Actions build/test/contract/security gates; no automatic high-risk merges |

Check compatible framework and dependency versions against official documentation during M1. Do not pick arbitrary latest versions. Keep existing FE technology, route names and design until M0 identifies necessary changes. Avoid Kubernetes/service mesh, Eureka, distributed transactions, a separate AI microservice per feature, and premature caching.

### Initial service ownership

| Deployable | Local port (proposed) | Database | Scope |
|---|---:|---|---|
| gateway | 8080 | no domain DB; secure session store for BFF | Public routing, correlation, authentication, authorization, quotas |
| Keycloak | 8081 | identity_db | Identity and roles |
| content-service | 8082 | content_db | Skill catalog, versioned tasks, source registry, publishing and retrieval |
| practice-service | 8083 | practice_db | Sessions, attempts, drafts, submissions, private media |
| assessment-service | 8084 | assessment_db | Jobs, rubric versions, feedback, evidence, score estimates |
| learning-profile-service | 8085 | profile_db | Preferences, skill progress, mistake memory, learning plan |
| ai-tutor-service | 8086 | ai_db | Tutor requests, model adapters, prompts, usage, safety and orchestration |

Public clients access only Gateway and Keycloak. Internal routes use authenticated service identity and explicit authorization. Never trust client-supplied owner ID or horizontal access based solely on a UUID. Build service skeletons only when needed; local Compose runs the minimum for a milestone. Keep transport and domain models separate.

### Repository layout

```text
bandup-ai-backend/
  pom.xml
  mvnw
  AGENTS.md
  README.md
  docs/MASTER.md
  gateway/
  services/
    content-service/
    practice-service/
    assessment-service/
    learning-profile-service/
    ai-tutor-service/
  contracts/
    openapi/
    events/
    fixtures/
  infra/
    compose.yaml
    keycloak/
    postgres/
  scripts/
  .github/workflows/
  .env.example
```

Each service uses feature packages beneath its root Spring Boot application, with technical packages only where needed; see [Java package conventions](../../ARCHITECTURE.md). Keep `src/main/resources/db/migration` and unit/integration tests within the owning service. Root Maven aggregation is for development convenience, not a shared domain model. Each service owns DTOs and DB migration history. Generate FE clients from approved OpenAPI or validate hand-written clients against it.

## System architecture and services

Java 21, Spring Boot and Spring Cloud Gateway, Spring Security/Keycloak, Maven multi-module. React + TypeScript + Vite, TanStack Query/Zustand as appropriate. PostgreSQL separate logical databases and identities, Kafka, Redis, pgvector for permitted knowledge, object storage for audio, Official OpenAI Java SDK behind application-owned provider ports, Docker Compose, GitHub Actions. Pin compatible versions and verify during setup; no claim of deployed or tested versions.

```mermaid
flowchart TD
    UI[React web app] --> GW[API Gateway]
    UI --> ID[Keycloak OIDC]
    GW --> C[Content Service]
    GW --> P[Practice Service]
    GW --> A[Assessment Service]
    GW --> L[Learning Profile Service]
    GW --> AI[AI Tutor Service]
    C --> CDB[(Content DB and knowledge index)]
    P --> PDB[(Practice DB)]
    P --> O[(Private object storage)]
    A --> ADB[(Assessment DB)]
    L --> LDB[(Profile DB)]
    AI --> AIP[(AI job DB)]
    P --> K[Kafka]
    A --> K
    C --> K
    K --> A
    K --> L
    K --> AI
    AI --> C
    AI --> L
    A --> AI
    AI --> M[OpenAI API]
```

| Component | Owns |
|---|---|
| Identity (Keycloak) | Authentication, identity lifecycle, roles and service clients |
| Content Service | Curriculum, knowledge source registry, published task versions, retrieval, generation review workflow |
| Practice Service | Sessions, attempts, answers, drafts and owned media references |
| Assessment Service | Assessment jobs, feedback, evidence, rubric versions and estimates |
| Learning Profile Service | Goals, skill mastery, mistakes, vocabulary reviews and daily plan |
| AI Tutor Service | Provider adapters, prompt/tool orchestration, model job limits, hints, content drafts |
| Gateway | Route, auth/rate limit, correlation; not domain owner |

Five custom Java services plus Keycloak and gateway. Initially run one PostgreSQL server with separated logical databases. Services release independently, never share tables or JPA models. Keep content ingestion and generation as modules, not additional microservices. Manual practice remains usable during AI outages.

## Main distributed workflow

```mermaid
sequenceDiagram
    actor Learner
    participant P as Practice
    participant K as Kafka
    participant A as Assessment
    participant AI as AI Tutor
    participant L as Learning Profile
    Learner->>P: Submit attempt and idempotency key
    P-->>Learner: 202 Submitted
    P->>K: attempt.submitted via outbox
    K->>A: Start assessment job
    A->>AI: Request grounded evaluation
    AI-->>A: Structured findings and evidence
    A->>K: assessment.completed via outbox
    K->>L: Update skill/mistake projection
    Learner->>A: Poll assessment status
    Learner->>L: Fetch targeted next lesson
```

Use PostgreSQL outbox, at-least-once Kafka delivery, event ID deduplication, aggregate versions, bounded retries, DLQ and replay. Events partition by learner ID where ordering matters; no global topic ordering. Acknowledgement after DB commit. Assessment job idempotent by attempt ID + scorer version; immutable attempts once submitted. Handle retake as a new attempt. Profile projection must not double-count reassessments; apply latest valid assessment revision/recompute. Use eventual consistency indicators. No cross-service ACID assumption.

## Repository strategy and engineering conventions

```text
bandup-ai-backend/
  README.md
  AGENTS.md
  docs/MASTER.md
  pom.xml
  gateway/
  services/
    content-service/
    practice-service/
    assessment-service/
    learning-profile-service/
    ai-tutor-service/
  contracts/openapi/
  contracts/events/
  infra/compose.yaml
  infra/keycloak/
  infra/postgres/
  .agents/skills/
  .github/workflows/
  .env.example

bandup-ai-frontend/
  README.md
  AGENTS.md
  package.json
  src/
    app/
    components/
    features/auth/
    features/today/
    features/learning/
    features/writing/
    features/speaking/
    features/progress/
    features/knowledge/
    features/content-admin/
    hooks/
    services/
    stores/
    types/
  .agents/skills/
  .github/workflows/
```

Canonical document in backend; frontend README links to it. GitHub Projects shared backlog. Backend owns canonical versioned API. Within modules, organize by feature first and add layers only where useful; DTO contracts remain distinct from persistence. See [Java package conventions](../../ARCHITECTURE.md). Separate migrations/build/test/container per service. Contract-first workflow, FE consumes compatible API snapshot. Start on Docker Compose; separate frontend hosting and container backend staging. Kubernetes only if justified later.

## RAG-first ownership and request path
AI Tutor authorizes current purpose → fetches exact task/rubric and permitted profile summary → calls metered EmbeddingPort → calls Content internal retrieval with query vector and filters → assembles evidence budget → invokes model → validates citation IDs and rechecks current rights → persists output metadata. Content owns corpus/index and ingestion orchestration, calls AI Tutor internal embedding API for approved chunks. No circular synchronous call chain (embedding endpoint never calls Content), no direct DB access, no additional service. See [KNOWLEDGE-RAG](../ai/KNOWLEDGE-RAG.md).
