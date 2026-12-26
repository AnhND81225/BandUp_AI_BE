# UI/UX and interaction design

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Workspace redesign · 14 December 2026

These rules supersede older shape and typography guidance. Use local Plus Jakarta Sans,
28–32px workspace headings, 14–16px body copy, #f7f8fc canvas and #6c5ce7 primary.
Shared control corners are 10–12px and surfaces 16–20px. Preserve visible keyboard focus,
reduced motion, semantic status colours and native link behavior. Keep primary actions
distinct from refresh, navigation and destructive operations.

Keep page headings concise. Omit repeated navigation labels, slogans and descriptions that merely restate controls. Show feature availability next to affected controls and unsynced-draft warnings in the writing editor. Preserve safety, privacy, scoring limits and confirmation text.

Prioritize saved writing and published tasks, then assessment history. Display empty,
loading and failure states separately. Hide empty diagnostic history controls without
blocking saved attempts or implying an overall score. Keep unavailable exams secondary.
Admin status filters operate on loaded jobs only. Maintain version checks, permissions,
privacy verification and both publication acknowledgements.

Use the current shared BandUp branding across authentication, learner and Admin screens. Keep button labels clear of arrows and preserve native select indicators in forced-colour mode. Show progress only when the plan has tasks. Keep the learning record accessible if the plan request fails.

Explain when feedback is withheld because evidence could not be verified. Keep the submission available and distinguish evidence errors from quota limits. Retry only on explicit action, follow the returned evaluation ID and respect server revision limits.

In Writing feedback, keep the summary and next action easy to find. Link a criterion only to its own comments. Preserve paragraph breaks in the submitted essay and let learners move between highlights and comments using “Show in essay”, previous and next controls. Keep correction drafts when switching comments. Stack panels on small screens and keep citations keyboard accessible.

## Owner presentation follow-up — 14/12/2026

Across the production FE, navigation/download links use the shared rounded button treatment
and no underline. Preserve href, native download, new-tab behavior, keyboard focus and skip
navigation. Label task types as Writing Task 1/2 and render statuses with readable text plus
semantic colour: draft blue; pending/review/unconfirmed amber; running/indexing violet;
published/completed green; failed/revoked red; retired/cancelled/unassessed/unknown grey.
Text contrast is at least4.5:1 and colour never carries meaning alone. Unknown data is not
promoted to success. API enums, option values, state checks, IDs, audit and raw diagnostic
receipts remain unchanged. No new service, dependency, data migration or business milestone.

## UI/UX direction

### Design principles
AI Learning Workspace, not an exam warehouse. Desktop-first responsive web design, tablet/mobile layout for short sessions. Modern minimalism, readable typography, low clutter, progressive disclosure, calm feedback. Avoid too many graphs on homepage. Keep gamification optional and mastery-oriented.

Design system: Indigo Focus
| Token | Value |
|---|---|
| Primary | #4F46E5 |
| AI Accent | #8B5CF6 |
| Success | #10B981 |
| Warning | #F59E0B |
| Error | #DC2626 |
| Background | #F8FAFC |
| Surface | #FFFFFF |
| Text | #0F172A |
| Muted | #475569 |
| Border | #E2E8F0 |

Font: Plus Jakarta Sans headings, Inter body; English/Vietnamese fallback with full diacritics. 4/8px spacing scale, 12–16px card radius, clear keyboard focus, contrast checks (do not use color alone to convey results). Use 1440px desktop, 768px tablet, 390px mobile as design targets. Optional dark mode after core.

### Information architecture
Desktop sidebar: Today / Learn / AI Studio / Knowledge Hub / Progress / Exam Center / Settings.
Mobile bottom nav: Today / Learn / Studio / Progress / More. Hide unfinished routes from MVP.
Topbar: active context, goal summary, profile; no competing primary CTAs.
The central lesson canvas retains focus mode for learning and timed tests. Use one collapsible AI Coach on the right. Desktop can expand it to a full-screen dialog and mobile opens that dialog directly. Preserve the current draft and saved conversation when switching views. Page tips describe the current screen. Replies use the saved guided attempt. Recover pending jobs with status reads only. Keep coaching unavailable during restricted checks and timed tests.

