import assert from "node:assert/strict";
import { createCapture } from "./onboarding.mjs";

const capture = createCapture(true, "artifacts/skills");
const button = (root, name) => root.getByRole("button", { name, exact: true });
const nav = (page, name) => button(page.locator("nav"), name).click();
const radio = (page, name) => page.getByRole("radio", { name, exact: true });

async function audioCheck(page, version) {
  const audio = page.locator(".listen-track audio").first();
  assert.equal(
    new URL(await audio.evaluate((el) => el.src)).searchParams.get("versionId"),
    version,
  );
  await page.waitForFunction(() => document.querySelector("audio")?.error);
  await button(page, "Play Listening recording").click();
  await page.waitForFunction(
    () => document.querySelector("audio").currentTime > 0,
  );
  await button(page, "Pause Listening recording").click();
  await button(page, "Forward 10 seconds").click();
  assert.ok(
    await audio.evaluate((el) => el.currentTime >= Math.min(10, el.duration)),
  );
  await button(page, "Back 10 seconds").click();
  assert.ok(await audio.evaluate((el) => el.currentTime < 1));
}

async function exercise(page, skill, fixture, step, assisted = false) {
  const listen = skill === "listening";
  const tag = assisted ? "hint" : skill;
  step(tag + " library");
  await nav(page, "Practice");
  await button(page, listen ? "Open Listening" : "Open Reading").click();
  const row = page.locator(".library-row").filter({ hasText: fixture.title });
  await row.waitFor();
  await page.getByLabel("Difficulty", { exact: true }).selectOption("A2");
  await page.getByRole("searchbox").fill(fixture.title);
  const start = button(row, listen ? "Start listening" : "Start passage");
  await start.waitFor();
  if (listen)
    await page.route(
      "**/content/items/*/audio?*",
      (route) => route.abort("failed"),
      { times: 1 },
    );
  await start.click();
  const first = radio(page, listen ? "Nine" : "Saturday");
  const wrong = radio(page, listen ? "Monday" : "West");
  await first.waitFor();
  const id = new URLSearchParams(new URL(page.url()).hash.split("?")[1]).get(
    "attempt",
  );
  assert.match(id, /^[0-9a-f-]{36}$/);
  const path = "/api/v1/practice/attempts/" + id;
  step(tag + " protected content");
  const read = async (endpoint) => {
    const response = await page.request.get(new URL(endpoint, page.url()).href);
    assert.equal(response.status(), 200);
    return response.json();
  };
  const draft = await read(path);
  assert.equal(draft.state, "DRAFT");
  assert.equal(draft.contentVersionId, fixture.version);
  assert.doesNotMatch(
    JSON.stringify(draft.content),
    /"(answer|explanation|transcript|evidence|vocabulary|wave)"\s*:/,
  );
  assert.equal(
    await page.locator(".reading-evidence, .listen-lines").count(),
    0,
  );
  if (listen) {
    step("audio recovery and seek");
    await audioCheck(page, fixture.version);
  }
  step(tag + " save");
  if (assisted) await button(page, "Hint").click();
  await first.check();
  await wrong.check();
  if (!listen && !assisted) {
    await page.context().setOffline(true);
    try {
      await button(page, "Save draft").click();
      await button(page, "Reload saved state").waitFor();
      assert.ok(await wrong.isChecked());
    } finally {
      await page.context().setOffline(false);
    }
  }
  await button(page, "Save draft").click();
  await page.getByText("Answers saved", { exact: true }).waitFor();
  await page.reload();
  await first.waitFor();
  assert.ok((await first.isChecked()) && (await wrong.isChecked()));
  const help = page.getByRole("checkbox", { name: /I used help/ });
  assert.equal(await help.isChecked(), assisted);
  if (assisted) assert.ok(await help.isDisabled());
  if (!listen && !assisted) {
    step("server study interval");
    const pulse = "**/api/v1/profile/study-time";
    const [initial] = await Promise.all([
      page.waitForResponse(pulse),
      page.locator(".studio-paragraph").first().click(),
    ]);
    assert.equal(initial.status(), 200);
    const { pulseId } = await initial.json();
    assert.ok(pulseId);
    // Keep this tab active for the real timer. Never inject elapsed time.
    const followUp = await page.waitForResponse(pulse, { timeout: 25000 });
    assert.equal(followUp.status(), 200);
    assert.deepEqual(followUp.request().postDataJSON(), { previous: pulseId });
    console.log("PASS independent study interval confirmed by server");
  }
  await capture(page, tag + "-draft");
  step(tag + " submit");
  let submits = 0;
  const count = (req) => {
    if (
      req.method() === "POST" &&
      new URL(req.url()).pathname === path + "/submit"
    )
      submits++;
  };
  page.on("request", count);
  page.once("dialog", (d) => d.dismiss());
  await button(page, "Submit answers").click();
  assert.equal(submits, 0);
  page.once("dialog", (d) => d.accept());
  await button(page, "Submit answers").click();
  const result = page.getByText("1 / 3 correct", { exact: true });
  await result.waitFor({ timeout: 50000 });
  step(tag + " grading");
  const assessment = await read("/api/v1/assessments/by-attempt/" + id);
  assert.equal(assessment.attemptId, id);
  const feedback = assessment.feedback;
  const rows = feedback[skill + "Review"];
  assert.deepEqual(
    rows.map((r) => [r.questionId, r.answer, r.answered, r.correct]),
    [
      ["q1", 1, true, true],
      ["q2", 0, false, false],
      ["q3", 1, true, false],
    ],
  );
  assert.ok(await first.isDisabled());
  await button(page, "Review mistakes · 2").click();
  if (listen) {
    step("synced evidence");
    assert.deepEqual(
      feedback.transcript.map((c) => c.text),
      fixture.lines,
    );
    assert.deepEqual(
      rows.map((r) => r.cue),
      [0, 1, 2],
    );
    await button(page, "0.75×").click();
    await button(page, "Replay evidence").nth(1).click();
    await page
      .locator(".listen-lines [aria-current]")
      .filter({ hasText: fixture.lines[1] })
      .waitFor({ timeout: 5000 });
    const audio = page.locator(".listen-track audio").first();
    assert.equal(await audio.evaluate((el) => el.playbackRate), 0.75);
    await page.waitForFunction(() => document.querySelector("audio").paused);
    assert.ok(
      Math.abs(
        (await audio.evaluate((el) => el.currentTime)) -
          fixture.cues[1].endMs / 1000,
      ) < 0.15,
    );
  } else {
    assert.deepEqual(
      rows.map((r) => r.quote),
      fixture.lines,
    );
    await button(page, "Show evidence").nth(1).click();
    assert.equal(await page.locator("mark").innerText(), fixture.lines[1]);
  }
  await capture(page, tag + "-result");
  if (!assisted) {
    step(tag + " Vietnamese review");
    const picker = page.locator(".study-tools select:visible");
    await picker.selectOption("vi");
    await page.getByText("1 / 3 câu đúng", { exact: true }).waitFor();
    await button(page, listen ? "Nghe lại dẫn chứng" : "Xem dẫn chứng")
      .first()
      .waitFor();
    if (listen) await button(page, "Lùi 10 giây").waitFor();
    await capture(page, tag + "-vi");
    await picker.selectOption("en");
    await result.waitFor();
    await page
      .locator('.study-tools .language-picker[aria-busy="false"]')
      .first()
      .waitFor();
  }
  await page.reload();
  await result.waitFor();
  page.off("request", count);
  assert.equal(submits, 1);
  console.log(
    "PASS " +
      tag +
      " exact key, draft recovery, one submission, review and reload",
  );
  return path;
}

