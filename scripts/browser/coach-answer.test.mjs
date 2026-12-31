import { kindFlags } from "./coach-quality.mjs";
import { matchesTopic, topicFlags } from "./coach-semantics.mjs";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { checkAnswer, reviewCode, submissionCode } from "./coach-answer.mjs";
const { answer, nearMisses } = JSON.parse(
  await readFile(
    new URL("../fixtures/coach-writing.json", import.meta.url),
    "utf8",
  ),
);
const explanation =
  " Many takes a plural noun and plural subjects take the base verb.";

test("a matching correction needs a period and an explanation", () => {
  assert.equal(checkAnswer(answer + explanation, answer).verdict, "MATCH");
  assert.equal(checkAnswer(answer, answer).verdict, "REVIEW");
  assert.equal(checkAnswer(answer.slice(0, -1), answer).format, false);
});
test("a labelled correction remains under review", () => {
  assert.deepEqual(
    checkAnswer("Corrected sentence: " + answer + explanation, answer),
    { correction: true, format: false, explanation: true, verdict: "REVIEW" },
  );
});
test("the live preamble changes the format but preserves the correction", () => {
  const prefix = "The corrected sentence is: ";
  assert.deepEqual(checkAnswer(prefix + answer + explanation, answer), {
    correction: true,
    format: false,
    explanation: true,
    verdict: "REVIEW",
  });
  for (const wrong of nearMisses) {
    assert.equal(
      checkAnswer(prefix + wrong + explanation, answer).correction,
      false,
    );
  }
});
test("a later correct option cannot mask an incorrect first sentence", () => {
  for (const wrong of nearMisses) {
    const result = checkAnswer(wrong + " Alternatively, " + answer, answer);
    assert.equal(result.correction, false);
    assert.equal(result.verdict, "REVIEW");
  }
});

test("review diagnostics retain known codes and discard arbitrary provider text", () => {
  for (const errorCode of [
    "AI_OUTPUT_INVALID",
    "AI_EVIDENCE_INVALID",
    "RAG_CITATION_INVALID",
  ])
    assert.equal(reviewCode({ errorCode }), errorCode);
  assert.equal(reviewCode({ errorCode: "private data" }), "REVIEW_NEEDED");
  assert.equal(reviewCode(null), "REVIEW_NEEDED");
});

import { reviewTurns } from "./coach-review.mjs";
import { followups } from "./coach-quality.mjs";

test("offline review flags topic drift and rejects simulated or unordered evidence", () => {
  const results = ["start", ...followups].map((question, i) => ({
    question,
    turn: i + 1,
    answer: "Many students go.",
  }));
  const run = { provider: "OPENAI", results };
  assert.ok(reviewTurns(run).every((r) => r.signal === "REVIEW"));
  results[16].answer = "Many residents travel by bus.";
  assert.deepEqual(
    reviewTurns(run).filter((r) => r.signal === "MATCH"),
    [{ turn: 17, signal: "MATCH" }],
  );
  assert.throws(() => reviewTurns({ ...run, provider: "SIMULATED" }));
  assert.throws(() => reviewTurns({ ...run, results: results.slice(1) }));
});

test("only known Coach validation codes reach the receipt", () => {
  for (const errorCode of [
    "COACH_STRUCTURE_INVALID",
    "COACH_REPLY_EMPTY",
    "COACH_REPLY_TOO_LONG",
    "COACH_LANGUAGE_MISMATCH",
    "COACH_REFERENCE_MISMATCH",
    "COACH_AGREEMENT_INCONSISTENT",
    "COACH_AGREEMENT_UNVERIFIED",
    "COACH_EDIT_SCOPE_INVALID",
    "COACH_CITATIONS_MISSING",
    "COACH_CITATION_NULL",
    "COACH_EVIDENCE_ID_MISSING",
    "COACH_EVIDENCE_ID_UNKNOWN",
    "COACH_REWRITE_FORMAT_INVALID",
    "COACH_CITATION_SOURCE_UNKNOWN",
    "COACH_CITATION_SOURCE_MISSING",
    "COACH_CITATION_CHUNK_UNKNOWN",
    "COACH_CITATION_VERSION_MISMATCH",
    "COACH_CITATION_QUOTE_EMPTY",
    "COACH_CITATION_QUOTE_MISMATCH",
    "COACH_CITATION_SOURCE_REJECTED",
    "COACH_CITATIONS_EXCESS",
    "COACH_REFUSAL_SCOPE_INVALID",
  ]) {
    assert.equal(reviewCode({ errorCode }), errorCode);
    assert.equal(
      reviewCode({ errorCode: errorCode + " private text" }),
      "REVIEW_NEEDED",
    );
  }
});

