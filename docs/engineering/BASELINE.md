# M0 verified source baseline

Frontend: AnhND81225/BandUp_AI_FE, commit `494f16c3376daa949ee7f148e36067460782295a`.

Static inspection confirms React + TypeScript + Vite, Express server, four unauthenticated Gemini endpoints, context-owned assessment and coach history, localStorage profile and versioned local drafts. Actual source now includes 18 hash routes: the original 16 plus `writing-task1` and `admin`. Admin is a local-state demonstration, including role selection, jobs, budgets, quotas and errors; none is a trusted server authorization or billing policy. Writing accepts taskType 1/2 and Task 1 includes a transport data table. Draft labels already describe local device saving, which supersedes the older audit's fake-autosave finding.

Dependency baseline: `bun install --frozen-lockfile --ignore-scripts` failed because installed Bun 1.3.14 does not read lockfile v2. `npm install --ignore-scripts --package-lock=false` failed because the direct esbuild ^0.25 dependency conflicts with Vite 8.4's optional peer requirement. No direct esbuild imports exist; removing that unused direct dependency permits npm installation. The paired FE branch records npm package-lock.json for reproducibility; bun.lock remains historical until explicitly removed.

After that minimal correction: `npm run lint`, `npm run build`, and `npm run test:admin` passed (7 tests). API adapter tests additionally pass (2 tests). Vite emits an existing future-native-config warning about __dirname; build succeeds. No Gemini/OpenAI/Deepgram request was made. Browser/runtime identity acceptance is recorded separately when performed.

The source route matrix in FRONTEND-INTEGRATION remains the starting map. Add `writing-task1` to M3 content, M4 practice, M5 rubric/scoring and M8 integration; add `admin` to M5 operations plus M9 hardening. Admin identity must come from authenticated server policy. Model/provider selections in demonstration data are not policy. Legacy field shapes captured from source are in contracts/fixtures/legacy-source-shapes.json, explicitly not live response evidence.

Current implemented executable contract: contracts/openapi/profile-v1.json. M3–M10 contracts remain drafts in canonical specs until their service implementation. Content, rubric calibration, audio rights, VPS/DNS/SMTP/backup and runtime provider access require actual evidence; never mark them complete from documents.
