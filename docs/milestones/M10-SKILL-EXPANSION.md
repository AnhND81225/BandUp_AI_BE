# M10 — Skill expansion and exam readiness

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

## Required context (read before coding)

- [Business Rules v1.1](../product/BUSINESS-RULES.md): apply only rules owned by this milestone; proposed parameters remain unapproved until explicitly reviewed.

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [OPENAI-INTEGRATION.md](../ai/OPENAI-INTEGRATION.md)
- [FRONTEND-INTEGRATION.md](../contracts/FRONTEND-INTEGRATION.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)

## Scope and implementation checklist

Deliver as sub-milestones, independently gated. Do not build all concurrently.

| Sub | Work | Acceptance |
|---|---|---|
| M10a Speaking | Practice media record/initiate/complete/download; private object store; FE MediaRecorder + permission UX; transcription provider; examiner dialogue; fluency/language feedback, uncertainty | Validated file, isolated ownership, consent/deletion, playback, calibrated evaluation; no unsupported pronunciation claim |
| M10b Reading | Versioned passages/items, deterministic marking, evidence spans, distractor and paraphrase drills | Answer key locked until submission, score reproducible, review points to actual passage |
| M10c Listening | Licensed/original audio, transcript/timestamps, answer keys, replay/shadowing | Correct marking, controlled transcript reveal, accessible controls, audio provenance |
| M10d Exam | Test blueprint, server-authoritative timing, immutable attempt sections, results and history | Resume/expiry safe, no hints during test, estimate not official band, skill prerequisites met |
| M10e Advanced | Spaced repetition, roleplay, reminders (opt-in), deeper personalization | Measured learning value, bounded cost, consent/controls, regression coverage |

Add media DB migrations and S3-compatible storage in M10a, with upload size/type validation and short-lived signed URLs. No production voice collection before privacy and security gates. Expand based on measured learner outcomes.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