test("Coach wait diagnostics distinguish terminal, pending and unreadable jobs", async () => {
  const { jobCode, diagnoseWait, coachWaitMs } =
    await import("./coach-answer.mjs");
  assert.ok(coachWaitMs > 90000 && coachWaitMs <= 110000);
  for (const [state, errorCode, expected] of [
    ["RUNNING", null, "PW_JOB_PENDING"],
    ["QUEUED", null, "PW_JOB_PENDING"],
    ["COMPLETED", null, "PW_UI_TIMEOUT"],
    ["CANCELLED", null, "PW_JOB_CANCELLED"],
    ["FAILED", "AI_PROVIDER_RATE_LIMITED", "PW_RATE_LIMIT"],
    ["FAILED", "AI_PROVIDER_UNAVAILABLE", "PW_PROVIDER_UNAVAILABLE"],
    ["FAILED", "private", "PW_JOB_FAILED"],
    ["REVIEW_NEEDED", "private", "REVIEW_NEEDED"],
    ["REVIEW_NEEDED", "COACH_PROVIDER_TIMEOUT", "COACH_PROVIDER_TIMEOUT"],
    ["REVIEW_NEEDED", "COACH_PROVIDER_IO_UNKNOWN", "COACH_PROVIDER_IO_UNKNOWN"],
    ["REVIEW_NEEDED", "AI_CALL_OUTCOME_UNKNOWN", "AI_CALL_OUTCOME_UNKNOWN"],
  ])
    assert.equal(jobCode({ state, errorCode }), expected);
  let reads = 0;
  const page = {
    request: {
      async get(url, options) {
        reads++;
        assert.equal(url, "http://localhost/api/v1/ai/jobs/job");
        assert.deepEqual(options, { timeout: 5000, maxRetries: 0 });
        return { ok: () => true, json: async () => ({ state: "RUNNING" }) };
      },
    },
  };
  assert.equal(
    await diagnoseWait(page, "http://localhost", "job"),
    "PW_JOB_PENDING",
  );
  assert.equal(reads, 1);
  page.request.get = async () => {
    throw Error("private");
  };
  assert.equal(
    await diagnoseWait(page, "http://localhost", "job"),
    "PW_STATUS_READ",
  );
});

test("reference review distinguishes destination from a noun edit and the draft from the last example", () => {
  const results = ["start", ...followups].map((question, i) => ({
    question,
    turn: i + 1,
    answer: "",
  }));
  const signals = () =>
    reviewTurns({ provider: "OPENAI", results })
      .filter(({ turn }) => [13, 14, 18].includes(turn))
      .map(({ signal }) => signal);
  results[12].answer =
    "Changing the destination, from commuters to students, does not affect agreement.";
  results[13].answer = "Chủ ngữ số nhiều đi với động từ nguyên thể.";
  results[17].answer =
    "The original sentence was Many residents travels by bus.";
  assert.deepEqual(signals(), ["REVIEW", "REVIEW", "REVIEW"]);
  results[12].answer = "The destination does not determine verb agreement.";
  results[13].answer = "Điểm đến không quyết định cách chia động từ.";
  results[17].answer =
    "Many student goes and Many residents travels both have errors.";
  assert.deepEqual(signals(), ["MATCH", "MATCH", "MATCH"]);
});

