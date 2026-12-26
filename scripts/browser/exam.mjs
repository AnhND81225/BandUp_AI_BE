import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { createCapture } from "./onboarding.mjs";

const capture = createCapture(true, "artifacts/exams");
const button = (root, name) => root.getByRole("button", { name, exact: true });
const radio = (page, name) => page.getByRole("radio", { name, exact: true });
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function command(
  request,
  origin,
  path,
  method,
  data,
  key = randomUUID(),
) {
  const csrf = await (await request.get(origin + "/api/v1/auth/csrf")).json();
  return request.fetch(origin + "/api/v1/practice/exams" + path, {
    method,
    data,
    headers: { [csrf.headerName]: csrf.token, "Idempotency-Key": key },
  });
}

async function choose(page, name) {
  const response = page.waitForResponse(
    (r) =>
      r.request().method() === "PATCH" && r.url().includes("/practice/exams/"),
  );
  await radio(page, name).check();
  const res = await response;
  assert.equal(res.status(), 200);
  await page.getByText(/\d \/ 3 saved/).waitFor();
}

async function confirm(page, name, accept = true) {
  page.once("dialog", (d) => (accept ? d.accept() : d.dismiss()));
  await button(page, name).click();
}

async function scores(page, expected) {
  for (let i = 0; i < 20; i++) {
    if (await page.getByText(expected, { exact: true }).isVisible()) return;
    await sleep(1000);
    const refresh = button(page, "Refresh exam results");
    if (await refresh.isVisible()) await refresh.click();
  }
  throw Error("Expected objective results did not arrive");
}

