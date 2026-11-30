> Historical source audit (2026-11-27). Not an implementation contract. Target decisions are in MASTER.md and contracts/FRONTEND-INTEGRATION.md.

# BandUp AI — Frontend Production-Readiness Audit

**Audit Date:** 2026-11-27  
**Target Codebase:** BandUp AI — IELTS Studio (`React 19` + `Vite 8` + `Tailwind CSS v4` + `Express` BFF + `@google/genai`)  
**Scope:** Full architectural, functional, security, accessibility, persistence, and Java microservices migration audit across all 16 application routes and `/server.ts`.  
**Constraint:** Preserve all 16 existing screens, design tokens, and user workflows; no UI redesign or feature removal.

---

## Executive Summary & Implementation Status Matrix

BandUp AI is currently a **high-fidelity interactive prototype with a thin Node/Express Gemini proxy**. All 16 routes and interactive UI flows render cleanly and compile with zero TypeScript errors, and 4 server-side Gemini endpoints (`gemini-4-hydrogen`) are live in `/server.ts`. However, **user authentication, backend database persistence, real audio recording/STT/TTS, authoritative server-side grading, automated tests, and production resilience are missing or mocked**.

### Feature Status Breakdown

| Domain / Screen | Status | What Actually Works Today | What Is Mocked or Missing |
| :--- | :--- | :--- | :--- |
| **App Shell & AI Coach** (`/src/components/layout/AppShell.tsx`) | **Partially Implemented** | Collapsible desktop sidebar, mobile drawers, real `POST /api/ai/coach` Q&A, error bubbles | Coach chat history is in-memory only; no persistence, streaming, retry action, or drawer focus trap |
| **Today Dashboard** (`/src/features/dashboard/TodayDashboard.tsx`) | **Mocked** | Duration tab switcher (`5/15/30/60`), prompt preview toggle, mistake accordion, cross-screen links | All presets, priority skill bands, and recurring mistakes come from static `mockCurriculum.ts` |
| **Onboarding Wizard** (`/src/features/onboarding/OnboardingView.tsx`) | **Partially Implemented** | 5-step wizard updates `profile` in React state and `localStorage("bandup_profile")` | `dateLabel` state is local-only; `daysUntilExam` is not recalculated on change; no backend save |
| **Adaptive Diagnostic** (`/src/features/diagnostic/DiagnosticView.tsx`) | **Mocked** | 4-step interactive UI, client-side bar score preview, hint toggle | Questions pre-answered (`q1=1, q2=1, q3=0`, pre-filled `q4Text`); Q4 never sent to AI; results do not update `profile.estimatedBand` |
| **Learning Hub** (`/src/features/learning/LearningHubView.tsx`) | **Mocked** | Category tabs, real-time client search filter, empty state reset | Static 6-lesson catalog (`LIBRARY_LESSONS`) and 2 static recommendations; progress `%` never updates |
| **AI Studio Hub** (`/src/features/ai-studio/AIStudioView.tsx`) | **Mocked** | Quick-launch selector & routing to Writing/Speaking/Listening studios | `AI Roleplay` button only updates banner label; `recent studio sessions` are hardcoded strings |
| **Writing Studio** (`/src/features/writing/WritingStudioView.tsx`) | **Partially Implemented** | Live word count, countdown timer, progressive hints, real `POST /api/ai/writing-check`, `"Test My Fix"` patch, populates `assessment` | Draft edits are in-memory React state only (labeled `"Auto-saved"` falsely); Draft v1 is static; brainstorm pins do not feed AI prompt |
| **Speaking Studio** (`/src/features/speaking/SpeakingStudioView.tsx`) | **Partially Implemented** | Cue card cycling, timer, guided/exam mode tabs, real `POST /api/ai/speaking-reply` text turns | **No real microphone capture or STT** (`WAVE_BARS` are static CSS bars despite `microphone` permission in `metadata.json`); turns are typed text |
| **Reading Studio** (`/src/features/reading/ReadingStudioView.tsx`) | **Mocked** | Timer, clickable vocab popover, evidence span highlighting, saves flashcards to Context | Single hardcoded passage; answers pre-selected (`False`, `A`); local grading; explanation always visible |
| **Listening Studio** (`/src/features/listening/ListeningStudioView.tsx`) | **Mocked** | Quiz / Dictation / Shadowing tabs, transcript jump, word-match counter, browser `speechSynthesis` TTS | No real IELTS audio assets; pre-filled dictation & quiz answers; `shadowRecording` button is visual-only (no mic) |
| **Mistake DNA** (`/src/features/mistakes/MistakeDNAView.tsx`) | **Mocked** | Category filter tabs, drill routing | Static 5 clusters, static 4-week bar chart (`18 → 9`), static category counts |
| **Skill Tree & Progress** (`/src/features/skill-tree/SkillTreeView.tsx`) | **Partially Implemented** | Interactive 3-node evidence inspector, official score inline editor (`localStorage`) | Sub-skill bands (`7.0/7.0/6.0/6.5`), tree tiers, and milestones are hardcoded |
| **Knowledge Hub** (`/src/features/knowledge/KnowledgeHubView.tsx`) | **Partially Implemented** | Interactive SRS flashcard flip/rating, semantic web adding cards to Context deck, saved mistakes list | `intervals` stored in component state (lost on tab/route switch); added flashcards lost on browser reload; infinite loop when rating |
| **Exam Center** (`/src/features/exam/ExamCenterView.tsx`) | **Mocked** | 5 mock mode selector, opens Assessment snapshot for 2 historical mocks | `Full Mock` merely navigates to `writing-studio`; no 4-section timed exam orchestration or persistent attempt history |
| **Learning Session** (`/src/features/session/LearningSessionView.tsx`) | **Partially Implemented** | 4-step segmented drill, hint toggle, real `POST /api/ai/revision-check` evaluation | Starts on `stepIdx = 1` with pre-filled revision & pre-shown success banner; step progress is not persisted |
| **Assessment & Feedback** (`/src/features/assessment/AssessmentFeedbackView.tsx`) | **Partially Implemented** | Reads dynamic `assessment` from `AppContext` (updated by Writing Studio), clickable 4-criterion cards | `renderHighlightedParagraph` hardcodes 3 static substrings so dynamic AI essays do not get dynamic highlights |
| **Settings** (`/src/features/settings/SettingsView.tsx`) | **Partially Implemented** | Form updates `profile` in `localStorage` and recalculates `daysUntilExam`, links to Onboarding/Diagnostic | No validation feedback on invalid dates/empty fields, no account/password/export/reset controls |
| **Authentication & Backend Persistence** | **Missing** | `localStorage` key `bandup_profile` only | Zero auth, zero RBAC, zero database, zero rate limiting, zero tests |

---

## 1. Complete Route Inventory and User Workflows

Routing is implemented via raw `window.location.hash` state inside `/src/store/useAppStore.tsx` (`VALID_ROUTES`, lines 55–80; `navigate`, lines 120–124) and switched in `/src/App.tsx` (`BandUpRouter`, lines 19–56). Unknown hashes silently resolve to `"today"`.

### 1.1 Complete Route Table (16 Routes)

