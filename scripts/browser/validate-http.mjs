import {
  readFileSync,
  readdirSync,
  mkdtempSync,
  writeFileSync,
  rmSync,
} from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { tmpdir } from "node:os";
import { spawnSync } from "node:child_process";
const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
const contracts = join(root, "contracts/openapi");
const allowed = new Set(
  readdirSync(contracts).filter((name) => name.endsWith(".json")),
);

export function validateHttp(fixtures, { negative = false } = {}) {
  const temp = mkdtempSync(join(tmpdir(), "bandup-m8-contract-"));
  try {
    const documents = new Map(
      [...allowed].map((name) => [
        name,
        JSON.parse(readFileSync(join(contracts, name), "utf8")),
      ]),
    );
    const selected = new Set();
    for (const [index, fixture] of fixtures.entries()) {
      if (!allowed.has(fixture.spec))
        throw new Error("Unknown contract fixture specification");
      const doc = documents.get(fixture.spec);
      const media =
        doc.paths[fixture.path]?.[fixture.method ?? "get"]?.responses[
          String(fixture.status ?? 200)
        ]?.content?.[fixture.contentType ?? "application/json"];
      if (!media?.schema)
        throw new Error(
          `Missing response schema: ${fixture.spec} ${fixture.path}`,
        );
      media.examples ??= {};
      media.examples[`actual_${index}`] = { value: fixture.body };
      selected.add(fixture.spec);
    }
    for (const [name, doc] of documents)
      writeFileSync(join(temp, name), JSON.stringify(doc));
    const config = join(temp, "redocly.yaml");
    writeFileSync(
      config,
      JSON.stringify({
        extends: ["minimal"],
        rules: {
          "no-invalid-media-type-examples": {
            severity: "error",
            allowAdditionalProperties: false,
          },
        },
      }),
    );
    const failures = [];
    for (const spec of selected) {
      // Redocly emits one JSON document per specification, not one aggregate JSON value.
      const run = spawnSync(
        process.execPath,
        [
          join(root, "scripts/browser/node_modules/@redocly/cli/bin/cli.js"),
          "lint",
          "--format=json",
          "--config",
          config,
          join(temp, spec),
        ],
        {
          cwd: temp,
          env: {
            PATH: process.env.PATH,
            HOME: process.env.HOME,
            REDOCLY_TELEMETRY: "off",
          },
          encoding: "utf8",
          timeout: 60000,
          maxBuffer: 4000000,
        },
      );
      if (run.error || run.status === null)
        throw new Error("Contract validator did not execute");
      let diagnostics;
      try {
        diagnostics = JSON.parse(run.stdout);
      } catch {
        throw new Error("Contract validator returned unreadable diagnostics");
      }
      const problems = diagnostics.problems ?? [];
      if (negative) {
        if (
          run.status === 0 ||
          !problems.some(
            (p) =>
              p.ruleId === "no-invalid-media-type-examples" &&
              p.severity === "error",
          )
        )
          throw new Error(
            "Contract validator failed without rejecting the invalid DTO",
          );
        return;
      }
      if (run.status !== 0)
        failures.push({
          spec,
          issues: problems
            .filter((p) => p.severity === "error")
            .map((p) => ({
              rule: p.ruleId,
              locations: p.location?.map((l) => l.pointer),
              // Only schema field names, never raw diagnostics or captured response values.
              requiredField: p.message?.match(
                /required property ['"]([a-zA-Z][a-zA-Z0-9_]{0,60})['"]/,
              )?.[1],
            })),
        });
    }
    if (failures.length)
      throw new Error(
        `Actual HTTP contract mismatch: ${JSON.stringify(failures)}`,
      );
    console.log(
      `PASS M8 actual HTTP DTOs: ${fixtures.length} samples against ${selected.size} executable OpenAPI specifications`,
    );
  } finally {
    rmSync(temp, { recursive: true, force: true });
  }
}
if (process.argv.includes("--self-test")) {
  validateHttp([
    {
      spec: "profile-v1.json",
      path: "/admin/me/permissions",
      body: { roles: [], permissions: [] },
    },
  ]);
  validateHttp(
    [{ spec: "profile-v1.json", path: "/profile/me", body: { name: 123 } }],
    { negative: true },
  );
  console.log("PASS M8 contract validator rejects malformed typed DTOs");
} else if (
  process.argv[1] &&
  resolve(process.argv[1]) === fileURLToPath(import.meta.url)
) {
  const input = await new Promise((resolve) => {
    let text = "";
    process.stdin.setEncoding("utf8");
    process.stdin.on("data", (value) => (text += value));
    process.stdin.on("end", () => resolve(text));
  });
  validateHttp(JSON.parse(input));
}
