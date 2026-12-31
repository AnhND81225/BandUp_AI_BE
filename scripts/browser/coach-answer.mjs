// Literal checks for the synthetic agreement prompt. An explanation still needs human review.
export function checkAnswer(text, expected) {
  const [first, ...rest] = text.trim().split(".");
  const sentence = first.trim().replace(/\s+/g, " ") + ".";
  const correction =
    sentence
      .replace(/^(?:the )?corrected sentence(?: is)?:\s*/i, "")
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

const reviewCodes = new Set([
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
  "AI_OUTPUT_INVALID",
  "AI_EVIDENCE_INVALID",
  "AI_OUTPUT_INCOMPLETE",
  "AI_REFUSED",
  "RAG_CITATION_INVALID",
  "AI_CALL_OUTCOME_UNKNOWN",
  "COACH_PROVIDER_TIMEOUT",
  "COACH_PROVIDER_IO_UNKNOWN",
]);

export function reviewCode(job) {
  return reviewCodes.has(job?.errorCode) ? job.errorCode : "REVIEW_NEEDED";
}

// Allow the worker's 90-second lease and one final FE polling interval.
export const coachWaitMs = 105000;
export function jobCode(job) {
  switch (job?.state) {
    case "REVIEW_NEEDED":
      return reviewCode(job);
    case "FAILED":
      if (job.errorCode === "AI_PROVIDER_RATE_LIMITED") return "PW_RATE_LIMIT";
      if (job.errorCode === "AI_PROVIDER_UNAVAILABLE")
        return "PW_PROVIDER_UNAVAILABLE";
      return "PW_JOB_FAILED";
    case "CANCELLED":
      return "PW_JOB_CANCELLED";
    case "QUEUED":
    case "RUNNING":
    case "CANCEL_REQUESTED":
      return "PW_JOB_PENDING";
    case "COMPLETED":
      return "PW_UI_TIMEOUT";
    default:
      return "PW_STATUS_READ";
  }
}

// One bounded owner read for diagnostics. Never replay a message.
export async function diagnoseWait(page, origin, id) {
  try {
    const response = await page.request.get(
      origin + "/api/v1/ai/jobs/" + encodeURIComponent(id),
      { timeout: 5000, maxRetries: 0 },
    );
    return response.ok() ? jobCode(await response.json()) : "PW_STATUS_READ";
  } catch {
    return "PW_STATUS_READ";
  }
}

// Only bounded status codes reach the receipt. Never export response bodies.
export function submissionCode(status) {
  if ([401, 403, 409, 422, 429].includes(status)) return "PW_SUBMIT_" + status;
  return status >= 500 && status < 600 ? "PW_SUBMIT_SERVER" : "PW_SUBMIT_HTTP";
}
