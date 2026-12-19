# M17 Vocabulary and Grammar

## Data and access

Learning Profile owns personal vocabulary. POST `/api/v1/profile/vocabulary/notes` takes a learner-entered word, meaning, example containing the word, one of the four skill labels, and optional topic, IPA and collocation. Identity comes from the authenticated learner. A skill label records where the learner encountered the word. It supplies no verified assessment evidence.

[Profile v1](../../contracts/openapi/profile-v1.json) 1.8.0 includes optional `lastRating` to the vocabulary and due lists. Learning Profile reads `srs_review_log` by card ID and current revision after applying card visibility rules. Missing evidence returns null. Flipping a card is local. Only the existing due review command records AGAIN, HARD, GOOD or EASY and advances the revision.

The same owner, normalized word and meaning return the existing personal card, even across skills. Saving again preserves the original note and review schedule. A reviewed Reading card with the same word and meaning can coexist. The existing Reading endpoint still checks the completed evaluation, ownership and version availability. Review requests for personal cards never send learner notes to Content. The existing privacy export and deletion paths cover both kinds of card.

GET `/api/v1/profile/vocabulary/stats` counts active cards and due dates as stored. Source retirement is detected when a reviewed card is loaded or reviewed. Recall counts Good or Easy ratings over all logged reviews on active cards. Three consecutive successful ratings are a practice indicator. Again resets the streak. Hard advances the streak but stays outside the Good or Easy numerator. New reviews use sm2-v2 under [BR-SRS-07](../product/BUSINESS-RULES.md). The existing server revision and idempotency checks preserve sm2-v1 receipts on replay.

## Learning and review

Content Service returns the difficulty of eligible Grammar lessons and stores optional vocabulary metadata with reviewed passages. Admin authors can edit the guided example separately from the independent question. Practice, Assessment and the existing Kafka projection handle independent checks. Choosing, reordering, filling gaps or rewriting locally never submits answers to that pipeline. AI Coach drafts use the existing guided Writing context and require an explicit send.

## Deployment and verification

Apply Profile Flyway V11 before accepting personal notes. It keeps existing cards as reviewed Reading and enforces provenance and separate uniqueness constraints. Apply Profile V13 for Hard and active time. Deploy Content and Profile before the new frontend. To pause personal saves, disable the new entry points and retain the updated Profile reader. Older Profile binaries expect non-null source IDs. Preserve new notes and use a forward fix if rollback is required.

Run `./mvnw -B -pl services/learning-profile-service,services/content-service verify` with Java 21 and Docker. Run `npm run contracts` in scripts/browser. The disposable Chrome rehearsal used real Keycloak sessions, Gateway, Profile, Content, Practice, Assessment, Kafka and PostgreSQL. It tested account isolation, duplicate saves, due review, editable grammar drafts, synthetic independent publication and objective grading. One early lookup returned 404 before the assessment existed. The normal retry displayed the result. No paid provider, human approval or calibration was involved.
