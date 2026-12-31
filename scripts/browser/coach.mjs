import { checkAnswer, coachWaitMs, diagnoseWait } from "./coach-answer.mjs";
import { multiTurn } from "./coach-quality.mjs";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createCapture } from "./onboarding.mjs";
import { firstWriting } from "./first-writing.mjs";

const button = (page, name) => page.getByRole("button", { name, exact: true });

const fixture = JSON.parse(
  await readFile(
    new URL("../fixtures/coach-writing.json", import.meta.url),
    "utf8",
  ),
);

async function captureConversation(page, name, evidence, directory) {
  const desktop = page.viewportSize();
  for (const mobile of [false, true]) {
    if (mobile) {
      await page.setViewportSize({ width: 390, height: 844 });
      await button(page, "AI Coach").click();
    }
    const log = page.getByRole("log");
    const target = evidence
      ? log.locator("blockquote").first()
      : log.getByText(/verify the sources for this reply/).last();
    if (evidence)
      await log
        .getByText(/^Sources \(\d+\)$/)
        .last()
        .click();
    await target.waitFor();
    await target.scrollIntoViewIfNeeded();
    assert.ok(await log.evaluate((el) => el.scrollWidth <= el.clientWidth + 1));
    await page.screenshot({
      path: directory + "/" + name + (mobile ? "-mobile" : "") + ".png",
      animations: "disabled",
    });
    if (mobile) {
      await page.keyboard.press("Escape");
      await page.setViewportSize(desktop);
    }
  }
}