| Hash Route | Component | Shell Type | Primary Entry Points | Outbound Transitions |
| :--- | :--- | :--- | :--- | :--- |
| `#today` (default) | `TodayDashboard` | `AppShell` | App root, Sidebar (`Today`), Onboarding skip, Diagnostic finish, Session close | `learning-session`, `writing-studio`, `speaking-studio`, `reading-studio`, `listening-studio`, `exam-center`, `my-progress`, `mistake-dna` |
| `#onboarding` | `OnboardingView` | Standalone | Direct hash, `SettingsView` ("Open Onboarding Wizard") | `today` (Skip), `diagnostic` (Step 5 "Start Diagnostic") |
| `#diagnostic` | `DiagnosticView` | Standalone | `OnboardingView` Step 5, `SettingsView` ("Retake Adaptive Diagnostic") | `today` (Logo / "Go to Today") |
| `#learning-hub` | `LearningHubView` | `AppShell` | Sidebar (`Learning Hub`), Studio back buttons | `learning-session`, `writing-studio`, `speaking-studio`, `reading-studio`, `listening-studio`, `knowledge-hub` |
| `#ai-studio` | `AIStudioView` | `AppShell` | Sidebar (`AI Studio`), Writing/Speaking back buttons | `writing-studio`, `speaking-studio`, `listening-studio` |
| `#writing-studio` | `WritingStudioView` | Standalone (3-col) | `TodayDashboard`, `AIStudioView`, `LearningHubView`, `MistakeDNAView`, `ExamCenterView`, `AssessmentFeedbackView` | `ai-studio` (Back), `assessment` ("Full Feedback" / check banner) |
| `#speaking-studio` | `SpeakingStudioView` | Standalone (2-col) | `TodayDashboard`, `AIStudioView`, `LearningHubView`, `SkillTreeView`, `ExamCenterView` | `ai-studio` (Back), `assessment` ("End Session") |
| `#reading-studio` | `ReadingStudioView` | Standalone (2-col) | `TodayDashboard`, `LearningHubView`, `MistakeDNAView`, `ExamCenterView` | `learning-hub` (Back) |
| `#listening-studio` | `ListeningStudioView` | Standalone (2-col) | `TodayDashboard`, `AIStudioView` (sets `shadowing`), `LearningHubView`, `MistakeDNAView` (sets `shadowing`), `ExamCenterView` (sets `quiz`) | `learning-hub` (Back) |
| `#mistake-dna` | `MistakeDNAView` | `AppShell` | `TodayDashboard`, `SkillTreeView`, `KnowledgeHubView` | `my-progress`, `learning-session`, `writing-studio`, `listening-studio` (sets `shadowing`), `knowledge-hub`, `reading-studio` |
| `#my-progress` | `SkillTreeView` | `AppShell` | Sidebar (`My Progress`), `TodayDashboard`, `MistakeDNAView`, `ExamCenterView` | `mistake-dna`, `learning-session`, `writing-studio`, `speaking-studio`, `reading-studio`, `listening-studio` |
| `#knowledge-hub` | `KnowledgeHubView` | `AppShell` | Sidebar (`Knowledge Hub`), `MistakeDNAView`, `LearningHubView` | `writing-studio`, `mistake-dna`, `learning-session`, `listening-studio`, `reading-studio` |
| `#exam-center` | `ExamCenterView` | `AppShell` | Sidebar (`Exam Center`), `TodayDashboard` (60-min preset) | `writing-studio`, `listening-studio`, `reading-studio`, `speaking-studio`, `assessment` |
| `#learning-session` | `LearningSessionView` | Standalone | `TodayDashboard`, `LearningHubView`, `SkillTreeView`, `MistakeDNAView`, `KnowledgeHubView`, `AssessmentFeedbackView` | `today` (Close), `assessment` (Step 4 completion) |
| `#assessment` | `AssessmentFeedbackView` | Standalone | `WritingStudioView`, `SpeakingStudioView`, `ExamCenterView`, `LearningSessionView` | `exam-center` (Back), `writing-studio` ("Retry Exercise"), `learning-session` ("Start Cohesion Drill") |
| `#settings` | `SettingsView` | `AppShell` | Sidebar (`Settings`), Sidebar user profile card | `onboarding`, `diagnostic` |

### 1.2 Core User Workflows & Flow Gaps

1. **First-Time Calibration Flow:** `#onboarding` (Steps 1–5) → `#diagnostic` (Q1–Q4 + Result) → `#today`.  
   - **Gap:** Default root route is `#today`, so first-time users never hit `#onboarding` automatically unless explicitly routed or launched from `#settings`.
2. **Adaptive Daily Loop:** `#today` (select 5/15/30/60 min) → `#learning-session` (4 steps with `/api/ai/revision-check`) → `#assessment`.  
   - **Gap:** Choosing 5-min vs 15-min both open the exact same hardcoded `SESSION_STEPS` in `LearningSessionView.tsx` starting on Step 2.
3. **Writing Self-Correction Loop:** `#writing-studio` → edit essay → `POST /api/ai/writing-check` → reveal progressive hints / `"Test My Fix"` → `#assessment`.  
   - **Gap:** Navigating away and returning keeps `essayDraft` only until page reload; clicking `"Retry Exercise"` in `#assessment` loads `writing-studio` without resetting issues or creating a new attempt ID.
4. **Cross-Studio Vocabulary Loop:** `#reading-studio` (tap `"mitigate"` / `"intermittent"`) → `"Save to Knowledge Hub"` → `#knowledge-hub` (SRS review).  
   - **Gap:** `ReadingStudioView` and `KnowledgeHubView` seed `mitigate` and `intermittent` in `INITIAL_FLASHCARDS`, so clicking `"Save to Knowledge Hub"` silently returns `false` from `saveFlashcard()` because the word already exists, yet `ReadingStudioView` still sets UI state to `"Saved"`.

---

## 2. Current Frontend Architecture and Feature Boundaries

### 2.1 Dependency & Build Inventory (`/package.json`, `/vite.config.ts`)

| Package / Config | Observed State | Finding & Severity |
| :--- | :--- | :--- |
| React `19.0.1`, Vite `8.3.0`, TypeScript `7.0.2` | Active SPA build; `tsc --noEmit` passes | Clean baseline build |
| `@tailwindcss/vite` `4.3.3` | Configured via `@theme` in `/src/index.css` | Design tokens cleanly centralized |
| `lucide-react` `0.546.0`, `motion` `12.23.24` | Installed in `package.json` **but unused across `/src`** | **[Low]** UI uses Google Material Symbols Outlined & CSS transitions; remove unused packages or standardize |
| `@google/genai` `^3.6.1`, `express` `4.21.2`, `dotenv` `17.2.3` | Used exclusively in `/server.ts` | Cleanly separated from client bundle |
| `/vite.config.ts` (`copy-unbundled-src-assets`) | Copies `/src/assets` to `/dist/src/assets` on build | Ensures `/src/assets/images/*.jpg` resolve in prod |
| Router library | **None** (`window.location.hash` + `switch`) | **[High]** No nested routes, dynamic params (`/writing/drafts/:id`), route guards, or 404 handling |
| Data-fetching / Server-state library | **None** (raw `fetch()` in components & context) | **[High]** No request caching, deduplication, stale-while-revalidate, retry backoff, or abort controllers |

### 2.2 Module & Feature Boundaries

