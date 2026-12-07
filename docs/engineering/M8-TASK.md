# M8 — FE cutover and durable core integration

Owner authorized07/12/2026. M7 merged through BE PR12 / main dc4d58f8dbecd1bfe16d35593aae1985459b3be5 and FE PR11 / main dba1f0e32168fb921f19092de29f947059b93b96. Exact M7 heads green,116 BE +37 FE. New m8-integration branches only. Stop before merge/deploy/M9; keys/live-provider checks remain deferred. Preserve secret-env rules, migrations, volumes, five services, design and independently reviewed RAG/calibration gates.

## Scope and acceptance

Reuse working M1–M7 APIs and UI. BR-AUTH ownership/session rules, BR-ERR-01–11/16–19, BR-EVT-05, Writing/ASMT/MIS/PLN/RAG rules at presentation boundaries. No new mastery/grading policy, human gold, media features or service split.

- Remove prototype domain state and automatic local-only draft writes from the shared production store; separate profile and saved coach concerns. Keep demo source behind explicit development-only preview, never a production fallback or authoritative score.
- Reconcile all18 routes against actual versioned APIs and supported/partial/unavailable state; preserve lazy loading and existing design. Reading/Listening/audio/exam/SRS remain clearly scoped to M10. Remove stale foundation notices and unsupported studio promises.
- Add bounded owner-only recent Writing attempts to existing Practice list API, preserving contentVersionId-filtered callers. Resume via server-checked resource deep links on another device; browser pointers do not authorize or replace persisted state.
- Central API request correlation, real error references, timeout/cancellation and explicit network classification without fabricated HTTP statuses. At most one bounded transient read retry respecting Retry-After; never replay a mutation. Show offline/reconnect and retain/reconcile unsaved buffers. Native storage denial must not fabricate a backup or server receipt.
- Preserve existing M2 consented profile import and server ledger. Existing M4+ server drafts remain authoritative. Retain legacy local buffers untouched; no automatic draft/score/progress import, deletion or dual authority. Document recovery and branch/image backout.
- Real HTTP/OpenAPI contract checks and native end-to-end login→onboarding→task→draft→submit→feedback→mistake→plan→independent reattempt. Verify expiry, resource ownership, reload, offline/lost response, quota/5xx, keyboard/mobile and no core mock bundle content. Reuse current formatter/test tooling, add no production framework.

## Verification and handoff

Run Maven verify, FE format/lint/build/tests,11 OpenAPI specs and actual DTO fixtures, isolated Chrome/Keycloak/PG/vector/Kafka fake-provider acceptance, Critical/secrets scans and exact-head paired PR CI. Keep existing SQL migrations byte-identical; no schema migration is planned. Sync final BE to Downloads/java preserving owner files/env. Report code, evidence and release limitations, then stop for owner approval.
