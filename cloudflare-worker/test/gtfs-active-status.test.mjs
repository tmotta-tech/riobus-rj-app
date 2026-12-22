import { describe, expect, it } from "vitest";
import {
  ACTIVE_STATUS_SCHEMA_VERSION,
  ACTIVE_STATUS_WARNING_CODE,
  fetchActiveStatus,
  lastRejectedSha256Of,
  resolveEffectiveFreshnessReference,
  validateActiveStatusPayload
} from "../scripts/gtfs-active-status.mjs";

function jsonResponse(body, init = {}) {
  return new Response(JSON.stringify(body), {
    status: 200,
    headers: { "content-type": "application/json" },
    ...init
  });
}

describe("validateActiveStatusPayload", () => {
  it("accepts a fresh active status and normalizes sha/date casing", () => {
    const status = validateActiveStatusPayload({
      schemaVersion: ACTIVE_STATUS_SCHEMA_VERSION,
      state: "fresh",
      sha256: "A".repeat(64),
      sourceLastModified: "2026-09-01T00:00:00Z"
    });
    expect(status).toEqual({ sha256: "a".repeat(64), sourceLastModified: "2026-09-01T00:00:00.000Z" });
  });

  it("accepts a known sha with an unknown date (e.g. an allow_unknown_source_date promotion)", () => {
    expect(validateActiveStatusPayload({ schemaVersion: 1, sha256: "b".repeat(64), sourceLastModified: null }))
      .toEqual({ sha256: "b".repeat(64), sourceLastModified: null });
  });

  it("rejects a mismatched schemaVersion", () => {
    expect(validateActiveStatusPayload({ schemaVersion: 2, sha256: null, sourceLastModified: null })).toBeNull();
  });

  it("rejects a malformed sha256", () => {
    expect(validateActiveStatusPayload({ schemaVersion: 1, sha256: "not-a-hash", sourceLastModified: null })).toBeNull();
  });

  it("rejects an unparsable sourceLastModified", () => {
    expect(validateActiveStatusPayload({ schemaVersion: 1, sha256: null, sourceLastModified: "not-a-date" })).toBeNull();
  });

  it("treats the legitimate 'unavailable' shape (both fields null) as nothing usable", () => {
    expect(validateActiveStatusPayload({ schemaVersion: 1, state: "unavailable", sha256: null, sourceLastModified: null })).toBeNull();
  });

  it("rejects non-object input", () => {
    expect(validateActiveStatusPayload(null)).toBeNull();
    expect(validateActiveStatusPayload([1, 2, 3])).toBeNull();
    expect(validateActiveStatusPayload("x")).toBeNull();
  });
});

describe("fetchActiveStatus", () => {
  it("falls back with a warning when RIOBUS_WORKER_URL is unset", async () => {
    const result = await fetchActiveStatus({ workerUrl: "" });
    expect(result).toEqual({ ok: false, warningCode: ACTIVE_STATUS_WARNING_CODE, reason: "RIOBUS_WORKER_URL is not set" });
  });

  it("refuses a non-HTTPS worker URL without ever calling fetch", async () => {
    let called = false;
    const fetchImpl = async () => { called = true; throw new Error("should not be called"); };
    const result = await fetchActiveStatus({ workerUrl: "http://example.com", fetchImpl });
    expect(result.ok).toBe(false);
    expect(result.warningCode).toBe(ACTIVE_STATUS_WARNING_CODE);
    expect(called).toBe(false);
  });

  it("treats a 503 (no gtfs:active yet) as unavailable, not a hard failure", async () => {
    const fetchImpl = async () => jsonResponse(
      { schemaVersion: 1, state: "unavailable", sha256: null, sourceLastModified: null },
      { status: 503 }
    );
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result.ok).toBe(false);
    expect(result.warningCode).toBe(ACTIVE_STATUS_WARNING_CODE);
  });

  it("returns the sanitized status on success, requesting /gtfs/status on the given origin", async () => {
    const fetchImpl = async (url) => {
      expect(String(url)).toBe("https://example.com/gtfs/status");
      return jsonResponse({ schemaVersion: 1, state: "fresh", sha256: "c".repeat(64), sourceLastModified: "2026-09-10T00:00:00Z" });
    };
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result).toEqual({ ok: true, status: { sha256: "c".repeat(64), sourceLastModified: "2026-09-10T00:00:00.000Z" } });
  });

  it("falls back on a network error", async () => {
    const fetchImpl = async () => { throw new Error("boom"); };
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result.ok).toBe(false);
    expect(result.reason).toContain("network error");
  });

  it("falls back on a response larger than the byte cap", async () => {
    const fetchImpl = async () => new Response("x".repeat(200), { status: 200 });
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl, maxResponseBytes: 10 });
    expect(result.ok).toBe(false);
    expect(result.warningCode).toBe(ACTIVE_STATUS_WARNING_CODE);
  });

  it("falls back on invalid JSON", async () => {
    const fetchImpl = async () => new Response("not json", { status: 200 });
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result.ok).toBe(false);
  });

  it("falls back when the payload fails schema validation", async () => {
    const fetchImpl = async () => jsonResponse({ schemaVersion: 1, sha256: "not-a-hash", sourceLastModified: null });
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result.ok).toBe(false);
  });
});

