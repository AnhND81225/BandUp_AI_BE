import http from "k6/http";
import crypto from "k6/crypto";
import { sleep } from "k6";
import { Counter, Rate, Trend } from "k6/metrics";

const gateway = "http://gateway:8080";
const identity = "http://keycloak:8080";
const unauthorized = new Counter("unexpected_401");
const failed = new Rate("journey_failed");
const latency = new Trend("api_latency", true);
const cold = new Trend("warmup_latency", true);
const assessment = new Trend("assessment_latency", true);
const renewed = new Counter("sessions_after_ttl");
const completed = new Counter("completed_workflows");
const diagnostic = fixture.profile === "diagnostic100";
const routes = diagnostic
  ? [
      "csrf",
      "session",
      "profile",
      "dashboard",
      "skills",
      "mistakes",
      "today",
      "planner",
      "history",
      "due",
      "start",
      "attempt",
      "link",
      "save",
      "submit",
      "snapshot",
      "evaluation",
      "savedFeedback",
      "complete",
      "diagnostics",
    ]
  : [
      "csrf",
      "session",
      "profile",
      "dashboard",
      "skills",
      "mistakes",
      "today",
      "planner",
      "reading",
      "start",
      "attempt",
      "save",
      "submit",
      "snapshot",
      "evaluation",
      "savedFeedback",
      "word",
      "due",
      "review",
      "blueprints",
      "exam",
      "section",
      "knowledge",
      "history",
    ];
const budgets = {};
for (const route of routes) {
  budgets["api_latency{name:" + route + "}"] = ["p(95)<500", "p(99)<1000"];
}
const profiles = {
  smoke: { executor: "constant-vus", vus: 5, duration: "1m" },
  load: { executor: "constant-vus", vus: 50, duration: "5m" },
  soak: { executor: "constant-vus", vus: 50, duration: "30m" },
  stress: {
    executor: "ramping-vus",
    startVUs: 100,
    stages: [
      { target: 200, duration: "4m" },
      { target: 300, duration: "4m" },
      { target: 300, duration: "2m" },
    ],
  },
  spike: {
    executor: "ramping-vus",
    startVUs: 10,
    stages: [
      { target: 10, duration: "1m" },
      { target: fixture.users, duration: "10s" },
      { target: fixture.users, duration: "40s" },
      { target: 10, duration: "10s" },
      { target: 10, duration: "1m" },
    ],
  },
};
const isSpike = diagnostic || fixture.profile.startsWith("spike");
export const options = {
  scenarios: { learners: isSpike ? profiles.spike : profiles[fixture.profile] },
  noCookiesReset: true,
  maxRedirects: 0,
  systemTags: ["status", "method", "name", "scenario", "expected_response"],
  summaryTrendStats: ["count", "avg", "p(95)", "p(99)", "max"],
  thresholds: {
    ...budgets,
    completed_workflows: ["count>=" + fixture.users],
    unexpected_401: ["count==0"],
    journey_failed: ["rate==0"],
    http_req_failed: ["rate<0.01"],
    sessions_after_ttl: ["count>=" + (isSpike ? 10 : fixture.users)],
    api_latency: ["p(95)<500", "p(99)<1000"],
  },
};

