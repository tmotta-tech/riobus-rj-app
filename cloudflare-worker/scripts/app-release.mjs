#!/usr/bin/env node

/**
 * Pure builders/parsers for the Android self-update publishing pipeline
 * (.github/workflows/ci.yml, job `publish-app-update`). Mirrors the shape of
 * scripts/gtfs-state.mjs: every function throws a descriptive `Error` on
 * invalid input instead of writing a partial/guessed record, and the
 * workflow step that calls this CLI runs under `set -euo pipefail`, so a
 * thrown error fails the job and leaves KV/R2 untouched.
 *
 * The Worker's own read-side validation lives in src/app-update.ts
 * (`validarManifestoApp`); `buildAppManifest` here applies the SAME rules
 * when WRITING `app:latest`, so a record this script accepts is always one
 * the Worker will also accept.
 *
 * CLI usage:
 *
 *   node scripts/app-release.mjs parse-badging --input badging.txt --output parsed.json
 *     Parses `aapt2 dump badging <apk>` text output into
 *     { versionCode, versionName, minSdk }.
 *
 *   node scripts/app-release.mjs verify-cert --input apksigner.txt --expected <sha256hex>
 *     Parses `apksigner verify --print-certs` text output and fails
 *     (non-zero exit) unless one of the signer SHA-256 certificate digests
 *     equals --expected.
 *
 *   node scripts/app-release.mjs build-manifest --output active.json
 *     env: APP_VERSION_CODE, APP_VERSION_NAME, APP_SHA256, APP_SIZE,
 *          APP_MIN_SDK, APP_PUBLISHED_AT, APP_NOTES (optional, raw and
 *          untrusted — sanitized here, never interpolated into shell),
 *          APP_CURRENT_VERSION_CODE (empty string when there is no current
 *          `app:latest` pointer yet)
 */

import { readFile, writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

const SCHEMA_VERSION = 1;
const SHA256_RE = /^[a-f0-9]{64}$/;
const MAX_VERSION_NAME_LENGTH = 32;
const MAX_NOTES_LENGTH = 500;
const MAX_APK_SIZE_BYTES = 150 * 1024 * 1024;

function fail(message) {
  throw new Error(`app-release: ${message}`);
}

function requireSha256(value, field) {
  if (typeof value !== "string" || !SHA256_RE.test(value.trim().toLowerCase())) {
    fail(`${field} must be a 64-character lowercase hex sha256`);
  }
  return value.trim().toLowerCase();
}

function requireIsoDate(value, field) {
  if (typeof value !== "string" || value.trim() === "") fail(`${field} is required`);
  const parsed = Date.parse(value);
  if (!Number.isFinite(parsed)) fail(`${field} is not a valid date`);
  return new Date(parsed).toISOString();
}

function requirePositiveSafeInt(value, field) {
  const number = typeof value === "number" ? value : Number(value);
  if (!Number.isSafeInteger(number) || number <= 0) fail(`${field} must be a positive safe integer`);
  return number;
}

function requireVersionName(value) {
  if (typeof value !== "string") fail("versionName must be a string");
  const trimmed = value.trim();
  if (!trimmed) fail("versionName must not be empty");
  if (trimmed.length > MAX_VERSION_NAME_LENGTH) fail(`versionName must be at most ${MAX_VERSION_NAME_LENGTH} characters`);
  return trimmed;
}

/**
 * Notes are free-form human input (an optional workflow_dispatch string), so
 * this TRUNCATES rather than rejects — a too-long release note should never
 * abort an otherwise-valid publish. Returns `null` for empty/absent input,
 * matching the Worker's "string <= 500 chars, or null" contract field.
 */
export function sanitizeReleaseNotes(value) {
  if (value === null || value === undefined) return null;
  if (typeof value !== "string") fail("notes must be a string when provided");
  const trimmed = value.trim();
  if (!trimmed) return null;
  return trimmed.length > MAX_NOTES_LENGTH ? trimmed.slice(0, MAX_NOTES_LENGTH) : trimmed;
}

/**
 * Builds the `app:latest` record written to CATALOG_STORE. Field-for-field
 * the same validation as `validarManifestoApp` in src/app-update.ts (minus
 * `url`, which the Worker derives from `sha256`).
 */
export function buildAppManifest(input = {}) {
  return {
    schemaVersion: SCHEMA_VERSION,
    versionCode: requirePositiveSafeInt(input.versionCode, "versionCode"),
    versionName: requireVersionName(input.versionName),
    sha256: requireSha256(input.sha256, "sha256"),
    size: (() => {
      const size = requirePositiveSafeInt(input.size, "size");
      if (size > MAX_APK_SIZE_BYTES) fail(`size must be at most ${MAX_APK_SIZE_BYTES} bytes`);
      return size;
    })(),
    minSdk: requirePositiveSafeInt(input.minSdk, "minSdk"),
    publishedAt: requireIsoDate(input.publishedAt, "publishedAt"),
    notes: sanitizeReleaseNotes(input.notes ?? null)
  };
}

/**
 * Refuses a publish that would not strictly increase versionCode — the
 * Android contract this Worker serves relies on the client refusing to ever
 * "update" into a lower versionCode, so a rollback is always a NEW,
 * higher-versionCode publish built from the good commit, never a KV write
 * that reuses an old versionCode.
 */
export function assertVersionCodeIncreases(newVersionCode, currentVersionCode) {
  const next = requirePositiveSafeInt(newVersionCode, "versionCode");
  if (currentVersionCode === null || currentVersionCode === undefined || currentVersionCode === "") return next;
  const current = requirePositiveSafeInt(currentVersionCode, "currentVersionCode");
  if (next <= current) {
    fail(`versionCode ${next} does not strictly increase over the current active versionCode ${current}`);
  }
  return next;
}

/**
 * Parses `aapt2 dump badging <apk>` text output. Only the handful of fields
 * the publish pipeline needs are extracted; everything else in that (large,
 * loosely-specified) output is ignored.
 */
export function parseAaptBadging(text) {
  if (typeof text !== "string" || !text.trim()) fail("aapt2 badging output is empty");
  const packageLine = /^package:\s.*$/m.exec(text)?.[0] ?? "";
  const versionCodeMatch = /versionCode='(\d+)'/.exec(packageLine);
  const versionNameMatch = /versionName='([^']*)'/.exec(packageLine);
  // aapt2 36.x emits minSdkVersion; older versions emit sdkVersion.
  const minSdkValues = [...text.matchAll(/^(?:minSdkVersion|sdkVersion):'(\d+)'/gm)]
    .map((match) => match[1]);
  if (!versionCodeMatch) fail("aapt2 badging output has no versionCode");
  if (!versionNameMatch) fail("aapt2 badging output has no versionName");
  if (minSdkValues.length === 0) fail("aapt2 badging output has no minSdkVersion or sdkVersion");
  if (new Set(minSdkValues).size !== 1) fail("aapt2 badging output has conflicting minSdk values");
  return {
    versionCode: requirePositiveSafeInt(versionCodeMatch[1], "versionCode"),
    versionName: requireVersionName(versionNameMatch[1]),
    minSdk: requirePositiveSafeInt(minSdkValues[0], "minSdk")
  };
}

