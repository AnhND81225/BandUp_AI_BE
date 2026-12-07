# M9 — Production readiness

Status: local engineering ready for owner review; full production exit remains open. See [tracker](../engineering/STATUS.md), [M9 handoff](../engineering/M9-HANDOFF.md) and [operations runbook](../engineering/M9-OPERATIONS.md). Owner has no VPS/domains and approved controlled request-based privacy, no scheduled age-based deletion. Local synthetic receipts do not satisfy the human pilot/real staging exit.

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [CORE-INFRASTRUCTURE.md](../engineering/CORE-INFRASTRUCTURE.md)
- [AUTH-SECURITY.md](../security/AUTH-SECURITY.md)
- [AI-DEVELOPMENT-PIPELINE.md](../engineering/AI-DEVELOPMENT-PIPELINE.md)

## Scope and implementation checklist

- [ ] Staging deployment with TLS, managed secrets, separated environments and least-privilege service accounts; pinned images, migrations compatible with rolling release, rollback including DB strategy.
- [ ] Observability: structured logs redacted, metrics/trace, request latency/error/rate, Kafka lag, assessment age/retry/DLQ, provider tokens/cost, readiness. Alert runbooks with PII redaction; test alert delivery.
- [ ] Rate limiting per learner/IP where appropriate, AI budgets, service timeouts/circuit breakers, queue backpressure and overload behavior.
- [ ] Privacy: retention, export/delete workflow including AI derived data, storage lifecycle; assess provider data handling, explicit user notices and consent before handling real audio. Dependency/security scan, authorization and prompt injection tests.
- [ ] Backups, restore drill (not merely automated backup), migration rehearsal, load/failure tests, staging smoke, deployment rollback; choose explicit SLO and measure actual p95, error rate and scoring latency before claims.
- [ ] Human-reviewed writing benchmark, pilot with consenting learners, collect feedback and defects; no promise of band increase.
- [ ] CI branch protection, required checks, issue→PR automation pilot at low risk only. Production deploy approval separate.

**Exit:** deployment and restore evidence, pilot release checklist signed; no open critical security/data integrity issue; defined SLOs measured and alert path exercised. If quality/consent/legal requirements unresolved, remain in staging.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
