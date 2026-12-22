#!/usr/bin/env node

/**
 * Deterministic Phase 1 audit for a candidate GTFS ZIP.
 *
 * The module deliberately has no project or Cloudflare dependencies.  It can
 * be imported by tests and by the future ingestion Worker, or run directly:
 *
 *   node scripts/gtfs-audit.mjs --candidate candidate.zip --output report.json \
 *     [--baseline baseline.json] [--live-codes live-codes.txt] \
 *     [--aliases aliases.json] [--max-drop 0.10] [--min-coverage 0.95] \
 *     [--source-metadata gtfs-source-metadata.json] [--freshness-policy freshness-policy.json] \
 *     [--allow-missing-last-modified true] [--active-status active-status.json]
 *
 * Exit status is 0 when the candidate passes all blocking checks, 1 when it
 * is rejected, and 2 for CLI/IO errors.  A report is written even for a
 * rejected candidate when --output is supplied.
 *
 * --source-metadata/--freshness-policy activate Gate E (frescor real): they
 * are optional so existing callers that never pass them keep auditing purely
 * on ZIP/GTFS content, without any freshness opinion.
 *
 * --active-status is the small `{ available, sha256, sourceLastModified,
 * warningCode? }` file written by `scripts/gtfs-active-status.mjs` from the
 * PUBLIC `/gtfs/status` endpoint.  It never performs I/O itself: a missing or
 * unreadable file is silently treated as "no active status" (the static
 * freshness-policy reference is used untouched), keeping this module pure
 * and unit testable without a network mock.
 */

import { readFile, writeFile } from "node:fs/promises";
import { resolve } from "node:path";
import { inflateRawSync } from "node:zlib";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";
import { resolveEffectiveFreshnessReference, ACTIVE_STATUS_WARNING_CODE } from "./gtfs-active-status.mjs";

export const REQUIRED_FILES = Object.freeze([
  "agency.txt",
  "routes.txt",
  "trips.txt",
  "stops.txt",
  "stop_times.txt",
  "shapes.txt"
]);

// Public regression counts match the Worker status contract.  `shapes` is
// unique shape_id count, not the number of points in shapes.txt.
export const COUNT_KEYS = Object.freeze([
  "routes",
  "trips",
  "stops",
  "stopTimes",
  "shapes",
]);

export const ROW_KEYS = Object.freeze([
  "agency",
  "routes",
  "trips",
  "stops",
  "stop_times",
  "shapes",
  "calendar",
  "calendar_dates"
]);

export const DEFAULT_MAX_DROP_RATIO = 0.10;
export const DEFAULT_MIN_COVERAGE = 0.95;
export const MAX_ZIP_ENTRIES = 4096;
export const MAX_ENTRY_UNCOMPRESSED_BYTES = 128 * 1024 * 1024;
export const MAX_TOTAL_UNCOMPRESSED_BYTES = 256 * 1024 * 1024;
export const MAX_COMPRESSION_RATIO = 100;
export const DEFAULT_STALE_AFTER_DAYS = 45;
/** Days before `feed_end_date` at which the expiry warning escalates. */
export const FEED_EXPIRY_THRESHOLDS_DAYS = Object.freeze([7, 14, 30]);

const EOCD_SIGNATURE = 0x06054b50;
const CENTRAL_SIGNATURE = 0x02014b50;
const LOCAL_SIGNATURE = 0x04034b50;
const MAX_EOCD_SEARCH = 65_557;

const issue = (code, message, details = undefined) => ({
  code,
  message,
  ...(details === undefined ? {} : { details })
});

/**
 * Raised when a ZIP entry's real Deflate expansion would exceed the size its
 * own headers declared (or the absolute per-entry/total caps). Node/workerd
 * abort the inflate mid-stream via `maxOutputLength` instead of finishing an
 * attacker-controlled expansion, so this is thrown before large amounts of
 * memory or CPU are spent - it is distinguished from a generic corrupt/invalid
 * ZIP so callers can report a specific, non-crashing rejection reason.
 */
export class ZipExpansionLimitError extends Error {
  constructor(message) {
    super(message);
    this.name = "ZipExpansionLimitError";
    this.code = "zip_expansion_limit";
  }
}

const textDecoder = new TextDecoder("utf-8", { fatal: true });

function asBytes(input) {
  if (input instanceof Uint8Array) return input;
  if (input instanceof ArrayBuffer) return new Uint8Array(input);
  if (ArrayBuffer.isView(input)) {
    return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
  }
  if (typeof input === "string") return new TextEncoder().encode(input);
  throw new TypeError("candidate must be a Uint8Array, ArrayBuffer, or string");
}

function signature(bytes, offset) {
  return (bytes[offset] ?? 0)
    | ((bytes[offset + 1] ?? 0) << 8)
    | ((bytes[offset + 2] ?? 0) << 16)
    | ((bytes[offset + 3] ?? 0) << 24);
}

function u16(bytes, offset) {
  return bytes[offset] | (bytes[offset + 1] << 8);
}

function u32(bytes, offset) {
  return (bytes[offset]
    | (bytes[offset + 1] << 8)
    | (bytes[offset + 2] << 16)
    | (bytes[offset + 3] << 24)) >>> 0;
}

function hasRange(bytes, offset, length) {
  return Number.isSafeInteger(offset)
    && Number.isSafeInteger(length)
    && offset >= 0
    && length >= 0
    && offset <= bytes.byteLength
    && length <= bytes.byteLength - offset;
}