```
/server.ts                    --> Express BFF + Vite dev middleware + 4 Gemini endpoints
/src/
  App.tsx                     --> Top-level router switch (eager imports of all 16 views)
  index.css                   --> Tailwind v4 @theme tokens & typography utilities
  types/bandup.ts             --> Shared domain interfaces (missing several view/API DTOs)
  data/mockCurriculum.ts      --> Static seed arrays, image paths, default essay/issues/criteria
  store/useAppStore.tsx       --> Monolithic Context mixing routing, profile, drafts, flashcards, coach
  components/
    common/SafeImage.tsx      --> <img> with onError fallback
    layout/AppShell.tsx       --> 3-zone shell (left nav, main, right AI Coach drawer/aside)
  features/<16 feature dirs>  --> View components owning local state, hardcoded data, & direct fetch()
```

### 2.3 Boundary Violations & Coupling Issues

1. **Monolithic Context (`High`):** `/src/store/useAppStore.tsx` combines unrelated concerns: URL routing (`route`), sidebar/coach UI toggles (`sidebarCollapsed`, `coachOpen`), user profile (`profile`), active editor buffer (`essayDraft`), assessment snapshot (`assessment`), flashcard store (`flashcards`), cross-route transient flags (`selectedAIStudio`, `listeningStartMode`), and network mutations (`sendCoachQuestion`). Every keystroke in `WritingStudioView` (`setEssayDraft`, line 375) updates root `AppContext`, triggering re-renders of `AppProvider` consumers.
2. **Missing Service / Repository Layer (`High`):** Feature views call `fetch("/api/ai/...")` directly (`WritingStudioView.tsx:68`, `SpeakingStudioView.tsx:107`, `LearningSessionView.tsx:106`, `useAppStore.tsx:171`) and import mock constants directly (`TodayDashboard`, `LearningHubView`, `MistakeDNAView`, `WritingStudioView`, `ExamCenterView`, `KnowledgeHubView`). Migrating to Java microservices requires an API abstraction layer (`/src/services/`) so views depend on hooks/interfaces rather than raw URLs or static files.
3. **Inter-Route Parameter Passing via Global Mutable Flags (`Medium`):** `listeningStartMode` (`useAppStore.tsx:51-52`) and `selectedAIStudio` (`lines 49-50`) exist solely to pass navigation intent because hash routing lacks route state/query params (e.g., `#listening-studio?mode=shadowing`). Refreshing the browser loses this intent.
4. **Duplicated Logic Across Views (`Medium`):**
   - Band target parsing (`profile.targetBand.replace("Band ", "")`) is duplicated across `AppShell.tsx:362,461`, `WritingStudioView.tsx:179`, `ExamCenterView.tsx:86`, and `SkillTreeView.tsx:58`.
   - `daysUntilExam` calculation exists only in `SettingsView.tsx:26-29`, not in `OnboardingView.tsx:354-361` or `useAppStore.tsx`.

---

## 3. Inventory of Mock Data, `localStorage`, and Hardcoded Values

### 3.1 `localStorage` Usage

| Key | Location | Shape | Limitations |
| :--- | :--- | :--- | :--- |
| `bandup_profile` | `/src/store/useAppStore.tsx:88,130` | Serialized `LearnerProfile` JSON | **Only persisted client key.** Unencrypted, unvalidated `JSON.parse`, no schema versioning/migration, silently ignores quota errors (`line 132`), never synced to server. |

### 3.2 Centralized Seed Data (`/src/data/mockCurriculum.ts`)

| Constant | Lines | Consumed By | Production Action Required |
| :--- | :--- | :--- | :--- |
| `ASSETS` | `13–17` | `AppShell`, `TodayDashboard`, `SpeakingStudioView` | Move learner/examiner avatars to CDN/object storage with user profile URLs |
| `DEFAULT_PROFILE` | `19–30` | `useAppStore` | Replace with authenticated `GET /api/v1/learners/me` (onboarding fallback if new user) |
| `SESSION_PRESETS` | `32–69` | `TodayDashboard` | Compute dynamically from backend daily study planner (`GET /api/v1/today-plan`) |
| `PRIORITY_SKILLS` | `71–108` | `TodayDashboard` | Derive from backend `SkillEstimate` & gap telemetry |
| `MISTAKE_DNA_ITEMS` | `110–179` | `TodayDashboard`, `MistakeDNAView`, `KnowledgeHubView` | Replace with aggregated `MistakeCluster` records from user submissions |
| `LIBRARY_LESSONS` | `181–236` | `LearningHubView` | Load paginated lesson catalog + per-user completion `%` from Curriculum service |
| `INITIAL_FLASHCARDS` | `238–291` | `useAppStore` (`KnowledgeHubView`) | Persist user deck & SM-2/FSRS scheduling metadata in Knowledge SRS service |
| `DEFAULT_ESSAY_V2`, `DEFAULT_ESSAY_V1` | `293–303` | `useAppStore`, `WritingStudioView`, `ExamCenterView` | Load latest prompt & user draft revision history from Writing service |
| `DEFAULT_WRITING_ISSUES` | `305–326` | `useAppStore` (`WritingStudioView`) | Persist AI-detected issues tied to specific draft revision IDs |
| `DEFAULT_CRITERIA_DETAILS` | `328–357` | `useAppStore`, `ExamCenterView` | Load saved assessment record by `assessmentId` |

### 3.3 Per-Component Hardcoded Data & Simulated Interactions

