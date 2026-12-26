import { firstWriting } from "./first-writing.mjs";
import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";

export function createOnboarding({
  origin,
  profile,
  content,
  enabled,
  step,
  directory = "artifacts/auth-onboarding",
}) {
  let lesson;
  const capture = createCapture(enabled, directory);
  const writing = firstWriting({ content, capture, step });
  const button = (page, name) =>
    page.getByRole("button", { name, exact: true });
  async function setupLesson(page, context, initial) {
    step("language selection");
    await page.waitForURL("**/#onboarding");
    await button(page, "English").waitFor();
    await capture(page, "06-language");
    await button(page, "English").click();
    step("skip and resume setup");
    await button(page, "Skip setup").click();
    await page.waitForURL("**/#today");
    await page.reload();
    await button(page, "Continue setup").waitFor();
    assert.equal((await profile(context)).onboardingStatus, "INCOMPLETE");
    await capture(page, "06b-skipped");
    await button(page, "Continue setup").click();
    step("goal");
    await page.getByLabel("Your name").fill("Alex");
    await page.getByLabel("Target band").selectOption({ label: "Band 7.5" });
    await capture(page, "07-goal");
    await button(page, "Next Step").click();
    await button(page, "Not booked yet").click();
    await capture(page, "08-date");
    await button(page, "Next Step").click();
    await button(page, "5 min").click();
    await capture(page, "09-time");
    await button(page, "Prepare my lesson").click();
    await page.waitForURL("**/#today");
    const user = await profile(context);
    assert.equal(user.ownerId, initial.ownerId);
    assert.equal(user.onboardingStatus, "COMPLETED");
    assert.equal(user.targetBand, 7.5);
    assert.equal(user.dailyMinutes, 5);
    assert.equal(user.preferredLanguage, "en");
    step("first lesson");
    await page.reload();
    await button(page, "Start next lesson").waitFor();
    const plan = await context.request.get(
      origin + "/api/v1/profile/plans/today?minutes=5",
    );
    assert.equal(plan.status(), 200);
    const current = await plan.json();
    lesson = current.tasks.find(
      (task) => task.id === current.mission.nextTaskId,
    );
    assert.equal(lesson.content.type, "DIAGNOSTIC");
    assert.equal(lesson.state, "READY");
    await capture(page, "10-today");
    return current;
  }
  async function firstLesson(page, context, initial) {
    await setupLesson(page, context, initial);
    await button(page, "Start next lesson").click();
    await button(page, "Start independent task").click();
    const answer = page.getByRole("radio", { name: "work", exact: true });
    await answer.check();
    await button(page, "Save answers").click();
    await page.getByText("Answers saved on server.").waitFor();
    await page.reload();
    await answer.waitFor();
    assert.ok(await answer.isChecked());
    await capture(page, "11a-diagnostic");
    await button(page, "Submit saved answers").click();
    step("diagnostic result");
    await button(page, "Return to assigned lesson").waitFor({ timeout: 60000 });
    await page.getByText("All correct", { exact: true }).waitFor();
    await capture(page, "11b-result");
    await button(page, "Return to assigned lesson").click();
    await button(page, "Verify task completion").click();
    await page.getByText(/Task completion verified/).waitFor();
    await capture(page, "11c-complete");
    await button(page, "Back to Learning Journey").click();
    await page.locator(".study-today").waitFor();
    await writing.draft(page);
    console.log(
      "PASS registration and verification → onboarding → saved diagnostic → completed lesson",
    );
  }
  async function returningLearner(page, context, registered, admin, id) {
    step("return after password reset");
    await page.locator(".study-today").waitFor();
    const user = await profile(context);
    assert.equal(user.ownerId, registered.ownerId);
    assert.equal(user.onboardingStatus, "COMPLETED");
    assert.equal(user.dailyMinutes, 5);
    assert.equal(user.targetBand, 7.5);
    assert.equal(
      (
        await context.request.get(origin + "/api/v1/admin/me/permissions")
      ).status(),
      403,
    );
    const saved = await context.request.get(
      origin + "/api/v1/profile/lessons/" + lesson.id + "/progress",
    );
    assert.equal(saved.status(), 200);
    const evidence = await saved.json();
    assert.equal(evidence.state, "COMPLETED");
    assert.ok(evidence.evaluationId && evidence.completedAt);
    await capture(page, "14-return");
    await writing.resume(page);
    step("session revoked");
    await page.goto(origin + "/#settings");
    await page.locator("#set-name").waitFor();
    await admin("/users/" + id + "/logout", "POST");
    await page.reload();
    await button(page, "Sign in").waitFor();
    assert.equal(await page.locator("#set-name").count(), 0);
    assert.equal(
      (await context.request.get(origin + "/api/v1/profile/me")).status(),
      401,
    );
    await capture(page, "15-session-ended");
    console.log(
      "PASS password reset → same learner and goals → admin denied → session revoked",
    );
  }
  return { capture, setupLesson, firstLesson, returningLearner };
}

export function createCapture(enabled, dir) {
  return async function capture(page, name) {
    if (!enabled) return;

    await mkdir(dir, { recursive: true });
    await page.evaluate(() => document.fonts.ready);
    const desktop = page.viewportSize();
    for (const size of [desktop, { width: 390, height: 844 }]) {
      await page.setViewportSize(size);
      await page.evaluate(() =>
        window.scrollTo({ top: 0, behavior: "instant" }),
      );
      await page.evaluate(
        () =>
          new Promise((done) =>
            requestAnimationFrame(() => requestAnimationFrame(done)),
          ),
      );
      assert.ok(
        await page.evaluate(
          () => document.documentElement.scrollWidth <= innerWidth + 1,
        ),
        name + " overflow at " + size.width,
      );
      await page.screenshot({
        path: dir + "/" + name + (size === desktop ? "" : "-mobile") + ".png",
        fullPage: true,
        animations: "disabled",
      });
    }
    await page.setViewportSize(desktop);
    console.log("PASS reached " + name);
  };
}
