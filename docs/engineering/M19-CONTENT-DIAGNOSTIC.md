# M19 · Diagnostic Studio

## Ownership and access

Content owns the question bank and publication decisions. The existing Gateway and Content permissions apply to all routes under `/api/v1/admin/content`. The schema, service boundaries and previously applied migrations stay unchanged.

- Editors use `GET /bank/coverage?track=Academic` to see distinct active published versions per eligible skill, including zero coverage. Counts require independent review and current display rights. A multi-skill check contributes once to each covered skill. Levels include transfer checks. The shortest duration considers diagnostics only.
- Authors use `GET /bank/evidence?sourceId=…&track=…&skill=…` to select a passage from up to 50 matching English passages from the active index. Generation requires verified DISPLAY, TEACH, EMBED and GENERATE rights.
- After confirmation, `POST /knowledge/generations` with `diagnostic: true` reuses the generation queue and AI Tutor usage ledger. The diagnostic prompt version isolates retries from ordinary lesson generation. AI Tutor checks the gap, choices and quoted evidence. Content rechecks source eligibility and references. The job list omits private output.
- Only the requesting author can read a completed suggestion via `GET /bank/proposals/{id}`. Loading and saving recheck eligibility. An optional `generationId` on `POST /bank` links the diagnostic to the original author, reviewer, source, track and skill. Simulated output is ineligible. Authors can also compose a diagnostic manually.
- Saving creates a draft. Duplicate prompts within a diagnostic and repeated choices within a question are rejected after case and whitespace normalization. This check does not detect semantic duplicates across the bank. Answer keys, explanations and skill coverage still require independent review before publication.

## Learning and verification

Practice records independent answers. Assessment scores them deterministically. Learning Profile applies the result before M18 selects the next eligible task. The current objective skills are agreement, articles and tense. Counts describe the submitted check only. No IELTS band is inferred.

Run Java 21 `./mvnw -B verify` for service tests and `python3 scripts/local-check.py --k6=diagnostic100` for a disposable stack. The latter prepares reviewed synthetic fixtures, warms one identity and ramps from 10 to 100 virtual users. It checks hidden answer keys, idempotent submission, applied feedback, plan completion, transfer assignment and session continuity. See [status](STATUS.md) for results. Live provider quality, real source approvals and production capacity require separate evidence.
