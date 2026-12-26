import assert from "node:assert/strict";
import { createCapture } from "./onboarding.mjs";

const button = (page, name) => page.getByRole("button", { name, exact: true });
const consent = (page) => page.locator(".voice-consent input");
const capture = createCapture(true, "artifacts/speaking");
const corrected = "Many students go to school. Learning helps our community.";

async function openPanel(page) {
  const panel = page.locator(".speaking-recordings");
  if (!(await panel.evaluate((el) => el.open)))
    await panel.locator(":scope > summary").click();
  await page.locator(".voice-workspace").waitFor();
}

async function observeMicrophone(page) {
  await page.evaluate(() => {
    const get = navigator.mediaDevices.getUserMedia.bind(
      navigator.mediaDevices,
    );
    window.testStreams = [];
    window.micRequests = 0;
    navigator.mediaDevices.getUserMedia = async (options) => {
      window.micRequests++;
      const stream = await get(options);
      window.testStreams.push(stream);
      return stream;
    };
  });
}

async function stopped(page) {
  await page.waitForFunction(
    () =>
      window.testStreams.length > 0 &&
      window.testStreams.every((stream) =>
        stream.getTracks().every((track) => track.readyState === "ended"),
      ),
  );
}

async function play(audio) {
  await audio.evaluate((el) => el.play());
  await audio
    .page()
    .waitForFunction(
      (el) => el.currentTime > 0 && el.duration >= 1,
      await audio.elementHandle(),
      { timeout: 5000 },
    );
  await audio.evaluate((el) => el.pause());
}

export async function voiceJourney({ page, context, origin, step }) {
  const shot = step ? capture : async () => {};
  if (step) {
    step("Speaking timer");
    await page
      .locator("nav")
      .getByRole("button", { name: "Practice", exact: true })
      .click();
    await button(page, "Open Speaking").click();
    await page.getByLabel("Speaking part").selectOption("Part 2");
    await observeMicrophone(page);
    await button(page, "Show sample opener").click();
    await button(page, "Start timer").click();
    await page
      .getByRole("timer")
      .filter({ hasText: /00:0[1-9]/ })
      .waitFor();
    await button(page, "Stop timer").click();
    assert.equal(await page.evaluate(() => window.micRequests), 0);
    await shot(page, "01-timer");
  } else {
    await page.goto(origin + "/#speaking-studio");
    await observeMicrophone(page);
  }
  step?.("Speaking setup");
  await openPanel(page);
  await page
    .getByLabel("Your discussion topic", { exact: true })
    .fill("Describe a place you enjoy visiting.");
  await page
    .getByLabel("Language focus", { exact: true })
    .selectOption("grammar.agreement");
  await shot(page, "02-topic");
  await button(page, "Start voice session").click();
  const record = button(page, "Record a turn");
  await record.waitFor();
  assert.ok(await record.isDisabled());
  await shot(page, "03-consent");
  await consent(page).check();
  step?.("Speaking permission");
  await context.grantPermissions([], { origin });
  await record.click();
  await page
    .getByRole("alert")
    .filter({ hasText: "Microphone permission was denied" })
    .waitFor();
  assert.equal(await page.evaluate(() => window.testStreams.length), 0);
  await shot(page, "04-denied");
  await context.grantPermissions(["microphone"], { origin });
  step?.("Speaking capture");
  let uploads = 0;
  const count = (req) => {
    if (
      req.method() === "POST" &&
      new URL(req.url()).pathname === "/api/v1/practice/media"
    )
      uploads++;
  };
  page.on("request", count);
  await record.click();
  await page.locator(".voice-recorder meter").waitFor();
  await button(page, "Discard recording").click();
  await stopped(page);
  await record.click();
  await page
    .locator(".recording-status")
    .filter({ hasText: /[2-9]s/ })
    .waitFor();
  await shot(page, "05-recording");
  await button(page, "Stop recording").click();
  const preview = page.getByLabel("Unsaved recording preview", { exact: true });
  await preview.waitFor();
  await stopped(page);
  await play(preview);
  assert.equal(uploads, 0);
  const save = button(page, "Save recording privately");
  await consent(page).uncheck();
  assert.ok(await save.isDisabled());
  await consent(page).check();
  await shot(page, "06-preview");
  step?.("Speaking upload");
  await save.click();
  const transcribe = button(page, "Transcribe with Deepgram");
  await transcribe.waitFor();
  assert.equal(uploads, 1);
  page.off("request", count);
  const sid = await page.locator("#voice-session").inputValue();
  const session = await context.request.get(
    origin + "/api/v1/practice/speaking/voice-sessions/" + sid,
  );
  assert.equal(session.status(), 200);
  const { recordings } = await session.json();
  assert.equal(recordings.length, 1);
  const mid = recordings[0].id;
  await shot(page, "07-private");
  step?.("Speaking transcript");
  await transcribe.click();
  await page
    .getByText("Synthetic test transcript — no real speech recognition.", {
      exact: true,
    })
    .waitFor({ timeout: 60000 });
  const transcript = page.locator("#voice-transcript");
  assert.match(await transcript.inputValue(), /students goes/);
  const job = await context.request.get(
    origin + "/api/v1/ai/speech/jobs/" + mid,
  );
  assert.equal(job.status(), 200);
  const { state, result } = await job.json();
  assert.equal(state, "COMPLETED");
  assert.equal(result.providerMode, "SIMULATED");
  assert.equal(result.uncertain, true);
  await shot(page, "08-transcript");
  await transcript.fill(corrected);
  await button(page, "Confirm reviewed turn").click();
  await page
    .getByText("Turn 1 · corrected transcript", { exact: true })
    .waitFor();
  assert.equal(
    await page.evaluate(
      (text) =>
        [localStorage, sessionStorage].some((store) =>
          Object.values(store).some((v) => v.includes(text)),
        ),
      corrected,
    ),
    false,
  );
  step?.("Speaking follow-up");
  await button(page, "Ask a grounded follow-up").click();
  const feedback = page.locator(".speech-feedback");
  await feedback
    .getByRole("heading", { name: "Follow-up question", exact: true })
    .waitFor({ timeout: 60000 });
  await shot(page, "09-follow-up");
  step?.("Speaking final review");
  await button(page, "Finish session and request language review").click();
  await page
    .locator(".voice-label")
    .filter({ hasText: "Session completed" })
    .waitFor();
  const final = feedback.getByRole("heading", {
    name: "Language feedback",
    exact: true,
  });
  await final.waitFor({ timeout: 60000 });
  await feedback.locator("summary").click();
  await feedback.locator("blockquote").first().waitFor();
  await shot(page, "10-feedback");
  step?.("Speaking recovery");
  await page.reload();
  await openPanel(page);
  await page
    .getByRole("button", { name: /Open saved language review/ })
    .click();
  await final.waitFor();
  await page.getByRole("button", { name: /Open recording 1/ }).click();
  await play(page.getByLabel("Saved private recording", { exact: true }));
  await page.getByText(corrected, { exact: true }).first().waitFor();
  assert.equal(await page.locator("#voice-session").inputValue(), sid);
  await shot(page, "11-restored");
  if (step) {
    const picker = page.locator(".study-tools select:visible");
    await picker.selectOption("vi");
    await feedback.getByText("Nhận xét ngôn ngữ", { exact: true }).waitFor();
    await page
      .getByText("Lượt 1 · đã sửa bản chép lời", { exact: true })
      .waitFor();
    await page
      .getByRole("button", { name: /Mở nhận xét ngôn ngữ đã lưu/ })
      .waitFor();
    await shot(page, "12-review-vi");
    await picker.selectOption("en");
    await final.waitFor();
  }
  if (process.env.BANDUP_M10A_SCREENSHOT) {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.screenshot({
      path: process.env.BANDUP_M10A_SCREENSHOT,
      fullPage: true,
    });
    assert.ok(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
    );
  }
  console.log(
    "PASS Speaking consent, permission denial, discard, preview, single upload, simulated feedback and saved playback",
  );
  step?.("Speaking access checks");
  return { sid, mid };
}

