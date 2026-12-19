# M10e · Vocabulary and Grammar

16 December 2026 · Paired m10e-vocabulary-grammar branches from merged BE #37 and FE #53. Scope covers BR-SRS-01 through BR-SRS-06 and grammar practice. AI Coach, roleplay, notifications and new mastery policies are outside this change.

## Studio practice panels

Free practice shows position within the loaded page. Previous word and Hide meaning do not update the review schedule. Scheduled review still needs a confirmed rating. Grammar highlights the change from the exercise sentence to the reviewed model. A match ignores whitespace differences only. Other rewrites receive a neutral comparison and editing clears feedback. Only independent checks can contribute progress evidence.

## Vocabulary

Profile V10 makes existing M10b cards due immediately. One active card per owner, lemma, sense and language. Profile checks source versions through Content using the existing profile-worker PLAN_READ grant. Only version IDs cross this boundary. Missing or malformed availability fails closed. Retired versions leave the queue and deck but preserve the original context and rating history. A later eligible save can create a replacement. Source checks run on save, list and rating. After four batches of retirements, reload to continue.

GET /api/v1/profile/vocabulary/due returns at most 20 owned cards ordered by due time and ID. POST /api/v1/profile/vocabulary/{id}/review requires Idempotency-Key, expectedRevision and rating. The existing owner command lock, fingerprint and transaction protect scheduling and the review log. Replaying the same intent returns its receipt. An old revision or an early rating fails. Free practice never changes the schedule. Account export includes vocabulary-reviews and erasure cascades with the card.

For current Hard support see [M17](M17-LANGUAGE-STUDIO.md). The original sm2-v1 scheduler maps Again, Good and Easy to qualities 1, 4 and 5. Ease starts at 2.50, changes by −0.54, 0 or +0.10 and has a 1.30 floor. Again resets repetitions and retries in one day. Success intervals are one day, six days, then the previous interval times prior ease rounded up. Intervals are capped at 36,500 days and measured in 24-hour periods. Ratings do not create mastery evidence.

## Grammar

Content stores guided material in the existing reviewed TRANSFER bank. Author-only draft templates cover twelve tense forms, subject–verb agreement and articles. They contain no approval or rights receipts. Authors must verify that the chosen source covers the material, choose a track, difficulty and review window, assign an independent reviewer and supply a coverage reference. Check the full revision including the distinct context question and key before approval. Publish separately. The learner endpoint returns only published, currently licensed, independently reviewed lessons for the requested track. Guided rewrites stay local. Only the separate question enters Practice, Assessment and Profile via the existing transfer pipeline. Existing assistance and freshness checks apply.

## Integration follow-up on 16 December

Profile checks both the submitted Reading source and the existing card source in a single availability lookup under the owner lock. A retired submission returns 409 even when a matching active sense exists. A valid replacement can retire the old card and create a new one atomically before the learner opens the deck. The old card keeps its history. Content rejects Grammar drafts without verified and unexpired DISPLAY rights and a recorded check date.

The local Brave session reached the empty Academic Reading bank, empty deck, empty review queue, Grammar from My Progress, Learning Journey and Mistake DNA. Admin exposed 14 templates and zero verified display sources. No real publication, rating or independent submission was possible. The fixes were verified separately using isolated tests.

## Verification and rollout

- JDK 21 with ./mvnw -o -B -fae -pl services/content-service,services/assessment-service,services/practice-service,services/learning-profile-service test passed 127 tests, zero skips. Profile 37, Content 46, Practice 32 and Assessment 12.
- scripts/browser npm run contracts passed with 25 warnings. See profile-v1, adaptive-v1 and m6-internal-v1. No event schema changes.
- Automated suites use Testcontainers and synthetic browser fixtures. Verify live source permissions, reviewer assignment, broker projection and account export before release. No paid provider calls.
- Roll out Content before Profile V10, then FE. Back up Profile first. Retain migration and history on rollback. Keep the source-aware Profile version serving cards or disable deck access until fixed. No merge or deployment authorized.
