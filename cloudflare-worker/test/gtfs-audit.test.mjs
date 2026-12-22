import { describe, expect, it } from "vitest";
import { deflateRawSync } from "node:zlib";
import {
  applyApprovedCandidate,
  auditGtfsCandidate,
  computeSha256Hex,
  DEFAULT_MAX_DROP_RATIO,
  DEFAULT_STALE_AFTER_DAYS,
  evaluateFeedExpiry,
  evaluateGtfsFreshness,
  MAX_COMPRESSION_RATIO,
  MAX_ENTRY_UNCOMPRESSED_BYTES,
  MAX_ZIP_ENTRIES,
  normalizeRouteShortName,
  readFeedValidity,
  readZipEntries,
  ZipExpansionLimitError
} from "../scripts/gtfs-audit.mjs";
import { computeOutcome } from "../scripts/gtfs-outcome.mjs";
import { concat, crc32, put16, put32, zip } from "./zip-amostra.mjs";
import agency from "./fixtures/gtfs/valid/agency.txt?raw";
import routes from "./fixtures/gtfs/valid/routes.txt?raw";
import trips from "./fixtures/gtfs/valid/trips.txt?raw";
import stops from "./fixtures/gtfs/valid/stops.txt?raw";
import stopTimes from "./fixtures/gtfs/valid/stop_times.txt?raw";
import shapes from "./fixtures/gtfs/valid/shapes.txt?raw";
import calendar from "./fixtures/gtfs/valid/calendar.txt?raw";

const fixture = Object.freeze({
  "agency.txt": agency,
  "routes.txt": routes,
  "trips.txt": trips,
  "stops.txt": stops,
  "stop_times.txt": stopTimes,
  "shapes.txt": shapes,
  "calendar.txt": calendar
});

/**
 * Build a single-entry ZIP archive where the caller can lie about the
 * declared uncompressed size independently of the real compressed data, to
 * simulate a ZIP whose central/local headers under-report real expansion.
 */
function zipSingleEntry({ name, method, compressed, declaredUncompressedSize, declaredCompressedSize, crc = 0 }) {
  const encoder = new TextEncoder();
  const nameBytes = encoder.encode(name);
  const compressedSize = declaredCompressedSize ?? compressed.byteLength;

  const header = new Uint8Array(30 + nameBytes.length);
  put32(header, 0, 0x04034b50);
  put16(header, 4, 20);
  put16(header, 6, 0);
  put16(header, 8, method);
  put32(header, 14, crc);
  put32(header, 18, compressedSize);
  put32(header, 22, declaredUncompressedSize);
  put16(header, 26, nameBytes.length);
  header.set(nameBytes, 30);
  const local = concat([header, compressed]);

  const record = new Uint8Array(46 + nameBytes.length);
  put32(record, 0, 0x02014b50);
  put16(record, 4, 20);
  put16(record, 6, 20);
  put16(record, 8, 0);
  put16(record, 10, method);
  put32(record, 16, crc);
  put32(record, 20, compressedSize);
  put32(record, 24, declaredUncompressedSize);
  put16(record, 28, nameBytes.length);
  put32(record, 42, 0);
  record.set(nameBytes, 46);

  const end = new Uint8Array(22);
  put32(end, 0, 0x06054b50);
  put16(end, 8, 1);
  put16(end, 10, 1);
  put32(end, 12, record.byteLength);
  put32(end, 16, local.byteLength);
  return concat([local, record, end]);
}

function withoutRows(text, numberToKeep) {
  const lines = text.trimEnd().split(/\r?\n/u);
  return `${[lines[0], ...lines.slice(1, numberToKeep + 1)].join("\n")}\n`;
}

function withFiles(overrides = {}) {
  return zip({ ...fixture, ...overrides });
}

