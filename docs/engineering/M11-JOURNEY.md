# M11 · Learning Journey

## M11a · Starting point

The learning profile dashboard adds optional baseline and practiceSamples arrays in adaptive-v1. The first independently scored diagnostic per active skill is scoped to the authenticated learner and exam track. Only current revisions qualify. Skips are visible and excluded from accuracy. Retakes do not replace the original result. Assisted work, transfer checks and provisional results cannot complete this milestone. Missing data leaves the status unknown.

The reviewed diagnostic bank currently covers grammar. Reading and Listening show first independent practice counts separately. Writing and Speaking retain feedback. No four-skill band estimate, calibration or mastery claim follows from these counts.

## M11b · Roadmap

The optional roadmap uses the saved target, daily minutes and local calendar. The last preference update anchors the schedule. Exclude the exam day and elapsed days. With no future booking after today, use recurring seven-day windows for missing or expired dates. On exam day show no remaining phases.

The initial allocation reserves one day for a missing diagnostic. With at least three remaining days, reserve roughly one fifth for timed practice. With at least two study days, reserve a third for checks, or half when the reported score already meets the goal. Round down with a minimum of one reserved day in each eligible case. Allocate the balance to practice. This heuristic only suggests how to spend time. A profile edit can reset the schedule. A missed phase remains accessible. The planner uses the focus skill as a tie-breaker among eligible tasks. Existing content review, independence and active-task rules apply.

## Verification and rollback

Run ./mvnw -o -pl services/learning-profile-service spotless:check test with JDK 21 and isolated Testcontainers. Inspect learner and track isolation, skips, retakes, dates, focus and existing planner behavior. See the FE Learning Journey handoff for Chrome checks. Revert the paired Journey changes to roll back. No database migration, new grant, provider call or new service is required.

## M11c · Daily mission

The optional Plan.mission in adaptive-v1 1.3.0 describes one saved session by owner, local day and duration. The next task is the first active task or the first ready task in planner order. New tasks carry their selection order internally because transaction timestamps can tie. The API omits this internal field. Planned and completed minutes are estimates, excluding skipped and replaced work. Skips have a separate count and never earn credit. The existing assessment gate controls completion. No new endpoint or migration.

## M11d · Adaptive replanning

Accepted assessment projections and preference changes already flag saved plans. A confirmed skip now flags that session in the same transaction and changes the planner input hash. The existing five-second worker selects eligible lessons for the remaining time on the learner’s current local date. It preserves active, completed and skipped work. It excludes their content fingerprints, avoids assigning a second diagnostic while the first is active and reports an empty bank when no lessons fit. Only unstarted assignments may be replaced. Repeating the same skip command does not schedule another refresh. A bank outage retains pending work for retry.

This updates the daily lesson queue. The M11b calendar stays advisory. No plan is created automatically for a fresh day. A manual refresh remains available. Verify with `./mvnw -o -pl services/learning-profile-service spotless:check test` and the browser checks listed in the FE handoff. Roll back the paired commits together. Existing plans and history are retained.

## M11e · Study streaks and achievements

The optional dashboard activity object in adaptive-v1 1.4.0 counts one day per distinct submission date with active assessment evidence across the authenticated learner’s tracks. Assisted assessed practice counts as activity. Drafts, page visits and unassessed drills earn no day. Retain the original study date when present. Legacy rows use the saved timezone. Ignore future dates. Today follows the current learner timezone.

A streak ending yesterday stays current until the end of today. After a missed day the current streak resets and the historical best remains. Recent dates span today and the preceding six calendar days. Compute the best and current run across all distinct dates independently of the 30-row trend. The four journey milestones and historical skill achievements keep their existing evidence rules. No score, grant or mastery mutation occurs.

Run the Learning Profile tests above for cross-account isolation, local midnight, timezone changes, gaps, duplicates and a 40-day streak. Revert the paired commits for rollback. No migration is required.

## M11f · Seven-day activity comparison

The dashboard in adaptive-v1 1.5.0 adds optional `activity.previousStudyDays`. Compare the count of recentDates (today through six days ago) with distinct assessed dates seven through thirteen days ago, inclusive. Both windows use the M11e evidence, owner and calendar rules in one pass. Today is still in progress. No extra query, migration, scoring or planning change is required. This comparison describes participation only.

Check with `./mvnw -o -pl services/learning-profile-service spotless:check test` on JDK 21 with Docker, then `npm run contracts --prefix scripts/browser`. Tests cover duplicates, adjacent windows across New Year, dates outside both windows and the serialized zero count. Reverting the backend removes the comparison and leaves the existing calendar usable.

## M11g · Study day details

The seven-day calendar opens the latest available study day by default. Select another assessed date to inspect its distinct attempts and task skills. The detail uses the existing trend rows ordered by local study date, newest first. Only dates present in both activity and trend are interactive.

Adaptive-v1 1.6.0 adds optional `skillIds` to Trend on the dashboard and mistake history. The existing owner-scoped aggregation collects distinct nonblank context skills from active assessments across tracks. It returns an empty array when no skill is recorded. Attempt counts include guided work. This measures participation and leaves mastery, grading and planning unchanged.

Verify with `./mvnw -o -pl services/learning-profile-service spotless:check test` and `npm run contracts --prefix scripts/browser`. No database migration or new request is needed. Either side can revert independently. Older responses retain counts without skill names.

## M11h · My Progress calendar

Learning Journey and My Progress use the same seven calendar dates ending on the profile's local today. The chart shows distinct assessed attempts per date and opens the latest available detail. Activity markers without a matching trend record carry no numeric count. A gap represents no recorded assessment. Independent mastery rules stay unchanged.

The existing dashboard returns at most 30 study dates. Earlier study days lists the older rows from that response. A dashboard without activity retains the last seven assessed dates and labels them accordingly. No extra request, schema change or backend release is required. Roll back the paired frontend change to restore the previous chart.
