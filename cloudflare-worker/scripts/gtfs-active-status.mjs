#!/usr/bin/env node

/**
 * Fetches the PUBLIC `/gtfs/status` endpoint of the already-deployed Worker
 * and reduces it to the two fields Gate E (frescor real) needs to raise its
 * comparison floor above the static, versioned reference in
 * `config/gtfs-freshness-policy.json`.
 *
 * Without this, once a newer feed is promoted, a candidate older than the
 * current active (but newer than the frozen static reference) would still
 * pass Gate E, because the static reference never moves on its own.
 *
 * This module is deliberately network-only-here: `gtfs-audit.mjs` never
 * performs I/O for freshness, it only reads the small JSON file this script
 * writes via `--active-status`. That keeps the auditor pure and unit
 * testable without a network mock, while this script's own fetch+validation
 * logic is exported and unit tested with an injected `fetchImpl`.
 *
 *   node scripts/gtfs-active-status.mjs --worker-url "$RIOBUS_WORKER_URL" \
 *     --output active-status.json [--timeout-ms 20000] [--max-bytes 65536]
 *
 * This CLI never fails the calling job (always exits 0): an unset
 * `RIOBUS_WORKER_URL`, a 503 "unavailable" body (legitimate before the first
 * seed), a network error, or an invalid/unparsable payload are all reported
 * as `{ available: false, warningCode: "ACTIVE_STATUS_UNAVAILABLE" }` rather
 * than thrown - the caller (gtfs-audit.mjs) falls back to the static
 * reference alone and treats this as informational, not blocking.
 */

import { writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

export const ACTIVE_STATUS_SCHEMA_VERSION = 1;
export const ACTIVE_STATUS_WARNING_CODE = "ACTIVE_STATUS_UNAVAILABLE";
export const DEFAULT_TIMEOUT_MS = 20_000;
export const DEFAULT_MAX_RESPONSE_BYTES = 64 * 1024;

const SHA256_PATTERN = /^[a-f0-9]{64}$/i;

/**
 * Validates a parsed `/gtfs/status` JSON body down to `{ sha256,
 * sourceLastModified }`. Returns `null` (never throws) for anything that
 * does not match the public contract in `cloudflare-worker/src/gtfs.ts`
 * (`GtfsPublicStatus`, `schemaVersion` 1): a mismatched schema version, a
 * malformed sha256, an unparsable date, or the legitimate `unavailable`
 * shape (`sha256: null` and `sourceLastModified: null` together, e.g.
 * before the first seed) all count as "nothing usable" for the caller to
 * fall back on, not as data to trust.
 */
export function validateActiveStatusPayload(payload) {
  if (!payload || typeof payload !== "object" || Array.isArray(payload)) return null;
  if (payload.schemaVersion !== ACTIVE_STATUS_SCHEMA_VERSION) return null;

  const rawSha256 = payload.sha256;
  if (rawSha256 !== null && !(typeof rawSha256 === "string" && SHA256_PATTERN.test(rawSha256))) return null;

  const rawLastModified = payload.sourceLastModified;
  let sourceLastModified = null;
  if (rawLastModified !== null) {
    if (typeof rawLastModified !== "string" || !Number.isFinite(Date.parse(rawLastModified))) return null;
    sourceLastModified = new Date(Date.parse(rawLastModified)).toISOString();
  }

  const sha256 = rawSha256 === null ? null : rawSha256.toLowerCase();
  if (sha256 === null && sourceLastModified === null) return null;
  return { sha256, sourceLastModified };
}

/**
 * sha256 of the last rejected candidate in the same public payload, or
 * `null`. Lets the scheduled run tell "the same file we already rejected"
 * (no news, not an alarm) apart from a newly rejected candidate.
 */
export function lastRejectedSha256Of(payload) {
  const raw = payload?.lastRejectedCandidate?.sha256;
  return typeof raw === "string" && SHA256_PATTERN.test(raw) ? raw.toLowerCase() : null;
}

async function readCappedText(response, maxResponseBytes) {
  if (!response.body) return "";
  const reader = response.body.getReader();
  const chunks = [];
  let total = 0;
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxResponseBytes) throw new Error(`response exceeds ${maxResponseBytes} bytes`);
      chunks.push(value);
    }
  } finally {
    reader.releaseLock?.();
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return new TextDecoder("utf-8").decode(merged);
}

/**
 * Fetches and validates the active status. Returns `{ ok: true, status }` on
 * success, or `{ ok: false, warningCode, reason }` for every failure mode
 * (unset/invalid URL, non-HTTPS, network error, oversized/invalid body,
 * schema mismatch) - none of these throw, matching the "never block
 * validation" requirement.
 */
