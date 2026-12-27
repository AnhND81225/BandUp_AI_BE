import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { createOnboarding } from "./onboarding.mjs";

const button = (root, name) => root.getByRole("button", { name, exact: true });
const next = (plan) => plan.tasks.find((t) => t.id === plan.mission.nextTaskId);
const pause = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitForProjection(read, ready) {
  for (let i = 0; i < 24; i++) {
    const value = await read();
    if (ready(value)) return value;
    await pause(750);
  }
  throw Error("Timed out waiting for saved learning evidence");
}

function checkPlan(plan, minutes) {
  assert.equal(plan.duration, minutes);
  assert.equal(plan.policyVersion, "adaptive-v1");
  const allocated = plan.tasks
    .filter((t) => t.state !== "SKIPPED")
    .reduce((sum, t) => sum + t.minutes, 0);
  assert.equal(plan.mission.plannedMinutes, allocated);
  assert.ok(allocated <= minutes);
}

async function studyInterval(page, answer) {
  const path = "**/api/v1/profile/study-time";
  const [start] = await Promise.all([
    page.waitForResponse(path),
    answer.check(),
  ]);
  assert.equal(start.status(), 200);
  const { pulseId } = await start.json();
  assert.ok(pulseId);
  const follow = await page.waitForResponse(path, { timeout: 25000 });
  assert.equal(follow.status(), 200);
  assert.deepEqual(follow.request().postDataJSON(), { previous: pulseId });
}

