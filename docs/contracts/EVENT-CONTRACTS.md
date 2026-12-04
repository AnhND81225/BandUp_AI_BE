# Kafka event contracts and reliability

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Events
attempt.submitted (Practice → Assessment); assessment.completed/failed (Assessment → Profile, Practice projection); skill.updated and mistake.detected (Profile → planning); content.published/retired (Content → practice/catalog); plan.updated (Profile → UI notifications later). Envelope includes eventId, type, schemaVersion, occurredAt, ownerId where relevant, aggregateId, aggregateRevision, correlationId, minimal payload. Never publish raw essays/audio or PII in broadcast events.

## Event contracts and delivery guarantees

Topic names proposed: bandup.practice.events.v1, bandup.assessment.events.v1, bandup.content.events.v1, bandup.profile.events.v1. Publish schema in contracts/events. Version additive changes compatibly; breaking changes need new schema/topic and consumer migration.

```json
{
  "eventId":"<uuid>",
  "type":"attempt.submitted",
  "schemaVersion":1,
  "occurredAt":"2026-11-28T00:00:00Z",
  "ownerId":"<opaque-id>",
  "aggregateId":"<attempt-id>",
  "aggregateRevision":2,
  "correlationId":"<id>",
  "payload":{"attemptId":"<uuid>","contentId":"<uuid>","contentVersion":3}
}
```

- Transaction writes aggregate + outbox; relay at-least-once, possible duplicate after broker success before DB mark. Consumer stores processed event and business update in same transaction, acknowledges after commit.
- Partition learner-scoped events by owner ID for local ordering; no global ordering. Handle stale and superseded aggregate revisions; no cross-topic ordering assumption.
- Assessment.completed references evaluation ID and revision, not raw essays or feedback. Consumer fetches necessary findings via authenticated internal API with timeout/retry.
- Retry transient errors with capped exponential backoff; permanent bad payload to DLQ; operator replay preserves original event ID and does not reapply already committed effect.
- Scheduled reconciliation finds stuck assessment/outbox/projection items. Monitor lag, oldest job age and DLQ size. Never claim exactly-once end-to-end.

## M4 actual attempt.submitted.v1
Schema: contracts/events/attempt-submitted-v1.json. Topic bandup.practice.events.v1, key opaque ownerId. Payload: attemptId/contentId/contentVersionId/numeric contentVersion/skillId/track/contentType/mode/policyVersion; never essay/audio/prompt. Atomic DB outbox, lease + SKIP LOCKED, broker ACK before DELIVERED; stable event ID on retries, duplicate-after-ACK crash possible. Transient errors retain PENDING with bounded delay, permanent rejection retained FAILED quarantine. M5 consumer must dedup event ID and business write in one transaction and verify authoritative job/owner relations; no fake consumer is scaffolded in M4.

## M5 activation
M5 Assessment consumes attempt.submitted with envelope validation, DB dedup/business commit before Kafka ACK and offset rewind on failure. Invalid bodies quarantined by hash/code. Assessment produces assessment.completed/failed under contracts/events/assessment-result-v1.json through owning outbox. IDs/versions/status only; no raw findings/essay/feedback. M6 consumer/projection not yet implemented.