| File | Hardcoded Values / Mocked Behaviors | Severity |
| :--- | :--- | :--- |
| `TodayDashboard.tsx` | `DURATIONS` (`5/15/30/60`), prompt preview quote (`line 174`), `MISTAKE_DNA_ITEMS.slice(0,3)`, hardcoded `shortTitle` & CTA label ternary chains (`lines 325-330, 402-406`). | **High** |
| `OnboardingView.tsx` | `STEP_LABELS`, `LEVEL_OPTIONS`, `BAND_OPTIONS`, `TIME_OPTIONS`, `EXAM_PRESETS`, `INTEREST_TOPICS`. `dateLabel` (`"Dec 21, 2026"`) is disconnected from `profile.daysUntilExam`. | **Medium** |
| `DiagnosticView.tsx` | 4 fixed questions; pre-selected answers (`q1Choice=1, q2Choice=1, q3Choice=0`) and pre-filled `q4Text`; hardcoded math scoring (`lines 27-30`); Q4 essay text is **never evaluated by AI**; `"Go to Today"` does **not** save baseline scores into `profile.estimatedBand`. | **Critical** |
| `LearningHubView.tsx` | 2 hardcoded AI Pick cards (`40%`, `Not started`); clicking either recommended card or grammar lesson routes to the same single `LearningSessionView` drill. | **High** |
| `AIStudioView.tsx` | `STUDIO_ROUTES` map; `"AI Roleplay"` card button (`line 226`) does not launch a roleplay room (no roleplay scenario UI exists); `coachRecentItems` (`lines 57-66`) are static strings. | **High** |
| `WritingStudioView.tsx` | `BRAINSTORM_IDEAS` (`lines 8-12`) & static 3-item outline (`lines 269-294`) do not dynamically adapt to prompts or pin into AI checks; `"Auto-saved"` (`line 384`) is static text (drafts are NOT persisted across refresh); `"Draft v1 (12m ago)"` is read-only static `DEFAULT_ESSAY_V1`; `"Live Criterion Check"` (`line 483`) is static. | **Critical** |
| `SpeakingStudioView.tsx` | `CUE_CARDS` (`lines 6-35`), static `WAVE_BARS` (`line 37`), pre-populated `turns` (`t1, t2`), hardcoded `"132 wpm · Clear pace"` (`line 352`) and `"Earlier · Part 1"` (`lines 417-429`). **No `MediaRecorder` / microphone audio capture or speech-to-text** despite `metadata.json` declaring `requestFramePermissions: ["microphone"]`. | **Critical** |
| `ReadingStudioView.tsx` | Single passage (`Urban Microgrids`), `VOCAB_ENTRIES` (only `mitigate` & `intermittent`), pre-selected answers (`q1Answer="False"`, `q2Answer="A"`), static paraphrasing answer key visible before submission (`lines 319-330`), client-side scoring (`lines 74-83`). | **High** |
| `ListeningStudioView.tsx` | Single script (`TRANSCRIPT_LINES`), `TARGET_DICTATION`, pre-filled inputs (`q1Input="online survey"`, `q2Choice="B"`, `dictationText=TARGET_DICTATION`), uses browser `window.speechSynthesis` instead of studio audio files, `shadowRecording` toggle (`lines 373-390`) has **zero microphone capture or pronunciation scoring**. | **Critical** |
| `MistakeDNAView.tsx` | Static 4-week bar chart (`Wk 1 (18)` to `Now (9)`), static category frequencies (`4x`, `3x`, `3x`, `2x`, `1x`). | **High** |
| `SkillTreeView.tsx` | Hardcoded `SKILL_NODES` (3 nodes), hardcoded section bands (`7.0, 7.0, 6.0, 6.5` ignoring diagnostic/mock results), hardcoded milestones (`34%`, `130+ wpm`). | **High** |
| `KnowledgeHubView.tsx` | `SEMANTIC_LINKS`, `WORD_WEB_ITEMS`; `intervals` live in local `useState` (erased on navigation away); rating cards wraps infinitely (`(prev + 1) % flashcards.length`) with no queue completion state; `"12 due"` in Stitch was replaced with `flashcards.length`. | **High** |
| `ExamCenterView.tsx` | `MOCK_HISTORY` (`Academic Mock #4`, `Writing Timed Block #3`) hardcoded; clicking `"Start Timed Mock"` for `Full Mock` simply opens `WritingStudioView` rather than running an authenticated 2h 45m 4-section timed exam. | **Critical** |
| `LearningSessionView.tsx` | `SESSION_STEPS` (4 hardcoded steps), initializes on `stepIdx = 1` (`line 78`) with pre-filled `defaultRevision` and pre-populated `defaultFeedback` (`lines 85-92`) so Step 2 appears already solved on load. | **High** |
| `AssessmentFeedbackView.tsx` | `renderHighlightedParagraph` (`lines 5-39`) searches for 3 exact hardcoded substrings; dynamic essays scored by `/api/ai/writing-check` will have **no inline highlights** unless issues are matched dynamically. | **Medium** |

---

## 4. Existing Gemini AI Endpoints and Request/Response Contracts

All AI calls live in `/server.ts` using `@google/genai` (`^3.6.1`), model `"gemini-4-hydrogen"`, and custom header `"User-Agent": "aistudio-build"`.

### 4.1 Current Endpoints

#### 1. `POST /api/ai/coach` (`/server.ts:42-70`)
- **Caller:** `/src/store/useAppStore.tsx` (`sendCoachQuestion`, lines 171–185) via `AppShell` and `TodayDashboard` quick action.
- **Request Body:**
  ```json
  {
    "context": "Today's Plan",
    "question": "Why is Coherence 6.0?",
    "learnerProfile": {
      "currentLevel": "Upper-Intermediate (B2)",
      "targetBand": "Band 7.5",
      "estimatedBand": "6.5",
      "examTrack": "Academic"
    }
  }
  ```
- **Response (`200 OK`):** `{ "reply": string }` (plain text, 2–4 sentences).
- **Errors:** `400` if `question` empty; `503` if `GEMINI_API_KEY` missing; `500` on upstream SDK error.

#### 2. `POST /api/ai/writing-check` (`/server.ts:72-171`)
- **Caller:** `/src/features/writing/WritingStudioView.tsx` (`handleCheckDraft`, lines 68–148).
- **Request Body:**
  ```json
  {
    "prompt": "Some people believe governments should invest in public transport...",
    "essay": "As urban populations continue to expand...",
    "targetBand": "Band 7.5"
  }
  ```
- **Response (`200 OK`, Gemini `responseSchema` enforced):**
  ```json
  {
    "estimatedBand": "6.5",
    "summary": "string",
    "taskResponse": { "score": "7.0", "why": "string", "how": "string" },
    "coherence": { "score": "6.0", "why": "string", "how": "string" },
    "lexical": { "score": "6.5", "why": "string", "how": "string" },
    "grammar": { "score": "6.5", "why": "string", "how": "string" },
    "issues": [
      {
        "criterion": "Grammar",
        "paragraph": "Para 2",
        "excerpt": "string",
        "hint1": "string",
        "hint2": "string",
        "findText": "string (optional)",
        "replaceText": "string (optional)"
      }
    ]
  }
  ```
- **Errors:** `400` if `essay` empty; `503` if no API key; `500` on `JSON.parse` failure or SDK error.

#### 3. `POST /api/ai/speaking-reply` (`/server.ts:173-214`)
- **Caller:** `/src/features/speaking/SpeakingStudioView.tsx` (`handleSubmitTurn`, lines 107–142).
- **Request Body:**
  ```json
  {
    "part": "Part 2 Cue Card",
    "cueCard": "Describe a public place in your city that you enjoy visiting.",
    "learnerTurn": "candidate text...",
    "mode": "guided"
  }
  ```
- **Response (`200 OK`, Gemini `responseSchema` enforced):**
  ```json
  {
    "examinerReply": "string",
    "strengthTag": "string",
    "coachTip": "string"
  }
  ```

#### 4. `POST /api/ai/revision-check` (`/server.ts:216-255`)
- **Caller:** `/src/features/session/LearningSessionView.tsx` (`handleCheckRevision`, lines 106–134).
- **Request Body:**
  ```json
  {
    "original": "On the other hand, rural communities...",
    "revision": "Admittedly, rural communities...",
    "goal": "Replace the mechanical linker..."
  }
  ```
- **Response (`200 OK`, Gemini `responseSchema` enforced):**
  ```json
  {
    "passed": true,
    "title": "Natural concession achieved",
    "feedback": "string"
  }
  ```

### 4.2 Production Deficiencies in Existing `/api/ai/*` Endpoints

1. **No Input Length / Cost Guardrails (`Critical`):** Only Express's `1mb` JSON limit protects against huge payloads. A user could paste a 500 KB essay or question, spiking token costs.
2. **Unvalidated `JSON.parse` & Missing Type Checks (`High`):** `/server.ts:166,209,250` calls `JSON.parse(response.text ?? "{}")` without runtime validation; empty/truncated responses return `{}` (`200 OK`) with missing required properties.
3. **Zero Conversation History in Coach & Speaking (`High`):** `POST /api/ai/coach` and `POST /api/ai/speaking-reply` only send the single latest turn—follow-up questions lose prior context.
4. **Prompt Injection Vector (`Medium`):** User text (`essay`, `question`, `learnerTurn`, `revision`) is interpolated directly into `contents` template strings without XML/delimiter fencing or instruction boundaries.
5. **No Side-Effect Persistence (`High`):** Writing checks and Speaking turns do not create `WritingEvaluation`, `MistakeOccurrence`, or `SpeakingTurn` database records.

