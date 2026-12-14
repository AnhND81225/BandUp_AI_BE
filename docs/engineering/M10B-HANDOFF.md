# M10b · Reading Studio and basic Vocabulary

15 December 2026 · Paired `m10b-reading` branches from BE eae331c and FE 36170e8.
Scope follows BR-RD-01 through BR-RD-05. Independent Reading supports both tracks.
There is no generated content, provider charge, band estimate or automatic mastery award.

## Getting a passage into Learning Hub

Use the existing author-only `POST /api/v1/admin/content/bank` with a fresh
Idempotency-Key and the usual authenticated session and CSRF controls. The
following synthetic example illustrates the body. Replace the placeholders
with a real source, independent reviewer and coverage review reference.
Use the existing review and publication workflow with verified display rights.
Direct knowledge uploads and Writing owner approval cannot qualify a graded passage.
There is no new bank editor or pre-approved seed. A track without published
material has an empty Reading catalog.

```json
{
  "sourceId": "<source UUID>",
  "reviewerId": "<independent reviewer>",
  "type": "READING",
  "title": "Town services",
  "skillId": "reading",
  "track": "Academic",
  "objective": "Identify a paraphrase",
  "difficulty": "A2",
  "minutes": 5,
  "coverageReviewRef": "<review reference>",
  "reviewAfterDays": 30,
  "prerequisites": [],
  "questions": [{
    "id": "q1", "skillId": "reading", "patternKey": "paraphrase",
    "prompt": "What began serving the public?", "choices": ["Library", "Museum"],
    "answer": 0, "explanation": "Opened means it began serving the public.", "critical": false
  }],
  "reading": {
    "passage": "The library opened.",
    "evidence": {"q1": {"kind": "PARAPHRASE", "quote": "The library opened."}},
    "vocabulary": [{"lemma": "library", "sense": "a place to borrow books", "context": "The library opened."}]
  }
}
```

## Runtime and changed files

- Content V10, Reading, BankService and PublishedCatalog validate up to 16,000 characters, 1–30 questions with distinct choices and 1–40 glossary entries. Each question needs a unique exact passage quote tagged PARAPHRASE or DISTRACTOR. Learner delivery excludes keys, explanations, evidence and glossary.
- PracticeController, SubmissionController and OutboxRelay reuse attempt ownership, revision checks and immutable submission. AttemptConsumer and AssessmentWorker check the versioned submission and reviewed key before exact scoring. A skipped question receives no credit. AdaptiveRules excludes Reading from mastery.
- Profile V9, VocabularyController and PrivacyExportController cover private cards, subject erasure and export. POST /api/v1/profile/vocabulary accepts evaluationId and zero-based index. The server resolves a completed owned Reading assessment. Repeating a save preserves the original context. GET returns up to 50 cards and a nextCursor.
- Contracts include attempt-submitted-v3 and OpenAPI adaptive, content, practice, profile and m6-internal v1. See [event rollout](../contracts/EVENT-CONTRACTS.md). Tests cover ContentIntegration, ContentMigrationCompatibility, PracticeIntegration, AssessmentIntegration, AdaptiveIntegration and PrivacyIntegration.

## Verification and rollout

Run on JDK 21 with cached dependencies and isolated test databases.

```sh
./mvnw -o -B spotless:check
./mvnw -o -B -fae -pl services/content-service,services/assessment-service,services/practice-service,services/learning-profile-service test
(cd scripts/browser && npm run contracts)
git diff --check
```

Before release, provision Kafka v3 and ACLs, apply forward Content V10 and Profile V9 through Flyway and deploy consumers before producers. Verify authenticated publish → submit → review → save → export/erase on an isolated integrated stack with approved material. This check is pending. Service tests use synthetic dependencies and browser tests stub APIs.

For rollback, stop new Reading starts and restore the previous UI. Drain v3 outbox and consumer work before reverting producers. Keep compatible readers and privacy handlers for existing submissions and cards. Preserve both migrations, data and offsets. Use forward repairs for schema issues.
