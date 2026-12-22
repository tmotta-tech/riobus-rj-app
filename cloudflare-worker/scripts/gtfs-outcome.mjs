#!/usr/bin/env node

/**
 * Computes the `validate` job's public contract for the rest of the GTFS
 * ingestion workflow: a compact list
 * of blocking reason codes gathered from every gate, and a single `outcome`
 * the `publish`/`record-rejection` jobs can branch on without re-deriving
 * gate logic themselves.
 *
 * This module is pure (no I/O): the workflow step reads the audit report,
 * the validator-policy summary and the relevant step outcomes, then calls
 * `computeOutcome`. Kept separate from gtfs-audit.mjs/gtfs-validator-report.mjs
 * because it combines their results with step-level infra signals that
 * neither of those modules knows about.
 */

import { readFile, appendFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

export const REASON_CODE_PATTERN = /^[A-Z0-9_]{1,64}$/;
export const MAX_REASON_CODES = 20;
export const OUTCOMES = Object.freeze(["approved", "rejected", "unchanged", "error"]);

/** Uppercases/sanitizes an internal lowercase issue code into the public reason-code shape. */
export function normalizeReasonCode(code) {
  const upper = String(code ?? "").toUpperCase().replace(/[^A-Z0-9_]/gu, "_").replace(/_+/gu, "_").replace(/^_|_$/gu, "");
  return upper.slice(0, 64);
}

/**
 * Gathers blocking-issue codes from the audit report and the validator-policy
 * result into a deduplicated, capped, contract-shaped list. Both inputs are
 * optional so this can be called with whichever reports were actually
 * produced (e.g. the validator-policy step never ran because an earlier gate
 * already failed).
 */
export function collectReasonCodes({ auditReport, validatorPolicyResult, extraCodes = [] } = {}) {
  const codes = [];
  for (const entry of auditReport?.blockingIssues ?? []) codes.push(entry?.code);
  for (const entry of validatorPolicyResult?.blockingIssues ?? []) codes.push(entry?.code);
  for (const entry of extraCodes) codes.push(entry);

  const seen = new Set();
  const result = [];
  for (const raw of codes) {
    const normalized = normalizeReasonCode(raw);
    if (!normalized || !REASON_CODE_PATTERN.test(normalized) || seen.has(normalized)) continue;
    seen.add(normalized);
    result.push(normalized);
    if (result.length >= MAX_REASON_CODES) break;
  }
  return result;
}

/**
 * Decides the job-level `outcome`.
 *
 *   error    - an infra failure happened before any gate could reach a
 *              verdict (e.g. the download itself failed, or a gate step
 *              crashed instead of producing a clean rejection).
 *   rejected - at least one gate produced a real, reportable rejection.
 *   unchanged- every gate passed, but the audit report says the candidate's
 *              sha256 matches the currently-approved reference: nothing to
 *              promote, but not a failure either.
 *   approved - every gate passed and the candidate is new content.
 *
 * `downloadOutcome`/`verifyOutcome`/`auditOutcome`/`auditCountsOutcome`/
 * `validatorDownloadOutcome`/`validatorRunOutcome`/`validatorPolicyOutcome`
 * are the GitHub Actions step `outcome` strings ("success"/"failure"/
 * "skipped"/"cancelled"). `continue-on-error` steps report "failure" for
 * BOTH a clean rejection and a crash, so `auditReport`/`validatorPolicyResult`
 * (parsed JSON, possibly undefined/null if the file could not be read) are
 * used to tell those apart.
 */
export function computeOutcome({
  downloadOutcome,
  verifyOutcome,
  auditOutcome,
  auditReport,
  auditCountsOutcome,
  validatorDownloadOutcome,
  validatorRunOutcome,
  validatorPolicyOutcome,
  validatorPolicyResult
} = {}) {
  const isCleanAuditVerdict = auditReport && typeof auditReport === "object" && Array.isArray(auditReport.blockingIssues);
  const isCleanValidatorVerdict = validatorPolicyResult && typeof validatorPolicyResult === "object"
    && Array.isArray(validatorPolicyResult.blockingIssues);

  const extraCodes = [];
  let outcome;

  if (downloadOutcome !== "success") {
    outcome = "error";
    extraCodes.push("DOWNLOAD_FAILED");
  } else if (verifyOutcome !== "success") {
    // The cheap structural pre-checks (size/magic-bytes/path safety/required
    // tables) do not produce a JSON report; a failure here is always a
    // content-based rejection, never a crash.
    outcome = "rejected";
    extraCodes.push("CANDIDATE_STRUCTURE_REJECTED");
  } else if (auditOutcome !== "success" && !isCleanAuditVerdict) {
    outcome = "error";
    extraCodes.push("AUDIT_CRASHED");
  } else if (auditCountsOutcome !== "success" && auditOutcome === "success") {
    // The audit accepted the candidate but the contract-extraction step
    // itself failed unexpectedly: that is an infra bug, not a rejection.
    outcome = "error";
    extraCodes.push("AUDIT_COUNTS_FAILED");
  } else if (auditOutcome !== "success") {
    outcome = "rejected";
  } else if (validatorDownloadOutcome !== "success" || validatorRunOutcome !== "success") {
    // The validator process itself did not complete cleanly (as opposed to
    // completing and reporting a policy violation, handled below).
    outcome = "error";
    extraCodes.push("VALIDATOR_RUN_FAILED");
  } else if (validatorPolicyOutcome !== "success" && !isCleanValidatorVerdict) {
    outcome = "error";
    extraCodes.push("VALIDATOR_POLICY_CRASHED");
  } else if (validatorPolicyOutcome !== "success") {
    outcome = "rejected";
  } else if (auditReport?.unchanged === true) {
    outcome = "unchanged";
  } else {
    outcome = "approved";
  }

  const reasonCodes = outcome === "approved" || outcome === "unchanged"
    ? []
    : collectReasonCodes({ auditReport, validatorPolicyResult, extraCodes });

  return { outcome, reasonCodes };
}

function parseArgs(argv) {
  const values = {};
  for (let index = 0; index < argv.length; index++) {
    const arg = argv[index];
    if (!arg.startsWith("--")) throw new Error(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    const known = [
      "download-outcome", "verify-outcome", "audit-outcome", "audit-report",
      "audit-counts-outcome", "validator-download-outcome", "validator-run-outcome",
      "validator-policy-outcome", "validator-policy-report", "github-output"
    ];
    if (!known.includes(key)) throw new Error(`unknown option: --${key}`);
    const value = argv[++index];
    if (value === undefined || value.startsWith("--")) throw new Error(`missing value for --${key}`);
    values[key] = value;
  }
  return values;
}

async function readJsonIfPresent(path) {
  if (!path) return undefined;
  try {
    const text = await readFile(resolve(path), "utf8");
    return text.trim() === "" ? undefined : JSON.parse(text);
  } catch {
    return undefined;
  }
}

async function runCli(argv) {
  const args = parseArgs(argv);
  const auditReport = await readJsonIfPresent(args["audit-report"]);
  const validatorPolicyResult = await readJsonIfPresent(args["validator-policy-report"]);

  const result = computeOutcome({
    downloadOutcome: args["download-outcome"],
    verifyOutcome: args["verify-outcome"],
    auditOutcome: args["audit-outcome"],
    auditReport,
    auditCountsOutcome: args["audit-counts-outcome"],
    validatorDownloadOutcome: args["validator-download-outcome"],
    validatorRunOutcome: args["validator-run-outcome"],
    validatorPolicyOutcome: args["validator-policy-outcome"],
    validatorPolicyResult
  });

  const checkedAt = new Date().toISOString();
  const lines = [
    `outcome=${result.outcome}`,
    `reason_codes=${JSON.stringify(result.reasonCodes)}`,
    `checked_at=${checkedAt}`
  ];
  process.stdout.write(lines.join("\n") + "\n");
  if (args["github-output"]) await appendFile(resolve(args["github-output"]), lines.join("\n") + "\n");
  return 0;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(`gtfs-outcome: ${error.message}`);
    process.exitCode = 2;
  }
}
