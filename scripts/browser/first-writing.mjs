import assert from "node:assert/strict";

const defaultEssay =
  "Many student goes to university. Reliable buses would help them arrive on time.";
const correction = "Many students go to university.";
const button = (page, name) => page.getByRole("button", { name, exact: true });

export function firstWriting({
  content,
  capture,
  step,
  retryLibraryRead = false,
  essay = defaultEssay,
}) {
  let attempt;
  const title = "Synthetic published transport practice";
  async function library(page) {
    await page
      .locator("nav")
      .getByRole("button", { name: "Practice", exact: true })
      .click();
    await button(page, "Open Writing").click();
    await button(page, "Task 2").click();
    return page.locator(".library-row").filter({ hasText: title });
  }

  async function draft(page) {
    step("Writing library");
    const task = await library(page);
    const start = button(task, "Start " + title);
    if (retryLibraryRead) {
      const retry = button(page.getByRole("alert"), "Retry");
      await start.or(retry).first().waitFor();
      if (!(await start.isVisible()) && (await retry.isVisible()))
        await retry.click();
    }
    await start.waitFor();
    await capture(page, "12a-library");
    await start.click();
    step("Writing draft");
    const editor = page.locator("#essay-editor");
    await editor.waitFor();
    const key = new URLSearchParams(new URL(page.url()).hash.split("?")[1]);
    assert.equal(key.get("version"), content.versionId);
    await editor.fill(essay);
    await button(page, "Save draft").click();
    await page
      .getByRole("status")
      .filter({ hasText: /^Saved on server$/ })
      .waitFor();
    const href = await page
      .locator('a[href^="#writing-studio?attempt="]')
      .filter({ hasText: "Direct link to saved work" })
      .getAttribute("href");
    attempt = new URLSearchParams(href.split("?")[1]).get("attempt");
    assert.match(attempt, /^[0-9a-f-]{36}$/);
    await capture(page, "12b-draft");
  }

  async function resume(page) {
    step("Writing resume after recovery");
    const task = await library(page);
    const resume = task.getByRole("link", { name: "Resume", exact: true });
    assert.equal(
      await resume.getAttribute("href"),
      "#writing-studio?attempt=" + attempt,
    );
    await resume.click();
    const editor = page.locator("#essay-editor");
    assert.equal(await editor.inputValue(), essay);
    step("Writing submit");
    let submissions = 0;
    const count = (req) => {
      if (
        req.method() === "POST" &&
        new URL(req.url()).pathname.endsWith("/" + attempt + "/submit")
      )
        submissions++;
    };
    page.on("request", count);
    const [submission] = await Promise.all([
      page.waitForResponse(
        (res) =>
          res.request().method() === "POST" &&
          new URL(res.url()).pathname ===
            "/api/v1/practice/attempts/" + attempt + "/submit",
      ),
      button(page, "Submit response").click(),
    ]);
    assert.ok(submission.ok(), "Writing submit HTTP " + submission.status());
    await button(page, "Inspect feedback").waitFor();
    assert.equal(await editor.isEditable(), false);
    assert.equal(await editor.inputValue(), essay);
    await button(page, "Inspect feedback").click();
    step("Writing feedback");
    await page
      .getByRole("heading", { name: "Writing feedback", exact: true })
      .waitFor({ timeout: 60000 });
    assert.equal(new URL(page.url()).hash, "#assessment?attempt=" + attempt);
    await page
      .getByRole("note")
      .filter({ hasText: "Deterministic test feedback" })
      .waitFor();
    await page
      .getByText("Band estimate unavailable", { exact: true })
      .waitFor();
    await page
      .locator("button.essay-highlight")
      .filter({ hasText: "student goes" })
      .waitFor();
    await capture(page, "14a-feedback");
    async function openCorrection() {
      const toggle = button(page, "Practise your own correction");
      if (await toggle.isVisible()) await toggle.click();
      return page.getByRole("textbox", {
        name: "Your correction",
        exact: true,
      });
    }
    step("Writing guided correction");
    await (await openCorrection()).fill(correction);
    await button(page, "Check my correction").click();
    const accepted = page.getByText("Correction accepted for this finding.", {
      exact: false,
    });
    const refresh = button(page, "Check correction status");
    for (let i = 0; i < 15 && !(await accepted.isVisible()); i++) {
      if (await refresh.isVisible()) await refresh.click();
      await accepted.waitFor({ timeout: 1500 }).catch((error) => {
        if (error.name !== "TimeoutError") throw error;
      });
    }
    await accepted.waitFor();
    await page.reload();
    await page
      .locator("button.essay-highlight")
      .filter({ hasText: "student goes" })
      .waitFor();
    const saved = await openCorrection();
    await accepted.waitFor();
    assert.equal(await saved.inputValue(), correction);
    await capture(page, "14b-correction");
    page.off("request", count);
    assert.equal(submissions, 1);
    console.log(
      "PASS Writing draft → same attempt after recovery → one submission → persisted guided correction",
    );
  }
  return { draft, resume };
}
