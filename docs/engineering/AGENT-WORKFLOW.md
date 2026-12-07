# BandUp development workflow

Apply ADL to each scoped task: Discover → Plan → Implement → Test → Review → Publish PR → Handoff → Learn.

Ponytail full: understand callers first, reuse existing code, prefer standard/platform capabilities, add the minimum dependency and code needed. Do not introduce generic base controllers, factories, repositories or future service skeletons. Provider ports are justified by deterministic testing. Deliberate shortcuts with a known ceiling must document that ceiling and the upgrade trigger in a `ponytail:` comment.

Security, validation, ownership, data integrity, accessibility and required behavioral checks are never simplified away. Existing `.env`/secret policies must not be weakened. Do not read, edit, move or overwrite secret-bearing env files; templates contain placeholders only. Do not expose credentials in code, Git, logs, browser bundles, reports or prompts. User supplies existing provider keys separately at staging configuration time; no paid provider calls in CI.

Each task records scope/dependencies, acceptance criteria, migration/backout, exact commands/results and unresolved blockers. Review the full diff, including all callers and security implications. Distinguish implemented, verified, PR-open, merged and deployed. Repeated failures require root-cause investigation; do not hide failures, disable checks or loop without bounds. Escalate an external blocker while continuing independent authorized work.

User requires one milestone at a time: the current target is M2 (M1 merge approved on 01/12/2026). Finish, verify, stop and report; wait for explicit user approval before merging M2 or starting M3 or any following milestone. Existing Auth/Profile preview is not an approved M2 completion. Architecture changes and new policy choices require explicit discussion. No direct main pushes, merges, production deployment or production deletion. Staging deployment requires actual supplied infrastructure and a concrete passing release.

Resume authorization (30/11/2026): user requested pushing the project to GitHub and continuing implementation after the M0 stop. Resume the M1 foundation and verification on feature branches. Prior M0 stop notices are historical; security/env boundaries, no direct main pushes, and no merge/deployment without explicit instruction remain in force.

The one-milestone checkpoint rule above supersedes earlier broad resume notes. Security/env boundaries remain unchanged.

M2 v4 completion authorized 02/12/2026. Follow M2-V4-TASK.md for scope, BR mapping, gate and tests. RAG docs describe future endpoint/data work; M2 only declares grants and verifies default-deny. Compiler unchecked/deprecation warnings fail the Java build (native static gate); do not suppress tests/checks to pass.

Latest owner instruction04/12/2026: M2 merge approved (already merged); execute M3 only on new branches, stop and report before owner review/merge or M4. Earlier M2-only notices are historical; env/security policy unchanged.

Latest owner scope04/12/2026: execute M4 plus FE lazy routes on new branches after verified M3 merge; stop for owner review before M4 merge/deploy/M5. Env/security, corpus review and one-milestone gates remain unchanged.

Latest owner authorization04/12/2026: implement M5 on new m5-assessment branches from merged M4 main; notify owner when a provider key is needed. Stop before M5 merge/deploy/M6. Prior milestone-only scope notices are historical; security/env, corpus review and human calibration gates remain. See M5-TASK.md.

Latest owner authorization (04/12/2026): M5 paired PR8 is merged (BE250acf64 / FE83c95519). Implement M6 only on new m6-adaptive branches; stop with tests and PR evidence before merge/deploy/M7. Owner approved adaptive-v1 after discussion: recurrence2 independent attempts; resolution2 fresh independent successes on2 local dates spanning at least24h; mastery3 distinct fresh independent tasks on2 dates spanning24h, calibrated micro-skill accuracy>=0.8 and no unresolved critical pattern. These are experimental product parameters, not IELTS equivalence. All provider keys/live checks deferred by owner to final integration; no key prompt or secret-env access. Prior milestone-only/paid-smoke preferences are historical. Preserve independent corpus/calibration gates. See M6-TASK.md.

Latest owner authorization (06/12/2026): M6 is merged through BE PR10 (7b18927ab518d3b6ab4d7c1baf907050d4e27d3b) and FE PR9 (4c3fda336d79899cac7ca52516204842816a169b), exact approved heads green. Implement M7 only on NEW m7-rag branches. Owner explicitly requests cleaner code: standard format checks repository-wide, then readable methods, thin M7 HTTP controllers and separate retrieval/index/ingestion/generation use cases within existing services. Ponytail means minimal concepts/dependencies, not compressed one-line methods. Preserve all applied migrations, existing volumes/features/service boundaries and secret-env rules. Keys/live calls remain deferred to final integration. Production quality/corpus gates remain; do not self-attest100 reviewed cases or activate unapproved automated session drills. Retain reviewed-bank learner fallback. Stop with paired PR/evidence before M7 merge/deploy/M8. See M7-TASK.md.

Latest owner authorization (07/12/2026): M7 is merged via BE PR12 (dc4d58f8dbecd1bfe16d35593aae1985459b3be5) / FE PR11 (dba1f0e32168fb921f19092de29f947059b93b96), exact heads green. Implement M8 only on new m8-integration branches; preserve clean-code/formatter gates, five service boundaries, all migrations/volumes/features, secret-env rules and final-integration key deferral. Reuse M1–M7; remove core mock authority, integrate durable core routes, error/offline/recovery, real DTOs and accessibility. No M9/staging, M10/media, unapproved session drills or real corpus/calibration claims. Stop with paired PR/test evidence before merge/deploy/M9. See M8-TASK.md.

M9 authorized07/12/2026: local preparation/rehearsal only (owner has no VPS/domains). Export/delete confirmed requests and controlled per-service receipts approved; no automatic day-based retention policy. Preserve env, migration/volume and quality gates. Stop with paired PR/evidence before merge/deploy/M10.

Package refactor authorized08/12/2026: execute only the directory-first task in PACKAGE-REFACTOR-TASK.md on refactor-service-packages, based on merged M9 PR16/main c781070. All existing security/env, review, migration and one-checkpoint gates persist. Publish a scoped stacked PR and report before any merge/deployment/M10.
