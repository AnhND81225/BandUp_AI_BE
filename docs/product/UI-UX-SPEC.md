# UI/UX and interaction design

Version 3.0 | 28/11/2026 | Proposed design; evidence status in MASTER.md.

## Landing and workspace branding · 14 December 2026

Use the Landing Page as the reference for Login, Learner and Admin. Share the ↗ BandUp AI
wordmark, Plus Jakarta Sans, medium or semibold headings, blue-to-lavender gradient and
translucent navigation. Primary pills and selected navigation use #19191D. The primary
action dot expands into a #2FE0D0 circle with an arrow on hover or keyboard focus.
Use #6B55CD for accents. Preserve native link and submit behavior.

Use 24–28px cards and white reading, editing and data surfaces. Use #FAEDCF, #D9E4FA
and #E9E5F4 for supporting cards, including blue for Writing Task 1 and lilac for Task 2.
Preserve semantic colours, red destructive actions and keyboard focus. Respect reduced
motion and keep entrance animations independent of polling.

Show Journey progress only when a plan has tasks. Center the count inside the ring and keep its caption below. Use an inline count and caption on narrow layouts.

Reserve space between pill borders, labels and arrows. Inset single-select indicators 14px and preserve native forced-colour controls.

In Assessment, display review status in plain language. Explain that unverifiable AI feedback is withheld and the submission is saved. Never imply a quota failure from an evidence error. Retry only on explicit action and follow the returned evaluation ID. Prefer an existing newer revision and respect the server limit of three evaluation revisions.

Keep page headings concise. Omit repeated navigation labels, slogans and descriptions that merely restate controls. Show feature availability next to affected controls and unsynced-draft warnings in the writing editor. Preserve safety, privacy, scoring limits and confirmation text.

Prioritize saved writing and published tasks, then assessment history. Display empty,
loading and failure states separately. Hide empty diagnostic history controls without
blocking saved attempts or implying an overall score. Keep unavailable exams secondary.
Admin status filters operate on loaded jobs only. Maintain version checks, permissions,
privacy verification and both publication acknowledgements.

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
Main workspace: central lesson canvas. Contextual AI Coach on right, collapsible; full-width focus mode for learning and timed tests. Mobile AI opens a bottom sheet, keeps editor/recording intact.

### Screen inventory
| Route | Screen | Key UI and primary action | Phase |
|---|---|---|---|
| /auth | Login | Account access | P0 |
| /onboarding | Goal setup | Goal/date/time/preferences | P0 |
| /diagnostic | Starter assessment | Clear progress, skip/continue | P0 |
| /today | Today | One primary Start session CTA, Study plan, priority mistake | P0 |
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
Today: left sidebar, greeting/goal card, big Continue/Start Learning, time selector (5/15/30/60), 2–3 personalized learning steps, priority mistake card, progress summary. Right AI coach explains why this plan was chosen. Avoid showing estimated band as primary metric without evidence.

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
