# M0 handoff backlog

User scope: finish M0 then stop. This list is handoff only; do not start future tasks automatically.

| Order | Work | Dependencies and acceptance |
|---|---|---|
| M0 review | Review route matrix, API drafts and ADR | Source baseline fixed, prototype checks recorded; distinguish proposed API from implemented API |
| M1 | Engineering foundation | New user authorization after M0; patched compatible Java/Spring versions, minimal Compose and CI, real JWT/DB isolation smoke |
| M2 | Authentication/profile | M1 evidence; browser login/logout/reset/verification, persistent preferences/onboarding, ownership and CSRF |
| M3 | Content | M2; source rights, task versions, independent review/publish, Writing 1/2 catalog |
| M4 | Practice | M3; real autosave, revision/idempotency, immutable submission, outbox/Kafka recovery |
| M5 | Assessment/AI/Admin | M4; OpenAI structured feedback, evidence validation and calibration; server-owned jobs, usage, quotas, audit and permissions |
| M6 | Adaptive learning | M5; diagnostic, deduped/superseded projections, Mistake DNA, deterministic plans |
| M7 | Knowledge/RAG | Approved sources and M3/M5; permitted-source retrieval/citations, revocation and review gate |
| M8 | FE integration | M2–M7; typed clients, explicit unavailable/pending/error states, no fabricated results |
| M9 | Staging readiness | Actual infrastructure and prior evidence; TLS/SMTP/secrets, restore, scans, observability and rollback |
| M10a–e | Skill expansion | M9 and rights/quality gates; Deepgram STT/audio, Reading, Listening, Exam, SRS/roleplay/opt-in reminders |

Every implementation task must name acceptance criteria, relevant contract, migration/backout and runnable checks. Existing experimental M1/M2 PR #1 is parked; it is not part of the M0 delivery and must not be merged as M0.

Historical handoff note: the user resumed work on 30/11/2026. See current STATUS.md for implementation evidence; the original M0 stop statement above records the earlier checkpoint.