---

## 5. Data Persistence Requirements for Every Feature

| Feature / Entity | Persistence Scope | Required Fields / Relationships | Storage & Lifecycle Rules |
| :--- | :--- | :--- | :--- |
| **User Profile & Preferences** (`Settings`, `Onboarding`) | Server PostgreSQL (`users`, `learner_profiles`) | `id`, `email`, `name`, `currentLevel`, `examTrack`, `targetBandNumeric`, `officialScoreNumeric`, `dailyCommitmentMinutes`, `examDate`, `interests[]`, `onboardingCompletedAt` | Multi-device sync; `localStorage` used only as optimistic cache keyed by `userId` |
| **Diagnostic Attempts** (`DiagnosticView`) | Server DB (`diagnostic_attempts`, `diagnostic_answers`) | `id`, `userId`, `answers[]`, `q4EssayText`, `aiBaselineEstimate`, `subskillBands`, `completedAt` | Immutable audit log; updates `learner_profiles.estimatedBand` on completion |
| **Daily Plan & Presets** (`TodayDashboard`) | Computed + cached (`daily_plans`) | `date`, `userId`, `durationMinutes`, `recommendedLessonId`, `steps[]`, `completedAt` | Recomputed daily or when Mistake DNA / Diagnostic changes |
| **Curriculum & Lesson Progress** (`LearningHub`, `LearningSession`) | Server DB (`lessons`, `user_lesson_progress`, `session_step_attempts`) | `lessonId`, `category`, `difficultyBand`, `progressPct`, `stepAttempts[]` (`original`, `revision`, `aiPassed`, `aiFeedback`) | Resumable step-by-step; completion updates Skill Tree & Band Estimates |
| **Writing Prompts, Drafts & Revisions** (`WritingStudio`, `Assessment`) | Server DB (`writing_prompts`, `writing_drafts`, `writing_revisions`, `writing_evaluations`) | `draftId`, `promptId`, `revisions[]` (`version`, `content`, `wordCount`, `createdAt`), `evaluation` (4 criterion scores, `issues[]`, `resolvedIssueIds[]`) | Debounced server autosave (`PUT`) + explicit version snapshots + immutable evaluation history |
| **Speaking Interviews & Audio** (`SpeakingStudio`) | PostgreSQL + Object Storage (GCS/S3) (`speaking_sessions`, `speaking_turns`) | `sessionId`, `mode`, `turns[]` (`speaker`, `audioUri`, `transcript`, `wpm`, `tags[]`, `pronunciationNotes[]`), `overallEvaluation` | Streamed or chunked audio upload; signed playback URLs; transcript persisted per turn |
| **Reading Passages & Attempts** (`ReadingStudio`) | Server DB (`reading_passages`, `reading_questions`, `reading_attempts`) | `passageId`, `paragraphs[]`, `vocabGlossary[]`, `answers{}`, `score`, `timeSpentSec` | Server-side grading (`POST /submit`); answer key withheld until submission |
| **Listening Tracks & Shadowing** (`ListeningStudio`) | PostgreSQL + CDN Audio (`listening_tracks`, `listening_attempts`) | `trackId`, `audioUrl`, `transcriptSegments[]` (`startSec`, `speaker`, `text`), `quizAnswers`, `dictationAccuracy`, `shadowingAudioUri` | Real MP3/Opus audio assets; server-side grading & pronunciation scoring |
| **Mistake DNA** (`MistakeDNAView`) | Aggregated DB (`mistake_clusters`, `mistake_occurrences`) | `clusterId`, `category`, `patternKey`, `occurrenceCount`, `weeklyTrend[]`, `examples[]` (`wrong`, `right`, `sourceSessionId`) | Event-driven aggregation triggered after Writing/Speaking/Session AI evaluations |
| **Skill Tree & Milestones** (`SkillTreeView`) | Server DB (`skill_nodes`, `user_skill_mastery`, `milestones`) | `nodeId`, `tier`, `status` (`mastered/active/locked`), `completionPct`, `evidenceSummary`, `unlockedAt` | Server-authoritative unlock rules (prevent client spoofing) |
| **Knowledge Hub SRS** (`KnowledgeHubView`) | Server DB (`vocab_items`, `user_flashcards`, `srs_review_logs`) | `cardId`, `word`, `phonetic`, `pos`, `collocations`, `easeFactor`, `intervalDays`, `repetitions`, `nextReviewAt` | Server SM-2 / FSRS scheduler; `nextReviewAt <= now()` drives `"N due"` count |
| **Mock Exam Center** (`ExamCenterView`) | Server DB (`exam_simulations`, `exam_section_attempts`) | `mockId`, `type` (`FULL/LISTENING/READING/WRITING/SPEAKING`), `status`, `startedAt`, `expiresAt`, `sectionScores{}`, `overallBand` | Server-enforced deadlines (`expiresAt`) and state machine (`IN_PROGRESS → SUBMITTED → GRADED`) |
| **AI Coach Threads** (`AppShell`) | Server DB (`coach_threads`, `coach_messages`) | `threadId`, `contextKey`, `messages[]` (`role`, `content`, `createdAt`) | Persisted per user + context screen; paginated history |

---

## 6. API Endpoints Required for Java Microservices Integration

Recommended architecture: **Spring Cloud Gateway (`/api/v1/**`)** routing to bounded-context Spring Boot 3 / Java 21+ microservices. All responses should use `application/json` and RFC 7807 `ProblemDetail` for errors (`{ type, title, status, detail, instance, errors? }`).

### 6.1 Microservice Boundary & Endpoint Catalog