export async function checkExams({
  browser,
  context,
  page,
  origin,
  content,
  admin,
  login,
  password,
  lines,
  step,
}) {
  page.setDefaultTimeout(15000);
  const api = origin + "/api/v1/practice/exams";
  const read = async (path) => {
    const res = await context.request.get(api + path);
    assert.equal(res.status(), 200);
    return res.json();
  };
  const start = async (fixture, full) => {
    const card = page.locator("article").filter({ hasText: fixture.title });
    await card.waitFor();
    if (full) {
      await capture(page, "01-catalog");
      await button(page, "Listening + Reading").click();
      await page
        .locator("article")
        .filter({ hasText: content.short.title })
        .waitFor();
      assert.equal(await card.count(), 0);
      await button(page, "Full test").click();
      await card.waitFor();
      await button(card, "Start exam").click();
      await button(page, "Cancel").click();
      assert.equal((await read("")).length, 0);
    }
    await button(card, "Start exam").click();
    await button(page, "Start timer").waitFor();
    if (full) await capture(page, "02-confirm");
    const started = page.waitForResponse(
      (r) => r.url() === api && r.request().method() === "POST",
    );
    await button(page, "Start timer").click();
    const res = await started;
    assert.equal(res.status(), 200);
    const exam = await res.json();
    assert.equal(exam.blueprintId, fixture.id);
    assert.equal(exam.sectionCount, full ? 4 : 2);
    await radio(page, "Nine").waitFor();
    return exam;
  };
  step("Exam catalog");
  await button(page.locator("nav"), "Mock Tests").click();
  const exam = await start(content.full, true);
  const path = "/" + exam.id;
  const forbiddenCalls = [];
  page.on("request", (req) => {
    if (
      req.method() === "POST" &&
      /\/api\/v1\/ai\//.test(new URL(req.url()).pathname)
    )
      forbiddenCalls.push("provider request");
  });
  step("Exam listening");
  const timer = page.getByRole("timer");
  const initial = await timer.innerText();
  await page.waitForFunction(
    (t) => document.querySelector("[role=timer]").innerText !== t,
    initial,
  );
  const active = await read(path);
  assert.equal(active.section.position, 1);
  assert.ok(!active.results && !active.section.content.transcript);
  assert.ok(
    active.section.content.questions.every(
      (q) => !("answer" in q) && !("explanation" in q),
    ),
  );
  assert.equal(
    await page
      .getByRole("button", { name: /AI Coach|Hint|Transcript/ })
      .count(),
    0,
  );
  await button(page, "Play Listening recording").click();
  await page.waitForFunction(
    () => document.querySelector("audio")?.currentTime > 0,
  );
  await button(page, "Pause Listening recording").click();
  await choose(page, "Nine");
  await capture(page, "03-listening");
  step("Exam recovery");
  await context.setOffline(true);
  try {
    await radio(page, "Reception").check();
    await button(page, "Reload saved exam").waitFor();
    assert.ok(await button(page, "Submit Listening").isDisabled());
    await capture(page, "04-offline");
  } finally {
    await context.setOffline(false);
  }
  assert.deepEqual((await read(path)).section.answers, { q1: 1 });
  const restored = page.waitForResponse(
    (r) => r.url() === api + path && r.request().method() === "GET",
  );
  await button(page, "Reload saved exam").click();
  assert.equal((await restored).status(), 200);
  await page.getByText("1 / 3 saved", { exact: true }).waitFor();
  await radio(page, "Nine").waitFor();
  assert.ok(await radio(page, "Nine").isChecked());
  assert.ok(!(await radio(page, "Reception").isChecked()));
  await button(page, "Dismiss connection notice").click();
  await confirm(page, "Exam Center");
  await button(page, "Resume exam").waitFor();
  await capture(page, "05-resume");
  await button(page, "Resume exam").click();
  await radio(page, "Nine").waitFor();
  assert.ok(await radio(page, "Nine").isChecked());
  assert.equal((await read(path)).expiresAt, exam.expiresAt);
  const stale = { answers: { q1: 0 }, expectedRevision: 0 };
  assert.equal(
    (
      await command(
        context.request,
        origin,
        path + "/sections/1",
        "PATCH",
        stale,
      )
    ).status(),
    409,
  );
  assert.equal(
    (
      await command(context.request, origin, "", "POST", {
        blueprintId: content.short.id,
        track: "Academic",
      })
    ).status(),
    409,
  );
  await choose(page, "Reception");
  await choose(page, "Thursday");
  await confirm(page, "Submit Listening", false);
  assert.equal((await read(path)).section.position, 1);
  await confirm(page, "Submit Listening");
  await radio(page, "Saturday").waitFor();
  assert.equal(
    (
      await command(
        context.request,
        origin,
        path + "/sections/1",
        "PATCH",
        stale,
      )
    ).status(),
    409,
  );
  console.log(
    "PASS exam recovery, independent controls, revision conflicts and section locks",
  );
  step("Exam reading");
  await choose(page, "Saturday");
  // One wrong answer and one skip must produce just one measured miss.
  await choose(page, "West");
  await capture(page, "06-reading");
  await confirm(page, "Submit Reading");
  step("Exam writing");
  const essay = page.getByLabel("Your essay");
  const text =
    "Better bus services would give people who cannot drive a reliable way to reach work.";
  // Hold the first acknowledgement while the learner types the next sentence.
  let release;
  const gate = new Promise((resolve) => {
    release = resolve;
  });
  const essayUrl = api + path + "/sections/3";
  await page.route(
    essayUrl,
    async (route) => {
      const response = await route.fetch();
      await gate;
      await route.fulfill({ response });
    },
    { times: 1 },
  );
  const firstSave = page.waitForRequest(essayUrl);
  await essay.fill("Better bus services");
  await firstSave;
  try {
    assert.ok(await button(page, "Submit Writing").isDisabled());
    await essay.fill(text);
  } finally {
    release();
  }
  const second = await page.waitForResponse(
    (r) => r.url() === essayUrl && r.request().postDataJSON().writing === text,
  );
  assert.equal(second.status(), 200);
  assert.equal((await second.json()).section.revision, 2);
  await page.getByText(/No unsaved edits/).waitFor();
  await page.getByText("Response saved", { exact: true }).waitFor();
  await page.reload();
  await essay.waitFor();
  assert.equal(await essay.inputValue(), text);
  await capture(page, "07-writing");
  await confirm(page, "Submit Writing");
  step("Exam speaking");
  const record = button(page, "Record response");
  await record.waitFor();
  assert.ok(await record.isDisabled());
  await context.grantPermissions(["microphone"], { origin });
  await page.getByRole("checkbox").check();
  await record.click();
  await button(page, "Stop and save recording").waitFor();
  await sleep(1800);
  await capture(page, "08-speaking");
  await button(page, "Stop and save recording").click();
  await button(page, "Finish exam").waitFor();
  assert.ok((await read(path)).section.answers.mediaId);
  await capture(page, "09-recorded");
  step("Exam submission");
  const submitted = page.waitForRequest((r) =>
    r.url().endsWith(path + "/sections/4/submit"),
  );
  await confirm(page, "Finish exam");
  const req = await submitted;
  await page.getByRole("heading", { name: "Exam submitted" }).waitFor();
  const final = await read(path);
  assert.equal(final.state, "SUBMITTED");
  assert.deepEqual(
    final.results.map((r) => r.answered),
    [3, 2, 1, 1],
  );
  assert.equal(forbiddenCalls.length, 0);
  const replay = await command(
    context.request,
    origin,
    path + "/sections/4/submit",
    "POST",
    req.postDataJSON(),
    req.headers()["idempotency-key"],
  );
  assert.equal(replay.status(), 200);
  assert.deepEqual((await replay.json()).results, final.results);
  await scores(page, "3 / 6 correct in Reading and Listening");
  assert.equal(await page.getByText(/Submitted · unscored/).count(), 2);
  await page.getByText("1 skipped", { exact: true }).waitFor();
  await page
    .getByRole("heading", { name: "Listening · 2 / 3 correct" })
    .waitFor();
  await page
    .getByRole("heading", { name: "Reading · 1 / 3 correct" })
    .waitFor();
  await capture(page, "10-results");
  console.log(
    "PASS exam Writing autosave, consent, recorded response, idempotent submission and scores",
  );
  step("Exam history");
  await button(page, "Exam Center").click();
  await button(page, "Exam results").waitFor();
  await capture(page, "11-history");
  await button(page, "Exam results").click();
  await scores(page, "3 / 6 correct in Reading and Listening");
  await button(page, "Review Reading").click();
  await page
    .locator(".reading-evidence")
    .filter({ hasText: "Skipped" })
    .first()
    .waitFor();
  await capture(page, "12-review");
  await projections(page, origin, step);
  step("Exam isolation");
  const other = await browser.newContext();
  try {
    const email = "exam-other@example.invalid";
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
    assert.equal((await other.request.get(api + path)).status(), 404);
    assert.equal(
      (
        await command(
          other.request,
          origin,
          path + "/sections/1",
          "PATCH",
          stale,
        )
      ).status(),
      404,
    );
    assert.equal((await (await other.request.get(api)).json()).length, 0);
  } finally {
    await other.close();
  }
  console.log("PASS exam ownership and history isolation");
  // Separate two accelerated sessions without changing Gateway admission limits.
  step("Exam request budget");
  await sleep(61000);
  step("Exam expiry");
  await page.goto(origin + "/#exam-center");
  const short = await start(content.short, false);
  await choose(page, "Nine");
  console.log("READY exam deadline " + short.id);
  assert.equal((await lines.next()).value, "continue");
  await page.reload();
  await timer.waitFor();
  await page
    .getByRole("heading", { name: "Time up" })
    .waitFor({ timeout: 25000 });
  const expired = await read("/" + short.id);
  assert.equal(expired.state, "EXPIRED");
  assert.deepEqual(
    expired.results.map((r) => r.answered),
    [1, 0],
  );
  const late = await command(
    context.request,
    origin,
    "/" + short.id + "/sections/1",
    "PATCH",
    { ...stale, expectedRevision: 1 },
  );
  assert.equal(late.status(), 409, "Late answer HTTP " + late.status());
  assert.equal((await late.json()).code, "EXAM_DEADLINE_EXPIRED");
  assert.deepEqual((await read("/" + short.id)).results, expired.results);
  await scores(page, "1 / 6 correct overall");
  await capture(page, "15-expired");
  console.log(
    "PASS exam ownership, server expiry, saved answers and late write rejection",
  );
}

async function projections(page, origin, step) {
  step("Exam progress");
  const get = async (path) =>
    (await page.request.get(origin + "/api/v1/profile/" + path)).json();
  for (let i = 0; i < 20; i++) {
    if ((await get("dashboard")).coverage.length >= 2) break;
    await sleep(1000);
  }
  const data = await get("dashboard");
  const mistakes = await get("mistakes");
  for (const skill of ["listening", "reading"]) {
    const row = data.coverage.find((r) => r.skill === skill.toUpperCase());
    assert.equal(row?.attempts, 1);
    assert.equal(row.independent, 1);
    assert.equal(row.latestMisses, 1);
    assert.ok(mistakes.items.some((m) => m.skillId === skill));
  }
  await button(page.locator("nav"), "Progress").click();
  await page.getByRole("region", { name: "Active study time" }).waitFor();
  await capture(page, "13-progress");
  await page.goto(origin + "/#mistake-dna");
  await page.locator('[aria-controls="mistake-evidence"]').nth(1).waitFor();
  await capture(page, "14-mistakes");
  console.log("PASS exam results projected once to Progress and Mistake DNA");
}
