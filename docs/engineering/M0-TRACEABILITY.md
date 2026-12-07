# M0 source traceability — 18 routes

Current M8 implementation and cutover: [18-route matrix](../engineering/M8-ROUTES.md). The original inventory below is historical source evidence, not current runtime behavior.

Verified against FE commit 494f16c3376daa949ee7f148e36067460782295a. Target routes below are proposed under /api/v1, not implemented backend endpoints. Keep existing views/design; each migration must supply loading, empty, denied, conflict and unavailable states as relevant.

| Hash route / source | Actual data/action | Target owner and API | Fields / state / milestone |
|---|---|---|---|
| today / TodayDashboard | SESSION_PRESETS, PRIORITY_SKILLS, MISTAKE_DNA_ITEMS; duration selection | Profile /profile/dashboard, /profile/plans/today | 5/15/30/60 minutes; no-data and pending projections; M6 |
| onboarding / OnboardingView | updateProfile → bandup_profile; date label can diverge from date | Profile /profile/preferences, /profile/onboarding/complete | level, track, band, date, interests, time; validation/save error; M2 |
| diagnostic / DiagnosticView | Three preselected choices and prefilled essay; local result state | Practice /practice/diagnostics; Assessment by-attempt | Persist versioned answers; unknown skills remain unassessed; M6 |
| learning-hub / LearningHubView | LIBRARY_LESSONS, local search/category | Content /content/items; Profile lesson-progress | Version, type/skill/search/cursor; empty catalog; M3/M6 |
| ai-studio / AIStudioView | UI studio dispatch; demonstration history | Practice sessions; AI coach threads | Owned resource IDs, honest unavailable studios; M5/M10 |
| writing-studio / WritingStudioView | Task 2 local draft; writing-check with taskType=2 | Content → Practice attempts/draft/submit → Assessment | 250-word task guidance; revision/idempotency/pending/retry; M3–M5 |
| writing-task1 / WritingStudioView | Task 1 local draft, commuting table; writing-check with taskType=1 | Same Writing APIs with Task 1 type/version | Table stimulus, 150-word guidance, Task Achievement rubric; M3–M5 |
| speaking-studio / SpeakingStudioView | Typed speaking-reply; simulated recording/waveform/timer | Practice speaking sessions/turns; AI examiner/STT | Explicit text-only bridge M5; private audio/consent + Deepgram M10a |
| reading-studio / ReadingStudioView | Hardcoded passage; answers initially null; local grading and vocab save | Content item; Practice submit; Assessment marking; Profile vocabulary | Keys hidden before submit, real passage evidence; M10b |
| listening-studio / ListeningStudioView | SpeechSynthesisUtterance, local quiz/dictation/shadowing; answers initially empty | Content licensed audio; Practice attempts; Assessment marking | Real media/timestamps, controlled transcript reveal, unavailable media; M10c |
| mistake-dna / MistakeDNAView | Static clusters and category filter | Profile /profile/mistakes | Finding/assessment references, dated recurrence, zero evidence; M6 |
| my-progress / SkillTreeView | Static scores/skill tiers; official score edits local profile | Profile /profile/skills, /profile/preferences | Estimates server-derived; official score self-reported; M2/M6 |
| knowledge-hub / KnowledgeHubView | Context flashcards; local intervals, word webs, repeated cycling | Content knowledge; Profile vocabulary/review | Stable card IDs, due time, duplicate-save and completion states; M7/M10e |
| exam-center / ExamCenterView | Mock history; full mock already unavailable rather than routed to Writing | Practice exams/sections; Assessment history | Server deadlines/resume; no hints in exam, true results; M10d |
| learning-session / LearningSessionView | Starts step 2, prefilled revisions; revision-check | Practice session step checks; Profile completion | Resolve original/goal from server; attempts unsolved initially; M5/M6 |
| assessment / AssessmentFeedbackView | Context snapshot and static criterion/highlight display | Assessment /assessments/{id}, by-attempt | Nullable estimates, exact submitted revision, UTF-16 evidence; M5 |
| settings / SettingsView | Reads/writes bandup_profile; local saved notice | Profile /profile/preferences; Keycloak logout/account | Half bands 0–9, ISO date/timezone, revision conflict; M2 |
| admin / AdminConsoleView + useAdminConsole | Demo budgets/jobs/usage/errors/roles/audit in React state | AI Tutor /admin/ai/*; Keycloak permissions | Server permissions and audit; no client role impersonation, no mock billing policy; M5/M9 |

Shared coach: useAppStore sends context/question/learnerProfile to legacy /api/ai/coach. Target owned threads/messages; backend resolves trusted profile. Shared vocabulary save currently uses context state and word-only duplicate detection; future key is owned lemma/sense/context. AppShell is not a separate route.

Legacy request/response field shapes are captured in contracts/fixtures/legacy-source-shapes.json. They are static source evidence, not live provider fixtures. All four legacy paid routes are disabled by the paired M0 safety patch; no provider key/call was used. Existing invalid-payload 400/413 behavior may precede the safety guard, but no request reaches provider execution.

Durable data and optional import policy: preferences, drafts, submitted snapshots, feedback, coach history, vocabulary and progress belong on the server after their milestone. Tabs/drawers/sidebar remain local UI state. Do not import authorization or fabricated estimates. No automatic import, deletion or dual-write; a future consented import needs validation, ownership and an import ledger.