| Microservice | Method & Path | Purpose & Notes |
| :--- | :--- | :--- |
| **Identity & Learner Profile Service** | `GET /api/v1/learners/me` | Fetch authenticated `LearnerProfile`, onboarding status, band estimates |
| | `PUT /api/v1/learners/me` | Update profile settings (`SettingsView`) |
| | `PUT /api/v1/learners/me/onboarding` | Atomically save Steps 1–5 onboarding payload & recompute `daysUntilExam` |
| | `PATCH /api/v1/learners/me/official-score` | Record/clear official IELTS score (`SkillTreeView`) |
| **Diagnostic & Assessment Service** | `GET /api/v1/diagnostics/active` | Fetch adaptive diagnostic questions (without answer keys) |
| | `POST /api/v1/diagnostics/{id}/submit` | Submit MCQ choices + Q4 writing sample; triggers AI baseline scoring |
| | `GET /api/v1/assessments` | Paginated list of past evaluations (`ExamCenterView` history) |
| | `GET /api/v1/assessments/{id}` | Full `AssessmentDetail` with dynamic character offsets for highlights |
| **Curriculum & Session Service** | `GET /api/v1/today-plan?duration=15` | Adaptive recommendation + priority skills for `TodayDashboard` |
| | `GET /api/v1/lessons?category=&q=&page=0&size=20` | Searchable, paginated lesson library with user progress `%` |
| | `POST /api/v1/sessions` | Start a `learning-session` for a `lessonId` or `mistakeClusterId` |
| | `POST /api/v1/sessions/{id}/steps/{step}/check` | Replaces `POST /api/ai/revision-check`; persists attempt & updates progress |
| **Practice Studios Service** | `GET /api/v1/writing/prompts/recommended` | Fetch Task 1/Task 2 prompt, brainstorm starters, and outline scaffold |
| | `GET /api/v1/writing/drafts/{id}` | Load draft + revision history (`v1, v2...`) |
| | `PUT /api/v1/writing/drafts/{id}` | Debounced autosave + optional `createRevisionSnapshot: boolean` |
| | `POST /api/v1/writing/drafts/{id}/evaluate` | Replaces `/api/ai/writing-check`; scores draft, saves `Assessment`, emits Mistake DNA events |
| | `PATCH /api/v1/writing/issues/{issueId}` | Mark guided self-correction issue resolved |
| | `POST /api/v1/speaking/sessions` | Start Part 1/2/3 session (`mode`: `GUIDED \| EXAM`) |
| | `POST /api/v1/speaking/sessions/{id}/turns` | Multipart (`audio` blob) or JSON text turn; returns STT + examiner follow-up + WPM/tags |
| | `POST /api/v1/speaking/sessions/{id}/complete` | Finalize interview & generate `Assessment` |
| | `GET /api/v1/reading/passages/{id}` | Fetch passage, clickable vocab definitions, and questions (no answer keys) |
| | `POST /api/v1/reading/passages/{id}/submit` | Grade Reading answers server-side & return paraphrasing explanations |
| | `GET /api/v1/listening/tracks/{id}` | Fetch audio CDN URL, gated transcript, and questions |
| | `POST /api/v1/listening/tracks/{id}/submit` | Grade quiz / dictation / shadowing audio & return accuracy |
| **Analytics & Mistake DNA Service** | `GET /api/v1/mistake-dna?category=` | Aggregated clusters, weekly trend series, category counts |
| | `GET /api/v1/skill-tree` | Sub-skill band estimates, node mastery tree, milestones |
| **Knowledge & SRS Service** | `GET /api/v1/flashcards?dueOnly=true&page=0` | Fetch due SRS flashcards + total due count |
| | `POST /api/v1/flashcards` | Save word from Reading/Word Web (idempotent 200/201 if already in deck) |
| | `POST /api/v1/flashcards/{id}/review` | Submit rating (`AGAIN \| GOOD \| EASY`); server returns updated `nextReviewAt` & `intervalDays` |
| | `GET /api/v1/vocabulary/webs?topic=urban-policy` | Semantic word web entries |
| **Exam Simulation Service** | `POST /api/v1/exams/mocks` | Create timed simulation (`FULL \| LISTENING \| READING \| WRITING \| SPEAKING`) with server `expiresAt` |
| | `GET /api/v1/exams/mocks/{id}` | Resume active simulation + remaining server time |
| | `POST /api/v1/exams/mocks/{id}/sections/{section}/submit` | Submit section within timer window; auto-grade or enqueue AI grading |
| **AI Orchestration Service** | `GET /api/v1/ai/coach/threads/{contextKey}` | Load persisted coach message history |
| | `POST /api/v1/ai/coach/threads/{contextKey}/messages` | Replaces `/api/ai/coach` (supports SSE streaming `text/event-stream`) |

### 6.2 Sample Production Contract: Writing Evaluation (`POST /api/v1/writing/drafts/{id}/evaluate`)

**Request (`Idempotency-Key: <uuid>` header):**
```json
{
  "revisionId": "rev-02",
  "content": "As urban populations continue to expand...",
  "pinnedBrainstormIds": ["idea-1"]
}
```
**Response (`200 OK`):**
```json
{
  "assessmentId": "asmt-9f21c",
  "estimatedBand": 6.5,
  "summary": "Your argument structure is clear and well-supported...",
  "criteria": {
    "TASK_RESPONSE": { "score": 7.0, "why": "...", "how": "..." },
    "COHERENCE_COHESION": { "score": 6.0, "why": "...", "how": "..." },
    "LEXICAL_RESOURCE": { "score": 6.5, "why": "...", "how": "..." },
    "GRAMMATICAL_RANGE": { "score": 6.5, "why": "...", "how": "..." }
  },
  "issues": [
    {
      "id": "iss-101",
      "criterion": "GRAMMAR",
      "paragraph": "Para 2",
      "startOffset": 241,
      "endOffset": 274,
      "excerpt": "Public transport systems requires",
      "hint1": "Check subject-verb agreement before editing.",
      "hint2": "'systems' is plural, so the verb should drop the '-s'.",
      "findText": "systems requires",
      "replaceText": "systems require",
      "resolved": false
    }
  ],
  "evaluatedAt": "2026-11-27T18:10:00Z"
}
```
*Note the addition of `startOffset` and `endOffset` so `AssessmentFeedbackView` highlights exact spans dynamically rather than relying on hardcoded strings.*

---

## 7. TypeScript Interfaces, Schemas, Enums, and Validation Rules

### 7.1 Audit of `/src/types/bandup.ts` & Inline Types

| Issue | Current Location | Impact & Fix |
| :--- | :--- | :--- |
| **`AssessmentSnapshot` defined inline & not exported** | `/src/store/useAppStore.tsx:19-25` | Export `AssessmentSnapshot` (plus `HighlightSpan[]`) from `src/types/bandup.ts`. |
| **Bands & durations stored as display strings** | `LearnerProfile` (`targetBand: string`, `estimatedBand: string`, `dailyCommitment: string`) | Store numeric canonical fields (`targetBand: number`, `estimatedBand: number`, `dailyCommitmentMinutes: 5 \| 15 \| 30 \| 60`) and format in UI helpers (`formatBand(7.5)`). |
| **Unstructured `"None recorded"` sentinel** | `LearnerProfile.officialScore: string` | Use `officialScore: number \| null` instead of magic strings. |
| **Duplicate domain enums/strings across components** | `SkillTreeView`, `KnowledgeHubView`, `ListeningStudioView`, `SpeakingStudioView`, `MistakeDNAView` | Define formal TypeScript `enum` or `const` union types (`ExamTrack`, `CefrLevel`, `IeltsCriterion`, `SrsRating`, `SpeakingMode`, `ListeningMode`, `ExamSectionType`). |
| **Missing DTO types for Studios & APIs** | `SpeakingTurn`, `ReadingPassage`, `ListeningTrack`, `DiagnosticSubmission`, `ApiError` | Define full request/response DTO contracts and share across `src/services/`. |

### 7.2 Recommended Validation Rules (Zod / Jakarta Bean Validation Parity)

1. **Band Scores:** Finite number in `[0, 9]`, step `0.5` (`score * 2 === Math.round(score * 2)`).
2. **Essay Drafts (`WritingStudio`):** Minimum `20` words / `100` chars to invoke AI evaluation; maximum `5,000` chars (prevents token abuse); `promptId` must be a valid UUID.
3. **AI Coach Question:** Trimmed length `2–1,000` chars; `context` restricted to allowlisted screen keys.
4. **Speaking Turn:** Typed turn `2–2,500` chars; audio upload max `15 MB`, MIME allowlist `audio/webm`, `audio/ogg`, `audio/mp4`, `audio/wav`, duration `<= 180s`.
5. **Learner Profile (`Settings` / `Onboarding`):** `name` `1–80` chars; `examDate` valid ISO date `YYYY-MM-DD` (future or null if `"Not booked yet"`).
6. **AI JSON Output Validation:** Parse Gemini responses in backend through strict schema validation before returning `200 OK` to the frontend.

---

## 8. Authentication, Authorization, and Security Requirements

### 8.1 Current Security Posture (Critical Gaps)

