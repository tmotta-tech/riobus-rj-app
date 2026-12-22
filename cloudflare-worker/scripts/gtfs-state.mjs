#!/usr/bin/env node

/**
 * Pure builders for the JSON contracts written to CATALOG_STORE by the GTFS
 * ingestion workflow: `gtfs:active`, `gtfs:last-check` and
 * `gtfs:last-rejection`. The Worker (`src/gtfs.ts`) owns reading and
 * validating these keys; this module owns *producing* well-formed values so
 * the workflow no longer builds them with inline heredoc JS.
 *
 * Every builder throws a descriptive `Error` on invalid input instead of
 * writing a partial/guessed record — the workflow step that calls this CLI
 * runs under `set -euo pipefail`, so a thrown error fails the job and leaves
 * the previous KV state untouched.
 *
 * CLI usage (each subcommand reads its inputs from environment variables so
 * the workflow does not need an intermediate raw-JSON file):
 *
 *   node scripts/gtfs-state.mjs active --output active.json
 *     env: GTFS_SHA256, GTFS_SIZE, GTFS_SOURCE_URL, GTFS_SOURCE_LAST_MODIFIED
 *          (empty string means "unknown"), GTFS_SOURCE_DATE_KNOWN
 *          ("true"/"false", optional), GTFS_VALIDATED_AT, GTFS_APPROVED_AT,
 *          GTFS_COUNTS_JSON (JSON object with routes/trips/stops/stopTimes/shapes)
 *
 *   node scripts/gtfs-state.mjs last-check --output last-check.json
 *     env: GTFS_LAST_CHECK_CHECKED_AT, GTFS_LAST_CHECK_OUTCOME
 *          (approved|rejected|unchanged|error),
 *          GTFS_LAST_CHECK_ACTIVE_SHA256 (empty string means null)
 *
 *   node scripts/gtfs-state.mjs rejection --output last-rejection.json
 *     env: GTFS_REJECTION_SHA256 (empty string means null),
 *          GTFS_REJECTION_CHECKED_AT, GTFS_REJECTION_REASON_CODES_JSON
 *          (JSON array of strings)
 */

import { writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

const SCHEMA_VERSION = 1;
const SHA256_RE = /^[a-f0-9]{64}$/;
const REASON_CODE_RE = /^[A-Z0-9_]{1,64}$/;
const MAX_REASON_CODES = 20;
const OUTCOMES = ["approved", "rejected", "unchanged", "error"];
const COUNT_KEYS = ["routes", "trips", "stops", "stopTimes", "shapes"];

function fail(message) {
  throw new Error(`gtfs-state: ${message}`);
}

function requireSha256(value, field) {
  if (typeof value !== "string" || !SHA256_RE.test(value.trim().toLowerCase())) {
    fail(`${field} must be a 64-character lowercase hex sha256`);
  }
  return value.trim().toLowerCase();
}

function optionalSha256(value, field) {
  if (value === null || value === undefined || value === "") return null;
  return requireSha256(value, field);
}

function requireIsoDate(value, field) {
  if (typeof value !== "string" || value.trim() === "") fail(`${field} is required`);
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) fail(`${field} is not a valid date`);
  return new Date(parsed).toISOString();
}

function optionalIsoDate(value, field) {
  if (value === null || value === undefined || value === "") return null;
  return requireIsoDate(value, field);
}

function requireSafeNonNegativeInt(value, field) {
  const number = typeof value === "number" ? value : Number(value);
  if (!Number.isSafeInteger(number) || number < 0) fail(`${field} must be a safe non-negative integer`);
  return number;
}

function requireHttpsUrl(value, field) {
  if (typeof value !== "string" || value.trim() === "") fail(`${field} is required`);
  let url;
  try {
    url = new URL(value);
  } catch {
    fail(`${field} is not a valid URL`);
    return "";
  }
  if (url.protocol !== "https:" || url.username || url.password) {
    fail(`${field} must be an https URL without embedded credentials`);
  }
  return `${url.origin}${url.pathname}`;
}

function parseBoolean(value, field) {
  if (value === undefined || value === null || value === "") return undefined;
  if (value === true || value === "true") return true;
  if (value === false || value === "false") return false;
  fail(`${field} must be a boolean`);
  return undefined;
}

/** Sanitizes candidate reason codes: uppercase, `^[A-Z0-9_]{1,64}$`, deduped, capped. */
export function sanitizeReasonCodes(codes) {
  if (!Array.isArray(codes)) return [];
  const seen = new Set();
  for (const code of codes) {
    if (seen.size >= MAX_REASON_CODES) break;
    if (typeof code !== "string") continue;
    const normalized = code.trim().toUpperCase();
    if (REASON_CODE_RE.test(normalized)) seen.add(normalized);
  }
  return [...seen];
}

export function buildCounts(counts) {
  if (typeof counts !== "object" || counts === null || Array.isArray(counts)) fail("counts must be an object");
  const result = {};
  for (const key of COUNT_KEYS) result[key] = requireSafeNonNegativeInt(counts[key], `counts.${key}`);
  return result;
}

