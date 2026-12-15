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
| M10b Reading + basic Vocabulary | Reviewed passages, paraphrase and distractor questions, independent drafts, exact marking, evidence highlights and contextual English flashcards | Hide keys and glossary until submission. Reproduce scores and link quotes to the passage. Repeated saves yield one private card per lemma, sense and language. |
| [M10c Listening](../engineering/M10C-HANDOFF.md) | Licensed/original audio, transcript/timestamps, answer keys, replay/shadowing | Correct marking, controlled transcript reveal, accessible controls, audio provenance |
| [M10d Exam](../engineering/M10D-HANDOFF.md) | Test blueprint, server-authoritative timing, immutable attempt sections, results and history | Resume/expiry safe, no hints during test, estimate not official band, skill prerequisites met |
| [M10e Vocabulary + Grammar](../engineering/M10E-HANDOFF.md) | Extend saved cards with a finite due queue and server-side scheduling. Add reviewed Knowledge Hub lessons on the 12 English tense forms, agreement and articles, with sentence correction and context drills. | Replay-safe reviews, explanations tied to examples and separate assisted practice from independent checks. Link recurring mistakes to Learning Journey and show verified outcomes in My Progress. |
| M10e Advanced | Roleplay, reminders (opt-in), deeper personalization | Measured learning value, bounded cost, consent/controls, regression coverage |

Add media DB migrations and S3-compatible storage in M10a, with upload size/type validation and short-lived signed URLs. No production voice collection before privacy and security gates. Expand based on measured learner outcomes.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
