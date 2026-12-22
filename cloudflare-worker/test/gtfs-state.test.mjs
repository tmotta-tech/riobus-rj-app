import { describe, expect, it } from "vitest";
import {
  buildActiveRecord,
  buildCounts,
  buildLastCheckRecord,
  buildRejectionRecord,
  sanitizeReasonCodes
} from "../scripts/gtfs-state.mjs";

const sha256 = "a".repeat(64);
const counts = { routes: 1, trips: 2, stops: 3, stopTimes: 4, shapes: 5 };

const validActiveInput = () => ({
  sha256,
  size: 8,
  sourceUrl: "https://dados.mobilidade.rio/gtfs/schedule",
  sourceLastModified: "2026-09-20T00:00:00Z",
  validatedAt: "2026-09-21T00:00:00Z",
  approvedAt: "2026-09-21T00:00:00Z",
  counts
});

describe("buildActiveRecord", () => {
  it("builds a self-sufficient record with sourceDateKnown derived from sourceLastModified", () => {
    expect(buildActiveRecord(validActiveInput())).toEqual({
      schemaVersion: 1,
      sha256,
      size: 8,
      sourceUrl: "https://dados.mobilidade.rio/gtfs/schedule",
      sourceLastModified: "2026-09-20T00:00:00.000Z",
      sourceDateKnown: true,
      validatedAt: "2026-09-21T00:00:00.000Z",
      approvedAt: "2026-09-21T00:00:00.000Z",
      counts
    });
  });

  it("strips the query string from sourceUrl and lowercases sha256", () => {
    const record = buildActiveRecord({
      ...validActiveInput(),
      sha256: sha256.toUpperCase(),
      sourceUrl: "https://dados.mobilidade.rio/gtfs/schedule?token=x"
    });
    expect(record.sha256).toBe(sha256);
    expect(record.sourceUrl).toBe("https://dados.mobilidade.rio/gtfs/schedule");
  });

  it("rejects an unsafe sourceUrl (http, or embedded credentials)", () => {
    expect(() => buildActiveRecord({ ...validActiveInput(), sourceUrl: "http://inseguro.example/gtfs.zip" }))
      .toThrow(/https/);
    expect(() => buildActiveRecord({ ...validActiveInput(), sourceUrl: "https://user:pass@example.com/gtfs.zip" }))
      .toThrow(/https/);
  });

  it("marks sourceDateKnown:false when sourceLastModified is empty (unknown-source-date override)", () => {
    const record = buildActiveRecord({ ...validActiveInput(), sourceLastModified: "" });
    expect(record.sourceLastModified).toBeNull();
    expect(record.sourceDateKnown).toBe(false);
  });

  it("refuses sourceDateKnown:true without a sourceLastModified", () => {
    expect(() => buildActiveRecord({ ...validActiveInput(), sourceLastModified: "", sourceDateKnown: "true" }))
      .toThrow(/sourceDateKnown/);
  });

  it("rejects invalid sha256, non-positive size, bad dates and incomplete counts", () => {
    expect(() => buildActiveRecord({ ...validActiveInput(), sha256: "nao-hash" })).toThrow(/sha256/);
    expect(() => buildActiveRecord({ ...validActiveInput(), size: 0 })).toThrow(/size/);
    expect(() => buildActiveRecord({ ...validActiveInput(), size: -1 })).toThrow(/size/);
    expect(() => buildActiveRecord({ ...validActiveInput(), validatedAt: "not-a-date" })).toThrow(/validatedAt/);
    expect(() => buildActiveRecord({ ...validActiveInput(), counts: { routes: 1 } })).toThrow(/counts/);
    expect(() => buildActiveRecord({ ...validActiveInput(), counts: { ...counts, shapes: -1 } })).toThrow(/counts/);
  });
});

describe("buildCounts", () => {
  it("requires every count key as a safe non-negative integer", () => {
    expect(buildCounts(counts)).toEqual(counts);
    expect(() => buildCounts(null)).toThrow(/counts/);
    expect(() => buildCounts({ ...counts, trips: 1.5 })).toThrow(/counts/);
  });
});

describe("buildLastCheckRecord", () => {
  it("builds a valid record for each known outcome", () => {
    for (const outcome of ["approved", "rejected", "unchanged", "error"]) {
      expect(buildLastCheckRecord({ checkedAt: "2026-09-21T00:00:00Z", outcome, activeSha256: sha256 })).toEqual({
        schemaVersion: 1,
        checkedAt: "2026-09-21T00:00:00.000Z",
        outcome,
        activeSha256: sha256
      });
    }
  });

  it("allows a null activeSha256 (no active pointer yet)", () => {
    expect(buildLastCheckRecord({ checkedAt: "2026-09-21T00:00:00Z", outcome: "error", activeSha256: "" }).activeSha256)
      .toBeNull();
  });

  it("rejects an unknown outcome or invalid activeSha256", () => {
    expect(() => buildLastCheckRecord({ checkedAt: "2026-09-21T00:00:00Z", outcome: "ok" })).toThrow(/outcome/);
    expect(() => buildLastCheckRecord({ checkedAt: "2026-09-21T00:00:00Z", outcome: "approved", activeSha256: "x" }))
      .toThrow(/activeSha256/);
  });
});

describe("buildRejectionRecord", () => {
  it("sanitizes reason codes and requires at least one valid code", () => {
    const record = buildRejectionRecord({
      sha256,
      checkedAt: "2026-09-21T00:00:00Z",
      reasonCodes: ["route_coverage_regression", "token=secret", "OK", "OK"]
    });
    expect(record).toEqual({
      schemaVersion: 1,
      sha256,
      checkedAt: "2026-09-21T00:00:00.000Z",
      reasonCodes: ["ROUTE_COVERAGE_REGRESSION", "OK"]
    });
  });

  it("rejects when no reason code survives sanitization", () => {
    expect(() => buildRejectionRecord({ checkedAt: "2026-09-21T00:00:00Z", reasonCodes: ["token=secret", "??"] }))
      .toThrow(/reasonCodes/);
  });

  it("allows a null sha256 (rejection before any candidate hash was established)", () => {
    expect(buildRejectionRecord({ checkedAt: "2026-09-21T00:00:00Z", reasonCodes: ["ERROR"] }).sha256).toBeNull();
  });
});

describe("sanitizeReasonCodes", () => {
  it("caps at 20 codes, dedupes, and only allows ^[A-Z0-9_]{1,64}$", () => {
    const many = Array.from({ length: 25 }, (_, index) => `CODE_${index}`);
    expect(sanitizeReasonCodes(many)).toHaveLength(20);
    expect(sanitizeReasonCodes(["a", "A", "a"])).toEqual(["A"]);
    expect(sanitizeReasonCodes(["with space", "with-dash", "with:colon"])).toEqual([]);
    expect(sanitizeReasonCodes("not-an-array")).toEqual([]);
  });
});
