# M6 — Adaptive learning, Mistake DNA and progress

Status: TODO unless evidence in [tracker](../engineering/STATUS.md).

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

- [ ] Core differentiation: implement BR-DIA, BR-PLN, BR-MIS, BR-SKL, TCH progression. Distinct independent transfer, reason codes, assisted vs independent evidence and future-only plan/difficulty adjustment.

**Scope:** learning-profile-service, event consumer and planner.

- [ ] Flyway skill_state, mistake, mistake_evidence, processed_events, learning_plan/task, vocabulary_card (if used), projection checkpoint.
- [ ] Consume assessment.completed/failed; apply only latest valid evaluation revision per attempt; recompute projections when reassessment supersedes prior findings. No double-count from Kafka replay.
- [ ] Classify recurring mistakes via skill taxonomy, record assessment/finding references, recurrence, confidence and repair state. Do not equate low-confidence AI findings with verified mastery.
- [ ] Implement GET /profile/skills, GET /profile/mistakes, GET /profile/plans/today, POST /profile/plans, POST /profile/plans/{id}/tasks/{taskId}/complete; GET /profile/dashboard aggregates read projections.
- [ ] Deterministic planner prioritizes due correction, weak skill and learner time; AI optionally writes explanations, not source-of-truth plan state.
- [ ] Diagnostic attempt and answer record, initial baseline from owned versioned tasks; server-grade MCQs, enqueue Q4 writing evaluation, update only supported subskill estimates after completion. Unknown skills remain unassessed. Reassessment on new task tests whether error improved.
- [ ] Persist lesson progress and session step completion, duration-specific plan tasks and mistake trend based on actual dated occurrences.
- [ ] Connect Today, Mistake DNA, Skill Tree, Diagnostic and Learning Session; display last-updated/pending states, actual evidence.

**Tests:** out-of-order/duplicate events, superseding evaluation, missing profile, plan regeneration, timezone boundaries, zero-data dashboard, learner ownership. **Exit:** writing feedback produces mistake and targeted practice; repeated correction advances state without inflated scores.

## Adaptive RAG gate
- [ ] BR-RAG-11: derive retrieval query from selected skill, mistake category and current task; retrieve allowed shared knowledge and owner-only structured learner context separately.
- [ ] Use review-bank transfer exercises until M7 personal drill policy is approved. Model recommends; Profile controls mastery state using verified independent evidence.
- [ ] Test no cross-learner leakage, repeat/replay, stale profile (degrade with notice), and no false mastery from assisted correction.
- [ ] Demo recurring grammar error → grounded explanation → independent reviewed task → assessment event → mastery and next plan.

## Handoff

Update tracker with PR, commit, actual test output, migration/rollback, remaining risks. Do not start next milestone without owner approval.
