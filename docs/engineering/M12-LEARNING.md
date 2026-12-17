# M12 · Connected learning

Paired branch `m12-complete-learning`, including the local M11h calendar. Work in progress. The following rules describe the implemented subset.

## Content and evaluation

For authorized assignments, GET /admin/content/items adds bankStatus. It uses the same owner, reviewer and publisher visibility and the same 200-row limit. An active reviewed revision must match the active item pointer, approval hash and current DISPLAY rights. Owner practice has a separate label. List counts never grant delivery or publication. Independent review still applies to exam pairs and graded material.

RAG reports count cases with and without answers. BR-RAG-18 release checks inspect stored outcomes, including older reports, and require both populations. Missing labels, missing measurements and incomplete reports block activation. Existing provider, corpus, model, budget, quality, reviewer and rollback policies still apply. Keep the active policy in place if an activation fails. The Speaking follow-up prompt supports scenario questions for personal topics with the existing transcript, quota, evidence and recording consent policy.

## Learning record

BR-DIA-06/10, BR-SKL-08 and BR-EXM-08 apply. GET /profile/dashboard returns optional coverage from active owner assessments on the current track. Counts represent distinct attempts. Independent counts require unassisted objective work with a reviewed, answered question. This projection may be incomplete, especially where voice feedback has no assessment event. An empty slot means no qualifying evidence in this projection. No overall score or readiness label follows from coverage.

BR-SRS-02/06 apply. scheduledWords counts due, non-retired cards across the owner's deck. Opening the queue repeats authoritative source checks, so actual queue size can differ. Neither a reminder nor a rating earns assessed progress.

BR-PLN-16 is partially implemented. For upcoming eligible tasks with equal priority and focus, prefer the last fresh exact-choice CEFR level for that track and skill. Prefer one level higher on MASTERED, capped at C2. Unknown scales do not generate a preference. Prerequisites, fingerprints, duration, plan versioning and active work remain in force. This preference has no IELTS equivalence.

## Timed four-skill practice

Content V13 adds optional writing and discussion version references as a pair. Existing two-section exams still work. A reviewer other than any section author must approve the track, ordering, duration and use of a separate published Task 2 prompt as an oral discussion topic. Display rights, active revisions and independent approval are required. A publisher activates the blueprint separately. Choosing a four-minute discussion allocation and a maximum recording of three minutes is a product convention. This format does not simulate the full IELTS interview or both Writing tasks.

Practice V8 supports two or four positions. A common deadline covers Listening, Reading, Writing and Speaking in order. The last two positions accept an essay of up to 10,000 characters or a reference to a READY private upload in the same owned exam. They may be skipped. PATCH saves a revision. Submit locks the response. On expiry the server uses only persisted revisions. The Writing and Speaking snapshots remain in Practice, included in the existing privacy export. Recording consent, erasure and integrity checks still apply. Exam voice sessions are excluded from guided practice and provider processing. Only the two objective attempts enter assessment after all sections lock. Do not infer an overall score.

## Access and evidence

Gateway authorization is cached only on the current server exchange for the same registration and principal. Refresh skew is five seconds for the 15-second disposable realm. Introspection still runs on each protected request. Concurrent expired-token reads on both browsers must pass with the same owner. Inactive subjects must still be denied. No API mutation is retried.

The dashboard freshIndependent count uses the shortest review period among answered reviewed questions per independent objective attempt. The diagnostic coverage view flags gaps independently of target band. The Coach reference lookup uses reviewed knowledge and requires the returned version and track to match. It is a search aid. Generated conversations still require a guided Writing context.

## Rollout and outstanding acceptance

Upgrade Practice and Content with Flyway, then FE. Publish four-section blueprints only after both readers are upgraded. To back out, retire the four-section blueprints and drain active attempts before reverting clients. Preserve migrations and historical responses. Hold RAG activation if reverting release checks. See STATUS for local verification.

Full-length calibrated diagnostics, predictive readiness, free-form cross-skill tutoring, provider benchmarks and human calibration are still open. Do not infer a band from missing data.
