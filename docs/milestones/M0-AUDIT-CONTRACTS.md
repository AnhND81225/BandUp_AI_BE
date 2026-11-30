# M0 — Reconcile baseline and freeze the first contracts

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [FRONTEND-INTEGRATION.md](../contracts/FRONTEND-INTEGRATION.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [SYSTEM-ARCHITECTURE.md](../architecture/SYSTEM-ARCHITECTURE.md)

## Scope and implementation checklist

**Goal:** avoid coding backend against guessed UI payloads.

- [x] Receive and review FRONTEND-AUDIT.md; draft the mapping in FRONTEND-INTEGRATION.md.
- [ ] Obtain frontend repository; inspect package scripts, route definitions, API client/server handlers, model schemas, localStorage keys and mock datasets; confirm audit accuracy.
- [ ] Prioritize securing or disabling anonymous Express Gemini routes before public usage; add authenticated compatibility path, request caps and quotas as appropriate.
- [ ] Re-run existing lint/build/tests and record commands, versions and errors. Record current branches/commit hashes.
- [ ] Build a traceability table: screen → action → existing endpoint/storage → target service/endpoint → fields/validation → loading/error/empty state → priority.
- [ ] Map four Express Gemini calls to Java provider use cases; capture redacted request/response fixtures and behavior. Do not copy secrets.
- [ ] Decide which client state is ephemeral (UI preferences) vs durable (user progress); define optional consented migration of local drafts/preferences, avoiding duplicate imports.
- [ ] Draft OpenAPI for first Writing Task 2 journey; align DTOs and IDs with FE; document missing audit details and acceptance tests.
- [ ] Create backend/FE repos or adopt existing ones; protect main; milestone issues and dependencies. No speculative implementation until contracts agreed.

**Deliverable:** route inventory, approved contract fixtures, ADR (technology and identity decisions), issue backlog and smoke-test baseline. **Exit:** every route/action accounted for, first slice signed off and unknowns explicitly tracked. Audit received; block source-dependent work if FE repo access is missing.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
