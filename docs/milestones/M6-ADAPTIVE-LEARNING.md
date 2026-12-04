# M6 — Adaptive learning, Mistake DNA and progress

Status: engineering IN_REVIEW; owner checkpoint before merge/deploy/M7. Evidence in [M6-HANDOFF](../engineering/M6-HANDOFF.md), verification-m6.json and paired BE PR10 / FE PR9. Synthetic tests do not certify production curriculum or writing calibration.

## Required context (read before coding)

- [Master](../MASTER.md)
- [STATUS.md](../engineering/STATUS.md)
- [TESTING-QUALITY.md](../engineering/TESTING-QUALITY.md)
- [API-CONTRACTS.md](../contracts/API-CONTRACTS.md)
- [EVENT-CONTRACTS.md](../contracts/EVENT-CONTRACTS.md)
- [DATA-ARCHITECTURE.md](../architecture/DATA-ARCHITECTURE.md)
- [KNOWLEDGE-RAG.md](../ai/KNOWLEDGE-RAG.md)

- [BUSINESS-RULES.md](../product/BUSINESS-RULES.md)
- [AGENT-WORKFLOW.md](../engineering/AGENT-WORKFLOW.md)

## Scope and implementation checklist

- [x] Core differentiation: implement BR-DIA, BR-PLN, BR-MIS, BR-SKL, TCH progression. Distinct independent transfer, reason codes, assisted vs independent evidence and future-only plan/difficulty adjustment.

**Scope:** learning-profile-service, event consumer and planner.

- [x] Flyway skill_state, mistake, mistake_evidence, processed_events, learning_plan/task, vocabulary_card (if used), projection checkpoint.
- [x] Consume assessment.completed/failed; apply only latest valid evaluation revision per attempt; recompute projections when reassessment supersedes prior findings. No double-count from Kafka replay.
- [x] Classify recurring mistakes via skill taxonomy, record assessment/finding references, recurrence, confidence and repair state. Do not equate low-confidence AI findings with verified mastery.
- [x] Implement GET /profile/skills, GET /profile/mistakes, GET /profile/plans/today, POST /profile/plans, POST /profile/plans/{id}/tasks/{taskId}/complete; GET /profile/dashboard aggregates read projections.
- [x] Deterministic planner prioritizes due correction, weak skill and learner time; AI optionally writes explanations, not source-of-truth plan state.
- [x] Diagnostic attempt and answer record, initial baseline from owned versioned tasks; server-grade MCQs, enqueue Q4 writing evaluation, update only supported subskill estimates after completion. Unknown skills remain unassessed. Reassessment on new task tests whether error improved.
- [x] Persist lesson progress and session step completion, duration-specific plan tasks and mistake trend based on actual dated occurrences.
- [x] Connect Today, Mistake DNA, Skill Tree, Diagnostic and Learning Session; display last-updated/pending states, actual evidence.

**Tests:** out-of-order/duplicate events, superseding evaluation, missing profile, plan regeneration, timezone boundaries, zero-data dashboard, learner ownership. **Exit:** writing feedback produces mistake and targeted practice; repeated correction advances state without inflated scores.

## Adaptive RAG gate
- [x] BR-RAG-11: derive retrieval query from selected skill, mistake category and current task; retrieve allowed shared knowledge and owner-only structured learner context separately.
- [x] Use review-bank transfer exercises until M7 personal drill policy is approved. Model recommends; Profile controls mastery state using verified independent evidence.
- [x] Test no cross-learner leakage, repeat/replay, stale profile (degrade with notice), and no false mastery from assisted correction.
- [x] Synthetic engineering demo: recurring writing finding → grounded explanation → assisted repair → independent reviewed task → assessment event → next plan. Separate dated reviewed-objective integration tests prove mastery; productive-writing mastery remains gated on real calibration.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