export async function checkCoach({
  extended = false,
  quality = false,
  live = false,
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
  const directory = extended
    ? live
      ? "artifacts/coach-live-80"
      : "artifacts/coach-quality-80"
    : quality
      ? live
        ? "artifacts/coach-live-30"
        : "artifacts/coach-quality"
      : live
        ? "artifacts/coach-live"
        : "artifacts/coach";
  const capture = createCapture(true, directory);
  let sends = 0;
  page.on("request", (req) => {
    if (
      req.method() === "POST" &&
      /\/coach\/threads\/[^/]+\/messages$/.test(req.url())
    )
      sends++;
  });
  step("Coach before practice");
  await page.goto(origin + "/#ai-studio");
  await button(page, "Show AI Coach").click();
  await page.getByRole("link", { name: "Choose a writing task" }).waitFor();
  assert.equal(await page.locator("#coach-question").count(), 0);
  await button(page, "Collapse AI Coach panel").click();
  console.log("PASS Coach before draft");
  const excerpt = fixture.question.match(/'([^']+)'/)?.[1];
  assert.ok(excerpt && fixture.draft.split(excerpt).length === 2);
  await firstWriting({
    content,
    capture,
    step,
    retryLibraryRead: true,
    essay: fixture.draft,
  }).draft(page);
  assert.equal(await page.locator("#essay-editor").inputValue(), fixture.draft);
  step("Coach guided question");
  await page.goto(origin + "/#ai-studio");
  await button(page, "Show AI Coach").click();
  const input = page.locator("#coach-question");
  await input.fill(fixture.question);
  await button(page, "Expand AI Coach").click();
  assert.equal(await input.inputValue(), fixture.question);
  const start = performance.now();
  const [res] = await Promise.all([
    page.waitForResponse(
      (r) => r.request().method() === "POST" && r.url().endsWith("/messages"),
    ),
    button(page, "Send question to AI Coach").click(),
  ]);
  assert.equal(res.status(), 202);
  const job = await res.json();
  const threadUrl = res.url().replace(/\/messages$/, "");
  const log = page.getByRole("log");
  step("Coach grounded answer");
  const sources = log.getByText(/^Sources \(\d+\)$/);
  const review = log.getByText(/The reply needs review/);
  try {
    await sources.or(review).first().waitFor({ timeout: coachWaitMs });
  } catch {
    console.log("FAIL Coach " + (await diagnoseWait(page, origin, job.id)));
    throw Error("Coach first reply unavailable");
  }
  if (await review.isVisible()) {
    console.log("FAIL Coach " + (await diagnoseWait(page, origin, job.id)));
    await page.screenshot({ path: directory + "/coach-review.png" });
    throw Error("Coach reply requires review");
  }
  if (!live) await log.getByText("Simulated reply").waitFor();
  await sources.click();
  await log.locator("blockquote").first().waitFor();
  const read = async (url) => {
    const result = await context.request.get(url);
    if (quality && !result.ok())
      console.log("FAIL Coach read HTTP " + result.status());
    assert.equal(result.status(), 200);
    return result.json();
  };
  const saved = await read(threadUrl);
  const reply = saved.messages.at(-1);
  assert.equal(saved.messages.at(-2).text, fixture.question);
  assert.equal(reply.jobId, job.id);
  assert.equal(reply.groundingStatus, "GROUNDED");
  assert.equal(reply.providerMode, live ? "OPENAI" : "SIMULATED");
  const proof = (await read(origin + "/api/v1/ai/jobs/" + job.id)).result;
  assert.equal(proof.providerMode, reply.providerMode);
  assert.equal(proof.groundingStatus, "GROUNDED");
  assert.equal(proof.promptVersion, "grounded-coach-v6.0");
  assert.equal(reply.text, proof.reply);
  assert.deepEqual(reply.citations, proof.citations);
  assert.ok(reply.citations.length);
  assert.deepEqual(
    await log.locator("blockquote").allTextContents(),
    reply.citations.map((c) => c.quote),
  );
  for (const citation of reply.citations) {
    assert.equal(citation.documentVersionId, content.coachVersionId);
    assert.ok(
      citation.chunkId && citation.quote.trim().split(/\s+/).length >= 3,
    );
    assert.ok(fixture.source.includes(citation.quote));
  }
  if (!live) assert.equal(reply.citations[0].quote, "Many requires a plural count noun.");
  if (live) {
    const checks = checkAnswer(reply.text, fixture.answer);
    console.log("PASS Coach answer " + checks.verdict);
    console.log("Coach checks " + JSON.stringify(checks));
  }

  const firstMs = Math.round(performance.now() - start);
  step("Coach restored conversation");
  await page.reload();
  await button(page, "Show AI Coach").click();
  await log.getByText(reply.text, { exact: true }).waitFor();
  await captureConversation(page, "coach-evidence", true, directory);
  const lastQuestion = quality
    ? await multiTurn({
        firstMs,
        live,
        firstReply: reply,
        page,
        input,
        log,
        read,
        threadUrl,
        origin,
        fixture,
        content,
        directory,
      })
    : fixture.question;
  step("Coach other learner");
  const email = "coach-peer@example.invalid";
  await admin("/users", "POST", {
    username: email,
    email,
    enabled: true,
    emailVerified: true,
    firstName: "Coach",
    lastName: "Peer",
    credentials: [{ type: "password", temporary: false, value: password }],
  });
  const peer = await browser.newContext();
  await login(peer, email, password);
  assert.equal((await peer.request.get(threadUrl)).status(), 404);
  await peer.close();
  step("Coach source withdrawal");
  console.log("READY revoke coach source");
  assert.equal((await lines.next()).value, "revoked");
  await button(page, "Refresh saved conversation").click();
  await log
    .getByText(/verify the sources for this reply/)
    .last()
    .waitFor();
  await log.getByText(lastQuestion, { exact: true }).waitFor();
  assert.equal(await log.getByText(reply.text, { exact: true }).count(), 0);
  assert.equal(await log.locator("blockquote").first().count(), 0);
  const history = (await read(threadUrl)).messages;
  const withdrawn = history.filter((m) => m.role === "ASSISTANT");
  assert.equal(withdrawn.length, quality ? 20 : 1);
  assert.ok(
    withdrawn.every(
      (m) =>
        m.groundingStatus === "UNAVAILABLE" &&
        !m.citations &&
        m.text !== reply.text,
    ),
  );
  const hidden = history.at(-1);
  assert.equal(hidden.groundingStatus, "UNAVAILABLE");
  assert.equal(hidden.citations, undefined);
  assert.notEqual(hidden.text, reply.text);
  assert.equal(sends, quality ? 30 : 1);
  await captureConversation(page, "coach-withdrawn", false, directory);
  assert.equal(sends, quality ? 30 : 1);
  if (extended) {
    const { topics } = await import("./coach-topics.mjs");
    await topics({ page, context, origin, lines, live, directory, read, step });
    assert.equal(sends, 80);
  }
  console.log(
    quality
      ? "PASS Coach quality complete"
      : "PASS Coach single send, saved evidence, peer isolation and revoked source",
  );
}