export async function fetchActiveStatus({
  workerUrl,
  fetchImpl = fetch,
  timeoutMs = DEFAULT_TIMEOUT_MS,
  maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES
} = {}) {
  const unavailable = (reason) => ({ ok: false, warningCode: ACTIVE_STATUS_WARNING_CODE, reason });

  if (typeof workerUrl !== "string" || workerUrl.trim() === "") {
    return unavailable("RIOBUS_WORKER_URL is not set");
  }

  let url;
  try {
    url = new URL("/gtfs/status", workerUrl);
  } catch {
    return unavailable("RIOBUS_WORKER_URL is not a valid URL");
  }
  if (url.protocol !== "https:") return unavailable("RIOBUS_WORKER_URL must use HTTPS");

  let response;
  try {
    response = await fetchImpl(url, {
      method: "GET",
      redirect: "follow",
      signal: AbortSignal.timeout(timeoutMs),
      headers: { accept: "application/json" }
    });
  } catch (error) {
    return unavailable(`network error: ${error.message}`);
  }

  // 503 is the documented shape of "no gtfs:active pointer yet"
  // (respostaIndisponivel in src/gtfs.ts) - legitimate before the first
  // seed, so it is treated the same as any other unavailable case, not as a
  // harder failure.
  if (!response.ok && response.status !== 503) return unavailable(`HTTP ${response.status}`);

  const declaredLength = Number(response.headers.get("content-length"));
  if (Number.isFinite(declaredLength) && declaredLength > maxResponseBytes) {
    return unavailable(`Content-Length exceeds ${maxResponseBytes} bytes`);
  }

  let text;
  try {
    text = await readCappedText(response, maxResponseBytes);
  } catch (error) {
    return unavailable(error.message);
  }

  let payload;
  try {
    payload = JSON.parse(text);
  } catch (error) {
    return unavailable(`invalid JSON: ${error.message}`);
  }

  const status = validateActiveStatusPayload(payload);
  if (!status) return unavailable("response failed schema validation");
  const lastRejectedSha256 = lastRejectedSha256Of(payload);
  return lastRejectedSha256 ? { ok: true, status, lastRejectedSha256 } : { ok: true, status };
}

/**
 * Combines the static, versioned policy reference with the currently active
 * status (if any) into the floor Gate E compares against. The static
 * reference is a FLOOR that is never lowered: an absent, unusable, or
 * older-dated active status leaves it untouched. `activeStatus` (or its
 * `sourceLastModified`) may be `null`, matching `fetchActiveStatus`'s
 * unavailable case.
 */
export function resolveEffectiveFreshnessReference({ staticReference, activeStatus } = {}) {
  const base = staticReference && typeof staticReference === "object"
    ? { sha256: staticReference.sha256 ?? null, sourceLastModified: staticReference.sourceLastModified ?? null }
    : { sha256: null, sourceLastModified: null };
  if (!activeStatus || typeof activeStatus !== "object") return base;

  const staticMs = base.sourceLastModified ? Date.parse(base.sourceLastModified) : Number.NaN;
  const activeMs = activeStatus.sourceLastModified ? Date.parse(activeStatus.sourceLastModified) : Number.NaN;
  const activeIsNewer = Number.isFinite(activeMs) && (!Number.isFinite(staticMs) || activeMs > staticMs);
  if (!activeIsNewer) return base;

  return {
    sha256: activeStatus.sha256 ?? base.sha256,
    sourceLastModified: activeStatus.sourceLastModified
  };
}

function parseArgs(argv) {
  const values = {};
  for (let index = 0; index < argv.length; index++) {
    const arg = argv[index];
    if (!arg.startsWith("--")) throw new Error(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    if (!["worker-url", "output", "timeout-ms", "max-bytes"].includes(key)) {
      throw new Error(`unknown option: --${key}`);
    }
    const value = argv[++index];
    if (value === undefined || value.startsWith("--")) throw new Error(`missing value for --${key}`);
    values[key] = value;
  }
  return values;
}

async function runCli(argv) {
  const args = parseArgs(argv);
  const result = await fetchActiveStatus({
    workerUrl: args["worker-url"],
    timeoutMs: args["timeout-ms"] === undefined ? undefined : Number(args["timeout-ms"]),
    maxResponseBytes: args["max-bytes"] === undefined ? undefined : Number(args["max-bytes"])
  });

  const payload = result.ok
    ? {
      schemaVersion: ACTIVE_STATUS_SCHEMA_VERSION,
      available: true,
      sha256: result.status.sha256,
      sourceLastModified: result.status.sourceLastModified,
      lastRejectedSha256: result.lastRejectedSha256 ?? null
    }
    : {
      schemaVersion: ACTIVE_STATUS_SCHEMA_VERSION,
      available: false,
      sha256: null,
      sourceLastModified: null,
      warningCode: result.warningCode,
      reason: result.reason
    };

  if (!result.ok) console.warn(`::warning::${ACTIVE_STATUS_WARNING_CODE}: ${result.reason}`);
  const output = JSON.stringify(payload, null, 2) + "\n";
  if (args.output) await writeFile(resolve(args.output), output, "utf8");
  else process.stdout.write(output);
  // Never fails the caller: an unavailable active status is a legitimate,
  // non-blocking state handled by gtfs-audit.mjs falling back to the static
  // freshness reference (see module doc above).
  return 0;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(`gtfs-active-status: ${error.message}`);
    process.exitCode = 2;
  }
}
