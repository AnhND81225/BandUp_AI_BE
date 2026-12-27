import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createCapture } from "./onboarding.mjs";
import { firstWriting } from "./first-writing.mjs";

const button = (page, name) => page.getByRole("button", { name, exact: true });
const capture = createCapture(true, "artifacts/coach");
const fixture = JSON.parse(
  await readFile(
    new URL("../fixtures/coach-writing.json", import.meta.url),
    "utf8",
  ),
);

async function captureConversation(page, name, evidence) {
  const desktop = page.viewportSize();
  for (const mobile of [false, true]) {
    if (mobile) {
      await page.setViewportSize({ width: 390, height: 844 });
      await button(page, "AI Coach").click();
    }
    const log = page.getByRole("log");
    const target = evidence
      ? log.locator("blockquote")
      : log.getByText(/verify the sources for this reply/);
    if (evidence) await log.getByText("Sources (1)").click();
    await target.waitFor();
    await target.scrollIntoViewIfNeeded();
    assert.ok(await log.evaluate((el) => el.scrollWidth <= el.clientWidth + 1));
    await page.screenshot({
      path: "artifacts/coach/" + name + (mobile ? "-mobile" : "") + ".png",
      animations: "disabled",
    });
    if (mobile) {
      await page.keyboard.press("Escape");
      await page.setViewportSize(desktop);
    }
  }
}

export async function checkCoach({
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
  await firstWriting({ content, capture, step }).draft(page);
  step("Coach guided question");
  await page.goto(origin + "/#ai-studio");
  await button(page, "Show AI Coach").click();
  const input = page.locator("#coach-question");
  await input.fill(fixture.question);
  await button(page, "Expand AI Coach").click();
  assert.equal(await input.inputValue(), fixture.question);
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
  await log.getByText("Simulated reply").waitFor();
  await log.getByText("Sources (1)").click();
  await log.getByText(fixture.source, { exact: true }).waitFor();
  const read = async (url) => {
    const result = await context.request.get(url);
    assert.equal(result.status(), 200);
    return result.json();
  };
  const saved = await read(threadUrl);
  const reply = saved.messages.at(-1);
  assert.equal(saved.messages.at(-2).text, fixture.question);
  assert.equal(reply.jobId, job.id);
  assert.equal(reply.groundingStatus, "GROUNDED");
  assert.equal(reply.providerMode, "SIMULATED");
  assert.equal(reply.citations[0].documentVersionId, content.coachVersionId);
  assert.equal(reply.citations[0].quote, fixture.source);
  assert.deepEqual(
    reply.citations,
    (await read(origin + "/api/v1/ai/jobs/" + job.id)).result.citations,
  );

  step("Coach restored conversation");
  await page.reload();
  await button(page, "Show AI Coach").click();
  await log.getByText(reply.text, { exact: true }).waitFor();
  await captureConversation(page, "coach-evidence", true);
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
  await log.getByText(/verify the sources for this reply/).waitFor();
  await log.getByText(fixture.question, { exact: true }).waitFor();
  assert.equal(await log.getByText(reply.text, { exact: true }).count(), 0);
  assert.equal(await log.locator("blockquote").count(), 0);
  const hidden = (await read(threadUrl)).messages.at(-1);
  assert.equal(hidden.groundingStatus, "UNAVAILABLE");
  assert.equal(hidden.citations, undefined);
  assert.notEqual(hidden.text, reply.text);
  assert.equal(sends, 1);
  await captureConversation(page, "coach-withdrawn", false);
  assert.equal(sends, 1);
  console.log(
    "PASS Coach single send, saved evidence, peer isolation and revoked source",
  );
}