function crc32(bytes) {
  let crc = 0xffffffff;
  for (const byte of bytes) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit++) {
      crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
    }
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function decodeName(bytes, offset, length, utf8) {
  if (!hasRange(bytes, offset, length)) throw new Error("ZIP filename exceeds archive");
  const raw = bytes.subarray(offset, offset + length);
  if (utf8) return textDecoder.decode(raw);
  // GTFS file names are ASCII.  Decode legacy ZIP names conservatively while
  // preserving every byte; this also lets the safety checks see separators.
  return Array.from(raw, (byte) => String.fromCharCode(byte)).join("");
}

function assertSafePath(name) {
  if (!name || name.includes("\0") || /[\u0000-\u001f]/u.test(name)) {
    throw new Error(`unsafe ZIP path: ${JSON.stringify(name)}`);
  }
  const slashName = name.replaceAll("\\", "/");
  if (slashName.startsWith("/") || /^[A-Za-z]:/u.test(slashName)) {
    throw new Error(`unsafe ZIP path: ${name}`);
  }
  if (slashName.split("/").some((part) => part === "..")) {
    throw new Error(`unsafe ZIP path: ${name}`);
  }
  return slashName;
}

function findEndOfCentralDirectory(bytes) {
  const start = Math.max(0, bytes.byteLength - MAX_EOCD_SEARCH);
  for (let offset = bytes.byteLength - 22; offset >= start; offset--) {
    if (signature(bytes, offset) === EOCD_SIGNATURE) {
      if (!hasRange(bytes, offset, 22)) continue;
      const commentLength = u16(bytes, offset + 20);
      if (offset + 22 + commentLength !== bytes.byteLength) continue;
      return offset;
    }
  }
  throw new Error("ZIP end-of-central-directory record not found");
}

/**
 * Read a small ZIP archive without extracting to disk.  ZIP64 is deliberately
 * rejected in Phase 1 because the candidate feeds are ordinary ZIP32 files;
 * accepting a format we cannot fully bound would weaken path/size checks.
 */