describe("auditoria deterministica do GTFS", () => {
  it("aprova um candidato ZIP valido e conta as tabelas criticas", () => {
    const report = auditGtfsCandidate(withFiles(), {
      baseline: { counts: { agency: 1, routes: 3, trips: 3, stops: 3, stop_times: 3, shapes: 3 } }
    });

    expect(report.accepted).toBe(true);
    expect(report.files).toEqual([
      "agency.txt", "calendar.txt", "routes.txt", "shapes.txt", "stop_times.txt", "stops.txt", "trips.txt"
    ]);
    expect(report.counts).toEqual({ routes: 3, trips: 3, stops: 3, stopTimes: 3, shapes: 3 });
    expect(report.rows).toMatchObject({ agency: 1, routes: 3, trips: 3, stops: 3, stop_times: 3, shapes: 4, calendar: 1 });
    expect(report.blockingIssues).toEqual([]);
  });

  it.each([
    ["plain text", new TextEncoder().encode("this is not a ZIP")],
    ["truncated archive", withFiles().slice(0, 41)]
  ])("rejects %s", (_label, candidate) => {
    const report = auditGtfsCandidate(candidate);
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues[0].code).toBe("invalid_zip");
  });

  it("rejects an unsafe ZIP path before it can be extracted", () => {
    const report = auditGtfsCandidate(withFiles({ "../agency.txt": agency }));
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues[0]).toMatchObject({ code: "invalid_zip" });
    expect(report.blockingIssues[0].message).toContain("unsafe ZIP path");
  });

  it("rejects an oversized declared expansion before inflating a ZIP bomb", () => {
    const bomb = withFiles();
    for (let offset = 0; offset + 4 <= bomb.length; offset++) {
      if (bomb[offset] === 0x50 && bomb[offset + 1] === 0x4b && bomb[offset + 2] === 0x01 && bomb[offset + 3] === 0x02) {
        put32(bomb, offset + 24, MAX_ENTRY_UNCOMPRESSED_BYTES + 1);
        break;
      }
    }
    const report = auditGtfsCandidate(bomb);
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues[0].code).toBe("invalid_zip");
    expect(report.blockingIssues[0].message).toContain("too large after decompression");
  });

  it("rejects an excessive ZIP entry count and compression ratio before reading data", () => {
    const tooManyEntries = withFiles();
    for (let offset = tooManyEntries.length - 22; offset >= 0; offset--) {
      if (tooManyEntries[offset] === 0x50 && tooManyEntries[offset + 1] === 0x4b && tooManyEntries[offset + 2] === 0x05 && tooManyEntries[offset + 3] === 0x06) {
        put16(tooManyEntries, offset + 8, MAX_ZIP_ENTRIES + 1);
        put16(tooManyEntries, offset + 10, MAX_ZIP_ENTRIES + 1);
        break;
      }
    }
    expect(auditGtfsCandidate(tooManyEntries).blockingIssues[0].message).toContain("too many entries");

    const highRatio = withFiles();
    for (let offset = 0; offset + 4 <= highRatio.length; offset++) {
      if (highRatio[offset] === 0x50 && highRatio[offset + 1] === 0x4b && highRatio[offset + 2] === 0x01 && highRatio[offset + 3] === 0x02) {
        put32(highRatio, offset + 20, 1);
        put32(highRatio, offset + 24, MAX_COMPRESSION_RATIO + 1);
        break;
      }
    }
    expect(auditGtfsCandidate(highRatio).blockingIssues[0].message).toContain("compression ratio is too high");
  });

  it("requires shapes and at least one service calendar", () => {
    const noShapes = { ...fixture };
    delete noShapes["shapes.txt"];
    const missingShapes = auditGtfsCandidate(zip(noShapes));
    expect(missingShapes.blockingIssues.map((entry) => entry.code)).toContain("missing_required_file");

    const noCalendar = { ...fixture };
    delete noCalendar["calendar.txt"];
    const missingCalendar = auditGtfsCandidate(zip(noCalendar));
    expect(missingCalendar.blockingIssues.map((entry) => entry.code)).toContain("missing_service_calendar");
  });

  it("rejects a count regression beyond the explicit baseline limit", () => {
    const report = auditGtfsCandidate(withFiles({
      "routes.txt": withoutRows(routes, 1),
      "trips.txt": withoutRows(trips, 1),
      "stops.txt": withoutRows(stops, 1),
      "stop_times.txt": withoutRows(stopTimes, 1),
      "shapes.txt": withoutRows(shapes, 1)
    }), {
      baseline: { counts: { routes: 3, trips: 3, stops: 3, stopTimes: 3, shapes: 3 } },
      maxDropRatio: DEFAULT_MAX_DROP_RATIO
    });

    expect(report.accepted).toBe(false);
    expect(report.blockingIssues.filter((entry) => entry.code === "count_regression").map((entry) => entry.details.key)).toEqual([
      "routes", "trips", "stops", "stopTimes", "shapes"
    ]);
  });

  it("reports exact route coverage separately from explicit aliases", () => {
    const report = auditGtfsCandidate(withFiles(), {
      liveCodes: ["100", "014", "old 135", "missing"],
      aliases: { "OLD 135": "LECD135" },
      minCoverage: 0.5
    });

    expect(report.accepted).toBe(true);
    expect(report.coverage).toMatchObject({ exact: ["014", "100"], exactCount: 2, aliasCount: 1, missing: ["MISSING"], exactRatio: 0.5, effectiveRatio: 0.75 });
    expect(report.coverage.aliases).toEqual([{ observed: "OLD 135", routeShortName: "LECD135" }]);
    expect(report.warnings.map((entry) => entry.code)).toContain("known_route_aliases");
  });

  it("rejects coverage below the threshold even when an alias would resolve it", () => {
    const report = auditGtfsCandidate(withFiles(), {
      liveCodes: ["old-135"],
      aliases: { "old-135": "LECD135" },
      minCoverage: 1
    });
    expect(report.accepted).toBe(false);
    expect(report.coverage.effectiveRatio).toBe(1);
    expect(report.blockingIssues.map((entry) => entry.code)).toContain("route_coverage_below_minimum");
  });

  it("normalizes only case and whitespace, preserving route punctuation and leading zeroes", () => {
    expect(normalizeRouteShortName("  014  ")).toBe("014");
    expect(normalizeRouteShortName("old-135")).toBe("OLD-135");
  });

  it("keeps the active pointer unchanged on rejection and advances it only on approval", () => {
    const prior = { active: "sha-old", lastRejected: null };
    const rejected = applyApprovedCandidate(prior, { accepted: false }, "sha-bad");
    expect(rejected).toEqual({ state: prior, applied: false });
    expect(rejected.state).toBe(prior);

    const approved = applyApprovedCandidate(prior, { accepted: true }, "sha-new");
    expect(approved).toEqual({ state: { active: "sha-new", lastRejected: null }, applied: true });
    expect(prior.active).toBe("sha-old");
  });

  it("exposes the candidate sha256 in every report", () => {
    const bytes = withFiles();
    expect(auditGtfsCandidate(bytes).sha256).toBe(computeSha256Hex(bytes));
  });
});

