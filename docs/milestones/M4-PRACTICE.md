# M4 — Practice sessions, drafts and asynchronous submission

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [EVENT-CONTRACTS.md](../contracts/EVENT-CONTRACTS.md)

## Scope and implementation checklist

**Scope:** practice-service, Kafka, outbox.

- [ ] Flyway session, attempt, response, idempotency_record, outbox_event. Attempt snapshots external content ID/version; owner from identity.
- [ ] POST /practice/sessions; POST /practice/attempts; GET /practice/attempts/{id}; PATCH /practice/attempts/{id}/draft; POST /practice/attempts/{id}/submit.
- [ ] State machine DRAFT → SUBMITTED; submitted text immutable; reattempt creates new attempt linked to original. Draft optimistic locking. Server records clock; FE timer not authority for exam deadlines.
- [ ] Transactionally save attempt and attempt.submitted in outbox; durable publisher, retries and duplicate event tolerance. No raw essay/audio in Kafka event. Kafka Compose profile.
- [ ] On submit, return 202 and attempt ID; same owner/key/body returns same result, conflicting body returns 409. Store idempotency scope and payload hash.
- [ ] FE draft autosave, conflict handling and pending assessment state. Do not promise scoring before M5.

**Tests:** simultaneous save/submit, duplicate submission, invalid transitions, cross-user access, publisher outage and eventual recovery. **Exit:** persisted draft restored, submit accepted once even after retries, outbox event reliably emitted.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