/**
 * Extracts every signer SHA-256 certificate digest from
 * `apksigner verify --print-certs` text output (one per `Signer #N
 * certificate SHA-256 digest: <hex>` line), lowercased and de-duplicated.
 */
export function parseApksignerCertificateDigests(text) {
  if (typeof text !== "string" || !text.trim()) fail("apksigner output is empty");
  const digests = new Set();
  const re = /certificate SHA-256 digest:\s*([0-9a-fA-F:]+)/g;
  let match;
  while ((match = re.exec(text)) !== null) {
    digests.add(match[1].replace(/:/g, "").toLowerCase());
  }
  if (digests.size === 0) fail("apksigner output has no SHA-256 certificate digest");
  return [...digests];
}

/**
 * Fails unless `expectedSha256` (the repo variable
 * RIOBUS_RELEASE_CERT_SHA256) matches one of the digests apksigner printed —
 * this is what stops the pipeline from ever publishing an APK signed by an
 * unexpected key.
 */
export function assertCertificateMatches(apksignerOutput, expectedSha256) {
  if (typeof expectedSha256 !== "string" || !SHA256_RE.test(expectedSha256.trim().toLowerCase())) {
    fail("expected certificate sha256 (RIOBUS_RELEASE_CERT_SHA256) is missing or malformed");
  }
  const expected = expectedSha256.trim().toLowerCase();
  const digests = parseApksignerCertificateDigests(apksignerOutput);
  if (!digests.includes(expected)) {
    fail(`signing certificate SHA-256 (${digests.join(", ")}) does not match RIOBUS_RELEASE_CERT_SHA256`);
  }
  return expected;
}

function parseArgs(argv) {
  if (argv.length === 0) fail("a subcommand is required: parse-badging | verify-cert | build-manifest");
  const [command, ...rest] = argv;
  if (!["parse-badging", "verify-cert", "build-manifest"].includes(command)) fail(`unknown subcommand: ${command}`);
  const values = {};
  for (let index = 0; index < rest.length; index++) {
    const arg = rest[index];
    if (!arg.startsWith("--")) fail(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    const value = rest[++index];
    if (value === undefined || value.startsWith("--")) fail(`missing value for --${key}`);
    values[key] = value;
  }
  return { command, values };
}

async function runCli(argv) {
  const { command, values } = parseArgs(argv);

  if (command === "parse-badging") {
    if (!values.input) fail("--input is required");
    if (!values.output) fail("--output is required");
    const text = await readFile(resolve(values.input), "utf8");
    const parsed = parseAaptBadging(text);
    await writeFile(resolve(values.output), `${JSON.stringify(parsed)}\n`, { mode: 0o600 });
    return 0;
  }

  if (command === "verify-cert") {
    if (!values.input) fail("--input is required");
    if (!values.expected) fail("--expected is required");
    const text = await readFile(resolve(values.input), "utf8");
    const matched = assertCertificateMatches(text, values.expected);
    console.log(`app-release: signing certificate verified (sha256=${matched})`);
    return 0;
  }

  // build-manifest
  if (!values.output) fail("--output is required");
  const env = process.env;
  const manifest = buildAppManifest({
    versionCode: env.APP_VERSION_CODE,
    versionName: env.APP_VERSION_NAME,
    sha256: env.APP_SHA256,
    size: env.APP_SIZE,
    minSdk: env.APP_MIN_SDK,
    publishedAt: env.APP_PUBLISHED_AT,
    notes: env.APP_NOTES ?? null
  });
  assertVersionCodeIncreases(manifest.versionCode, env.APP_CURRENT_VERSION_CODE ?? "");
  await writeFile(resolve(values.output), `${JSON.stringify(manifest)}\n`, { mode: 0o600 });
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