- **Unauthenticated API (`/server.ts`):** All 4 `/api/ai/*` routes accept anonymous requests with no session, JWT, or rate limiting. Any external caller hitting the server URL can consume `GEMINI_API_KEY` quota.
- **No User Identity or Ownership:** `Maya Lin` is hardcoded in `DEFAULT_PROFILE`; all sessions share the same static data and local browser storage.
- **No Rate Limiting or Payload Caps:** Only `express.json({ limit: "1mb" })` is configured. No per-IP or per-user throttling exists.
- **Prompt Injection Exposure:** Raw string interpolation (`${question}`, `${essay}`, `${learnerTurn}`) into Gemini `contents` without boundary delimiters or input length checks.
- **Missing Security Headers & CORS Policy:** `/server.ts` sets no `helmet` headers (`CSP`, `X-Content-Type-Options`, `Referrer-Policy`) and no explicit CORS allowlist.

### 8.2 Target Security Architecture

1. **Authentication (OIDC / OAuth2 + BFF or HttpOnly Cookies):**
   - Authenticate users via Spring Authorization Server / Keycloak / Google OIDC.
   - Prefer **HttpOnly, Secure, SameSite=Lax/Strict session cookies** (or BFF token relay) over storing JWTs in `localStorage` to neutralize XSS token theft.
   - Redirect unauthenticated visits on protected routes to a Sign-In flow (preserving deep-link `#route` for post-login return); gate `#today` behind onboarding completion (`onboardingCompletedAt != null`).
2. **Authorization (RBAC + Resource Ownership):**
   - Roles: `ROLE_LEARNER` (default), `ROLE_CONTENT_AUTHOR`, `ROLE_ADMIN`.
   - Enforce `entity.userId == principal.subject` on all draft, session, assessment, flashcard, and Mistake DNA endpoints (`403 Forbidden` on cross-tenant access).
3. **API & AI Abuse Protection:**
   - Redis-backed token-bucket rate limiter at Spring Cloud Gateway (e.g., Coach: 20 req/min, Writing Check: 10 req/hour on free tier).
   - Strict request validation (`@Valid`), word/character caps, and `Idempotency-Key` headers on AI grading endpoints.
   - Safe React JSX bindings are already used everywhere (no `dangerouslySetInnerHTML`); keep strict CSP blocking inline scripts.
4. **Microphone & Media Security:**
   - Obtain mic consent only on explicit user click inside `SpeakingStudioView` / `ListeningStudioView` shadowing mode; stop `MediaStream` tracks cleanly on unmount or pause.

---

## 9. Performance, Accessibility, and Responsive Design Issues

### 9.1 Performance Findings

| Finding | File & Lines | Severity | Recommendation |
| :--- | :--- | :--- | :--- |
| **No route-level code splitting** | `/src/App.tsx:1-16` | **Medium** | All 16 feature modules load in the initial bundle. Wrap studio routes with `React.lazy` + `<Suspense>` fallback. |
| **Unmemoized monolithic Context value** | `/src/store/useAppStore.tsx:217-246` | **High** | Value object is recreated on every render, causing full subtree re-renders on every keystroke in `essayDraft`. Split into `Auth/ProfileContext`, `UIContext`, and TanStack Query server caches, and wrap `essayDraft` locally in `WritingStudioView` with debounced save. |
| **External Google Fonts dependency** | `/index.html:14-15` | **Low** | Material Symbols font renders raw ligature strings (e.g., `"auto_awesome"`) if Google Fonts is blocked/slow. Self-host font subsets or switch to `lucide-react` (already in `package.json`). |
| **Unused dependencies** | `/package.json:20-21` | **Low** | `lucide-react` and `motion` are installed but unused. Remove or adopt intentionally. |

### 9.2 Accessibility (WCAG 2.1 AA) Findings

| Finding | File & Lines | Severity | Recommendation |
| :--- | :--- | :--- | :--- |
| **Clickable `<article>` without keyboard semantics** | `LearningHubView.tsx:256-260` | **High** | `<article onClick={() => navigate(lesson.route)}>` cannot be focused via `Tab` or activated via `Enter/Space`. Replace with an inner `<button>` or `<a>`, or add card-link pattern. |
| **Incomplete `radiogroup` & `tablist` ARIA patterns** | `OnboardingView.tsx:177`, `DiagnosticView.tsx:172`, `TodayDashboard.tsx:100`, `KnowledgeHubView.tsx:147`, `LearningHubView.tsx:79`, `MistakeDNAView.tsx:71`, `SpeakingStudioView.tsx:179`, `ListeningStudioView.tsx:122` | **Medium** | Add `role="radio"` + `aria-checked` on radio options; add `aria-controls` + `role="tabpanel"` + Left/Right arrow keyboard navigation on tabs. |
| **Mobile drawers lack focus trap & `Escape` handler** | `AppShell.tsx:314-381` | **High** | Add `role="dialog" aria-modal="true"`, `Escape` key closing, focus return on close, and body scroll lock when mobile nav/coach drawer is open. |
| **Strikethrough errors lack screen-reader context** | `MistakeDNAView.tsx:223`, `KnowledgeHubView.tsx:359,365`, `TodayDashboard.tsx:373` | **Medium** | Screen readers ignore CSS `line-through`. Wrap with `<span className="sr-only">Incorrect:</span>` and `<span className="sr-only">Corrected to:</span>`. |
| **Missing `aria-live` announcements** | `WritingStudioView`, `SpeakingStudioView`, `LearningSessionView`, `AppShell` | **Medium** | Add `aria-live="polite"` regions for AI checking completion, coach responses, and timer milestone alerts (without announcing every 1s tick). |

### 9.3 Responsive Design Findings

| Finding | File & Lines | Severity | Recommendation |
| :--- | :--- | :--- | :--- |
| **Stacked studio panes bury feedback on `< lg`** | `WritingStudioView.tsx:221`, `SpeakingStudioView.tsx:221`, `ReadingStudioView.tsx:137`, `ListeningStudioView.tsx:154` | **Medium** | On mobile/tablet, users must scroll past a 14-row editor or full reading passage to reach AI hints or questions. Add a mobile-only segmented view toggle (`Editor \| Hints`, `Passage \| Questions`) while keeping desktop split panes identical. |
| **Reading dictionary popover sits at bottom of passage** | `ReadingStudioView.tsx:219-262` | **Low** | On small screens, tapping `"mitigate"` in Paragraph A displays the popover below Paragraph C. Pin or smooth-scroll popover into view on mobile. |
| **Fixed `w-40` inline input in Listening note completion** | `ListeningStudioView.tsx:277` | **Low** | Make `max-w-full w-40` so ultra-narrow screens (`320px`) never overflow horizontally. |

---

## 10. Missing Loading, Empty, Error, and Recovery States

