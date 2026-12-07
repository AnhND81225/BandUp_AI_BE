import assert from "node:assert/strict";

export async function m8({ page, context, origin }) {
  // Reuse the learner while respecting the unchanged 60-second read/write caps.
  for (let i = 0; i < 2; i++)
    await new Promise((resolve) => setTimeout(resolve, 30500));
  await page.goto(`${origin}/#learning-hub`);
  const saved = page.getByRole("region", { name: "Saved writing work" });
  await saved
    .getByRole("link", { name: "Open saved response", exact: true })
    .first()
    .waitFor();
  const link = await saved
    .getByRole("link", { name: "Open saved response", exact: true })
    .first()
    .getAttribute("href");
  assert.match(link, /\?attempt=[0-9a-f-]{36}$/);
  // A fresh device has cookies but no local/session pointers. The server verifies the URL resource.
  const isolated = await context.browser().newContext({
    storageState: { cookies: await context.cookies(), origins: [] },
    viewport: { width: 375, height: 812 },
  });
  const p = await isolated.newPage();
  let step = "fresh-device resource";
  try {
    await p.goto(origin + "/" + link);
    await p.locator("#essay-editor[readonly]").waitFor();
    await p
      .getByRole("button", { name: "Start linked reattempt", exact: true })
      .click();
    await p.locator("#essay-editor:not([readonly])").waitFor();
    const ownedLink = await p
      .getByRole("link", { name: "Direct link to saved work", exact: true })
      .getAttribute("href");
    step = "offline edit";
    await isolated.setOffline(true);
    await p.locator("#essay-editor").fill("M8 unsynced device text");
    await p.getByRole("button", { name: "Save draft", exact: true }).click();
    await p
      .getByRole("status")
      .filter({ hasText: "Not saved on server" })
      .waitFor();
    assert.equal(
      await p.locator("#essay-editor").inputValue(),
      "M8 unsynced device text",
    );
    await p
      .getByRole("status")
      .filter({ hasText: "You are offline." })
      .waitFor();
    await isolated.setOffline(false);
    await p
      .getByRole("button", { name: "Check saved status", exact: true })
      .click();
    await p
      .getByRole("heading", {
        name: "Server draft for comparison",
        exact: true,
      })
      .waitFor();
    await p
      .getByRole("button", {
        name: "Keep my text and save against latest revision",
        exact: true,
      })
      .click();
    await p.getByRole("button", { name: "Save draft", exact: true }).click();
    await p
      .getByRole("status")
      .filter({ hasText: /^Saved on server$/ })
      .waitFor();

    step = "lost submit response";
    // Lose the response after the real server accepts the mutation. No automatic POST replay.
    let submits = 0;
    await p.route("**/api/v1/practice/attempts/*/submit", async (route) => {
      submits++;
      const response = await route.fetch();
      assert.equal(response.status(), 202);
      await route.abort("failed");
    });
    await p
      .getByRole("button", { name: "Submit response", exact: true })
      .click();
    await p
      .getByRole("alert")
      .filter({ hasText: "Check the saved state" })
      .waitFor();
    assert.equal(submits, 1);
    await p.unroute("**/api/v1/practice/attempts/*/submit");
    await p
      .getByRole("button", { name: "Check saved status", exact: true })
      .click();
    await p.locator("#essay-editor[readonly]").waitFor();
    assert.equal(submits, 1);

    step = "assessment resource binding";
    const attemptId = new URLSearchParams(ownedLink.split("?")[1]).get(
      "attempt",
    );
    const history = await (
      await isolated.request.get(`${origin}/api/v1/assessments`)
    ).json();
    const unrelated = history.find((row) => row.attemptId !== attemptId);
    assert.ok(
      unrelated,
      "Earlier native submissions must supply independent assessment evidence",
    );
    await p.goto(
      `${origin}/#assessment?attempt=${attemptId}&evaluation=${unrelated.id}`,
    );
    await p
      .getByRole("alert")
      .filter({ hasText: "another attempt or submitted revision" })
      .waitFor();

    step = "bounded transient read";
    // Transient read errors retry once; persistent failure keeps an honest error and Retry control.
    let reads = 0;
    const pattern = "**/api/v1/practice/attempts?writingOnly=true&limit=10";
    await p.route(pattern, (route) => {
      reads++;
      return route.fulfill({
        status: 503,
        headers: { "Retry-After": "0", "X-Request-ID": "m8-http-read" },
        contentType: "application/problem+json",
        body: JSON.stringify({
          detail: "Synthetic transient read unavailable",
        }),
      });
    });
    await p.goto(`${origin}/#learning-hub`);
    await p
      .getByRole("alert")
      .filter({ hasText: "Reference: m8-http-read" })
      .waitFor();
    assert.equal(reads, 2);
    await p.unroute(pattern);
    await p
      .getByRole("button", { name: "Refresh saved writing", exact: true })
      .click();
    await p
      .getByRole("region", { name: "Saved writing work" })
      .getByRole("link")
      .first()
      .waitFor();

    step = "unavailable resource";
    await p.goto(`${origin}/#writing-studio?attempt=${crypto.randomUUID()}`);
    await p.getByRole("button", { name: "Retry task", exact: true }).waitFor();
    assert.equal(
      await p.locator("#essay-editor").count(),
      0,
      "Missing resource must never open a different draft",
    );
    await p.goto(`${origin}/#writing-studio?attempt=invalid`);
    await p
      .getByText("This saved-work link is invalid.", { exact: false })
      .waitFor();
    assert.equal(await p.locator("#essay-editor").count(), 0);

    step = "mobile keyboard";
    await p.goto(`${origin}/#reading-studio`);
    await p
      .getByRole("heading", {
        name: "Reading practice is unavailable",
        exact: true,
      })
      .waitFor();
    await p
      .getByRole("button", { name: "Open navigation menu", exact: true })
      .focus();
    await p.keyboard.press("Enter");
    const drawer = p.getByRole("dialog", {
      name: "Navigation menu",
      exact: true,
    });
    await drawer.waitFor();
    await p.keyboard.press("Tab");
    assert.equal(
      await drawer.evaluate((el) => el.contains(document.activeElement)),
      true,
    );
    await p.keyboard.press("Escape");
    await drawer.waitFor({ state: "hidden" });
    assert.equal(
      await p
        .getByRole("button", { name: "Open navigation menu", exact: true })
        .evaluate((el) => el === document.activeElement),
      true,
    );
    assert.equal(
      await p.evaluate(
        () => document.documentElement.scrollWidth <= innerWidth,
      ),
      true,
    );
    await p.goto(`${origin}/#listening-studio`);
    await p
      .getByRole("heading", {
        name: "Listening practice is unavailable",
        exact: true,
      })
      .waitFor();

    step = "blocked browser storage";
    // Native storage denial: reads still open exact server work, without fabricating a device backup.
    await p.addInitScript(() => {
      for (const name of ["localStorage", "sessionStorage"])
        Object.defineProperty(window, name, {
          get() {
            throw new DOMException("Blocked", "SecurityError");
          },
        });
    });
    await p.goto(origin + "/" + ownedLink);
    // Hash-only navigation does not execute browser init scripts. Require a native document reload.
    await p.reload();
    await p.locator("#essay-editor[readonly]").waitFor();
    await p
      .getByRole("button", { name: "Start linked reattempt", exact: true })
      .click();
    await p.locator("#essay-editor:not([readonly])").waitFor();
    await p.route("**/api/v1/practice/attempts/*/draft", (route) =>
      route.abort("failed"),
    );
    await p.locator("#essay-editor").fill("M8 memory only recovery");
    await p
      .getByRole("status")
      .filter({ hasText: "device backup unavailable" })
      .waitFor();
    await p.getByRole("button", { name: "Save draft", exact: true }).click();
    await p
      .getByRole("status")
      .filter({ hasText: "Not saved on server" })
      .waitFor();
    assert.equal(
      await p.locator("#essay-editor").inputValue(),
      "M8 memory only recovery",
    );
    console.log(
      "PASS M8 server deep links without device pointers, offline conflict recovery, lost submit response without replay, bounded 503 read retry, unavailable/malformed resource, mobile keyboard focus and blocked-storage honesty",
    );
  } catch (error) {
    console.log(`FAIL M8 step: ${step}`);
    console.log(
      `FAIL M8 status: ${(await p.getByRole("status").allTextContents()).join(" | ").slice(0, 600)}`,
    );
    throw error;
  } finally {
    await isolated.close();
  }
}