export function readZipEntries(input) {
  const bytes = asBytes(input);
  if (bytes.byteLength < 4 || signature(bytes, 0) !== LOCAL_SIGNATURE) {
    throw new Error("candidate is not a ZIP archive");
  }

  const eocd = findEndOfCentralDirectory(bytes);
  const disk = u16(bytes, eocd + 4);
  const centralDisk = u16(bytes, eocd + 6);
  const entriesOnDisk = u16(bytes, eocd + 8);
  const entries = u16(bytes, eocd + 10);
  const centralSize = u32(bytes, eocd + 12);
  const centralOffset = u32(bytes, eocd + 16);
  if (disk !== 0 || centralDisk !== 0 || entriesOnDisk !== entries) {
    throw new Error("multi-disk ZIP archives are not supported");
  }
  if (entries === 0 || entries === 0xffff || centralSize === 0xffffffff || centralOffset === 0xffffffff) {
    throw new Error("empty or ZIP64 ZIP archive is not supported");
  }
  if (entries > MAX_ZIP_ENTRIES) throw new Error(`ZIP contains too many entries: ${entries}`);
  if (!hasRange(bytes, centralOffset, centralSize) || centralOffset + centralSize > eocd) {
    throw new Error("ZIP central directory exceeds archive");
  }

  const result = new Map();
  let totalUncompressedSize = 0;
  let actualTotalUncompressedSize = 0;
  let cursor = centralOffset;
  for (let index = 0; index < entries; index++) {
    if (!hasRange(bytes, cursor, 46) || signature(bytes, cursor) !== CENTRAL_SIGNATURE) {
      throw new Error("corrupted ZIP central directory");
    }
    const flags = u16(bytes, cursor + 8);
    const method = u16(bytes, cursor + 10);
    const crc = u32(bytes, cursor + 16);
    const compressedSize = u32(bytes, cursor + 20);
    const uncompressedSize = u32(bytes, cursor + 24);
    const filenameLength = u16(bytes, cursor + 28);
    const extraLength = u16(bytes, cursor + 30);
    const commentLength = u16(bytes, cursor + 32);
    const localOffset = u32(bytes, cursor + 42);
    const recordLength = 46 + filenameLength + extraLength + commentLength;
    if (!hasRange(bytes, cursor, recordLength)) throw new Error("corrupted ZIP central directory");
    const rawName = decodeName(bytes, cursor + 46, filenameLength, Boolean(flags & 0x800));
    const name = assertSafePath(rawName);
    cursor += recordLength;

    // Directory entries are harmless, but are not GTFS tables.
    if (name.endsWith("/")) continue;
    if (result.has(name)) throw new Error(`duplicate ZIP path: ${name}`);
    if (flags & 1) throw new Error(`encrypted ZIP entry is not supported: ${name}`);
    if (uncompressedSize > MAX_ENTRY_UNCOMPRESSED_BYTES) {
      throw new Error(`ZIP entry is too large after decompression: ${name}`);
    }
    totalUncompressedSize += uncompressedSize;
    if (totalUncompressedSize > MAX_TOTAL_UNCOMPRESSED_BYTES) {
      throw new Error("ZIP exceeds total uncompressed size limit");
    }
    const compressionRatio = uncompressedSize / Math.max(1, compressedSize);
    if (compressionRatio > MAX_COMPRESSION_RATIO) {
      throw new Error(`ZIP entry compression ratio is too high: ${name}`);
    }
    if (!hasRange(bytes, localOffset, 30) || signature(bytes, localOffset) !== LOCAL_SIGNATURE) {
      throw new Error(`corrupted ZIP local header: ${name}`);
    }
    const localFilenameLength = u16(bytes, localOffset + 26);
    const localExtraLength = u16(bytes, localOffset + 28);
    if (!hasRange(bytes, localOffset + 30, localFilenameLength + localExtraLength)) {
      throw new Error(`corrupted ZIP local header: ${name}`);
    }
    const localName = assertSafePath(decodeName(bytes, localOffset + 30, localFilenameLength, Boolean(flags & 0x800)));
    if (localName !== name) throw new Error(`ZIP local/central filename mismatch: ${name}`);
    const dataOffset = localOffset + 30 + localFilenameLength + localExtraLength;
    if (!hasRange(bytes, dataOffset, compressedSize)) {
      throw new Error(`ZIP entry exceeds archive: ${name}`);
    }
    const compressed = bytes.subarray(dataOffset, dataOffset + compressedSize);
    let content;
    if (method === 0) {
      content = compressed;
    } else if (method === 8) {
      // The declared uncompressed size above is untrusted input: a hostile
      // ZIP can declare a small size while its Deflate stream really expands
      // to something far larger.  Bound the REAL inflate output at the
      // declared size (already capped by MAX_ENTRY_UNCOMPRESSED_BYTES) so
      // Node/workerd abort the expansion mid-stream instead of materializing
      // an attacker-chosen amount of memory.  `uncompressedSize` can be 0,
      // and `maxOutputLength` must be >= 1, hence the floor.
      const maxOutputLength = Math.min(Math.max(uncompressedSize, 1), MAX_ENTRY_UNCOMPRESSED_BYTES);
      try {
        content = inflateRawSync(compressed, { maxOutputLength });
      } catch (error) {
        // A RangeError here means the real output exceeded the allowed
        // bound (Node's ERR_BUFFER_TOO_LARGE, or workerd's "Memory limit
        // exceeded" - both are RangeError instances with no shared `code`
        // across the two runtimes).  Any other error is a genuinely corrupt
        // Deflate stream, not an expansion attack.
        if (error instanceof RangeError) {
          throw new ZipExpansionLimitError(
            `ZIP entry ${name} inflates past its declared/allowed expansion limit (possible zip bomb)`
          );
        }
        throw new Error(`cannot decompress ZIP entry ${name}: ${error.message}`);
      }
    } else {
      throw new Error(`unsupported ZIP compression method ${method}`);
    }
    if (content.byteLength !== uncompressedSize || crc32(content) !== crc) {
      throw new Error(`corrupted ZIP entry: ${name}`);
    }
    // Defense in depth: re-check the running total against the REAL bytes
    // produced, not just the declared sizes summed above. By construction
    // this can never exceed the declared-based total once maxOutputLength is
    // enforced per entry, but it keeps the guarantee explicit and independent
    // of the per-entry mechanism.
    actualTotalUncompressedSize += content.byteLength;
    if (actualTotalUncompressedSize > MAX_TOTAL_UNCOMPRESSED_BYTES) {
      throw new ZipExpansionLimitError("ZIP exceeds total uncompressed size limit after decompression");
    }
    result.set(name, new Uint8Array(content));
  }
  if (cursor !== centralOffset + centralSize) throw new Error("corrupted ZIP central directory size");
  return result;
}

function decodeTable(bytes, filename) {
  let text;
  try {
    text = textDecoder.decode(bytes).replace(/^\ufeff/u, "");
  } catch {
    throw new Error(`GTFS file is not valid UTF-8: ${filename}`);
  }
  return text;
}

/** Parse RFC4180-style CSV sufficiently for GTFS (including quoted commas). */
export function parseGtfsCsv(text, filename = "table.txt") {
  const rows = [];
  let row = [];
  let field = "";
  let quoted = false;
  for (let index = 0; index < text.length; index++) {
    const char = text[index];
    if (quoted) {
      if (char === '"') {
        if (text[index + 1] === '"') {
          field += '"';
          index++;
        } else {
          quoted = false;
        }
      } else {
        field += char;
      }
    } else if (char === '"' && field.length === 0) {
      quoted = true;
    } else if (char === ",") {
      row.push(field);
      field = "";
    } else if (char === "\n") {
      row.push(field.endsWith("\r") ? field.slice(0, -1) : field);
      if (row.some((value) => value !== "")) rows.push(row);
      row = [];
      field = "";
    } else {
      field += char;
    }
  }
  if (quoted) throw new Error(`unterminated CSV quote: ${filename}`);
  if (field.length > 0 || row.length > 0) {
    row.push(field.endsWith("\r") ? field.slice(0, -1) : field);
    if (row.some((value) => value !== "")) rows.push(row);
  }
  if (rows.length === 0) throw new Error(`empty GTFS table: ${filename}`);
  const headers = rows[0].map((header) => header.trim());
  if (headers.some((header) => !header)) throw new Error(`invalid GTFS header: ${filename}`);
  if (new Set(headers).size !== headers.length) throw new Error(`duplicate GTFS header: ${filename}`);
  const records = rows.slice(1).map((values) => Object.fromEntries(headers.map((header, index) => [header, values[index] ?? ""])));
  return { headers, records };
}