describe("limite real de expansao do Deflate (Bloqueio 5)", () => {
  it("rejects a ZIP entry whose header lies about a small uncompressed size but really inflates far larger (zip bomb)", () => {
    const real = new Uint8Array(2 * 1024 * 1024).fill(65); // 2 MiB of 'A', highly compressible
    const compressed = deflateRawSync(real);
    const bomb = zipSingleEntry({
      name: "agency.txt",
      method: 8,
      compressed,
      declaredUncompressedSize: 100 // lie: the real inflate output is ~2 MiB, not 100 bytes
    });

    expect(() => readZipEntries(bomb)).toThrow(ZipExpansionLimitError);

    const report = auditGtfsCandidate(bomb);
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues[0].code).toBe("zip_expansion_limit");
  });

  it("accepts an honestly declared Deflate entry and returns the real inflated bytes", () => {
    const real = new TextEncoder().encode(agency);
    const compressed = deflateRawSync(real);
    const zipBytes = zipSingleEntry({
      name: "agency.txt",
      method: 8,
      compressed,
      declaredUncompressedSize: real.byteLength,
      crc: crc32(real)
    });
    const entries = readZipEntries(zipBytes);
    expect(new TextDecoder().decode(entries.get("agency.txt"))).toBe(agency);
  });
});

