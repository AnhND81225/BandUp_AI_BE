# BandUp AI agent instructions

Read [docs/MASTER.md](docs/MASTER.md) first. It is the navigation entry point, not a giant context dump. Select exactly one milestone and read its required documents. Read nearest existing repository instructions before edits. If this file already exists, merge these project-specific directions rather than overwriting existing instructions.

Session-approved workflow: read [docs/engineering/AGENT-WORKFLOW.md](docs/engineering/AGENT-WORKFLOW.md). Ponytail full governs implementation, without weakening security/env policy. User requires exactly one milestone at a time. Current target is M2: user approved merging M1 and implementing M2 on 01/12/2026. Complete M2, report, then wait for explicit approval before M3. Existing experimental Auth/Profile code is a preview, not an approved M2 completion. No direct main pushes, merges or production deployment. Do not read/write secret-bearing `.env` files. Existing provider keys will be configured by the user for staging; no live paid calls in CI. Deepgram is the approved Speaking STT provider; OpenAI remains the text evaluation/conversation provider.

- Do not implement future milestones or silently change architecture/contract.
- Keep gateway and service authorization, per-service DB ownership, versioned API/event schemas, and Flyway migration boundaries. No secrets, production data, or live paid AI in deterministic tests.
- Preserve existing design/screens. Do not replace failing data calls with fake success.
- Verify actual code before claiming tests pass; report commands, evidence, blockers and changed files.
- Update docs/engineering/STATUS.md and applicable spec. Stop for missing prerequisites. Human approval required before next milestone or risky PR merge/deploy.

Resume authorization (30/11/2026): user requested pushing the project to GitHub and continuing implementation after the M0 stop. Resume the M1 foundation and verification on feature branches. Prior M0 stop notices are historical; security/env boundaries, no direct main pushes, and no merge/deployment without explicit instruction remain in force.

Latest checkpoint rule (01/12/2026): M1 merge approved; implement M2 only on feature branches. Stop after M2 verification/report. M2 merge, staging deployment and M3 require separate owner approval.

Latest scope (02/12/2026): owner approved completing M2 v4 after the compatibility report. Reuse paired M2 PR5, add explicit Admin grants, RAG authorization preparation, bounded app abuse protection and verification. No M1 rebuild, migration rewrite, secret env access, M2 merge/deploy or M3 implementation. See docs/engineering/M2-V4-TASK.md and canonical v4 RAG spec.

Latest owner approval (04/12/2026): M2 merge accepted, implement M3 only on NEW m3-content branches based on main. Stop with PR/test evidence before M3 merge or M4. M2 PR5 is merged in BE/FE. All env/security and migration preservation rules remain. M3 seed review cannot be self-attested by AI; keep seeds pending human review until actual reviewer evidence exists.

Latest owner approval04/12/2026: M3 PR6 is merged in BE/FE. Implement M4 only on new m4-practice branches, including FE route lazy loading. Stop after evidence/PR handoff before M4 merge/deploy/M5. Preserve corpus human-review and env/security gates. See M4-TASK.

Latest owner authorization04/12/2026: implement M5 on new m5-assessment branches from merged M4 main; notify owner when a provider key is needed. Stop before M5 merge/deploy/M6. Prior milestone-only scope notices are historical; security/env, corpus review and human calibration gates remain. See M5-TASK.md.

Owner selected local paid smoke on04/12/2026. Prepare bounded owner-run hidden key entry (scripts/local-paid-check.py); agent must not read a key/secret env or execute paid mode in CI/tools. Numeric grading/corpus review gates remain, stop before M5 merge/deploy/M6.

Latest owner authorization (04/12/2026): M5 paired PR8 is merged (BE250acf64 / FE83c95519). Implement M6 only on new m6-adaptive branches; stop with tests and PR evidence before merge/deploy/M7. Owner approved adaptive-v1 after discussion: recurrence2 independent attempts; resolution2 fresh independent successes on2 local dates spanning at least24h; mastery3 distinct fresh independent tasks on2 dates spanning24h, calibrated micro-skill accuracy>=0.8 and no unresolved critical pattern. These are experimental product parameters, not IELTS equivalence. All provider keys/live checks deferred by owner to final integration; no key prompt or secret-env access. Prior milestone-only/paid-smoke preferences are historical. Preserve independent corpus/calibration gates. See M6-TASK.md.

Latest owner authorization (06/12/2026): M6 is merged through BE PR10 (7b18927ab518d3b6ab4d7c1baf907050d4e27d3b) and FE PR9 (4c3fda336d79899cac7ca52516204842816a169b), exact approved heads green. Implement M7 only on NEW m7-rag branches. Owner explicitly requests cleaner code: standard format checks repository-wide, then readable methods, thin M7 HTTP controllers and separate retrieval/index/ingestion/generation use cases within existing services. Ponytail means minimal concepts/dependencies, not compressed one-line methods. Preserve all applied migrations, existing volumes/features/service boundaries and secret-env rules. Keys/live calls remain deferred to final integration. Production quality/corpus gates remain; do not self-attest100 reviewed cases or activate unapproved automated session drills. Retain reviewed-bank learner fallback. Stop with paired PR/evidence before M7 merge/deploy/M8. See M7-TASK.md.