export function normalizeRouteShortName(value) {
  return String(value ?? "").trim().replace(/\s+/gu, " ").toUpperCase();
}

function finiteCount(value) {
  return Number.isFinite(value) && value >= 0 ? Math.floor(value) : null;
}

function normalizeBaseline(baseline) {
  if (!baseline || typeof baseline !== "object") return {};
  const candidate = baseline.counts && typeof baseline.counts === "object" ? baseline.counts : baseline;
  const aliases = { stop_times: "stopTimes" };
  return Object.fromEntries(COUNT_KEYS
    .map((key) => [key, finiteCount(candidate[key] ?? candidate[Object.entries(aliases).find(([, canonical]) => canonical === key)?.[0]])])
    .filter(([, value]) => value != null));
}

function normalizeAliases(aliases) {
  if (!aliases || typeof aliases !== "object") return new Map();
  const source = aliases.aliases && typeof aliases.aliases === "object" ? aliases.aliases : aliases;
  const map = new Map();
  for (const [observed, target] of Object.entries(source)) {
    const key = normalizeRouteShortName(observed);
    const targets = Array.isArray(target) ? target : [target];
    const normalized = targets.map(normalizeRouteShortName).filter(Boolean);
    if (key && normalized.length) map.set(key, normalized);
  }
  return map;
}

function normalizeOptions(options = {}) {
  const maxDropRatio = Number(options.maxDropRatio ?? DEFAULT_MAX_DROP_RATIO);
  const minCoverage = Number(options.minCoverage ?? DEFAULT_MIN_COVERAGE);
  if (!(maxDropRatio >= 0 && maxDropRatio < 1)) throw new RangeError("maxDropRatio must be between 0 and 1");
  if (!(minCoverage >= 0 && minCoverage <= 1)) throw new RangeError("minCoverage must be between 0 and 1");
  const liveCodes = [...new Set((options.liveCodes ?? []).map(normalizeRouteShortName).filter(Boolean))].sort();
  const staleAfterDays = Number(options.staleAfterDays ?? options.freshnessPolicy?.staleAfterDays ?? DEFAULT_STALE_AFTER_DAYS);
  return {
    baseline: normalizeBaseline(options.baseline),
    aliases: normalizeAliases(options.aliases),
    liveCodes,
    maxDropRatio,
    minCoverage,
    sourceMetadata: options.sourceMetadata && typeof options.sourceMetadata === "object" ? options.sourceMetadata : null,
    freshnessPolicy: options.freshnessPolicy && typeof options.freshnessPolicy === "object" ? options.freshnessPolicy : null,
    staleAfterDays: Number.isFinite(staleAfterDays) && staleAfterDays > 0 ? staleAfterDays : DEFAULT_STALE_AFTER_DAYS,
    allowMissingLastModified: Boolean(options.allowMissingLastModified),
    activeStatus: options.activeStatus && typeof options.activeStatus === "object" ? options.activeStatus : null,
    now: Number.isFinite(options.now) ? Number(options.now) : Date.now()
  };
}

/**
 * Reduces the raw `--active-status` file content (as written by
 * `gtfs-active-status.mjs`) to `{ status, warning }`: `status` is `{ sha256,
 * sourceLastModified }` when usable or `null` otherwise, and `warning` is a
 * non-blocking issue to surface in the report (never in `blockingIssues`) so
 * an unset var/503/network error/invalid payload is visible without
 * rejecting the candidate.
 */
function normalizeActiveStatusInput(activeStatus) {
  if (!activeStatus || typeof activeStatus !== "object") return { status: null, warning: null };
  if (activeStatus.available === false) {
    const code = typeof activeStatus.warningCode === "string" && activeStatus.warningCode
      ? activeStatus.warningCode
      : ACTIVE_STATUS_WARNING_CODE;
    const reason = typeof activeStatus.reason === "string" && activeStatus.reason
      ? activeStatus.reason
      : "active GTFS status is unavailable; using the static freshness reference";
    return { status: null, warning: { code, message: reason } };
  }
  const sha256 = typeof activeStatus.sha256 === "string" ? activeStatus.sha256 : null;
  const sourceLastModified = typeof activeStatus.sourceLastModified === "string" ? activeStatus.sourceLastModified : null;
  if (sha256 === null && sourceLastModified === null) return { status: null, warning: null };
  return { status: { sha256, sourceLastModified }, warning: null };
}

function getRequiredTable(entries, filename) {
  const bytes = entries.get(filename);
  if (!bytes) return null;
  return parseGtfsCsv(decodeTable(bytes, filename), filename);
}

export function computeSha256Hex(input) {
  return createHash("sha256").update(asBytes(input)).digest("hex");
}

/**
 * Gate E (frescor real).  Pure function so it can be unit tested without a
 * ZIP: `sourceLastModified` is the raw `Last-Modified` header value (or
 * null/undefined when absent), `referenceSourceLastModified` is the
 * documented value for the currently approved reference from the versioned
 * freshness policy - NOT necessarily a header this process captured itself.
 *
 * A missing/unparsable candidate Last-Modified is never treated as "now": it
 * is reported as unknown and blocks approval unless `allowMissingLastModified`
 * is explicitly set (a documented, human-driven override), matching Gate E's
 * requirement that a silent fallback must not make stale content look fresh.
 *
 * `activeSha256` is the sha256 of the CURRENTLY active version (from the
 * public `/gtfs/status`). `unchanged` is decided ONLY by comparing the
 * candidate against `activeSha256` - the static, versioned policy reference
 * (`referenceSha256`) is used solely as a date floor for the
 * `source_older_than_active` blocking check above, never for `unchanged`.
 * Before any active version exists (`activeSha256 === null`), a candidate
 * that happens to match the static reference is a legitimate new approval,
 * not a no-op: it must be free to become the first active version rather
 * than being silently swallowed as "unchanged" just because someone once
 * pinned that same sha as the freshness floor.
 */
