# Java package architecture

This is the implementation guide for the five domain services and Gateway. The service/data boundaries remain in [SYSTEM-ARCHITECTURE](docs/architecture/SYSTEM-ARCHITECTURE.md). Package organization was refactored from the M9 code baseline; M10a adds private recorded Speaking within Practice/AI Tutor, without closing production/human-review gates. See docs/engineering/M10A-HANDOFF.md.

## Conventions

- Organize by business capability first. Small features keep controller, use case and feature-owned DTOs together. Introduce `dto`, `repository`, `port` or `adapter` only when an actual dependency requires it.
- Keep exactly one Spring Boot application in each module's root package. All components remain beneath it, so the existing component scan discovers them without custom scanning configuration.
- Technical packages have named responsibilities: `security` for authentication/authorization configuration, `web` for request filters and problem responses, `exception` for service error contracts, `client` for outgoing service calls, `messaging` for Kafka/outbox adapters, `persistence` for existing shared database operations, `observability` for metrics and `config` for startup guards.
- Privacy controllers and erased-account guards belong to `privacy`. A Kafka adapter can consult this policy without importing an HTTP filter.
- Do not introduce `common`, `utils`, generic base controllers/repositories, empty layers or a shared domain module. Each service owns its types, database, migrations and external contracts.
- Default to package-private classes, constructors and methods. Use public entry points where another package or an integration test needs them. Public Java access is not HTTP authorization: preserve all request/method-security annotations and default-deny chains.
- New controllers should handle transport/validation and delegate use cases. Do not move SQL or provider logic into a new controller. Existing controllers that combine these responsibilities are listed as debt below; relocating them does not resolve that debt.

## Before and after

Before, all 118 production Java files occupied their service root packages. After, only the six application classes remain at the roots; 112 existing classes move into capabilities/technical packages. Two existing nested contracts become named containers (`ContentRequests`, `ContentPermissions`), bringing the total to 120 production Java files. All 24 existing test classes move alongside their owning capability.

Paths below are relative to each module's `src/main/java/com/bandup/<service>/`; root application names and resource paths are unchanged. Exact old/new filenames are recorded in [PACKAGE-REFACTOR-MOVES.json](docs/engineering/PACKAGE-REFACTOR-MOVES.json).

| Module / root namespace | Feature packages | Technical packages |
|---|---|---|
| `gateway` / `gateway` | `auth` (sign-in/session and Admin grant endpoints) | `security`, `web`, `config` |
| `learning-profile-service` / `profile` | `preferences` (profile/onboarding), `learning` (adaptive planning, rules, projection, vocabulary scheduling and owner-scoped active time), `privacy` (confirmed export/delete lifecycle) | `messaging`, `persistence`, `client`, `security`, `web`, `exception`, `observability`, `config` |
| `content-service` / `content` | `curation` and `curation.dto` (source/review/publication contracts), `bank` (reviewed task bank), `knowledge` (import, parsing, immutable drafts, controlled generation), `rag` (retrieval, indexing, evaluation, promotion/rollback) | `persistence`, `client`, `security`, `web`, `exception`, `privacy`, `observability` |
| `practice-service` / `practice` | `attempt` (sessions, attempts, submissions, guided correction and text-speaking context) | `client`, `messaging`, `security`, `web`, `exception`, `privacy`, `observability`, `config` |
| `assessment-service` / `assessment` | `evaluation` (assessment commands, worker and projection APIs) | `messaging`, `persistence`, `client`, `security`, `web`, `exception`, `privacy`, `observability`, `config` |
| `ai-tutor-service` / `aitutor` | `speaking` (recorded STT jobs/adapters), `job` (grounded tutoring/evaluation orchestration), `generation` (controlled knowledge generation), `usage` (quota/reservation/settlement), `incident` (operations lifecycle), `operations` (Admin usage/audit APIs) | `provider`, `config`, `persistence`, `client`, `security`, `web`, `exception`, `privacy`, `observability` |

`rag` remains one cohesive feature package: search, embedding, indexing and operations already collaborate closely, so separate `service/domain/adapter` folders would add cross-package surface without a new boundary. The same reasoning keeps Practice session/attempt/correction together. Profile preferences and privacy are independently identifiable capabilities and remain separate from learning projections.

## Dependency direction

```mermaid
flowchart TD
    Root[Root Spring Boot launcher] --> Features[Feature packages]
    HTTP[Feature controllers] --> UseCases[Feature use cases]
    Events[Messaging adapters] --> UseCases
    Events --> Privacy[Privacy policy]
    UseCases --> Persistence[Service-owned persistence]
    UseCases --> Client[Outgoing service clients]
    Jobs[AI job and generation use cases] --> Usage[Usage ledger]
    Jobs --> Provider[AI provider port]
    Usage --> Persistence
    Usage --> Provider
    Adapters[OpenAI / local / disabled adapters] -. implement .-> Provider
    Security[Security configuration] --> Web[Web problem responses]
    Web --> Exceptions[Service exceptions]
```

