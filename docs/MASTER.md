# BandUp AI — Master Navigation

19 December 2026 · [M20 guided learning](engineering/M20-GUIDED-LEARNING.md) covers first use, plan recovery, English and Vietnamese account preferences and navigation by activity, including the separate Admin entry.

19 December 2026 · [M19 Diagnostic Studio](engineering/M19-CONTENT-DIAGNOSTIC.md) covers diagnostic authoring, eligibility, review and independent evidence.

19 December 2026 · [M18 Personalized Learning Intelligence](engineering/M18-PERSONALIZED-LEARNING.md) connects the saved plan, independent evidence and scheduled review to one next action.

18 December 2026 · [M17 Vocabulary and Grammar](engineering/M17-LANGUAGE-STUDIO.md) covers personal cards, recall statistics and guided grammar practice.

18 December 2026 · [M16 Four-skill practice bank](engineering/M16-SKILL-BANK.md) covers author templates and publication prerequisites.

18 December 2026 · [M15 AI Coach and source checks](engineering/M15-COACH.md) covers saved replies, provider history and optional operator checks.

17 December 2026 · [M14 performance engineering and reliability](engineering/M14-PERFORMANCE.md) adds isolated k6 workloads and delivery checks on the backend performance-testing branch.

17 December 2026 · [M13 Adaptive Journey](engineering/M13-JOURNEY.md) merged in BE #50 and FE #67.

17 December 2026 · [M12 connected learning](engineering/M12-LEARNING.md) merged in BE #49 and FE #66.

17 December 2026 · [M11h My Progress calendar](engineering/M11-JOURNEY.md) follows M11g on the paired m11-progress-week branches.

17 December 2026 · [M11g study day details](engineering/M11-JOURNEY.md) is verified locally.

16 December 2026 · [M11f seven-day activity comparison](engineering/M11-JOURNEY.md) is verified locally.

16 December 2026 · [M11e study streaks and achievements](engineering/M11-JOURNEY.md) is in review. See [M10e Vocabulary and Grammar](engineering/M10E-HANDOFF.md) for the preceding milestone.

15 December 2026 · The owner authorized [M10b Reading Studio and basic Vocabulary](engineering/M10B-HANDOFF.md) only. Earlier M10b holds are historical. Grammar and scheduled vocabulary reviews remain on the [M10 roadmap](milestones/M10-SKILL-EXPANSION.md).

Version 4.0 | 02/12/2026 | Single entry point for coding agents.


## Solo administrator follow-up — 11/12/2026

The owner-approved follow-up uses paired `solo-admin` branches (no branch prefix).
Account management presents Admin/Learner. The explicitly provisioned client composite
`bandup-admin.ADMIN` expands into existing human application grants and learner/content
realm roles; the old realm ADMIN alone remains insufficient. Existing granular assignments
remain compatible and are not automatically revoked. See
[SOLO-ADMIN-HANDOFF](engineering/SOLO-ADMIN-HANDOFF.md) for scope and verification.

Latest owner RAG decision10/12/2026: administrator files can upload → index → become supporting RAG context without manual source/content review. See [RAG-DIRECT-UPLOAD-HANDOFF](engineering/RAG-DIRECT-UPLOAD-HANDOFF.md). Existing human calibration/evaluation and reviewed-bank gates remain; no env/paid calls/merge/deploy.

Latest owner auth/admin follow-up 10/12/2026: keep Keycloak, brand native login/registration and manage application grants inside BandUp Admin. See [AUTH-ADMIN-HANDOFF](engineering/AUTH-ADMIN-HANDOFF.md). No env access, owner bootstrap/launcher execution, merge/deploy or M10b.
Latest local-tooling follow-up 10/12/2026: M10a BE PR20/main 35eff8b and FE PR21/main 61835ed are merged. Owner requests one-click backend startup in IntelliJ on dev-intellij-run. See [IntelliJ handoff](engineering/INTELLIJ-RUN-HANDOFF.md) and [local setup](engineering/LOCAL-SETUP.md). This supersedes older current-scope/merge notices below; provider/corpus/privacy/calibration gates remain and M10b is not authorized.

## Goal and current baseline
BandUp AI: autonomous adaptive IELTS Academic tutor. Observe → Diagnose → Select → Retrieve verified knowledge → Teach → Practice → Assess → Extract Mistakes → Verify independent correction → Update mastery → Schedule review → Replan. Mistake-to-Mastery Engine is the key differentiator; Admin supervises governance, not manual question entry. Preserve existing 18 FE routes and Stitch design. AI band estimates are not official grades.