export function evaluateGtfsFreshness({
  candidateSha256 = null,
  sourceLastModified = null,
  feedVersion = undefined,
  // Accepted for backward-compatible call sites and to document the shape of
  // the "effective reference" callers resolve, but deliberately NOT used for
  // `unchanged` below (only `referenceSourceLastModified`, the date floor,
  // is) - see the function doc.
  referenceSha256 = null,
  referenceSourceLastModified = null,
  activeSha256 = null,
  staleAfterDays = DEFAULT_STALE_AFTER_DAYS,
  allowMissingLastModified = false,
  now = Date.now()
} = {}) {
  void referenceSha256;
  const blocking = [];
  const warnings = [];

  const parsedCandidate = sourceLastModified ? Date.parse(sourceLastModified) : Number.NaN;
  const candidateMs = Number.isFinite(parsedCandidate) ? parsedCandidate : null;
  const candidateIso = candidateMs != null ? new Date(candidateMs).toISOString() : null;

  const parsedReference = referenceSourceLastModified ? Date.parse(referenceSourceLastModified) : Number.NaN;
  const referenceMs = Number.isFinite(parsedReference) ? parsedReference : null;

  const matchesSha = (candidate) => Boolean(
    candidateSha256 && candidate && String(candidateSha256).toLowerCase() === String(candidate).toLowerCase()
  );
  // Only the ACTIVE sha (from the public /gtfs/status) can make a candidate
  // "unchanged". The static policy reference is a date floor only - matching
  // it alone (e.g. when there is no active version yet) is a legitimate new
  // approval, not a no-op.
  const unchanged = matchesSha(activeSha256);

  if (candidateMs == null) {
    if (allowMissingLastModified) {
      warnings.push({
        code: "source_last_modified_missing_override",
        message: "candidate source Last-Modified is missing or unparsable; proceeding only due to an explicit override"
      });
    } else {
      blocking.push(issue(
        "source_last_modified_missing",
        "candidate source Last-Modified is missing or unparsable; refusing to guess freshness (no fallback to \"now\")"
      ));
    }
  } else if (referenceMs != null && candidateMs < referenceMs) {
    blocking.push(issue(
      "source_older_than_active",
      `candidate source Last-Modified ${candidateIso} is older than the approved reference ${new Date(referenceMs).toISOString()}`,
      { candidateLastModified: candidateIso, referenceLastModified: new Date(referenceMs).toISOString() }
    ));
  }

  if (candidateMs != null) {
    const ageDays = (now - candidateMs) / 86_400_000;
    if (ageDays > staleAfterDays) {
      warnings.push({
        code: "source_stale",
        message: `candidate source Last-Modified is ${ageDays.toFixed(1)} day(s) old, past the ${staleAfterDays}-day freshness window`,
        details: { ageDays, staleAfterDays }
      });
    }
  }

  if (feedVersion !== undefined && feedVersion !== null && String(feedVersion).trim() === "") {
    warnings.push({ code: "feed_version_empty", message: "feed_info.txt feed_version is empty" });
  }

  return {
    sourceLastModified: candidateIso,
    unchanged,
    blockingIssues: blocking,
    warnings
  };
}

/** `YYYYMMDD` (GTFS) to `YYYY-MM-DD`, or null when it is not a real calendar date. */
function parseGtfsDate(value) {
  const match = /^(\d{4})(\d{2})(\d{2})$/u.exec(String(value ?? "").trim());
  if (!match) return null;
  const iso = `${match[1]}-${match[2]}-${match[3]}`;
  const parsed = new Date(`${iso}T00:00:00Z`);
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().startsWith(iso) ? iso : null;
}

/**
 * Until when a feed declares itself valid: `feedEndDate` from feed_info.txt and
 * `serviceEndDate`, the last day with service in calendar.txt/calendar_dates.txt
 * (removals, exception_type 2, do not extend it). Both null when undeclared.
 */
function feedValidity({ feedInfo, calendar, calendarDates }) {
  const last = (dates) => dates.filter(Boolean).sort().at(-1) ?? null;
  return {
    feedEndDate: last((feedInfo?.records ?? []).map((record) => parseGtfsDate(record.feed_end_date))),
    serviceEndDate: last([
      ...(calendar?.records ?? []).map((record) => parseGtfsDate(record.end_date)),
      ...(calendarDates?.records ?? [])
        .filter((record) => String(record.exception_type).trim() === "1")
        .map((record) => parseGtfsDate(record.date))
    ])
  };
}

/** Same as the audit's `feedEndDate`/`serviceEndDate`, straight from ZIP bytes (used by the monitor). */
export function readFeedValidity(input) {
  const entries = readZipEntries(input);
  const table = (filename) => (entries.has(filename) ? getRequiredTable(entries, filename) : null);
  return feedValidity({ feedInfo: table("feed_info.txt"), calendar: table("calendar.txt"), calendarDates: table("calendar_dates.txt") });
}