describe("Gate E - frescor real (evaluateGtfsFreshness)", () => {
  const reference = Object.freeze({
    sha256: "c3656db1f22a81f2571b72105d96a219190ae5c5e426ae76eda35e896caa3176",
    sourceLastModified: "2026-08-08T00:56:00Z"
  });
  const NOW = Date.parse("2026-09-21T00:00:00Z");

  it("rejects a candidate whose source Last-Modified is older than the approved reference (the June regression)", () => {
    const result = evaluateGtfsFreshness({
      candidateSha256: "a99f925460e7628b6eeecb9952430542c06b3e2800afa8ba7f9765fd2e6f26f1",
      sourceLastModified: "Wed, 10 Jun 2026 17:51:42 GMT",
      referenceSha256: reference.sha256,
      referenceSourceLastModified: reference.sourceLastModified,
      now: NOW
    });
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("source_older_than_active");
    expect(result.unchanged).toBe(false);
  });

  it("rejects a missing or unparsable Last-Modified instead of falling back to \"now\"", () => {
    const result = evaluateGtfsFreshness({
      sourceLastModified: null,
      referenceSha256: reference.sha256,
      referenceSourceLastModified: reference.sourceLastModified,
      now: NOW
    });
    expect(result.sourceLastModified).toBeNull();
    expect(result.blockingIssues.map((entry) => entry.code)).toContain("source_last_modified_missing");
  });

  it("allows a missing Last-Modified only through an explicit override, downgraded to a warning", () => {
    const result = evaluateGtfsFreshness({ sourceLastModified: undefined, allowMissingLastModified: true, now: NOW });
    expect(result.blockingIssues).toEqual([]);
    expect(result.warnings.map((entry) => entry.code)).toContain("source_last_modified_missing_override");
  });

  it("reports unchanged (not a failure, not a promotion) when the candidate sha matches the ACTIVE sha", () => {
    const result = evaluateGtfsFreshness({
      candidateSha256: reference.sha256.toUpperCase(),
      sourceLastModified: reference.sourceLastModified,
      referenceSha256: reference.sha256,
      referenceSourceLastModified: reference.sourceLastModified,
      activeSha256: reference.sha256,
      now: Date.parse(reference.sourceLastModified)
    });
    expect(result.unchanged).toBe(true);
    expect(result.blockingIssues).toEqual([]);
  });

  it("is NOT unchanged when the candidate only matches the static policy reference and no active version exists yet (the seed case)", () => {
    // README secao 6: before the first seed there is no gtfs:active, so a
    // candidate identical to the static reference (e.g. the August snapshot,
    // which IS the documented reference) must be free to become the first
    // approved version rather than being swallowed as a no-op just because
    // its sha happens to equal the freshness floor.
    const result = evaluateGtfsFreshness({
      candidateSha256: reference.sha256,
      sourceLastModified: reference.sourceLastModified,
      referenceSha256: reference.sha256,
      referenceSourceLastModified: reference.sourceLastModified,
      activeSha256: null,
      now: Date.parse(reference.sourceLastModified)
    });
    expect(result.unchanged).toBe(false);
    expect(result.blockingIssues).toEqual([]);
  });

  it("does not reject a candidate whose Last-Modified equals the reference exactly (strict 'older than', equality allowed)", () => {
    const result = evaluateGtfsFreshness({
      candidateSha256: "f".repeat(64),
      sourceLastModified: reference.sourceLastModified,
      referenceSha256: reference.sha256,
      referenceSourceLastModified: reference.sourceLastModified,
      activeSha256: null,
      now: Date.parse(reference.sourceLastModified)
    });
    expect(result.blockingIssues.map((entry) => entry.code)).not.toContain("source_older_than_active");
  });

  it("warns without rejecting when the source is older than the staleness window", () => {
    const result = evaluateGtfsFreshness({
      sourceLastModified: "2026-01-01T00:00:00Z",
      staleAfterDays: DEFAULT_STALE_AFTER_DAYS,
      now: NOW
    });
    expect(result.blockingIssues).toEqual([]);
    expect(result.warnings.map((entry) => entry.code)).toContain("source_stale");
  });

  it("warns without rejecting on an empty feed_version", () => {
    const result = evaluateGtfsFreshness({ sourceLastModified: "2026-09-01T00:00:00Z", feedVersion: "  ", now: NOW });
    expect(result.blockingIssues).toEqual([]);
    expect(result.warnings.map((entry) => entry.code)).toContain("feed_version_empty");
  });

  it("does not gate on freshness at all unless the caller opts in with source metadata or a policy", () => {
    const report = auditGtfsCandidate(withFiles());
    expect(report.accepted).toBe(true);
    expect(report.sourceLastModified).toBeNull();
    expect(report.unchanged).toBe(false);
  });

  it("wires the freshness gate into auditGtfsCandidate end to end, matching the June-vs-August regression", () => {
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "Wed, 10 Jun 2026 17:51:42 GMT" },
      freshnessPolicy: { reference, staleAfterDays: DEFAULT_STALE_AFTER_DAYS },
      now: NOW
    });
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues.map((entry) => entry.code)).toContain("source_older_than_active");
    expect(report.sourceLastModified).toBe("2026-06-10T17:51:42.000Z");
  });
});

