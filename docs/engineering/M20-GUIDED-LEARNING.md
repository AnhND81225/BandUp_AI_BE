# M20 guided learning

The learner chooses a goal, an optional exam date and daily minutes. Skipping leaves onboarding incomplete. Preparing a lesson completes preferences first. Only a successful receipt supplies the revision and duration for planning. A planning failure leaves preferences intact. The learner can retry in the same view with the original key or open Learning Journey to inspect saved work.

## Writing feedback

The existing evaluation response may include `feedback.findings[].suggestion` for an exact quote. AI Tutor and Assessment reject blank or unchanged replacements, control characters, unpaired surrogates and values longer than 2,000 UTF-16 code units. Absence is valid for historical feedback and providers without a replacement. The value travels in the existing feedback JSON. No migration or new command is needed. The browser can preview and undo edits locally. Only a separate correction request enters guided repair. Independent evidence, scoring and consent rules are unchanged.

## Plan command

[Adaptive v1](../../contracts/openapi/adaptive-v1.json) extends POST `/api/v1/profile/plans` with optional nonnegative `setupRevision`. The profile service includes it in the command identity when present. Under the existing lock, incomplete setup, a changed revision or a different duration returns 409. A matching existing plan for this owner, local date and duration is reused. Omitting the field preserves manual planning and background refresh. Existing ownership, CSRF, evidence and publication rules apply.

## Learner experience

Today opens roadmap details on demand and keeps the existing dashboard and plan requests. Practice, Review, Mock Tests and Progress map to the existing learning hub, knowledge hub, exam center and progress routes. The floating header is a frontend layout component. It does not load a learner profile for Admin. The seven operator sections use the existing GET `/api/v1/admin/me/permissions` snapshot and individual service authorization checks. Device language in Admin does not update the learner profile. The header needs no service configuration. Mock Tests confirms the timer before the existing start command. The seven-day progress total uses dashboard counts only when all studied dates have details. [Vocabulary review](M17-LANGUAGE-STUDIO.md) includes Hard and the last saved rating. Profile V13 extends the rating constraint and creates study time storage.

POST `/api/v1/profile/study-time` requires a learner session and CSRF through Gateway. Start with `{}` and pass the returned `pulseId` as `previous` on the next call. Each accepted signal replaces the owner’s cursor under the adaptive lock. A new start invalidates other tabs. Stale cursors return 409. Unknown fields and malformed cursor values return 422. No per-signal history is kept.

[Adaptive v1](../../contracts/openapi/adaptive-v1.json) 1.9.0 returns optional dashboard `studyTime`. GET `/api/v1/profile/dashboard` accepts `studyDays` of 7 (default), 30 or 60. Today keeps seven days. Progress requests 60 dates through the learner’s local today for adjacent 7-day or 30-day comparisons. Dates without records return zero, including dates before tracking began. The parameter affects only study time. Under [BR-TIME-01–04](../product/BUSINESS-RULES.md) the service splits accepted intervals at local midnight, accumulates milliseconds and returns whole seconds per day. Earlier dates retain their stored local day. The study-time export contains daily totals. The operator eraser also removes the live cursor. Missing signals, idle reading and disconnections may undercount time.

The journey prioritizes ongoing work. When the server requests planning but has no eligible lesson for an empty session, the UI offers personal vocabulary practice. This creates no assessed progress. Speaking Studio keeps scenario selection separate from recording consent. My Progress counts distinct skills with assessed attempts and highlights the suggested studio without changing the assigned plan. Profile migration V12 adds nullable `learner_preference.preferred_language`. PATCH `/api/v1/profile/language` saves only the authenticated learner’s choice (`preferredLanguage` of `en` or `vi`) and update time under the profile lock. This keeps the study revision, attempts and plan intact. Both languages share the same data.

The internal learner context supplies the preferred language (English by default) to Coach and revision prompts. Keep IELTS examples and citations in their original language. Existing replies and independent scoring are unchanged. No paid provider output was verified.

## Verification

Run the learning profile AdaptiveIntegrationTest for setup conflicts, plan reuse and the owner-scoped rating returned before and after review replay. Run `npm run contracts` from `scripts/browser` to validate the optional field. The isolated browser flow checks the fresh account before onboarding, skips and resumes setup, verifies a saved plan and opens a published writing task. Two separate sessions switch languages and verify the same saved draft after reload. The frontend M20 browser suite covers a failed plan request, retry identity and narrow hub layouts. Use disposable accounts and synthetic content.