/**
 * Pure and dependent on `now`, never on the hash: the same ZIP goes from valid to
 * expired without a byte changing. The end date is inclusive and counted in Rio
 * local days (UTC-3, no DST since 2019). Expiry is never a blocking issue: the last
 * approved ZIP keeps being served, and only its schedule becomes uncertain.
 */
export function evaluateFeedExpiry({ feedEndDate = null, serviceEndDate = null, now = Date.now() } = {}) {
  const endDate = feedEndDate ?? serviceEndDate;
  if (!endDate) return { state: "unknown", endDate: null, daysLeft: null, thresholdDays: null };
  const today = Date.parse(`${new Date(now - 3 * 3_600_000).toISOString().slice(0, 10)}T00:00:00Z`);
  const daysLeft = Math.round((Date.parse(`${endDate}T00:00:00Z`) - today) / 86_400_000);
  const thresholdDays = daysLeft < 0 ? null : FEED_EXPIRY_THRESHOLDS_DAYS.find((days) => daysLeft <= days) ?? null;
  return { state: daysLeft < 0 ? "expired" : thresholdDays === null ? "valid" : "expiring", endDate, daysLeft, thresholdDays };
}

function feedExpiryWarning(expiry, serviceEndDate) {
  if (expiry.state !== "expired" && expiry.state !== "expiring") return null;
  return {
    code: expiry.state === "expired" ? "feed_expired" : `feed_expiring_${expiry.thresholdDays}d`,
    message: expiry.state === "expired"
      ? `feed ended on ${expiry.endDate}, ${-expiry.daysLeft} day(s) ago; schedules are uncertain, the last approved ZIP stays active`
      : `feed ends on ${expiry.endDate}, in ${expiry.daysLeft} day(s)`,
    details: { endDate: expiry.endDate, daysLeft: expiry.daysLeft, serviceEndDate }
  };
}

function addCountRegression(issues, key, current, baseline, maxDropRatio) {
  if (!(baseline > 0)) return;
  const dropRatio = (baseline - current) / baseline;
  if (dropRatio > maxDropRatio) {
    issues.push(issue(
      "count_regression",
      `${key} fell from ${baseline} to ${current} (${(dropRatio * 100).toFixed(1)}% drop; limit ${(maxDropRatio * 100).toFixed(1)}%)`,
      { key, baseline, current, dropRatio, maxDropRatio }
    ));
  }
}

/**
 * Audit a candidate ZIP.  All output is JSON-safe and stable for the same
 * bytes/options (`now` included: source age and feed expiry depend on it); no
 * timestamps or random IDs are added by this function.
 */