export async function checkSkills({
  origin,
  browser,
  login,
  username,
  password,
  admin,
  content,
  step,
}) {
  async function learner(name) {
    const page = await login(await browser.newContext(), name, password);
    await button(page, "English").click();
    await button(page, "Skip setup").click();
    await page.waitForURL("**/#today");
    return page;
  }
  step("skills login");
  const page = await learner(username);
  const reading = await exercise(page, "reading", content.reading, step);
  const listening = await exercise(page, "listening", content.listening, step);
  step("skills progress");
  await nav(page, "Progress");
  await page.getByRole("region", { name: "Active study time" }).waitFor();
  await capture(page, "progress");
  async function dashboard(p, expected) {
    for (let i = 0; i < 10; i++) {
      const res = await p.request.get(origin + "/api/v1/profile/dashboard");
      assert.equal(res.status(), 200);
      const data = await res.json();
      if (data.coverage.length >= expected) return data;
      await new Promise((resolve) => setTimeout(resolve, 1000));
    }
    throw new Error("Timed out waiting for assessment coverage");
  }
  const data = await dashboard(page, 2);
  for (const skill of ["READING", "LISTENING"]) {
    const row = data.coverage.find((r) => r.skill === skill);
    assert.ok(
      row &&
        row.attempts === 1 &&
        row.independent === 1 &&
        row.latestMisses === 1,
      skill + " projection",
    );
  }
  assert.ok(
    data.studyTime.reduce((sum, day) => sum + day.seconds, 0) >= 14,
    "study time",
  );
  assert.ok(data.activity.studyDays >= 1);
  assert.equal(
    data.completedTaskCount,
    0,
    "Standalone practice must not complete assigned lessons",
  );
  assert.notEqual(
    await page.locator(".analytics-total strong").innerText(),
    "0 min",
  );
  step("Mistake DNA");
  const mistakes = await (
    await page.request.get(origin + "/api/v1/profile/mistakes")
  ).json();
  for (const skill of ["reading", "listening"])
    assert.ok(
      mistakes.items.some((m) => m.skillId === skill),
      skill + " mistakes",
    );
  await page.goto(origin + "/#mistake-dna");
  await page.locator('[aria-controls="mistake-evidence"]').nth(1).waitFor();
  await capture(page, "mistakes");
  await nav(page, "Today");
  await page.locator(".study-today").waitFor();
  await capture(page, "journey");
  console.log(
    "PASS independent coverage, missed answers, study time and mistakes",
  );
  step("skills isolation");
  const email = "skills-second@example.invalid";
  await admin("/users", "POST", {
    username: email,
    email,
    emailVerified: true,
    enabled: true,
    firstName: "Other",
    lastName: "Learner",
    credentials: [{ type: "password", temporary: false, value: password }],
  });
  const other = await learner(email);
  for (const path of [reading, listening]) {
    const denied = await other.request.get(origin + path);
    assert.ok([403, 404].includes(denied.status()));
  }
  await exercise(other, "reading", content.reading, step, true);
  const row = (await dashboard(other, 1)).coverage.find(
    (r) => r.skill === "READING",
  );
  assert.ok(row && row.attempts === 1 && row.independent === 0);
  console.log(
    "PASS learner isolation and assisted attempt excluded from independent evidence",
  );
}