Verified baseline: 18 FE routes including Admin and Academic Writing Task 1. M1 approved and merged via BE/FE PR4; M2 v4 merged through paired PR5 (BE634ff41/FE9c668f6), accepted04/12/2026. M3 engineering is merged through paired PR6 (BE878b2aa/FE d91d772); corpus human-review gate remains. M4 paired PR7 is merged (BE f083a64 / FE9854675). M5 paired PR8 is merged (BE250acf64 / FE83c95519); engineering accepted, real corpus/calibration/live provider gates remain. M6 is merged through BE PR10 (7b18927) / FE PR9 (4c3fda3). M7 is merged through BE PR12 (dc4d58f) / FE PR11 (dba1f0e), exact approved heads green. M8 is merged (BE PR14/main89ec038, FE PR13 plus fixes PR15/17/main8c2affd), exact heads green. M9 engineering is merged through BE16/main c781070 and FE19/main66890f6 (08/12). Package refactor PR18 is merged (BE c218d09). Current owner-approved scope is M10a Speaking/Deepgram and ready local/env setup on m10a-speaking; see engineering/M10A-TASK.md, engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md. No M10b or unrelated controller cleanup. Owner approved confirmed export/delete with controlled per-service review; no age-based deletion. Stop before refactor merge/deployment/M10. See engineering/M9-TASK.md and M9-OPERATIONS.md; real staging, production SLO, centralized telemetry hosting, corpus/calibration and consenting pilot remain separate gates. Owner deferred all API keys/live checks to final integration; no secret env access or key prompts. See STATUS for exact evidence and remaining review gates; do not recreate M1 or infer completion from this reference package. Legacy paid endpoints remain disabled (410).

Session decisions remain: Deepgram is Speaking STT at M10a; existing provider keys configured separately by owner at staging. Owner explicitly permits one-time creation of missing ignored env files with blank API keys and generated internal secrets. Never read/update/overwrite existing secret files or make paid agent/CI calls. Preserve original FE design and migration checksums.

## Non-negotiable decisions
- Java 21, Spring Boot, Spring Cloud Gateway, Maven multi-module; independent FE/BE repos.
- Five Java domain services: Content, Practice, Assessment, Learning Profile, AI Tutor; Keycloak identity plus gateway. Do not add service boundaries without ADR.
- M1 engineering foundation first; M2 authentication and authorization (OIDC/JWT, RBAC and ownership) before enabling paid AI or learner features.
- Database-per-service: PostgreSQL logical DBs, Flyway, Redis for session/quota/cache as needed, Kafka events/outbox in M4, pgvector in M5, private object storage at M10a (earlier only if M7 ingestion requires).
- OpenAI API primary, official Java SDK behind provider ports; deterministic fake in CI. Gemini prototype legacy only. Model IDs verified at M5, no keys in code/FE/logs.
- Contracts first. Existing FE routes/design preserved; migrate mocks incrementally; explicit pending/unavailable states. No fabricated scores.
- Human sign-off for auth, migrations, grading, licensing, automation rules; no direct push/production deploy. Verify each milestone with evidence.

## Document router
Read only the selected milestone, required linked specs, and applicable repository instructions. Consult other specs when changing their owned contracts. Historical audit is evidence, not target architecture.