export function auditGtfsCandidate(input, options = {}) {
  const normalized = normalizeOptions(options);
  const blocking = [];
  const warnings = [];

  // Gate E (frescor real) does not depend on the ZIP being parseable, so it
  // runs first and its result is reported even when the archive itself is
  // rejected below. It only activates when the caller opts in with source
  // metadata and/or a freshness policy; callers that never pass either (most
  // existing unit tests, and any future caller uninterested in freshness)
  // keep the previous behaviour of not gating on freshness at all.
  const candidateSha256 = computeSha256Hex(input);
  const { status: activeStatus, warning: activeStatusWarning } = normalizeActiveStatusInput(normalized.activeStatus);
  const freshnessActive = Boolean(normalized.freshnessPolicy || normalized.sourceMetadata || normalized.activeStatus);
  // The dynamic floor (README secao 6): the static, versioned policy
  // reference is never lowered, but a newer ACTIVE status (fetched from the
  // public /gtfs/status by scripts/gtfs-active-status.mjs) raises it. This is
  // what stops a candidate older than the current active - but still newer
  // than the frozen static reference - from passing after a promotion.
  const effectiveReference = resolveEffectiveFreshnessReference({
    staticReference: normalized.freshnessPolicy?.reference ?? null,
    activeStatus
  });
  const freshness = freshnessActive
    ? evaluateGtfsFreshness({
      candidateSha256,
      sourceLastModified: normalized.sourceMetadata?.lastModified ?? null,
      referenceSha256: effectiveReference.sha256,
      referenceSourceLastModified: effectiveReference.sourceLastModified,
      activeSha256: activeStatus?.sha256 ?? null,
      staleAfterDays: normalized.staleAfterDays,
      allowMissingLastModified: normalized.allowMissingLastModified,
      now: normalized.now
    })
    : { sourceLastModified: null, unchanged: false, blockingIssues: [], warnings: [] };
  blocking.push(...freshness.blockingIssues);
  warnings.push(...freshness.warnings);
  if (freshnessActive && activeStatusWarning) warnings.push(activeStatusWarning);

  let entries;
  try {
    entries = readZipEntries(input);
  } catch (error) {
    const code = error?.code === "zip_expansion_limit" ? "zip_expansion_limit" : "invalid_zip";
    return {
      accepted: false,
      files: [],
      counts: {},
      rows: {},
      routeShortNames: [],
      coverage: null,
      sha256: candidateSha256,
      sourceLastModified: freshness.sourceLastModified,
      unchanged: freshness.unchanged,
      feedVersion: null,
      feedEndDate: null,
      serviceEndDate: null,
      blockingIssues: [...blocking, issue(code, error.message)],
      warnings
    };
  }

  const files = [...entries.keys()].sort();
  for (const filename of REQUIRED_FILES) {
    if (!entries.has(filename)) blocking.push(issue("missing_required_file", `required GTFS file is missing: ${filename}`, { filename }));
  }
  if (!entries.has("calendar.txt") && !entries.has("calendar_dates.txt")) {
    blocking.push(issue("missing_service_calendar", "calendar.txt or calendar_dates.txt is required"));
  }

  const tables = new Map();
  for (const filename of [...REQUIRED_FILES, "calendar.txt", "calendar_dates.txt"]) {
    if (!entries.has(filename)) continue;
    try {
      tables.set(filename, getRequiredTable(entries, filename));
    } catch (error) {
      blocking.push(issue("invalid_gtfs_table", error.message, { filename }));
    }
  }

  const rows = Object.fromEntries(ROW_KEYS.map((key) => [key, 0]));
  const tableToRow = {
    "agency.txt": "agency",
    "routes.txt": "routes",
    "trips.txt": "trips",
    "stops.txt": "stops",
    "stop_times.txt": "stop_times",
    "shapes.txt": "shapes",
    "calendar.txt": "calendar",
    "calendar_dates.txt": "calendar_dates"
  };
  for (const [filename, key] of Object.entries(tableToRow)) {
    const table = tables.get(filename);
    if (table) rows[key] = table.records.length;
  }
  for (const key of ["agency", "routes", "trips", "stops", "stop_times", "shapes"]) {
    if (rows[key] === 0 && tables.has(Object.entries(tableToRow).find(([, value]) => value === key)?.[0])) {
      blocking.push(issue("empty_required_file", `required GTFS table is empty: ${key}`, { key }));
    }
  }
  if ((rows.calendar + rows.calendar_dates) === 0 && (tables.has("calendar.txt") || tables.has("calendar_dates.txt"))) {
    blocking.push(issue("empty_service_calendar", "calendar.txt and calendar_dates.txt contain no records"));
  }

  const routesTable = tables.get("routes.txt");
  const routeHeader = routesTable?.headers.includes("route_short_name");
  if (routesTable && !routeHeader) blocking.push(issue("missing_route_short_name", "routes.txt has no route_short_name column"));
  const routeShortNames = routeHeader
    ? [...new Set(routesTable.records.map((record) => normalizeRouteShortName(record.route_short_name)).filter(Boolean))].sort()
    : [];
  if (routesTable && routeHeader && routeShortNames.length === 0) blocking.push(issue("empty_route_short_name", "routes.txt has no non-empty route_short_name values"));

  const shapesTable = tables.get("shapes.txt");
  const shapeHeader = shapesTable?.headers.includes("shape_id");
  if (shapesTable && !shapeHeader) blocking.push(issue("missing_shape_id", "shapes.txt has no shape_id column"));
  const shapeIds = shapeHeader
    ? [...new Set(shapesTable.records.map((record) => String(record.shape_id ?? "").trim()).filter(Boolean))].sort()
    : [];
  if (shapesTable && shapeHeader && shapeIds.length === 0) blocking.push(issue("empty_shape_id", "shapes.txt has no non-empty shape_id values"));

  // feed_info.txt is optional in GTFS and not one of REQUIRED_FILES; it is
  // only used here for non-blocking warnings (feed_version and expiry).
  let feedVersion = null;
  let feedInfo = null;
  if (entries.has("feed_info.txt")) {
    try {
      const feedInfoTable = feedInfo = parseGtfsCsv(decodeTable(entries.get("feed_info.txt"), "feed_info.txt"), "feed_info.txt");
      feedVersion = String(feedInfoTable.records[0]?.feed_version ?? "");
      if (feedInfoTable.headers.includes("feed_version") && feedVersion.trim() === "") {
        warnings.push({ code: "feed_version_empty", message: "feed_info.txt feed_version is empty" });
      }
    } catch (error) {
      warnings.push({ code: "feed_info_unparsable", message: error.message });
    }
  }

  const { feedEndDate, serviceEndDate } = feedValidity({
    feedInfo, calendar: tables.get("calendar.txt"), calendarDates: tables.get("calendar_dates.txt")
  });
  const expiryWarning = feedExpiryWarning(evaluateFeedExpiry({ feedEndDate, serviceEndDate, now: normalized.now }), serviceEndDate);
  if (expiryWarning) warnings.push(expiryWarning);

  const counts = {
    routes: rows.routes,
    trips: rows.trips,
    stops: rows.stops,
    stopTimes: rows.stop_times,
    shapes: shapeIds.length
  };

  const baseline = normalized.baseline;
  for (const key of COUNT_KEYS) {
    if (baseline[key] != null && counts[key] != null) addCountRegression(blocking, key, counts[key], baseline[key], normalized.maxDropRatio);
  }

  let coverage = null;
  if (normalized.liveCodes.length > 0) {
    const routeSet = new Set(routeShortNames);
    const aliases = [];
    const exact = [];
    const missing = [];
    for (const observed of normalized.liveCodes) {
      if (routeSet.has(observed)) {
        exact.push(observed);
        continue;
      }
      const targets = normalized.aliases.get(observed) ?? [];
      const target = targets.find((candidate) => routeSet.has(candidate));
      if (target) aliases.push({ observed, routeShortName: target });
      else missing.push(observed);
    }
    const exactRatio = exact.length / normalized.liveCodes.length;
    const effectiveRatio = (exact.length + aliases.length) / normalized.liveCodes.length;
    coverage = {
      observed: normalized.liveCodes,
      exact,
      aliases,
      missing,
      exactCount: exact.length,
      aliasCount: aliases.length,
      exactRatio,
      effectiveRatio,
      minRatio: normalized.minCoverage
    };
    if (exactRatio < normalized.minCoverage) {
      blocking.push(issue(
        "route_coverage_below_minimum",
        `exact route_short_name coverage ${(exactRatio * 100).toFixed(1)}% is below ${(normalized.minCoverage * 100).toFixed(1)}%`,
        { exactRatio, effectiveRatio, minCoverage: normalized.minCoverage, missing, aliases }
      ));
    }
    if (aliases.length > 0) warnings.push({
      code: "known_route_aliases",
      message: `${aliases.length} live route code(s) match only through the explicit alias map`,
      details: { aliases }
    });
    for (const [observed, targets] of normalized.aliases) {
      if (!normalized.liveCodes.includes(observed)) continue;
      if (!targets.some((target) => routeSet.has(target))) {
        warnings.push({ code: "alias_target_missing", message: `alias target for ${observed} is absent from routes.txt`, details: { observed, targets } });
      }
    }
  }

  return {
    accepted: blocking.length === 0,
    files,
    counts,
    rows,
    routeShortNames,
    coverage,
    sha256: candidateSha256,
    sourceLastModified: freshness.sourceLastModified,
    unchanged: freshness.unchanged,
    feedVersion,
    feedEndDate,
    serviceEndDate,
    blockingIssues: blocking,
    warnings
  };
}