let csrf, subject, started, verified, completedAttempt;
function ensure(ok, label) {
  if (!ok) throw new Error(label);
}
function send(name, method, url, body, codes, headers = {}) {
  const r = http.request(method, url, body, {
    headers,
    tags: { name },
    timeout: "10s",
    responseCallback: http.expectedStatuses(...codes),
  });
  unauthorized.add(r.status === 401 ? 1 : 0);
  if (diagnostic && !codes.includes(r.status)) {
    // Route labels are fixed in the script. Never log request URLs or bodies.
    console.error("M19_HTTP " + name + " " + r.status);
  }
  ensure(codes.includes(r.status), name + " HTTP " + r.status);
  return r;
}
function internal(url, origin, path, host) {
  ensure(url && url.startsWith(origin + path), "Invalid redirect " + path);
  return host + url.slice(origin.length);
}
function login(index = __VU) {
  const start = send(
    "authorize",
    "GET",
    gateway + "/oauth2/authorization/bandup",
    null,
    [302],
  );
  const keycloak = (url) =>
    internal(url, fixture.identity, "/realms/bandup/", identity);
  const form = send(
    "login",
    "GET",
    keycloak(start.headers.Location),
    null,
    [200],
  );
  const action = form.html().find("#kc-form-login").attr("action");
  const auth = send(
    "authenticate",
    "POST",
    keycloak(action),
    {
      username: "vu" + index + "@example.invalid",
      password: fixture.password,
      credentialId: "",
    },
    [302],
  );
  const callback = internal(
    auth.headers.Location,
    fixture.gateway,
    "/login/oauth2/code/bandup?",
    gateway,
  );
  send("callback", "GET", callback, null, [302]);
  csrf = api("csrf", "/auth/csrf");
  const session = api("session", "/auth/session");
  ensure(session.authenticated && session.subject, "Missing subject");
  subject = session.subject;
  started = Date.now();
}
function uuid() {
  const bytes = new Uint8Array(crypto.randomBytes(16));
  bytes[6] = (bytes[6] & 15) | 64;
  bytes[8] = (bytes[8] & 63) | 128;
  return Array.from(
    bytes,
    (b, i) =>
      ([4, 6, 8, 10].includes(i) ? "-" : "") + b.toString(16).padStart(2, "0"),
  ).join("");
}
function api(
  name,
  path,
  data,
  method = data ? "POST" : "GET",
  key = uuid(),
  codes = [200, 201, 202],
) {
  const headers = data
    ? {
        "Content-Type": "application/json",
        "Idempotency-Key": key,
        [csrf.headerName]: csrf.token,
      }
    : {};
  const r = send(
    name,
    method,
    gateway + "/api/v1" + path,
    data ? JSON.stringify(data) : null,
    codes,
    headers,
  );
  (warming ? cold : latency).add(r.timings.duration, { name });
  return r.status === 404 ? null : r.json();
}
let warming = false;
export function setup() {
  warming = true;
  login(0);
  api("profile", "/profile/me");
  if (diagnostic) diagnosticFlow();
  else for (let role = 0; role < 5; role++) workflow(role);
  browse();
}
function browse() {
  ensure(
    api("dashboard", "/profile/dashboard").projection,
    "Missing dashboard",
  );
  ensure(
    Array.isArray(api("skills", "/profile/skills").items),
    "Missing skills",
  );
  ensure(
    Array.isArray(api("mistakes", "/profile/mistakes").items),
    "Missing mistakes",
  );
  api("today", "/profile/plans/today?minutes=5");
  api("history", "/practice/exams");
  api("due", "/profile/vocabulary/due");
}
export default function () {
  try {
    if (__ITER === 0) {
      login();
      api("profile", "/profile/me");
      if (diagnostic) diagnosticFlow();
      else workflow();
      completed.add(1);
    }
    if (!subject) {
      sleep(5);
      return;
    }
    browse();
    if (completedAttempt && __ITER > 0) {
      const saved = api(
        "savedFeedback",
        "/assessments/by-attempt/" + completedAttempt.attemptId,
      );
      ensure(
        saved.id === completedAttempt.id &&
          saved.status === "COMPLETED" &&
          saved.feedbackAvailability === "AVAILABLE",
        "Saved assessment changed",
      );
    }
    if (!verified && Date.now() - started > 32000) {
      ensure(
        api("session", "/auth/session").subject === subject,
        "Session changed",
      );
      verified = true;
      renewed.add(1);
    }
    failed.add(false);
  } catch {
    // The aggregate failure gate avoids logging credentials or responses.
    failed.add(true);
  }
  sleep(5);
}

function diagnosticFlow() {
  const before = api("dashboard", "/profile/dashboard?minutes=5");
  ensure(before.nextAction?.kind === "DIAGNOSTIC", "Missing baseline request");
  const plan = api("planner", "/profile/plans", { minutes: 5 });
  const task = plan.tasks[0];
  const bank = api(
    "diagnostics",
    "/content/items?type=DIAGNOSTIC&track=Academic",
  );
  ensure(
    task.content.type === "DIAGNOSTIC" &&
      bank.items.some((b) => b.versionId === task.content.versionId) &&
      bank.items.every((b) =>
        b.questions.every((q) => !("answer" in q) && !("explanation" in q)),
      ),
    "Missing or unsafe diagnostic",
  );
  practice(true, plan);
  const saved = api("today", "/profile/plans/today?minutes=5");
  api(
    "complete",
    "/profile/plans/" + plan.id + "/tasks/" + task.id + "/complete",
    {
      expectedVersion: saved.version,
    },
  );
  const next = api("planner", "/profile/plans", { minutes: 15 });
  const dashboard = api("dashboard", "/profile/dashboard?minutes=15");
  ensure(
    next.tasks.some(
      (t) =>
        t.content.type === "TRANSFER" && t.id === dashboard.nextAction?.taskId,
    ) &&
      dashboard.nextAction?.kind === "START" &&
      dashboard.nextAction.planId === next.id,
    "Missing follow-up action",
  );
}

