#!/usr/bin/env node

/**
 * Interprets the MobilityData GTFS Validator 8.0.1 JSON output against a
 * versioned policy (Bloqueio 1 / Gate C).  The validator's own exit code only
 * means "the process finished"; it is not an opinion about the feed's
 * quality (a feed that is merely parseable can still contain hundreds of
 * ERROR-severity notices).  This module reads `report.json` (the validation
 * report) and `system_errors.json` (internal validator failures) and decides
 * whether the run is safe to treat as a policy pass.
 *
 * Both files follow the same shape, confirmed against the validator source
 * for v8.0.1 (`core/.../model/{ValidationReport,NoticeReport}.java`):
 *
 *   { "notices": [ { "code": "...", "severity": "ERROR"|"WARNING"|"INFO",
 *                     "totalNotices": 42, "sampleNotices": [...] }, ... ],
 *     "validationTimeSeconds": 12.3, "memoryUsageRecords": [...] }
 *
 * Parsing is defensive: unknown/extra fields are ignored, and a report that
 * does not even have a `notices` array is treated as missing rather than
 * crashing (fail closed - see `normalizeNotices`).
 *
 * `sampleNotices` can contain stop/trip/route IDs, filenames and coordinates,
 * so it is never read here and never included in the summary this module
 * produces; only `code`/`severity`/`totalNotices` are used.
 *
 * CLI:
 *   node scripts/gtfs-validator-report.mjs --report report.json \
 *     --policy config/gtfs-validator-policy.json \
 *     [--system-errors system_errors.json] [--output summary.json] \
 *     [--tolerance 0.10]
 *
 * Exit status is 0 when the policy accepts the report, 1 when it is
 * rejected, and 2 for CLI/IO errors.  A summary is written even for a
 * rejected report when --output is supplied.
 */