This shows permitted directions, not a mandatory layer in every module. There are no direct Java imports between deployable modules. Inter-service calls continue through existing versioned HTTP/event contracts. Internal package import graphs must be acyclic. Technical components must not import a feature's controller or the root launcher.

The concrete seams removed during this refactor:

- `ContentRequests` owns the unchanged SourceInput/Command/Decision/Draft/Chunk/Knowledge records. `ContentStore` no longer imports `ContentService.Decision`.
- `ContentPermissions` owns the unchanged method-security expressions. Bank, Knowledge and RAG no longer import the Content application service merely for role constants.
- `ContentStore` owns the existing RIGHTS/ELIGIBLE SQL predicates. Curation and Knowledge no longer depend on `RagService` merely for an eligibility fragment; RAG still reads the published catalog.
- The Knowledge import request is owned by `KnowledgeDrafts`, so `KnowledgeLibrary` does not depend on `KnowledgeController`.
- `ProviderFailure.safeCode` classifies the same domain/provider failures for both AI jobs and generation. Neither use case imports the other for this mapping.
- Content's root launcher retains its `--pdf-extract` dispatch. `KnowledgeParser` keeps the stable root class name as a CLI string instead of importing the composition root. The bounded child JVM, timeout, concurrency, PDF validation and fat-JAR dispatch remain unchanged. A root launcher rename must update this string and rerun parser/native acceptance.

## When a port is useful

Keep the existing `AiProvider` port: real OpenAI, deterministic local and disabled implementations are concrete alternatives, and callers must not depend on the SDK adapter. Feedback/KnowledgeOutput remain provider-bound DTOs validated before release. No new port or dependency is introduced here.

For a small JDBC feature with one implementation, use a concrete use case/store and the existing transaction mechanism. Add a repository/mapper only when it owns repeated meaningful operations. Do not create interfaces around every class. Add another provider port only with a real integration/testing need; preserve metering, ownership, rights checks and unknown-outcome handling at that boundary.

## Checks and extending the codebase

Run Java 21 `./mvnw -B clean verify` after moving packages; `clean` removes stale classes at former paths. Run `python3 -m unittest discover -s scripts -p 'test_*.py'`: the architecture check discovers all root-POM modules, checks source/package paths, root launchers, cross-service references and package cycles. It uses static Java references; reflection/configuration and actual Spring discovery are covered by integration/native acceptance, not inferred from this check.

For each new feature, first find its owner service and existing capability. Place transport/use-case/DTO code there, keeping the API compatible or explicitly versioned. Introduce subpackages only to express a real dependency boundary. Put tests beside the capability and retain integration coverage of authorization, DB ownership, duplicate events and failure recovery. New deployable services require a separate approved boundary decision; package organization does not authorize one.

## Remaining architectural risks

- `AiController`, `AiAdminController`, `AssessmentController`, `PracticeController`, `PracticeAiController`, `ProfileController` and `AdaptiveController` still contain existing orchestration/SQL. They are now discoverable by capability, but are not all thin controllers. Extract use cases incrementally with focused endpoint/security/transaction tests when changing each capability; no behavior rewrite is hidden in this directory-first task.
- AI/Profile/Assessment stores still expose their existing JDBC/mapper/transaction handles to their in-module callers. This preserves transaction/SQL behavior during relocation; feature-owned query methods can narrow this surface in later focused work. ContentStore also still combines persistence with rights/review helpers.
- Nested DTOs and maps remain where they already define the wire contract; no repository-wide DTO/model redesign or domain-purity claim is made.
- Logger class names and stack traces now include feature packages. Service labels, metric names, endpoint contracts and runtime observability configuration remain unchanged.
- Package checks cannot prove the absence of future reflective dependencies or Spring bean cycles. Keep clean integration builds and native fat-JAR checks.

No migration, API/event schema, env/configuration property, secret file, Docker definition, workflow definition or service boundary is changed. Backout is reverting this code refactor/redeploying the prior build while retaining databases and volumes. Production, real provider and corpus/calibration gates remain as documented in STATUS.

M10a Practice features: `media` owns validated WAV, private S3 links/export/erasure; `speaking` owns versioned guided voice sessions, confirmed raw/edited turns and immutable snapshots. AI `speaking` owns recorded STT plus seconds admission; grounded language feedback reuses `job`. Existing service/database boundaries remain unchanged.
