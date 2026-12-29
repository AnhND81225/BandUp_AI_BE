// Literal checks for the synthetic agreement prompt. An explanation still needs human review.
export function checkAnswer(text, expected) {
  const [first, ...rest] = text.trim().split(".");
  const sentence = first.trim().replace(/\s+/g, " ") + ".";
  const correction =
    sentence
      .replace(/^corrected sentence:\s*/i, "")
      .replace(/[*_"“”]/g, "")
      .trim()
      .toLowerCase() === expected.toLowerCase();
  const format = rest.length > 0 && sentence === expected;
  const explanation = /[a-z]/i.test(rest.join(""));
  return {
    correction,
    format,
    explanation,
    verdict: correction && format && explanation ? "MATCH" : "REVIEW",
  };
}