export async function checkAdaptive({
  origin,
  browser,
  login,
  username,
  password,
  admin,
  profile,
  content,
  step,
}) {
  const { capture, setupLesson } = createOnboarding({
    origin,
    profile,
    content,
    step,
    enabled: true,
    directory: "artifacts/adaptive",
  });
  const context = await browser.newContext();
  const { request } = context;
  const base = origin + "/api/v1/profile";
  async function read(path) {
    const res = await request.get(base + path);
    assert.equal(
      res.status(),
      200,
      "GET " + path.split("/")[1] + " HTTP " + res.status(),
    );
    return res.json();
  }
  async function command(path, data, key = randomUUID()) {
    const csrf = await (await request.get(origin + "/api/v1/auth/csrf")).json();
    return request.post(base + path, {
      data,
      headers: { [csrf.headerName]: csrf.token, "Idempotency-Key": key },
    });
  }
  const dashboard = (minutes) => read("/dashboard?minutes=" + minutes);
  const planById = (id) => read("/plans/" + id);
  const progress = (id) => read("/lessons/" + id + "/progress");
  step("Adaptive initial profile");
  const page = await login(context, username, password);
  page.setDefaultTimeout(20000);
  const initial = await profile(context);
  const fresh = await dashboard(5);
  assert.equal(fresh.nextAction.kind, "DIAGNOSTIC");
  assert.equal(fresh.completedTaskCount, 0);
  assert.equal(
    (await request.get(base + "/dashboard?studyDays=8")).status(),
    422,
  );
  assert.equal((await command("/plans", { minutes: 7 })).status(), 422);
  const baseline = await setupLesson(page, context, initial);
  checkPlan(baseline, 5);
  assert.equal(next(baseline).content.reasonCode, "BASELINE_REQUIRED");
  console.log("PASS adaptive onboarding, validation and baseline priority");

  async function exercise(plan, tag, correct, completed) {
    const task = next(plan);
    const taskPath = "/plans/" + plan.id + "/tasks/" + task.id;
    step(tag + " start");
    await button(page, "Start next lesson").click();
    await button(page, "Start independent task").click();
    const answer = page.getByRole("radio", {
      name: correct ? "work" : "works",
      exact: true,
    });
    await answer.waitFor();
    assert.equal(await page.locator("input[type=radio]:checked").count(), 0);
    assert.equal(await button(page, "Send question to AI Coach").count(), 0);
    const active = await planById(plan.id);
    const assigned = next(active);
    assert.equal(assigned.id, task.id);
    assert.equal(assigned.state, "ACTIVE");
    assert.ok(assigned.attemptId);
    assert.equal(assigned.content.versionId, task.content.versionId);
    const advice = (await dashboard(plan.duration)).nextAction;
    assert.equal(advice.kind, "RESUME");
    assert.equal(advice.attemptId, assigned.attemptId);
    if (!completed) {
      const before = await command(taskPath + "/complete", {
        expectedVersion: active.version,
      });
      assert.equal(before.status(), 409);
      assert.equal((await before.json()).code, "MASTERY_EVIDENCE_INSUFFICIENT");
      step("Adaptive study interval");
      await studyInterval(page, answer);
    } else await answer.check();
    step(tag + " draft");
    await button(page, "Save answers").click();
    await page.getByText("Answers saved on server.").waitFor();
    if (!completed) {
      await page.reload();
      await answer.waitFor();
    }
    if (completed === 1) {
      step("Adaptive replan and resume");
      const refresh = await command("/plans", { minutes: plan.duration });
      assert.equal(refresh.status(), 200, "Replan HTTP " + refresh.status());
      const kept = next(await refresh.json());
      assert.equal(kept.id, task.id);
      assert.equal(kept.attemptId, assigned.attemptId);
      await page.goto(origin + "/#today");
      await button(page, "Continue learning").click();
      await button(page, "Resume attempt").click();
      await answer.waitFor();
    }
    assert.ok(await answer.isChecked());
    await capture(page, tag + "-draft");
    step(tag + " result");
    await button(page, "Submit saved answers").click();
    await button(page, "Return to assigned lesson").waitFor({ timeout: 60000 });
    await page
      .getByText(correct ? "All correct" : "Review mistakes", { exact: true })
      .first()
      .waitFor();
    await capture(page, tag + "-result");
    const latest = await waitForProjection(
      () => planById(plan.id),
      (p) => !p.refreshPending,
    );
    assert.equal(next(latest).attemptId, assigned.attemptId);
    step(tag + " verify");
    const [checked] = await Promise.all([
      page.waitForResponse(base + "/plans/" + plan.id),
      button(page, "Return to assigned lesson").click(),
    ]);
    assert.equal(checked.status(), 200);
    assert.equal(next(await checked.json()).attemptId, assigned.attemptId);
    const completion = page.waitForResponse(
      (r) =>
        r.url() === base + taskPath + "/complete" &&
        r.request().method() === "POST",
    );
    await button(page, "Verify task completion").click();
    const res = await completion;
    assert.equal(res.status(), 200, "Completion HTTP " + res.status());
    await page.getByText(/Task completion verified/).waitFor();
    const saved = await progress(task.id);
    assert.equal(saved.state, "COMPLETED");
    assert.equal(saved.attemptId, assigned.attemptId);
    assert.ok(saved.evaluationId && saved.completedAt);
    if (!completed) {
      const req = res.request();
      const replay = await command(
        taskPath + "/complete",
        req.postDataJSON(),
        req.headers()["idempotency-key"],
      );
      assert.equal(replay.status(), 200);
      assert.deepEqual(await progress(task.id), saved);
    }
    assert.equal(
      (await dashboard(plan.duration)).completedTaskCount,
      completed + 1,
    );
    await capture(page, tag + "-verified");
    await button(page, "Back to Learning Journey").click();
    await page.locator(".study-today").waitFor();
    console.log("PASS adaptive " + tag + " saved, assessed and verified");
    return saved;
  }
  const diagnostic = await exercise(baseline, "11-diagnostic", false, 0);
  step("Adaptive gap");
  const measured = await dashboard(5);
  assert.equal(measured.estimatedBandAvailable, false);
  assert.equal(measured.activity.currentDays, 1);
  assert.ok(measured.studyTime.reduce((sum, d) => sum + d.seconds, 0) >= 14);
  assert.ok(measured.mistakes.some((m) => m.skillId === "grammar.agreement"));
  await button(page, "View details").click();
  const stage = page.getByRole("button", { name: /Build your foundation/ });
  await stage.waitFor();
  if ((await stage.getAttribute("aria-expanded")) !== "true")
    await stage.click();
  await capture(page, "12-gap");
  // Keep consecutive practice sessions within the normal gateway write budget.
  await pause(61000);
  step("Adaptive generate");
  const [selected] = await Promise.all([
    page.waitForResponse(base + "/plans/today?minutes=15"),
    button(page, "15 min").click(),
  ]);
  assert.equal(selected.status(), 200);
  const [generated] = await Promise.all([
    page.waitForResponse(
      (r) => r.url() === base + "/plans" && r.request().method() === "POST",
    ),
    page
      .getByRole("button", { name: /^(Create my plan|Refresh plan)$/ })
      .click(),
  ]);
  assert.equal(generated.status(), 200);
  const plan = await generated.json();
  checkPlan(plan, 15);
  assert.equal(next(plan).content.type, "TRANSFER");
  assert.equal(next(plan).content.skillId, "grammar.agreement");
  assert.ok(!plan.tasks.some((t) => t.content.type === "DIAGNOSTIC"));
  assert.equal((await profile(context)).dailyMinutes, 5);
  await button(page, "Start next lesson").waitFor();
  await capture(page, "13-plan");
  const transfer = await exercise(plan, "14-transfer", false, 1);
  step("Adaptive recurring pattern");
  const repeat = await dashboard(15);
  assert.ok(
    repeat.relatedPatterns.some(
      (p) => p.skillId === "grammar.agreement" && p.attemptCount === 2,
    ),
  );
  const follow = await waitForProjection(
    () => planById(plan.id),
    (p) => !p.refreshPending,
  );
  checkPlan(follow, 15);
  assert.equal(next(follow).content.type, "TRANSFER");
  assert.notEqual(next(follow).content.versionId, next(plan).content.versionId);
  await pause(61000);
  await exercise(follow, "15-practice", true, 2);
  step("Adaptive evidence");
  const data = await dashboard(15);
  assert.equal(data.activity.studyDays, 1);
  assert.equal(data.activity.currentDays, 1);
  assert.equal(data.estimatedBandAvailable, false);
  const skill = data.skills.items.find((s) => s.id === "grammar.agreement");
  assert.ok(skill.measurements.some((m) => m.evidenceCount >= 3));
  assert.ok(skill.measurements.every((m) => m.state !== "MASTERED"));
  assert.deepEqual(await progress(diagnostic.taskId), diagnostic);
  assert.deepEqual(await progress(transfer.taskId), transfer);
  const updated = await planById(plan.id);
  checkPlan(updated, 15);
  assert.equal(updated.mission.completedMinutes, 10);
  await capture(page, "16-today");
  step("Adaptive progress");
  await button(page.locator("nav"), "Progress").click();
  const chart = page.getByRole("region", { name: "Active study time" });
  await button(chart, "7 days").waitFor();
  const days = chart.locator(".study-time-days button");
  await days.last().waitFor();
  assert.equal(await days.count(), 7);
  assert.ok(await days.last().locator('[data-peak="true"]').count());
  await capture(page, "17-week");
  await button(chart, "30 days").click();
  await chart.locator(".study-calendar button").first().waitFor();
  assert.equal(await chart.locator(".study-calendar button").count(), 30);
  await capture(page, "18-month");
  await page.getByText("Assessment details", { exact: true }).click();
  await page.getByRole("region", { name: "Assessment activity" }).waitFor();
  await capture(page, "19-evidence");
  await page.goto(origin + "/#mistake-dna");
  await page.locator('[aria-controls="mistake-evidence"]').first().waitFor();
  await capture(page, "20-mistakes");
  console.log(
    "PASS adaptive recurring evidence, independent improvement, streak, active time and progress",
  );
  step("Adaptive ownership");
  const other = await browser.newContext();
  try {
    const email = "adaptive-other@example.invalid";
    await admin("/users", "POST", {
      username: email,
      email,
      enabled: true,
      emailVerified: true,
      firstName: "Other",
      lastName: "Learner",
      credentials: [{ type: "password", temporary: false, value: password }],
    });
    await login(other, email, password);
    for (const path of [
      "/plans/" + plan.id,
      "/lessons/" + transfer.taskId + "/progress",
      "/mistakes/" +
        measured.mistakes.find((m) => m.skillId === "grammar.agreement").id,
    ])
      assert.equal((await other.request.get(base + path)).status(), 404);
    const own = await (await other.request.get(base + "/dashboard")).json();
    assert.equal(own.completedTaskCount, 0);
    assert.equal(own.mistakes.length, 0);
  } finally {
    await other.close();
  }
  console.log("PASS adaptive learner isolation");
}