describe("piso dinamico de frescor (--active-status)", () => {
  const reference = Object.freeze({
    sha256: "c3656db1f22a81f2571b72105d96a219190ae5c5e426ae76eda35e896caa3176",
    sourceLastModified: "2026-08-08T00:56:00Z"
  });
  const NOW = Date.parse("2026-09-21T00:00:00Z");

  it("approves (not 'unchanged') a candidate as fresh as the static reference when there is no active version yet (the August seed)", () => {
    // README secao 6/12: the real August snapshot's sha256 IS the static
    // policy reference. Before any gtfs:active exists, a candidate whose
    // Last-Modified only ties the static floor (never mind its sha) must be
    // free to become the first approved version, never treated as a no-op
    // "unchanged" - only the ACTIVE sha can produce that now.
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: reference.sourceLastModified },
      freshnessPolicy: { reference },
      activeStatus: { available: false, sha256: null, sourceLastModified: null, warningCode: "ACTIVE_STATUS_UNAVAILABLE", reason: "before first seed" },
      now: NOW
    });
    expect(report.unchanged).toBe(false);
    expect(report.accepted).toBe(true);
  });

  it("rejects a candidate older than the current active even though it is newer than the static reference", () => {
    // A candidate from early September: newer than the frozen August static
    // reference, but older than what was actually promoted in between
    // (mid-September) - exactly the gap README secao 6 flags as unfixed
    // without a dynamic floor.
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "2026-09-05T00:00:00Z" },
      freshnessPolicy: { reference },
      activeStatus: { available: true, sha256: "d".repeat(64), sourceLastModified: "2026-09-15T00:00:00Z" },
      now: NOW
    });
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues.map((entry) => entry.code)).toContain("source_older_than_active");
  });

  it("approves a candidate newer than the active status", () => {
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "2026-09-20T00:00:00Z" },
      freshnessPolicy: { reference },
      activeStatus: { available: true, sha256: "d".repeat(64), sourceLastModified: "2026-09-15T00:00:00Z" },
      now: NOW
    });
    expect(report.accepted).toBe(true);
  });

  it("reports unchanged when the candidate sha matches the ACTIVE sha even though the winning reference sha differs", () => {
    // The active status has an unknown date (an allow_unknown_source_date
    // promotion), so it never raises the floor and the static reference
    // (a DIFFERENT, unrelated sha) keeps winning the date comparison. A
    // candidate that is byte-identical to the active version must still be
    // reported "unchanged" - it must not matter that referenceSha256 (the
    // static one) differs from it.
    const zipBytes = withFiles();
    const activeSha256 = computeSha256Hex(zipBytes);
    const report = auditGtfsCandidate(zipBytes, {
      sourceMetadata: { lastModified: reference.sourceLastModified },
      freshnessPolicy: { reference },
      activeStatus: { available: true, sha256: activeSha256, sourceLastModified: null },
      now: NOW
    });
    expect(report.accepted).toBe(true);
    expect(report.unchanged).toBe(true);
  });

  it("ignores an active status older than the static reference (never lowers the floor)", () => {
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "Wed, 10 Jun 2026 17:51:42 GMT" },
      freshnessPolicy: { reference },
      activeStatus: { available: true, sha256: "d".repeat(64), sourceLastModified: "2026-07-01T00:00:00Z" },
      now: NOW
    });
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues.map((entry) => entry.code)).toContain("source_older_than_active");
  });

  it("falls back to the static reference with a non-blocking warning when the active status is unavailable", () => {
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "Wed, 10 Jun 2026 17:51:42 GMT" },
      freshnessPolicy: { reference },
      activeStatus: { available: false, sha256: null, sourceLastModified: null, warningCode: "ACTIVE_STATUS_UNAVAILABLE", reason: "RIOBUS_WORKER_URL is not set" },
      now: NOW
    });
    expect(report.accepted).toBe(false);
    expect(report.blockingIssues.map((entry) => entry.code)).toContain("source_older_than_active");
    expect(report.warnings).toContainEqual({ code: "ACTIVE_STATUS_UNAVAILABLE", message: "RIOBUS_WORKER_URL is not set" });
  });

  it("ignores a malformed/unreadable active-status object and still audits purely on the static reference", () => {
    const report = auditGtfsCandidate(withFiles(), {
      sourceMetadata: { lastModified: "2026-08-08T00:56:00Z" },
      freshnessPolicy: { reference },
      activeStatus: { garbage: true },
      now: NOW
    });
    expect(report.accepted).toBe(true);
    expect(report.warnings.some((entry) => entry.code === "ACTIVE_STATUS_UNAVAILABLE")).toBe(false);
  });
});