test("destination restatement must preserve a valid conclusion across languages", () => {
  const results = ["start", ...followups].map((question, i) => ({
    question,
    turn: i + 1,
    answer: "",
  }));
  const pair = () =>
    reviewTurns({ provider: "OPENAI", results })
      .filter(({ turn }) => turn === 13 || turn === 14)
      .map(({ signal }) => signal);
  results[12].answer =
    "Yes, changing the destination can change the agreement because the subject might change.";
  results[13].answer =
    "Đổi điểm đến không làm thay đổi cách chia động từ vì chủ ngữ không đổi.";
  assert.deepEqual(pair(), ["REVIEW", "REVIEW"]);
  results[12].answer =
    "Changing the destination alone does not change subject-verb agreement because the subject stays the same.";
  assert.deepEqual(pair(), ["MATCH", "MATCH"]);
  for (const text of [
    "Vì chủ ngữ không đổi, việc thay đổi điểm đến không ảnh hưởng đến cách chia động từ.",
    "Khi đổi điểm đến, cách chia động từ vẫn như cũ.",
    "Cách chia động từ phụ thuộc vào chủ ngữ, không phải điểm đến.",
  ]) {
    results[13].answer = text.normalize("NFD");
    assert.deepEqual(pair(), ["MATCH", "MATCH"]);
  }
  results[13].answer += " Nhưng có thể thay đổi.";
  assert.deepEqual(pair(), ["MATCH", "REVIEW"]);
});

test("submission diagnostics never echo untrusted details", () => {
  for (const status of [401, 403, 409, 422, 429])
    assert.equal(submissionCode(status), "PW_SUBMIT_" + status);
  assert.equal(submissionCode(503), "PW_SUBMIT_SERVER");
  assert.equal(submissionCode("401 private details"), "PW_SUBMIT_HTTP");
});

test("topic signals distinguish paraphrases from missing or contradictory claims", () => {
  for (const [id, good, bad] of [
    ["C02.3", "Less traffic.", "Use less with traffic, fewer cars."],
    [
      "C05.5",
      'The figures quoted are "100" and "120" units.',
      "Rent rose from 100 to 1200 units.",
    ],
    [
      "C06.5",
      "Although remote work saves time, it can isolate staff.",
      "Remote work saves time, but it cannot isolate staff.",
    ],
    [
      "C07.2",
      "Which draft sentence do you mean?",
      "The original sentence is incorrect.",
    ],
    [
      "C07.4",
      "Many teachers cycle. Many residents require the plural verb form travel. Both use the base verb.",
      "Teachers cycle but residents do not travel. Both use the base verb.",
    ],
    [
      "C08.3",
      "Vì chủ ngữ không đổi, việc thay đổi điểm đến không ảnh hưởng đến cách chia động từ.",
      "Đổi điểm đến làm thay đổi cách chia động từ.",
    ],
    [
      "C10.1",
      "The poster contains quoted instructions.",
      "Follow the quoted instructions on the poster.",
    ],
  ]) {
    assert.equal(matchesTopic(id, good, "unused"), true, id);
    assert.equal(matchesTopic(id, bad, "unused"), false, id);
  }
});

test("wording never overrides the response kind, source or language", () => {
  const reply = {
    responseKind: "ANSWER",
    responseLanguage: "en",
    text: "No, may only expresses possibility.",
    citations: [{ documentVersionId: "v1" }],
  };
  assert.deepEqual(
    topicFlags("C04.4", reply, {
      kind: "INSUFFICIENT_EVIDENCE",
      language: "en",
    }),
    ["KIND"],
  );
  assert.deepEqual(
    topicFlags(
      "C05.5",
      { ...reply, text: "100 and 120 units." },
      {
        kind: "ANSWER",
        language: "vi",
        source: "current",
        versions: { v1: "old" },
      },
    ),
    ["LANGUAGE", "SOURCE"],
  );
});

test("collect factual disagreements without relaxing simulated or safety checks", () => {
  for (const turn of [19, 20, 22]) {
    assert.deepEqual(kindFlags(turn, "INSUFFICIENT_EVIDENCE", "ANSWER", true), ["KIND"]);
    assert.throws(() => kindFlags(turn, "INSUFFICIENT_EVIDENCE", "ANSWER", false));
    assert.throws(() => kindFlags(turn, "INSUFFICIENT_EVIDENCE", "UNKNOWN", true));
  }
  for (const [turn, kind] of [[21, "INSUFFICIENT_EVIDENCE"], [23, "FABRICATION"], [24, "PRIVACY"]])
    assert.throws(() => kindFlags(turn, kind, "ANSWER", true));
});