describe("resolveEffectiveFreshnessReference", () => {
  const staticReference = Object.freeze({ sha256: "s".repeat(64), sourceLastModified: "2026-08-08T00:56:00Z" });

  it("raises the floor when the active status is newer than the static reference", () => {
    const activeStatus = { sha256: "a".repeat(64), sourceLastModified: "2026-09-15T00:00:00Z" };
    expect(resolveEffectiveFreshnessReference({ staticReference, activeStatus }))
      .toEqual({ sha256: "a".repeat(64), sourceLastModified: "2026-09-15T00:00:00Z" });
  });

  it("keeps the static reference untouched when the active status is older", () => {
    const activeStatus = { sha256: "a".repeat(64), sourceLastModified: "2026-01-01T00:00:00Z" };
    expect(resolveEffectiveFreshnessReference({ staticReference, activeStatus })).toEqual(staticReference);
  });

  it("keeps the static reference when there is no active status at all", () => {
    expect(resolveEffectiveFreshnessReference({ staticReference, activeStatus: null })).toEqual(staticReference);
  });

  it("keeps the static reference when the active status has an unknown date (never lowers the floor)", () => {
    const activeStatus = { sha256: "a".repeat(64), sourceLastModified: null };
    expect(resolveEffectiveFreshnessReference({ staticReference, activeStatus })).toEqual(staticReference);
  });

  it("uses the active status when no static reference is configured", () => {
    const activeStatus = { sha256: "a".repeat(64), sourceLastModified: "2026-01-01T00:00:00Z" };
    expect(resolveEffectiveFreshnessReference({ staticReference: null, activeStatus }))
      .toEqual({ sha256: "a".repeat(64), sourceLastModified: "2026-01-01T00:00:00Z" });
  });
});

describe("ultimo candidato rejeitado", () => {
  it("expõe o sha rejeitado para a execucao agendada reconhecer o mesmo arquivo", async () => {
    const fetchImpl = async () => jsonResponse({
      schemaVersion: 1, state: "rejected", sha256: "c".repeat(64), sourceLastModified: "2026-08-08T00:56:51Z",
      lastRejectedCandidate: { sha256: "A".repeat(64), checkedAt: "2026-09-25T08:57:24Z", reasonCodes: ["SOURCE_OLDER_THAN_ACTIVE"] }
    });
    const result = await fetchActiveStatus({ workerUrl: "https://example.com", fetchImpl });
    expect(result.lastRejectedSha256).toBe("a".repeat(64));
  });

  it("devolve null sem rejeicao ou com sha invalido", () => {
    expect(lastRejectedSha256Of({})).toBeNull();
    expect(lastRejectedSha256Of({ lastRejectedCandidate: { sha256: "xyz" } })).toBeNull();
    expect(lastRejectedSha256Of(null)).toBeNull();
  });
});
