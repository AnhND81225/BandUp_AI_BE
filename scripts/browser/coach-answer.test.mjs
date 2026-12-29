import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import test from "node:test";
import { checkAnswer } from "./coach-answer.mjs";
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
test("a later correct option cannot mask an incorrect first sentence", () => {
  for (const wrong of nearMisses) {
    const result = checkAnswer(wrong + " Alternatively, " + answer, answer);
    assert.equal(result.correction, false);
    assert.equal(result.verdict, "REVIEW");
  }
});