| Screen / Component | Missing States & Concrete Risks | Severity |
| :--- | :--- | :--- |
| **Global Application (`App.tsx` / `main.tsx`)** | **No React `ErrorBoundary`** (`render` exception whitescreens the entire app), no global offline/reconnect banner, no HTTP `401` session-expiry recovery modal. | **Critical** |
| **Data-backed Views** (`TodayDashboard`, `LearningHub`, `MistakeDNA`, `SkillTree`, `KnowledgeHub`, `ExamCenter`) | **No skeleton loading states** and **no fetch-error + retry panels** because all arrays currently load synchronously from `mockCurriculum.ts`. | **High** |
| **AI Coach (`AppShell.tsx`)** | Displays `Thinking...` and error bubble, but **no retry button** on failed prompt, **no `AbortController`** on unmount/context switch, and no character limit indicator. | **Medium** |
| **Writing Studio (`WritingStudioView.tsx`)** | No empty/too-short client guard before calling `/api/ai/writing-check`, no retry button inside `checkError`, no `beforeunload` warning for unsaved edits, no autosave failure/retry status. | **High** |
| **Speaking Studio (`SpeakingStudioView.tsx`)** | No microphone permission denied / hardware-missing / browser-unsupported recovery state; no retry button on failed turn submission; no audio upload failure recovery. | **High** |
| **Knowledge Hub (`KnowledgeHubView.tsx`)** | **No empty deck state** (`flashcards.length === 0`) and **no "All due cards reviewed today!" completion state** (currently loops infinitely via modulo `cardIndex % flashcards.length`). | **Medium** |
| **Learning Session (`LearningSessionView.tsx`)** | No retry action on `apiError`, no empty-input guard disabling check cleanly with explanation, no exit confirmation if revision is unsaved. | **Medium** |

---

## 11. Unit, Integration, and E2E Testing Coverage

### 11.1 Current Coverage
- **Unit Tests:** `0` (`vitest` / `jest` not installed)
- **Component / Integration Tests:** `0` (`@testing-library/react` / `msw` not installed)
- **E2E Tests:** `0` (`playwright` / `cypress` not installed)
- **`package.json` `"test"` script:** Missing.

### 11.2 Recommended Production Test Suite

1. **Unit Tests (`Vitest`):**
   - Domain utilities: band formatting/gap calculation, `daysUntilExam` calculation, Reading/Listening grading logic, dynamic highlight offset slicing (`AssessmentFeedbackView`).
   - Validation schemas (`Zod`): essay word-count bounds, band `0.5`-step enforcement, official score parsing.
   - Store / SRS state transitions: flashcard deduplication, SM-2 interval updates, writing `"Test My Fix"` patch application.
2. **Component & API Integration Tests (`Vitest` + `React Testing Library` + `MSW`):**
   - Mock `/api/v1/**` success, `400`, `401`, `429`, and `503` responses across `WritingStudioView`, `SpeakingStudioView`, `LearningSessionView`, and `AppShell` AI Coach.
   - Verify loading spinners, error banners, retry recovery, tab/filter interactions, and `axe-core` (`vitest-axe`) accessibility checks on every screen.
3. **End-to-End Tests (`Playwright`):**
   - Journey 1: Auth → Onboarding (5 steps) → Diagnostic (4 questions) → Today Dashboard (verify real baseline band).
   - Journey 2: Writing Studio edit → Check Draft → Apply Fix → Assessment Feedback (verify dynamic highlights & persisted history).
   - Journey 3: Reading Studio save vocab → Knowledge Hub SRS review → reload browser (verify server persistence).
   - Journey 4: Exam Center timed simulation lifecycle + timer expiration auto-submit.
   - Responsive viewport matrix: `375x812` (mobile drawers) and `1440x900` (desktop 3-zone shell).

---

## 12. Migration Strategy: Existing Frontend & Gemini Endpoints → Java Microservices

Use an incremental **Strangler-Fig + Backend-for-Frontend (BFF)** migration so all 16 UI screens remain functional at every stage without big-bang rewrites.

### Phase 0: Frontend Refactoring & Resilience Foundation (No Backend Change Yet)
1. **Extract API & Type Layer:** Move `AssessmentSnapshot` and studio DTOs into `/src/types/bandup.ts`; replace direct `fetch()` calls and `mockCurriculum.ts` imports in views with `/src/services/*` client modules.
2. **Split State & Adopt TanStack Query:** Keep UI shell state (`sidebarCollapsed`, `coachOpen`) in lightweight Context; manage server resources (`profile`, `lessons`, `flashcards`, `assessments`, `mistakeDna`) via TanStack Query for built-in loading, error, retry, and cache invalidation.
3. **Add Missing Safeguards:** Add top-level `ErrorBoundary`, Zod form/response validation, ARIA fixes (keyboard card buttons, drawer focus trap, `aria-live`), and mobile studio pane toggles.
4. **Stand Up Test Harness:** Add `Vitest`, `RTL`, `MSW`, and `Playwright` baseline smoke tests locking current behavior before backend cutover.

### Phase 1: Auth Gateway & Core Learner Persistence (Java)
1. Deploy **Spring Cloud Gateway** + **Identity/Profile Service** (PostgreSQL + Flyway) with OIDC/JWT (HttpOnly cookie session).
2. Configure Vite dev proxy (`server.proxy` or gateway routing) to forward `/api/v1/**` to Java Gateway while temporarily keeping `/api/ai/*` active during transition.
3. Migrate `localStorage("bandup_profile")`: on first authenticated login, offer one-time migration of existing local profile into `PUT /api/v1/learners/me/onboarding`.

### Phase 2: Migrate Gemini Endpoints to Java AI Orchestration Service
1. Implement Java **AI Orchestration Service** (`google-cloud-vertexai` or official Java GenAI SDK) exposing:
   - `POST /api/v1/ai/coach/threads/{contextKey}/messages`
   - `POST /api/v1/writing/drafts/{id}/evaluate`
   - `POST /api/v1/speaking/sessions/{id}/turns`
   - `POST /api/v1/sessions/{id}/steps/{step}/check`
2. **Zero-Breakage Schema Parity:** Preserve exact field names from `/server.ts` (`estimatedBand`, `taskResponse`, `coherence`, `lexical`, `grammar`, `issues`, `examinerReply`, `strengthTag`, `coachTip`, `passed`, `title`, `feedback`) while adding `assessmentId` and character offsets (`startOffset`, `endOffset`).
3. Add Redis rate limiting, prompt delimiter hardening, token accounting, and strict JSON schema validation; decommission `/server.ts` Gemini routes.

### Phase 3: Studios, Real Media & SRS Backend Cutover
1. **Writing Studio:** Wire debounced autosave (`PUT /api/v1/writing/drafts/{id}`) and revision history snapshots (`v1, v2...`), replacing fake `"Auto-saved"` status.
2. **Speaking & Listening Studios:** Replace static `WAVE_BARS` and `window.speechSynthesis` with `MediaRecorder` WebM/Opus capture, GCS/S3 signed URL uploads, server STT + pronunciation analysis, and real multi-speaker IELTS audio tracks.
3. **Reading, Diagnostic & Knowledge Hub:** Move answer keys and grading exclusively server-side; replace client-side modulo flashcard cycling with server SM-2/FSRS `nextReviewAt` scheduling.

### Phase 4: Event-Driven Analytics & Exam Simulation Engine
1. Emit domain events (`EvaluationCompleted`, `TurnAnalyzed`, `SessionStepPassed`) over Kafka/RabbitMQ from Studio services to **Analytics & Mistake DNA Service** to compute live `MistakeCluster` counts, weekly error trends, `SkillTree` unlocks, and `TodayDashboard` presets.
2. Activate server-timed **Exam Simulation Service** (`FULL` 2h 45m state machine across all 4 sections).
3. Remove `/src/data/mockCurriculum.ts` domain fixtures (keeping only static UI icons/labels) and run full Playwright E2E + contract verification prior to production launch.