/**
 * Builds the self-sufficient `gtfs:active` record. It carries everything
 * `/gtfs/status` needs about the currently promoted candidate, so promoting
 * it is a single KV write: the pointer is never split across two keys that
 * could disagree after a partial failure.
 *
 * `sourceLastModified` is `null` when the source did not send a usable
 * `Last-Modified`. `sourceDateKnown` records whether that absence was an
 * explicit, authorized override (`allow_unknown_source_date`) rather than a
 * silent gap, for audit; it defaults to `sourceLastModified !== null` and can
 * never be `true` while `sourceLastModified` is `null`.
 */
export function buildActiveRecord(input = {}) {
  const sourceLastModified = optionalIsoDate(input.sourceLastModified, "sourceLastModified");
  const requestedKnown = typeof input.sourceDateKnown === "string"
    ? parseBoolean(input.sourceDateKnown, "sourceDateKnown")
    : input.sourceDateKnown;
  const sourceDateKnown = requestedKnown === undefined ? sourceLastModified !== null : Boolean(requestedKnown);
  if (sourceDateKnown && sourceLastModified === null) {
    fail("sourceDateKnown cannot be true when sourceLastModified is unknown");
  }
  const size = requireSafeNonNegativeInt(input.size, "size");
  if (size <= 0) fail("size must be greater than zero");
  return {
    schemaVersion: SCHEMA_VERSION,
    sha256: requireSha256(input.sha256, "sha256"),
    size,
    sourceUrl: requireHttpsUrl(input.sourceUrl, "sourceUrl"),
    sourceLastModified,
    sourceDateKnown,
    validatedAt: requireIsoDate(input.validatedAt, "validatedAt"),
    approvedAt: requireIsoDate(input.approvedAt, "approvedAt"),
    counts: buildCounts(input.counts)
  };
}

/**
 * Builds the `gtfs:last-check` "last attempt" record. It is written *after*
 * `gtfs:active` and its failure must never corrupt the active pointer — the
 * Worker only trusts it for status purposes when `activeSha256` matches the
 * currently active sha256 (see `statusPublico` in `src/gtfs.ts`).
 */
export function buildLastCheckRecord(input = {}) {
  const outcome = typeof input.outcome === "string" ? input.outcome : "";
  if (!OUTCOMES.includes(outcome)) fail(`outcome must be one of ${OUTCOMES.join(", ")}`);
  return {
    schemaVersion: SCHEMA_VERSION,
    checkedAt: requireIsoDate(input.checkedAt, "checkedAt"),
    outcome,
    activeSha256: optionalSha256(input.activeSha256, "activeSha256")
  };
}

/**
 * Builds the `gtfs:last-rejection` record. Never touches R2 or `gtfs:active`;
 * it exists purely so `/gtfs/status` can report the last rejected candidate.
 */
export function buildRejectionRecord(input = {}) {
  const reasonCodes = sanitizeReasonCodes(input.reasonCodes);
  if (reasonCodes.length === 0) fail("reasonCodes must contain at least one valid code");
  return {
    schemaVersion: SCHEMA_VERSION,
    sha256: optionalSha256(input.sha256, "sha256"),
    checkedAt: requireIsoDate(input.checkedAt, "checkedAt"),
    reasonCodes
  };
}

function parseArgs(argv) {
  if (argv.length === 0) fail("a subcommand is required: active | last-check | rejection");
  const [kind, ...rest] = argv;
  if (!["active", "last-check", "rejection"].includes(kind)) fail(`unknown subcommand: ${kind}`);
  const values = {};
  for (let index = 0; index < rest.length; index++) {
    const arg = rest[index];
    if (!arg.startsWith("--")) fail(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    if (key !== "output") fail(`unknown option: --${key}`);
    const value = rest[++index];
    if (!value || value.startsWith("--")) fail(`missing value for --${key}`);
    values[key] = value;
  }
  if (!values.output) fail("--output is required");
  return { kind, output: values.output };
}

function buildFromEnv(kind) {
  const env = process.env;
  if (kind === "active") {
    return buildActiveRecord({
      sha256: env.GTFS_SHA256,
      size: env.GTFS_SIZE,
      sourceUrl: env.GTFS_SOURCE_URL,
      sourceLastModified: env.GTFS_SOURCE_LAST_MODIFIED,
      sourceDateKnown: env.GTFS_SOURCE_DATE_KNOWN,
      validatedAt: env.GTFS_VALIDATED_AT,
      approvedAt: env.GTFS_APPROVED_AT,
      counts: env.GTFS_COUNTS_JSON ? JSON.parse(env.GTFS_COUNTS_JSON) : {}
    });
  }
  if (kind === "last-check") {
    return buildLastCheckRecord({
      checkedAt: env.GTFS_LAST_CHECK_CHECKED_AT,
      outcome: env.GTFS_LAST_CHECK_OUTCOME,
      activeSha256: env.GTFS_LAST_CHECK_ACTIVE_SHA256
    });
  }
  return buildRejectionRecord({
    sha256: env.GTFS_REJECTION_SHA256,
    checkedAt: env.GTFS_REJECTION_CHECKED_AT,
    reasonCodes: env.GTFS_REJECTION_REASON_CODES_JSON ? JSON.parse(env.GTFS_REJECTION_REASON_CODES_JSON) : []
  });
}

async function runCli(argv) {
  const { kind, output } = parseArgs(argv);
  const record = buildFromEnv(kind);
  await writeFile(resolve(output), `${JSON.stringify(record)}\n`, { mode: 0o600 });
  return 0;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exitCode = 2;
  }
}
