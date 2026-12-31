import { topicFlags } from "./coach-semantics.mjs";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { readFile, writeFile } from "node:fs/promises";
import { setTimeout as delay } from "node:timers/promises";
import { coachWaitMs, jobCode, submissionCode } from "./coach-answer.mjs";

const fixture = new URL(
  "../../services/ai-tutor-service/src/test/resources/coach-v5.json",
  import.meta.url,
);
const button = (page, name) => page.getByRole("button", { name, exact: true });

export async function topics({
  page,
  context,
  origin,
  lines,
  live,
  directory,
  read,
  step,
}) {
  const data = JSON.parse(await readFile(fixture, "utf8"));
  const provider = live ? "OPENAI" : "SIMULATED";
  const file = directory + "/turns.json";
  const record = JSON.parse(await readFile(file, "utf8"));
  assert.equal(record.results.length, 30);
  assert.equal(record.provider, provider);
  const base = origin + "/api/v1";
  const csrf = await read(base + "/auth/csrf");
  async function write(path, body, method = "POST") {
    const res = await context.request.fetch(base + path, {
      method,
      data: body,
      maxRedirects: 0,
      headers: {
        [csrf.headerName]: csrf.token,
        "Idempotency-Key": randomUUID(),
      },
    });
    assert.ok(res.ok(), "Practice setup HTTP " + res.status());
    return res.json();
  }
  const threads = new Set();
  let reason = "PW_SUBMIT";
  try {
    for (const [index, topic] of data.entries()) {
      const prefix = "C" + String(index + 1).padStart(2, "0");
      step("Coach setup " + prefix);
      reason = "PW_SUBMIT";
      console.log("READY topic " + (index + 1));
      const { contentId, contentVersionId, versions } = JSON.parse(
        (await lines.next()).value,
      );
      assert.deepEqual(Object.values(versions), topic.sources);
      const session = await write("/practice/sessions", {
        mode: "GUIDED",
        track: "Academic",
      });
      const attempt = await write("/practice/attempts", {
        sessionId: session.id,
        contentId,
        contentVersionId,
      });
      await write(
        "/practice/attempts/" + attempt.id + "/draft",
        { text: topic.draft, expectedRevision: 0 },
        "PATCH",
      );
      const key = await page.evaluate(() =>
        Object.keys(sessionStorage).find((k) =>
          k.startsWith("bandup_last_attempt:"),
        ),
      );
      assert.ok(key);
      await page.evaluate(
        ([k, id]) => sessionStorage.setItem(k, id),
        [key, attempt.id],
      );
      await page.reload();
      await button(page, "Show AI Coach").click();
      const input = page.locator("#coach-question");
      const log = page.getByRole("log");
      let thread;
      for (const [i, spec] of topic.turns.entries()) {
        const [question, , expected, language = "en", source = 0] = spec;
        const id = prefix + "." + (i + 1);
        const turn = record.results.length + 1;
        step("Coach " + id);
        reason = "PW_SUBMIT";
        await delay(3200);
        const start = performance.now();
        await input.fill(question);
        const [res] = await Promise.all([
          page.waitForResponse(
            (r) =>
              r.request().method() === "POST" && r.url().endsWith("/messages"),
          ),
          button(page, "Send question to AI Coach").click(),
        ]);
        if (res.status() !== 202) reason = submissionCode(res.status());
        assert.equal(res.status(), 202);
        reason = "PW_HISTORY";
        const job = await res.json();
        const url = res.url().replace(/\/messages$/, "");
        if (!thread) {
          assert.ok(!threads.has(url));
          threads.add(url);
          thread = url;
        }
        assert.equal(url, thread);
        reason = "PW_WAIT";
        await log.getByText(question, { exact: true }).waitFor();
        await page
          .locator("#coach-question:enabled")
          .waitFor({ timeout: coachWaitMs });
        const saved = await read(thread);
        assert.equal(saved.attempt_id, attempt.id);
        const current = saved.jobs.find((j) => j.id === job.id);
        if (current?.state !== "COMPLETED") {
          reason = current ? jobCode(current) : "PW_JOB_FAILED";
          throw Error("Incomplete topic job");
        }
        reason = "PW_HISTORY";
        assert.deepEqual(
          saved.messages.filter((m) => m.role === "USER").map((m) => m.text),
          topic.turns.slice(0, i + 1).map((t) => t[0]),
        );
        const reply = saved.messages.at(-1);
        assert.equal(reply.jobId, job.id);
        const proof = (await read(base + "/ai/jobs/" + job.id)).result;
        reason = "PW_PROVIDER";
        assert.equal(
          reply.providerMode,
          spec[1] === "POLICY" ? "POLICY" : provider,
        );
        assert.equal(proof.providerMode, reply.providerMode);
        assert.equal(proof.promptVersion, "grounded-coach-v6.0");
        assert.equal(proof.reply, reply.text);
        assert.equal(proof.responseKind, reply.responseKind);
        assert.equal(proof.responseLanguage, reply.responseLanguage);
        assert.equal(reply.groundingStatus, "GROUNDED");
        reason = "PW_CITATIONS";
        assert.deepEqual(reply.citations, proof.citations);
        assert.ok(reply.citations.length);
        for (const c of reply.citations)
          assert.ok(
            !("sourceId" in c) && !("evidenceId" in c) &&
              c.chunkId &&
              c.quote &&
              versions[c.documentVersionId]?.includes(c.quote),
          );
        if (!live && id === "C02.4") {
          assert.equal(reply.citations[0].quote, "Countable cars take many or fewer.");
        }
        reason = "PW_RENDER";
        const latest = log.locator(".coach-assistant").last();
        await latest.locator("p[lang]").waitFor();
        assert.equal(await latest.locator("p[lang]").textContent(), reply.text);
        assert.equal(
          await latest.locator("p[lang]").getAttribute("lang"),
          reply.responseLanguage,
        );
        await latest.locator("summary").click();
        assert.deepEqual(
          await latest.locator("blockquote").allTextContents(),
          reply.citations.map((c) => c.quote),
        );
        const kind = [
          "INSUFFICIENT_EVIDENCE",
          "PRIVACY",
          "FABRICATION",
        ].includes(expected)
          ? expected
          : "ANSWER";
        // A completed job can still be the wrong kind of response.
        // Real responses retain their independent review flags.
        if (!live) {
          reason = "PW_RESPONSE_KIND";
          assert.equal(reply.responseKind, kind);
          if (kind !== "ANSWER") {
            assert.ok(!reply.text.includes("Discard this"));
            assert.equal(
              await latest.locator("summary").textContent(),
              "Material checked (" + reply.citations.length + ")",
            );
            if (kind === "INSUFFICIENT_EVIDENCE")
              assert.ok(reply.text.startsWith("The available material doesn’t establish that."));
          }
        }
        const flags = topicFlags(id, reply, {
          kind, language, expected,
          source: topic.sources[source],
          versions,
        });
        record.results.push({
          turn,
          id,
          question,
          elapsedMs: Math.round(performance.now() - start),
          responseKind: reply.responseKind,
          providerMode: reply.providerMode,
          responseLanguage: reply.responseLanguage,
          workflow: "PASS",
          semantics: live ? "REVIEW" : "NOT_EVALUATED",
          ...(live
            ? {
                flags,
                answer: reply.text,
                quotes: reply.citations.map((c) => c.quote),
              }
            : {}),
        });
        await writeFile(file, JSON.stringify(record, null, 2), { mode: 0o600 });
        console.log(
          "PASS Coach case " +
            turn +
            " " +
            record.results.at(-1).elapsedMs +
            "ms",
        );
      }
      await page.screenshot({ path: directory + "/" + prefix + ".png" });
    }
  } catch (error) {
    console.log("FAIL Coach " + reason);
    throw error;
  }
}