import { readFile, writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

// A notice code the validator itself uses to record an internal failure
// (e.g. a validator rule threw, or a thread ran out of memory) rather than a
// finding about the GTFS feed.  This can show up embedded in report.json's
// own notices, not only in system_errors.json, so it is always treated as a
// system error wherever it appears.
export const ALWAYS_SYSTEM_ERROR_CODES = Object.freeze(["thread_execution_error"]);

export const DEFAULT_TOLERANCE = 0.10;
export const SEVERITIES = Object.freeze(["ERROR", "WARNING", "INFO"]);

const issue = (code, message, details = undefined) => ({
  code,
  message,
  ...(details === undefined ? {} : { details })
});

/**
 * Normalizes a parsed validator JSON document into a flat, trusted list of
 * `{ code, severity, totalNotices }` entries.  Returns `null` when the
 * document is not shaped like a validator report at all (missing/renamed
 * `notices` array), which callers treat as "missing or unparsable" rather
 * than "zero notices" - those are different facts.  Individual malformed
 * entries inside an otherwise valid array are dropped rather than failing
 * the whole report, since the validator's own JSON is not user input.
 */
export function normalizeNotices(parsed) {
  if (!parsed || typeof parsed !== "object" || Array.isArray(parsed) || !Array.isArray(parsed.notices)) {
    return null;
  }
  const notices = [];
  for (const entry of parsed.notices) {
    if (!entry || typeof entry !== "object") continue;
    const code = typeof entry.code === "string" && entry.code ? entry.code : null;
    const severity = typeof entry.severity === "string" ? entry.severity.toUpperCase() : null;
    const totalNoticesRaw = Number(entry.totalNotices);
    const totalNotices = Number.isFinite(totalNoticesRaw) ? Math.max(0, Math.floor(totalNoticesRaw)) : null;
    if (!code || !SEVERITIES.includes(severity) || totalNotices === null) continue;
    notices.push({ code, severity, totalNotices });
  }
  return notices;
}

function sumTotals(notices) {
  return notices.reduce((sum, notice) => sum + notice.totalNotices, 0);
}

function bySeverity(notices, severity) {
  return notices.filter((notice) => notice.severity === severity);
}

/**
 * Evaluates a parsed `report.json` (and optional `system_errors.json`)
 * against the versioned policy.  All three inputs are already-parsed JSON
 * values (or `undefined`/`null` - see below), so this function has no I/O
 * and is trivial to unit test with small fixture objects.
 *
 * - `report`: the parsed report.json document, or `null`/`undefined` when it
 *   could not be read/parsed at all (-> VALIDATOR_REPORT_MISSING).
 * - `systemErrors`: `undefined` when there is no system_errors.json to check
 *   (file absent or empty, which the validator's own docs describe as the
 *   normal "no system errors" case); any other value is treated as the
 *   parsed content of that file, and a value that does not parse into a
 *   proper `{ notices: [...] }` shape is treated as a system error itself
 *   (fail closed) rather than silently ignored.
 * - `policy`: the versioned policy document (see
 *   config/gtfs-validator-policy.json).
 */
export function evaluateValidatorReport({ report, systemErrors, policy, tolerance } = {}) {
  const blocking = [];
  const warnings = [];

  const reportNotices = normalizeNotices(report);
  if (reportNotices === null) {
    blocking.push(issue(
      "validator_report_missing",
      "MobilityData validator report.json is missing, unreadable, or has no notices array"
    ));
    return {
      accepted: false,
      blockingIssues: blocking,
      warnings,
      summary: {
        schemaVersion: 1,
        available: false,
        counts: null,
        errors: [],
        warnings: [],
        systemErrorCodes: null
      }
    };
  }

  if (systemErrors !== undefined) {
    const systemNotices = normalizeNotices(systemErrors);
    if (systemNotices === null) {
      blocking.push(issue("validator_system_error", "validator system_errors.json exists but could not be parsed"));
    } else if (systemNotices.length > 0) {
      blocking.push(issue(
        "validator_system_error",
        `validator system_errors.json reports ${systemNotices.length} internal notice code(s)`,
        { codes: systemNotices.map((notice) => notice.code) }
      ));
    }
  }

  const embeddedSystemErrors = reportNotices.filter((notice) => ALWAYS_SYSTEM_ERROR_CODES.includes(notice.code));
  if (embeddedSystemErrors.length > 0) {
    blocking.push(issue(
      "validator_system_error",
      `report.json contains an internal validator failure notice: ${embeddedSystemErrors.map((notice) => notice.code).join(", ")}`,
      { codes: embeddedSystemErrors.map((notice) => notice.code) }
    ));
  }

  const errorNotices = bySeverity(reportNotices, "ERROR");
  const warningNotices = bySeverity(reportNotices, "WARNING");
  const infoNotices = bySeverity(reportNotices, "INFO");

  const allowedErrorCodes = policy?.allowedErrorCodes && typeof policy.allowedErrorCodes === "object"
    ? policy.allowedErrorCodes
    : {};
  const effectiveTolerance = Number.isFinite(tolerance) ? tolerance : Number(policy?.tolerance ?? DEFAULT_TOLERANCE);

  for (const notice of errorNotices) {
    const rule = allowedErrorCodes[notice.code];
    if (!rule) {
      blocking.push(issue(
        "validator_new_error_code",
        `new/unallowed ERROR notice code: ${notice.code} (${notice.totalNotices} occurrence(s))`,
        { code: notice.code, totalNotices: notice.totalNotices }
      ));
      continue;
    }
    const baselineCount = Number(rule.baselineCount ?? 0);
    // Subtract a tiny epsilon before ceiling so floating-point overshoot
    // (760 * 1.10 === 836.0000000000001 in IEEE 754) does not silently make
    // the allowance one notice stricter than the documented tolerance.
    const maxAllowed = Number.isFinite(rule.maxCount)
      ? rule.maxCount
      : Math.ceil(baselineCount * (1 + effectiveTolerance) - 1e-9);
    if (notice.totalNotices > maxAllowed) {
      blocking.push(issue(
        "validator_error_increase",
        `ERROR notice ${notice.code} increased to ${notice.totalNotices}, above the allowed ${maxAllowed} (baseline ${baselineCount})`,
        { code: notice.code, totalNotices: notice.totalNotices, baselineCount, maxAllowed }
      ));
    }
  }

  const warningTotal = sumTotals(warningNotices);
  const warningBaseline = Number(policy?.warningTotalBaseline ?? 0);
  const warningMaxRatio = Number(policy?.warningTotalMaxRatio ?? Number.POSITIVE_INFINITY);
  if (warningBaseline > 0 && Number.isFinite(warningMaxRatio) && warningTotal > warningBaseline * warningMaxRatio) {
    warnings.push({
      code: "validator_warning_total_increase",
      message: `WARNING total ${warningTotal} exceeds ${warningMaxRatio}x the baseline ${warningBaseline}`,
      details: { warningTotal, warningBaseline, warningMaxRatio }
    });
  }
  if (warningNotices.length > 0) {
    warnings.push({
      code: "validator_warning_codes",
      message: `${warningNotices.length} distinct WARNING code(s) totalling ${warningTotal} notice(s)`,
      details: { codes: warningNotices.map((notice) => ({ code: notice.code, totalNotices: notice.totalNotices })) }
    });
  }

  const summary = {
    schemaVersion: 1,
    available: true,
    counts: {
      errorCodes: errorNotices.length,
      errorTotal: sumTotals(errorNotices),
      warningCodes: warningNotices.length,
      warningTotal,
      infoCodes: infoNotices.length,
      infoTotal: sumTotals(infoNotices)
    },
    errors: errorNotices.map((notice) => ({ code: notice.code, totalNotices: notice.totalNotices })),
    warnings: warningNotices.map((notice) => ({ code: notice.code, totalNotices: notice.totalNotices })),
    systemErrorCodes: systemErrors === undefined
      ? []
      : (normalizeNotices(systemErrors) ?? []).map((notice) => notice.code)
  };

  return { accepted: blocking.length === 0, blockingIssues: blocking, warnings, summary };
}

function parseArgs(argv) {
  const values = {};
  for (let index = 0; index < argv.length; index++) {
    const arg = argv[index];
    if (!arg.startsWith("--")) throw new Error(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    if (!["report", "system-errors", "policy", "output", "tolerance"].includes(key)) {
      throw new Error(`unknown option: --${key}`);
    }
    const value = argv[++index];
    if (!value || value.startsWith("--")) throw new Error(`missing value for --${key}`);
    values[key] = value;
  }
  if (!values.report) throw new Error("--report is required");
  return values;
}

async function readJsonIfPresent(path) {
  let text;
  try {
    text = await readFile(path, "utf8");
  } catch (error) {
    if (error?.code === "ENOENT") return undefined;
    throw error;
  }
  if (text.trim() === "") return undefined;
  try {
    return JSON.parse(text);
  } catch {
    // Malformed JSON is deliberately surfaced as a value that does not look
    // like `{ notices: [...] }`, so evaluateValidatorReport treats it as an
    // unparsable/system-error condition instead of silently skipping it.
    return { unparsable: true };
  }
}

async function runCli(argv) {
  const args = parseArgs(argv);
  let report;
  let systemErrors;
  let policy;
  try {
    report = await readJsonIfPresent(resolve(args.report));
    systemErrors = args["system-errors"] ? await readJsonIfPresent(resolve(args["system-errors"])) : undefined;
    policy = args.policy ? JSON.parse(await readFile(resolve(args.policy), "utf8")) : undefined;
  } catch (error) {
    throw new Error(`cannot read validator-report input: ${error.message}`);
  }
  const result = evaluateValidatorReport({
    report,
    systemErrors,
    policy,
    tolerance: args.tolerance === undefined ? undefined : Number(args.tolerance)
  });
  const output = {
    accepted: result.accepted,
    blockingIssues: result.blockingIssues,
    warnings: result.warnings,
    summary: result.summary
  };
  const text = JSON.stringify(output, null, 2) + "\n";
  if (args.output) await writeFile(resolve(args.output), text, "utf8");
  else process.stdout.write(text);
  return result.accepted ? 0 : 1;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(`gtfs-validator-report: ${error.message}`);
    process.exitCode = 2;
  }
}
