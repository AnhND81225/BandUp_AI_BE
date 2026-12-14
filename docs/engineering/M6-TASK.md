# M6 — adaptive-v1 implementation task

Issue: https://github.com/AnhND81225/BandUp_AI_BE/issues/9. Owner authorized04/12/2026; branches m6-adaptive from verified merged M5 mains. BE PR8 merge250acf64ede72a1668fc28946acb248e879f866c; FE PR8 merge83c95519e1ed8b97205ea9e5bfb1292330c2ca4d. No M5 rebuild.

Implement BR-DIA01–10, PLN01–16, MIS01–14, SKL01–10, TCH07–09, RAG11, ERR19. Reuse native JDBC, Kafka and existing immutable Practice/Assessment/outbox/Content review flows. No new domain service, generated personal drills, secret env, paid calls, migration edits or volume resets.

## Approved experimental adaptive-v1
Recurrence:2 independent attempts. Resolution:2 successful fresh independent content hashes, after the latest failure/repair, spanning at least2 local dates and24h between qualifying successes. Mastery:3 independent distinct task hashes, at least2 local dates and24h, accuracy>=0.8 on explicitly reviewed/calibrated comparable micro-skill coverage, no unresolved critical pattern; no IELTS conversion. Duplicate prompts/revisions, assisted correction, unassessed coverage and missing findings do not establish mastery. Persist policy and provenance. Reassess supersession removes old active evidence. Future plan tasks refresh; active/completed work survives. Objective diagnostic policy is exact-choice-v1 with independently reviewed coverage, not an IELTS benchmark. Writing calibration remains disabled.

Acceptance: zero-data null scores; owner-only APIs/context; event validation/replay/out-of-order/recovery; calibrated positive/negative/assisted/duplicate/freshness/24h gates; 5/15/30/60 plans bounded and deterministic; reviewed objective diagnostic blank/resumable/immutable/idempotent with optional writing sample sent through M5; fake full-stack loop; no paid/provider claim. Human content/calibration and final live integration remain release gates.

Migrations are forward-only; backout code and disable new workers while retaining all tables/evidence/volumes. Run Maven verify, FE lint/build/tests, contract validation, isolated Compose/browser acceptance, security scans and exact-head paired PR CI. Sync reviewed BE to Downloads/java without env/secrets/target. Stop before merge/deploy/M7.

### Mistake DNA follow-up · 2026-12-14

For Writing Task 1 and 2, retain valid pattern identifiers. When a free-text category cannot serve as a key and there is no explicit pattern key, group by an allowlisted rubric criterion. Unknown cases stay unclassified. Provisional feedback does not establish independent practice or mastery.

Profile V8 adds a readiness flag and a grouped evidence view. At service startup, repair eligible active provisional groups under the owner lock, reconcile linked transfers by exact correction identity and recompute affected groups. Original finding rows remain immutable. Keep the grouped reader and V8 schema together after repair. An older reader would resolve the original links.

The learner view selects the first matching pattern, separates the quote from feedback, and links to the matching attempt and evaluation. History reports totals across all skills. A source that cannot be verified must never display a prior quote.