| Topic | Canonical spec |
|---|---|
| Product and research | [PRODUCT-SPEC](product/PRODUCT-SPEC.md) |
| Business rules (including error codes) | [BUSINESS-RULES](product/BUSINESS-RULES.md) |
| UI and workflows | [UI-UX-SPEC](product/UI-UX-SPEC.md) |
| Admin Console, AI usage, quota and jobs | [ADMIN-CONSOLE](product/ADMIN-CONSOLE.md) |
| Service boundaries and distributed flow | [SYSTEM-ARCHITECTURE](architecture/SYSTEM-ARCHITECTURE.md) |
| Database and migrations | [DATA-ARCHITECTURE](architecture/DATA-ARCHITECTURE.md) |
| Docker, network, config, CI, resilience, tracing | [CORE-INFRASTRUCTURE](engineering/CORE-INFRASTRUCTURE.md) |
| Authentication/Authorization | [AUTH-SECURITY](security/AUTH-SECURITY.md) |
| REST/DTOs | [API-CONTRACTS](contracts/API-CONTRACTS.md) |
| Kafka/events/outbox | [EVENT-CONTRACTS](contracts/EVENT-CONTRACTS.md) |
| FE compatibility, 18 routes | [FRONTEND-INTEGRATION](contracts/FRONTEND-INTEGRATION.md) |
| OpenAI | [OPENAI-INTEGRATION](ai/OPENAI-INTEGRATION.md) |
| RAG, sources, content pipeline | [KNOWLEDGE-RAG](ai/KNOWLEDGE-RAG.md) |
| Tests and Definition of Done | [TESTING-QUALITY](engineering/TESTING-QUALITY.md) |
| Coding Agent lifecycle/rules | [AGENT-WORKFLOW](engineering/AGENT-WORKFLOW.md) |
| AI software development automation | [AI-DEVELOPMENT-PIPELINE](engineering/AI-DEVELOPMENT-PIPELINE.md) |
| Progress & evidence | [STATUS](engineering/STATUS.md) |
| Original audit | [FRONTEND-AUDIT](evidence/FRONTEND-AUDIT.md) |
| Research conclusions/limitations | [COMPETITIVE-RESEARCH](evidence/COMPETITIVE-RESEARCH.md) |

## Milestone execution order

| Next | Milestone | Exit demo |
|---|---|---|
| checkpoint | [M0 — Audit Contracts](milestones/M0-AUDIT-CONTRACTS.md) | Verified FE baseline and agreed API contracts |
| merged | [M1 — Engineering Foundation](milestones/M1-ENGINEERING-FOUNDATION.md) | One-command local stack + authenticated smoke + CI |
| merged | [M2 — Auth Profile](milestones/M2-AUTH-PROFILE.md) | Login, roles, ownership, persisted onboarding |
| merged | [M3 — Content](milestones/M3-CONTENT.md) | Published writing task + reviewed knowledge registry |
| merged | [M4 — Practice](milestones/M4-PRACTICE.md) | Persisted immutable submission and outbox |
| merged | [M5 — Openai Assessment](milestones/M5-OPENAI-ASSESSMENT.md) | Grounded OpenAI feedback, basic RAG, metering and quota |
| merged | [M6 — Adaptive Learning](milestones/M6-ADAPTIVE-LEARNING.md) | Mistake DNA + personalized RAG + reassessment |
| merged | [M7 — Knowledge Rag](milestones/M7-KNOWLEDGE-RAG.md) | Hybrid retrieval, quality gates, ingestion & generation |
|  | [M8 — Fe Integration](milestones/M8-FE-INTEGRATION.md) | Real-data learner flow and Admin Console |
| merged engineering; release gates open | [M9 — Production](milestones/M9-PRODUCTION.md) | Secure observable writing pilot with restore |
| | [M10 — Skill Expansion](milestones/M10-SKILL-EXPANSION.md) | Speaking, Reading, Vocabulary, Listening, Exam, Grammar and SRS |

## Working rules
1. Read root AGENTS.md (merge with repository-specific instructions if already present), this index, selected milestone and linked specs.
2. Verify prerequisite evidence in STATUS; if missing, mark BLOCKED. M0 needs actual FE source; a completed M1 is verified, not rebuilt. See STATUS and migration guide.
3. Identify applicable BR IDs and error codes; create one scoped PR/issue at a time. Update canonical spec and machine-readable contracts when approved behavior changes.
4. Implement, test, report exact results and update STATUS. Never mark DONE without evidence and owner approval.
5. Resolve conflicts using approved ADR + executable contract + tests; don't silently choose a contradictory design. Update docs in same PR.

M5 = first grounded writing MVP (no prompt-only tutor). M6 = differentiated Mistake-to-Mastery loop. M9 = writing-centered production pilot only. M10 + release gates = broader IELTS launch.

## v4.0 transition
- [Upgrade from v3.x / existing M1](engineering/V3-TO-V4-UPGRADE.md) — start here if foundation already exists.
- RAG is core: Content owns index, AI Tutor owns orchestration and every paid call. M3 seed/review, M5 minimal grounded tutor, M6 learner context, M7 hybrid/reindex/evaluation/controlled generation. Ingestion uses reviewed Markdown first; full file parser at M7.
- [RAG implementation and interfaces](ai/KNOWLEDGE-RAG.md); business rules and error codes remain canonical in BUSINESS-RULES.