### Screen inventory
| Route | Screen | Key UI and primary action | Phase |
|---|---|---|---|
| /auth | Login | Account access | P0 |
| /onboarding | Goal setup | Goal/date/time/preferences | P0 |
| /diagnostic | Starter assessment | Clear progress, skip/continue | P0 |
| /today | Learning Journey | Show the learner’s target and expand a suggested practice stage | P0 |
| /session/:id | Learning session | Stepper, task, feedback, next; save progress | P0 |
| /studio | Studio selector | Writing, Speaking, guided practice | P0 |
| /studio/writing/:id | Writing workspace | Prompt, editor, timer, word count, hints, feedback | P0 |
| /studio/speaking/:id | Speaking workspace | Prompt, recorder, playback, transcript, submit | P0 |
| /attempts/:id/review | Assessment review | Criteria, evidence, mistakes, reattempt | P0 |
| /progress | Learning profile | Skills, evidence, trends, next focus | P0 |
| /progress/mistakes | Mistake DNA | Filtered mistakes, recurring errors, targeted drill | P0 |
| /settings | Preferences | Data consent, language, goals, export/delete | P0 |
| /learn | Learning Hub | Browse skills/content | P1 |
| /knowledge | Vocabulary | Context, saved words, due reviews | P1 |
| /studio/reading/:id | Reading | Passage/questions/evidence | P1 |
| /studio/listening/:id | Listening | Audio/transcript/drills | P1 |
| /exam | Exam Center | Practice vs mock, readiness | P2 |
| /admin/content | Content operations | License review, QA, publish | P0 minimal |

### Detailed UI layouts
Learning Journey shows the profile target and four optional milestones. The first independently scored diagnostic on this track, a completed plan lesson, a current-track skill measurement with evidence and a submitted timed exam each mark a separate stage. Prioritize an active timed exam, then an active lesson or finished plan before the scheduled phase. Show remaining local dates and minutes from saved preferences. Highlight today’s mission with its reason and estimated lesson minutes. Count skips separately and keep active work accessible while the planner replaces unstarted lessons. Separate Reading and Listening practice counts from diagnostic results. Let the learner revisit any stage, choose a 5, 15, 30 or 60 minute plan and open detailed feedback. Missing history leaves the corresponding status unknown. Show the last seven local study days with accessible labels, the current and best streaks and the total study days. Keep dated independent skill achievements separate from activity. These milestones describe practice only and cannot certify a band score.

Writing: desktop 25% prompt/outline, 50% editor, 25% AI panel. In assisted mode, show suggestions gradually and allow learner to accept/dismiss. Track revision diffs and rationale. In timed mode hide hints; feedback after submit. Save draft locally/server safely; recovery on disconnect; allow disabling timer in practice.

Speaking: large centered question, recording state (idle/recording/paused if supported/processing/review), waveform or level indicator, playback, clear stop and permissions prompt. Follow-up uses transcript; feedback shows text span/timestamp, uncertain transcription clearly marked. Do not claim phoneme scoring from text alone. Provide keyboard/text fallback without representing it as speaking assessment.

Smart Reading: split passage/questions, click word/sentence; vocabulary popover; evidence highlight after answer. In timed mock disable assisted dictionary, transcript and hints. On mobile switch between passage/question while preserving answers.
Listening: accessible keyboard audio controls, segment replay, transcript after answering in learning mode; timed mock follows test-mode limitations. Never auto-play audio without user action.
Progress: skill map + recent evidence, recurring mistakes ranked by frequency and severity, trend with uncertainty. Each card links to a targeted drill rather than only analytics.
Content Admin: structured source registry + review table, side-by-side question/answer/evidence, license controls, approve/publish separate actions, audit revisions.

### User flows
```mermaid
flowchart TD
    A[Login] --> B[Goal and time preferences]
    B --> C[Diagnostic or skip]
    C --> D[Today]
    D --> E[Select available time]
    E --> F[Guided lesson]
    F --> G[Attempt and feedback]
    G --> H[Self correction]
    H --> I[Targeted drill]
    I --> J[Progress update]
    J --> D
```

Core states: loading, first-use/empty, offline, incomplete, processing, retryable failure, permission denied, low-confidence feedback, stale plan, archived content. Include accessible inline validation, skeletons and descriptive retry. Design a real prototype before coding final UI; verify with user tests.