/**
 * Pure state transition used by the Phase 1 rejection/rollback tests.  A
 * rejected report returns the exact prior state object and cannot move the
 * active pointer.  The caller remains responsible for persisting the result.
 */
export function applyApprovedCandidate(state, audit, candidate) {
  if (!audit?.accepted) return { state, applied: false };
  return {
    state: { ...state, active: candidate },
    applied: true
  };
}

function parseArgs(argv) {
  const values = {};
  for (let index = 0; index < argv.length; index++) {
    const arg = argv[index];
    if (!arg.startsWith("--")) throw new Error(`unexpected argument: ${arg}`);
    const key = arg.slice(2);
    if (![
      "candidate", "output", "baseline", "live-codes", "aliases", "max-drop", "min-coverage",
      "source-metadata", "freshness-policy", "allow-missing-last-modified", "active-status"
    ].includes(key)) {
      throw new Error(`unknown option: --${key}`);
    }
    const value = argv[++index];
    if (!value || value.startsWith("--")) throw new Error(`missing value for --${key}`);
    values[key] = value;
  }
  if (!values.candidate) throw new Error("--candidate is required");
  return values;
}

async function runCli(argv) {
  const args = parseArgs(argv);
  let baseline;
  let liveCodes;
  let aliases;
  let sourceMetadata;
  let freshnessPolicy;
  try {
    baseline = args.baseline ? JSON.parse(await readFile(resolve(args.baseline), "utf8")) : undefined;
    liveCodes = args["live-codes"]
      ? (await readFile(resolve(args["live-codes"]), "utf8"))
        .split(/\r?\n/u)
        .map((line) => line.trim())
        .filter((line) => line && !line.startsWith("#"))
      : undefined;
    aliases = args.aliases ? JSON.parse(await readFile(resolve(args.aliases), "utf8")) : undefined;
    sourceMetadata = args["source-metadata"] ? JSON.parse(await readFile(resolve(args["source-metadata"]), "utf8")) : undefined;
    freshnessPolicy = args["freshness-policy"] ? JSON.parse(await readFile(resolve(args["freshness-policy"]), "utf8")) : undefined;
  } catch (error) {
    throw new Error(`cannot read audit input: ${error.message}`);
  }
  // Read independently of the block above: a missing/unreadable/corrupt
  // --active-status file must never abort the audit (unlike the other,
  // deliberately-supplied config above) - it degrades to "no active status",
  // exactly like scripts/gtfs-active-status.mjs's own unavailable case.
  let activeStatus;
  try {
    activeStatus = args["active-status"] ? JSON.parse(await readFile(resolve(args["active-status"]), "utf8")) : undefined;
  } catch {
    activeStatus = undefined;
  }
  const candidate = await readFile(resolve(args.candidate));
  const report = auditGtfsCandidate(candidate, {
    baseline,
    liveCodes,
    aliases,
    maxDropRatio: args["max-drop"] === undefined ? undefined : Number(args["max-drop"]),
    minCoverage: args["min-coverage"] === undefined ? undefined : Number(args["min-coverage"]),
    sourceMetadata,
    freshnessPolicy,
    allowMissingLastModified: args["allow-missing-last-modified"] === "true",
    activeStatus
  });
  const output = JSON.stringify(report, null, 2) + "\n";
  if (args.output) {
    await writeFile(resolve(args.output), output, "utf8");
    // Visible on the run page even when the job passes as "unchanged".
    if (process.env.GITHUB_ACTIONS === "true") {
      for (const { code, message } of report.warnings.filter((warning) => /^feed_expir/u.test(warning.code))) {
        console.log(`::warning title=GTFS ${code}::${message}`);
      }
    }
  } else process.stdout.write(output);
  return report.accepted ? 0 : 1;
}

const isMain = process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  try {
    process.exitCode = await runCli(process.argv.slice(2));
  } catch (error) {
    console.error(`gtfs-audit: ${error.message}`);
    process.exitCode = 2;
  }
}