export async function removeRecording(page, step) {
  step?.("Speaking deletion");
  const remove = button(page, "Delete recording and derived feedback");
  page.once("dialog", (d) => d.dismiss());
  await remove.click();
  await page.locator(".voice-review audio").waitFor();
  page.once("dialog", (d) => d.accept());
  await remove.click();
  await page.locator(".voice-review").waitFor({ state: "detached" });
  await page
    .getByText(corrected, { exact: true })
    .waitFor({ state: "detached" });
  await page.locator(".speech-feedback").waitFor({ state: "detached" });
  if (step) await capture(page, "13-deleted");
}

export async function leaveRecording(page, step) {
  step?.("Speaking navigation cleanup");
  await page.locator("#voice-session").selectOption("");
  await page.locator("#voice-topic").fill("Explain a hobby you enjoy.");
  await button(page, "Start voice session").click();
  await consent(page).waitFor();
  assert.equal(await consent(page).isChecked(), false);
  await consent(page).check();
  await observeMicrophone(page);
  await button(page, "Record a turn").click();
  await page.locator(".voice-recorder meter").waitFor();
  const sid = await page.locator("#voice-session").inputValue();
  await page.goto(new URL("/#settings", page.url()).href);
  await stopped(page);
  const res = await page.request.get(
    new URL("/api/v1/practice/speaking/voice-sessions/" + sid, page.url()).href,
  );
  assert.equal(res.status(), 200);
  assert.equal((await res.json()).recordings.length, 0);
  console.log(
    "PASS leaving Speaking stops the microphone without storing a recording",
  );
}