describe("vencimento do GTFS (feed_end_date)", () => {
  const candidate = zip({
    ...fixture,
    "feed_info.txt": "feed_publisher_name,feed_version,feed_end_date\nPCRJ,1,20261231\n",
    "calendar.txt": "service_id,start_date,end_date\nWD,20260101,20261231\n",
    "calendar_dates.txt": "service_id,date,exception_type\nWD,20280101,2\nWD,20270105,1\n"
  });
  const sha256 = computeSha256Hex(candidate);
  const auditAt = (day) => auditGtfsCandidate(candidate, {
    now: Date.parse(`${day}T15:00:00Z`),
    sourceMetadata: { lastModified: "Sat, 08 Aug 2026 12:00:00 GMT" },
    activeStatus: { available: true, sha256, sourceLastModified: "2026-08-08T12:00:00.000Z" }
  });
  const expiryCodes = (report) => report.warnings.map(({ code }) => code).filter((code) => code.startsWith("feed_expir"));

  it("escalates at 30, 14 and 7 days and after the end, for the very same ZIP", () => {
    for (const [day, codes] of [
      ["2026-11-30", []],
      ["2026-12-01", ["feed_expiring_30d"]],
      ["2026-12-16", ["feed_expiring_30d"]],
      ["2026-12-17", ["feed_expiring_14d"]],
      ["2026-12-24", ["feed_expiring_7d"]],
      ["2026-12-31", ["feed_expiring_7d"]],
      ["2027-01-01", ["feed_expired"]]
    ]) expect([day, expiryCodes(auditAt(day))]).toEqual([day, codes]);
  });

  it("is only a warning before and after the end: same hash, same 'unchanged' outcome, nothing promoted or rejected", () => {
    const steps = Object.fromEntries(["download", "verify", "audit", "auditCounts", "validatorDownload", "validatorRun", "validatorPolicy"]
      .map((name) => [`${name}Outcome`, "success"]));
    for (const day of ["2026-11-01", "2027-02-01"]) {
      const report = auditAt(day);
      expect(report).toMatchObject({ accepted: true, unchanged: true, sha256, feedEndDate: "2026-12-31", blockingIssues: [] });
      expect(computeOutcome({ ...steps, auditReport: report, validatorPolicyResult: { blockingIssues: [] } })).toEqual({ outcome: "unchanged", reasonCodes: [] });
    }
  });

  it("reads both dates from the ZIP; a removed service day does not extend the calendar", () => {
    expect(readFeedValidity(candidate)).toEqual({ feedEndDate: "2026-12-31", serviceEndDate: "2027-01-05" });
    expect(readFeedValidity(zip({ ...fixture, "feed_info.txt": "feed_publisher_name,feed_end_date\nPCRJ,20261399\n" })).feedEndDate).toBeNull();
  });

  it("falls back to the service calendar, and reports unknown without any date", () => {
    const now = Date.parse("2026-12-28T15:00:00Z");
    expect(evaluateFeedExpiry({ serviceEndDate: "2026-12-31", now })).toMatchObject({ state: "expiring", daysLeft: 3, thresholdDays: 7 });
    expect(evaluateFeedExpiry({ now }).state).toBe("unknown");
  });
});