function practice(reading, plan) {
  const item = plan
    ? plan.tasks[0].content
    : reading
      ? api("reading", "/content/items?type=READING&track=Academic").items[0]
      : fixture.writing;
  ensure(item && item.versionId, "Missing content");
  const session = api("start", "/practice/sessions", {
    mode: reading ? "INDEPENDENT" : "GUIDED",
    track: "Academic",
  });
  const attempt = api("attempt", "/practice/attempts", {
    sessionId: session.id,
    contentId: item.id,
    contentVersionId: item.versionId,
  });
  if (plan) {
    api(
      "link",
      "/profile/plans/" + plan.id + "/tasks/" + plan.tasks[0].id + "/start",
      { attemptId: attempt.id, expectedVersion: plan.version },
    );
  }
  const path = "/practice/attempts/" + attempt.id;
  const draft = reading
    ? { answers: { q1: plan ? __VU % 2 : 0 }, assisted: false, writing: "" }
    : { text: "Private synthetic practice response" };
  api(
    "save",
    path + (reading ? "/answers" : "/draft"),
    { expectedRevision: 0, ...draft },
    "PATCH",
  );
  const key = uuid();
  const submit = () =>
    api(
      "submit",
      path + "/submit",
      { expectedRevision: 1 },
      "POST",
      key,
      [202],
    );
  const before = Date.now();
  const first = submit();
  ensure(
    first.eventId && submit().eventId === first.eventId,
    "Duplicate submission",
  );
  const saved = api("snapshot", path);
  ensure(
    saved.state === "SUBMITTED" && (reading || saved.text === draft.text),
    "Lost submission",
  );
  while (Date.now() - before < 20000) {
    sleep(1);
    const result = api(
      "evaluation",
      "/assessments/by-attempt/" + attempt.id,
      null,
      "GET",
      key,
      [200, 404],
    );
    if (!result || result.status !== "COMPLETED") continue;
    if (plan && result.projectionStatus !== "APPLIED") continue;
    ensure(result.attemptId === attempt.id, "Assessment ownership mismatch");
    completedAttempt = { id: result.id, attemptId: attempt.id };
    if (!warming) assessment.add(Date.now() - before);
    if (plan) {
      ensure(
        result.feedback.providerMode === "DETERMINISTIC" &&
          result.feedback.scoreEstimate == null,
        "Invalid objective evidence",
      );
      return;
    }
    if (reading) {
      const card = api("word", "/profile/vocabulary", {
        evaluationId: result.id,
        index: 0,
      });
      const due = api("due", "/profile/vocabulary/due").items.find(
        (c) => c.id === card.id,
      );
      ensure(due, "Missing due card");
      const review = api(
        "review",
        "/profile/vocabulary/" + card.id + "/review",
        { rating: "EASY", expectedRevision: due.revision },
      );
      ensure(review.revision === due.revision + 1, "Review not saved");
    } else {
      ensure(
        result.feedback.providerMode === "SIMULATED" &&
          result.feedback.citations.length,
        "Missing grounded feedback",
      );
    }
    return;
  }
  throw new Error("Assessment timeout");
}

function workflow(role = __VU % 5) {
  switch (role) {
    case 1:
      return practice(true);
    case 2:
      return practice(false);
    case 3: {
      const list = api("blueprints", "/content/exams?track=Academic");
      let exam = api("exam", "/practice/exams", {
        track: "Academic",
        blueprintId: list[0].id,
      });
      for (let n = 1; n <= 2; n++) {
        exam = api(
          "section",
          "/practice/exams/" + exam.id + "/sections/" + n + "/submit",
          { expectedRevision: exam.section.revision, answers: { q1: 0 } },
        );
      }
      ensure(exam.state === "SUBMITTED", "Exam not submitted");
      return;
    }
    case 4:
      ensure(
        api("planner", "/profile/plans", { minutes: 5 }).tasks,
        "Missing plan",
      );
      return;
    default:
      ensure(
        api("knowledge", "/content/knowledge?track=Academic&query=plural").items
          .length,
        "Missing knowledge",
      );
  }
}

export function handleSummary(data) {
  const metrics = {};
  const failures = [];
  for (const [name, metric] of Object.entries(data.metrics)) {
    if (
      !metric.thresholds &&
      ![
        "http_reqs",
        "vus",
        "warmup_latency",
        "assessment_latency",
        "iteration_duration",
      ].includes(name)
    )
      continue;
    metrics[name] = metric.values;
    for (const [rule, result] of Object.entries(metric.thresholds || {})) {
      if (!result.ok) failures.push(name + " " + rule);
    }
  }
  return {
    stdout:
      JSON.stringify({ profile: fixture.profile, metrics, failures }) + "\n",
  };
}
