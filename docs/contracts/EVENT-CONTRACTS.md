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

## M6 activation
Profile consumes bandup.assessment.events.v1 and bandup.practice.corrections.v1. Assessment fetches/validates owner/attempt/latest accepted revision through its narrow projection endpoint. Dedup plus business state commit precedes ACK; stale revisions never replace newer accepted results, failed reassessment retains prior valid evidence. Corrections may arrive before assessment across topics: persist a PENDING correction receipt atomically with dedup, reconcile when the assessment arrives, schedule one transfer per owner/pattern/source attempt. No private response is in events.

Bank submissions use contracts/events/attempt-submitted-v2.json on bandup.practice.events.v2 with exact-choice-v1 policy. Existing writing v1 schema/topic remains unchanged. Assessment subscribes to both. Practice relay routes correction.completed to its separate v1 correction topic; stable event ID and at-least-once delivery remain. Review Kafka ACLs for profile-worker consumer group bandup-profile-v1, both assessment/practice producers and the added topics before staging. Local-only PLAINTEXT remains isolated; staging/prod fails closed without SASL_SSL, JAAS and reviewed ACL assertion.


## M10a implementation update —08/12/2026

M10a does not publish raw audio, topic, transcript or voice snapshots into Kafka or shared retrieval vectors. Voice/STT jobs use owning-service persistent queues and bounded service-authenticated HTTP reads. Existing event schemas/outbox/dedup remain unchanged. See engineering/M10A-HANDOFF.md and engineering/LOCAL-SETUP.md via MASTER.

## M10b Reading submissions

Only READING uses [attempt-submitted-v3](../../contracts/events/attempt-submitted-v3.json)
on `bandup.practice.events.v3`. Practice publishes after submission through the outbox.
Assessment subscribes alongside v1 and v2, checks the envelope and retrieves the
reviewed key internally. Keep v1 and v2 unchanged. Provision v3 with Practice
write and Assessment read access before enabling Reading. Keep answers, keys,
glossary and passage text out of the event.

## M10c Listening submissions

Practice routes INDEPENDENT LISTENING submissions to `bandup.practice.events.v4`
using [attempt-submitted-v4](../../contracts/events/attempt-submitted-v4.json).
Only identifiers and policy metadata travel in the event. Assessment consumes
v1 through v4 and fetches the redacted snapshot and reviewed key internally.
Provision Practice write and Assessment read access before use.
